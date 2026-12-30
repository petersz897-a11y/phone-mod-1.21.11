package dev.craftphone.ui;

import dev.craftphone.render.PhoneTextures;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

/** Small drawing helpers on top of DrawContext. Curves come from a filtered disc texture, so their edges are smooth at any scale. */
public final class Gfx {
    private Gfx() {}

    private static final int DISC = PhoneTextures.SIZE, HALF = DISC / 2;

    /** Filled rectangle with smooth rounded corners: four quarter discs and three plain strips, all from one texture. */
    public static void round(DrawContext ctx, int x, int y, int w, int h, int r, int color) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        if (r == 0) { ctx.fill(x, y, x + w, y + h, color); return; }
        var disc = PhoneTextures.disc();
        part(ctx, disc, x, y, r, r, 0, 0, HALF, color);
        part(ctx, disc, x + w - r, y, r, r, HALF, 0, HALF, color);
        part(ctx, disc, x, y + h - r, r, r, 0, HALF, HALF, color);
        part(ctx, disc, x + w - r, y + h - r, r, r, HALF, HALF, HALF, color);
        part(ctx, disc, x + r, y, w - 2 * r, r, HALF, HALF, 1, color);
        part(ctx, disc, x, y + r, w, h - 2 * r, HALF, HALF, 1, color);
        part(ctx, disc, x + r, y + h - r, w - 2 * r, r, HALF, HALF, 1, color);
    }

    private static void part(DrawContext ctx, Identifier texture, int x, int y, int w, int h, int u, int v, int region, int color) {
        if (w > 0 && h > 0) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, w, h, region, region, DISC, DISC, color);
    }

    public static void round(DrawContext ctx, Rect r, int radius, int color) { round(ctx, r.x(), r.y(), r.w(), r.h(), radius, color); }

    // ---- moving things: whole units are up to eight pixels, so what moves is placed with the matrix ----
    /** What is drawn until {@link #pop} is scaled and then moved by (x, y). */
    public static void push(DrawContext ctx, float x, float y, float scale) {
        var m = ctx.getMatrices();
        //? if >=1.21.6
        m.pushMatrix();
        m.translate(x, y);
        m.scale(scale, scale);
        //? else
        //- m.push();
        //- m.translate(x, y, 0);
        //- m.scale(scale, scale, 1);
        //? end
    }

    /** The same around the middle of a rectangle. */
    public static void push(DrawContext ctx, Rect r, float scale) {
        push(ctx, (r.x() + r.w() / 2f) * (1 - scale), (r.y() + r.h() / 2f) * (1 - scale), scale);
    }

    public static void pop(DrawContext ctx) {
        //? if >=1.21.6
        ctx.getMatrices().popMatrix();
        //? else
        //- ctx.getMatrices().pop();
        //? end
    }

    private static final int FINE = 16;

    /** A rounded rectangle anywhere between the units. */
    public static void round(DrawContext ctx, float x, float y, float w, float h, float r, int color) {
        push(ctx, x, y, 1f / FINE);
        round(ctx, 0, 0, Math.round(w * FINE), Math.round(h * FINE), Math.round(r * FINE), color);
        pop(ctx);
    }

    /** Clips to a rectangle that moves and scales like everything drawn now; ends with disableScissor. */
    public static void clip(DrawContext ctx, Rect r) {
        //? if <1.21.2
        //- r = r.transformed(ctx.getMatrices());
        //? end
        ctx.enableScissor(r.x(), r.y(), r.right(), r.bottom());
    }

    /** The wallpaper: its two colours with a soft glow of the accent colour in two corners. */
    public static void wallpaper(DrawContext ctx, Rect r, Theme t) { wallpaper(ctx, r, t, 1); }

    /** @param alpha 0 to 1: how much it covers what is there */
    public static void wallpaper(DrawContext ctx, Rect r, Theme t, float alpha) {
        vGradient(ctx, r, Theme.alpha(t.wallpaperTop(), Math.round(255 * alpha)), Theme.alpha(t.wallpaperBottom(), Math.round(255 * alpha)));
        int size = r.w() * 2;
        var glow = PhoneTextures.glow();
        part(ctx, glow, r.x() - size / 2, r.y() - size / 3, size, size, 0, 0, DISC, Theme.alpha(t.accent(), Math.round(0x48 * alpha)));
        part(ctx, glow, r.right() - size / 2, r.bottom() - size / 2, size, size, 0, 0, DISC, Theme.alpha(Theme.mix(t.accent(), 0xFFB04CFF, 0.6f), Math.round(0x40 * alpha)));
    }

    /** An app's icon; false when there is no picture (yet). */
    public static boolean appIcon(DrawContext ctx, String app, int x, int y, int size, int tint) {
        Identifier texture = PhoneTextures.icon(app);
        if (texture != null) part(ctx, texture, x, y, size, size, 0, 0, DISC, tint);
        return texture != null;
    }

    private static final Identifier SPRITES = Identifier.of("craftphone", "textures/gui/games.png");

    /** One of the 16x16 pictures for the games (icons/games.py), by its column and row on the sheet. */
    public static void sprite(DrawContext ctx, int column, int row, int x, int y, int size, int tint) {
        part(ctx, SPRITES, x, y, size, size, column * 16, row * 16, 16, tint);
    }

    private static final java.util.List<String> SYMBOLS = java.util.List.of("<", ">", "x", "R", "\u2302", "\u2606", "\u21F2", "\u2261");

    /** Draws the smooth symbol for a button's one-character label; false when it has none. */
    public static boolean symbol(DrawContext ctx, String label, int cx, int cy, int size, int color) {
        int i = label.length() == 1 ? SYMBOLS.indexOf(label) : -1;
        Identifier texture = i < 0 ? null : PhoneTextures.symbols();
        if (texture != null) part(ctx, texture, cx - size / 2, cy - size / 2, size, size, i % 4 * 32, i / 4 * 32, 32, color);
        return texture != null;
    }

    /** Paints over the corners of a rectangle so that it looks rounded, whatever was drawn in it. */
    public static void roundOff(DrawContext ctx, Rect b, int r, int color) {
        var outside = PhoneTextures.outside();
        part(ctx, outside, b.x(), b.y(), r, r, 0, 0, HALF, color);
        part(ctx, outside, b.right() - r, b.y(), r, r, HALF, 0, HALF, color);
        part(ctx, outside, b.x(), b.bottom() - r, r, r, 0, HALF, HALF, color);
        part(ctx, outside, b.right() - r, b.bottom() - r, r, r, HALF, HALF, HALF, color);
    }

    /** Soft drop shadow: many faint expanding rounded rects that add up to a smooth falloff. */
    public static void shadow(DrawContext ctx, Rect r, int radius, int strength) {
        for (int i = 8; i >= 1; i--) round(ctx, r.x() - i, r.y() - i + 3, r.w() + i * 2, r.h() + i * 2, radius + i, Theme.alpha(0, Math.max(1, strength * (9 - i) / 36)));
    }

    public static void vGradient(DrawContext ctx, Rect r, int top, int bottom) {
        ctx.fillGradient(r.x(), r.y(), r.right(), r.bottom(), top, bottom);
    }

    public static void circle(DrawContext ctx, int cx, int cy, int radius, int color) {
        round(ctx, cx - radius, cy - radius, radius * 2, radius * 2, radius, color);
    }
}
