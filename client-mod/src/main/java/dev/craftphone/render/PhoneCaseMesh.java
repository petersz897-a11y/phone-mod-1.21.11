package dev.craftphone.render;

import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.render.PhoneMesh.Builder;
import dev.craftphone.render.PhoneMesh.Mat;
import dev.craftphone.render.PhoneMesh.Outline;
import dev.craftphone.render.PhoneMesh.Ring;
import dev.craftphone.render.PhoneMesh.Xf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What stands out of a phone case: ears, a frog's eyes, a fin, or the figure of the player's skin. In the phone's own space and
 * vertex format (see {@link PhoneMesh}), built once per case and model. Nothing covers the screen, the camera or the buttons.
 */
public final class PhoneCaseMesh {
    private record Key(String phoneCase, PhoneCosmetics.Model model, boolean slim) {}

    private static final Map<Key, PhoneCaseMesh> CACHE = new ConcurrentHashMap<>();
    /** Keeps flat parts apart from the surface they lie on. */
    private static final float LIFT = 0.0004f;

    final float[] vertices;
    final int[] colours;
    /** How far it reaches beyond the phone's outline: above, and to each side. */
    public final float up, out;

    /** @param slim the skin's arms are three pixels wide instead of four */
    public static PhoneCaseMesh of(PhoneCosmetics.Case c, PhoneCosmetics.Model model, boolean slim) {
        return CACHE.computeIfAbsent(new Key(c.id(), model, slim && c.skin()), k -> new PhoneCaseMesh(c, model, slim));
    }

    private final Builder b;
    private final float w, h, hw, hh, half;

    private PhoneCaseMesh(PhoneCosmetics.Case c, PhoneCosmetics.Model model, boolean slim) {
        w = model.width(); h = model.height(); hw = w / 2; hh = h / 2;
        half = Math.min(0.007f, model.depth() * 0.3f); // thinner than the phone, so its lower end is inside the case
        b = new Builder(w);
        switch (c.id()) {
            case "dog" -> both(s -> part(at(s * (hw + 0.05f * w), hh - 0.07f * h, s * 14), Outline.ellipse(0.11f * w, 0.125f * h, 20), 0xFF7A4A22, null, 0));
            case "frog" -> both(this::frogEye);
            case "cat" -> both(s -> part(at(s * 0.3f * w, hh + 0.05f * w, s * -10), triangle(1), 0xFF8D97A8, triangle(0.6f), 0xFFF2A7B5));
            case "panda" -> both(s -> part(at(s * 0.33f * w, hh + 0.04f * w, 0), Outline.ellipse(0.13f * w, 0.13f * w, 20), 0xFF1E1F24, null, 0));
            case "bunny" -> both(s -> part(at(s * 0.2f * w, hh + 0.16f * w, s * -8), Outline.ellipse(0.085f * w, 0.24f * w, 20), 0xFFF7F1F4, Outline.ellipse(0.045f * w, 0.17f * w, 16), 0xFFF5A9C0));
            case "axolotl" -> both(s -> {
                for (int i = 0; i < 3; i++) {
                    Xf gill = at(s * (hw - 0.03f * w), hh - (0.06f + 0.065f * i) * w, s * -(48 + 24 * i));
                    part(gill.at(0, 0.1f * w, 0), Outline.roundedRect(0.024f * w, 0.1f * w, 0.024f * w, 2, 0), 0xFFE0568A, null, 0);
                    ball(gill.at(0, 0.2f * w, 0), 0.036f * w, 10, 0xFFC93A72);
                }
            });
            case "bee" -> both(s -> {
                Xf feeler = at(s * 0.13f * w, hh - 0.01f * w, s * -20);
                part(feeler.at(0, 0.08f * w, 0), Outline.roundedRect(0.016f * w, 0.1f * w, 0.016f * w, 3, 0), 0xFF2A2118, null, 0);
                ball(feeler.at(0, 0.18f * w, 0), 0.042f * w, 10, 0xFF2A2118);
            });
            case "shark" -> part(at(0, hh + 0.05f * w, 0), Outline.polygon(0.03f * w, -0.17f * w, -0.09f * w, 0.15f * w, -0.09f * w, 0.1f * w, 0.17f * w), 0xFF44647F, null, 0);
            case "skin" -> figure(model, slim);
            default -> { }
        }
        vertices = b.v[Mat.PLAIN.ordinal()].toArray();
        colours = b.c[Mat.PLAIN.ordinal()].toArray();
        float top = hh, side = hw;
        for (int i = 0; i < vertices.length; i += PhoneMesh.STRIDE) { side = Math.max(side, Math.abs(vertices[i])); top = Math.max(top, vertices[i + 1]); }
        up = top - hh;
        out = side - hw;
    }

    private interface Side { void build(int sign); }

    private static void both(Side part) { part.build(-1); part.build(1); }

    /** A place in the phone's plane, turned anticlockwise (seen from the front) by so many degrees. */
    private static Xf at(float x, float y, float degrees) {
        float c = (float) Math.cos(Math.toRadians(degrees)), s = (float) Math.sin(Math.toRadians(degrees));
        return new Xf(x, y, 0, new float[]{c, s, 0}, new float[]{-s, c, 0}, new float[]{0, 0, 1});
    }

    private Outline triangle(float k) { return Outline.polygon(0.03f * w * k, -0.14f * w * k, -0.09f * w * k, 0.14f * w * k, -0.09f * w * k, 0, 0.17f * w * k); }

