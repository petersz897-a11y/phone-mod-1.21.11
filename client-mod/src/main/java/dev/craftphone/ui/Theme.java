package dev.craftphone.ui;

/** Colours are ARGB. wallpaperTop/Bottom form the default wallpaper gradient. */
public record Theme(String id, String name, int wallpaperTop, int wallpaperBottom, int surface, int surfaceHover,
                    int card, int text, int muted, int accent, int danger, int success, int body) {

    public Theme withAccent(int newAccent) {
        return new Theme(id, name, wallpaperTop, wallpaperBottom, surface, surfaceHover, card, text, muted, newAccent,
                danger, success, body);
    }

    public Theme withWallpaper(int top, int bottom) {
        return new Theme(id, name, top, bottom, surface, surfaceHover, card, text, muted, accent, danger, success, body);
    }

    public static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (a << 24); }

    /** Mixes two ARGB colours; t=0 gives a, t=1 gives b. */
    public static int mix(int a, int b, float t) {
        int r = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int ca = (a >>> shift) & 0xFF, cb = (b >>> shift) & 0xFF;
            r |= (Math.round(ca + (cb - ca) * t) & 0xFF) << shift;
        }
        return r;
    }
}
