package dev.craftphone.render;

import java.util.List;
import java.util.Set;

/** Pure decisions for the live screen (refresh rate, resolution, what third person may show). Unit-tested. */
public final class LiveScreenPolicy {
    private LiveScreenPolicy() {}

    /**
     * Display size in GUI units; the texture is this times the quality scale. Few units on a big phone means large text:
     * the same layout as the flat phone, readable in the hand.
     */
    public static final int W = 144, H = 304;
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

    private static final int MAX_SCALE = 10, WINDOW_PIXELS_PER_STEP = 310; // the raised screen is 82% of the window high, plus a fifth to spare

    /** Texture pixels per GUI unit that a window of this height can show. */
    public static int visibleScale(int windowHeight) { return Math.max(4, Math.min(MAX_SCALE, steps(windowHeight))); }

    /**
     * Texture pixels per GUI unit for a quality preset (0 low, 1 medium, 2 high). High is up to twice as fine as the window can
     * show: straight edges fall on whole texture pixels, and would visibly hop from one to the next at the end of a movement.
     */
    public static int scale(int quality, int windowHeight) {
        return quality >= 2 ? Math.max(4, Math.min(MAX_SCALE, steps(2 * windowHeight))) : Math.max(2, quality + 2);
    }

    private static int steps(int pixels) { return (pixels + WINDOW_PIXELS_PER_STEP - 1) / WINDOW_PIXELS_PER_STEP; }

    /**
     * Raised phone: {height, centre} as fractions of the view, measured from the bottom. As tall as fits between the
     * hotbar (hudPx pixels with hearts) and the top edge, so neither covers the other.
     */
    public static float[] raisedFrame(float hudPx, float viewPx) {
        float bottom = Math.min(0.3f, hudPx / viewPx + 0.01f), height = Math.min(0.86f, 0.985f - bottom);
        return new float[]{height, Math.max(0.5f, bottom + height / 2)};
    }

    static final float SIDEWAYS_WIDTH = 0.76f;

    /**
     * The raised phone on its side, for a video: {length, centre} as fractions of the view's height, like {@link #raisedFrame}.
     * Three quarters of the view wide, so the world stays visible around it, and never over the hotbar.
     * @param slim width of the phone for a length of 1
     */
    public static float[] sidewaysFrame(float hudPx, float viewW, float viewH, float slim) {
        float bottom = Math.min(0.3f, hudPx / viewH + 0.01f), length = Math.min(SIDEWAYS_WIDTH * viewW / viewH, (0.985f - bottom) / slim);
        return new float[]{length, Math.max(0.5f, bottom + length * slim / 2)};
    }

    /**
     * The phone on its side in the lower corner, while the player moves: {length, centre, distance of the centre from the
     * side edge} as fractions of the view's height. Two fifths of the view wide, and above the hotbar like the big one.
     */
    public static float[] cornerFrame(float hudPx, float viewW, float viewH, float slim) {
        float bottom = Math.min(0.3f, hudPx / viewH + 0.01f), length = Math.min(0.8f, 0.4f * viewW / viewH);
        return new float[]{length, bottom + length * slim / 2, 0.61f * length}; // more than half: the tilt brings the outer end nearer, and so larger
    }

    /**
     * Where chat goes while the phone is in view: {x offset, scale} in GUI units. Beside a phone in the left hand,
     * otherwise left of it; smaller when it would not fit. Follows the take-out (raise) and open animations, 0..1.
     */
    public static float[] chatBeside(float phoneLeft, float phoneRight, float viewW, float chatW, boolean leftHand, float raise, float open) {
        float gap = 6, min = 0.35f;
        float fitLeft = Math.max(min, Math.min(1, (phoneLeft - gap) / chatW)), fitRight = Math.max(min, Math.min(1, (viewW - phoneRight - gap) / chatW));
        float x = leftHand ? (phoneRight + gap) * (1 - open) : 0, scale = leftHand ? fitRight + (fitLeft - fitRight) * open : fitLeft;
        return new float[]{x * raise, 1 + (scale - 1) * raise};
    }

    /**
     * Nanoseconds between texture refreshes. Full rate (every frame) during calls and while something on the screen moves; with the adaptive performance mode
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
