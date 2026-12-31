package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.BrowserUi;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Browser. Every page opens inside the phone, through {@link BrowserUi}: with the computer's own Edge or Chrome running
 * invisibly, or, on a computer without one, with a Chromium that is downloaded once with the player's consent.
 */
public final class BrowserApp extends PhoneApp {
    public static final class Link { public String title; public String url; public long time; }
    public static final class Data {
        public List<Link> bookmarks = new ArrayList<>();
        public List<Link> history = new ArrayList<>();
        public String engine = "google";
        /** The player agreed to the Chromium download. */
        public boolean embedded;
        /** Use that Chromium although this computer has a browser. */
        public boolean ownChromium;
    }

    static final String[][] ENGINES = {
            {"google", "Google", "https://www.google.com/search?q={q}"},
            {"duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q={q}"},
            {"bing", "Bing", "https://www.bing.com/search?q={q}"}};
    private static final String[] HOMES = {"https://www.google.com", "https://duckduckgo.com", "https://www.bing.com"};

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) {
            store = PhoneOS.get().store("browser", Data.class, Data::new);
            BrowserEngine.ownChromium = store.get().ownChromium;
        }
        return store;
    }

    /** The app whose link was opened last ("youtube"): going back past the first page returns to it. */
    static String cameFrom;

    private final Scroll consentScroll = new Scroll();
    private BrowserUi web;

    public static String template(String engine) {
        for (String[] e : ENGINES) if (e[0].equals(engine)) return e[2];
        return ENGINES[0][2];
    }

    public static String homeOf(String engine) {
        for (int i = 0; i < ENGINES.length; i++) if (ENGINES[i][0].equals(engine)) return HOMES[i];
        return HOMES[0];
    }

    public static String engineName(String engine) {
        for (String[] e : ENGINES) if (e[0].equals(engine)) return e[1];
        return ENGINES[0][1];
    }

    /** Whether pages can open right away, without asking for the Chromium download first. */
    static boolean enabled() { return store().get().embedded || BrowserEngine.get().usesPcBrowser(); }

    public void useOwnChromium(boolean on) {
        BrowserEngine.get().stop();
        store().get().ownChromium = BrowserEngine.ownChromium = on;
        store().save();
    }

    private void agreeToDownload() {
        store().get().embedded = true;
        store().save();
        BrowserEngine.get().start();
    }

    public BrowserUi web() { return web; }

    public void recordHistory(String url, String title) {
        Link l = new Link();
        l.url = url; l.title = title; l.time = System.currentTimeMillis();
        List<Link> h = store().get().history;
        if (!h.isEmpty() && h.get(0).url.equals(url) && java.util.Objects.equals(h.get(0).title, title)) return;
        h.removeIf(x -> x.url.equals(url));
        h.add(0, l);
        while (h.size() > 100) h.remove(h.size() - 1);
        store().save();
    }

    public void addBookmark(String url, String title) {
        Link l = new Link(); l.url = url; l.title = title; l.time = System.currentTimeMillis();
        store().get().bookmarks.removeIf(x -> x.url.equals(url));
        store().get().bookmarks.add(0, l);
        store().save();
    }

    private BrowserUi ui() {
        if (web == null) web = new BrowserUi(this);
        return web;
    }

    @Override public void render(Ui ui, Rect a) {
        if (enabled()) ui().render(ui, a); else renderConsent(ui, a);
    }

    /** Asks before the one-time Chromium download; says exactly what, how big and where. */
    private void renderConsent(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Browser", null, null, null);
        int x = body.x() + 10, w = body.w() - 20;
        int buttons = body.bottom() - 38; // the choice is always visible; the text above scrolls
        ui.button(new Rect(x, buttons, w, 15), BrowserEngine.installed() ? "Enable" : "Download and enable", true, this::agreeToDownload);
        ui.button(new Rect(x, buttons + 19, w, 15), "Not now", () -> os.goHome());
        Rect text = new Rect(body.x(), body.y(), body.w(), buttons - 4 - body.y());
        ui.scrollClip(text, consentScroll);
        Gfx.clip(ui.ctx, text);
        int y = text.y() + 2 - consentScroll.offset(), top = y;
        y += ui.wrapped(protectionText(), x, y, w, ui.theme.text()) + 6;
        String what = BrowserEngine.installed()
                ? "Chromium " + BrowserEngine.JCEF_VERSION + " is already installed (checked against its pinned SHA-256)."
                : "Downloads Chromium " + BrowserEngine.JCEF_VERSION + " once: " + BrowserEngine.DOWNLOAD_MB
                  + " MB (about 370 MB unpacked), checked against a pinned SHA-256, into:";
        y += ui.wrapped(what, x, y, w, ui.theme.muted()) + 2;
        y += ui.wrapped(BrowserEngine.installDir().toString(), x, y, w, ui.theme.muted()) + 4;
        y += ui.wrapped("It runs in its own process, separate from Minecraft, and stops when you stop browsing.", x, y, w, ui.theme.muted());
        ui.ctx.disableScissor();
        ui.setClip(a);
        consentScroll.measure(y - top + 4, text.h());
    }

    public static String protectionTextForTests() { return protectionText(); }

    /** Plain words about what protects the player, shown before the download. */
    static String protectionText() {
        String advice = " Don't sign in to important accounts (bank, email, Microsoft) here.";
        return switch (BrowserEngine.get().protection()) {
            case BROWSER_SANDBOX -> "Safety: pages run in your browser's own sandbox.";
            case LOW_INTEGRITY -> "Safety: pages can't change your files, game or mods (Windows Low integrity)."
                    + " They could still read your files: Chromium's own sandbox isn't available here." + advice;
            case NONE_CHOSEN -> "Safety: protection is OFF (you chose to continue without it). Pages run with your normal rights." + advice;
            case NONE_UNSUPPORTED -> "Safety: no extra protection on this system. Pages run with your normal rights." + advice;
        };
    }

    @Override public boolean sideways() { return web != null && enabled() && web.fullScreen(); }

    @Override public void onClose() { if (web != null) web.closeAll(); }

    @Override public boolean looksAround() { return web != null && enabled(); }

    @Override public boolean back() {
        if (web != null && enabled() && web.back()) return true;
        if (cameFrom == null) return false;
        String from = cameFrom;
        cameFrom = null;
        os.open(from, WebLauncherApp.SHORTCUTS);
        return true;
    }

    public void nextEngine() {
        Data d = store().get();
        int i = 0;
        for (int k = 0; k < ENGINES.length; k++) if (ENGINES[k][0].equals(d.engine)) i = k;
        d.engine = ENGINES[(i + 1) % ENGINES.length][0];
        store().save();
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (!enabled()) { consentScroll.scroll(amount); return true; }
        return ui().scroll(x, y, amount);
    }

    /** A link from another app or a notification: opens in a new tab. */
    @Override public void openTarget(String target) { cameFrom = null; ui().open(target, true); }

    /** From a site's own app (YouTube, Discord, ...): its open tab, or a new one. */
    static void openSite(PhoneOS os, String app, String url, boolean home) {
        os.open("browser");
        if (os.currentApp() instanceof BrowserApp b) { b.ui().openSite(url, home); cameFrom = app; }
    }
}
