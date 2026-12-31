package dev.craftphone.record;

import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.CameraFeed;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Glue between the Recording Studio app, settings, FFmpeg and the {@link Recorder}: encoder checks, starting with the
 * chosen preset, the hotkey, call-recording consent and the "saved" notification. Client thread unless noted.
 */
public final class RecordingStudio {
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static JsonStore<RecordingSettings> store;
    private static KeyBinding key;

    // Encoder checks: everything listed by FFmpeg, and those that really encoded (1 s at 1080p, and at 4K).
    private static volatile Set<String> listed = Set.of(), verified = Set.of(), verified4k = Set.of();
    private static volatile String encoderStatus = "Not checked yet";
    private static volatile boolean checking;
    private static volatile List<String> audioDevices = List.of();
    private static volatile String message;
    private static volatile boolean pendingCallStart;
    private static String wantedMode; // of the recording that starts next
    /** The Camera app's videos: what the phone's camera sees. Not one of the player's settings. */
    public static final String CAMERA = "CAMERA";
    public static final String NO_SOUND = "No sound:";
    private static final String CAMERA_CLOSED = "The camera was closed";

    /** Tests: replaces the audio tracks built from settings (synthetic sources only). */
    public static volatile Supplier<List<Recorder.Track>> testTracks;

    private RecordingStudio() {}

