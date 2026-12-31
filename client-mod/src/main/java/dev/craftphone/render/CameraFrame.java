package dev.craftphone.render;

/** The part of the window that the phone's camera sees (x, y, w, h), and the size of its picture. Pixels; no Minecraft classes, so it is unit-tested. */
public record CameraFrame(int x, int y, int w, int h, int outW, int outH) {
    public static final double MAX_ZOOM = 8;

    /**
     * The middle of the window in a phone's shape, 9:16, or 16:9 when the phone lies on its side.
     * @param zoom      1 to {@link #MAX_ZOOM}: a smaller part, enlarged to the same picture size, so a video keeps its size
     * @param shortSide the most pixels across the picture, or 0 for all there are
     */
    public static CameraFrame of(int windowW, int windowH, boolean wide, double zoom, int shortSide) {
        double shape = wide ? 16 / 9.0 : 9 / 16.0, w = Math.min(windowW, windowH * shape), h = w / shape;
        double smaller = shortSide <= 0 ? 1 : Math.min(1, shortSide / Math.min(w, h));
        double z = Math.max(1, Math.min(MAX_ZOOM, zoom));
        int cw = Math.max(1, (int) Math.round(w / z)), ch = Math.max(1, (int) Math.round(h / z));
        return new CameraFrame((windowW - cw) / 2, (windowH - ch) / 2, cw, ch, even(w * smaller), even(h * smaller));
    }

    /** Video encoders need even sizes. */
    private static int even(double v) { return Math.max(2, (int) Math.round(v) & ~1); }
}
