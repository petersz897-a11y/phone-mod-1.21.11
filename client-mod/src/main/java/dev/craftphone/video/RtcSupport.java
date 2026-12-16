package dev.craftphone.video;

import dev.onvoid.webrtc.internal.NativeLoader;
import dev.onvoid.webrtc.media.MediaDevices;
import dev.onvoid.webrtc.media.video.VideoCaptureCapability;
import dev.onvoid.webrtc.media.video.VideoDevice;
import dev.onvoid.webrtc.media.video.codec.HardwareVideoEncoderFactory;
import dev.onvoid.webrtc.media.video.codec.VideoCodecInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Loads WebRTC's native library once, on first use (not at game start). If loading fails (unsupported platform,
 * blocked temp folder, missing system libraries) video calls are disabled with a message; Minecraft and voice calls
 * keep working. Nothing in this package touches native code before {@link #available()} returned true.
 */
public final class RtcSupport {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static volatile Boolean available;
    private static volatile String error;
    private static volatile List<String> hardwareEncoders = List.of();

    private RtcSupport() {}

    /** A camera and the capture modes it really reports. */
    public record Camera(String name, String descriptor, List<CameraMode> modes) {
        public CameraMode best() { return modes.isEmpty() ? null : modes.get(modes.size() - 1); }
    }

    public static synchronized boolean available() {
        if (available != null) return available;
        try {
            NativeLoader.loadLibrary("webrtc-java");
            List<String> hw = new ArrayList<>();
            for (VideoCodecInfo c : new HardwareVideoEncoderFactory().getHardwareCodecs()) if (!hw.contains(c.getName())) hw.add(c.getName());
            hardwareEncoders = List.copyOf(hw);
            available = true;
            LOG.info("[CraftPhone] WebRTC video ready; hardware encoders: {}", hw.isEmpty() ? "none (software)" : hw);
        } catch (Throwable t) { // UnsatisfiedLinkError, ExceptionInInitializerError, ...: never take the game down
            available = false;
            error = "Video calls are unavailable on this system: the WebRTC library could not be loaded (" + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage()) + "). Voice calls still work.";
            LOG.error("[CraftPhone] {}", error, t);
        }
        return available;
    }

    public static String error() { return error; }

    /** Codecs this machine encodes on the GPU (e.g. H264, AV1 on NVENC); empty = software only. */
    public static List<String> hardwareEncoders() { return hardwareEncoders; }

    /** Preferred send codec: the requested one, else AV1 or H.264 if the GPU encodes it, else VP8 (software, universal). */
    public static String preferredCodec(String setting) {
        if (setting != null && !setting.isEmpty() && !setting.equalsIgnoreCase("auto")) return setting.toUpperCase();
        if (hardwareEncoders.contains("AV1")) return "AV1";
        if (hardwareEncoders.contains("H264")) return "H264";
        return "VP8";
    }

    /** Lists cameras and their real capture modes. Does not open any camera. Empty if video is unavailable. */
    public static List<Camera> cameras() {
        if (!available()) return List.of();
        List<Camera> out = new ArrayList<>();
        try {
            for (VideoDevice d : MediaDevices.getVideoCaptureDevices()) {
                List<CameraMode> modes = new ArrayList<>();
                for (VideoCaptureCapability c : MediaDevices.getVideoCaptureCapabilities(d)) {
                    CameraMode m = new CameraMode(c.width, c.height, c.frameRate);
                    if (!modes.contains(m)) modes.add(m);
                }
                modes.sort(Comparator.comparingLong((CameraMode m) -> (long) m.width() * m.height()).thenComparingInt(CameraMode::fps));
                out.add(new Camera(d.getName(), d.getDescriptor(), List.copyOf(modes)));
            }
        } catch (RuntimeException e) {
            LOG.warn("[CraftPhone] Listing cameras failed: {}", e.toString());
        }
        return out;
    }

    static VideoDevice device(String descriptor) {
        for (VideoDevice d : MediaDevices.getVideoCaptureDevices()) if (d.getDescriptor().equals(descriptor) || d.getName().equals(descriptor)) return d;
        return null;
    }
}
