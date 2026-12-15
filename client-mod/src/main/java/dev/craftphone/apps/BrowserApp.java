package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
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
 * Browser front-end. Pages open in the computer's default browser; an embedded Chromium view is not
 * built yet and the app says so rather than pretending. Bookmarks and history are kept locally.
 */
public final class BrowserApp extends PhoneApp {
    public static final class Link { public String title; public String url; public long time; }
    public static final class Data {
        public List<Link> bookmarks = new ArrayList<>();
        public List<Link> history = new ArrayList<>();
        public String engine = "google";
    }

    static final String[][] ENGINES = {
            {"google", "Google", "https://www.google.com/search?q={q}"},
            {"duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q={q}"},
            {"bing", "Bing", "https://www.bing.com/search?q={q}"}};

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

    static String template(String engine) {
        for (String[] e : ENGINES) if (e[0].equals(engine)) return e[2];
        return ENGINES[0][2];
    }

    private void go(String typed) {
        String url = ExternalLinks.resolve(typed, template(store().get().engine));
        if (url == null) return;
        openUrl(url, typed.strip());
    }

    private void openUrl(String url, String title) {
        String err = ExternalLinks.open(url);
        status = err == null ? "Opened in your browser" : err;
        if (err == null && !privateMode) {
            Link l = new Link();
            l.url = url; l.title = title; l.time = System.currentTimeMillis();
            List<Link> h = store().get().history;
            h.removeIf(x -> x.url.equals(url));
            h.add(0, l);
            while (h.size() > 100) h.remove(h.size() - 1);
            store().save();
        }
    }

    @Override public void render(Ui ui, Rect a) {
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
            Link l = new Link(); l.url = url; l.title = address.get().strip(); l.time = System.currentTimeMillis();
            store().get().bookmarks.removeIf(x -> x.url.equals(url));
            store().get().bookmarks.add(0, l);
            store().save();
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
        Rect list = new Rect(body.x(), y, body.w(), body.bottom() - y - 12);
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
        ui.muted(ui.trim("Pages open in your computer's browser.", a.w() - 16), a.x() + 8, a.bottom() - 10);
    }

    private void nextEngine() {
        Data d = store().get();
        int i = 0;
        for (int k = 0; k < ENGINES.length; k++) if (ENGINES[k][0].equals(d.engine)) i = k;
        d.engine = ENGINES[(i + 1) % ENGINES.length][0];
        store().save();
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
    @Override public void openTarget(String target) { address.set(target); }
}
