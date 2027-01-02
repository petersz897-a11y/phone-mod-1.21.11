package dev.craftphone.render;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.craftphone.store.GameStore;
import dev.craftphone.ui.Theme;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

/**
 * Phone materials generated once at runtime (image files only for the app icons, see icons/make.py): grayscale case patterns and brushed metal (tinted with
 * the body / frame colour when drawn) and a camera lens. Tileable, 128 px, mipmapped with trilinear filtering so they
 * stay calm when the phone is small on screen. The pixel functions are pure and unit-tested.
 */
public final class PhoneTextures {
    private PhoneTextures() {}

    public static final int SIZE = 128;
    private static final Map<String, Identifier> CACHE = new HashMap<>();
    private static final Map<String, CompletableFuture<int[]>> ICONS = new HashMap<>();

    /** Case pattern (also "white" for untextured parts). Render thread only. */
    public static Identifier get(String pattern) { return texture("case_" + pattern, () -> casePixels(pattern)); }

    public static Identifier metal() { return texture("metal", PhoneTextures::metalPixels); }

    public static Identifier lens() { return texture("lens", PhoneTextures::lensPixels); }

    /** White disc filling the texture, transparent around it: the smooth corners of the phone's interface. */
    public static Identifier disc() { return texture("disc", () -> discPixels(false)); }

    /** The opposite: what lies outside the disc, to round off the corners of something already drawn. */
    public static Identifier outside() { return texture("outside", () -> discPixels(true)); }

    /** Pixels around the wallpaper that are not drawn: the picture repeats, and its other side would shine through at the edge. */
    public static final int WALLPAPER_EDGE = 1;

    /**
     * The whole wallpaper for a screen of this shape. Ready mixed, because Minecraft up to 1.21.1 leaves out pixels that are less than
     * a tenth there, which gives a glow a hard edge.
     */
    public static Identifier wallpaper(int top, int bottom, int accent, int width, int height) {
        return texture(String.format("wallpaper_%08x_%08x_%08x_%d_%d", top, bottom, accent, width, height), () -> wallpaperPixels(top, bottom, accent, (double) height / width));
    }

    /** An app's icon in its rounded shape; null while its file is still being read, and when it has none. */
    public static Identifier icon(String app) {
        CompletableFuture<int[]> pixels = ICONS.computeIfAbsent(app, a -> CompletableFuture.supplyAsync(() -> iconPixels(a)));
        return pixels.isDone() && pixels.join() != null ? texture("icon_" + app, pixels::join) : null;
    }

    /** After a new one was downloaded for it. Render thread only. */
    public static void forgetIcon(String app) {
        ICONS.remove(app);
        Identifier old = CACHE.remove("icon_" + app);
        if (old != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(old);
    }

    /** The back of a case with its own colours; null while its file is still being read. */
    public static Identifier casePicture(String id) { return picture("cases/" + id); }

    /** The small pictures of those cases to choose from, in one (icons/cases.py); null while the file is still being read. */
    public static Identifier casePreviews() { return picture("cases/previews"); }

    private static Identifier picture(String file) {
        CompletableFuture<int[]> pixels = ICONS.computeIfAbsent("/" + file, a -> CompletableFuture.supplyAsync(() -> read("textures/gui/" + file + ".png")));
        return pixels.isDone() && pixels.join() != null ? texture(file, pixels::join) : null;
    }

    /** The white symbols of the buttons (icons/symbols.py); null while the file is still being read. */
    public static Identifier symbols() {
        CompletableFuture<int[]> pixels = ICONS.computeIfAbsent("/symbols", a -> CompletableFuture.supplyAsync(() -> read("textures/gui/symbols.png")));
        return pixels.isDone() && pixels.join() != null ? texture("symbols", pixels::join) : null;
    }

    private static Identifier texture(String name, java.util.function.Supplier<int[]> pixels) {
        return CACHE.computeIfAbsent(name, n -> {
            Identifier id = Identifier.of("craftphone", "dynamic/" + n);
            MinecraftClient.getInstance().getTextureManager().registerTexture(id, new MipTexture(id.toString(), pixels.get()));
            return id;
        });
    }

    // ---- pixels (ARGB, SIZE x SIZE, row-major) ----

    static int[] discPixels(boolean outside) {
        int[] px = new int[SIZE * SIZE];
        double c = SIZE / 2.0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            double inside = c - Math.hypot(x + 0.5 - c, y + 0.5 - c) + 0.5; // about how much of the pixel the disc covers
            double alpha = Math.max(0, Math.min(1, inside));
            px[y * SIZE + x] = (int) Math.round(255 * (outside ? 1 - alpha : alpha)) << 24 | 0xFFFFFF;
        }
        return px;
    }

