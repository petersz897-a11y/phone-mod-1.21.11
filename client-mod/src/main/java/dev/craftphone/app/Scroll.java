package dev.craftphone.app;

import dev.craftphone.hold.Spring;

/** Vertical scroll state for a list whose content height is known after drawing. The drawn position glides to the target. */
public final class Scroll {
    private static final double EASE_MS = 55, STEP_NS = 1e6, LONGEST_STEP_MS = 34;
    private static final int NOTCH = 24;
    private static final double SETTLED = 0.05;
    /** Off with reduced motion. */
    public static boolean smooth = true;

    private final Spring shown = new Spring(1 / EASE_MS);
    private double target;
    private long at;
    private int content;
    private int view;

    /** Where to draw the list now, in whole units; {@link #rest} is what is missing. */
    public int offset() { return (int) Math.floor(shown.now()); }

    /** 0 to 1 unit more than {@link #offset}: lists glide by pixels, not by units. */
    public float rest() { return (float) (shown.now() - offset()); }

    /** One step of the glide, once per drawn frame. Returns whether it is still moving. */
    public boolean glide() {
        long now = System.nanoTime();
        if (now - at < STEP_NS) return !shown.settled(SETTLED);
        shown.tick(target, smooth ? Math.min(LONGEST_STEP_MS, (now - at) / 1e6) : 0);
        at = now;
        if (!shown.settled(SETTLED)) return true;
        shown.snap(target);
        return false;
    }

    public void measure(int contentHeight, int viewHeight) {
        this.content = contentHeight;
        this.view = viewHeight;
        clamp();
    }

    public void scroll(double amount) {
        target -= amount * NOTCH;
        clamp();
    }

    /** After measuring, when content was added above: what is on screen stays where it is. */
    public void shift(int pixels) { target += pixels; shown.shift(pixels); }
    /** Where the bar beside a list is and how long, in parts of the view; null when everything fits. */
    public float[] bar() { return content <= view || view <= 0 ? null : new float[]{(float) Math.max(0, Math.min(1, shown.now() / content)), (float) view / content}; }

    public boolean atTop() { return target <= 2; }

    public void toTop() { shown.snap(target = 0); }
    public void toBottom() { shown.snap(target = Math.max(0, content - view)); }
    public boolean atBottom() { return target >= Math.max(0, content - view) - 2; }

    private void clamp() { target = Math.max(0, Math.min(target, Math.max(0, content - view))); }
}
