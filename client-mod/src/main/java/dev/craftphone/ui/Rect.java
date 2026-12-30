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
    /** The rectangle's bounding box after a move, scale or quarter turn, rounded outwards. */
    //? if >=1.21.6
    public Rect transformed(org.joml.Matrix3x2fc m) {
        var a = m.transformPosition(new org.joml.Vector2f(x, y));
        var b = m.transformPosition(new org.joml.Vector2f(right(), bottom()));
    //? else
    //- public Rect transformed(net.minecraft.client.util.math.MatrixStack stack) {
    //-     var m = stack.peek().getPositionMatrix();
    //-     var a = m.transformPosition(new org.joml.Vector3f(x, y, 0));
    //-     var b = m.transformPosition(new org.joml.Vector3f(right(), bottom(), 0));
    //? end
        int x0 = (int) Math.floor(Math.min(a.x, b.x)), y0 = (int) Math.floor(Math.min(a.y, b.y));
        return new Rect(x0, y0, (int) Math.ceil(Math.max(a.x, b.x)) - x0, (int) Math.ceil(Math.max(a.y, b.y)) - y0);
    }
    public Rect offset(int dx, int dy) { return new Rect(x + dx, y + dy, w, h); }
}
