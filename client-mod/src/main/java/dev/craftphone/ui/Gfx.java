package dev.craftphone.ui;

import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.render.PhoneTextures;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

/** Small drawing helpers on top of DrawContext. Curves come from a filtered disc texture, so their edges are smooth at any scale. */
public final class Gfx {
    private Gfx() {}

    private static final int DISC = PhoneTextures.SIZE, HALF = DISC / 2;

    /** A panel like frosted glass over the wallpaper: see-through, with light along its edge. */
    public static void glass(DrawContext ctx, Rect r, int radius, int color) {
        boolean dark = Ui.contrastOn(0xFF000000 | color) == 0xFFFFFFFF;
        round(ctx, r.x(), r.y(), r.w(), r.h(), (float) radius, Theme.alpha(0xFFFFFF, dark ? 0x2C : 0x60));
        round(ctx, r.x() + HAIR, r.y() + HAIR, r.w() - 2 * HAIR, r.h() - 2 * HAIR, radius - HAIR, color);
    }

    /** A solid button that catches a little light from above. */
    public static void raised(DrawContext ctx, Rect r, int radius, int color) {
        round(ctx, r, radius, Theme.mix(color, 0xFFFFFFFF, 0.28f));
        round(ctx, r.x(), r.y() + HAIR, r.w(), r.h() - HAIR, (float) radius, color);
    }

    private static final float HAIR = 0.5f;

    /** The soft shadow under an icon. */
    public static void iconShadow(DrawContext ctx, int x, int y, int size) {
        int out = Math.round(size * 0.22f);
        part(ctx, PhoneTextures.shade(), x - out, y - out + Math.max(1, size / 12), size + 2 * out, size + 2 * out, 0, 0, DISC, 0x90FFFFFF);
    }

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

    /** What is drawn until {@link #pop} is turned a quarter to the right, with its own top left corner in the top right corner of r. */
    public static void quarter(DrawContext ctx, Rect r) {
        push(ctx, r.right(), r.y(), 1);
        rotate(ctx, 90);
    }

    /** Turns what is drawn until the next {@link #pop} clockwise around the place it was pushed to. */
    public static void rotate(DrawContext ctx, float degrees) {
        //? if >=1.21.6
        ctx.getMatrices().rotate((float) Math.toRadians(degrees));
        //? else
        //- ctx.getMatrices().multiply(net.minecraft.util.math.RotationAxis.POSITIVE_Z.rotationDegrees(degrees));
        //? end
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
        //? if <1.21.4
        //- r = r.transformed(ctx.getMatrices());
        //? end
        ctx.enableScissor(r.x(), r.y(), r.right(), r.bottom());
    }

    /** Where a rectangle drawn now ends up, in units of the phone's screen or the window. */
    public static Rect placed(DrawContext ctx, Rect r) {
        Rect p = r.transformed(ctx.getMatrices());
        int k = dev.craftphone.render.LiveScreen.drawnScale(), x = Math.floorDiv(p.x(), k), y = Math.floorDiv(p.y(), k);
        return new Rect(x, y, -Math.floorDiv(-p.right(), k) - x, -Math.floorDiv(-p.bottom(), k) - y);
    }

    /** The light at the horizon of a wallpaper without a colour of its own: the accent's. */
    private static int glow(PhoneCosmetics.Wallpaper w, Theme t) {
        if (w.glow() != 0) return w.glow();
        if (t.id().equals("minecraft")) return DAYLIGHT;
        if (Ui.contrastOn(t.wallpaperTop()) != 0xFFFFFFFF) return Theme.mix(t.accent(), 0xFFFFFFFF, 0.55f);
        return t.accent() == 0xFFFFFFFF ? Theme.mix(t.accent(), t.wallpaperTop(), 0.48f) : t.accent();
    }

    private static final int DAYLIGHT = 0xFFBFE4FF;

    private static Identifier wallpaperPicture(Theme t, int w, int h) {
        PhoneCosmetics.Wallpaper chosen = PhoneCosmetics.wallpaper(dev.craftphone.os.PhoneOS.get().settings().wallpaper);
        return PhoneTextures.wallpaper(chosen.scene(), t.wallpaperTop(), t.wallpaperBottom(), glow(chosen, t), w, h);
    }

    /** Paints it before it is needed, or the first picture of the phone would come late. */
    public static void prepareWallpaper(Theme t, int w, int h) { wallpaperPicture(t, w, h); }

    /** The wallpaper; its two colours alone while it is being painted. */
    public static void wallpaper(DrawContext ctx, Rect r, Theme t) { wallpaper(ctx, r, t, 1); }

    /** @param alpha 0 to 1: how much it covers what is there */
    public static void wallpaper(DrawContext ctx, Rect r, Theme t, float alpha) {
        if (r.w() <= 0 || r.h() <= 0) return;
        int edge = PhoneTextures.WALLPAPER_EDGE;
        int a = Math.round(255 * alpha);
        Identifier picture = wallpaperPicture(t, r.w(), r.h());
        if (picture == null) vGradient(ctx, r, Theme.alpha(t.wallpaperTop(), a), Theme.alpha(t.wallpaperBottom(), a));
        else part(ctx, picture, r.x(), r.y(), r.w(), r.h(), edge, edge, DISC - 2 * edge, Theme.alpha(0xFFFFFF, a));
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

    private static final int CASE_COLUMNS = 4, CASE_VIEW = 250, CASE_X = 75, CASE_Y = 25; // the sheet of small pictures, see icons/cases.py

    /** The back of the phone in a case, small, in a square. */
    public static void phoneCase(DrawContext ctx, PhoneCosmetics.Case c, int x, int y, int size, int body) {
        if (c.picture()) {
            int i = PhoneCosmetics.CASES.stream().filter(PhoneCosmetics.Case::picture).toList().indexOf(c), part = DISC / CASE_COLUMNS;
            Identifier sheet = PhoneTextures.casePreviews();
            if (sheet == null) return;
            part(ctx, sheet, x, y, size, size, i % CASE_COLUMNS * part, i / CASE_COLUMNS * part, part, 0xFFFFFFFF);
            if (c.skin()) SkinFaces.drawFigure(ctx, x + 162 * (float) size / CASE_VIEW, y + 57 * (float) size / CASE_VIEW, 4.4f * size / CASE_VIEW);
            return;
        }
        float k = (float) size / CASE_VIEW; // the same proportions: a phone of 100 x 200
        int w = Math.round(100 * k), h = 2 * w, left = Math.round(CASE_X * k), top = Math.round(CASE_Y * k);
        push(ctx, x + left, y + top, 1);
        round(ctx, 0, 0, w, h, Math.max(2, w / 8), 0xFF000000 | body);
        Identifier pattern = PhoneTextures.get(c.pattern());
        part(ctx, pattern, 1, 1, w - 2, w - 2, 0, 0, DISC, body);
        part(ctx, pattern, 1, w - 1, w - 2, w, 0, 0, DISC, body);
        int camera = Math.round(w * 0.42f), edge = Math.max(1, Math.round(w * 0.07f));
        round(ctx, edge, edge, camera, camera, Math.max(1, camera / 3), 0xFF1B1E24);
        pop(ctx);
    }

    private static final java.util.List<String> SYMBOLS = java.util.List.of("<", ">", "x", "R", "\u2302", "\u2606", "\u21F2", "\u2261", "\u25CE", "\u21BB");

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
