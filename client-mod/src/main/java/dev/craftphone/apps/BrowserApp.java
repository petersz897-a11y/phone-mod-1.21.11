package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.BrowserUi;
import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Browser. With the in-phone browser enabled (Chromium, downloaded once with the player's consent) pages render on the
 * phone through {@link BrowserUi}; otherwise, or if Chromium can't run, this front-end opens pages in the computer's
 * default browser. Bookmarks and history are shared by both and kept locally.
 */
public final class BrowserApp extends PhoneApp {
    public static final class Link { public String title; public String url; public long time; }
    public static final class Data {
        public List<Link> bookmarks = new ArrayList<>();
        public List<Link> history = new ArrayList<>();
        public String engine = "google";
        /** The player chose the in-phone browser (and agreed to the Chromium download). */
        public boolean embedded;
    }

    static final String[][] ENGINES = {
            {"google", "Google", "https://www.google.com/search?q={q}"},
            {"duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q={q}"},
            {"bing", "Bing", "https://www.bing.com/search?q={q}"}};
    private static final String[] HOMES = {"https://www.google.com", "https://duckduckgo.com", "https://www.bing.com"};

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("browser", Data.class, Data::new);
        return store;
    }

    private final TextInput address = new TextInput(2000, false).placeholder("Search or type an address").onSubmit(this::go);
    private final Scroll scroll = new Scroll();
    private boolean privateMode;
    private int tab; // 0 bookmarks, 1 history
    private String status;
    private boolean consent;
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

    /** Whether links from other apps (YouTube, Twitch, ...) should open inside the phone. */
    public static boolean embeddedEnabled() {
        return store().get().embedded && BrowserEngine.get().state() != BrowserEngine.State.FAILED;
    }

    public void setEmbedded(boolean on) {
        store().get().embedded = on;
        store().save();
        consent = false;
        if (on) BrowserEngine.get().start();
        else { if (web != null) web.closeAll(); BrowserEngine.get().stop(); }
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

    private void go(String typed) {
        String url = ExternalLinks.resolve(typed, template(store().get().engine));
        if (url == null) return;
        openUrl(url, typed.strip());
    }

    private void openUrl(String url, String title) {
        String err = ExternalLinks.open(url);
        status = err == null ? "Opened in your browser" : err;
        if (err == null && !privateMode) recordHistory(url, title);
    }

    @Override public void render(Ui ui, Rect a) {
        if (store().get().embedded) {
            if (web == null) web = new BrowserUi(this);
            web.render(ui, a);
            return;
        }
        if (consent) { renderConsent(ui, a); return; }
        Theme t = ui.theme;
        Rect body = AppHeader.draw(ui, a, privateMode ? "Private" : "Browser", null, privateMode ? "Exit private" : "Private", () -> privateMode = !privateMode);
        if (privateMode) Gfx.round(ui.ctx, body.x() + 4, body.y() - 2, body.w() - 8, body.h(), 8, Theme.alpha(0xFF6E3AFF, 0x22));
        Rect bar = new Rect(body.x() + 8, body.y(), body.w() - 16, 16);
        ui.input(bar, address);
        int y = bar.bottom() + 4;
        String engineName = ENGINES[0][1];
        for (String[] e : ENGINES) if (e[0].equals(store().get().engine)) engineName = e[1];
        int half = (body.w() - 20) / 2;
        ui.button(new Rect(body.x() + 8, y, half, 14), "Go", true, () -> go(address.get()));
        ui.button(new Rect(body.x() + 12 + half, y, half, 14), "Engine: " + engineName, this::nextEngine);
        y += 18;
        ui.button(new Rect(body.x() + 8, y, body.w() - 16, 14), "Bookmark this address", () -> {
            String url = ExternalLinks.resolve(address.get(), template(store().get().engine));
            if (url == null) return;
            addBookmark(url, address.get().strip());
            status = "Bookmarked";
        });
        y += 18;
        if (status != null) { ui.muted(ui.trim(status, body.w() - 16), body.x() + 10, y); y += 11; }
        String[] tabs = {"Bookmarks", "History"};
        for (int i = 0; i < 2; i++) {
            Rect r = new Rect(body.x() + 8 + i * half + i * 4, y, half, 13);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 6, t.accent());
            ui.centered(tabs[i], r.cx(), r.y() + 3, tab == i ? Ui.contrastOn(t.accent()) : t.muted());
            ui.onClick(r, () -> { tab = idx; scroll.toTop(); });
        }
        y += 17;
        Rect list = new Rect(body.x(), y, body.w(), body.bottom() - y - 20);
        List<Link> items = tab == 0 ? store().get().bookmarks : store().get().history;
        if (items.isEmpty()) AppHeader.empty(ui, list, tab == 0 ? "No bookmarks" : "No history", null);
        ui.setClip(list);
        int ly = list.y() - scroll.offset();
        for (Link l : new ArrayList<>(items)) {
            Rect r = new Rect(list.x() + 8, ly, list.w() - 16, 26);
            ui.row(r, l.title == null || l.title.isBlank() ? l.url : l.title, l.url, null, () -> openUrl(l.url, l.title));
            ui.button(new Rect(r.right() - 15, r.y() + 6, 13, 13), "x", () -> { items.remove(l); store().save(); });
            ly += 29;
        }
        scroll.measure(items.size() * 29, list.h());
        ui.setClip(a);
        ui.button(new Rect(a.x() + 8, a.bottom() - 17, a.w() - 16, 14), "Browse inside the phone", true, () -> consent = true);
    }

    /** Asks before the one-time Chromium download; says exactly what, how big and where. */
    private void renderConsent(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "In-phone browser", () -> consent = false, null, null);
        int x = body.x() + 10, w = body.w() - 20;
        int buttons = body.bottom() - 38; // the choice is always visible; the text above scrolls
        ui.button(new Rect(x, buttons, w, 15), BrowserEngine.installed() ? "Enable" : "Download and enable", true, () -> setEmbedded(true));
        ui.button(new Rect(x, buttons + 19, w, 15), "Not now", () -> consent = false);
        Rect text = new Rect(body.x(), body.y(), body.w(), buttons - 4 - body.y());
        ui.setClip(text);
        ui.ctx.enableScissor(text.x(), text.y(), text.right(), text.bottom());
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
        String advice = " Sign in to important accounts (bank, email, Microsoft) in your system browser.";
        return switch (BrowserEngine.get().protection()) {
            case LOW_INTEGRITY -> "Safety: pages can't change your files, game or mods (Windows Low integrity)."
                    + " They could still read your files: Chromium's own sandbox isn't available here." + advice;
            case NONE_CHOSEN -> "Safety: protection is OFF (you chose to continue without it). Pages run with your normal rights." + advice;
            case NONE_UNSUPPORTED -> "Safety: no extra protection on this system. Pages run with your normal rights." + advice;
        };
    }

    @Override public void onClose() { if (web != null) web.closeAll(); }

    @Override public boolean back() {
        if (web != null && store().get().embedded) return web.back();
        if (consent) { consent = false; return true; }
        return false;
    }

    public void nextEngine() {
        Data d = store().get();
        int i = 0;
        for (int k = 0; k < ENGINES.length; k++) if (ENGINES[k][0].equals(d.engine)) i = k;
        d.engine = ENGINES[(i + 1) % ENGINES.length][0];
        store().save();
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (consent && !store().get().embedded) { consentScroll.scroll(amount); return true; }
        if (web != null && store().get().embedded) return web.scroll(x, y, amount);
        scroll.scroll(amount);
        return true;
    }

    /** A link from another app or a notification: opens in a new in-phone tab, or fills the address bar. */
    @Override public void openTarget(String target) {
        if (store().get().embedded) {
            if (web == null) web = new BrowserUi(this);
            web.open(target, true);
        } else address.set(target);
    }
}
