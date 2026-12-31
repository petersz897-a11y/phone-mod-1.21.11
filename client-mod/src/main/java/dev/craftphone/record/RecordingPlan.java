package dev.craftphone.record;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure planning: presets, the honest output size for a given source, encoder choice and the FFmpeg argument lists.
 * No Minecraft classes, so all of it is unit-tested.
 */
public final class RecordingPlan {
    private RecordingPlan() {}

    public enum Codec { H264, HEVC, AV1 }

    public enum Speed { QUALITY, BALANCED, FAST }

    public enum Preset {
        ULTRA_4K("4K Ultra Quality", 3840, 2160, 30, Codec.HEVC, 70_000, Speed.QUALITY, true,
                "Most detail, 30 fps. Large files (about 520 MB a minute). Needs a hardware encoder and a 3840x2160 game window."),
        SMOOTH_4K("4K Smooth", 3840, 2160, 60, Codec.HEVC, 90_000, Speed.BALANCED, true,
                "4K at 60 fps for fast movement. Largest files (about 680 MB a minute). Needs a hardware encoder and a 3840x2160 game window."),
        HQ_1440("1440p High Quality", 2560, 1440, 60, Codec.HEVC, 40_000, Speed.QUALITY, false,
                "Sharp 2560x1440 at 60 fps. About 300 MB a minute."),
        HQ_1080("1080p High Quality", 1920, 1080, 60, Codec.H264, 20_000, Speed.QUALITY, false,
                "Full HD at 60 fps, plays everywhere. About 150 MB a minute."),
        SMOOTH_1080("1080p Smooth", 1920, 1080, 60, Codec.H264, 12_000, Speed.FAST, false,
                "Full HD at 60 fps with the lightest encoder settings, for busy scenes on slower PCs. About 90 MB a minute."),
        PERF_720("720p Performance", 1280, 720, 30, Codec.H264, 5_000, Speed.FAST, false,
                "Small files and the least load on your PC. About 40 MB a minute."),
        NATIVE("Native size", 0, 0, 60, Codec.H264, 0, Speed.BALANCED, false,
                "Exactly the pixels on screen, no scaling. Best for the phone or call window.");

        public final String label, description;
        public final int width, height, fps, bitrateKbps;
        public final Codec codec;
        public final Speed speed;
        public final boolean needsHardware;

        Preset(String label, int w, int h, int fps, Codec codec, int kbps, Speed speed, boolean hw, String description) {
            this.label = label; this.width = w; this.height = h; this.fps = fps; this.codec = codec; this.bitrateKbps = kbps;
            this.speed = speed; this.needsHardware = hw; this.description = description;
        }
    }

    /**
     * What will be encoded. scaled/upscaled say whether pixels were invented; label is what the UI and the file's
     * metadata say. "Native 4K" only when the captured framebuffer region really is 3840x2160.
     */
    public record Output(int srcW, int srcH, int outW, int outH, boolean scaled, boolean upscaled, String label) {}

    /** Returns null with {@code reason[0]} set when the preset can't be used for this source. */
    public static Output output(int srcW, int srcH, int targetW, int targetH, boolean allowUpscale, String[] reason) {
        int sw = srcW & ~1, sh = srcH & ~1; // encoders need even sizes: drop at most one edge pixel
        if (sw < 16 || sh < 16) { reason[0] = "The capture area is too small (" + srcW + "x" + srcH + ")."; return null; }
        if (targetW <= 0 || targetH <= 0 || (sw == targetW && sh == targetH)) {
            return new Output(sw, sh, sw, sh, false, false, nativeLabel(sw, sh));
        }
        boolean bigger = targetW > sw || targetH > sh;
        if (bigger && !allowUpscale) {
            reason[0] = "Your capture area is " + sw + "x" + sh + "; this preset needs " + targetW + "x" + targetH
                    + ". Make the game window bigger, or turn on scaling (the file will say it was scaled).";
            return null;
        }
        // Fit inside the target, keeping the source's shape.
        double s = Math.min(targetW / (double) sw, targetH / (double) sh);
        int ow = Math.max(16, (int) Math.round(sw * s) & ~1), oh = Math.max(16, (int) Math.round(sh * s) & ~1);
        boolean up = ow > sw || oh > sh;
        String label = "Source " + sw + "x" + sh + (up ? " scaled to " : " downscaled to ") + ow + "x" + oh + (up ? " (upscaled, not native)" : "");
        return new Output(sw, sh, ow, oh, true, up, label);
    }

