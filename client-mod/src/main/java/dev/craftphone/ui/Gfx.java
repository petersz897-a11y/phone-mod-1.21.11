package dev.craftphone.ui;

import net.minecraft.client.gui.DrawContext;

/** Small drawing helpers on top of DrawContext. Everything is plain fills, so it is cheap. */
public final class Gfx {
    private Gfx() {}

    /** Filled rectangle with rounded corners, built from horizontal strips. */
    public static void round(DrawContext ctx, int x, int y, int w, int h, int r, int color) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        if (r == 0) { ctx.fill(x, y, x + w, y + h, color); return; }
        ctx.fill(x, y + r, x + w, y + h - r, color);
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = r - (int) Math.round(Math.sqrt((double) r * r - dy * dy));
            ctx.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
            ctx.fill(x + inset, y + h - 1 - i, x + w - inset, y + h - i, color);
        }
    }

    public static void round(DrawContext ctx, Rect r, int radius, int color) { round(ctx, r.x(), r.y(), r.w(), r.h(), radius, color); }

    /** Soft drop shadow: a few expanding translucent rounded rects. */
    public static void shadow(DrawContext ctx, Rect r, int radius, int strength) {
        for (int i = 4; i >= 1; i--) {
            round(ctx, r.x() - i * 2, r.y() - i * 2 + 3, r.w() + i * 4, r.h() + i * 4, radius + i * 2,
                    Theme.alpha(0, Math.max(0, strength / (i + 1))));
        }
    }

    public static void vGradient(DrawContext ctx, Rect r, int top, int bottom) {
        ctx.fillGradient(r.x(), r.y(), r.right(), r.bottom(), top, bottom);
    }

    public static void circle(DrawContext ctx, int cx, int cy, int radius, int color) {
        round(ctx, cx - radius, cy - radius, radius * 2, radius * 2, radius, color);
    }
}