    /** A cushion of this shape, with a flat inner shape on both faces. */
    private void part(Xf at, Outline o, int colour, Outline inner, int innerColour) {
        List<Ring> rings = new ArrayList<>();
        float round = Math.min(half, 0.9f * o.hw); // a sharp corner can't be rounded further than to a point
        for (int k = 0; k <= 6; k++) {
            float c = (float) Math.cos(Math.toRadians(-90 + 30 * k)), s = (float) Math.sin(Math.toRadians(-90 + 30 * k));
            rings.add(new Ring(round * (c - 1), half * s, c * half, s * round, colour, Mat.PLAIN, 0));
        }
        b.sweep(at, o, rings, 0, Mat.PLAIN, colour, Mat.PLAIN, colour);
        if (inner == null) return;
        b.sweep(at, inner, List.of(new Ring(0, half + LIFT, 0, 1, innerColour, Mat.PLAIN, 0)), 0, null, 0, Mat.PLAIN, innerColour);
        b.sweep(at, inner, List.of(new Ring(0, -half - LIFT, 0, -1, innerColour, Mat.PLAIN, 0)), 0, Mat.PLAIN, innerColour, null, 0);
    }

    private void ball(Xf at, float r, int around, int colour) {
        List<Ring> rings = new ArrayList<>();
        int steps = (around + 2) / 3;
        for (int k = 0; k <= steps; k++) {
            double t = Math.toRadians(-81 + 162.0 * k / steps);
            rings.add(new Ring(r * (float) Math.cos(t) - r, r * (float) Math.sin(t), (float) Math.cos(t), (float) Math.sin(t), colour, Mat.PLAIN, 0));
        }
        b.sweep(at, Outline.ellipse(r, r, around), rings, 0, Mat.PLAIN, colour, Mat.PLAIN, colour);
    }

    /** Looks out to the front and to the back. */
    private void frogEye(int s) {
        float r = 0.115f * w;
        Xf eye = at(s * 0.27f * w, hh + 0.055f * w, 0);
        ball(eye, r, 16, 0xFF4E9F3D);
        for (int z = -1; z <= 1; z += 2) {
            ball(eye.at(0, 0.08f * r, z * 0.42f * r), 0.74f * r, 16, 0xFFF6F7EE);
            ball(eye.at(0, 0.08f * r, z * 0.84f * r), 0.4f * r, 10, 0xFF15171A);
        }
    }

    // ---- the player's skin: its front, in blocks that stand out of the case, below the camera ----
    private static final float SKIN = 64, TALL = 32;

    private void figure(PhoneCosmetics.Model model, boolean slim) {
        float camera = w * (model.rugged() ? 0.57f : 0.49f), margin = 0.06f * w, px = (h - camera - 2.2f * margin) / TALL;
        int arm = slim ? 3 : 4;
        // x from the left as seen from behind, y from the soles, size, place of the front in the skin, and of its outer layer
        int[][] parts = {{-4, 24, 8, 8, 8, 8, 40, 8}, {-4, 12, 8, 12, 20, 20, 20, 36}, {-4 - arm, 12, arm, 12, 44, 20, 44, 36}, {4, 12, arm, 12, 36, 52, 52, 52},
                {-4, 0, 4, 12, 4, 20, 4, 36}, {0, 0, 4, 12, 20, 52, 4, 52}};
        Xf back = new Xf(0, -hh + margin, -model.depth() / 2, new float[]{-1, 0, 0}, new float[]{0, 1, 0}, new float[]{0, 0, -1});
        for (int[] p : parts) {
            float high = px * (p[3] == 8 ? 0.7f : 0.5f), x0 = p[0] * px, y0 = p[1] * px, x1 = x0 + p[2] * px, y1 = y0 + p[3] * px;
            float u0 = p[4], v1 = p[5], u1 = u0 + p[2], v0 = v1 + p[3], edge = 0.5f; // the sides repeat the outermost pixels
            quad(back, 0, 0, 1, x0, y0, high, u0, v0, x1, y0, high, u1, v0, x1, y1, high, u1, v1, x0, y1, high, u0, v1);
            quad(back, -1, 0, 0, x0, y0, 0, u0, v0, x0, y0, high, u0 + edge, v0, x0, y1, high, u0 + edge, v1, x0, y1, 0, u0, v1);
            quad(back, 1, 0, 0, x1, y0, high, u1 - edge, v0, x1, y0, 0, u1, v0, x1, y1, 0, u1, v1, x1, y1, high, u1 - edge, v1);
            quad(back, 0, 1, 0, x0, y1, high, u0, v1 + edge, x1, y1, high, u1, v1 + edge, x1, y1, 0, u1, v1, x0, y1, 0, u0, v1);
            quad(back, 0, -1, 0, x0, y0, 0, u0, v0, x1, y0, 0, u1, v0, x1, y0, high, u1, v0 - edge, x0, y0, high, u0, v0 - edge);
            float puff = 0.25f * px, lid = high + 0.15f * px;
            u0 = p[6]; v1 = p[7]; u1 = u0 + p[2]; v0 = v1 + p[3];
            quad(back, 0, 0, 1, x0 - puff, y0 - puff, lid, u0, v0, x1 + puff, y0 - puff, lid, u1, v0, x1 + puff, y1 + puff, lid, u1, v1, x0 - puff, y1 + puff, lid, u0, v1);
        }
    }

    /** Four corners, each x y z and its pixel in the skin. */
    private void quad(Xf f, float nx, float ny, float nz, float... c) {
        for (int i = 0; i < 4; i++) b.add(Mat.PLAIN, f.point(c[i * 5], c[i * 5 + 1], c[i * 5 + 2]), c[i * 5 + 3] / SKIN, c[i * 5 + 4] / SKIN, f.dir(nx, ny, nz), 0xFFFFFFFF);
    }
}