    /** The two colours from top to bottom, with a glow around the left side at a third of the width from the top and one around the lower right corner. */
    static int[] wallpaperPixels(int top, int bottom, int accent, double ratio) {
        int[] px = new int[SIZE * SIZE];
        int second = Theme.mix(accent, 0xFFB04CFF, 0.6f);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            double u = (x + 0.5 - WALLPAPER_EDGE) / (SIZE - 2 * WALLPAPER_EDGE), v = (y + 0.5 - WALLPAPER_EDGE) / (SIZE - 2 * WALLPAPER_EDGE);
            int color = Theme.mix(top, bottom, (float) Math.max(0, Math.min(1, v)));
            color = Theme.mix(color, accent, 0.28f * glow(Math.hypot(u, v * ratio - 1 / 3.0)));
            px[y * SIZE + x] = Theme.mix(color, second, 0.25f * glow(Math.hypot(1 - u, (1 - v) * ratio))) | 0xFF000000;
        }
        return px;
    }

    /** Light that fades out evenly from the middle (1) to a distance of 1 (0). */
    private static float glow(double distance) {
        double left = Math.max(0, 1 - distance);
        return (float) (left * left * (3 - 2 * left));
    }

    /** The icon's square picture, cut to a shape whose sides run into its corners without a visible seam (a superellipse). */
    static int[] iconPixels(String app) {
        int[] px = app.startsWith(GameStore.APP) ? downloaded(GameStore.icon(app.substring(GameStore.APP.length()))) : read("icons/" + app + ".png");
        if (px == null) return null;
        int n = (int) Math.sqrt(px.length);
        double c = n / 2.0, half = c - 1; // one clear pixel around it, so that its edges are smooth too
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            double u = Math.abs(x + 0.5 - c) / half, v = Math.abs(y + 0.5 - c) / half;
            double inside = (1 - Math.pow(Math.pow(u, 5) + Math.pow(v, 5), 0.2)) * half + 0.5;
            px[y * n + x] = (int) Math.round(255 * Math.max(0, Math.min(1, inside))) << 24 | px[y * n + x] & 0xFFFFFF;
        }
        return px;
    }

    private static final int MAX_ICON = 512;

    /** A game's icon from the store: square, and a power of two wide as textures need it. */
    private static int[] downloaded(Path file) {
        if (!Files.isRegularFile(file)) return null;
        try {
            BufferedImage img = ImageIO.read(file.toFile());
            int n = img == null ? 0 : img.getWidth();
            if (n == 0 || n != img.getHeight() || n > MAX_ICON || Integer.bitCount(n) != 1) throw new IOException("not a square icon");
            return img.getRGB(0, 0, n, n, null, 0, n);
        } catch (IOException e) {
            LoggerFactory.getLogger("PhoneOS").warn("[PhoneOS] No picture {}: {}", file, e.toString());
            return null;
        }
    }

    /** The pixels of a square picture in the mod's assets, or null. */
    private static int[] read(String file) {
        try (InputStream in = PhoneTextures.class.getResourceAsStream("/assets/craftphone/" + file)) {
            if (in == null) return null;
            BufferedImage img = ImageIO.read(in);
            int n = img.getWidth();
            return img.getRGB(0, 0, n, n, null, 0, n);
        } catch (IOException e) {
            LoggerFactory.getLogger("PhoneOS").warn("[PhoneOS] No picture {}: {}", file, e.toString());
            return null;
        }
    }

    static int[] casePixels(String pattern) {
        int[] px = new int[SIZE * SIZE];
        Random r = new Random(pattern.hashCode());
        float[][] cells = cellPoints(r, 4); // leather pebbles
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) px[y * SIZE + x] = gray(shade(pattern, x, y, r, cells));
        return px;
    }

    private static int shade(String pattern, int x, int y, Random r, float[][] cells) {
        return switch (pattern) {
            case "carbon" -> { // 2x2 twill: tows 4 px wide, rounded across, alternating direction
                int cx = x / 4, cy = y / 4;
                boolean horizontal = Math.floorMod(cx + cy, 4) < 2;
                double across = horizontal ? (y % 4 + 0.5) / 4 : (x % 4 + 0.5) / 4;
                yield (horizontal ? 96 : 70) + (int) (44 * Math.sin(Math.PI * across)) + r.nextInt(5);
            }
            case "leather" -> { // pebbled grain: creases where two pebbles meet
                double[] f = worley(x, y, cells);
                yield 192 + (int) (Math.min(1, (f[1] - f[0]) / 1.6) * 38) + r.nextInt(9) - 4;
            }
            case "grid" -> (x % 16 < 2 || y % 16 < 2) ? 150 : 236 + r.nextInt(4);
            case "stripes" -> (x >= 48 && x < 58) || (x >= 70 && x < 80) ? 252 : (x == 47 || x == 58 || x == 69 || x == 80) ? 120 : 165;
            case "sparkle" -> {
                int g = r.nextInt(48);
                yield g == 0 ? 255 : g < 3 ? 232 : 182 + r.nextInt(18);
            }
            case "white" -> 255;
            default -> 236 + r.nextInt(7) - 3; // plain: fine matte grain
        };
    }

    /** One random point per grid cell (tileable). */
    private static float[][] cellPoints(Random r, int cell) {
        int n = SIZE / cell;
        float[][] p = new float[n * n][];
        for (int i = 0; i < n * n; i++) p[i] = new float[]{(i % n + r.nextFloat()) * cell, (i / n + r.nextFloat()) * cell};
        return p;
    }

    /** Distances to the nearest and second-nearest cell point, wrapping around the tile. */
    private static double[] worley(int x, int y, float[][] pts) {
        double d1 = 1e9, d2 = 1e9;
        for (float[] p : pts) {
            double dx = Math.abs(x + 0.5 - p[0]), dy = Math.abs(y + 0.5 - p[1]);
            dx = Math.min(dx, SIZE - dx);
            dy = Math.min(dy, SIZE - dy);
            double d = Math.sqrt(dx * dx + dy * dy);
            if (d < d1) { d2 = d1; d1 = d; } else if (d < d2) d2 = d;
        }
        return new double[]{d1, d2};
    }

    /** Brushed metal: streaks along u (the outline), each row its own brightness. */
    static int[] metalPixels() {
        int[] px = new int[SIZE * SIZE];
        Random r = new Random(7);
        double[] row = new double[SIZE];
        for (int y = 0; y < SIZE; y++) row[y] = 222 + r.nextGaussian() * 9;
        for (int y = 0; y < SIZE; y++) {
            double smooth = (row[y] * 2 + row[(y + 1) % SIZE] + row[(y + SIZE - 1) % SIZE]) / 4;
            for (int x = 0; x < SIZE; x++) px[y * SIZE + x] = gray((int) (smooth + 5 * Math.sin((x + y * 3) * Math.PI * 2 / SIZE) + r.nextInt(5) - 2));
        }
        return px;
    }

    /** Camera lens seen from the front: dark barrel ring, ridged ring, blue-violet coated glass, pupil, highlights. */
    static int[] lensPixels() {
        int[] px = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                double u = (x + 0.5) / SIZE * 2 - 1, v = (y + 0.5) / SIZE * 2 - 1, d = Math.hypot(u, v);
                int c;
                if (d > 0.97) c = 0xFF09090B;
                else if (d > 0.74) c = ((int) (d * 60)) % 2 == 0 ? 0xFF15171B : 0xFF202329;
                else if (d > 0.3) {
                    double t = (d - 0.3) / 0.44, tint = 0.5 + 0.5 * Math.sin(Math.atan2(v, u) * 2);
                    c = mix(mix(0xFF2A3B7A, 0xFF4A2A78, tint), 0xFF0B0E1E, t * 0.85);
                    if (d > 0.5 && d < 0.56 && u < 0 && v < 0) c = mix(c, 0xFF3FA48A, 0.35); // coating glint
                } else c = d > 0.24 ? 0xFF1A2038 : 0xFF05060B;
                double h1 = Math.hypot(u + 0.32, v + 0.34), h2 = Math.hypot(u - 0.26, v - 0.3);
                if (h1 < 0.16) c = mix(c, 0xFFFFFFFF, 0.85 * (1 - h1 / 0.16));
                if (h2 < 0.06) c = mix(c, 0xFFFFFFFF, 0.6 * (1 - h2 / 0.06));
                px[y * SIZE + x] = c;
            }
        }
        return px;
    }

    static int mix(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | r << 16 | g << 8 | bl;
    }

    private static int gray(int v) { v = Math.max(0, Math.min(255, v)); return 0xFF000000 | (v << 16) | (v << 8) | v; }

    /** Box-filtered half-size copy (one mip level). */
    static int[] half(int[] src, int size) {
        int h = size / 2;
        int[] out = new int[h * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < h; x++) {
                int a = 0, r = 0, g = 0, b = 0;
                for (int k = 0; k < 4; k++) {
                    int p = src[(y * 2 + k / 2) * size + x * 2 + k % 2];
                    a += p >>> 24; r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
                }
                out[y * h + x] = (a / 4) << 24 | (r / 4) << 16 | (g / 4) << 8 | b / 4;
            }
        }
        return out;
    }

    /** A repeating, trilinear-filtered texture with a full mip chain built from the pixels. */
    private static final class MipTexture extends AbstractTexture {
        MipTexture(String name, int[] pixels) {
            int full = (int) Math.sqrt(pixels.length), levels = Integer.numberOfTrailingZeros(full) + 1;
            GpuDevice device = RenderSystem.getDevice();
            //? if >=1.21.6
            glTexture = device.createTexture(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, full, full, 1, levels);
            glTextureView = device.createTextureView(glTexture);
            //? else
            //- glTexture = device.createTexture(name, TextureFormat.RGBA8, full, full, levels);
            //? end
            //? if >=1.21.11
            sampler = RenderSystem.getSamplerCache().getRepeated(FilterMode.LINEAR, true);
            //? else
            //- setFilter(true, true);
            //- glTexture.setAddressMode(com.mojang.blaze3d.textures.AddressMode.REPEAT);
            //? end
            int[] level = pixels;
            for (int l = 0, size = full; l < levels; l++, size /= 2) {
                try (NativeImage img = new NativeImage(size, size, false)) {
                    for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) img.setColorArgb(x, y, level[y * size + x]);
                    //? if >=1.21.6
                    device.createCommandEncoder().writeToTexture(glTexture, img, l, 0, 0, 0, size, size, 0, 0);
                    //? else
                    //- device.createCommandEncoder().writeToTexture(glTexture, img, l, 0, 0, size, size, 0, 0);
                    //? end
                }
                if (size > 1) level = half(level, size);
            }
        }
        //? if <1.21.6
        //- @Override public void setFilter(net.minecraft.util.TriState blur, boolean mipmap) { } // render layers would switch it to hard pixels
        //? end
    }
}
