package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.PageView;
import dev.craftphone.browser.WebTab;
import dev.craftphone.store.GameServer;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

/** A game from the App Store: its page fills the phone's screen. */
public final class StoreGameApp extends PhoneApp {
    private final BrowserEngine engine = BrowserEngine.get();
    private final PageView page = new PageView();
    private final String id;
    private WebTab tab;

    public StoreGameApp(String id) { this.id = id; }

    /** For tests. */
    public WebTab tab() { return tab; }
    public PageView page() { return page; }

    @Override public void render(Ui ui, Rect a) {
        ui.ctx.fill(a.x(), a.y(), a.right(), a.bottom(), 0xFF10131C);
        if (!BrowserApp.enabled()) { stopped(ui, a, "One more step", "Games need the phone's browser, which isn't set up yet.", "Set it up", () -> os.open("browser")); return; }
        switch (engine.state()) {
            case FAILED -> { stopped(ui, a, "Can't start", "The phone's browser didn't start.", "Open the browser", () -> os.open("browser")); return; }
            case CRASHED -> { stopped(ui, a, "It stopped", "Minecraft is fine. Your best score is kept.", "Start again", engine::start); return; }
            default -> { }
        }
        String address = GameServer.address(id);
        if (address != null && (tab == null || !engine.tabs().contains(tab))) {
            tab = engine.openTab(address, false);
            if (tab == null) { stopped(ui, a, "Too many pages", "Close a page in the browser first.", "Open the browser", () -> os.open("browser")); return; }
            tab.game = true;
        }
        if (tab != null && (tab.crashed != null || tab.error != null && !tab.loading)) { stopped(ui, a, "It stopped", "Your best score is kept.", "Start again", () -> engine.reload(tab)); return; }
        if (tab != null && engine.visible() != tab) engine.show(tab);
        if (tab == null || !page.draw(ui.ctx, ui, a, false) && !page.drawn()) AppHeader.empty(ui, a, "Starting...", null);
    }

    private static void stopped(Ui ui, Rect a, String title, String text, String action, Runnable run) {
        int y = AppHeader.empty(ui, a, title, text);
        ui.button(new Rect(a.x() + 20, y, a.w() - 40, 16), action, true, run);
    }

    @Override public void onClose() { if (tab != null) engine.closeTab(tab); tab = null; }

    @Override public boolean looksAround() { return true; }
    @Override public boolean mouseScrolled(double x, double y, double amount) { return page.scroll(x, y, amount); }
}
