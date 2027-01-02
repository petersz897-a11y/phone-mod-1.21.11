package dev.craftphone.browser;

import com.google.gson.JsonObject;
import dev.craftphone.apps.BrowserApp;
import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The in-phone browser: address bar, page, toolbar, tabs, bookmarks, history, downloads, private tabs, zoom and full
 * screen, plus the states a real browser needs (starting, failed, crashed, page errors). Pages are drawn by
 * {@link PageView}; everything else is the phone's own UI toolkit.
 */
public final class BrowserUi implements BrowserEngine.Listener {
    private enum Panel { NONE, MENU, TABS, BOOKMARKS, HISTORY, DOWNLOADS }

    public static final class Download { public String name, url; public int pct; public String state = "progress"; public Path path; public boolean marked; }
    private record Ask(int id, String name, long size, String url, boolean priv) {}

    private final BrowserEngine engine = BrowserEngine.get();
    private final BrowserApp app;
    private final PageView page = new PageView();
    private final TextInput address = new TextInput(2000, false).placeholder("Search or type an address").onSubmit(this::go);
    private final Map<Integer, Download> downloads = new LinkedHashMap<>();
    private Panel panel = Panel.NONE;
    private Ask ask;
    private String notice;
    private long noticeAt;
    private int listScroll;
    private Ui ui;
    private static final String HINT = "Esc: turn back. Click: pointer";
    private boolean full, byPage; // the page fills the screen of the phone lying on its side; the page asked for it itself

    public BrowserUi(BrowserApp app) {
        this.app = app;
        engine.setListener(this);
    }

    /** The browser's own pages; games from the App Store run in the same program. */
    private List<WebTab> tabs() { return engine.tabs().stream().filter(t -> !t.game).toList(); }

    public PageView page() { return page; }
    public boolean fullScreen() { return full; }

    private void fullScreen(boolean on, boolean page) {
        // Watching a film, the player looks around with the mouse; a click brings the pointer back for the page's buttons.
        if (on != full && MinecraftClient.getInstance().currentScreen instanceof PhoneScreen s) s.lookAround(on);
        if (on && !full) { this.page.blur(); PhoneDisplay.live().hint(HINT); }
        full = on;
        byPage = page;
        if (!on && !page && engine.visible() != null) engine.leaveFullScreen(engine.visible());
    }

    /** Id of the download waiting for the player's answer, or -1. */
    public int pendingDownloadId() { return ask == null ? -1 : ask.id(); }
    public String noticeText() { return notice; }
    public Map<Integer, Download> downloads() { return downloads; }

    // ---- actions ----
    public void open(String url, boolean newTab) {
        if (!WebPolicy.loadable(url)) { notice("Only web addresses open here."); return; }
        panel = Panel.NONE;
        WebTab t = shown();
        boolean desktop = WebPolicy.wantsDesktop(url, engine.usesPcBrowser());
        if (t == null || newTab) {
            WebTab n = engine.openTab(url, false);
            if (n != null) { n.desktop = desktop; return; }
            notice("Tab limit reached (" + WebPolicy.MAX_TABS + "). Close a tab first.");
        }
        if (desktop && !t.desktop) engine.desktop(t, true);
        engine.navigate(t, url);
    }

    /** Opens a site's app: back to its tab if there is one, else a new tab. */
    public void openSite(String url, boolean atHome) {
        WebTab open = tabs().stream().filter(t -> !t.privateTab && WebPolicy.sameSite(t.url, url)).findFirst().orElse(null);
        if (open == null) { open(url, true); return; }
        engine.show(open);
        panel = Panel.NONE;
        if (!atHome) engine.navigate(open, url);
    }

    private void go(String typed) {
        String url = ExternalLinks.resolve(typed, BrowserApp.template(BrowserApp.store().get().engine));
        if (url == null) return;
        if (!WebPolicy.loadable(url)) { notice("Only web addresses (http, https) can be opened."); return; }
        if (ui != null) ui.focus(null);
        open(url, false);
    }

    public String home() { return BrowserApp.homeOf(BrowserApp.store().get().engine); }

