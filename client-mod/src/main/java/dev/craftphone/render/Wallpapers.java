package dev.craftphone.render;

import java.util.Random;

/**
 * Paints the wallpapers: landscapes of blocks in layers, in the colours of the theme. Calm at the top, where the clock and the icons are.
 * Pure and repeatable: the same colours and scene give the same picture.
 */
final class Wallpapers {
    private Wallpapers() {}

    private static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000;

    /**
     * @param top    the sky's colour at the top, the one texts are made readable on
     * @param bottom the colour of what is nearest, at the bottom
     * @param glow   the light at the horizon
     * @param ratio  the picture's height for a width of 1
     */
    static int[] paint(int n, String scene, int top, int bottom, int glow, double ratio) {
        float[][] px = new float[n * n][];
        boolean light = luminance(top) > 150;
        Random r = new Random(scene.hashCode() * 31L + top);
        double horizon = switch (scene) { case "ocean" -> 0.66; case "nether" -> 0.74; case "end" -> 0.8; default -> 0.62; };
        sky(px, n, scene, top, bottom, glow, horizon, light, r, ratio);
        switch (scene) {
            case "ocean" -> ocean(px, n, top, bottom, glow, horizon, ratio, r);
            case "nether" -> nether(px, n, top, bottom, glow, ratio, r);
            case "end" -> end(px, n, bottom, glow, ratio, r);
            default -> hills(px, n, scene, top, bottom, glow, horizon, ratio, light, r);
        }
        return dithered(px);
    }

