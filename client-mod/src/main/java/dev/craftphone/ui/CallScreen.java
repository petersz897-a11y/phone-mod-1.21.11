package dev.craftphone.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.CallManager;

/** Incoming-call and in-call screen. Drawn over everything (also over the lock screen, which stays locked). */
public final class CallScreen {
    private final PhoneOS os = PhoneOS.get();

    public void render(Ui ui, Rect s) {
        CallManager cm = os.calls();
        if (dev.craftphone.video.VideoCalls.get().showsVideo()) { dev.craftphone.video.VideoCallView.render(ui, s, false); return; }
        JsonObject call = cm.call();
        Theme t = ui.theme;
        Gfx.vGradient(ui.ctx, s, Theme.mix(t.wallpaperTop(), 0xFF000000, 0.3f), 0xFF050608);
        int fg = 0xFFFFFFFF;
        String title = title(call);
        ui.scaledCentered(ui.trim(title, (int) ((s.w() - 20) / 1.6f)), s.cx(), s.y() + 34, 1.6f, fg);
        String sub = switch (cm.state()) {
            case INCOMING -> cm.video() ? "Incoming video call" : "Incoming call";
            case OUTGOING -> "Calling...";
            case IN_CALL -> cm.audioConnected() ? duration(System.currentTimeMillis() - cm.joinedAt()) : "Connecting audio...";
            default -> "";
        };
        ui.centered(sub, s.cx(), s.y() + 52, Theme.alpha(fg, 0xB0));
        boolean ringing = cm.state() == CallManager.State.INCOMING;
        if (!ringing) // which single path carries the audio
            ui.fit("Audio: " + dev.craftphone.svc.SvcDiagnostics.routeLabel(cm), new Rect(s.x() + 6, s.y() + 62, s.w() - 12, 8), Theme.alpha(fg, 0x80));
        String echo = cm.engine() == null ? null : cm.engine().echoStatus();
        if (echo != null) ui.fit("Echo: " + echo.split(", (all|call) sound")[0], /* the whole line is in Settings > Calls & audio */
                 new Rect(s.x() + 6, s.y() + 72, s.w() - 12, 8), Theme.alpha(fg, 0x80));


        // Participants with speaking and mute indicators.
        int y = s.y() + (echo == null ? 74 : 84);
        y += ui.wrapped(ringing ? cm.caller() : cm.protection(), s.x() + 14, y, s.w() - 28, ringing ? Theme.alpha(fg, 0xB0) : cm.endToEnd() ? t.success() : t.danger()) + 3;
        if (call != null) {
            AudioEngine e = cm.engine();
            long me = os.backend().myId();
            int step = s.h() < 240 ? 18 : 21; // small flat phone: two rows end above the microphone pill
            for (JsonElement pe : call.getAsJsonArray("participants")) {
                JsonObject p = pe.getAsJsonObject(), u = p.getAsJsonObject("user");
                long id = u.get("id").getAsLong();
                boolean muted = p.get("muted").getAsBoolean();
                float level = e == null ? 0 : id == me ? (e.transmitting() ? e.micLevel() : 0) : e.speakerLevel(id);
                Rect r = new Rect(s.x() + 14, y, s.w() - 28, step - 3);
                Gfx.round(ui.ctx, r, 6, Theme.alpha(0xFFFFFFFF, 0x14));
                Gfx.circle(ui.ctx, r.x() + 9, r.cy(), 3 + Math.round(level * 3), level > 0.05f ? t.success() : Theme.alpha(fg, 0x50));
                ui.text(id == me ? "You" : ui.trim(u.get("displayName").getAsString(), r.w() - 50), r.x() + 18, r.cy() - 4, fg);
                if (muted) ui.right("muted", r.right() - 6, r.cy() - 4, t.danger());
                y += step;
                if (y > s.cy() + 30) break;
            }
        }
        String err = cm.lastError();
        if (err != null) ui.wrapped(err, s.x() + 14, y + 4, s.w() - 28, t.danger());

        int btn = 34, bottom = s.bottom() - btn - 18;
        if (ringing) {
            round(ui, s.cx() - btn - 16, bottom, btn, t.danger(), "X", cm::decline);
            round(ui, s.cx() + 16, bottom, btn, t.success(), "\u2713", cm::accept);
            ui.centered("Decline", s.cx() - btn / 2 - 16, bottom + btn + 4, Theme.alpha(fg, 0xB0));
            ui.centered("Answer", s.cx() + btn / 2 + 16, bottom + btn + 4, Theme.alpha(fg, 0xB0));
        } else {
            boolean muted = cm.muted();
            round(ui, s.cx() - btn - 16, bottom, btn, muted ? 0xFFFFFFFF : Theme.alpha(0xFFFFFFFF, 0x30), muted ? "Unmute" : "Mute", cm::toggleMute);
            round(ui, s.cx() + 16, bottom, btn, t.danger(), "End", cm::hangUp);
            if (cm.engine() != null || cm.audioRoute() == dev.craftphone.video.AudioRoute.SVC_GROUP) { // microphone state pill
                var st = dev.craftphone.voice.PushToTalk.micState(cm);
                String label = dev.craftphone.voice.PushToTalk.label(st);
                int pw = ui.font.getWidth(label) + 16;
                Rect pill = new Rect(s.cx() - pw / 2, bottom - 18, pw, 12);
                Gfx.round(ui.ctx, pill, 6, Theme.alpha(0xFFFFFFFF, 0x1A));
                Gfx.circle(ui.ctx, pill.x() + 7, pill.cy(), 3, dev.craftphone.voice.PushToTalk.color(st));
                ui.text(label, pill.x() + 12, pill.y() + 2, fg);
            }
        }
    }

    private static void round(Ui ui, int x, int y, int size, int color, String label, Runnable action) {
        int text = (color >>> 24) < 0xC0 ? 0xFFFFFFFF : Ui.contrastOn(color); // translucent buttons sit on a dark background
        Rect r = new Rect(x, y, size, size);
        ui.sink(r);
        Gfx.circle(ui.ctx, r.cx(), r.cy(), size / 2, ui.lit(r, color, Theme.mix(color, 0xFFFFFFFF, 0.2f)));
        float scale = ui.font.getWidth(label) > size - 6 ? 0.75f : 1f;
        ui.scaledCentered(label, r.cx(), r.cy() - 4, scale, text);
        Gfx.pop(ui.ctx);
        ui.onClick(r, action);
    }

    public static String title(JsonObject call) {
        if (call == null) return "Call";
        long me = PhoneOS.get().backend().myId();
        StringBuilder sb = new StringBuilder();
        JsonObject starter = call.getAsJsonObject("startedBy");
        if (starter != null && starter.get("id").getAsLong() != me) return starter.get("displayName").getAsString();
        for (JsonElement pe : call.getAsJsonArray("participants")) {
            JsonObject u = pe.getAsJsonObject().getAsJsonObject("user");
            if (u.get("id").getAsLong() != me) sb.append(sb.isEmpty() ? "" : ", ").append(u.get("displayName").getAsString());
        }
        return sb.isEmpty() ? (call.get("direct").getAsBoolean() ? "Calling" : "Group call") : sb.toString();
    }

    static String duration(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) : String.format("%02d:%02d", s / 60, s % 60);
    }
}
