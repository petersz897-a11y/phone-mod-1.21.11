package dev.craftphone.render;

import java.util.List;

/**
 * Draws the held phone's live screen from a small snapshot of the OS state (theme colours, app glyphs, clock,
 * notifications, call) instead of rendering the full interface every frame. Pure: drawing goes through
 * {@link Canvas}, so the same code serves first person, third person and tests.
 */
public final class ScreenPainter {
    private ScreenPainter() {}

    /** Screen size in canvas units (roughly 9:19, like a modern phone). */
    public static final float W = 72, H = 152;

    public interface Canvas {
        void rect(float x, float y, float w, float h, int argb);
        void gradient(float x, float y, float w, float h, int top, int bottom);
        /** Minecraft-font text at the given scale (1 = 9 units line height); x is the left edge. */
        void text(float x, float y, String s, int argb, float scale);
        float textWidth(String s);
    }

    public enum Mode { OFF, ALWAYS_ON, LOCK, HOME, APP, CALL, LOGO }

    public record Icon(String glyph, int color) {}

    /**
     * @param wake        0..1 screen power (screen-off animation collapses the picture towards a line)
     * @param unlock      0..1 unlock animation (lock screen slides up)
     * @param pulse       0..1 slow oscillation for ringing / notification glow
     * @param glow        0..1 notification glow strength (fades after a new notification)
     * @param brightness  0.2..1 screen brightness
     */
    public record Snapshot(Mode mode, String time, String date, int wallTop, int wallBottom, int accent, int text,
                           List<Icon> icons, List<Icon> dock, String appName, String appGlyph, int appColor,
                           String callName, String callStatus, boolean ringing, int unread,
                           float wake, float unlock, float pulse, float glow, float brightness) {}

    public static Snapshot withMode(Snapshot s, Mode mode) {
        return new Snapshot(mode, s.time(), s.date(), s.wallTop(), s.wallBottom(), s.accent(), s.text(), s.icons(), s.dock(), s.appName(),
                s.appGlyph(), s.appColor(), s.callName(), s.callStatus(), s.ringing(), s.unread(), s.wake(), s.unlock(), s.pulse(), s.glow(), s.brightness());
    }

    /** The same picture without who you are calling: what third person shows by default. */
    public static Snapshot privacySafe(Snapshot s) {
        return new Snapshot(s.mode(), s.time(), s.date(), s.wallTop(), s.wallBottom(), s.accent(), s.text(), s.icons(), s.dock(), s.appName(),
                s.appGlyph(), s.appColor(), "", s.callStatus(), s.ringing(), s.unread(), s.wake(), s.unlock(), s.pulse(), s.glow(), s.brightness());
    }

    public static void paint(Snapshot s, Canvas raw) {
        Canvas c = s.brightness() >= 0.999f ? raw : dimmed(raw, s.brightness());
        c.rect(0, 0, W, H, 0xFF000000);
        if (s.mode() == Mode.OFF || s.wake() <= 0.01f) return;
        // Screen on/off: the picture collapses vertically into a thin line, like an old CRT, then disappears.
        float squash = Math.min(1, s.wake() * 1.25f);
        if (squash < 1) {
            float h = Math.max(1.5f, H * squash * squash);
            c.rect(0, (H - h) / 2, W, h, 0xFFE8EEF8);
            return;
        }
        switch (s.mode()) {
            case ALWAYS_ON -> alwaysOn(s, c);
            case LOCK -> lock(s, c, 0);
            case HOME -> {
                home(s, c);
                if (s.unlock() < 1) lock(s, c, -H * easeIn(s.unlock())); // unlocking: lock screen slides away
            }
            case APP -> app(s, c);
            case CALL -> call(s, c);
            default -> logo(s, c);
        }
        if (s.glow() > 0.01f) frame(c, withAlpha(s.accent(), (int) (180 * s.glow() * (0.6f + 0.4f * s.pulse()))), 2.5f);
    }

    private static void statusBar(Snapshot s, Canvas c, int fg) { statusBar(s, c, fg, true); }