    private void newTab(boolean priv) {
        if (engine.openTab(home(), priv) == null) notice("Tab limit reached (" + WebPolicy.MAX_TABS + ").");
        panel = Panel.NONE;
    }

    private void notice(String text) { notice = text; noticeAt = System.currentTimeMillis(); }

    public void closeAll() { tabs().forEach(engine::closeTab); }

    private WebTab last; // the page shown last, to come back to after a game

    /** The visible page, never a game. */
    private WebTab shown() {
        WebTab t = engine.visible();
        if (t != null && t.game) {
            List<WebTab> mine = tabs();
            t = mine.contains(last) ? last : mine.isEmpty() ? null : mine.get(mine.size() - 1);
            if (t != null) engine.show(t);
        }
        return last = t;
    }

    public boolean back() {
        if (full) { fullScreen(false, false); return true; }
        if (ask != null) { decide(false); return true; }
        if (panel != Panel.NONE) { panel = Panel.NONE; return true; }
        WebTab t = engine.visible();
        if (t != null && t.canBack) { engine.back(t); return true; }
        return false;
    }

    public boolean scroll(double x, double y, double amount) {
        if (panel != Panel.NONE) { listScroll = Math.max(0, listScroll - (int) Math.signum(amount)); return true; }
        return page.scroll(x, y, amount);
    }

    private void decide(boolean accept) {
        if (ask == null) return;
        Path target = null;
        if (accept) {
            target = WebPolicy.uniqueIn(BrowserEngine.downloadsDir(), WebPolicy.safeFileName(ask.name()));
            Path mods = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mods");
            if (!WebPolicy.downloadTargetAllowed(target, BrowserEngine.downloadsDir(), mods)) target = null;
            else {
                Download d = new Download();
                d.name = target.getFileName().toString();
                d.path = target;
                d.url = ask.priv() ? "" : ask.url(); // the address is stored next to the file: not for private tabs
                downloads.put(ask.id(), d);
            }
        }
        engine.answerDownload(ask.id(), target);
        ask = null;
    }

    // ---- events from the helper (client thread) ----
    @Override public void onEvent(String ev, WebTab tab, JsonObject e) {
        if (tab != null && tab.game) return;
        switch (ev) {
            case "popup" -> {
                String url = e.get("url").getAsString(), target = e.has("target") ? e.get("target").getAsString() : null;
                WebTab n = engine.tabs().size() < WebPolicy.MAX_TABS ? engine.openTab(url, tab.privateTab) : null;
                if (n != null) n.desktop = tab.desktop;
                if (target != null) engine.adopt(n, target);
                if (n == null) { if (WebPolicy.loadable(url)) engine.navigate(tab, url); else notice("Tab limit reached (" + WebPolicy.MAX_TABS + "). Close a tab first."); }
            }
            case "url" -> { if (WebPolicy.mayRefuseSignIn(e.get("url").getAsString())) notice("Google may refuse to sign in here, because PhoneOS controls this browser."); }
            case "state" -> {
                if (tab.loading) { if (byPage && tab == engine.visible()) full = false; return; } // the video's page is gone
                if (!tab.privateTab && tab.error == null && tab.crashed == null) app.recordHistory(tab.url, tab.title);
            }
            case "blocked" -> notice("Blocked: this link wants to start another program.");
            case "dialog" -> notice(e.get("text").getAsString());
            case "fullscreen" -> { if (tab == engine.visible()) fullScreen(e.get("on").getAsBoolean(), true); }
            case "download-ask" -> ask = new Ask(e.get("id").getAsInt(), e.get("name").getAsString(), e.get("size").getAsLong(), e.get("url").getAsString(), tab != null && tab.privateTab);
            case "download" -> {
                Download d = downloads.get(e.get("id").getAsInt());
                if (!"progress".equals(e.get("state").getAsString()))
                    org.slf4j.LoggerFactory.getLogger("PhoneOS").info("[PhoneOS] Download {} {}", e.get("id"), e.get("state"));
                if (d == null) return;
                d.pct = e.get("pct").getAsInt();
                d.state = e.get("state").getAsString();
                if (d.state.equals("complete")) {
                    // Mark of the Web, so SmartScreen and Office treat it as from the Internet. Nothing is ever opened or run automatically.
                    if (WinSecurity.windows() && !d.marked) {
                        try { WinSecurity.markOfTheWeb(d.path, d.url); d.marked = true; }
                        catch (Exception ex) { org.slf4j.LoggerFactory.getLogger("PhoneOS").warn("[PhoneOS] Could not mark {} as downloaded: {}", d.path, ex.toString()); }
                    }
                    notice("Downloaded " + d.name + " (not opened)");
                }
            }
            default -> {}
        }
    }

