package dev.craftphone.apps;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.Notification;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.List;

/** Notification history with per-app muting. */
public final class NotificationsApp extends PhoneApp {
    private static final String[] MUTABLE = {"messages", "friends", "gifts", "clock"};
    private final Scroll scroll = new Scroll();
    private boolean manage;

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, manage ? "Mute apps" : "Alerts", manage ? () -> manage = false : null, manage ? null : "Manage", () -> manage = true);
        if (manage) {
            int y = body.y();
            for (String id : MUTABLE) {
                AppInfo info = AppRegistry.byId(id);
                boolean muted = os.notifications().isMuted(id);
                ui.toggle(new Rect(body.x() + 8, y, body.w() - 16, 18), info.name() + " alerts", !muted, () -> os.notifications().setMuted(id, !muted));
                y += 21;
            }
            return;
        }
        List<Notification> all = os.notifications().all();
        int x = body.x() + 8, w = body.w() - 16;
        ui.button(new Rect(x, body.y(), w / 2 - 2, 14), "Read all", () -> os.notifications().markAllRead());
        ui.button(new Rect(x + w / 2 + 2, body.y(), w / 2 - 2, 14), "Clear all", () -> os.notifications().clear());
        Rect list = new Rect(body.x(), body.y() + 18, body.w(), body.h() - 18);
        if (all.isEmpty()) { AppHeader.empty(ui, list, "No notifications", "Messages, friend requests, gifts and timers show up here."); return; }
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        for (Notification n : all) {
            AppInfo info = AppRegistry.byId(n.appId());
            Rect r = new Rect(x, y, w, 28);
            ui.row(r, (info == null ? "" : info.name() + ": ") + n.title(), dev.craftphone.record.RecordingRegions.message(n.body()), PhoneScreen.ago(n.time()), () -> {
                os.notifications().markRead(n.id());
                if (info != null && !n.appId().equals("notifications")) os.open(n.appId(), n.target());
            });
            ui.button(new Rect(r.right() - 14, r.bottom() - 14, 12, 12), "x", () -> os.notifications().dismiss(n.id()));
            y += 31;
        }
        scroll.measure(all.size() * 31, list.h());
        ui.setClip(a);
    }

    @Override public boolean back() { if (manage) { manage = false; return true; } return false; }
    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