    public static void init(KeyBinding.Category category) {
        key = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.record",
                net.minecraft.client.util.InputUtil.Type.KEYSYM, org.lwjgl.glfw.GLFW.GLFW_KEY_F9, category));
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.attachElementAfter(
                net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CHAT,
                net.minecraft.util.Identifier.of("craftphone", "recording"), new RecordingIndicator());
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(RecordingStudio::tick);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(c -> { Recorder r = Recorder.active(); if (r != null) r.stop("Game closing"); });
        PhoneOS.get().backend().addListener(CallConsent::onEvent);
        CompletableFuture.runAsync(() -> RecordingLibrary.recover(folder(), ffmpeg())); // MKVs left by a crash become "recovered"
    }

    public static RecordingSettings settings() {
        if (store == null) store = PhoneOS.get().store("recording", RecordingSettings.class, RecordingSettings::new);
        return store.get();
    }

    public static void save() { if (store != null) store.save(); }

    public static Path folder() {
        String f = settings().folder;
        if (f != null && !f.isBlank()) {
            try { Path p = Path.of(f.strip()); if (p.isAbsolute()) return p; } catch (Exception ignored) { }
        }
        return MinecraftClient.getInstance().runDirectory.toPath().resolve("recordings");
    }

    /** Validates a folder typed by the user: absolute, and a directory we can create and write to. Null if fine. */
    public static String checkFolder(String f) {
        try {
            Path p = Path.of(f.strip());
            if (!p.isAbsolute()) return "Use a full path, e.g. D:\\Videos\\PhoneOS";
            Files.createDirectories(p);
            if (!Files.isDirectory(p) || !Files.isWritable(p)) return "Can't write to that folder";
            return null;
        } catch (Exception e) { return "Not a usable folder: " + e.getMessage(); }
    }

    public static Path ffmpeg() { return Ffmpeg.locate(settings().ffmpegPath); }

    public static Set<String> listed() { return listed; }
    public static Set<String> verified() { return verified; }
    public static Set<String> verified4k() { return verified4k; }
    public static String encoderStatus() { return encoderStatus; }
    public static boolean checking() { return checking; }
    public static List<String> audioDevices() { return audioDevices; }
    public static String message() { return message; }
    public static void setMessage(String m) { message = m; }

    /** Lists encoders, then test-encodes 1 second with each candidate (in the background). */
    public static CompletableFuture<Void> checkEncoders() {
        if (checking) return CompletableFuture.completedFuture(null);
        Path ff = ffmpeg();
        if (ff == null) { encoderStatus = Ffmpeg.INSTALL_HELP; return CompletableFuture.completedFuture(null); }
        checking = true;
        encoderStatus = "Testing encoders...";
        return CompletableFuture.runAsync(() -> {
            try {
                Set<String> all = Ffmpeg.parseEncoders(Ffmpeg.run(List.of(ff.toString(), "-hide_banner", "-encoders"), 20).out());
                listed = all;
                Set<String> ok = new LinkedHashSet<>(), ok4k = new LinkedHashSet<>();
                List<String> report = new ArrayList<>();
                for (List<String> family : RecordingPlan.ENCODERS.values()) for (String enc : family) {
                    if (!all.contains(enc)) continue;
                    boolean works = Ffmpeg.run(RecordingPlan.testArgs(ff.toString(), enc, 1920, 1080), 30).ok();
                    if (works) {
                        ok.add(enc);
                        if (Ffmpeg.run(RecordingPlan.testArgs(ff.toString(), enc, 3840, 2160), 60).ok()) ok4k.add(enc);
                    }
                    report.add(enc + (works ? ok4k.contains(enc) ? " OK (4K OK)" : " OK" : " failed"));
                }
                verified = ok;
                verified4k = ok4k;
                encoderStatus = String.join(", ", report);
                List<String> devices = Ffmpeg.parseDshowAudio(Ffmpeg.run(List.of(ff.toString(), "-hide_banner", "-list_devices", "true", "-f", "dshow", "-i", "dummy"), 15).out());
                audioDevices = devices;
                LOG.info("[PhoneOS] Encoders: {}; audio devices: {}", encoderStatus, devices);
            } catch (Exception e) {
                encoderStatus = "Encoder check failed: " + e.getMessage();
            } finally {
                checking = false;
            }
        });
    }

    // ---- start / stop ----

    /**
     * During a call every recording needs everyone's consent, whatever the mode: faces show on the phone, the HUD and
     * in full screen, and voices are in the speaker sound.
     */
    public static boolean inCall() { return PhoneOS.get().calls().state() == dev.craftphone.voice.CallManager.State.IN_CALL; }

    /** Voices of a call may be in the game's sound: from the moment we call someone (their audio can beat the "answered" event). */
    private static boolean callAudible() {
        return switch (PhoneOS.get().calls().state()) { case IDLE, INCOMING -> false; case OUTGOING, IN_CALL -> true; };
    }

    /** Starts (or asks the call for consent first). Returns a message for the user. */
    public static String start() { return start(settings().mode); }

    public static String start(String mode) {
        if (Recorder.active() != null) return "Already recording";
        wantedMode = mode;
        if (inCall()) {
            ConsentState c = CallConsent.state();
            if (c == null || !c.everyoneAgreed()) {
                pendingCallStart = true;
                CallConsent.request();
                return message = "Asking everyone in the call for permission to record...";
            }
            CallConsent.send("started"); // the server checks everyone agreed, then tells everyone; we start on its answer
            return message = "Starting...";
        }
        return message = begin(-1);
    }

    /** Called when the server confirmed (call recordings) or directly. Returns a status message. */
    static String begin(long callId) {
        pendingCallStart = false;
        MinecraftClient mc = MinecraftClient.getInstance();
        RecordingSettings s = settings();
        String mode = wantedMode;
        boolean camera = mode.equals(CAMERA);
        if (camera && !cameraOpen()) return CAMERA_CLOSED; // the call's consent came too late
        Path ff = ffmpeg();
        if (ff == null) return Ffmpeg.INSTALL_HELP;
        if (verified.isEmpty()) { checkEncoders(); return "Checking which encoders work - try again in a few seconds."; }
        FrameGrabber.Source src = FrameGrabber.source(mc, s, mode);
        if (src == null) return switch (mode) {
            case "PHONE" -> "Open the phone (and the selected app) to record it.";
            case "CALL" -> "No video call is showing.";
            case CAMERA -> "The camera is still starting.";
            default -> "Nothing to record yet.";
        };
        RecordingPlan.Preset p = camera ? RecordingPlan.Preset.NATIVE : preset(s); // the camera chooses its own size
        String why = RecordingPlan.unavailable(p, verified, verified4k, src.w(), src.h(), s.allowScaling);
        if (why != null) return p.label + ": " + why;
        String[] reason = new String[1];
        RecordingPlan.Output out = RecordingPlan.output(src.w(), src.h(), p.width, p.height, s.allowScaling, reason);
        int fps = s.fps > 0 ? s.fps : p.fps;
        RecordingPlan.Codec codec = s.codec.isBlank() ? p.codec : RecordingPlan.Codec.valueOf(s.codec);
        String encoder = !s.encoder.isBlank() && verified.contains(s.encoder) ? s.encoder : RecordingPlan.pickEncoder(codec, verified);
        int kbps = s.bitrateKbps > 0 ? s.bitrateKbps : p.bitrateKbps > 0 ? p.bitrateKbps
                : Math.max(2000, (int) ((long) out.outW() * out.outH() * fps / 12_500)); // about 0.08 bits per pixel
        List<Recorder.Track> tracks;
        String silent = "";
        try { tracks = testTracks != null ? testTracks.get() : tracks(s, ff, callId >= 0, s.gameAudio || camera); }
        catch (IllegalArgumentException e) {
            if (!camera || s.gameAudio) return e.getMessage();
            silent = " " + NO_SOUND + " " + e.getMessage(); // the player asked for a video, not for its sound
            try { tracks = tracks(s, ff, callId >= 0, false); } catch (IllegalArgumentException again) { return again.getMessage(); }
        }
        Path dir = folder();
        String base = "PhoneOS_" + LocalDateTime.now().format(NAME);
        for (int i = 2; Files.exists(dir.resolve(base + ".mp4")) || Files.exists(dir.resolve(base + ".mkv")); i++) base = "PhoneOS_" + LocalDateTime.now().format(NAME) + "_" + i;
        String desc = "PhoneOS Recording Studio | " + out.label() + " | " + modeLabelOf(mode) + " | " + fps + " fps | " + encoder
                + (tracks.isEmpty() ? " | no audio" : " | audio: " + String.join(", ", tracks.stream().map(Recorder.Track::name).toList()));
        try {
            Recorder r = Recorder.start(new Recorder.Session(ff.toString(), out, fps, encoder, kbps, p.speed, s.audioCodec, s.audioKbps, tracks,
                    dir, base, s.container.equals("mp4"), mode, callId, (long) s.minFreeGb << 30, desc));
            RecordingRegions.setHideMessages(s.hideMessageContents);
            r.onFinish(RecordingStudio::finished);
            if (mode.equals("FULL") && mc.currentScreen instanceof dev.craftphone.ui.PhoneScreen) mc.setScreen(null); // record the game, not the phone
            return "Recording: " + out.label() + silent;
        } catch (Exception e) {
            for (Recorder.Track t : tracks) for (AudioSources.Source src2 : t.sources()) src2.close();
            return "Could not start: " + e.getMessage();
        }
    }

    public static RecordingPlan.Preset preset(RecordingSettings s) {
        try { return RecordingPlan.Preset.valueOf(s.preset); } catch (Exception e) { return RecordingPlan.Preset.HQ_1080; }
    }

    public static String modeLabelOf(String mode) {
        return switch (mode) {
            case "FULL_WITH_PHONE" -> "Minecraft screen with phone";
            case "PHONE" -> "Phone window only";
            case "CALL" -> "Video call only";
            case CAMERA -> "Phone camera";
            default -> "Minecraft screen";
        };
    }

    private static List<Recorder.Track> tracks(RecordingSettings s, Path ff, boolean consented, boolean gameAudio) {
        List<AudioSources.Source> sources = new ArrayList<>();
        String device = s.gameAudio ? s.gameAudioDevice : ""; // the Camera's own choice is never more than this game's sound
        boolean voices = s.callAudio && consented, loopback = gameAudio && device.length() <= 1;
        if (loopback) sources.add(LoopbackSource.open(device.equals("*"), () -> voices || !callAudible()));
        else if (gameAudio) sources.add(AudioSources.FfmpegSource.dshow("Game audio", ff.toString(), device));
        if (s.micAudio && !s.micDevice.isBlank()) sources.add(AudioSources.FfmpegSource.dshow("Microphone", ff.toString(), s.micDevice));
        if (voices && !loopback) sources.add(new AudioSources.CallSource()); // never without everyone's consent; loopback has the voices already
        if (sources.isEmpty()) return List.of();
        if (s.separateTracks) return sources.stream().map(src -> new Recorder.Track(src.name(), List.of(src))).toList();
        return List.of(new Recorder.Track(sources.size() == 1 ? sources.get(0).name() : "Mix", sources));
    }

    private static void finished(Recorder r) {
        MinecraftClient.getInstance().execute(() -> {
            RecordingRegions.setHideMessages(false);
            if (r.session().callId() >= 0) CallConsent.send("stopped");
            Path p = r.result();
            message = r.error() != null ? "Problem: " + r.error() + (p != null ? " (kept " + p.getFileName() + ")" : "")
                    : (r.stopReason() == null ? "" : r.stopReason() + ". ") + "Saved " + (p == null ? "" : p.getFileName());
            PhoneOS.get().notify("recorder", r.error() != null ? "Recording problem" : "Recording saved", message, null);
            if (settings().autoCleanup) CompletableFuture.runAsync(() -> RecordingLibrary.cleanup(folder(), settings().keepDays));
        });
    }

    public static void togglePause() {
        Recorder r = Recorder.active();
        if (r == null) return;
        if (r.state() == Recorder.State.PAUSED) r.resume(); else r.pause();
    }

    public static void stop() { Recorder r = Recorder.active(); if (r != null) r.stop(null); }

    /** Minecraft's frame limit, lower while the graphics card encodes a recording. */
    public static int frameLimit(int wanted) {
        Recorder r = Recorder.active();
        return r == null || !settings().slowGame ? wanted : Math.min(wanted, r.gameFps());
    }

    static boolean pendingCallStart() { return pendingCallStart; }
    static void cancelPending(String why) { if (pendingCallStart) { pendingCallStart = false; message = why; } }

    /** Like on a real phone, a video ends when the Camera app is left, the phone is locked or put away. Until then the phone stays awake. */
    private static void watchCamera() {
        Recorder r = Recorder.active();
        boolean waiting = r == null && pendingCallStart && wantedMode.equals(CAMERA); // for the call's consent
        if (!waiting && (r == null || !r.session().mode().equals(CAMERA))) return;
        if (cameraOpen()) { PhoneOS.get().touch(); CameraFeed.keepOn(); }
        else if (waiting) { cancelPending(CAMERA_CLOSED); CallConsent.send("stopped"); } // takes the question back
        else r.stop(CAMERA_CLOSED);
    }

    private static boolean cameraOpen() {
        PhoneOS os = PhoneOS.get();
        boolean inHand = dev.craftphone.hold.HeldPhoneController.get().hold().visible() || MinecraftClient.getInstance().currentScreen instanceof dev.craftphone.ui.PhoneScreen;
        return inHand && "camera".equals(os.currentId()) && !os.locked();
    }

    private static void tick(MinecraftClient mc) {
        while (key != null && key.wasPressed()) {
            if (Recorder.active() != null) stop();
            else message = start();
        }
        CallConsent.tick();
        watchCamera();
        // Minecraft drops to 30 FPS after a minute without input ("AFK" limit); a 60 fps recording would stutter.
        if (Recorder.active() != null) mc.getInactivityFpsLimiter().onInput();
    }
}