    // ---- drawing ----
    public void render(Ui ui, Rect a) {
        this.ui = ui;
        Theme th = ui.theme;
        WebTab t = shown();
        if (t == null && tabs().isEmpty()) { engine.openTab(home(), false); t = engine.visible(); }
        if (ui.focused() != address && t != null && !t.url.equals(address.get())) address.set(t.url);

        if (full && (engine.state() == BrowserEngine.State.FAILED || engine.state() == BrowserEngine.State.CRASHED || t == null || t.crashed != null || t.error != null)) full = false; // upright, with the reason and what to do
        if (full && a.w() > a.h()) { renderFull(ui, a); return; }

        // top bar: back, forward, address, reload/stop
        int x = a.x() + 3, y = a.y() + 2;
        ui.button(new Rect(x, y, 14, 15), "<", () -> { WebTab v = engine.visible(); if (v != null) engine.back(v); });
        ui.button(new Rect(x + 15, y, 14, 15), ">", () -> { WebTab v = engine.visible(); if (v != null) engine.forward(v); });
        Rect addr = new Rect(x + 31, y, a.w() - 54, 15);
        if (t != null && t.privateTab) Gfx.round(ui.ctx, addr.inset(-1), 6, 0xFF6E3AFF);
        if (ui.focused() == address) ui.input(addr, address);
        else { // show where you are (host first), not the end of a long address
            Gfx.round(ui.ctx, addr, 5, th.card());
            String shown = t == null ? "" : t.url.replaceFirst("^https?://(www\\.)?", "");
            ui.text(ui.trim(shown.isEmpty() ? address.placeholder() : shown, addr.w() - 10), addr.x() + 5, addr.cy() - 4, shown.isEmpty() ? th.muted() : th.text());
            ui.onClick(addr, () -> ui.focus(address));
            ui.mark("address", addr);
        }
        boolean loading = t != null && t.loading;
        ui.button(new Rect(a.right() - 19, y, 16, 15), loading ? "x" : "R", () -> {
            WebTab v = engine.visible();
            if (v != null) { if (v.loading) engine.stopLoading(v); else engine.reload(v); }
        });
        Rect pageRect = new Rect(a.x(), a.y() + 19, a.w(), a.h() - 19 - 17);
        if (loading) { // indeterminate progress bar
            int seg = pageRect.w() / 3, off = (int) ((ui.now / 4) % (pageRect.w() + seg)) - seg;
            ui.ctx.fill(Math.max(pageRect.x(), pageRect.x() + off), pageRect.y() - 1, Math.min(pageRect.right(), pageRect.x() + off + seg), pageRect.y() + 1, th.accent());
        }

        // page, or the state that replaces it
        ui.ctx.fill(pageRect.x(), pageRect.y() + 1, pageRect.right(), pageRect.bottom(), th.surface());
        if (!drawState(ui, pageRect, t)) {
            boolean drawn = page.draw(ui.ctx, ui, new Rect(pageRect.x(), pageRect.y() + 1, pageRect.w(), pageRect.h() - 1), false);
            if (!drawn && !page.drawn()) message(ui, pageRect, engine.ready() ? "Loading..." : engine.stage().isEmpty() ? "Starting browser..." : engine.stage(), null, null, null);
        }

        // bottom toolbar
        Rect bar = new Rect(a.x(), a.bottom() - 16, a.w(), 16);
        Gfx.round(ui.ctx, bar, 0, th.surface());
        int n = 6, w = (bar.w() - 4) / n;
        // Symbols, so six fit on a phone: home, tabs (count), bookmark, turning your view, full screen, menu. Game tests click them by label.
        String[] labels = {"\u2302", String.valueOf(tabs().size()), "\u2606", PhoneScreen.TURN, "\u21F2", "\u2261"};
        Runnable[] acts = {
                () -> { WebTab v = engine.visible(); if (v != null) engine.navigate(v, home()); else open(home(), true); },
                () -> toggle(Panel.TABS),
                this::bookmark,
                PhoneScreen::turnView,
                () -> fullScreen(true, false),
                () -> toggle(Panel.MENU)};
        for (int i = 0; i < n; i++) ui.button(new Rect(bar.x() + 2 + i * w, bar.y() + 1, w - 2, 14), labels[i], acts[i]);

        // overlays
        if (panel != Panel.NONE) drawPanel(ui, pageRect);
        if (ask != null) drawAsk(ui, pageRect);
        else if (notice != null && System.currentTimeMillis() - noticeAt < 8000) drawNotice(ui, pageRect);
    }

