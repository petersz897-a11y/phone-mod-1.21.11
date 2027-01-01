package dev.craftphone.video;

import net.minecraft.text.StringVisitable;
import net.minecraft.text.Style;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.CallManager;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The in-call video screen, drawn with the phone's UI toolkit (so it also shows on the held 3D phone and in the
 * full-screen view): main tile, other participants, self view, names with mic/camera/speaking state, honest
 * resolution and frame-rate readouts from getStats, controls, and a panel for people, quality, stats and view.
 */
public final class VideoCallView {
    record Person(long id, String name, boolean muted) {}

    private static Long pinned;
    private static int panel = -1; // -1 closed, 0 people, 1 quality, 2 stats, 3 view
    private static volatile Rect lastVideoRect;
    private static final int STATUS_H = 14, HIDE_W = 52; // the phone's status bar and its "Hide" call button
    private static boolean fullView, mainTile;

    private VideoCallView() {}

    /** Where the main video was drawn last frame (GUI coordinates), for recording; null when no video call is shown. */
    public static Rect lastVideoRect() { return lastVideoRect; }

    public static void render(Ui ui, Rect s, boolean fullScreen) {
        PhoneOS os = PhoneOS.get();
        CallManager cm = os.calls();
        VideoCall v = VideoCalls.get().current();
        Settings settings = os.settings();
        long me = os.backend().myId();
        List<Person> others = new ArrayList<>();
        boolean meMuted = cm.muted();
        JsonObject call = cm.call();
        if (call != null) for (JsonElement pe : call.getAsJsonArray("participants")) {
            JsonObject p = pe.getAsJsonObject(), u = p.getAsJsonObject("user");
            long id = u.get("id").getAsLong();
            if (id != me) others.add(new Person(id, u.get("displayName").getAsString(), p.get("muted").getAsBoolean()));
        }
        if (pinned != null && others.stream().noneMatch(p -> p.id() == pinned)) pinned = null;

        ctxFill(ui, s, 0xFF050608);
        fullView = fullScreen;
        int controlsH = fullScreen ? 40 : 34, top = fullScreen ? 0 : STATUS_H; // leave the phone's status bar visible
        Rect area = new Rect(s.x(), s.y() + top, s.w(), s.h() - controlsH - top);
        Set<VideoFeed> shown = new HashSet<>();
        Map<Long, VideoTransport.LinkStats> stats = v == null ? Map.of() : v.stats();

        if (others.isEmpty()) {
            // Ringing: our own camera full-size while we wait.
            drawSelf(ui, area, v, settings, shown, meMuted);
            lastVideoRect = area;
            label(ui, area.x() + 6, area.y() + 52, cm.state() == CallManager.State.OUTGOING ? "Calling " + title(call, me) + "..." : "Waiting for others...", 0xFFFFFFFF);
        } else if (pinned == null && others.size() >= 2) {
            // Group grid with our own picture as the last tile, so that it covers nobody.
            int n = others.size(), cols = 2, rows = n / 2 + 1, gap = 2;
            int tw = (area.w() - gap) / cols, th = (area.h() - 16 - gap * (rows - 1)) / rows;
            for (int i = 0; i < n; i++) {
                Rect r = new Rect(area.x() + (i % cols) * (tw + gap), area.y() + 16 + (i / cols) * (th + gap), tw, th);
                remoteTile(ui, r, others.get(i), v, stats, cm, shown);
            }
            int left = area.x() + (n % cols) * (tw + gap);
            drawSelf(ui, new Rect(left, area.y() + 16 + (n / cols) * (th + gap), area.right() - left, th), v, settings, shown, meMuted);
            lastVideoRect = new Rect(area.x(), area.y() + 16, area.w(), area.h() - 16);
        } else {
            Person main = others.stream().filter(p -> pinned != null && p.id() == pinned).findFirst().orElse(others.get(0));
            mainTile = true;
            try { remoteTile(ui, area, main, v, stats, cm, shown); } finally { mainTile = false; }
            lastVideoRect = area;
            int sw = Math.max(36, area.w() / 4), sh = sw * 9 / 16, x = area.x() + 4;
            for (Person p : others) if (p != main) {
                remoteTile(ui, new Rect(x, area.bottom() - sh - 4, sw, sh), p, v, stats, cm, shown);
                x += sw + 3;
            }
        }
        if (!dev.craftphone.render.LiveScreen.isRendering()) lastVideoRect = dev.craftphone.ui.Gfx.placed(ui.ctx, lastVideoRect); // the flat phone may be down in the corner
        // Self view (picture in picture).
        if (others.size() == 1 || pinned != null) {
            int pw = Math.max(40, area.w() / (fullScreen ? 5 : 3)), ph = pw * 9 / 16;
            Rect pip = new Rect(area.right() - pw - 4, area.bottom() - ph - 4, pw, ph);
            Gfx.round(ui.ctx, pip.inset(-1), 3, 0xFF000000);
            drawSelf(ui, pip, v, settings, shown, meMuted);
        }
        VideoTexture.retainOnly(shown);
        int barBottom = topBar(ui, area, cm, v, stats, others, me);
        String err = VideoCalls.get().error() != null ? VideoCalls.get().error() : v != null ? v.message() : null;
        if (err != null) {
            Rect b = new Rect(area.x() + 4, barBottom + 2, area.w() - 8, ui.wrappedHeight(err, area.w() - 14) + 6);
            Gfx.round(ui.ctx, b, 4, 0xD0301010);
            ui.wrapped(err, b.x() + 3, b.y() + 3, b.w() - 6, 0xFFFFB0A8);
        }
        if (panel >= 0) panel(ui, area, v, stats, others, me, cm, fullScreen);
        controls(ui, new Rect(s.x(), area.bottom(), s.w(), controlsH), cm, v, fullScreen);
        if (!fullScreen) ui.ctx.fill(s.x(), s.y(), s.right(), s.y() + top, 0xFF000000); // status bar background
    }

