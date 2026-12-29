package dev.craftphone.apps;

import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

/** Shared title bar: optional back arrow, title, optional action on the right. Returns the body area. */
public final class AppHeader {
    private AppHeader() {}

    public static Rect draw(Ui ui, Rect a, String title, Runnable back, String action, Runnable onAction) {
        return draw(ui, a, title, back, action, onAction, null, null);
    }

    /** Same, with a second action left of the first (e.g. Video next to Call). */
    public static Rect draw(Ui ui, Rect a, String title, Runnable back, String action, Runnable onAction, String action2, Runnable onAction2) {
        int x = a.x() + 10;
        if (back != null) {
            Rect b = new Rect(a.x() + 4, a.y() + 3, 16, 16);
            if (ui.hovered(b)) Gfx.round(ui.ctx, b, 8, ui.theme.surfaceHover());
            ui.centered("<", b.cx(), b.y() + 4, ui.theme.accent());
            ui.onClick(b, back);
            x = b.right() + 2;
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
        float scale = ui.font.getWidth(title) * 1.25f <= room ? 1.25f : 1f;
        if (scale > 1) ui.scaled(title, x, a.y() + 6, scale, ui.theme.text());
        else ui.fit(title, x, a.y() + 7, room, ui.theme.text());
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

    public static void empty(Ui ui, Rect area, String line1, String line2) {
        ui.centered(line1, area.cx(), area.cy() - 10, ui.theme.text());
        if (line2 != null) ui.wrapped(line2, area.x() + 15, area.cy() + 2, area.w() - 30, ui.theme.muted());
    }
}