    /** Black until the page has been laid out for the wide screen, like the first moment of a video. */
    private void renderFull(Ui ui, Rect a) {
        page.draw(ui.ctx, ui, a, true);
    }

    /** Draws a full-page state (engine starting/failed/crashed, page crashed or failed). True when the page is covered. */
    private boolean drawState(Ui ui, Rect r, WebTab t) {
        if (engine.state() == BrowserEngine.State.FAILED && engine.protectionFailed()) { drawProtectionFailed(ui, r); return true; }
        switch (engine.state()) {
            case FAILED -> {
                message(ui, r, "Can't start", friendly(engine.error()), "Retry", engine::start);
                if (engine.usesPcBrowser()) ui.button(new Rect(r.x() + 12, r.bottom() - 42, r.w() - 24, 15), "Use another browser", () -> app.useOwnChromium(true));
                return true;
            }
            case CRASHED -> { message(ui, r, "Browser stopped", engine.error(), "Restart", engine::start); return true; }
            default -> {}
        }
        if (t == null) return false;
        if (t.crashed != null) { message(ui, r, "Page crashed", "Chromium ended this page's process. Minecraft is unaffected.", "Reload", () -> engine.reload(t)); return true; }
        if (t.error != null && !t.loading) { message(ui, r, "Can't open this page", t.error + "\n" + t.url, "Try again", () -> engine.reload(t)); return true; }
        return false;
    }

    /** What is really protecting the player right now (read from the running helper, not assumed). */
    public String protectionLine() {
        return switch (engine.protection()) {
            case BROWSER_SANDBOX -> "Protection: browser sandbox";
            case LOW_INTEGRITY -> WinSecurity.LOW.equals(engine.helperIntegrity()) ? "Protection: Low integrity (checked)" : "Protection: Low integrity";
            case NONE_CHOSEN -> "Protection: OFF (your choice)";
            case NONE_UNSUPPORTED -> "Protection: none on this system";
        };
    }

    /** Low integrity could not be applied: never continue silently; the player decides. */
    private void drawProtectionFailed(Ui ui, Rect r) {
        Theme th = ui.theme;
        Gfx.round(ui.ctx, r, 0, th.surface());
        int x = r.x() + 8, w = r.w() - 16, y = r.y() + 10;
        ui.text("Protection is off", x, y, th.danger());
        y += 13;
        int buttons = r.bottom() - 21; // the choice stays on screen however long the text is
        Gfx.clip(ui.ctx, new Rect(r.x(), r.y(), r.w(), buttons - 2 - r.y()));
        y += ui.wrapped("The browser couldn't start at Windows' Low integrity level. Without it, pages get your normal rights to your files.",
                x, y, w, th.text()) + 4;
        ui.wrapped(friendly(engine.error()), x, y, w, th.muted());
        ui.ctx.disableScissor();
        ui.button(new Rect(x, buttons, w, 15), "Run unprotected", engine::continueWithoutProtection);
    }

