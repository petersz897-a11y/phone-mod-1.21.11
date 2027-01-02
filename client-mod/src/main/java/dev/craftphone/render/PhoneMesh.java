package dev.craftphone.render;

import dev.craftphone.hold.PhoneCosmetics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The phone as a real mesh, built once per model and cached: a rounded-rectangle body extruded with rounded edges
 * (case-coloured back, metal frame band with a baked highlight, slightly proud front glass), rounded display corners,
 * punch-hole camera, earpiece, side buttons, raised camera module with lenses and flash, bottom port and speaker
 * holes, a small logo, and bumper corners on the rugged model.
 *
 * <p>Phone space: centred at the origin, screen facing +Z, Y up, in blocks. Every quad is wound counter-clockwise
 * seen from outside (back faces are culled) and carries smooth per-vertex normals; a quad whose last two vertices
 * are equal is a triangle. Colours of {@link Mat#CASE} and {@link Mat#FRAME} are grey shades multiplied by the body or
 * frame tint when drawn; the others are final. Pure maths (no Minecraft classes), unit-tested.
 */
public final class PhoneMesh {
    /** One render layer and texture each. LOGO: hidden by a case. Over the screen: MASK (punch-hole), and CORNERS where the screen is painted as a rectangle. */
    public enum Mat { CASE, FRAME, PLAIN, LENS, LOGO, MASK, CORNERS }

    /** Floats per vertex: x y z, u v, nx ny nz. */
    public static final int STRIDE = 8;

    private static final int GLASS = 0xFF0B0C0F, GLASS_RIM = 0xFF30343C, BLACK = 0xFF050506;
    private static final float DISPLAY_ASPECT = (float) LiveScreenPolicy.H / LiveScreenPolicy.W;
    private static final Map<PhoneCosmetics.Model, PhoneMesh> CACHE = new ConcurrentHashMap<>();

    private final float[][] verts;
    private final int[][] colours;
    /** Display rectangle (centred at x = y = 0) and the z of the screen quad, in phone space. */
    public final float displayHalfW, displayHalfH, screenZ;

    public static PhoneMesh of(PhoneCosmetics.Model model) { return CACHE.computeIfAbsent(model, PhoneMesh::new); }

    public float[] vertices(Mat m) { return verts[m.ordinal()]; }

    public int[] colours(Mat m) { return colours[m.ordinal()]; }

    /** Whether the quad starting at q shows its back to a point in phone space: the game would cull it anyway. */
    static boolean facesAway(float[] v, int q, float eyeX, float eyeY, float eyeZ) {
        return behind(v, q, q + STRIDE, q + 2 * STRIDE, eyeX, eyeY, eyeZ) && behind(v, q, q + 2 * STRIDE, q + 3 * STRIDE, eyeX, eyeY, eyeZ);
    }

    private static boolean behind(float[] v, int a, int b, int c, float eyeX, float eyeY, float eyeZ) {
        float ux = v[b] - v[a], uy = v[b + 1] - v[a + 1], uz = v[b + 2] - v[a + 2], wx = v[c] - v[a], wy = v[c + 1] - v[a + 1], wz = v[c + 2] - v[a + 2];
        return (uy * wz - uz * wy) * (eyeX - v[a]) + (uz * wx - ux * wz) * (eyeY - v[a + 1]) + (ux * wy - uy * wx) * (eyeZ - v[a + 2]) <= 0;
    }

    public int vertexCount() { return Arrays.stream(verts).mapToInt(v -> v.length / STRIDE).sum(); }

    // ---- building ----
    private final Builder b;

    private PhoneMesh(PhoneCosmetics.Model model) {
        float w = model.width(), h = model.height(), d = model.depth(), hw = w / 2, hh = h / 2, bz = model.bezel();
        b = new Builder(w);
        // Display: as wide as the side bezels allow, the UI's aspect, centred; bezels come out even.
        float dw = w - 2 * bz, dh = dw * DISPLAY_ASPECT;
        if (dh > h - 2.4f * bz) { dh = h - 2.4f * bz; dw = dh / DISPLAY_ASPECT; }
        displayHalfW = dw / 2;
        displayHalfH = dh / 2;

        float eb = d * 0.34f, ef = d * 0.24f, g = Math.min(0.0012f, d * 0.07f), zb = -d / 2, zf = d / 2, glassZ = zf + g;
        screenZ = glassZ + 0.0006f;
        float bump = model.rugged() ? 0.0065f : 0;
        body(model, eb, ef, g, bump);
        front(model, ef, g, glassZ);
        back(model, zb);
        buttons(model, eb, ef);
        bottom(model, eb, ef);
        verts = new float[Mat.values().length][];
        colours = new int[Mat.values().length][];
        for (Mat m : Mat.values()) {
            verts[m.ordinal()] = b.v[m.ordinal()].toArray();
            colours[m.ordinal()] = b.c[m.ordinal()].toArray();
        }
    }

    private void body(PhoneCosmetics.Model model, float eb, float ef, float g, float bump) {
        float d = model.depth(), zb = -d / 2, zf = d / 2;
        Outline o = Outline.roundedRect(model.width() / 2, model.height() / 2, model.radius(), 8, bump > 0 ? model.radius() : 0);
        List<Ring> rings = new ArrayList<>();
        float[] backShade = {0.84f, 0.87f, 0.70f, 0.78f};
        for (int k = 0; k <= 3; k++) { // back edge: quarter circle, the case wraps the first part, then the frame
            double t = Math.toRadians(-90 + 30 * k);
            Mat mat = k <= 1 ? Mat.CASE : Mat.FRAME;
            rings.add(new Ring(-eb + eb * (float) Math.cos(t), zb + eb + eb * (float) Math.sin(t), (float) Math.cos(t), (float) Math.sin(t),
                    gray(backShade[k]), mat, k / 3f));
        }
        float side0 = zb + eb, side1 = zf - ef;
        float[] sideAt = {0.35f, 0.62f, 1f}, sideShade = {0.97f, 0.9f, 0.8f}; // a soft highlight line below the middle
        for (int k = 0; k < 3; k++) rings.add(new Ring(0, side0 + (side1 - side0) * sideAt[k], 1, 0, gray(sideShade[k]), Mat.FRAME, 1));
        float[] frontShade = {0.9f, 1f, 0.82f};
        for (int k = 1; k <= 3; k++) { // front edge: quarter circle up to the glass; bright rim where it turns
            double t = Math.toRadians(30 * k);
            rings.add(new Ring(-ef + ef * (float) Math.cos(t), zf - ef + ef * (float) Math.sin(t), (float) Math.cos(t), (float) Math.sin(t),
                    gray(frontShade[k - 1]), Mat.FRAME, 1 - k / 3f));
        }
        rings.add(new Ring(-ef, zf, 0.6f, 0.8f, GLASS_RIM, Mat.PLAIN, 0)); // the glass sits slightly proud: lighter edge
        rings.add(new Ring(-ef - g, zf + g, 0, 1, GLASS, Mat.PLAIN, 0));
        b.sweep(Xf.ID, o, rings, bump, Mat.CASE, gray(0.86f), Mat.PLAIN, GLASS);
    }

    /** Glass details: earpiece, rounded display corners and the punch-hole camera (the last two over the screen). */
    private void front(PhoneCosmetics.Model model, float ef, float g, float glassZ) {
        float w = model.width(), hh = model.height() / 2, unit = displayHalfW * 2 / LiveScreenPolicy.W; // one GUI unit
        float glassTop = hh - ef - g;
        b.plate(Xf.ID.at(0, (glassTop + displayHalfH) / 2, glassZ + 0.0003f), w * 0.11f, Math.min(0.0008f, (glassTop - displayHalfH) * 0.2f),
                4, 0, Mat.PLAIN, 0xFF1F232A);
        float maskZ = screenZ + 0.0005f, rd = CORNER * unit;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                float px = sx * displayHalfW, py = sy * displayHalfH, cx = sx * (displayHalfW - rd), cy = sy * (displayHalfH - rd);
                double start = sx > 0 ? (sy > 0 ? 0 : -90) : (sy > 0 ? 90 : 180); // the quarter arc facing this corner
                for (int k = 0; k < 6; k++) {
                    double t0 = Math.toRadians(start + 15 * k), t1 = Math.toRadians(start + 15 * (k + 1));
                    b.tri(Mat.CORNERS, GLASS, 0, 0, 1, px, py, maskZ, cx + rd * (float) Math.cos(t0), cy + rd * (float) Math.sin(t0), maskZ,
                            cx + rd * (float) Math.cos(t1), cy + rd * (float) Math.sin(t1), maskZ);
                }
            }
        }
        float rp = 3.2f * unit;
        Outline hole = Outline.roundedRect(rp, rp, rp, 4, 0);
        b.sweep(Xf.ID.at(0, displayHalfH - 7 * unit, maskZ), hole, List.of(new Ring(0, 0, 0, 1, BLACK, Mat.MASK, 0),
                new Ring(-0.45f * rp, 0, 0, 1, BLACK, Mat.MASK, 0)), 0, null, 0, Mat.MASK, 0xFF16213F);
    }

    private static final int CORNER = 8, CORNER_STEPS = 8; // radius of the display's corners in GUI units

    /** The display with its round corners: heights from bottom to top, and half its width at each. */
    float[][] displayRows() {
        float r = displayHalfW * 2 / LiveScreenPolicy.W * CORNER;
        float[][] rows = new float[2 * CORNER_STEPS + 2][];
        for (int i = 0; i <= CORNER_STEPS; i++) {
            double t = Math.PI / 2 * i / CORNER_STEPS;
            float y = displayHalfH - r + r * (float) Math.cos(t), w = displayHalfW - r + r * (float) Math.sin(t);
            rows[i] = new float[]{-y, w};
            rows[rows.length - 1 - i] = new float[]{y, w};
        }
        return rows;
    }

    /** Back: raised camera module (metal surround, smoked glass plate), lenses, flash, logo; screws on the rugged model. */
    private void back(PhoneCosmetics.Model model, float zb) {
        float w = model.width(), hw = w / 2, hh = model.height() / 2, d = model.depth();
        Xf back = new Xf(0, 0, zb, new float[]{-1, 0, 0}, new float[]{0, 1, 0}, new float[]{0, 0, -1}); // x right seen from behind
        float cs = w * (model.rugged() ? 0.5f : 0.42f), m = w * 0.07f, bh = Math.max(0.003f, d * 0.2f);
        float mx = -hw + m + cs / 2, my = hh - m - cs / 2;
        Outline module = Outline.roundedRect(cs / 2, cs / 2, cs * 0.3f, 6, 0);
        b.sweep(back.at(mx, my, 0), module, List.of(
                new Ring(0, -0.001f, 1, 0, gray(0.72f), Mat.FRAME, 0),
                new Ring(0, bh * 0.6f, 1, 0, gray(0.95f), Mat.FRAME, 0),
                new Ring(-bh * 0.35f, bh, 0.6f, 0.8f, gray(1f), Mat.FRAME, 0),
                new Ring(-bh * 0.35f, bh, 0, 1, 0xFF1B1E24, Mat.PLAIN, 0)), 0, null, 0, Mat.PLAIN, 0xFF1B1E24);
        float lr = cs * 0.2f, lh = Math.max(0.0012f, bh * 0.5f), q = cs * 0.22f;
        float[][] lenses = model.rugged() ? new float[][]{{-q, q}, {-q, -q}, {q, -q}} : new float[][]{{-q, q}, {-q, -q}};
        Outline lens = Outline.roundedRect(lr, lr, lr, 4, 0);
        for (float[] p : lenses) {
            b.sweep(back.at(mx + p[0], my + p[1], bh), lens, List.of(
                    new Ring(0, -0.0005f, 1, 0, gray(0.7f), Mat.FRAME, 0),
                    new Ring(0, lh * 0.7f, 1, 0, gray(0.95f), Mat.FRAME, 0),
                    new Ring(-0.15f * lr, lh, 0.5f, 0.87f, gray(1f), Mat.FRAME, 0),
                    new Ring(-0.15f * lr, lh, 0, 1, 0xFF0E0F12, Mat.PLAIN, 0),
                    new Ring(-0.28f * lr, lh, 0, 1, 0xFF0E0F12, Mat.PLAIN, 0),
                    new Ring(-0.28f * lr, lh, -1, 0, 0xFF08090B, Mat.PLAIN, 0), // hard edge into the recess
                    new Ring(-0.28f * lr, lh * 0.45f, -1, 0, 0xFF08090B, Mat.PLAIN, 0)), 0, null, 0, Mat.LENS, 0xFFFFFFFF);
        }
        float fr = cs * 0.085f;
        Outline flash = Outline.roundedRect(fr, fr, fr, 4, 0);
        b.sweep(back.at(mx + q * 1.1f, my + q * 1.1f, bh), flash, List.of(
                new Ring(0, -0.0005f, 1, 0, 0xFFB8BCC4, Mat.PLAIN, 0),
                new Ring(0, 0.0006f, 1, 0, 0xFFD5D8DE, Mat.PLAIN, 0)), 0, null, 0, Mat.PLAIN, 0xFFF3EACB);
        if (!model.rugged()) b.plate(back.at(mx + q * 1.1f, my - q * 1.1f, bh + 0.0002f), cs * 0.035f, cs * 0.035f, 3, 0, Mat.PLAIN, BLACK); // microphone
        // Logo: a small brushed-metal ring with a dot beside it (an abstract mark, no brand).
        float gr = w * 0.045f, ly = -model.height() * 0.06f;
        b.sweep(back.at(0, ly, 0.0003f), Outline.roundedRect(gr, gr, gr, 5, 0), List.of(new Ring(0, 0, 0, 1, gray(0.95f), Mat.LOGO, 0),
                new Ring(-gr * 0.28f, 0, 0, 1, gray(0.95f), Mat.LOGO, 0)), 0, null, 0, null, 0);
        b.plate(back.at(gr * 0.95f, ly + gr * 0.95f, 0.0003f), gr * 0.22f, gr * 0.22f, 2, 0, Mat.LOGO, gray(1f));
        if (model.rugged()) {
            float sr = w * 0.018f, in = model.radius() * 0.75f;
            for (int i = 0; i < 4; i++) {
                float sx = (i % 2 == 0 ? -1 : 1) * (hw - in), sy = (i < 2 ? 1 : -1) * (hh - in);
                if (i == 0) continue; // the camera module sits in that corner
                b.plate(back.at(sx, sy, 0.0003f), sr, sr, 3, sr, Mat.FRAME, gray(0.8f));
                b.plate(back.at(sx, sy, 0.0006f), sr * 0.45f, sr * 0.12f, 1, 0, Mat.PLAIN, BLACK);
            }
        }
    }

    /** Volume up/down on the left, power on the right: rounded metal keys standing out of the frame. */
    private void buttons(PhoneCosmetics.Model model, float eb, float ef) {
        float hw = model.width() / 2, h = model.height(), d = model.depth(), zmid = (-d / 2 + eb + d / 2 - ef) / 2;
        float t = Math.min(d * 0.17f, (d - eb - ef) * 0.4f), p = model.rugged() ? 0.003f : 0.0022f;
        Xf right = new Xf(hw, 0, zmid, new float[]{0, 0, -1}, new float[]{0, 1, 0}, new float[]{1, 0, 0});
        Xf left = new Xf(-hw, 0, zmid, new float[]{0, 0, 1}, new float[]{0, 1, 0}, new float[]{-1, 0, 0});
        button(right.at(0, h * 0.13f, 0), t, h * 0.07f, p);
        button(left.at(0, h * 0.22f, 0), t, h * 0.055f, p);
        button(left.at(0, h * 0.08f, 0), t, h * 0.055f, p);
    }

    private void button(Xf at, float halfThick, float halfLen, float p) {
        b.sweep(at, Outline.roundedRect(halfThick, halfLen, halfThick * 0.95f, 2, 0), List.of(
                new Ring(0, -0.0015f, 1, 0, gray(0.75f), Mat.FRAME, 0),
                new Ring(0, p * 0.55f, 1, 0, gray(0.95f), Mat.FRAME, 0),
                new Ring(-halfThick * 0.45f, p, 0.55f, 0.83f, gray(1f), Mat.FRAME, 0)), 0, null, 0, Mat.FRAME, gray(0.88f));
    }

    /** Bottom edge: charging port and speaker / microphone holes. */
    private void bottom(PhoneCosmetics.Model model, float eb, float ef) {
        float w = model.width(), d = model.depth(), zmid = (-d / 2 + eb + d / 2 - ef) / 2, band = d - eb - ef;
        Xf bottom = new Xf(0, -model.height() / 2, zmid, new float[]{1, 0, 0}, new float[]{0, 0, 1}, new float[]{0, -1, 0});
        float ph = Math.min(0.0028f, band * 0.3f);
        b.plate(bottom.at(0, 0, 0.0002f), w * 0.06f, ph, 4, ph, Mat.PLAIN, BLACK);
        float hr = Math.min(0.0011f, band * 0.14f);
        for (int side = -1; side <= 1; side += 2) {
            for (int k = 0; k < 5; k++) b.plate(bottom.at(side * (w * 0.1f + k * 0.0045f), 0, 0.0002f), hr, hr, 2, hr, Mat.PLAIN, BLACK);
        }
    }

    static int gray(float f) {
        int v = Math.round(255 * Math.max(0, Math.min(1, f)));
        return 0xFF000000 | v << 16 | v << 8 | v;
    }

    // ---- geometry helpers ----

    /** A cross-section point of a swept part: offset from the outline (negative = inwards), height, normal, colour. */
    record Ring(float off, float z, float nOff, float nz, int colour, Mat mat, float bumpWeight) {}

    /** Local frame: origin and right-handed orthonormal axes (ez = ex x ey), so winding survives the transform. */
    record Xf(float ox, float oy, float oz, float[] ex, float[] ey, float[] ez) {
        static final Xf ID = new Xf(0, 0, 0, new float[]{1, 0, 0}, new float[]{0, 1, 0}, new float[]{0, 0, 1});

        Xf at(float x, float y, float z) {
            return new Xf(ox + x * ex[0] + y * ey[0] + z * ez[0], oy + x * ex[1] + y * ey[1] + z * ez[1], oz + x * ex[2] + y * ey[2] + z * ez[2], ex, ey, ez);
        }

        float[] point(float x, float y, float z) { return new float[]{ox + x * ex[0] + y * ey[0] + z * ez[0], oy + x * ex[1] + y * ey[1] + z * ez[1], oz + x * ex[2] + y * ey[2] + z * ez[2]}; }

        float[] dir(float x, float y, float z) {
            float[] v = {x * ex[0] + y * ey[0] + z * ez[0], x * ex[1] + y * ey[1] + z * ez[1], x * ex[2] + y * ey[2] + z * ez[2]};
            float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
            return l < 1e-9f ? new float[]{0, 0, 1} : new float[]{v[0] / l, v[1] / l, v[2] / l};
        }
    }

    /** Closed counter-clockwise rounded-rectangle outline with outward normals; a circle when r = hw = hh. */
    static final class Outline {
        final float[] x, y, nx, ny, s, bump;
        final float hw;
        final int n;

        private Outline(List<float[]> pts, float hw) {
            n = pts.size();
            x = new float[n]; y = new float[n]; nx = new float[n]; ny = new float[n]; s = new float[n]; bump = new float[n];
            for (int i = 0; i < n; i++) {
                float[] p = pts.get(i);
                x[i] = p[0]; y[i] = p[1]; nx[i] = p[2]; ny[i] = p[3]; bump[i] = p[4];
                if (i > 0) s[i] = s[i - 1] + (float) Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
            }
            this.hw = hw;
        }

        /**
         * seg segments per corner. fade > 0 adds bumper weights: 1 on the corners, easing to 0 within fade along the
         * straight edges (extra points there), so swept rings with a bump weight bulge out at the corners only.
         */
        static Outline roundedRect(float hw, float hh, float r, int seg, float fade) {
            r = Math.min(r, Math.min(hw, hh));
            float[][] centres = {{hw - r, -hh + r}, {hw - r, hh - r}, {-hw + r, hh - r}, {-hw + r, -hh + r}};
            List<float[]> pts = new ArrayList<>();
            for (int c = 0; c < 4; c++) {
                for (int i = 0; i <= seg; i++) {
                    double t = Math.toRadians(-90 + 90 * c + 90.0 * i / seg);
                    add(pts, centres[c][0] + r * (float) Math.cos(t), centres[c][1] + r * (float) Math.sin(t), (float) Math.cos(t), (float) Math.sin(t), 1);
                }
                if (fade <= 0) continue;
                float[] a = pts.get(pts.size() - 1), next = centres[(c + 1) % 4];
                double t = Math.toRadians(90 * (c + 1) - 90);
                float bx = next[0] + r * (float) Math.cos(t), by = next[1] + r * (float) Math.sin(t); // start of the next corner
                float len = (float) Math.hypot(bx - a[0], by - a[1]);
                if (len < 2 * fade + 1e-6f) continue;
                float[] at = {0.5f, 1f};
                for (float f : at) add(pts, a[0] + (bx - a[0]) * f * fade / len, a[1] + (by - a[1]) * f * fade / len, a[2], a[3], ease(f));
                for (int i = at.length - 1; i >= 0; i--) {
                    float f = at[i];
                    add(pts, bx + (a[0] - bx) * f * fade / len, by + (a[1] - by) * f * fade / len, a[2], a[3], ease(f));
                }
            }
            float[] first = pts.get(0), last = pts.get(pts.size() - 1);
            if (Math.abs(first[0] - last[0]) < 1e-7f && Math.abs(first[1] - last[1]) < 1e-7f) pts.remove(pts.size() - 1);
            return new Outline(pts, hw);
        }

        /** An upright ellipse with n points. Its hw is the radius of its sharpest bend: it can be made smaller by that much. */
        static Outline ellipse(float rx, float ry, int n) {
            List<float[]> pts = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                float c = (float) Math.cos(2 * Math.PI * i / n), s = (float) Math.sin(2 * Math.PI * i / n), l = (float) Math.hypot(c / rx, s / ry);
                add(pts, rx * c, ry * s, c / rx / l, s / ry / l, 0);
            }
            return new Outline(pts, Math.min(rx, ry) * Math.min(rx, ry) / Math.max(rx, ry));
        }

        /** A convex shape around the origin with corners rounded by r; its corners x, y, x, y ... anticlockwise. Its hw is r. */
        static Outline polygon(float r, float... c) {
            int n = c.length / 2, seg = 4;
            float[] edge = new float[n]; // the direction each edge faces
            for (int i = 0; i < n; i++) { int j = (i + 1) % n; edge[i] = (float) Math.atan2(c[2 * i] - c[2 * j], c[2 * j + 1] - c[2 * i + 1]); }
            List<float[]> pts = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                float from = edge[(i + n - 1) % n], turn = edge[i] - from;
                if (turn < 0) turn += (float) (2 * Math.PI);
                float in = r / (float) Math.cos(turn / 2), middle = from + turn / 2, x = c[2 * i] - in * (float) Math.cos(middle), y = c[2 * i + 1] - in * (float) Math.sin(middle);
                for (int k = 0; k <= seg; k++) { float nx = (float) Math.cos(from + turn * k / seg), ny = (float) Math.sin(from + turn * k / seg); add(pts, x + r * nx, y + r * ny, nx, ny, 0); }
            }
            return new Outline(pts, r);
        }

        private static float ease(float t) { return 1 - t * t * (3 - 2 * t); }

        private static void add(List<float[]> pts, float x, float y, float nx, float ny, float bump) {
            if (!pts.isEmpty()) {
                float[] p = pts.get(pts.size() - 1);
                if (Math.abs(p[0] - x) < 1e-7f && Math.abs(p[1] - y) < 1e-7f) return; // zero-length straight edge (circles)
            }
            pts.add(new float[]{x, y, nx, ny, bump});
        }
    }

    static final class Builder {
        final FloatList[] v = new FloatList[Mat.values().length];
        final IntList[] c = new IntList[Mat.values().length];
        final float phoneW;

        Builder(float phoneW) {
            this.phoneW = phoneW;
            for (int i = 0; i < v.length; i++) { v[i] = new FloatList(); c[i] = new IntList(); }
        }

        /**
         * Sweeps the outline through the rings (each strip takes the material of its upper ring; strips of zero height
         * are skipped, so repeating a ring changes material or colour with a hard edge). Optional flat caps close the
         * first ring (facing local -z) and the last (facing local +z).
         */
        void sweep(Xf f, Outline o, List<Ring> rings, float bump, Mat bottomCap, int bottomColour, Mat topCap, int topColour) {
            for (int k = 1; k < rings.size(); k++) {
                Ring a = rings.get(k - 1), r = rings.get(k);
                if (Math.abs(a.off() - r.off()) < 1e-6f && Math.abs(a.z() - r.z()) < 1e-6f) continue;
                for (int i = 0; i < o.n; i++) {
                    int j = (i + 1) % o.n;
                    ring(f, o, i, a, bump, r.mat());
                    ring(f, o, j, a, bump, r.mat());
                    ring(f, o, j, r, bump, r.mat());
                    ring(f, o, i, r, bump, r.mat());
                }
            }
            if (topCap != null) cap(f, o, rings.get(rings.size() - 1), topCap, topColour, true);
            if (bottomCap != null) cap(f, o, rings.get(0), bottomCap, bottomColour, false);
        }

        /** A flat rounded plate facing local +z (decals: holes, port, logo, screws). */
        void plate(Xf at, float hw, float hh, int seg, float r, Mat mat, int colour) {
            Outline o = Outline.roundedRect(hw, hh, r <= 0 ? Math.min(hw, hh) : r, seg, 0);
            cap(at, o, new Ring(0, 0, 0, 1, colour, mat, 0), mat, colour, true);
        }

        private void cap(Xf f, Outline o, Ring r, Mat mat, int colour, boolean up) {
            float[] n = f.dir(0, 0, up ? 1 : -1), centre = f.point(0, 0, r.z());
            float radius = o.hw + r.off();
            for (int i = 0; i < o.n; i++) {
                int j = (i + 1) % o.n;
                int p = up ? i : j, q = up ? j : i;
                emit(mat, centre, 0, 0, radius, n, colour);
                float[] a = f.point(o.x[p] + r.off() * o.nx[p], o.y[p] + r.off() * o.ny[p], r.z());
                float[] bq = f.point(o.x[q] + r.off() * o.nx[q], o.y[q] + r.off() * o.ny[q], r.z());
                emit(mat, a, o.x[p] + r.off() * o.nx[p], o.y[p] + r.off() * o.ny[p], radius, n, colour);
                emit(mat, bq, o.x[q] + r.off() * o.nx[q], o.y[q] + r.off() * o.ny[q], radius, n, colour);
                emit(mat, bq, o.x[q] + r.off() * o.nx[q], o.y[q] + r.off() * o.ny[q], radius, n, colour);
            }
        }

        private void ring(Xf f, Outline o, int i, Ring r, float bump, Mat mat) {
            float off = r.off() + o.bump[i] * bump * r.bumpWeight(), lx = o.x[i] + off * o.nx[i], ly = o.y[i] + off * o.ny[i];
            float[] p = f.point(lx, ly, r.z()), n = f.dir(r.nOff() * o.nx[i], r.nOff() * o.ny[i], r.nz());
            float u, vv;
            if (mat == Mat.CASE) { u = 0.5f - p[0] / phoneW; vv = 0.5f - p[1] / phoneW; }
            else { u = o.s[i] / 0.08f; vv = r.z() / 0.02f; } // brushed metal runs along the outline
            add(mat, p, u, vv, n, r.colour());
        }

        /** Cap vertex: case material maps in phone space (pattern continues over the back edge), lens over its disc. */
        private void emit(Mat mat, float[] p, float lx, float ly, float radius, float[] n, int colour) {
            float u, vv;
            switch (mat) {
                case CASE -> { u = 0.5f - p[0] / phoneW; vv = 0.5f - p[1] / phoneW; }
                case LENS -> { u = 0.5f + lx / (2 * radius); vv = 0.5f - ly / (2 * radius); }
                default -> { u = lx / 0.04f; vv = ly / 0.04f; }
            }
            add(mat, p, u, vv, n, colour);
        }

        /** Triangle (as a quad with a repeated vertex), turned to face the given normal. */
        void tri(Mat mat, int colour, float nx, float ny, float nz, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
            float ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
            float dot = (uy * vz - uz * vy) * nx + (uz * vx - ux * vz) * ny + (ux * vy - uy * vx) * nz;
            float[] n = {nx, ny, nz}, a = {ax, ay, az}, p = {bx, by, bz}, q = {cx, cy, cz};
            if (dot < 0) { float[] t = p; p = q; q = t; }
            add(mat, a, 0.5f, 0.5f, n, colour);
            add(mat, p, 0.5f, 0.5f, n, colour);
            add(mat, q, 0.5f, 0.5f, n, colour);
            add(mat, q, 0.5f, 0.5f, n, colour);
        }

        void add(Mat mat, float[] p, float u, float vv, float[] n, int colour) {
            FloatList l = v[mat.ordinal()];
            l.add(p[0]); l.add(p[1]); l.add(p[2]); l.add(u); l.add(vv); l.add(n[0]); l.add(n[1]); l.add(n[2]);
            c[mat.ordinal()].add(colour);
        }
    }

    static final class FloatList {
        float[] a = new float[256];
        int n;

        void add(float f) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = f; }

        float[] toArray() { return Arrays.copyOf(a, n); }
    }

    static final class IntList {
        int[] a = new int[64];
        int n;

        void add(int i) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = i; }

        int[] toArray() { return Arrays.copyOf(a, n); }
    }
}
