package dev.craftphone.render;

/**
 * Perspective-correct mapping between the phone display (unit square, u right, v down) and where the 3D screen
 * appears in the window (any convex quadrilateral). A projected rectangle is a projective transform of the unit
 * square, so this is exact for any phone pose, not only one facing the camera. Pure maths, unit-tested.
 */
public final class ScreenQuad {
    private final double[] m;   // unit square -> window, row-major 3x3
    private final double[] inv; // window -> unit square

    /** Corners in window coordinates: top-left, top-right, bottom-right, bottom-left of the display. */
    public ScreenQuad(double x0, double y0, double x1, double y1, double x2, double y2, double x3, double y3) {
        m = squareToQuad(x0, y0, x1, y1, x2, y2, x3, y3);
        inv = invert(m);
    }

    /** Display point (u, v in 0..1) to window coordinates. */
    public double[] toWindow(double u, double v) { return apply(m, u, v); }

    /** Window point to display (u, v); outside 0..1 means not on the screen. Null for a degenerate quad. */
    public double[] toUnit(double x, double y) { return inv == null ? null : apply(inv, x, y); }

    private static double[] apply(double[] h, double x, double y) {
        double w = h[6] * x + h[7] * y + h[8];
        return new double[]{(h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w};
    }

    // Heckbert, "Fundamentals of Texture Mapping and Image Warping" (1989), square-to-quadrilateral.
    private static double[] squareToQuad(double x0, double y0, double x1, double y1, double x2, double y2, double x3, double y3) {
        double dx3 = x0 - x1 + x2 - x3, dy3 = y0 - y1 + y2 - y3;
        if (Math.abs(dx3) < 1e-12 && Math.abs(dy3) < 1e-12) { // parallelogram: affine
            return new double[]{x1 - x0, x3 - x0, x0, y1 - y0, y3 - y0, y0, 0, 0, 1};
        }
        double dx1 = x1 - x2, dx2 = x3 - x2, dy1 = y1 - y2, dy2 = y3 - y2;
        double den = dx1 * dy2 - dx2 * dy1;
        double g = (dx3 * dy2 - dx2 * dy3) / den, h = (dx1 * dy3 - dx3 * dy1) / den;
        return new double[]{x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h, 1};
    }

    private static double[] invert(double[] a) {
        double c00 = a[4] * a[8] - a[5] * a[7], c01 = a[5] * a[6] - a[3] * a[8], c02 = a[3] * a[7] - a[4] * a[6];
        double det = a[0] * c00 + a[1] * c01 + a[2] * c02;
        if (!Double.isFinite(det) || Math.abs(det) < 1e-12) return null;
        double k = 1 / det;
        return new double[]{
                c00 * k, (a[2] * a[7] - a[1] * a[8]) * k, (a[1] * a[5] - a[2] * a[4]) * k,
                c01 * k, (a[0] * a[8] - a[2] * a[6]) * k, (a[2] * a[3] - a[0] * a[5]) * k,
                c02 * k, (a[1] * a[6] - a[0] * a[7]) * k, (a[0] * a[4] - a[1] * a[3]) * k};
    }
}
