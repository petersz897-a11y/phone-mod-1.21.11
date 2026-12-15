package dev.craftphone.app;

/** Vertical scroll state for a list whose content height is known after drawing. */
public final class Scroll {
    private double offset;
    private int content;
    private int view;

    public int offset() { return (int) offset; }

    public void measure(int contentHeight, int viewHeight) {
        this.content = contentHeight;
        this.view = viewHeight;
        clamp();
    }

    public void scroll(double amount) {
        offset -= amount * 18;
        clamp();
    }

    public void toTop() { offset = 0; }
    public void toBottom() { offset = Math.max(0, content - view); }
    public boolean atBottom() { return offset >= Math.max(0, content - view) - 2; }

    private void clamp() { offset = Math.max(0, Math.min(offset, Math.max(0, content - view))); }
}
