package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.store.GameStore;
import dev.craftphone.store.GameStore.Game;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.List;

/** App Store: games to download ({@link GameStore}), and the cases for the phone. Everything is free. */
public final class StoreApp extends PhoneApp {
    /** Opens the cases instead of the games. */
    static final String CASES = "cases";

    private static final String[] TABS = {"Games", "Cases"};
    private static final int NAME = 48, THREE = 120; // the room that a name and three cases side by side need

    private final Scroll gameScroll = new Scroll(), caseScroll = new Scroll(), pageScroll = new Scroll();
    private int tab;
    private String shown; // the game whose page is open

    @Override public void onOpen() { GameStore.refresh(); }
    @Override public void openTarget(String target) { shown = null; tab = CASES.equals(target) ? 1 : 0; }

    @Override public boolean back() {
        if (shown == null) return false;
        shown = null;
        return true;
    }

    private Scroll scroll() { return shown != null ? pageScroll : tab == 0 ? gameScroll : caseScroll; }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll().scroll(amount); return true; }

    @Override public void render(Ui ui, Rect a) {
        Game g = GameStore.games().stream().filter(x -> x.id().equals(shown)).findFirst().orElse(null);
        if (g != null) { page(ui, a, g); return; }
        Rect body = AppHeader.draw(ui, a, "App Store", null, null, null);
        ui.tabs("store", new Rect(body.x() + 8, body.y(), body.w() - 16, 14), TABS, tab, i -> tab = i);
        Rect list = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 18);
        if (tab == 0) games(ui, list, a); else cases(ui, list, a);
    }

    // ---- games ----
    private void games(Ui ui, Rect list, Rect whole) {
        List<Game> all = GameStore.games();
        if (all.isEmpty()) {
            if (GameStore.loading()) { AppHeader.empty(ui, list, "Loading...", null); return; }
            int y = AppHeader.empty(ui, list, "The store is closed", GameStore.error() == null ? "There are no games right now." : GameStore.error() + " Your games still work.", 22);
            ui.button(new Rect(list.x() + 20, y, list.w() - 40, 16), "Try again", true, GameStore::refresh);
            return;
        }
        ui.scrollClip(list, gameScroll);
        int y = list.y() - gameScroll.offset(), top = y;
        for (Game g : all) {
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 36);
            Gfx.round(ui.ctx, r, 7, ui.lit(r));
            icon(ui, g, r.x() + 5, r.y() + 5, 26);
            int x = r.x() + 36, room = r.right() - 42 - x;
            boolean narrow = room < NAME; // a small phone: the button goes under the name
            ui.fit(g.name(), x, r.y() + (narrow ? 5 : 9), narrow ? r.right() - 4 - x : room, ui.theme.text());
            if (!narrow) ui.fit(g.tagline(), x, r.y() + 20, room, ui.theme.muted());
            ui.mark("store:" + g.id(), new Rect(r.x(), r.y(), 36, r.h()));
            ui.onClick(r, () -> { shown = g.id(); pageScroll.toTop(); });
            action(ui, g, narrow ? new Rect(x, r.y() + 18, r.right() - 5 - x, 14) : new Rect(r.right() - 38, r.y() + 11, 33, 14));
            y += 39;
        }
        gameScroll.measure(y - top, list.h());
        ui.setClip(whole);
    }

    private static void icon(Ui ui, Game g, int x, int y, int size) {
        if (Gfx.appIcon(ui.ctx, GameStore.APP + g.id(), x, y, size, 0xFFFFFFFF)) return;
        Rect r = new Rect(x, y, size, size);
        Gfx.round(ui.ctx, r, size / 4, g.colour());
        ui.fit(g.name().substring(0, 1), r, Ui.contrastOn(g.colour()));
    }

    /** Get, how far it is, Update or Open. */
    private void action(Ui ui, Game g, Rect r) {
        int percent = GameStore.percent(g.id());
        if (percent >= 0) {
            Gfx.round(ui.ctx, r, 6, ui.theme.surface());
            Gfx.round(ui.ctx, new Rect(r.x(), r.y(), Math.max(8, r.w() * percent / 100), r.h()), 6, ui.theme.accent());
            ui.fit(percent + "%", r, ui.theme.text());
            ui.onClick(r, () -> { });
            return;
        }
        boolean update = GameStore.outdated(g), have = GameStore.installed(g.id());
        ui.button(r, update ? "Update" : have ? "Open" : "Get", true, () -> { if (have && !update) os.open(GameStore.APP + g.id()); else GameStore.install(g); });
        ui.mark("get:" + g.id(), r);
    }

    private void page(Ui ui, Rect a, Game g) {
        Rect body = AppHeader.draw(ui, a, g.name(), this::back, null, null);
        ui.scrollClip(body, pageScroll);
        int x = body.x() + 10, w = body.w() - 20, y = body.y() + 4 - pageScroll.offset(), top = y;
        int size = Math.min(44, w / 3), text = x + size + 8, room = w - size - 8;
        icon(ui, g, x, y, size);
        y += 2 + ui.wrapped(g.tagline(), text, y + 2, room, ui.theme.text());
        ui.fit("Free, " + Math.max(1, g.bytes() / 1024) + " KB", text, y + 4, room, ui.theme.muted());
        y = Math.max(y + 16, top + size + 6);
        action(ui, g, new Rect(x, y, w, 17));
        y += 21;
        if (GameStore.installed(g.id())) { ui.button(new Rect(x, y, w, 15), "Remove", () -> GameStore.remove(g.id())); y += 19; }
        if (GameStore.failure(g.id()) != null) y += ui.wrapped(GameStore.failure(g.id()), x, y, w, ui.theme.danger()) + 4;
        y += ui.wrapped(g.about(), x, y + 2, w, ui.theme.text()) + 8;
        ui.muted("How to play", x, y);
        y += 12 + ui.wrapped(g.controls(), x, y + 12, w, ui.theme.text()) + 6;
        y += ui.wrapped("Plays without Internet once you have it. It can't see your files or go online.", x, y, w, ui.theme.muted()) + 6;
        pageScroll.measure(y - top + 4, body.h());
        ui.setClip(a);
    }

    // ---- cases ----
    private void cases(Ui ui, Rect list, Rect whole) {
        ui.scrollClip(list, caseScroll);
        int columns = list.w() < THREE ? 2 : 3, cell = (list.w() - 16) / columns, size = cell - 6, high = size + 14, y = list.y() - caseScroll.offset(), top = y, i = 0;
        for (PhoneCosmetics.Case c : PhoneCosmetics.CASES) {
            Rect r = new Rect(list.x() + 8 + i % columns * cell + 1, y + i / columns * (high + 3), cell - 2, high);
            boolean on = PhoneCosmetics.phoneCase(os.settings().phoneCase) == c;
            if (on) Gfx.round(ui.ctx, r.inset(-1), 7, ui.theme.accent());
            Gfx.round(ui.ctx, r, 6, ui.lit(r));
            Gfx.phoneCase(ui.ctx, c, r.x() + (r.w() - size) / 2, r.y() + 2, size, PhoneCosmetics.colour(os.settings().phoneColour).argb());
            ui.fit(c.name(), new Rect(r.x(), r.bottom() - 11, r.w(), 9), ui.theme.text());
            ui.mark("case:" + c.id(), r);
            ui.onClick(r, () -> { os.settings().phoneCase = c.id(); os.saveSettings(); });
            i++;
        }
        y += (i + columns - 1) / columns * (high + 3);
        y += ui.wrapped("Plain cases take the phone's colour. Other players see a phone without a case.", list.x() + 10, y + 3, list.w() - 20, ui.theme.muted()) + 8;
        caseScroll.measure(y - top, list.h());
        ui.setClip(whole);
    }
}
