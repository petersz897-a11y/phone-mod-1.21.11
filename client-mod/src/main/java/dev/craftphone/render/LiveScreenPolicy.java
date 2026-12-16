package dev.craftphone.render;

import java.util.List;
import java.util.Set;

/** Pure decisions for the live screen (refresh rate, resolution, what third person may show). Unit-tested. */
public final class LiveScreenPolicy {
    private LiveScreenPolicy() {}

    /** Display size in GUI units; the texture is this times the quality scale. */
    public static final int W = 180, H = 380;
    public static final List<Integer> RATES = List.of(10, 15, 30, 60);
    public static final List<String> QUALITIES = List.of("Low", "Medium", "High");

    /** What your phone shows in third person (your F5 view) and what the companion advertises. */
    public enum Privacy {
        BLANK("blank", "Blank"), LOCK("lock", "Lock screen"), HOME("home", "Home screen"),
        PUBLIC("public", "Public app content"), PREVIEW("preview", "Privacy-safe preview");

        public final String id, label;

        Privacy(String id, String label) { this.id = id; this.label = label; }

        public static Privacy of(String id) {
            for (Privacy p : values()) if (p.id.equals(id)) return p;
            return PREVIEW;
        }

        public Privacy next() { return values()[(ordinal() + 1) % values().length]; }
    }

    /** What the screen quad shows in a given frame. */
    public enum Content { OFF, PREVIEW, LIVE, LOCK, HOME }

    /** Apps whose content is fine to show on your phone in third person ("public app content"). */
    public static final Set<String> PUBLIC_APPS = Set.of("clock", "weather", "calculator", "waypoints", "browser");

    public static Content thirdPerson(Privacy p, boolean locked, String appId, boolean inCall) {
        return switch (p) {
            case BLANK -> Content.OFF;
            case PREVIEW -> Content.PREVIEW;
            case LOCK -> Content.LOCK;
            case HOME -> Content.HOME;
            case PUBLIC -> inCall ? Content.PREVIEW // who you talk to is not public
                    : locked ? Content.LOCK
                    : appId == null ? Content.HOME
                    : PUBLIC_APPS.contains(appId) ? Content.LIVE : Content.PREVIEW;
        };
    }

    /** Texture pixels per GUI unit for a quality preset (0 low, 1 medium, 2 high). */
    public static int scale(int quality) { return Math.max(1, Math.min(3, quality + 1)); }

    /**
     * Nanoseconds between texture refreshes. Full rate (every frame) during calls; with the adaptive performance mode
     * the rate halves below 40 FPS and quarters below 25 FPS, never under 5 Hz.
     */
    public static long intervalNanos(int fps, boolean adaptive, double frameMs, boolean fullRate) {
        if (fullRate) return 0;
        double hz = Math.max(1, fps);
        if (adaptive && frameMs > 40) hz /= 4;
        else if (adaptive && frameMs > 25) hz /= 2;
        hz = Math.max(Math.min(5, fps), hz);
        return (long) (1e9 / hz);
    }
}