    private static void statusBar(Snapshot s, Canvas c, int fg, boolean clock) {
        if (clock) c.text(4, 3, s.time(), fg, 0.55f);
        if (s.unread() > 0) {
            String n = s.unread() > 9 ? "9+" : String.valueOf(s.unread());
            float w = c.textWidth(n) * 0.5f + 4;
            c.rect(W - w - 3, 2.5f, w, 6, 0xFFFF3B30);
            c.text(W - w - 1, 3.2f, n, 0xFFFFFFFF, 0.5f);
        }
    }

    private static void alwaysOn(Snapshot s, Canvas c) {
        centered(c, s.time(), H * 0.33f, 0xFF8A8F99, 1.4f);
        centered(c, s.date(), H * 0.33f + 15, 0xFF5E636C, 0.55f);
        for (int i = 0; i < Math.min(3, s.unread()); i++) c.rect(W / 2 - 7 + i * 5, H * 0.33f + 25, 3, 3, withAlpha(s.accent(), 200));
    }

    private static void lock(Snapshot s, Canvas c, float dy) {
        c.gradient(0, dy, W, H, s.wallTop(), s.wallBottom());
        int fg = s.text();
        padlock(c, W / 2, dy + 12, fg);
        centered(c, s.time(), dy + H * 0.2f, fg, 1.8f);
        centered(c, s.date(), dy + H * 0.2f + 19, withAlpha(fg, 200), 0.55f);
        if (s.unread() > 0) {
            float y = dy + H * 0.48f;
            int shown = Math.min(2, s.unread());
            for (int i = 0; i < shown; i++) {
                c.rect(6, y + i * 15, W - 12, 12, withAlpha(0xFFFFFFFF, 46));
                c.rect(9, y + i * 15 + 3, 6, 6, s.accent());
                c.rect(18, y + i * 15 + 4, W - 34, 1.5f, withAlpha(fg, 170));
                c.rect(18, y + i * 15 + 7, W - 44, 1.5f, withAlpha(fg, 110));
            }
            if (s.unread() > shown) centered(c, "+" + (s.unread() - shown), y + shown * 15 + 1, withAlpha(fg, 170), 0.5f);
        }
        c.rect(W / 2 - 12, dy + H - 6, 24, 1.5f, withAlpha(fg, 190)); // swipe-up bar
    }

    private static void home(Snapshot s, Canvas c) {
        c.gradient(0, 0, W, H, s.wallTop(), s.wallBottom());
        statusBar(s, c, s.text(), false); // the big clock already shows the time
        centered(c, s.time(), 14, s.text(), 1.2f);
        float cell = W / 4f, icon = 11;
        for (int i = 0; i < Math.min(16, s.icons().size()); i++) {
            float x = (i % 4) * cell + (cell - icon) / 2, y = 34 + (i / 4) * 19f;
            appIcon(c, s.icons().get(i), x, y, icon);
        }
        c.rect(4, H - 21, W - 8, 16, withAlpha(0xFFFFFFFF, 40)); // dock
        for (int i = 0; i < Math.min(4, s.dock().size()); i++) appIcon(c, s.dock().get(i), i * cell + (cell - icon) / 2, H - 18.5f, icon);
    }

    private static void app(Snapshot s, Canvas c) {
        c.rect(0, 0, W, H, 0xFF14171D);
        c.rect(0, 0, W, 22, s.appColor());
        statusBar(s, c, 0xFFFFFFFF);
        c.text(5, 11, s.appGlyph(), 0xFFFFFFFF, 0.8f);
        c.text(14, 12, clip(c, s.appName(), (W - 18) / 0.6f), 0xFFFFFFFF, 0.6f);
        for (int i = 0; i < 6; i++) { // content rows, like a list
            float y = 28 + i * 18;
            c.rect(5, y, W - 10, 14, 0xFF1E222B);
            c.rect(8, y + 3, 8, 8, withAlpha(s.appColor(), 200));
            c.rect(19, y + 4, W - 30 - (i % 3) * 8, 1.5f, 0xFF9AA3B5);
            c.rect(19, y + 8, W - 40 - (i % 2) * 10, 1.5f, 0xFF5C6475);
        }
    }

