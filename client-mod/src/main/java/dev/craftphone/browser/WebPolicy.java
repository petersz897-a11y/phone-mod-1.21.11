package dev.craftphone.browser;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/** Pure rules for the embedded browser: page sizes, input mapping, what may load, download names. Unit-tested. */
public final class WebPolicy {
    private WebPolicy() {}

    /**
     * CSS width of the page on the phone: a typical phone, so sites send their mobile layout. The phone's screen is
     * 144 units of whole pixels wide, so 384 makes the page's pixel density an exact number (see {@link #density}).
     */
    public static final int PHONE_CSS_WIDTH = 384;
    static final String TIKTOK = "https://www.tiktok.com";
    /** Largest picture taken from the computer's own browser: a 4K window. */
    public static final int MAX_PICTURE_W = 3840, MAX_PICTURE_H = 2400;
    /** Largest page bitmap the downloaded Chromium's shared frame holds (matches the helper's FrameSink). */
    public static final int MAX_W = 1920, MAX_H = 1200;
    /** Five online apps keep a tab each, and signing in often opens another one. */
    public static final int MAX_TABS = 12;

    /**
     * Page size in CSS pixels for a rectangle on screen, keeping its aspect. On the phone the width is fixed at
     * {@link #PHONE_CSS_WIDTH}; full screen makes one picture pixel per window pixel. Rounded up: {@link #shownPart}
     * leaves out what is too much.
     * @param density picture pixels per CSS pixel; 1 with the downloaded Chromium
     */
    public static int[] viewSize(int rectW, int rectH, boolean fullScreen, double guiScale, double density, int maxW, int maxH) {
        rectW = Math.max(1, rectW);
        rectH = Math.max(1, rectH);
        double w = fullScreen ? rectW * guiScale / density : PHONE_CSS_WIDTH, h = w * rectH / rectW;
        double fit = Math.min(1, Math.min(maxW / density / w, maxH / density / h));
        return new int[]{Math.max(1, up(w * fit)), Math.max(1, up(h * fit))};
    }

    /** The least time between two pictures of a page: sixty a second, or thirty when the game itself is slower than fifty. */
    static long pictureGapNanos(double frameMs) { return frameMs > 20 ? 30_000_000 : 13_000_000; }

    private static final int PART_PIXELS = 700_000; // about half a millisecond

    /** Over how many frames the copying of a picture is spread: small parts, but done before the next picture is due. */
    static int pictureParts(int pixels, double frameMs) {
        int inTime = (int) (10 / Math.max(0.1, frameMs));
        return Math.max(1, Math.min(inTime, (pixels + PART_PIXELS - 1) / PART_PIXELS));
    }

    private static int up(double v) { return (int) Math.ceil(v - 1e-6); }

    /** The part of a page picture that fills the rectangle, so that picture and window pixels match one to one. */
    public static int[] shownPart(int pictureW, int pictureH, int rectW, int rectH, boolean fullScreen, double guiScale) {
        int w = fullScreen ? Math.min(pictureW, (int) Math.round(rectW * guiScale)) : pictureW;
        return new int[]{w, Math.min(pictureH, (int) Math.round((double) w * rectH / rectW))};
    }

    /** Picture pixels per CSS pixel for a phone screen drawn at this many pixels per unit: exactly one for one. */
    public static double density(int pixelsPerUnit) { return (double) dev.craftphone.render.LiveScreenPolicy.W * pixelsPerUnit / PHONE_CSS_WIDTH; }

    /** "https://discord.com" of an https address, else null: the microphone is only for encrypted sites. */
    public static String origin(String url) {
        try { URI u = new URI(url); return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null ? "https://" + u.getHost() + (u.getPort() < 0 ? "" : ":" + u.getPort()) : null; }
        catch (Exception e) { return null; }
    }

    /** Same site, so an open tab can be used again: "m.youtube.com" and "www.youtube.com". */
    public static boolean sameSite(String a, String b) {
        try { return site(a).equals(site(b)); } catch (Exception e) { return false; }
    }

    /** Sites whose phone version only points to their app: Discord shows nothing else, TikTok stops after two videos. (Its computer version only fits the phone in the PC's own browser.) */
    static boolean wantsDesktop(String url, boolean pcBrowser) { return sameSite(url, "https://discord.com") || pcBrowser && sameSite(url, TIKTOK); }

    private static String site(String url) throws Exception { return new URI(url).getHost().toLowerCase(Locale.ROOT).replaceFirst("^(www|m)\\.", ""); }

    /** A point inside the drawn rectangle to page pixels; clamped to the page. */
    public static int[] toPage(double x, double y, int rx, int ry, int rw, int rh, int pageW, int pageH) {
        int px = (int) Math.floor((x - rx) * pageW / Math.max(1, rw));
        int py = (int) Math.floor((y - ry) * pageH / Math.max(1, rh));
        return new int[]{Math.max(0, Math.min(pageW - 1, px)), Math.max(0, Math.min(pageH - 1, py))};
    }

    private static final Set<String> WEB = Set.of("http", "https");

    /** Whether the address bar may load this URL in the page (web pages only; no file:, chrome:, javascript: ...). */
    public static boolean loadable(String url) {
        try {
            URI u = new URI(url);
            return u.getScheme() != null && WEB.contains(u.getScheme().toLowerCase(Locale.ROOT)) && u.getHost() != null;
        } catch (Exception e) { return false; }
    }

    /** Google may refuse to sign in inside a browser that a program controls; the player should know why. */
    public static boolean mayRefuseSignIn(String url) {
        try {
            String host = new URI(url).getHost();
            return host != null && host.toLowerCase(Locale.ROOT).equals("accounts.google.com");
        } catch (Exception e) { return false; }
    }

    /**
     * A file name a web page suggested, made safe for Windows: no folders, no reserved characters, no trailing dots
     * or spaces (Windows drops them, which can change the extension), never a reserved device name such as "con .txt",
     * never hidden or empty.
     */
    public static String safeFileName(String suggested) {
        String n = suggested == null ? "" : suggested;
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = n.replaceAll("[\\p{Cntrl}<>:\"|?*]", "_").strip();
        n = n.replaceAll("[. ]+$", "");
        while (n.startsWith(".")) n = n.substring(1);
        String base = n.contains(".") ? n.substring(0, n.indexOf('.')) : n;
        if (base.replaceAll("[. ]+$", "").matches("(?i)(con|prn|aux|nul|com[0-9\u00b9\u00b2\u00b3]|lpt[0-9\u00b9\u00b2\u00b3]|conin\\$|conout\\$)")) n = "_" + n;
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n.isBlank() ? "download" : n;
    }

    /** True when target is a file directly inside dir and nowhere near the mods folder (downloads must never land there). */
    public static boolean downloadTargetAllowed(Path target, Path downloadsDir, Path modsDir) {
        Path t = target.toAbsolutePath().normalize(), d = downloadsDir.toAbsolutePath().normalize(), m = modsDir.toAbsolutePath().normalize();
        return t.getParent() != null && t.getParent().equals(d) && !t.startsWith(m) && !d.startsWith(m);
    }

    /** A path inside dir for name that doesn't overwrite anything: "a.zip", then "a (1).zip", ... */
    public static Path uniqueIn(Path dir, String name) {
        Path p = dir.resolve(name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; Files.exists(p); i++) p = dir.resolve(base + " (" + i + ")" + ext);
        return p;
    }
}
