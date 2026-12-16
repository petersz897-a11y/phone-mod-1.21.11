package dev.craftphone.video;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.onvoid.webrtc.client.AudioMode;
import dev.onvoid.webrtc.client.CameraOptions;
import dev.onvoid.webrtc.client.CustomVideo;
import dev.onvoid.webrtc.client.LocalCamera;
import dev.onvoid.webrtc.client.LocalVideo;
import dev.onvoid.webrtc.client.WebRtc;
import dev.onvoid.webrtc.media.video.NativeI420Buffer;
import dev.onvoid.webrtc.media.video.VideoDevice;
import dev.onvoid.webrtc.media.video.VideoFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;

/**
 * The video side of one call: our camera (or, in automated tests only, a synthetic pattern), adaptive quality, and
 * the transport to the other participants. Audio is not here: it stays on CraftPhone's voice relay
 * ({@link AudioRoute#CRAFTPHONE_VOICE}); the WebRTC runtime runs with a headless audio device and no audio tracks.
 * Thread-safe; nothing here blocks Minecraft's render thread.
 */
public final class VideoCall implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    static final long CAPTURE_STALL_NANOS = 2_500_000_000L;
    static final int CAMERA_OPEN_TIMEOUT_S = 10;

    /**
     * @param camera camera descriptor or name; null with a {@code synthetic} mode sends the test pattern (automated tests
     *               only); null without one sends no video (receive only)
     * @param quality profile id such as "HD@30"; the best offered choice at or below it is used
     */
    public record Config(long callId, long myId, JsonObject ice, String camera, CameraMode synthetic, String quality, boolean auto,
                         String codec, DoubleSupplier minecraftFrameMs) {}

    private final Config cfg;
    private final WebRtc rtc;
    private final MeshTransport transport;
    private final VideoFeed localFeed = new VideoFeed();
    private final ScheduledExecutorService sampler;
    private final String codec;
    private volatile LocalVideo track;
    private volatile CameraMonitor monitor;
    private volatile Thread pusher;
    private volatile boolean cameraOn = true, closed;
    private volatile String cameraName, message;
    private volatile CameraMode capture;
    private volatile List<VideoProfile.Choice> offered = List.of();
    private volatile QualityController quality;
    private volatile QualityController.Decision decision;
    private volatile int remotes;
    private volatile String lastLog = "";
    private int tick;
    private final Object closeLock = new Object();

    public VideoCall(Config cfg, VideoTransport.Signaller signaller) {
        if (!RtcSupport.available()) throw new IllegalStateException(RtcSupport.error());
        this.cfg = cfg;
        this.codec = RtcSupport.preferredCodec(cfg.codec());
        this.rtc = WebRtc.builder().audio(AudioMode.HEADLESS).hardwareVideoCodecs(true)
                .errorHandler(e -> LOG.warn("[CraftPhone] WebRTC: {}", e.toString())).build();
        this.transport = new MeshTransport(rtc, cfg.myId(), parseIce(cfg.ice()), signaller);
        this.sampler = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "CraftPhone-VideoStats"); t.setDaemon(true); return t; });
        try {
            rtc.media().devices().onChange(d -> {
                CameraMonitor m = monitor;
                if (m == null) return;
                List<String> present = new ArrayList<>();
                for (VideoDevice v : d.cameras()) { present.add(v.getDescriptor()); present.add(v.getName()); }
                if (m.devicesChanged(present)) cameraLost(m.reason());
            });
        } catch (RuntimeException e) { LOG.debug("device change listener: {}", e.toString()); }
        sampler.scheduleAtFixedRate(this::sample, 1, 1, TimeUnit.SECONDS);
        // Opening a webcam can block inside its driver (seen with a USB camera that stopped responding): do it on its
        // own thread so the call, voice and the other participants' video never wait for it.
        Thread opener = new Thread(() -> openCamera(cfg.camera(), cfg.quality()), "CraftPhone-CameraOpen");
        opener.setDaemon(true);
        opener.start();
        sampler.schedule(() -> {
            if (opener.isAlive()) message = "The camera is not responding (another app may be using it, or the USB device stopped). Voice continues; replug it and pick it again.";
        }, CAMERA_OPEN_TIMEOUT_S, TimeUnit.SECONDS);
    }

    static List<MeshTransport.Ice> parseIce(JsonObject ice) {
        List<MeshTransport.Ice> out = new ArrayList<>();
        if (ice == null || !ice.has("iceServers")) return out;
        for (JsonElement e : ice.getAsJsonArray("iceServers")) {
            JsonObject s = e.getAsJsonObject();
            List<String> urls = new ArrayList<>();
            for (JsonElement u : s.getAsJsonArray("urls")) urls.add(u.getAsString());
            out.add(new MeshTransport.Ice(urls, s.has("username") ? s.get("username").getAsString() : null,
                    s.has("credential") ? s.get("credential").getAsString() : null));
        }
        return out;
    }

    // ---- camera ----

    private synchronized void openCamera(String camera, String qualityId) {
        closeTrack();
        message = null;
        List<CameraMode> modes;
        VideoDevice device = null;
        if (camera == null && cfg.synthetic() == null) { cameraUnavailable("No camera selected"); return; }
        if (camera == null) {
            modes = List.of(cfg.synthetic());
            cameraName = "Test pattern (synthetic)";
        } else {
            device = RtcSupport.device(camera);
            if (device == null) { cameraUnavailable("Camera not found: " + camera); return; }
            modes = new ArrayList<>();
            for (var c : dev.onvoid.webrtc.media.MediaDevices.getVideoCaptureCapabilities(device)) modes.add(new CameraMode(c.width, c.height, c.frameRate));
            cameraName = device.getName();
        }
        offered = VideoProfile.offered(modes);
        VideoProfile.Choice sel = VideoProfile.pick(offered, qualityId);
        if (sel == null) { cameraUnavailable(cameraName + " reports no usable capture mode"); return; }
        List<VideoProfile.Choice> ladder = VideoProfile.ladder(offered, sel);
        boolean auto = quality == null ? cfg.auto() : quality.auto();
        quality = new QualityController(ladder, sel.capture(), ladder.size() - 1, auto);
        quality.setRemotes(Math.max(1, remotes));
        decision = quality.decision();
        capture = sel.capture();
        try {
            if (device == null) {
                CustomVideo v = rtc.media().customVideo("pattern");
                track = v;
                startPusher(v, sel.capture());
            } else {
                track = rtc.media().camera(CameraOptions.builder().device(device)
                        .resolution(sel.capture().width(), sel.capture().height()).frameRate(sel.capture().fps()).build());
            }
        } catch (RuntimeException e) {
            if (closed) return;
            cameraUnavailable("Could not open " + cameraName + ": " + e.getMessage() + " (on Windows, check Settings > Privacy > Camera)");
            return;
        }
        if (closed) { closeTrack(); return; } // the call ended while the camera was opening
        message = null;
        monitor = new CameraMonitor(camera);
        LocalVideo t = track;
        t.onFrame(localFeed::accept);
        t.onEnded(() -> { if (track == t && !closed) cameraLost("Camera stopped delivering video"); });
        cameraOn = true;
        transport.setLocalVideo(t);
        transport.apply(decision, codec);
        LOG.info("[CraftPhone] video: {} opened at {} (profile {}, codec {})", cameraName, capture, sel.label(), codec);
    }

    private void startPusher(CustomVideo v, CameraMode mode) {
        Thread t = new Thread(() -> {
            long period = 1_000_000_000L / Math.max(1, mode.fps()), next = System.nanoTime();
            int counter = 0;
            while (!Thread.currentThread().isInterrupted() && track == v) {
                NativeI420Buffer buf = NativeI420Buffer.allocate(mode.width(), mode.height());
                TestPattern.fillI420(buf.getDataY(), buf.getStrideY(), buf.getDataU(), buf.getStrideU(), buf.getDataV(), buf.getStrideV(),
                        mode.width(), mode.height(), counter++);
                VideoFrame f = new VideoFrame(buf, System.nanoTime());
                try { v.push(f); } catch (RuntimeException e) { break; } finally { f.release(); }
                next += period;
                long wait = next - System.nanoTime();
                if (wait > 0) try { Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000)); } catch (InterruptedException e) { break; }
                else next = System.nanoTime();
            }
        }, "CraftPhone-TestPattern");
        t.setDaemon(true);
        pusher = t;
        t.start();
    }

    private void closeTrack() {
        LocalVideo t = track;
        track = null;
        Thread p = pusher;
        pusher = null;
        if (p != null) { p.interrupt(); try { p.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        if (t != null) try { t.close(); } catch (RuntimeException e) { LOG.debug("closing camera: {}", e.toString()); }
        localFeed.clear();
    }

    private void cameraUnavailable(String why) {
        message = why;
        cameraOn = false;
        transport.setLocalVideo(null);
        LOG.warn("[CraftPhone] video: {}", why);
    }

    /** The camera went away mid-call: stop video, keep the call (voice is separate), tell the user. */
    private synchronized void cameraLost(String why) {
        if (closed || message != null && track == null) return;
        LOG.warn("[CraftPhone] video: {} ({}); voice continues", why, cameraName);
        closeTrack();
        cameraUnavailable(why + " - voice continues. Pick a camera to turn video back on.");
    }

    /** Camera on/off. Off closes the device (its light goes out) and sends nothing; on opens it again. */
    public synchronized void setCamera(boolean on) {
        if (closed || on == (cameraOn && track != null)) return;
        if (on) openCamera(cfg.camera() == null ? null : currentCamera(), currentQuality());
        else { closeTrack(); cameraOn = false; transport.setLocalVideo(null); }
    }

    private String selectedCamera;
    private String currentCamera() { return selectedCamera != null ? selectedCamera : cfg.camera(); }
    private String currentQuality() { return quality == null ? cfg.quality() : quality.ladder().get(quality.ladder().size() - 1).id(); }

    /** Switches to (or, after a disconnection, reselects) a camera. */
    public synchronized void selectCamera(String descriptor) {
        if (closed) return;
        selectedCamera = descriptor;
        openCamera(descriptor, currentQuality());
    }

    /** Picks a quality from {@link #offered()} (reopens the camera at the matching real mode). */
    public synchronized void setQuality(String id) {
        if (closed) return;
        openCamera(cfg.camera() == null ? null : currentCamera(), id);
    }

    public void setAuto(boolean auto) { QualityController q = quality; if (q != null) { q.setAuto(auto); decision = q.decision(); transport.apply(decision, codec); } }

    /**
     * Test hook: simulates the camera disappearing by closing the capture track underneath the call (as a driver
     * reset or unplug would end capture), without going through the camera-off button.
     */
    public void simulateCameraDisconnect() {
        LocalVideo t = track;
        if (t != null) t.close();
    }

    // ---- participants and signals ----

    public void syncParticipants(Set<Long> others) {
        remotes = others.size();
        QualityController q = quality;
        if (q != null) q.setRemotes(Math.max(1, others.size()));
        transport.sync(others);
        if (q != null) { decision = q.decision(); transport.apply(decision, codec); }
    }

    public void onSignal(long from, String kind, JsonObject payload) { transport.onSignal(from, kind, payload); }

    // ---- stats and adaptation (sampler thread) ----

    private void sample() {
        try {
            transport.refreshStats();
            transport.watchdog();
            Map<Long, VideoTransport.LinkStats> stats = transport.stats();
            QualityController q = quality;
            if (q != null && !stats.isEmpty()) {
                double avail = Double.NaN, loss = 0, rtt = 0, dec = -1, exp = -1, sendFps = 0;
                boolean cpu = false, bw = false;
                for (VideoTransport.LinkStats s : stats.values()) {
                    if (!Double.isNaN(s.availableOutBps())) avail = Double.isNaN(avail) ? s.availableOutBps() : Math.min(avail, s.availableOutBps());
                    loss = Math.max(loss, s.packetLoss());
                    rtt = Math.max(rtt, s.rttMs());
                    cpu |= "cpu".equals(s.qualityLimitation());
                    bw |= "bandwidth".equals(s.qualityLimitation());
                    sendFps = Math.max(sendFps, s.sendFps());
                    if (s.framesReceivedPerSec() > 5) { dec = dec < 0 ? s.framesDecodedPerSec() : Math.min(dec, s.framesDecodedPerSec()); exp = Math.max(exp, s.framesReceivedPerSec()); }
                }
                double frameMs = cfg.minecraftFrameMs() == null ? 0 : cfg.minecraftFrameMs().getAsDouble();
                QualityController.Decision before = decision, now = q.update(new QualityController.Sample(avail, bw, loss, rtt, cpu, sendFps, dec, exp, frameMs));
                decision = now;
                if (before == null || before.level() != now.level() || before.maxBitratePerSender() != now.maxBitratePerSender() || ++tick % 5 == 0)
                    transport.apply(now, codec);
                if (tick % 5 == 0) logStats(stats, frameMs);
            }
            LocalVideo t = track;
            if (t != null && cameraOn && localFeed.frames() > 0 && localFeed.sinceLastFrameNanos() > CAPTURE_STALL_NANOS) cameraLost("Camera stopped delivering video");
        } catch (RuntimeException e) {
            LOG.debug("[CraftPhone] video stats: {}", e.toString());
        }
    }

    private void logStats(Map<Long, VideoTransport.LinkStats> stats, double frameMs) {
        StringBuilder sb = new StringBuilder();
        stats.forEach((uid, s) -> sb.append(String.format(" [to %d: send %dx%d@%.0f %s %s, recv %dx%d@%.0f %s, out %d kbps, in %d kbps, avail %.0f kbps, rtt %.0f ms, loss %.1f%%]",
                uid, s.sendWidth(), s.sendHeight(), s.sendFps(), s.sendCodec(), s.encoder(), s.recvWidth(), s.recvHeight(), s.recvFps(), s.recvCodec(),
                s.outBps() / 1000, s.inBps() / 1000, s.availableOutBps() / 1000, s.rttMs(), s.packetLoss() * 100)));
        String line = String.format("[CraftPhone] video stats: decision %s (%s), game %.1f ms/frame%s",
                decision == null ? "-" : decision.choice().label(), decision == null ? "" : decision.reason(), frameMs, sb);
        lastLog = line;
        LOG.info(line);
    }

    // ---- UI accessors ----

    public Map<Long, VideoFeed> feeds() { return transport.feeds(); }
    public VideoFeed localFeed() { return localFeed; }
    public Map<Long, VideoTransport.LinkStats> stats() { return transport.stats(); }
    public boolean remoteCamera(long uid) { return transport.remoteCamera(uid); }
    public boolean cameraOn() { return cameraOn && track != null; }
    public String cameraName() { return cameraName; }
    public String message() { return message; }
    public CameraMode captureMode() { return capture; }
    public List<VideoProfile.Choice> offered() { return offered; }
    public QualityController.Decision decision() { return decision; }
    public boolean auto() { QualityController q = quality; return q != null && q.auto(); }
    public String codec() { return codec; }
    /** The quality the user picked (top of the adaptive ladder). */
    public String selectedQuality() { return currentQuality(); }
    public String lastStatsLine() { return lastLog; }
    public long callId() { return cfg.callId(); }

    /** Not synchronized: a camera open stuck in its driver must not keep the call from closing. */
    @Override public void close() {
        synchronized (closeLock) { if (closed) return; closed = true; }
        sampler.shutdownNow();
        try { sampler.awaitTermination(2, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        closeTrack();
        transport.close();
        try { rtc.close(); } catch (RuntimeException e) { LOG.warn("[CraftPhone] closing WebRTC: {}", e.toString()); }
        LOG.info("[CraftPhone] video call {} closed", cfg.callId());
    }
}
