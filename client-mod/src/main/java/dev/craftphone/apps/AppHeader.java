package dev.craftphone.apps;

import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

/** Shared title bar: optional back arrow, title, optional action on the right. Returns the body area. */
public final class AppHeader {
    private static final int SHORTEST_TITLE = 30; // below it only "Ch..." would be left, which says nothing

    private AppHeader() {}

    public static Rect draw(Ui ui, Rect a, String title, Runnable back, String action, Runnable onAction) {
        return draw(ui, a, title, back, action, onAction, null, null);
    }

    /** Same, with a second action left of the first (e.g. Video next to Call). */
    public static Rect draw(Ui ui, Rect a, String title, Runnable back, String action, Runnable onAction, String action2, Runnable onAction2) {
        ui.page(title, back != null);
        int x = a.x() + 10;
        if (back != null) {
            Rect b = new Rect(a.x() + 4, a.y() + 3, 16, 16);
            ui.sink(b);
            Gfx.round(ui.ctx, b, 8, ui.lit(b));
            Gfx.symbol(ui.ctx, "<", b.cx(), b.cy(), 12, ui.theme.accent());
            Gfx.pop(ui.ctx);
            ui.onClick(b, back);
            x = b.right() + 5;
        }
        float tight = action2 != null && a.w() < 120 ? 0.7f : 1; // two buttons on a small flat phone: leave room for the name
        int actionW = action == null ? 0 : (int) (ui.font.getWidth(action) * tight) + 12;
        if (action != null) ui.button(new Rect(a.right() - actionW - 6, a.y() + 4, actionW, 14), action, true, onAction);
        if (action2 != null) {
            int w2 = (int) (ui.font.getWidth(action2) * tight) + 12;
            ui.button(new Rect(a.right() - actionW - w2 - 9, a.y() + 4, w2, 14), action2, true, onAction2);
            actionW += w2 + 3;
        }
        int room = a.right() - x - actionW - 10;
        float scale = back == null && ui.font.getWidth(title) * 1.5f <= room ? 1.5f : ui.font.getWidth(title) * 1.25f <= room ? 1.25f : 1f;
        if (scale > 1) ui.scaled(title, x, a.y() + (scale > 1.25f ? 5 : 6), scale, ui.theme.text());
        else if (room >= SHORTEST_TITLE || ui.font.getWidth(title) * 0.7f <= room) ui.fit(title, x, a.y() + 7, room, ui.theme.text());
        return new Rect(a.x(), a.y() + 22, a.w(), a.h() - 22);
    }

    /** A strip that says there is no connection; returns the height it took, 0 while everything works. */
    public static int offline(Ui ui, Rect below) {
        dev.craftphone.net.BackendClient b = dev.craftphone.os.PhoneOS.get().backend();
        if (!b.signedIn() || b.state() == dev.craftphone.net.BackendClient.State.ONLINE) return 0;
        int waiting = b.outbox().waiting();
        String text = b.state() == dev.craftphone.net.BackendClient.State.CONNECTING ? "Connecting..."
                : waiting == 0 ? "Offline - trying to reconnect" : "Offline - " + waiting + (waiting == 1 ? " text waits" : " texts wait");
        Rect r = new Rect(below.x() + 8, below.y(), below.w() - 16, 12);
        ui.mark("Offline", r);
        Gfx.round(ui.ctx, r, 4, ui.theme.card());
        ui.fit(text, new Rect(r.x() + 4, r.y() + 2, r.w() - 8, 8), ui.theme.muted());
        return 15;
    }

    /** What an app shows while it has nothing: its icon, a title and a hint, in the middle. Returns where a button may follow. */
    public static int empty(Ui ui, Rect area, String line1, String line2) { return empty(ui, area, line1, line2, 0); }

    /** @param below how much room something under the text needs */
    static int empty(Ui ui, Rect area, String line1, String line2, int below) {
        int w = area.w() - 24, text = line2 == null ? 0 : ui.wrappedHeight(line2, w), icon = area.h() >= 70 + text + below ? 28 : 0;
        int y = area.cy() - (icon + (icon > 0 ? 8 : 0) + 13 + text + below) / 2;
        if (icon > 0 && ui.app != null) Gfx.appIcon(ui.ctx, ui.app, area.cx() - icon / 2, y, icon, 0xFFFFFFFF);
        if (icon > 0) y += icon + 8;
        ui.fit(line1, new Rect(area.x() + 8, y, area.w() - 16, 8), ui.theme.text());
        if (line2 != null) ui.wrappedCentered(line2, area.cx(), y + 13, w, ui.theme.muted());
        return y + 13 + text + 6;
    }

    /** The same for an app that needs an account, with the way there. */
    static void signIn(Ui ui, Rect area, String line1, String line2) {
        int y = empty(ui, area, line1, line2, 22);
        ui.button(new Rect(area.x() + 20, y, area.w() - 40, 16), "Open Account", true, () -> dev.craftphone.os.PhoneOS.get().open("profile"));
    }
}