    private static void call(Snapshot s, Canvas c) {
        c.gradient(0, 0, W, H, mix(s.wallTop(), 0xFF000000, 0.35f), 0xFF050608);
        statusBar(s, c, 0xFFFFFFFF);
        float r = 15 + (s.ringing() ? 3 * s.pulse() : 0);
        if (s.ringing()) c.rect(W / 2 - r - 2, H * 0.27f - r - 2, 2 * r + 4, 2 * r + 4, withAlpha(0xFF34C759, (int) (90 * s.pulse())));
        c.rect(W / 2 - 13, H * 0.27f - 13, 26, 26, withAlpha(s.accent(), 230));
        String initial = s.callName().isEmpty() ? "?" : s.callName().substring(0, 1).toUpperCase();
        centered(c, initial, H * 0.27f - 6, 0xFFFFFFFF, 1.4f);
        centered(c, clip(c, s.callName(), (W - 8) / 0.8f), H * 0.45f, 0xFFFFFFFF, 0.8f);
        centered(c, s.callStatus(), H * 0.45f + 10, 0xFFB8BEC9, 0.55f);
        if (s.ringing()) {
            c.rect(10, H - 30, 18, 18, 0xFFFF3B30);
            c.rect(W - 28, H - 30, 18, 18, 0xFF34C759);
        } else {
            c.rect(W / 2 - 9, H - 30, 18, 18, 0xFFFF3B30);
        }
    }

    private static void logo(Snapshot s, Canvas c) {
        c.gradient(0, 0, W, H, s.wallTop(), s.wallBottom());
        c.rect(W / 2 - 10, H * 0.38f - 10, 20, 20, s.accent());
        centered(c, "C", H * 0.38f - 5, 0xFFFFFFFF, 1.2f);
        centered(c, "CraftPhone", H * 0.38f + 15, s.text(), 0.6f);
    }

    private static void appIcon(Canvas c, Icon i, float x, float y, float size) {
        c.rect(x, y, size, size, i.color());
        float gw = c.textWidth(i.glyph()) * 0.7f;
        c.text(x + (size - gw) / 2, y + 2.2f, i.glyph(), 0xFFFFFFFF, 0.7f);
    }

    private static void padlock(Canvas c, float cx, float y, int fg) {
        c.rect(cx - 3, y, 6, 1.2f, fg);
        c.rect(cx - 3, y, 1.2f, 4, fg);
        c.rect(cx + 1.8f, y, 1.2f, 4, fg);
        c.rect(cx - 4, y + 3.5f, 8, 6, fg);
    }

    private static void frame(Canvas c, int color, float t) {
        c.rect(0, 0, W, t, color);
        c.rect(0, H - t, W, t, color);
        c.rect(0, t, t, H - 2 * t, color);
        c.rect(W - t, t, t, H - 2 * t, color);
    }

    private static void centered(Canvas c, String s, float y, int color, float scale) {
        c.text((W - c.textWidth(s) * scale) / 2, y, s, color, scale);
    }

    private static String clip(Canvas c, String s, float maxWidth) {
        if (c.textWidth(s) <= maxWidth) return s;
        String t = s;
        while (t.length() > 1 && c.textWidth(t + "...") > maxWidth) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    private static float easeIn(float t) { return t * t; }

    static int withAlpha(int c, int a) { return (c & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24); }

    static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return (a & 0xFF000000) | (r << 16) | (g << 8) | bl;
    }

    static int dim(int c, float f) {
        int r = (int) (((c >> 16) & 255) * f), g = (int) (((c >> 8) & 255) * f), b = (int) ((c & 255) * f);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    private static Canvas dimmed(Canvas c, float f) {
        return new Canvas() {
            public void rect(float x, float y, float w, float h, int argb) { c.rect(x, y, w, h, dim(argb, f)); }
            public void gradient(float x, float y, float w, float h, int top, int bottom) { c.gradient(x, y, w, h, dim(top, f), dim(bottom, f)); }
            public void text(float x, float y, String s, int argb, float scale) { c.text(x, y, s, dim(argb, f), scale); }
            public float textWidth(String s) { return c.textWidth(s); }
        };
    }
}
