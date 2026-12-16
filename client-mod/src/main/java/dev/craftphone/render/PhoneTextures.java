package dev.craftphone.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** Grayscale case patterns generated once at runtime (no image files), tinted with the body colour when drawn. */
public final class PhoneTextures {
    private PhoneTextures() {}

    private static final Map<String, Identifier> CACHE = new HashMap<>();
    private static final int SIZE = 32;

    /** Render thread only. */
    public static Identifier get(String pattern) {
        return CACHE.computeIfAbsent(pattern, p -> {
            NativeImage img = new NativeImage(SIZE, SIZE, false);
            Random r = new Random(p.hashCode());
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) img.setColorArgb(x, y, gray(shade(p, x, y, r)));
            Identifier id = Identifier.of("craftphone", "dynamic/case_" + p);
            MinecraftClient.getInstance().getTextureManager().registerTexture(id, new NativeImageBackedTexture(id::toString, img));
            return id;
        });
    }

    /** 0..255 brightness of a pattern at a pixel. */
    static int shade(String pattern, int x, int y, Random r) {
        return switch (pattern) {
            case "carbon" -> ((x / 2 + y / 2) % 2 == 0) ? (x % 2 == 0 ? 120 : 95) : (y % 2 == 0 ? 105 : 80);
            case "leather" -> 200 + r.nextInt(30) - ((x * 7 + y * 13) % 11 == 0 ? 25 : 0);
            case "grid" -> (x % 8 == 0 || y % 8 == 0) ? 150 : 235;
            case "stripes" -> (x >= 12 && x < 15) || (x >= 17 && x < 20) ? 255 : 170;
            case "sparkle" -> r.nextInt(14) == 0 ? 255 : 190 + r.nextInt(20);
            case "white" -> 255;
            default -> 235 + (int) (10 * Math.sin((x + y) * 0.4)); // plain: faint brushed sheen
        };
    }

    private static int gray(int v) { v = Math.max(0, Math.min(255, v)); return 0xFF000000 | (v << 16) | (v << 8) | v; }
}