    static String nativeLabel(int w, int h) {
        return w == 3840 && h == 2160 ? "Native 4K (3840x2160)" : "Native " + w + "x" + h;
    }

    // ---- encoders ----

    public static final Map<Codec, List<String>> ENCODERS = Map.of(
            Codec.H264, List.of("h264_nvenc", "h264_amf", "h264_qsv", "libx264"),
            Codec.HEVC, List.of("hevc_nvenc", "hevc_amf", "hevc_qsv", "libx265"),
            Codec.AV1, List.of("av1_nvenc", "av1_amf", "av1_qsv", "libsvtav1"));

    public static boolean hardware(String encoder) {
        return encoder.endsWith("_nvenc") || encoder.endsWith("_amf") || encoder.endsWith("_qsv");
    }

    /**
     * The game's frame rate while a graphics card encodes. A game that draws without a limit in the foreground keeps the card
     * so busy that NVENC gets no turn: 30 s for one second of video, whatever its settings (reports/recording-stall.md).
     * A little above the fastest recording's rate (60), so that every picture of the video is a new one.
     */
    static final int GAME_FPS = 66;

    /** The limit for the next second: lower when more than a quarter of the last second's pictures was lost, and step by step back up when none was. */
    static int gameFps(int limit, long lost, int fps) {
        if (lost > fps / 4) return Math.max(30, limit * 3 / 4);
        return lost == 0 ? Math.min(GAME_FPS, limit + 6) : limit;
    }

    public static Codec codecOf(String encoder) {
        for (var e : ENCODERS.entrySet()) if (e.getValue().contains(encoder)) return e.getKey();
        return null;
    }

    /** First verified encoder for the codec, hardware first; falls back to H.264 when the codec has none. */
    public static String pickEncoder(Codec codec, Set<String> verified) {
        for (String e : ENCODERS.get(codec)) if (verified.contains(e)) return e;
        if (codec != Codec.H264) return pickEncoder(Codec.H264, verified);
        return null;
    }

    /** Why a preset can't run, or null if it can. */
    public static String unavailable(Preset p, Set<String> verified, Set<String> verified4k, int srcW, int srcH, boolean allowUpscale) {
        if (verified.isEmpty()) return "No working encoder yet: run \"Test encoders\".";
        String enc = pickEncoder(p.codec, verified);
        if (enc == null) return "No working encoder.";
        if (p.needsHardware && !hardware(enc)) return "Needs a hardware encoder (NVIDIA, AMD or Intel); software encoding can't keep up at 4K.";
        if (p.width >= 3840 && !verified4k.contains(enc)) return enc + " failed the 4K test encode.";
        String[] why = new String[1];
        return output(srcW, srcH, p.width, p.height, allowUpscale, why) == null ? why[0] : null;
    }

    // ---- FFmpeg arguments ----

    /** Everything the encoder process needs. Audio tracks arrive as raw 48 kHz stereo PCM on local TCP ports. */
    public record Encode(String ffmpeg, Output out, int fps, String encoder, int bitrateKbps, Speed speed,
                         String audioCodec, int audioKbps, List<Integer> audioPorts, List<String> trackNames,
                         String title, String comment, String file) {}

