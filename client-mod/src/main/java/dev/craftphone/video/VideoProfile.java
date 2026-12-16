package dev.craftphone.video;

import java.util.ArrayList;
import java.util.List;

/**
 * Quality profiles. A profile is offered only when the selected camera really captures at least that size and
 * frame rate: nothing is upscaled and labelled as a higher quality (a 1080p camera never offers "4K").
 */
public enum VideoProfile {
    STANDARD("Standard", 854, 480, 1_000_000),
    HD("HD", 1280, 720, 2_500_000),
    FULL_HD("Full HD", 1920, 1080, 4_500_000),
    QHD("QHD", 2560, 1440, 8_000_000),
    ULTRA_4K("Ultra 4K", 3840, 2160, 16_000_000);

    public final String label;
    public final int width, height, bitrate30;

    VideoProfile(String label, int width, int height, int bitrate30) {
        this.label = label; this.width = width; this.height = height; this.bitrate30 = bitrate30;
    }

    /** Target bitrate for one stream of this profile at the given frame rate. */
    public int bitrate(int fps) { return fps > 30 ? bitrate30 * 3 / 2 : bitrate30; }

    /** A profile at a frame rate, with the camera mode it is captured from. */
    public record Choice(VideoProfile profile, int fps, CameraMode capture) {
        public int bitrate() { return profile.bitrate(fps); }
        public String label() { return profile.label + " " + profile.width + "x" + profile.height + "@" + fps; }
        public String id() { return profile.name() + "@" + fps; }
    }

    /** Every profile/fps the camera can genuinely deliver, lowest first. */
    public static List<Choice> offered(List<CameraMode> modes) {
        List<Choice> out = new ArrayList<>();
        for (VideoProfile p : values()) for (int fps : new int[]{30, 60}) {
            CameraMode m = captureFor(modes, p, fps);
            if (m != null) out.add(new Choice(p, fps, m));
        }
        return out;
    }

    /** Smallest real mode that covers the profile: at least as tall and wide, and at least the frame rate (29.97 counts as 30). */
    static CameraMode captureFor(List<CameraMode> modes, VideoProfile p, int fps) {
        CameraMode best = null;
        for (CameraMode m : modes) {
            if (m.height() < p.height || m.width() < p.width * 95 / 100 || m.fps() < fps - 1) continue;
            if (best == null || (long) m.width() * m.height() < (long) best.width() * best.height()
                    || (long) m.width() * m.height() == (long) best.width() * best.height() && m.fps() < best.fps()) best = m;
        }
        return best;
    }

    /** The steps adaptive quality may use below {@code selected}: same camera mode, never above its size or frame rate. */
    public static List<Choice> ladder(List<Choice> offered, Choice selected) {
        List<Choice> out = new ArrayList<>();
        for (Choice c : offered) {
            if (c.profile().ordinal() <= selected.profile().ordinal() && c.fps() <= selected.fps()
                    && c.profile().height <= selected.capture().height()) out.add(new Choice(c.profile(), c.fps(), selected.capture()));
        }
        return out;
    }

    /** The offered choice with this id, else the best offered at or below it, else the lowest. Null if nothing is offered. */
    public static Choice pick(List<Choice> offered, String id) {
        if (offered.isEmpty()) return null;
        Choice fallback = offered.get(0);
        for (Choice c : offered) {
            if (c.id().equals(id)) return c;
            if (id != null && rank(c.id()) <= rank(id)) fallback = c;
        }
        return fallback;
    }

    private static int rank(String id) {
        try {
            String[] p = id.split("@");
            return valueOf(p[0]).ordinal() * 2 + (Integer.parseInt(p[1]) > 30 ? 1 : 0);
        } catch (RuntimeException e) { return HD.ordinal() * 2; }
    }
}
