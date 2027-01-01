package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.record.AudioSources;
import dev.craftphone.record.Ffmpeg;
import dev.craftphone.record.FrameGrabber;
import dev.craftphone.record.MediaProbe;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingIndicator;
import dev.craftphone.record.RecordingLibrary;
import dev.craftphone.record.RecordingRegions;
import dev.craftphone.record.RecordingSettings;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Recording Studio in a real world: 4K60 NVENC with real audio devices, 1080p30 software, A/V sync, pause, phone
 * window, call region, killed FFmpeg + recovery, game FPS with and without recording. Verified with ffprobe.
 */
final class RecordingCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private Path ff, probe;

    RecordingCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx;
        this.check = check;
        this.log = log;
    }

    private void waitFor(BooleanSupplier cond, int maxTicks) { for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick(); }

    /** Real gameplay for ms: the camera turns and note blocks play (heard through the speakers). */
    private void play(long ms) {
        long end = System.currentTimeMillis() + ms;
        int tick = 0;
        while (System.currentTimeMillis() < end) {
            int t = tick++;
            ctx.runOnClient(c -> {
                if (c.player != null) { c.player.setYaw(c.player.getYaw() + 2.5f); c.player.setPitch((float) Math.sin(t / 15.0) * 20); }
                if (t % 10 == 0) c.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1f, 1f));
            });
            ctx.waitTick();
        }
    }

    private double fps(long ms) {
        long f0 = ctx.computeOnClient(c -> FrameGrabber.frames()), t0 = System.nanoTime();
        play(ms);
        return (ctx.computeOnClient(c -> FrameGrabber.frames()) - f0) / ((System.nanoTime() - t0) / 1e9);
    }

    private void settings(Consumer<RecordingSettings> s) {
        ctx.runOnClient(c -> { RecordingSettings d = new RecordingSettings(); s.accept(d); copy(d, RecordingStudio.settings()); });
    }

    private static void copy(RecordingSettings from, RecordingSettings to) {
        for (var f : RecordingSettings.class.getFields()) try { f.set(to, f.get(from)); } catch (IllegalAccessException e) { throw new RuntimeException(e); }
    }

    private Recorder start() {
        String msg = ctx.computeOnClient(c -> RecordingStudio.start());
        log.accept("  start: " + msg);
        Recorder r = ctx.computeOnClient(c -> Recorder.active());
        check.accept(r != null, "recording started (" + msg + ")");
        waitFor(() -> r.clockNanos() > 100_000_000 || !r.isActive(), 400); // FFmpeg starts in the background; the clock can show a few milliseconds before that
        return r;
    }

    private Path stop(Recorder r) {
        ctx.runOnClient(c -> RecordingStudio.stop());
        waitFor(() -> !r.isActive(), 1200);
        check.accept(!r.isActive(), "recording finished");
        Recorder.Stats st = r.stats();
        log.accept("  stats: frames " + st.framesWritten() + ", repeated " + st.duplicated() + ", dropped " + st.dropped() + (r.error() == null ? "" : ", error " + r.error()));
        return r.result();
    }

    private String streams(Path p) throws Exception {
        String s = MediaProbe.streams(probe, p);
        for (String line : s.split("\\R")) log.accept("  ffprobe: " + line);
        return s;
    }

    void run() throws Exception {
        ff = Ffmpeg.locate(null);
        if (ff == null) { log.accept("SKIP recording checks: FFmpeg not installed"); return; }
        probe = Ffmpeg.ffprobe(ff);
        ctx.runOnClient(c -> {
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.options.getEnableVsync().setValue(false);
            c.options.getMaxFps().setValue(260); // unlimited, so FPS shows the real cost of recording
            if (HeldPhoneController.get().hold().state() != PhoneHold.State.STORED) HeldPhoneController.get().hold().forceStore();
        });
        ctx.setScreen(() -> null);
        ctx.waitTicks(10);
        RecordingStudio.checkEncoders().join();
        log.accept("Encoders: " + RecordingStudio.encoderStatus());
        log.accept("DirectShow audio devices: " + RecordingStudio.audioDevices());
        check.accept(RecordingStudio.verified().contains("libx264"), "software x264 verified by a 1-second test encode");
        Path dir = ctx.computeOnClient(c -> RecordingStudio.folder());
        int baseW = ctx.computeOnClient(c -> c.getWindow().getFramebufferWidth()), baseH = ctx.computeOnClient(c -> c.getWindow().getFramebufferHeight());

        // ---- (a) + (h): native 4K60 with NVENC, real audio devices; FPS with and without ----
        ctx.getInput().resizeWindow(3840, 2160);
        ctx.waitTicks(20);
        int fw = ctx.computeOnClient(c -> c.getWindow().getFramebufferWidth()), fh = ctx.computeOnClient(c -> c.getWindow().getFramebufferHeight());
        log.accept("Framebuffer after resize: " + fw + "x" + fh);
        double fpsIdle = fps(5000);
        List<String> devices = RecordingStudio.audioDevices();
        String mic = devices.stream().filter(d -> d.toLowerCase().contains("microphone")).findFirst().orElse("");
        boolean hevc = RecordingStudio.verified4k().contains("hevc_nvenc");
        settings(s -> {
            s.mode = "FULL";
            s.preset = "SMOOTH_4K";
            s.encoder = hevc ? "hevc_nvenc" : "h264_nvenc";
            s.gameAudio = true; // this game only
            s.micAudio = !mic.isEmpty(); s.micDevice = mic;
            s.callAudio = false;
            s.separateTracks = true;
        });
        Recorder r = start();
        check.accept(r.session().out().label().equals("Native 4K (3840x2160)"), "4K label is honest: " + r.session().out().label());
        ctx.takeScreenshot("craftphone-rec-01-recording-4k");
        play(1000);
        Recorder.Stats early = r.stats();
        log.accept("  after the first second: repeated " + early.duplicated() + ", dropped " + early.dropped() + " (FFmpeg and the encoder starting)");
        double fpsRec = fps(9_000);
        Path k4 = stop(r);
        long still = r.stats().duplicated() - early.duplicated(), pictures = r.stats().framesWritten() - early.framesWritten();
        check.accept(still < pictures / 4, "the 4K video moves: " + still + " of " + pictures + " pictures after the first second are repeats");
        double fpsIdle2 = fps(5000);
        log.accept(String.format("PERF game FPS at 3840x2160: %.1f / %.1f without recording (before / after), %.1f while recording 4K60 (%s)", fpsIdle, fpsIdle2, fpsRec, r.session().encoder()));
        String info = streams(k4);
        check.accept(info.contains("width=3840") && info.contains("height=2160") && info.contains("r_frame_rate=60/1")
                && info.contains(hevc ? "codec_name=hevc" : "codec_name=h264"), "4K60 file: 3840x2160, 60 fps, " + r.session().encoder());
        double d4 = MediaProbe.duration(probe, k4);
        check.accept(Math.abs(d4 - 10) < 1.0, "4K duration about 10 s (" + d4 + ")");
        check.accept(info.contains("tag:COMMENT=PhoneOS Recording Studio \\| Native 4K (3840x2160)"), "metadata says native 4K only because the source was 3840x2160");
        int track = 0;
        for (String name : new String[]{"Game audio (this game only)", mic.isEmpty() ? null : "Microphone (" + mic + ")"}) {
            if (name == null) continue;
            double[] v = MediaProbe.volume(ff, k4, track++);
            log.accept(String.format("AUDIO %s: mean %.1f dB, max %.1f dB -> %s", name, v[0], v[1], v[1] > -50 ? "has sound" : "silent"));
        }

        // ---- (b): 1080p30 software x264 ----
        ctx.getInput().resizeWindow(1920, 1080);
        ctx.waitTicks(20);
        settings(s -> { s.mode = "FULL"; s.preset = "HQ_1080"; s.encoder = "libx264"; s.fps = 30; });
        r = start();
        play(5000);
        Path x264 = stop(r);
        info = streams(x264);
        check.accept(info.contains("codec_name=h264") && info.contains("width=1920") && info.contains("height=1080") && info.contains("r_frame_rate=30/1"), "1080p30 libx264 file");
        byte[] x264Hash = sha(x264);

        // ---- (e): A/V sync, a flash and a beep on the recording clock ----
        RecordingStudio.testTracks = () -> List.of(new Recorder.Track("Test tone", List.of(new AudioSources.BeepSource(100))));
        RecordingIndicator.testFlash = true;
        ctx.runOnClient(c -> { if (c.player != null) c.player.setPitch(70); }); // look at the ground: a bright sky must not look like a flash
        settings(s -> { s.mode = "FULL"; s.preset = "HQ_1080"; s.encoder = "h264_nvenc"; s.fps = 60; });
        r = start();
        ctx.waitTicks(120); // camera still for this one
        Path sync = stop(r);
        RecordingIndicator.testFlash = false;
        List<Double> off = MediaProbe.offsetsMs(MediaProbe.flashOnsets(ff, sync), MediaProbe.soundOnsets(ff, sync));
        log.accept("SYNC offsets ms (+ = sound after picture): " + off);
        check.accept(off.size() >= 4 && off.stream().allMatch(o -> Math.abs(o) <= 50), "A/V in sync within 50 ms over " + off.size() + " flashes");

        // ---- game sound: the right moment, and nothing from other programs ----
        RecordingStudio.testTracks = null;
        if (GameSoundCheck.MUTED) log.accept("SKIP game sound in a recording: the game is muted");
        else {
            settings(d -> { d.mode = "FULL"; d.preset = "HQ_1080"; d.encoder = "h264_nvenc"; d.fps = 60; d.gameAudio = true; });
            r = start();
            GameSoundCheck sound = new GameSoundCheck(ctx, r);
            sound.verify(ff, stop(r), check, log);
        }

        // ---- (d): pause / resume gives one continuous file ----
        settings(d -> { d.mode = "FULL"; d.preset = "HQ_1080"; d.encoder = "h264_nvenc"; d.fps = 60; });
        r = start();
        play(2000);
        ctx.runOnClient(c -> RecordingStudio.togglePause());
        play(2000);
        ctx.runOnClient(c -> RecordingStudio.togglePause());
        play(2000);
        Path paused = stop(r);
        double dp = MediaProbe.duration(probe, paused);
        long pf = MediaProbe.decodeFrames(ff, paused);
        log.accept("PAUSE 2 s + (2 s paused) + 2 s -> duration " + dp + " s, " + pf + " frames decoded");
        check.accept(Math.abs(dp - 4) < 0.4 && pf >= 220, "paused recording is one continuous 4 s file");

        // ---- (f): phone window only (live screen texture) and the call region ----
        ctx.runOnClient(c -> { PhoneOS.get().unlock(null); PhoneOS.get().open("notes"); PhoneOS.get().touch(); });
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> ctx.computeOnClient(c -> HeldPhoneController.get().hold().state() == PhoneHold.State.HELD), 40);
        ctx.waitTicks(10);
        settings(s -> { s.mode = "PHONE"; s.preset = "NATIVE"; s.encoder = "h264_nvenc"; });
        r = start();
        log.accept("  phone source: " + r.session().out().label() + " (live screen " + ctx.computeOnClient(c -> LiveScreen.target() == null ? "off" : LiveScreen.target().textureWidth + "x" + LiveScreen.target().textureHeight) + ")");
        ctx.takeScreenshot("craftphone-rec-02-phone-mode");
        play(3000);
        Path phone = stop(r);
        info = streams(phone);
        int k = ctx.computeOnClient(c -> LiveScreen.target().textureWidth) / LiveScreen.W;
        check.accept(k >= 4 && info.contains("width=" + LiveScreen.W * k) && info.contains("height=" + LiveScreen.H * k), "phone-window recording is exactly the phone screen, " + k + " pixels per unit");

        ctx.runOnClient(c -> RecordingRegions.setCallRect(new Rect(0, 14, LiveScreen.W, LiveScreen.H - 30), RecordingRegions.Surface.LIVE_SCREEN));
        settings(s -> { s.mode = "CALL"; s.preset = "NATIVE"; s.encoder = "h264_nvenc"; });
        r = start();
        play(2000);
        Path call = stop(r);
        ctx.runOnClient(c -> RecordingRegions.setCallRect(null, RecordingRegions.Surface.WINDOW));
        info = streams(call);
        check.accept(info.contains("width=" + LiveScreen.W * k) && info.contains("height=" + (LiveScreen.H - 30) * k), "call-region recording is the requested 144x274 area at " + k + "x");
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        ctx.waitTicks(20);

        // ---- (c): FFmpeg killed mid-recording ----
        settings(s -> { s.mode = "FULL"; s.preset = "HQ_1080"; s.encoder = "libx264"; s.fps = 30; });
        r = start();
        play(3000);
        long pid = r.ffmpegPid();
        ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
        Recorder crashed = r;
        waitFor(() -> !crashed.isActive(), 200);
        check.accept(crashed.state() == Recorder.State.FAILED, "killing FFmpeg stops the recording (" + crashed.error() + ")");
        long frames = MediaProbe.decodeFrames(ff, crashed.mkv());
        log.accept("CRASH killed FFmpeg (pid " + pid + ") after 3 s: MKV still decodes " + frames + " frames");
        check.accept(frames >= 45, "at most about half of the first three seconds is lost (the encoder and the last block)");
        int recovered = RecordingLibrary.recover(dir, ff);
        check.accept(recovered == 1, "next start recovers it as \"(recovered)\"");
        check.accept(RecordingLibrary.list(dir).stream().anyMatch(RecordingLibrary.Item::recovered), "library lists the recovered recording");
        check.accept(java.util.Arrays.equals(x264Hash, sha(x264)), "earlier recordings untouched");

        // ---- Library UI ----
        ctx.runOnClient(c -> { PhoneOS.get().open("recorder"); PhoneOS.get().touch(); });
        ctx.setScreen(dev.craftphone.ui.PhoneScreen::new);
        ctx.waitTicks(30);
        ctx.takeScreenshot("craftphone-rec-03-studio-record");
        Path thumb = RecordingLibrary.ensureThumb(ff, phone);
        check.accept(thumb != null && Files.size(thumb) > 0, "thumbnail made by FFmpeg");
        String renamed = RecordingLibrary.rename(new RecordingLibrary.Item(phone, Files.size(phone), 0, false), "Phone sample");
        check.accept(renamed == null && Files.exists(dir.resolve("Phone sample.mp4")), "rename keeps the extension");
        ctx.setScreen(() -> null);

        // Clean up: keep only the small phone sample.
        for (RecordingLibrary.Item it : RecordingLibrary.list(dir)) {
            if (!it.name().equals("Phone sample.mp4")) RecordingLibrary.delete(it);
            else log.accept("Kept sample: " + it.path() + " (" + it.size() / 1024 + " KB)");
        }
        ctx.getInput().resizeWindow(baseW, baseH);
        ctx.waitTicks(10);
    }

    private static byte[] sha(Path p) throws Exception { return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)); }
}
