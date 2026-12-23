package dev.craftphone.browser;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/** Pure rules for the embedded browser: page sizes, input mapping, what may load, download names. Unit-tested. */
public final class WebPolicy {
    private WebPolicy() {}

    /** CSS width of the page on the phone: a typical phone, so sites send their mobile layout. */
    public static final int PHONE_CSS_WIDTH = 360;
    /** Largest page bitmap the shared frame holds (matches the helper's FrameSink). */
    public static final int MAX_W = 1920, MAX_H = 1200;
    public static final int MAX_TABS = 4;

    /**
     * Page size in CSS pixels for a rectangle on screen, keeping its aspect. On the phone the width is fixed at
     * {@link #PHONE_CSS_WIDTH}; full screen uses one page pixel per window pixel.
     */
    public static int[] viewSize(int rectW, int rectH, boolean fullScreen, double guiScale) {
        rectW = Math.max(1, rectW);
        rectH = Math.max(1, rectH);
        double w = fullScreen ? rectW * guiScale : PHONE_CSS_WIDTH;
        double h = w * rectH / rectW;
        double fit = Math.min(1, Math.min(MAX_W / w, MAX_H / h));
        return new int[]{Math.max(1, (int) Math.round(w * fit)), Math.max(1, (int) Math.round(h * fit))};
    }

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

    /** Google blocks sign-in inside embedded browsers; offer the system browser there instead of a dead end. */
    public static boolean refusesEmbedded(String url) {
        try {
            String host = new URI(url).getHost();
            return host != null && host.toLowerCase(Locale.ROOT).equals("accounts.google.com");
        } catch (Exception e) { return false; }
    }

    /** Addresses that look like sign-in pages (the page check for a password field covers the rest). */
    public static boolean looksLikeSignIn(String url) {
        try {
            URI u = new URI(url);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT), path = u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.ROOT);
            return host.startsWith("login.") || host.startsWith("accounts.") || host.startsWith("signin.") || host.startsWith("auth.")
                    || path.matches(".*/(login|signin|sign-in|logon|oauth2?|authorize)(/.*|$)");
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
