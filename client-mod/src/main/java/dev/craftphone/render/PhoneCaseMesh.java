package dev.craftphone.render;

import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.render.PhoneMesh.Builder;
import dev.craftphone.render.PhoneMesh.Mat;
import dev.craftphone.render.PhoneMesh.Xf;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What stands out of a phone case, in cubes of one size like Minecraft's own models: ears, a snout, a collar (the pixels of
 * cases/parts.txt, see icons/cases.py), or the figure of the player's skin. In the phone's own space and vertex format (see
 * {@link PhoneMesh}), built once per case and model. Nothing covers the screen, the camera or the buttons.
 */
public final class PhoneCaseMesh {
    private record Key(String phoneCase, PhoneCosmetics.Model model, boolean slim) {}

    private static final Map<Key, PhoneCaseMesh> CACHE = new ConcurrentHashMap<>();
    /** A case's back in pixels. */
    private static final int WIDE = 16, HIGH = 32;
    /** Lines of: case, back or edge, column, row, pixels high or thick, columns, and a colour or - for each pixel. */
    private static final List<String> PARTS = parts();

    final float[] vertices;
    final int[] colours;
    /** How far it reaches beyond the phone's outline: above, and to each side. */
    public final float up, out;

    /** @param slim the skin's arms are three pixels wide instead of four */
    public static PhoneCaseMesh of(PhoneCosmetics.Case c, PhoneCosmetics.Model model, boolean slim) {
        return CACHE.computeIfAbsent(new Key(c.id(), model, slim && c.skin()), k -> new PhoneCaseMesh(c, model, slim));
    }

    private final Builder b;
    private final float w, h, hw, hh;

    private PhoneCaseMesh(PhoneCosmetics.Case c, PhoneCosmetics.Model model, boolean slim) {
        w = model.width(); h = model.height(); hw = w / 2; hh = h / 2;
        b = new Builder(w);
        for (String line : PARTS) if (line.startsWith(c.id() + " ")) cubes(line.split(" "), model.depth() / 2);
        if (c.skin()) figure(model, slim);
        vertices = b.v[Mat.PLAIN.ordinal()].toArray();
        colours = b.c[Mat.PLAIN.ordinal()].toArray();
        float top = hh, side = hw;
        for (int i = 0; i < vertices.length; i += PhoneMesh.STRIDE) { side = Math.max(side, Math.abs(vertices[i])); top = Math.max(top, vertices[i + 1]); }
        up = top - hh;
        out = side - hw;
    }

    private static List<String> parts() {
        try (InputStream in = PhoneCaseMesh.class.getResourceAsStream("/assets/craftphone/textures/gui/cases/parts.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** One cube per pixel, without the sides where two touch. */
    private void cubes(String[] part, float back) {
        int column = Integer.parseInt(part[2]), row = Integer.parseInt(part[3]), columns = Integer.parseInt(part[5]), first = 6, count = part.length - first;
        float px = w / WIDE, py = h / HIGH, size = Float.parseFloat(part[4]) * px;
        boolean edge = part[1].equals("edge");
        float near = edge ? -size / 2 : back, far = edge ? size / 2 : back + size;
        Xf f = new Xf(hw, hh, 0, new float[]{-1, 0, 0}, new float[]{0, 1, 0}, new float[]{0, 0, -1}); // from the upper left corner, seen from behind
        for (int i = 0; i < count; i++) {
            if (part[first + i].equals("-")) continue;
            int c = 0xFF000000 | Integer.parseInt(part[first + i], 16), x = i % columns;
            float x0 = (column + x) * px, x1 = x0 + px, y1 = -(row + i / columns) * py, y0 = y1 - py;
            side(f, c, 0, 0, 1, x0, y0, far, x1, y0, far, x1, y1, far, x0, y1, far);
            if (edge) side(f, c, 0, 0, -1, x1, y0, near, x0, y0, near, x0, y1, near, x1, y1, near);
            if (x == 0 || part[first + i - 1].equals("-")) side(f, c, -1, 0, 0, x0, y0, near, x0, y0, far, x0, y1, far, x0, y1, near);
            if (x == columns - 1 || part[first + i + 1].equals("-")) side(f, c, 1, 0, 0, x1, y0, far, x1, y0, near, x1, y1, near, x1, y1, far);
            if (i < columns || part[first + i - columns].equals("-")) side(f, c, 0, 1, 0, x0, y1, far, x1, y1, far, x1, y1, near, x0, y1, near);
            if (i + columns >= count || part[first + i + columns].equals("-")) side(f, c, 0, -1, 0, x0, y0, near, x1, y0, near, x1, y0, far, x0, y0, far);
        }
    }

    private void side(Xf f, int colour, float nx, float ny, float nz, float... c) {
        for (int i = 0; i < 12; i += 3) b.add(Mat.PLAIN, f.point(c[i], c[i + 1], c[i + 2]), 0.5f, 0.5f, f.dir(nx, ny, nz), colour);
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
