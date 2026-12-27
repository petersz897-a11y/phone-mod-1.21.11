package dev.craftphone.app;

/** Vertical scroll state for a list whose content height is known after drawing. The drawn position glides to the target. */
public final class Scroll {
    private static final double EASE_MS = 45, STEP_NS = 4e6;
    /** Off with reduced motion. */
    public static boolean smooth = true;

    private double target, shown;
    private long at;
    private int content;
    private int view;

    /** Where to draw the list now. */
    public int offset() {
        long now = System.nanoTime();
        double dt = now - at;
        if (dt >= STEP_NS) { // several calls while drawing one frame agree
            at = now;
            shown = smooth && Math.abs(target - shown) >= 0.5 ? shown + (target - shown) * (1 - Math.exp(-dt / 1e6 / EASE_MS)) : target;
        }
        return (int) Math.round(shown);
    }

    public void measure(int contentHeight, int viewHeight) {
        this.content = contentHeight;
        this.view = viewHeight;
        clamp();
    }

    public void scroll(double amount) {
        offset(); // start gliding from now, not from the last time it was drawn
        target -= amount * 18;
        clamp();
    }

    /** After measuring, when content was added above: what is on screen stays where it is. */
    public void shift(int pixels) { target += pixels; shown += pixels; }
    public boolean atTop() { return target <= 2; }

    public void toTop() { target = shown = 0; }
    public void toBottom() { target = shown = Math.max(0, content - view); }
    public boolean atBottom() { return target >= Math.max(0, content - view) - 2; }

    private void clamp() { target = Math.max(0, Math.min(target, Math.max(0, content - view))); }
}