    /** A short reason for the phone screen; the full error is in the log and host.log. */
    private static String friendly(String error) {
        if (error == null) return null;
        if (error.contains("SHA-256")) return "The Chromium download was damaged or changed, so it was deleted.";
        if (error.contains("UnsatisfiedLinkError")) return "Chromium's files couldn't be loaded (missing, damaged or blocked by antivirus).";
        if (error.contains("IOException") || error.contains("UnknownHost")) return "Chromium couldn't be downloaded. Check the connection.";
        return error.length() > 90 ? error.substring(0, 90) + "..." : error;
    }

    private void message(Ui ui, Rect r, String title, String detail, String action, Runnable onAction) {
        Theme th = ui.theme;
        Gfx.round(ui.ctx, r, 0, th.surface());
        int buttons = r.bottom() - (action != null ? 19 : 0) - 4; // buttons always in view
        Gfx.clip(ui.ctx, new Rect(r.x(), r.y(), r.w(), buttons - 2 - r.y()));
        int y = r.y() + 18;
        ui.centered(ui.trim(title, r.w() - 10), r.cx(), y, th.text());
        y += 14;
        if (detail != null) ui.wrapped(detail, r.x() + 10, y, r.w() - 20, th.muted());
        ui.ctx.disableScissor();
        if (action != null) ui.button(new Rect(r.x() + 12, buttons, r.w() - 24, 15), action, true, onAction);
    }

    private void drawPanel(Ui ui, Rect r) {
        Theme th = ui.theme;
        Gfx.glass(ui.ctx, r, 9, Theme.alpha(th.surface(), 0xF6));
        int x = r.x() + 6, w = r.w() - 12, y = r.y() + 5;
        switch (panel) {
            case MENU -> {
                WebTab t = engine.visible();
                ui.text(ui.trim(protectionLine(), w), x + 2, y + 3, engine.protection() == BrowserEngine.Protection.LOW_INTEGRITY || engine.protection() == BrowserEngine.Protection.BROWSER_SANDBOX ? th.success() : th.danger());
                y += 14;
                y = item(ui, x, y, w, "New tab", () -> newTab(false));
                y = item(ui, x, y, w, "New private tab", () -> newTab(true));
                y = item(ui, x, y, w, "Bookmarks", () -> toggle(Panel.BOOKMARKS));
                y = item(ui, x, y, w, "History", () -> toggle(Panel.HISTORY));
                y = item(ui, x, y, w, "Downloads" + (downloads.isEmpty() ? "" : " (" + downloads.size() + ")"), () -> toggle(Panel.DOWNLOADS));
                if (t != null) {
                    int half = (w - 4) / 2;
                    ui.button(new Rect(x, y, half, 14), "Zoom -", () -> engine.zoom(t, Math.max(-3, t.zoom - 0.5)));
                    ui.button(new Rect(x + half + 4, y, half, 14), "Zoom +", () -> engine.zoom(t, Math.min(4, t.zoom + 0.5)));
                    y += 17;
                }
                if (t != null && engine.usesPcBrowser()) {
                    y = item(ui, x, y, w, t.desktop ? "Phone site" : "Desktop site", () -> { engine.desktop(t, !t.desktop); panel = Panel.NONE; });
                    String site = WebPolicy.origin(t.url);
                    boolean on = site != null && site.equals(t.microphone);
                    if (site != null) y = item(ui, x, y, w, on ? "Microphone: allowed" : "Microphone: off", () -> engine.microphone(t, on ? null : site));
                }
                y = item(ui, x, y, w, "Search: " + BrowserApp.engineName(BrowserApp.store().get().engine), app::nextEngine);
                y = item(ui, x, y, w, "Close all tabs", () -> { closeAll(); panel = Panel.NONE; });
                if (!engine.usesPcBrowser() && engine.hasPcBrowser()) item(ui, x, y, w, "Use this PC's browser", () -> { panel = Panel.NONE; app.useOwnChromium(false); });
            }
            case TABS -> {
                for (WebTab t : tabs()) {
                    Rect row = new Rect(x, y, w, 22);
                    if (t == engine.visible()) Gfx.round(ui.ctx, row.inset(-1), 6, th.accent());
                    ui.row(row, (t.privateTab ? "[Private] " : "") + t.label(), t.url, null, () -> { engine.show(t); panel = Panel.NONE; });
                    ui.button(new Rect(row.right() - 15, row.y() + 4, 13, 13), "x", () -> engine.closeTab(t));
                    y += 25;
                }
                int half = (w - 4) / 2;
                ui.button(new Rect(x, y, half, 14), "+ Tab", () -> newTab(false));
                ui.button(new Rect(x + half + 4, y, half, 14), "+ Private", () -> newTab(true));
            }
            case BOOKMARKS, HISTORY -> {
                List<BrowserApp.Link> links = panel == Panel.BOOKMARKS ? BrowserApp.store().get().bookmarks : BrowserApp.store().get().history;
                if (links.isEmpty()) ui.muted(panel == Panel.BOOKMARKS ? "No bookmarks yet" : "No history", x, y + 4);
                int skip = Math.min(listScroll, Math.max(0, links.size() - 1));
                for (BrowserApp.Link l : links.subList(skip, links.size())) {
                    if (y + 24 > r.bottom()) break;
                    ui.row(new Rect(x, y, w, 22), l.title == null || l.title.isBlank() ? l.url : l.title, l.url, null, () -> open(l.url, false));
                    y += 25;
                }
            }
            case DOWNLOADS -> {
                if (downloads.isEmpty()) ui.muted("No downloads", x, y + 4);
                for (Download d : downloads.values()) {
                    if (y + 24 > r.bottom() - 18) break;
                    Rect row = new Rect(x, y, w, 22);
                    ui.row(row, d.name, d.state.equals("progress") ? d.pct + "%" : d.state, null, null);
                    if (d.state.equals("progress")) ui.ctx.fill(row.x() + 2, row.bottom() - 2, row.x() + 2 + (row.w() - 4) * Math.max(0, d.pct) / 100, row.bottom() - 1, th.accent());
                    y += 25;
                }
                ui.button(new Rect(x, r.bottom() - 18, w, 14), "Open downloads folder", () -> Util.getOperatingSystem().open(BrowserEngine.downloadsDir().toFile()));
            }
            default -> {}
        }
    }