    private static void ctxFill(Ui ui, Rect r, int c) { ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), c); }

    private static void drawSelf(Ui ui, Rect r, VideoCall v, Settings s, Set<VideoFeed> shown, boolean muted) {
        dev.craftphone.record.RecordingRegions.mark(dev.craftphone.record.RecordingRegions.Kind.SELF_VIEW, dev.craftphone.ui.Gfx.placed(ui.ctx, r)); // where it is drawn, also mid-animation
        ctxFill(ui, r, 0xFF15191F);
        if (v == null || !v.cameraOn()) {
            placeholder(ui, r, "You", v == null ? "Starting video..." : "Camera off");
        } else {
            VideoFeed f = v.localFeed();
            shown.add(f);
            request(f, r);
            VideoTexture t = VideoTexture.of(f);
            if (t.update(f)) t.draw(ui.ctx, r, s.mirrorSelfView);
            if (f.stalled()) overlay(ui, r, "Camera paused");
        }
        label(ui, r.x() + 3, r.bottom() - 10, "You" + (muted ? "  (muted)" : ""), muted ? 0xFFFF8A80 : 0xFFFFFFFF);
    }

    private static void remoteTile(Ui ui, Rect r, Person p, VideoCall v, Map<Long, VideoTransport.LinkStats> stats, CallManager cm, Set<VideoFeed> shown) {
        ctxFill(ui, r, 0xFF101418);
        VideoTransport.LinkStats st = stats.getOrDefault(p.id(), VideoTransport.LinkStats.NONE);
        VideoFeed f = v == null ? null : v.feeds().get(p.id());
        boolean camera = v == null || v.remoteCamera(p.id());
        if (!camera) placeholder(ui, r, p.name(), "Camera off");
        else if (f == null || f.frames() == 0) placeholder(ui, r, p.name(), st.state().equals("failed") || st.state().equals("disconnected") ? "Reconnecting..." : "Connecting video...");
        else {
            shown.add(f);
            request(f, r);
            VideoTexture t = VideoTexture.of(f);
            if (t.update(f)) t.draw(ui.ctx, r, false, mainTile);
            if (st.state().equals("disconnected") || st.state().equals("failed")) overlay(ui, r, "Reconnecting...");
            else if (f.stalled()) overlay(ui, r, "Video paused"); // never pass an old picture off as live
        }
        AudioEngine e = cm.engine();
        boolean speaking = e != null && e.speakerLevel(p.id()) > 0.05f;
        if (speaking) border(ui, r, 0xFF30D158);
        label(ui, r.x() + 3, r.bottom() - 10, p.name() + (p.muted() ? "  (muted)" : ""), p.muted() ? 0xFFFF8A80 : 0xFFFFFFFF);
        ui.onClick(r, () -> pinned = pinned != null && pinned == p.id() ? null : p.id());
    }

    /** Ask the converter for about as many pixels as the tile covers on screen (saves CPU and upload bandwidth). */
    private static void request(VideoFeed f, Rect r) {
        double scale = MinecraftClient.getInstance().getWindow().getScaleFactor();
        f.requestSize((int) (r.w() * scale) + 16, (int) (r.h() * scale) + 16);
    }

    private static void placeholder(Ui ui, Rect r, String name, String line) {
        int rad = Math.max(6, Math.min(r.w(), r.h()) / 6);
        Gfx.circle(ui.ctx, r.cx(), r.cy() - 4, rad, 0xFF3A4150);
        if (rad >= 8) ui.centered(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), r.cx(), r.cy() - 8, 0xFFFFFFFF);
        if (r.h() > 40) ui.centered(ui.trim(line, r.w() - 4), r.cx(), r.cy() + rad, 0xFFB0B8C4);
    }

    private static void overlay(Ui ui, Rect r, String text) {
        ctxFill(ui, r, 0xB0000000);
        ui.centered(ui.trim(text, r.w() - 4), r.cx(), r.cy() - 4, 0xFFFFD60A);
    }

    private static void border(Ui ui, Rect r, int c) {
        ui.ctx.fill(r.x(), r.y(), r.right(), r.y() + 1, c);
        ui.ctx.fill(r.x(), r.bottom() - 1, r.right(), r.bottom(), c);
        ui.ctx.fill(r.x(), r.y(), r.x() + 1, r.bottom(), c);
        ui.ctx.fill(r.right() - 1, r.y(), r.right(), r.bottom(), c);
    }

    private static void label(Ui ui, int x, int y, String text, int color) {
        int w = ui.font.getWidth(text);
        ui.ctx.fill(x - 2, y - 1, x + w + 2, y + 9, 0x90000000);
        ui.text(text, x, y, color);
    }

    /** Returns the y below it. */
    private static int topBar(Ui ui, Rect area, CallManager cm, VideoCall v, Map<Long, VideoTransport.LinkStats> stats, List<Person> others, long me) {
        ui.ctx.fill(area.x(), area.y(), area.right(), area.y() + 24, 0x80000000);
        String dur = cm.state() == CallManager.State.IN_CALL ? duration(System.currentTimeMillis() - cm.joinedAt()) : "";
        int tx = fullView ? area.x() + 4 : area.x() + HIDE_W; // clear of the phone's "Hide" button
        ui.text(ui.trim(title(cm.call(), me), area.right() - tx - 40), tx, area.y() + 3, 0xFFFFFFFF);
        ui.right(dur, area.right() - 4, area.y() + 3, 0xFFFFFFFF);
        VideoTransport.LinkStats worst = null;
        for (VideoTransport.LinkStats st : stats.values()) if (worst == null || score(st) < score(worst)) worst = st;
        String net = worst == null ? (v == null ? "video starting" : "connecting") : quality(worst);
        int dot = worst == null ? 0xFF8E8E93 : score(worst) >= 2 ? 0xFF30D158 : score(worst) == 1 ? 0xFFFFD60A : 0xFFFF453A;
        Gfx.circle(ui.ctx, area.x() + 7, area.y() + 18, 2, dot);
        String res = "";
        Person main = others.stream().filter(p -> pinned != null && p.id() == pinned).findFirst().orElse(others.isEmpty() ? null : others.get(0));
        VideoTransport.LinkStats ms = main == null ? null : stats.get(main.id());
        if (ms != null && ms.recvWidth() > 0) res = "  " + ms.recvWidth() + "x" + ms.recvHeight() + "@" + Math.round(ms.recvFps()) + " " + nz(ms.recvCodec());
        ui.scaled(ui.trim(net + res, (int) ((area.w() - 14) / 0.75f)), area.x() + 12, area.y() + 15, 0.75f, 0xFFD0D6E0);
        String protection = (cm.audioRoute() == AudioRoute.SVC_GROUP ? "Video encrypted. " : "") + cm.protection();
        // Wrapped, never shortened: it may say that a safety number changed.
        List<String> lines = ui.font.getTextHandler().wrapLines(protection, (int) ((area.w() - 14) / 0.75f), Style.EMPTY).stream().map(StringVisitable::getString).toList();
        int bottom = area.y() + 25 + lines.size() * 8;
        ui.ctx.fill(area.x(), area.y() + 24, area.right(), bottom, 0x80000000);
        for (int i = 0; i < lines.size(); i++) ui.scaled(lines.get(i), area.x() + 12, area.y() + 25 + i * 8, 0.75f, cm.endToEnd() ? 0xFF8CE99A : 0xFFFF8A80);
        return bottom;
    }

    /** 2 good, 1 fair, 0 poor. */
    static int score(VideoTransport.LinkStats s) {
        if (!s.state().equals("connected")) return 0;
        if (s.packetLoss() > 0.08 || s.rttMs() > 400) return 0;
        if (s.packetLoss() > 0.02 || s.rttMs() > 150) return 1;
        return 2;
    }

    private static String quality(VideoTransport.LinkStats s) {
        if (!s.state().equals("connected")) return s.state().equals("connecting") || s.state().equals("new") ? "Connecting..." : "Reconnecting...";
        return (score(s) == 2 ? "Good" : score(s) == 1 ? "Fair" : "Poor") + String.format(" %d ms", Math.round(Math.max(0, s.rttMs())))
                + (s.candidateType() != null && s.candidateType().equals("relay") ? " (TURN)" : "");
    }

    private static void controls(Ui ui, Rect r, CallManager cm, VideoCall v, boolean fullScreen) {
        ui.ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0xFF0B0D10);
        String[] labels = {cm.muted() ? "Unmute" : "Mute", v != null && v.cameraOn() ? "Cam off" : "Cam on", "Flip", "More", "End"};
        int n = labels.length, size = Math.min(r.h() - 8, (r.w() - 8) / n - 3), gap = (r.w() - n * size) / (n + 1);
        for (int i = 0; i < n; i++) {
            Rect b = new Rect(r.x() + gap + i * (size + gap), r.y() + (r.h() - size) / 2, size, size);
            int color = i == 4 ? 0xFFFF3B30 : (i == 0 && cm.muted()) || (i == 1 && (v == null || !v.cameraOn())) ? 0xFFFFFFFF : i == 3 && panel >= 0 ? 0xFF0A84FF : 0x40FFFFFF;
            boolean hot = ui.hovered(b);
            Gfx.circle(ui.ctx, b.cx(), b.cy(), size / 2, hot ? Theme.mix(color | 0xFF000000, 0xFFFFFFFF, 0.25f) : color);
            int fg = (color >>> 24) < 0xC0 || i == 4 ? 0xFFFFFFFF : 0xFF101014;
            float scale = ui.font.getWidth(labels[i]) > size - 4 ? 0.6f : 0.75f;
            ui.scaledCentered(labels[i], b.cx(), b.cy() - 3, scale, fg);
            int idx = i;
            ui.onClick(b, () -> {
                switch (idx) {
                    case 0 -> cm.toggleMute();
                    case 1 -> VideoCalls.get().toggleCamera();
                    case 2 -> VideoCalls.get().switchCamera();
                    case 3 -> panel = panel >= 0 ? -1 : 0;
                    default -> cm.hangUp();
                }
            });
        }
    }

    private static void panel(Ui ui, Rect area, VideoCall v, Map<Long, VideoTransport.LinkStats> stats, List<Person> others, long me, CallManager cm, boolean fullScreen) {
        Rect p = new Rect(area.x() + 3, area.y() + 26, area.w() - 6, area.h() - 30);
        Gfx.round(ui.ctx, p, 5, 0xF0181C22);
        String[] tabs = {"People", "Quality", "Stats", "View"};
        int tw = (p.w() - 4) / tabs.length;
        for (int i = 0; i < tabs.length; i++) {
            Rect t = new Rect(p.x() + 2 + i * tw, p.y() + 2, tw - 1, 12);
            if (panel == i) Gfx.round(ui.ctx, t, 4, 0xFF0A84FF);
            ui.scaledCentered(tabs[i], t.cx(), t.y() + 3, 0.75f, 0xFFFFFFFF);
            int idx = i;
            ui.onClick(t, () -> panel = idx);
        }
        int x = p.x() + 4, y = p.y() + 18, w = p.w() - 8;
        switch (panel) {
            case 0 -> {
                AudioEngine e = cm.engine();
                for (Person o : others) {
                    Rect row = new Rect(x, y, w, 16);
                    boolean speaking = e != null && e.speakerLevel(o.id()) > 0.05f;
                    Gfx.round(ui.ctx, row, 3, pinned != null && pinned == o.id() ? 0xFF24456B : 0xFF262B33);
                    Gfx.circle(ui.ctx, row.x() + 6, row.cy(), 3, speaking ? 0xFF30D158 : 0xFF5A6270);
                    ui.text(ui.trim(o.name(), w - 70), row.x() + 12, row.y() + 4, 0xFFFFFFFF);
                    String st = (o.muted() ? "mic off" : "mic on") + ", " + (v == null || v.remoteCamera(o.id()) ? "cam on" : "cam off");
                    ui.scaled(st, row.right() - 4 - (int) (ui.font.getWidth(st) * 0.7f), row.y() + 5, 0.7f, 0xFFB0B8C4);
                    ui.onClick(row, () -> pinned = pinned != null && pinned == o.id() ? null : o.id());
                    y += 18;
                }
                ui.scaled("Tap someone to pin them as the main video.", x, y + 2, 0.7f, 0xFF8E96A3);
            }
            case 1 -> {
                if (v == null) { ui.muted("Video is not running.", x, y); return; }
                ui.toggle(new Rect(x, y, w, 16), "Adaptive quality", v.auto(), () -> VideoCalls.get().current().setAuto(!v.auto()));
                y += 19;
                CameraMode cap = v.captureMode();
                ui.scaled(ui.trim(nz(v.cameraName()) + (cap == null ? "" : " - camera native " + cap), (int) (w / 0.7f)), x, y, 0.7f, 0xFFB0B8C4);
                y += 9;
                QualityController.Decision d = v.decision();
                for (VideoProfile.Choice c : v.offered()) {
                    boolean sel = c.id().equals(v.selectedQuality());
                    ui.button(new Rect(x, y, w, 13), (sel ? "> " : "") + c.label(), sel, () -> VideoCalls.get().setQuality(c.id()));
                    y += 15;
                }
                if (d != null) ui.scaled(ui.trim("Now: " + d.choice().label() + " (" + d.reason() + ")", (int) (w / 0.7f)), x, y + 2, 0.7f, 0xFFB0B8C4);
            }
            case 2 -> {
                List<String> lines = new ArrayList<>();
                if (v != null) {
                    CameraMode cap = v.captureMode();
                    lines.add("Camera native " + (cap == null ? "-" : cap.toString()) + " (" + nz(v.cameraName()) + ")");
                    lines.add("Codec preference " + v.codec() + "; GPU encoders " + RtcSupport.hardwareEncoders());
                }
                for (Person o : others) {
                    VideoTransport.LinkStats s = stats.getOrDefault(o.id(), VideoTransport.LinkStats.NONE);
                    lines.add(o.name() + ": " + s.state() + (s.candidateType() != null ? " via " + s.candidateType() : ""));
                    lines.add(" sending " + s.sendWidth() + "x" + s.sendHeight() + "@" + Math.round(s.sendFps()) + " " + nz(s.sendCodec()) + (s.hardwareEncoder() ? " (GPU)" : "")
                            + (s.qualityLimitation() != null && !s.qualityLimitation().equals("none") ? " limited: " + s.qualityLimitation() : ""));
                    lines.add(" receiving " + s.recvWidth() + "x" + s.recvHeight() + "@" + Math.round(s.recvFps()) + " " + nz(s.recvCodec()));
                    lines.add(String.format(" rtt %.0f ms, loss %.1f%%, up %d kbps, down %d kbps", Math.max(0, s.rttMs()), s.packetLoss() * 100, s.outBps() / 1000, s.inBps() / 1000));
                }
                lines.add("Minecraft " + MinecraftClient.getInstance().getCurrentFps() + " fps");
                for (String l : lines) { ui.scaled(ui.trim(l, (int) (w / 0.65f)), x, y, 0.65f, 0xFFD0D6E0); y += 8; }
            }
            default -> {
                if (!fullScreen) ui.button(new Rect(x, y, w, 14), "Full screen", () -> MinecraftClient.getInstance().setScreen(new FullScreenVideo()));
                else ui.button(new Rect(x, y, w, 14), "Back to phone", () -> MinecraftClient.getInstance().setScreen(new dev.craftphone.ui.PhoneScreen()));
                y += 17;
                ui.button(new Rect(x, y, w, 14), "Minimise (keep playing)", () -> { var mc = MinecraftClient.getInstance(); if (mc.currentScreen != null) mc.currentScreen.close(); });
                y += 17;
                Settings s = PhoneOS.get().settings();
                ui.toggle(new Rect(x, y, w, 16), "Video overlay while playing", s.videoHud, () -> { s.videoHud = !s.videoHud; PhoneOS.get().saveSettings(); });
                y += 18;
                ui.toggle(new Rect(x, y, w, 16), "Mirror my self view", s.mirrorSelfView, () -> { s.mirrorSelfView = !s.mirrorSelfView; PhoneOS.get().saveSettings(); });
                y += 20;
                ui.wrapped("Keys: " + VideoKeys.keyName("mute") + " mute, " + VideoKeys.keyName("camera") + " camera, hold " + VideoKeys.keyName("hangup") + " to hang up.", x, y, w, 0xFF8E96A3);
            }
        }
    }

    private static String nz(String s) { return s == null ? "-" : s; }

    static String title(JsonObject call, long me) {
        if (call == null) return "Video call";
        StringBuilder sb = new StringBuilder();
        for (JsonElement pe : call.getAsJsonArray("participants")) {
            JsonObject u = pe.getAsJsonObject().getAsJsonObject("user");
            if (u.get("id").getAsLong() != me) sb.append(sb.isEmpty() ? "" : ", ").append(u.get("displayName").getAsString());
        }
        if (sb.isEmpty() && call.has("startedBy") && call.get("startedBy").isJsonObject()) {
            JsonObject st = call.getAsJsonObject("startedBy");
            if (st.get("id").getAsLong() != me) return st.get("displayName").getAsString();
        }
        return sb.isEmpty() ? "Video call" : sb.toString();
    }

    static String duration(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) : String.format("%02d:%02d", s / 60, s % 60);
    }
}
