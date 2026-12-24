package dev.craftphone.ui;

public record Rect(int x, int y, int w, int h) {
    public int right() { return x + w; }
    public int bottom() { return y + h; }
    public int cx() { return x + w / 2; }
    public int cy() { return y + h / 2; }
    public boolean contains(double px, double py) { return px >= x && px < x + w && py >= y && py < y + h; }
    public Rect inset(int d) { return new Rect(x + d, y + d, w - 2 * d, h - 2 * d); }
    public Rect inset(int dx, int dy) { return new Rect(x + dx, y + dy, w - 2 * dx, h - 2 * dy); }
    public Rect row(int dy, int height) { return new Rect(x, y + dy, w, height); }
    /** The rectangle's bounding box after a move or scale, rounded outwards. */
    public Rect transformed(org.joml.Matrix3x2fc m) {
        var a = m.transformPosition(new org.joml.Vector2f(x, y));
        var b = m.transformPosition(new org.joml.Vector2f(right(), bottom()));
        int x0 = (int) Math.floor(a.x), y0 = (int) Math.floor(a.y);
        return new Rect(x0, y0, (int) Math.ceil(b.x) - x0, (int) Math.ceil(b.y) - y0);
    }
    public Rect offset(int dx, int dy) { return new Rect(x + dx, y + dy, w, h); }
}