    public static List<String> encodeArgs(Encode e) {
        List<String> a = new ArrayList<>(List.of(e.ffmpeg(), "-hide_banner", "-loglevel", "warning", "-y",
                "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", e.out().srcW() + "x" + e.out().srcH(),
                "-framerate", String.valueOf(e.fps()), "-thread_queue_size", "16", "-i", "pipe:0"));
        for (int port : e.audioPorts()) {
            a.addAll(List.of("-f", "s16le", "-ar", "48000", "-ac", "2", "-thread_queue_size", "4096", "-i", "tcp://127.0.0.1:" + port));
        }
        a.addAll(List.of("-map", "0:v"));
        for (int i = 0; i < e.audioPorts().size(); i++) a.addAll(List.of("-map", (i + 1) + ":a"));
        if (e.out().scaled()) {
            a.addAll(List.of("-vf", "scale=" + e.out().outW() + ":" + e.out().outH() + ":flags=" + (e.out().upscaled() ? "lanczos" : "bicubic")));
        }
        a.addAll(List.of("-c:v", e.encoder()));
        a.addAll(encoderOptions(e.encoder(), e.speed(), e.fps()));
        int kbps = e.bitrateKbps();
        a.addAll(List.of("-b:v", kbps + "k", "-maxrate", (kbps * 3 / 2) + "k", "-bufsize", (kbps * 2) + "k",
                "-pix_fmt", "yuv420p", "-color_range", "tv", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709"));
        if (!e.audioPorts().isEmpty()) a.addAll(List.of("-c:a", e.audioCodec(), "-b:a", e.audioKbps() + "k"));
        a.addAll(List.of("-metadata", "title=" + e.title(), "-metadata", "comment=" + e.comment(), "-metadata", "encoder_settings=" + e.encoder()));
        for (int i = 0; i < e.trackNames().size(); i++) a.addAll(List.of("-metadata:s:a:" + i, "title=" + e.trackNames().get(i)));
        // Short clusters, flushed at once: after a crash everything up to about the last second is still on disk.
        a.addAll(List.of("-cluster_time_limit", "500", "-flush_packets", "1", "-f", "matroska", e.file()));
        return a;
    }

    static List<String> encoderOptions(String enc, Speed speed, int fps) {
        String gop = String.valueOf(fps * 2);
        if (enc.endsWith("_nvenc")) {
            String p = switch (speed) { case QUALITY -> "p5"; case BALANCED -> "p4"; case FAST -> "p2"; };
            return List.of("-preset", p, "-tune", "hq", "-rc", "vbr", "-g", gop);
        }
        if (enc.endsWith("_amf")) return List.of("-quality", speed == Speed.QUALITY ? "quality" : speed == Speed.FAST ? "speed" : "balanced", "-rc", "vbr_peak", "-g", gop);
        if (enc.endsWith("_qsv")) return List.of("-preset", speed == Speed.QUALITY ? "slow" : speed == Speed.FAST ? "veryfast" : "medium", "-g", gop);
        return switch (enc) {
            // x264 holds back one picture per thread, and starts 1.5 per core: on 32 cores a crash would lose two seconds. 0: its own choice.
            case "libx264" -> List.of("-preset", speed == Speed.FAST ? "ultrafast" : speed == Speed.BALANCED ? "superfast" : "veryfast", "-g", gop,
                    "-threads", Runtime.getRuntime().availableProcessors() > 10 ? "16" : "0");
            case "libx265" -> List.of("-preset", speed == Speed.QUALITY ? "superfast" : "ultrafast", "-g", gop);
            case "libsvtav1" -> List.of("-preset", speed == Speed.QUALITY ? "8" : "11", "-g", gop);
            default -> List.of("-g", gop);
        };
    }

    /** MKV to MP4 without re-encoding; faststart moves the index to the front for quick playback. */
    public static List<String> remuxArgs(String ffmpeg, String mkv, String mp4) {
        return List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", mkv, "-map", "0", "-c", "copy",
                "-movflags", "+faststart+use_metadata_tags", "-f", "mp4", mp4);
    }

    /** The 1-second "Test encoder" run, at the given size. */
    public static List<String> testArgs(String ffmpeg, String encoder, int w, int h) {
        List<String> a = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-f", "lavfi", "-i",
                "testsrc2=size=" + w + "x" + h + ":rate=30", "-t", "1", "-pix_fmt", "yuv420p", "-c:v", encoder));
        a.addAll(encoderOptions(encoder, Speed.BALANCED, 30));
        a.addAll(List.of("-b:v", "8000k", "-f", "null", "-"));
        return a;
    }

    public static List<String> thumbnailArgs(String ffmpeg, String video, String png) {
        return List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-ss", "1", "-i", video, "-frames:v", "1",
                "-vf", "scale=160:-2", png);
    }
}
