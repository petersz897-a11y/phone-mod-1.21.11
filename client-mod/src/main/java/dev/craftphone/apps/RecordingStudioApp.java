package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.record.Ffmpeg;
import dev.craftphone.record.FrameGrabber;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingLibrary;
import dev.craftphone.record.RecordingPlan;
import dev.craftphone.record.RecordingSettings;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Recording Studio: record the game, the phone or a video call; presets, library, settings, live performance. */
public final class RecordingStudioApp extends PhoneApp {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault());
    private static final String[] MODES = {"FULL", "FULL_WITH_PHONE", "PHONE", "CALL"};
    private int tab;
    private final Scroll scroll = new Scroll();
    private volatile List<RecordingLibrary.Item> items = List.of();
    private RecordingLibrary.Item selected;
    private boolean confirmDelete;
    private String libMessage;
    private final TextInput rename = new TextInput(80, false).placeholder("New name");
    private final TextInput ffmpegPath = new TextInput(260, false).placeholder("Full path to ffmpeg.exe (empty: PATH)");
    private final TextInput folder = new TextInput(260, false).placeholder("Folder (empty: game folder\\recordings)");
    private String settingsMessage;
    private final Map<Path, Identifier> thumbs = new ConcurrentHashMap<>();
    private final Map<Path, Boolean> thumbRequested = new ConcurrentHashMap<>();

    private static RecordingSettings s() { return RecordingStudio.settings(); }

    @Override public void onOpen() {
        ffmpegPath.set(s().ffmpegPath);
        folder.set(s().folder);
        if (RecordingStudio.verified().isEmpty() && !RecordingStudio.checking()) RecordingStudio.checkEncoders();
        reload();
    }

    @Override public void onClose() {
        var tm = MinecraftClient.getInstance().getTextureManager();
        for (Identifier id : thumbs.values()) tm.destroyTexture(id);
        thumbs.clear();
        thumbRequested.clear();
    }

    private void reload() {
        Path dir = RecordingStudio.folder();
        CompletableFuture.runAsync(() -> items = RecordingLibrary.list(dir));
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Recording Studio", null, null, null);
        String[] tabs = {"Record", "Library", "Settings"};
        int tw = (body.w() - 16) / 3;
        for (int i = 0; i < 3; i++) {
            Rect r = new Rect(body.x() + 8 + i * tw, body.y(), tw - 2, 14);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 7, ui.theme.accent());
            ui.fit(tabs[i], r, tab == i ? Ui.contrastOn(ui.theme.accent()) : ui.theme.muted());
            ui.onClick(r, () -> { tab = idx; scroll.toTop(); if (idx == 1) reload(); });
        }
        Rect area = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 18);
        ui.setClip(area);
        int y = area.y() + 2 - scroll.offset();
        int x = area.x() + 6, w = area.w() - 12;
        int end = switch (tab) {
            case 0 -> record(ui, x, y, w);
            case 1 -> library(ui, x, y, w);
            default -> settings(ui, x, y, w);
        };
        scroll.measure(end - y + 6, area.h());
        ui.setClip(a);
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }

    // ---- Record ----

    private int record(Ui ui, int x, int y, int w) {
        Theme t = ui.theme;
        Recorder r = Recorder.active();
        RecordingSettings s = s();
        Rect card = new Rect(x, y, w, 42);
        ui.card(card);
        if (r != null) {
            Recorder.Stats st = r.stats();
            Gfx.circle(ui.ctx, card.x() + 9, card.y() + 9, 4, st.state() == Recorder.State.PAUSED ? t.muted() : 0xFFFF3B30);
            ui.text((st.state() == Recorder.State.PAUSED ? "Paused " : st.state() == Recorder.State.STOPPING ? "Saving " : "Recording ") + time(st.durationMs()), card.x() + 17, card.y() + 5, t.text());
            ui.muted(mb(st.fileBytes()) + "  " + r.session().out().label(), card.x() + 6, card.y() + 17);
            ui.fit(RecordingStudio.modeLabelOf(r.session().mode()), card.x() + 6, card.y() + 29, w - 12, ui.theme.muted());
        } else {
            ui.text("Ready", card.x() + 6, card.y() + 5, t.text());
            ui.fit(RecordingStudio.modeLabelOf(s.mode) + " - " + RecordingStudio.preset(s).label, card.x() + 6, card.y() + 17, w - 12, ui.theme.muted());
            ui.fit(planText(s), card.x() + 6, card.y() + 29, w - 12, ui.theme.muted());
        }
        y += 46;
        int bw = (w - 8) / 3;
        if (r == null) ui.button(new Rect(x, y, w, 16), "Start recording", true, () -> RecordingStudio.setMessage(RecordingStudio.start()));
        else {
            ui.button(new Rect(x, y, bw, 16), r.state() == Recorder.State.PAUSED ? "Resume" : "Pause", RecordingStudio::togglePause);
            ui.button(new Rect(x + bw + 4, y, bw * 2, 16), "Stop and save", true, RecordingStudio::stop);
        }
        y += 20;
        String msg = RecordingStudio.message();
        if (msg != null) y += ui.wrapped(msg, x, y, w, msg.startsWith("Problem") || msg.startsWith("Could not") ? t.danger() : t.muted()) + 4;
        if (r != null) return perf(ui, r.stats(), r, x, y, w);

        y = cycle(ui, x, y, w, "Mode", RecordingStudio.modeLabelOf(s.mode), () -> { s.mode = next(MODES, s.mode); RecordingStudio.save(); });
        ui.text("Quality", x, y + 2, t.text());
        y += 13;
        MinecraftClient mc = MinecraftClient.getInstance();
        FrameGrabber.Source src = FrameGrabber.source(mc, s, s.mode);
        for (RecordingPlan.Preset p : RecordingPlan.Preset.values()) {
            String why = src == null ? "Nothing to capture in this mode right now" :
                    RecordingPlan.unavailable(p, RecordingStudio.verified(), RecordingStudio.verified4k(), src.w(), src.h(), s.allowScaling);
            boolean sel = p.name().equals(s.preset);
            int h = sel || why != null ? 16 + ui.wrappedHeight(why != null ? why : p.description, w - 12) : 16;
            Rect row = new Rect(x, y, w, h + 2);
            Gfx.round(ui.ctx, row, 5, sel ? Theme.mix(t.card(), t.accent(), 0.25f) : ui.hovered(row) ? t.surfaceHover() : t.card());
            ui.fit(p.label + (p.width > 0 ? "  " + p.fps + " fps" : ""), x + 6, y + 4, w - 12, why != null ? t.muted() : t.text());
            if (sel || why != null) ui.wrapped(why != null ? why : p.description, x + 6, y + 15, w - 12, why != null ? Theme.mix(t.muted(), t.danger(), 0.5f) : t.muted());
            ui.onClick(row, () -> { s.preset = p.name(); RecordingStudio.save(); });
            y += h + 4;
        }
        return y;
    }

    private static String planText(RecordingSettings s) {
        FrameGrabber.Source src = FrameGrabber.source(MinecraftClient.getInstance(), s, s.mode);
        if (src == null) return "Nothing to capture in this mode now";
        RecordingPlan.Preset p = RecordingStudio.preset(s);
        String[] why = new String[1];
        RecordingPlan.Output o = RecordingPlan.output(src.w(), src.h(), p.width, p.height, s.allowScaling, why);
        return o == null ? "Source " + src.w() + "x" + src.h() : o.label();
    }

    private int perf(Ui ui, Recorder.Stats st, Recorder r, int x, int y, int w) {
        Theme t = ui.theme;
        ui.text("Performance", x, y, t.text());
        y += 12;
        double perMin = st.durationMs() > 2000 ? st.fileBytes() * 60_000.0 / st.durationMs() : 0;
        String[] lines = {
                String.format("Capture %.1f fps (target %d)", st.captureFps(), r.session().fps()),
                "Encoder " + r.session().encoder() + "  " + String.format("%.1f Mbps", st.bitrateKbps() / 1000),
                "Frames " + st.framesWritten() + ", repeated " + st.duplicated() + ", dropped " + st.dropped(),
                String.format("CPU game %.0f%%, FFmpeg %.0f%%", st.gameCpu(), st.ffmpegCpu()),
                st.gpu().isEmpty() ? "GPU load: not available" : st.gpu(),
                "About " + mb((long) perMin) + " per minute, " + (st.freeBytes() >> 30) + " GB free",
        };
        for (String l : lines) { ui.fit(l, x, y, w, ui.theme.muted()); y += 11; }
        if (st.warning() != null) y += ui.wrapped(st.warning(), x, y, w, t.danger()) + 2;
        return y;
    }

    // ---- Library ----

    private int library(Ui ui, int x, int y, int w) {
        Theme t = ui.theme;
        Path dir = RecordingStudio.folder();
        ui.button(new Rect(x, y, (w - 4) / 2, 14), "Open folder", () -> {
            try { Files.createDirectories(dir); } catch (Exception ignored) { }
            Util.getOperatingSystem().open(dir);
        });
        ui.button(new Rect(x + (w + 4) / 2, y, (w - 4) / 2, 14), "Refresh", this::reload);
        y += 18;
        if (libMessage != null) y += ui.wrapped(libMessage, x, y, w, t.muted()) + 2;
        List<RecordingLibrary.Item> list = items;
        if (list.isEmpty()) { ui.muted("No recordings yet.", x, y + 4); return y + 16; }
        Path ff = RecordingStudio.ffmpeg();
        for (RecordingLibrary.Item it : list) {
            boolean sel = selected != null && selected.path().equals(it.path());
            Rect row = new Rect(x, y, w, 26);
            Gfx.round(ui.ctx, row, 5, sel ? Theme.mix(t.card(), t.accent(), 0.25f) : ui.hovered(row) ? t.surfaceHover() : t.card());
            Identifier thumb = thumb(ff, it.path());
            if (thumb != null) ui.ctx.drawTexture(RenderPipelines.GUI_TEXTURED, thumb, x + 2, y + 2, 0, 0, 39, 22, 39, 22, 39, 22);
            else Gfx.round(ui.ctx, x + 2, y + 2, 39, 22, 3, 0xFF000000);
            ui.fit(it.name(), x + 45, y + 3, w - 48, t.text());
            ui.fit((it.recovered() ? "recovered  " : "") + mb(it.size()) + "  " + WHEN.format(Instant.ofEpochMilli(it.modified())), x + 45, y + 14, w - 48, ui.theme.muted());
            ui.onClick(row, () -> { selected = it; confirmDelete = false; rename.set(it.name().replaceAll("\\.(mp4|mkv)$", "")); });
            y += 29;
            if (sel) y = details(ui, it, x, y, w);
        }
        return y;
    }

    private int details(Ui ui, RecordingLibrary.Item it, int x, int y, int w) {
        int bw = (w - 8) / 3;
        ui.button(new Rect(x, y, bw, 14), "Play", () -> Util.getOperatingSystem().open(it.path()));
        ui.button(new Rect(x + bw + 4, y, bw, 14), "Rename", () -> {
            libMessage = RecordingLibrary.rename(it, rename.get());
            if (libMessage == null) { libMessage = "Renamed"; selected = null; reload(); }
        });
        ui.button(new Rect(x + 2 * (bw + 4), y, bw, 14), confirmDelete ? "Really?" : "Delete", confirmDelete, () -> {
            if (!confirmDelete) { confirmDelete = true; libMessage = "Click \"Really?\" to delete " + it.name() + " for good. This can't be undone."; return; }
            libMessage = RecordingLibrary.delete(it);
            if (libMessage == null) libMessage = "Deleted " + it.name();
            selected = null;
            confirmDelete = false;
            reload();
        });
        y += 18;
        ui.input(new Rect(x, y, w, 16), rename);
        return y + 22;
    }

    /** Thumbnail texture, made by FFmpeg in the background and uploaded on the render thread. */
    private Identifier thumb(Path ff, Path video) {
        Identifier id = thumbs.get(video);
        if (id != null || ff == null || thumbRequested.putIfAbsent(video, true) != null) return id;
        CompletableFuture.supplyAsync(() -> RecordingLibrary.ensureThumb(ff, video)).thenAccept(png -> {
            if (png == null) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            mc.execute(() -> {
                try (InputStream in = Files.newInputStream(png)) {
                    NativeImage img = NativeImage.read(in);
                    Identifier tid = Identifier.of("craftphone", "rec_thumb/" + Integer.toHexString(video.toString().hashCode()));
                    mc.getTextureManager().registerTexture(tid, new NativeImageBackedTexture(tid::toString, img));
                    thumbs.put(video, tid);
                } catch (Exception ignored) { }
            });
        });
        return null;
    }

    // ---- Settings ----

    private int settings(Ui ui, int x, int y, int w) {
        Theme t = ui.theme;
        RecordingSettings s = s();
        Path ff = RecordingStudio.ffmpeg();
        ui.text("FFmpeg", x, y, t.text());
        y += 11;
        y += ui.wrapped(ff == null ? Ffmpeg.INSTALL_HELP : "Using " + ff, x, y, w, ff == null ? t.danger() : t.muted()) + 2;
        ui.input(new Rect(x, y, w - 40, 16), ffmpegPath);
        ui.button(new Rect(x + w - 36, y, 36, 16), "Save", () -> {
            String p = ffmpegPath.get().strip();
            if (!p.isEmpty() && Ffmpeg.validate(p) == null) { settingsMessage = "That is not a path to ffmpeg.exe"; return; }
            s.ffmpegPath = p;
            RecordingStudio.save();
            settingsMessage = "Saved";
            RecordingStudio.checkEncoders();
        });
        y += 20;
        ui.button(new Rect(x, y, w, 14), RecordingStudio.checking() ? "Testing..." : "Test encoders", () -> RecordingStudio.checkEncoders());
        y += 17;
        y += ui.wrapped(RecordingStudio.encoderStatus(), x, y, w, t.muted()) + 4;
        if (settingsMessage != null) y += ui.wrapped(settingsMessage, x, y, w, t.accent()) + 2;

        ui.toggle(new Rect(x, y, w, 16), "Allow scaling up", s.allowScaling, () -> { s.allowScaling = !s.allowScaling; RecordingStudio.save(); });
        y += 18;
        y += ui.wrapped("Off: a preset bigger than the game window is not offered. On: the picture is enlarged and the file says \"scaled\", never \"native\".", x, y, w, t.muted()) + 4;

        ui.text("Advanced", x, y, t.text());
        y += 12;
        List<String> encs = new ArrayList<>(List.of("auto"));
        encs.addAll(RecordingStudio.verified());
        y = cycle(ui, x, y, w, "Encoder", s.encoder.isEmpty() ? "auto" : s.encoder, () -> { String n = next(encs.toArray(String[]::new), s.encoder.isEmpty() ? "auto" : s.encoder); s.encoder = n.equals("auto") ? "" : n; save(); });
        y = cycle(ui, x, y, w, "Codec", s.codec.isEmpty() ? "preset" : s.codec, () -> { String n = next(new String[]{"preset", "H264", "HEVC", "AV1"}, s.codec.isEmpty() ? "preset" : s.codec); s.codec = n.equals("preset") ? "" : n; save(); });
        y = cycle(ui, x, y, w, "Video bitrate", s.bitrateKbps == 0 ? "preset" : s.bitrateKbps / 1000 + " Mbps", () -> { s.bitrateKbps = nextInt(new int[]{0, 5000, 10000, 20000, 40000, 80000, 120000}, s.bitrateKbps); save(); });
        y = cycle(ui, x, y, w, "Frame rate", s.fps == 0 ? "preset" : s.fps + " fps", () -> { s.fps = nextInt(new int[]{0, 24, 30, 48, 60}, s.fps); save(); });
        y = cycle(ui, x, y, w, "Audio codec", s.audioCodec.equals("libopus") ? "Opus" : "AAC", () -> { s.audioCodec = s.audioCodec.equals("aac") ? "libopus" : "aac"; save(); });
        y = cycle(ui, x, y, w, "Audio bitrate", s.audioKbps + " kbps", () -> { s.audioKbps = nextInt(new int[]{128, 192, 256, 320}, s.audioKbps); save(); });
        y = cycle(ui, x, y, w, "File", s.container.equals("mkv") ? "MKV" : "MP4 (from crash-safe MKV)", () -> { s.container = s.container.equals("mp4") ? "mkv" : "mp4"; save(); });

        ui.text("Sound", x, y + 2, t.text());
        y += 14;
        List<String> devs = RecordingStudio.audioDevices();
        ui.toggle(new Rect(x, y, w, 16), "Game audio", s.gameAudio, () -> { s.gameAudio = !s.gameAudio; save(); });
        y += 18;
        List<String> from = new java.util.ArrayList<>(List.of("", "*"));
        from.addAll(devs);
        y = cycle(ui, x, y, w, "From", s.gameAudioDevice.isEmpty() ? "this game only" : s.gameAudioDevice.equals("*") ? "everything you hear" : s.gameAudioDevice,
                () -> { s.gameAudioDevice = next(from.toArray(String[]::new), s.gameAudioDevice); save(); });
        if (s.gameAudio && s.gameAudioDevice.length() <= 1) y += ui.wrapped((s.gameAudioDevice.isEmpty() ? "Other programs and web pages in the phone's browser are not recorded. " : "Records every program: music, other voice chats, notifications. ")
                + "In a call, the voices are part of this sound: they are recorded once, only with everyone's OK and \"Call audio\" on; otherwise this track stays silent. "
                + "Voices from a voice chat mod are in it too: ask those players first.", x, y, w, t.muted()) + 2;
        ui.toggle(new Rect(x, y, w, 16), "Microphone", s.micAudio, () -> { s.micAudio = !s.micAudio; save(); });
        y += 18;
        y = cycle(ui, x, y, w, "Mic", s.micDevice.isEmpty() ? "choose" : s.micDevice, () -> { if (!devs.isEmpty()) { s.micDevice = next(devs.toArray(String[]::new), s.micDevice); save(); } });
        ui.toggle(new Rect(x, y, w, 16), "Call audio (needs everyone's OK)", s.callAudio, () -> { s.callAudio = !s.callAudio; save(); });
        y += 18;
        ui.toggle(new Rect(x, y, w, 16), "Separate audio tracks", s.separateTracks, () -> { s.separateTracks = !s.separateTracks; save(); });
        y += 20;

        ui.text("Privacy", x, y, t.text());
        y += 12;
        ui.toggle(new Rect(x, y, w, 16), "Black out notifications", s.excludeNotifications, () -> { s.excludeNotifications = !s.excludeNotifications; save(); });
        y += 18;
        ui.toggle(new Rect(x, y, w, 16), "Hide message text", s.hideMessageContents, () -> { s.hideMessageContents = !s.hideMessageContents; save(); });
        y += 18;
        ui.toggle(new Rect(x, y, w, 16), "Black out my camera preview", s.excludeSelfView, () -> { s.excludeSelfView = !s.excludeSelfView; save(); });
        y += 18;
        ui.toggle(new Rect(x, y, w, 16), "Phone: only one app", s.onlySelectedApp, () -> { s.onlySelectedApp = !s.onlySelectedApp; save(); });
        y += 18;
        String[] apps = dev.craftphone.app.AppRegistry.all().stream().map(dev.craftphone.app.AppInfo::id).toArray(String[]::new);
        y = cycle(ui, x, y, w, "App", s.selectedApp.isEmpty() ? "choose" : s.selectedApp, () -> { s.selectedApp = next(apps, s.selectedApp); save(); });
        y += ui.wrapped("Recordings stay on this computer. Nothing is uploaded.", x, y, w, t.muted()) + 4;

        ui.text("Storage", x, y, t.text());
        y += 12;
        y += ui.wrapped(RecordingStudio.folder().toString(), x, y, w, t.muted()) + 2;
        ui.input(new Rect(x, y, w - 40, 16), folder);
        ui.button(new Rect(x + w - 36, y, 36, 16), "Save", () -> {
            String f = folder.get().strip();
            String err = f.isEmpty() ? null : RecordingStudio.checkFolder(f);
            if (err != null) { settingsMessage = err; return; }
            s.folder = f;
            save();
            settingsMessage = "Folder saved";
        });
        y += 20;
        y = cycle(ui, x, y, w, "Stop below", s.minFreeGb + " GB free", () -> { s.minFreeGb = nextInt(new int[]{1, 2, 5, 10, 20}, s.minFreeGb); save(); });
        ui.toggle(new Rect(x, y, w, 16), "Auto-delete old (not renamed)", s.autoCleanup, () -> { s.autoCleanup = !s.autoCleanup; save(); });
        y += 18;
        if (s.autoCleanup) y = cycle(ui, x, y, w, "Keep", s.keepDays + " days", () -> { s.keepDays = nextInt(new int[]{7, 14, 30, 90, 365}, s.keepDays); save(); });
        return y;
    }

    private static void save() { RecordingStudio.save(); }

    private static int cycle(Ui ui, int x, int y, int w, String label, String value, Runnable action) {
        Rect r = new Rect(x, y, w, 16);
        ui.row(r, label, null, ui.trim(value, w - ui.font.getWidth(label) - 24), action);
        return y + 18;
    }

    private static String next(String[] options, String current) {
        for (int i = 0; i < options.length; i++) if (options[i].equals(current)) return options[(i + 1) % options.length];
        return options[0];
    }

    private static int nextInt(int[] options, int current) {
        for (int i = 0; i < options.length; i++) if (options[i] == current) return options[(i + 1) % options.length];
        return options[0];
    }

    static String time(long ms) { long s = ms / 1000; return String.format("%02d:%02d", s / 60, s % 60); }

    static String mb(long bytes) { return bytes >= 1L << 30 ? String.format("%.2f GB", bytes / 1073741824.0) : String.format("%.1f MB", bytes / 1048576.0); }
}
