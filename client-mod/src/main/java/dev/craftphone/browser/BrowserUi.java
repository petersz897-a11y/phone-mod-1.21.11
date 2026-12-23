package dev.craftphone.browser;

import com.google.gson.JsonObject;
import dev.craftphone.apps.BrowserApp;
import dev.craftphone.integrations.ExternalLinks;
import dev.craftphone.ui.Gfx;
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
    private final PageView page = new PageView(false);
    private final TextInput address = new TextInput(2000, false).placeholder("Search or type an address").onSubmit(this::go);
    private final Map<Integer, Download> downloads = new LinkedHashMap<>();
    private Panel panel = Panel.NONE;
    private Ask ask;
    private String notice, noticeUrl;
    private long noticeAt;
    private int listScroll;
    private Ui ui;

    public BrowserUi(BrowserApp app) {
        this.app = app;
        engine.setListener(this);
    }

    public PageView page() { return page; }
    /** Id of the download waiting for the player's answer, or -1. */
    public int pendingDownloadId() { return ask == null ? -1 : ask.id(); }
    public Map<Integer, Download> downloads() { return downloads; }

    // ---- actions ----
    public void open(String url, boolean newTab) {
        if (!WebPolicy.loadable(url)) { notice("Only web addresses open here.", null); return; }
        WebTab t = engine.visible();
        if (newTab || t == null) {
            WebTab n = engine.openTab(url, t != null && t.privateTab && !newTab);
            if (n == null) { notice("Tab limit reached (" + WebPolicy.MAX_TABS + "). Close a tab first.", null); if (t != null) engine.navigate(t, url); }
        } else engine.navigate(t, url);
        panel = Panel.NONE;
    }

    private void go(String typed) {
        String url = ExternalLinks.resolve(typed, BrowserApp.template(BrowserApp.store().get().engine));
        if (url == null) return;
        if (!WebPolicy.loadable(url)) { notice("Only web addresses (http, https) can be opened.", null); return; }
        if (ui != null) ui.focus(null);
        open(url, false);
    }

    public String home() { return BrowserApp.homeOf(BrowserApp.store().get().engine); }

    private void newTab(boolean priv) {
        if (engine.openTab(home(), priv) == null) notice("Tab limit reached (" + WebPolicy.MAX_TABS + ").", null);
        panel = Panel.NONE;
    }

    private void notice(String text, String externalUrl) { notice = text; noticeUrl = externalUrl; noticeAt = System.currentTimeMillis(); }

    public void closeAll() { engine.closeAll(); }

    public boolean back() {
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
        switch (ev) {
            case "popup" -> {
                String url = e.get("url").getAsString();
                if (engine.tabs().size() < WebPolicy.MAX_TABS) { WebTab n = engine.openTab(url, tab.privateTab); if (n == null) engine.navigate(tab, url); }
                else engine.navigate(tab, url);
            }
            case "url" -> {
                String url = e.get("url").getAsString();
                tab.signIn = WebPolicy.looksLikeSignIn(url);
                if (WebPolicy.refusesEmbedded(url)) notice("Google doesn't allow signing in inside apps like this.", url);
            }
            case "state" -> {
                if (tab.loading) return;
                if (!tab.privateTab && tab.error == null && tab.crashed == null) app.recordHistory(tab.url, tab.title);
                engine.eval(tab, "!!document.querySelector('input[type=password]')", r -> { if (r.contains("true")) tab.signIn = true; });
            }
            case "blocked" -> notice("This link wants another app: " + e.get("url").getAsString(), e.get("url").getAsString());
            case "dialog" -> notice(e.get("text").getAsString(), null);
            case "fullscreen" -> {
                MinecraftClient c = MinecraftClient.getInstance();
                boolean on = e.get("on").getAsBoolean();
                if (on && !(c.currentScreen instanceof BrowserFullScreen)) c.setScreen(new BrowserFullScreen(c.currentScreen));
                else if (!on && c.currentScreen instanceof BrowserFullScreen f) f.close();
            }
            case "download-ask" -> ask = new Ask(e.get("id").getAsInt(), e.get("name").getAsString(), e.get("size").getAsLong(), e.get("url").getAsString(), tab != null && tab.privateTab);
            case "download" -> {
                Download d = downloads.get(e.get("id").getAsInt());
                if (!"progress".equals(e.get("state").getAsString()))
                    org.slf4j.LoggerFactory.getLogger("CraftPhone").info("[CraftPhone] Download {} {}", e.get("id"), e.get("state"));
                if (d == null) return;
                d.pct = e.get("pct").getAsInt();
                d.state = e.get("state").getAsString();
                if (d.state.equals("complete")) {
                    // Mark of the Web, so SmartScreen and Office treat it as from the Internet. Nothing is ever opened or run automatically.
                    if (WinSecurity.windows() && !d.marked) {
                        try { WinSecurity.markOfTheWeb(d.path, d.url); d.marked = true; }
                        catch (Exception ex) { org.slf4j.LoggerFactory.getLogger("CraftPhone").warn("[CraftPhone] Could not mark {} as downloaded: {}", d.path, ex.toString()); }
                    }
                    notice("Downloaded " + d.name + " (not opened)", null);
                }
            }
            default -> {}
        }
    }

    // ---- drawing ----
    public void render(Ui ui, Rect a) {
        this.ui = ui;
        Theme th = ui.theme;
        WebTab t = engine.visible();
        if (t == null && engine.tabs().isEmpty()) { engine.openTab(home(), false); t = engine.visible(); }
        if (ui.focused() != address && t != null && !t.url.equals(address.get())) address.set(t.url);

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
        ui.ctx.fill(pageRect.x(), pageRect.y() + 1, pageRect.right(), pageRect.bottom(), 0xFFFFFFFF);
        if (MinecraftClient.getInstance().currentScreen instanceof BrowserFullScreen) {
            message(ui, pageRect, "Showing in full screen", null, null, null, null);
        } else if (!drawState(ui, pageRect, t)) {
            boolean drawn = page.draw(ui.ctx, ui, new Rect(pageRect.x(), pageRect.y() + 1, pageRect.w(), pageRect.h() - 1));
            if (!drawn) message(ui, pageRect, engine.ready() ? "Loading..." : engine.stage().isEmpty() ? "Starting browser..." : engine.stage(), null, null, null, null);
        }

        if (t != null && t.signIn && t.crashed == null && t.error == null) { // keep the safer way in sight on sign-in pages
            Rect strip = new Rect(pageRect.x(), pageRect.bottom() - 30, pageRect.w(), 30);
            Gfx.round(ui.ctx, strip, 0, Theme.alpha(th.card(), 0xF2));
            ui.text(ui.trim("Signing in? Safer in your browser:", strip.w() - 8), strip.x() + 4, strip.y() + 3, th.text());
            ui.button(new Rect(strip.x() + 4, strip.y() + 14, strip.w() - 8, 14), "Open in system browser", true, this::openExternally);
        }

        // bottom toolbar
        Rect bar = new Rect(a.x(), a.bottom() - 16, a.w(), 16);
        Gfx.round(ui.ctx, bar, 0, th.surface());
        int n = 5, w = (bar.w() - 4) / n;
        // Symbols, so five fit on a phone: home, tabs (count), bookmark, full screen, menu. Game tests click them by label.
        String[] labels = {"\u2302", String.valueOf(engine.tabs().size()), "\u2606", "\u2922", "\u2261"};
        Runnable[] acts = {
                () -> { WebTab v = engine.visible(); if (v != null) engine.navigate(v, home()); else open(home(), true); },
                () -> toggle(Panel.TABS),
                this::bookmark,
                () -> MinecraftClient.getInstance().setScreen(new BrowserFullScreen(MinecraftClient.getInstance().currentScreen)),
                () -> toggle(Panel.MENU)};
        for (int i = 0; i < n; i++) ui.button(new Rect(bar.x() + 2 + i * w, bar.y() + 1, w - 2, 14), labels[i], acts[i]);

        // overlays
        if (panel != Panel.NONE) drawPanel(ui, pageRect);
        if (ask != null) drawAsk(ui, pageRect);
        else if (notice != null && System.currentTimeMillis() - noticeAt < 8000) drawNotice(ui, pageRect);
    }

    /** Draws a full-page state (engine starting/failed/crashed, page crashed or failed). True when the page is covered. */
    private boolean drawState(Ui ui, Rect r, WebTab t) {
        if (engine.state() == BrowserEngine.State.FAILED && engine.protectionFailed()) { drawProtectionFailed(ui, r); return true; }
        switch (engine.state()) {
            case FAILED -> { message(ui, r, "Browser can't start", friendly(engine.error()), "Retry", engine::start, this::openExternally); return true; }
            case CRASHED -> { message(ui, r, "Browser stopped", engine.error(), "Restart", engine::start, this::openExternally); return true; }
            default -> {}
        }
        if (t == null) return false;
        if (t.crashed != null) { message(ui, r, "Page crashed", "Chromium ended this page's process. Minecraft is unaffected.", "Reload", () -> engine.reload(t), null); return true; }
        if (t.error != null && !t.loading) { message(ui, r, "Can't open this page", t.error + "\n" + t.url, "Try again", () -> engine.reload(t), this::openExternally); return true; }
        return false;
    }

    /** What is really protecting the player right now (read from the running helper, not assumed). */
    public String protectionLine() {
        return switch (engine.protection()) {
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
        int buttons = r.bottom() - 40; // the choice stays on screen however long the text is
        ui.ctx.enableScissor(r.x(), r.y(), r.right(), buttons - 2);
        y += ui.wrapped("The browser couldn't start at Windows' Low integrity level. Without it, pages get your normal rights to your files.",
                x, y, w, th.text()) + 4;
        ui.wrapped(friendly(engine.error()), x, y, w, th.muted());
        ui.ctx.disableScissor();
        ui.button(new Rect(x, buttons, w, 15), "System browser", true, this::openExternally);
        ui.button(new Rect(x, buttons + 19, w, 15), "Run unprotected", engine::continueWithoutProtection);
    }

    /** A short reason for the phone screen; the full error is in the log and host.log. */
    private static String friendly(String error) {
        if (error == null) return null;
        if (error.contains("SHA-256")) return "The Chromium download didn't match its pinned SHA-256 checksum, so it was deleted. Nothing was installed.";
        if (error.contains("UnsatisfiedLinkError")) return "Chromium's files couldn't be loaded (missing, damaged or blocked by antivirus).";
        if (error.contains("IOException") || error.contains("UnknownHost")) return "Chromium couldn't be downloaded. Check the connection.";
        return error.length() > 90 ? error.substring(0, 90) + "..." : error;
    }

    private void message(Ui ui, Rect r, String title, String detail, String action, Runnable onAction, Runnable external) {
        Theme th = ui.theme;
        Gfx.round(ui.ctx, r, 0, th.surface());
        int buttons = r.bottom() - (action != null ? 19 : 0) - (external != null ? 19 : 0) - 4; // buttons always in view
        ui.ctx.enableScissor(r.x(), r.y(), r.right(), buttons - 2);
        int y = r.y() + 18;
        ui.centered(ui.trim(title, r.w() - 10), r.cx(), y, th.text());
        y += 14;
        if (detail != null) ui.wrapped(detail, r.x() + 10, y, r.w() - 20, th.muted());
        ui.ctx.disableScissor();
        int by = buttons;
        if (action != null) { ui.button(new Rect(r.x() + 12, by, r.w() - 24, 15), action, true, onAction); by += 19; }
        if (external != null) ui.button(new Rect(r.x() + 12, by, r.w() - 24, 15), "Open in system browser", external);
    }

    private void drawPanel(Ui ui, Rect r) {
        Theme th = ui.theme;
        Gfx.round(ui.ctx, r, 6, Theme.alpha(th.surface(), 0xF6));
        int x = r.x() + 6, w = r.w() - 12, y = r.y() + 5;
        switch (panel) {
            case MENU -> {
                WebTab t = engine.visible();
                ui.text(ui.trim(protectionLine(), w), x + 2, y + 3, engine.protection() == BrowserEngine.Protection.LOW_INTEGRITY ? th.success() : th.danger());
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
                y = item(ui, x, y, w, "Open in system browser", this::openExternally);
                y = item(ui, x, y, w, "Search: " + BrowserApp.engineName(BrowserApp.store().get().engine), app::nextEngine);
                y = item(ui, x, y, w, "Close all tabs", () -> { engine.closeAll(); panel = Panel.NONE; });
                item(ui, x, y, w, "Use system browser instead", () -> { panel = Panel.NONE; app.setEmbedded(false); });
            }
            case TABS -> {
                for (WebTab t : engine.tabs()) {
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
        ui.text("Download file?", card.x() + 6, card.y() + 6, th.text());
        String size = ask.size() > 0 ? String.format(" (%.1f MB)", ask.size() / 1048576.0) : "";
        ui.wrapped(ask.name() + size + " to CraftPhone downloads", card.x() + 6, card.y() + 18, card.w() - 12, th.muted());
        int cancelW = (card.w() - 16) * 2 / 5;
        ui.button(new Rect(card.x() + 6, card.bottom() - 20, cancelW, 14), "Cancel", () -> decide(false));
        ui.button(new Rect(card.x() + 10 + cancelW, card.bottom() - 20, card.w() - 16 - cancelW, 14), "Download", true, () -> decide(true));
    }

    private void drawNotice(Ui ui, Rect r) {
        Theme th = ui.theme;
        int h = ui.wrappedHeight(notice, r.w() - 24) + (noticeUrl != null ? 24 : 8);
        WebTab t = engine.visible();
        int lift = t != null && t.signIn ? 32 : 0; // stay above the sign-in bar
        Rect card = new Rect(r.x() + 6, r.bottom() - h - 6 - lift, r.w() - 12, h);
        Gfx.round(ui.ctx, card, 6, Theme.alpha(th.card(), 0xF0));
        ui.wrapped(notice, card.x() + 6, card.y() + 4, card.w() - 18, th.text());
        ui.button(new Rect(card.right() - 12, card.y() + 2, 10, 10), "x", () -> notice = null);
        if (noticeUrl != null) {
            String url = noticeUrl;
            ui.button(new Rect(card.x() + 6, card.bottom() - 17, card.w() - 12, 13), "Open outside Minecraft", () -> {
                String err = ExternalLinks.open(url);
                notice(err == null ? "Opened in your system browser" : err, null);
            });
        }
    }

    private void toggle(Panel p) { panel = panel == p ? Panel.NONE : p; listScroll = 0; }

    private void bookmark() {
        WebTab t = engine.visible();
        if (t == null) return;
        app.addBookmark(t.url, t.label());
        notice("Bookmarked", null);
    }

    private void openExternally() {
        WebTab t = engine.visible();
        String err = ExternalLinks.open(t != null ? t.url : home());
        notice(err == null ? "Opened in your system browser" : err, null);
    }
}