    private static int item(Ui ui, int x, int y, int w, String label, Runnable action) {
        ui.button(new Rect(x, y, w, 14), label, action);
        return y + 17;
    }

    private void drawAsk(Ui ui, Rect r) {
        Theme th = ui.theme;
        Rect card = new Rect(r.x() + 6, r.cy() - 40, r.w() - 12, 80);
        Gfx.round(ui.ctx, card, 8, th.card());
        ui.text("Save this file?", card.x() + 6, card.y() + 6, th.text());
        String size = ask.size() > 0 ? String.format(" (%.1f MB)", ask.size() / 1048576.0) : "";
        ui.wrapped(ask.name() + size + " to PhoneOS downloads", card.x() + 6, card.y() + 18, card.w() - 12, th.muted());
        int cancelW = (card.w() - 16) / 2;
        ui.button(new Rect(card.x() + 6, card.bottom() - 20, cancelW, 14), "Cancel", () -> decide(false));
        ui.button(new Rect(card.x() + 10 + cancelW, card.bottom() - 20, card.w() - 16 - cancelW, 14), "Save", true, () -> decide(true));
    }

    private void drawNotice(Ui ui, Rect r) {
        Theme th = ui.theme;
        int h = ui.wrappedHeight(notice, r.w() - 24) + 8;
        Rect card = new Rect(r.x() + 6, r.bottom() - h - 6, r.w() - 12, h);
        Gfx.round(ui.ctx, card, 6, Theme.alpha(th.card(), 0xF0));
        ui.wrapped(notice, card.x() + 6, card.y() + 4, card.w() - 18, th.text());
        ui.button(new Rect(card.right() - 12, card.y() + 2, 10, 10), "x", () -> notice = null);
    }

    private void toggle(Panel p) { panel = panel == p ? Panel.NONE : p; listScroll = 0; }

    private void bookmark() {
        WebTab t = engine.visible();
        if (t == null) return;
        app.addBookmark(t.url, t.label());
        notice("Bookmarked");
    }
}