    private static void sky(float[][] px, int n, String scene, int top, int bottom, int glow, double horizon, boolean light, Random r, double ratio) {
        float[] high = rgb(top), low = rgb(mix(top, glow, light ? 0.5f : 0.78f)), middle = rgb(mix(mix(top, glow, 0.3f), light ? WHITE : 0xFF7A3FB0, light ? 0.2f : 0.18f));
        double sunX = scene.equals("ocean") ? 0.5 : 0.68, sunY = (horizon - 0.1) * ratio, size = 0.15;
        boolean sun = !scene.equals("nether") && !scene.equals("aurora") && !scene.equals("end");
        float[] disc = rgb(mix(glow, WHITE, light ? 0.75f : 0.62f)), halo = rgb(mix(glow, WHITE, 0.25f));
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double u = (x + 0.5) / n, v = (y + 0.5) / n, t = Math.min(1, v / horizon);
            float[] c = t < 0.55 ? mix(high, middle, smooth(t / 0.55)) : mix(middle, low, smooth((t - 0.55) / 0.45));
            if (sun) {
                double d = Math.hypot(u - sunX, v * ratio - sunY);
                c = mix(c, halo, (float) (0.5 * Math.exp(-d * d / 0.09)));
                c = mix(c, disc, (float) clamp((size - d) * n / 1.5 + 0.5) * (light ? 0.9f : 0.7f));
            }
            if (scene.equals("aurora")) for (int k = 0; k < 3; k++) { // curtains of light
                double at = 0.2 + 0.1 * k + 0.045 * Math.sin(u * 5 + k * 2.1) + 0.02 * Math.sin(u * 13 + k), up = (at - v) / (0.17 - 0.03 * k), down = (v - at) / 0.02;
                double rays = 0.72 + 0.28 * Math.sin(u * 46 + 6 * Math.sin(u * 7 + k));
                c = mix(c, rgb(k == 1 ? 0xFF8A6BFF : glow), (float) (0.62 * rays * (v < at ? Math.exp(-up * up * 1.6) : Math.exp(-down * down))));
            }
            px[y * n + x] = c;
        }
        if (light) return;
        int stars = scene.equals("end") ? 130 : 70;
        for (int i = 0; i < stars; i++) {
            double u = r.nextDouble(), v = Math.pow(r.nextDouble(), 1.4) * horizon * 0.8;
            int size1 = Math.max(1, n / (r.nextInt(5) == 0 ? 260 : 420)), tall = Math.max(1, (int) Math.round(size1 / ratio));
            square(px, n, (int) (u * n), (int) (v * n), size1, tall, rgb(mix(WHITE, glow, 0.2f)), 0.25f + 0.55f * r.nextFloat() * (float) (1 - v / horizon));
        }
    }

    private static final int LAYERS = 5;

    private static void hills(float[][] px, int n, String scene, int top, int bottom, int glow, double horizon, double ratio, boolean light, Random r) {
        int far = mix(mix(top, glow, light ? 0.42f : 0.5f), bottom, 0.16f);
        for (int layer = 0; layer < LAYERS; layer++) {
            float near = layer / (LAYERS - 1f);
            int columns = Math.round(58 - 34 * near);
            double block = 1.0 / columns, base = horizon - 0.02 + 0.3 * Math.pow(near, 1.25), high = (layer == 0 ? 0.13 : 0.085) * (1 + 0.15 * near);
            double a = r.nextDouble() * 9, b = r.nextDouble() * 9, c = r.nextDouble() * 9;
            int colour = mix(far, bottom, (float) Math.pow(near, 0.75));
            float[] crest = rgb(mix(colour, glow, 0.16f * (1 - near) + 0.05f)), body = rgb(colour), mist = rgb(mix(colour, mix(top, glow, 0.6f), light ? 0.35f : 0.3f * (1 - near)));
            double[] tops = new double[columns];
            for (int i = 0; i < columns; i++) {
                double u = i * block, wave = 0.55 * Math.sin(u * 4.1 + a) + 0.3 * Math.sin(u * 9.3 + b) + 0.15 * Math.sin(u * 21 + c);
                double at = (base - high * (layer == 0 ? Math.abs(wave) * 1.5 - 0.4 : wave)) * ratio;
                tops[i] = Math.round(at / block) * block / ratio; // whole blocks
            }
            for (int x = 0; x < n; x++) {
                int i = Math.min(columns - 1, x * columns / n);
                int y0 = Math.max(0, (int) Math.round(tops[i] * n)), lip = Math.max(1, (int) Math.round(block / ratio * n * 0.35));
                for (int y = y0; y < n; y++) px[y * n + x] = y < y0 + lip ? crest : mix(body, mist, (float) clamp((y - y0) / (0.2 * n)));
            }
            if (layer == 0) continue;
            double woods = scene.equals("forest") ? 0.62 : layer >= 3 ? 0.3 : 0.2;
            for (int i = 1; i < columns - 1; i++) if (r.nextDouble() < woods) { tree(px, n, (i + 0.5) * block, tops[i], block * (0.55 + 0.25 * r.nextDouble()), ratio, mix(body, rgb(bottom), 0.25f), crest, 3 + r.nextInt(3)); i += scene.equals("forest") ? 0 : 1 + r.nextInt(3); }
        }
    }

    /** A spruce of blocks: its foot at (x, foot), so many steps high. */
    private static void tree(float[][] px, int n, double x, double foot, double block, double ratio, float[] colour, float[] lit, int steps) {
        double high = block / ratio, y = foot;
        box(px, n, x - block * 0.25, y - high, block * 0.5, high, colour);
        y -= high * 0.8;
        for (int i = steps; i > 0; i--) {
            double w = block * (0.7 + 0.62 * i);
            box(px, n, x - w / 2, y - high * 0.95, w, high, colour);
            box(px, n, x - w * 0.32, y - high * 1.5, w * 0.64, high * 0.7, colour);
            box(px, n, x - w / 2, y - high * 0.95, w, high * 0.16, mix(colour, lit, 0.5f));
            y -= high * 1.1;
        }
        box(px, n, x - block * 0.22, y - high * 0.9, block * 0.44, high, colour);
    }

    private static void ocean(float[][] px, int n, int top, int bottom, int glow, double horizon, double ratio, Random r) {
        float[] far = rgb(mix(top, glow, 0.5f)), near = rgb(bottom), shine = rgb(mix(glow, WHITE, 0.45f));
        for (int y = (int) (horizon * n); y < n; y++) for (int x = 0; x < n; x++) px[y * n + x] = mix(far, near, smooth(((double) y / n - horizon) / (1 - horizon) * 1.25));
        for (int i = 0; i < 90; i++) { // light on the water, wider and sparser the nearer it is
            double t = Math.pow(r.nextDouble(), 1.3), v = horizon + 0.008 + t * 0.3, w = 0.02 + t * 0.13 * r.nextDouble(), u = 0.5 + (r.nextGaussian() * (0.07 + 0.2 * t)) - w / 2;
            square(px, n, (int) (u * n), (int) (v * n), (int) (w * n), Math.max(1, (int) ((0.002 + 0.006 * t) * n)), shine, (float) (0.5 * (1 - t) + 0.06));
        }
        double block = 1 / 46.0;
        float[] land = rgb(mix(mix(top, glow, 0.3f), bottom, 0.45f)), grass = rgb(mix(mix(top, glow, 0.55f), bottom, 0.25f));
        for (double[] isle : new double[][]{{0.02, 7, 4}, {0.8, 9, 5}}) for (int i = 0; i < isle[1]; i++) { // islands with a few palms
            double u = isle[0] + i * block, up = Math.round(isle[2] * Math.sin(Math.PI * (i + 0.6) / isle[1]) * 0.8) * block / ratio;
            box(px, n, u, horizon - up + 0.004, block * 1.05, up, land);
            box(px, n, u, horizon - up + 0.004, block * 1.05, block / ratio * 0.4, grass);
            if (i % 4 == 2) tree(px, n, u + block / 2, horizon - up + 0.004, block * 0.5, ratio, land, grass, 3);
        }
        cloud(px, n, 0.1, 0.33, 0.016, ratio, rgb(mix(top, WHITE, 0.3f)), r);
        cloud(px, n, 0.62, 0.43, 0.014, ratio, rgb(mix(mix(top, glow, 0.3f), WHITE, 0.3f)), r);
    }

    private static void cloud(float[][] px, int n, double x, double y, double block, double ratio, float[] colour, Random r) {
        for (int row = 0; row < 3; row++) {
            int from = row == 0 ? 4 : row == 1 ? 1 : 0, to = row == 0 ? 9 + r.nextInt(3) : row == 1 ? 14 : 17;
            square(px, n, (int) ((x + from * block) * n), (int) ((y + row * block / ratio) * n), (int) ((to - from) * block * n), (int) Math.ceil(block / ratio * n), colour, 0.5f);
        }
    }

    private static void nether(float[][] px, int n, int top, int bottom, int glow, double ratio, Random r) {
        float[] lava = rgb(glow), hot = rgb(mix(glow, 0xFFFFE070, 0.7f));
        for (int y = (int) (0.8 * n); y < n; y++) for (int x = 0; x < n; x++) px[y * n + x] = mix(hot, mix(lava, rgb(bottom), 0.35f), (float) clamp(((double) y / n - 0.8) * 8));
        for (int layer = 0; layer < 3; layer++) { // rocks from above and from below, the nearer the darker
            float near = layer / 2f;
            int columns = 40 - 10 * layer;
            double block = 1.0 / columns, a = r.nextDouble() * 9, b = r.nextDouble() * 9;
            float[] rock = rgb(mix(mix(top, glow, 0.34f), bottom, 0.35f + 0.6f * near)), edge = mix(rock, lava, 0.35f);
            for (int i = 0; i < columns; i++) {
                double u = i * block, wave = Math.sin(u * 7 + a) * 0.5 + Math.sin(u * 17 + b) * 0.5, side = Math.pow(Math.abs(u - 0.5) * 2, 1.6);
                double down = Math.round((0.02 + (0.13 - 0.05 * near) * Math.max(0, wave) + 0.12 * side * (1 - near * 0.4)) * ratio / block) * block / ratio;
                box(px, n, u, 0, block * 1.02, down, rock);
                box(px, n, u, down - block / ratio * 0.25, block * 1.02, block / ratio * 0.25, edge);
                double up = Math.round((0.1 + 0.06 * near * 0 + 0.09 * Math.max(0, -wave) + 0.13 * side - 0.05 * near) * ratio / block) * block / ratio, y = 1 - Math.max(0.03, up);
                if (side > 0.12 || layer == 2) { box(px, n, u, y, block * 1.02, 1 - y, rock); box(px, n, u, y, block * 1.02, block / ratio * 0.3, edge); }
            }
        }
        for (int i = 0; i < 46; i++) { // sparks
            double v = 0.35 + 0.5 * Math.sqrt(r.nextDouble());
            int s = Math.max(1, n / 300);
            square(px, n, (int) (r.nextDouble() * n), (int) (v * n), s, Math.max(1, (int) Math.round(s / ratio)), hot, (float) (0.15 + 0.75 * (v - 0.3)));
        }
    }

    private static void end(float[][] px, int n, int bottom, int glow, double ratio, Random r) {
        for (double[] isle : new double[][]{{0.06, 0.5, 11, 46, 0.35}, {0.66, 0.6, 13, 42, 0.5}, {0.16, 0.72, 21, 32, 0.78}, {-0.06, 0.93, 30, 26, 1}}) {
            double block = 1 / isle[3];
            float[] stone = rgb(mix(mix(glow, 0xFFF2EEB4, 0.5f), bottom, (float) isle[4] * 0.86f)), under = mix(stone, rgb(bottom), 0.55f), lit = mix(stone, rgb(0xFFF6F2C4), 0.28f);
            int wide = (int) isle[2];
            for (int i = 0; i < wide; i++) {
                double t = Math.sin(Math.PI * (i + 0.5) / wide), u = isle[0] + i * block;
                double deep = Math.max(1, Math.round(t * wide * 0.3 + r.nextInt(3) - 1)) * block / ratio, up = Math.round(t * 1.6) * block / ratio;
                for (int k = 0; k < 6; k++) box(px, n, u, isle[1] - up + (deep + up) * k / 6, block * 1.02, (deep + up) / 6 + 0.002, mix(stone, under, k / 5f));
                box(px, n, u, isle[1] - up, block * 1.02, block / ratio * 0.4, lit);
                if (i % 7 == 3) chorus(px, n, u + block / 2, isle[1] - up, block * 0.55, ratio, rgb(mix(0xFFB77FD0, bottom, (float) isle[4] * 0.45f)), r);
            }
        }
    }

    private static void chorus(float[][] px, int n, double x, double foot, double block, double ratio, float[] colour, Random r) {
        double high = block / ratio, y = foot;
        int tall = 4 + r.nextInt(4), at = 1 + r.nextInt(3), side = r.nextBoolean() ? 1 : -1;
        for (int i = 0; i < tall; i++) { y -= high; box(px, n, x - block * 0.35, y, block * 0.7, high * 1.02, colour); }
        for (int i = 0; i < 3; i++) box(px, n, x + side * (i + 0.5) * block * 0.6 - block * 0.3, foot - (at + 1 + (i == 2 ? 1 : 0)) * high, block * 0.7, high * (i == 2 ? 1.9 : 0.9), colour);
        box(px, n, x - block * 0.6, y - high * 0.9, block * 1.2, high, mix(colour, rgb(WHITE), 0.3f));
    }

    // ---- pixels ----
    private static void box(float[][] px, int n, double x, double y, double w, double h, float[] colour) {
        int x0 = (int) Math.round(x * n), y0 = (int) Math.round(y * n);
        square(px, n, x0, y0, (int) Math.round((x + w) * n) - x0, Math.max(1, (int) Math.round((y + h) * n) - y0), colour, 1);
    }

    private static void square(float[][] px, int n, int x, int y, int w, int h, float[] colour, float alpha) {
        for (int b = Math.max(0, y); b < Math.min(n, y + h); b++) for (int a = Math.max(0, x); a < Math.min(n, x + w); a++)
            px[b * n + a] = alpha >= 1 ? colour : mix(px[b * n + a], colour, alpha);
    }

    /** Whole colour steps with a little noise between them: a slow fade in the dark would show bands. */
    private static int[] dithered(float[][] px) {
        int[] out = new int[px.length];
        Random r = new Random(1);
        for (int i = 0; i < px.length; i++) {
            float d = r.nextFloat();
            out[i] = BLACK | (int) Math.min(255, px[i][0] + d) << 16 | (int) Math.min(255, px[i][1] + d) << 8 | (int) Math.min(255, px[i][2] + d);
        }
        return out;
    }

    private static float[] rgb(int c) { return new float[]{c >> 16 & 255, c >> 8 & 255, c & 255}; }

    private static float[] mix(float[] a, float[] b, float t) { return new float[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t}; }

    static int mix(int a, int b, float t) {
        float[] c = mix(rgb(a), rgb(b), t);
        return BLACK | Math.round(c[0]) << 16 | Math.round(c[1]) << 8 | Math.round(c[2]);
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    private static float smooth(double t) { t = clamp(t); return (float) (t * t * (3 - 2 * t)); }

    private static double luminance(int c) { return 0.299 * (c >> 16 & 255) + 0.587 * (c >> 8 & 255) + 0.114 * (c & 255); }
}
