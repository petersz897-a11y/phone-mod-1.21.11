package dev.craftphone.ui;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.hold.Walking;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.CallManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * The phone's display: status bar, lock screen, home screen, the running app, switcher, notification shade, nav bar
 * and call screen, drawn into any rectangle of any {@link DrawContext}. The same instance (and so the same app state
 * and hit regions) is drawn by the 2D {@link PhoneScreen} or, through the live screen, into the texture on the 3D phone.
 * Input arrives in the coordinates of the rectangle it was last drawn in.
 */
public final class PhoneDisplay {
    /** What to show: the real phone, or a stand-in view for privacy (third person). */
    public enum View { LIVE, LOCK, HOME }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    static final int STATUS_H = 14, NAV_H = 16;
    private static final PhoneDisplay LIVE = new PhoneDisplay(true);

    /** The one interactive display; the 2D screen and the 3D phone both show this one. */
    public static PhoneDisplay live() { return LIVE; }

    private final PhoneOS os = PhoneOS.get();
    private final Ui ui;
    private HomeScreen home = new HomeScreen();
    private LockScreen lock = new LockScreen();
    private final CallScreen callScreen = new CallScreen();
    private boolean callHidden;
    private CallManager.State lastCallState;
    private boolean recentsOpen, shadeOpen;
    private String shownApp; // app drawn last frame; focus is dropped whenever it changes
    private String page;     // what fills the screen (an app, home, recents, the lock screen); a change fades and grows in
    private float enter = 1, shade; // how far the page has come in, and how far the shade is pulled down (0..1)

    /** @param publishButtons whether button positions are published for game tests (only the live display does) */
    public PhoneDisplay(boolean publishButtons) { ui = new Ui(publishButtons); }

    /** A fresh start when the phone is opened: no shade, switcher, half-typed PIN or focus left over. */
    public void reset() {
        recentsOpen = shadeOpen = callHidden = false;
        shade = 0;
        home = new HomeScreen();
        lock = new LockScreen();
        ui.focus(null);
    }

    /** Whether something on the screen is still gliding into place. */
    public boolean moving() { return ui.moving(); }

    public void blur() { ui.focus(null); }

    /** Whether a text field on the phone has keyboard focus (push-to-talk is ignored while typing). */
    public boolean typing() { return ui.focused() != null; }

    public void render(DrawContext ctx, Rect screen, int mx, int my, View view) {
        Theme t = os.theme();
        boolean live = view == View.LIVE;
        if (live) {
            if (!Objects.equals(shownApp, os.currentId())) { shownApp = os.currentId(); ui.focus(null); }
            if (!os.locked() && os.settings().sleepTimeoutSec > 0 && os.idleMillis() > os.settings().sleepTimeoutSec * 1000L) {
                os.lock();
                ui.focus(null);
            }
        }
        boolean locked = view == View.LOCK || (live && os.locked());
        PhoneApp app = live ? os.currentApp() : null;
        boolean recents = live && recentsOpen;

        ctx.enableScissor(screen.x(), screen.y(), screen.right(), screen.bottom());
        ui.begin(ctx, t, mx, my, screen);
        dev.craftphone.app.Scroll.smooth = !os.settings().reducedMotion;
        String nowOn = locked ? "\0lock" : recents ? "\0recents" : app == null ? "\0home" : os.currentId();
        if (page != null && !nowOn.equals(page) && !locked) enter = 0;
        page = nowOn;
        enter = locked ? 1 : ui.glide(enter, 1, 0.004f);
        if (locked) {
            lock.render(ui, screen);
        } else {
            Rect content = new Rect(screen.x(), screen.y() + STATUS_H, screen.w(), screen.h() - STATUS_H - NAV_H);
            Gfx.vGradient(ctx, screen, t.wallpaperTop(), t.wallpaperBottom());
            var m = ctx.getMatrices();
            m.pushMatrix(); // grows from 92% to full size around the middle; clicks already count where things end up
            float grow = 0.92f + 0.08f * enter;
            m.translate(screen.cx() * (1 - grow), screen.cy() * (1 - grow));
            m.scale(grow, grow);
            if (app != null && !recents) Gfx.round(ctx, screen, enter < 1 ? 15 : 0, t.surface());
            ui.setClip(content);
            ctx.enableScissor(content.x(), content.y(), content.right(), content.bottom()); // apps never draw over the bars
            if (recents) renderRecents(content);
            else if (app == null) home.render(ui, content);
            else app.render(ui, content);
            ctx.disableScissor();
            m.popMatrix();
            int veil = Math.round(255 * (1 - enter));
            if (veil > 0) Gfx.vGradient(ctx, screen, Theme.alpha(t.wallpaperTop(), veil), Theme.alpha(t.wallpaperBottom(), veil));
            ui.setClip(screen);
            renderNavBar(new Rect(screen.x(), screen.bottom() - NAV_H, screen.w(), NAV_H), app, recents);
            shade = live ? ui.glide(shade, shadeOpen ? 1 : 0, 0.004f) : 0;
            if (shade > 0) {
                ctx.enableScissor(content.x(), content.y(), content.right(), content.bottom());
                m.pushMatrix();
                m.translate(0, (shade - 1) * content.h());
                ui.setClip(shadeOpen ? content : new Rect(0, 0, 0, 0)); // on its way out it takes no clicks
                renderShade(content);
                ui.setClip(screen);
                m.popMatrix();
                ctx.disableScissor();
            }
        }
        CallManager cm = os.calls();
        if (live) {
            if (cm.state() != lastCallState) { if (cm.state() == CallManager.State.INCOMING) callHidden = false; lastCallState = cm.state(); }
            if (cm.active() && !callHidden) {
                ui.setClip(screen);
                callScreen.render(ui, screen);
                dev.craftphone.record.CallConsent.render(ui, new Rect(screen.x(), screen.bottom() - 120, screen.w(), 60)); // recording question / notice, above the call buttons (the top has "Hide")
                if (cm.state() != CallManager.State.INCOMING && !locked) {
                    ui.button(new Rect(screen.x() + 8, screen.y() + STATUS_H + 2, 40, 13), "Hide", () -> callHidden = true);
                }
            }
        }
        renderStatusBar(new Rect(screen.x(), screen.y(), screen.w(), STATUS_H), locked, app, recents, live);
        ui.end();
        ctx.disableScissor();
        // Camera cut-out over the screen edge.
        Gfx.round(ctx, screen.cx() - 14, screen.y() + 3, 28, 8, 4, 0xFF000000);
        Gfx.circle(ctx, screen.cx() + 8, screen.y() + 7, 2, 0xFF1A2230);
    }

    private void renderStatusBar(Rect r, boolean locked, PhoneApp app, boolean recents, boolean live) {
        Theme t = os.theme();
        boolean dark = locked || app == null || recents;
        int fg = dark ? Ui.contrastOn(t.wallpaperTop()) : t.text();
        CallManager cm = os.calls();
        if (live && cm.active() && callHidden) {
            String label = cm.state() == CallManager.State.IN_CALL ? CallScreen.duration(System.currentTimeMillis() - cm.joinedAt()) : "Call";
            Rect pill = new Rect(r.x() + 8, r.y() + 2, ui.font.getWidth(label) + 10, 10);
            Gfx.round(ui.ctx, pill, 5, t.success());
            ui.text(label, pill.x() + 5, pill.y() + 1, 0xFF000000);
            ui.onClick(pill, () -> callHidden = false);
        } else ui.text(LocalDateTime.now().format(TIME), r.x() + 12, r.y() + 4, fg);
        BackendClient.State s = os.backend().state();
        int dot = switch (s) { case ONLINE -> t.success(); case CONNECTING -> 0xFFF0B429; case OFFLINE -> t.danger(); default -> t.muted(); };
        int x = r.right() - 12;
        int unread = os.notifications().unreadCount();
        if (unread > 0) {
            String u = String.valueOf(unread);
            int w = ui.font.getWidth(u) + 6;
            Gfx.round(ui.ctx, x - w, r.y() + 3, w, 9, 4, t.accent());
            ui.text(u, x - w + 3, r.y() + 4, Ui.contrastOn(t.accent()));
            x -= w + 4;
        }
        Gfx.circle(ui.ctx, x - 3, r.y() + 7, 2, dot);
        if (dev.craftphone.record.RecordingIndicator.showing()) Gfx.circle(ui.ctx, r.x() + 44, r.y() + 7, 3, 0xFFFF3B30); // recording
        if (os.settings().doNotDisturb && r.w() >= 130) ui.right("DND", x - 8, r.y() + 4, fg);
        if (live && !locked && !(cm.active() && !callHidden)) ui.onClick(new Rect(r.x() + 50, r.y(), r.w() - 50, r.h()), () -> { shadeOpen = !shadeOpen; recentsOpen = false; });
    }

    private void renderNavBar(Rect r, PhoneApp app, boolean recents) {
        Theme t = os.theme();
        boolean onWallpaper = app == null || recents;
        int fg = onWallpaper ? Ui.contrastOn(t.wallpaperBottom()) : t.muted();
        int third = r.w() / 3;
        Rect back = new Rect(r.x(), r.y(), third, r.h()), homeR = new Rect(r.x() + third, r.y(), third, r.h()),
                rec = new Rect(r.x() + 2 * third, r.y(), r.w() - 2 * third, r.h());
        ui.centered("<", back.cx(), r.y() + 4, ui.hovered(back) ? t.accent() : fg);
        Gfx.round(ui.ctx, homeR.cx() - 16, r.y() + 7, 32, 3, 1, ui.hovered(homeR) ? t.accent() : fg);
        Rect box = new Rect(rec.cx() - 4, r.y() + 4, 8, 8);
        Gfx.round(ui.ctx, box, 2, ui.hovered(rec) ? t.accent() : fg);
        Gfx.round(ui.ctx, box.inset(1), 1, app == null || recents ? t.wallpaperBottom() : t.surface());
        ui.onClick(back, () -> back(null));
        ui.onClick(homeR, this::goHome);
        ui.onClick(rec, () -> { recentsOpen = !recentsOpen; shadeOpen = false; });
    }

    private void renderRecents(Rect area) {
        Theme t = os.theme();
        List<String> ids = os.recents();
        int fg = Ui.contrastOn(t.wallpaperTop());
        ui.text("Recent apps", area.x() + 10, area.y() + 6, fg);
        if (ids.isEmpty()) {
            ui.centered("No recent apps", area.cx(), area.cy() - 4, Theme.alpha(fg, 0xA0));
            return;
        }
        ui.button(new Rect(area.right() - 58, area.y() + 3, 50, 14), "Close all", () -> { os.closeAll(); recentsOpen = false; });
        int y = area.y() + 22;
        for (String id : ids) {
            AppInfo info = AppRegistry.byId(id);
            if (info == null || y + 30 > area.bottom()) continue;
            Rect card = new Rect(area.x() + 8, y, area.w() - 16, 28);
            Gfx.round(ui.ctx, card, 7, ui.hovered(card) ? t.surfaceHover() : t.card());
            HomeScreen.icon(ui, info, card.x() + 4, card.y() + 4, 20, false);
            ui.text(info.name(), card.x() + 30, card.y() + 10, t.text());
            Rect x = new Rect(card.right() - 20, card.y() + 6, 16, 16);
            ui.onClick(card, () -> { os.open(id); recentsOpen = false; });
            ui.button(x, "x", () -> os.closeApp(id));
            y += 32;
        }
    }

    private void renderShade(Rect area) {
        Theme t = os.theme();
        Gfx.round(ui.ctx, area, 10, Theme.alpha(t.surface(), 0xF4));
        Rect inner = area.inset(8);
        int half = (inner.w() - 4) / 2;
        ui.toggle(new Rect(inner.x(), inner.y(), half, 18), "DND", os.settings().doNotDisturb,
                () -> { os.settings().doNotDisturb = !os.settings().doNotDisturb; os.saveSettings(); });
        ui.toggle(new Rect(inner.x() + half + 4, inner.y(), half, 18), "Sound", os.settings().notificationSound,
                () -> { os.settings().notificationSound = !os.settings().notificationSound; os.saveSettings(); });
        int y = inner.y() + 26;
        List<Notification> all = os.notifications().all();
        ui.text("Notifications", inner.x(), y, t.text());
        if (!all.isEmpty()) ui.button(new Rect(inner.right() - 46, y - 3, 46, 13), "Clear", () -> os.notifications().clear());
        y += 14;
        if (all.isEmpty()) ui.muted("You're all caught up.", inner.x(), y + 4);
        for (Notification n : all) {
            if (y + 30 > inner.bottom()) break;
            Rect row = new Rect(inner.x(), y, inner.w(), 28);
            AppInfo info = AppRegistry.byId(n.appId());
            ui.row(row, n.title(), dev.craftphone.record.RecordingRegions.message(n.body()), PhoneScreen.ago(n.time()), () -> {
                shadeOpen = false;
                os.notifications().markRead(n.id());
                if (info != null) os.open(n.appId(), n.target());
            });
            y += 31;
        }
    }

    // ---- navigation ----
    private Runnable close; // set while a key or click is being handled, so Back on the home screen can close the phone

    private void back(Runnable closeOverride) {
        Runnable closer = closeOverride != null ? closeOverride : close;
        ui.focus(null);
        if (shadeOpen) { shadeOpen = false; return; }
        if (recentsOpen) { recentsOpen = false; return; }
        PhoneApp app = os.currentApp();
        if (app != null && app.back()) return;
        if (app != null) { os.goHome(); return; }
        if (home.back()) return;
        if (closer != null) closer.run();
    }

    private void goHome() { ui.focus(null); shadeOpen = false; recentsOpen = false; os.goHome(); }

    // ---- input, in the coordinates of the last drawn rectangle ----
    public boolean click(double x, double y, int button, Runnable close) { return click(x, y, button, false, close); }

    public boolean click(double x, double y, int button, boolean doubled, Runnable close) {
        os.touch();
        this.close = close;
        try {
            ui.rightClick = button == 1;
            ui.shift = Ui.shiftDown();
            ui.doubleClick = doubled;
            ui.focus(null); // clicking anything but an input field ends typing; inputs re-focus themselves
            return ui.click(x, y);
        } finally {
            ui.rightClick = false;
            this.close = null;
        }
    }

    public boolean drag(double x, double y) { os.touch(); return ui.drag(x, y); }

    /** Mouse released: ends whatever the press captured (a text selection, a dragged icon). */
    public void release(double x, double y) { ui.release(x, y); }

    public void scroll(double x, double y, double amount) {
        os.touch();
        if (os.locked() || recentsOpen || shadeOpen) return;
        PhoneApp app = os.currentApp();
        if (app != null) app.mouseScrolled(x, y, amount);
        else home.scroll(amount);
    }

    public boolean keyPressed(KeyInput input, Runnable close) {
        os.touch();
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (ui.focused() != null) ui.focus(null);
            else if (os.locked()) close.run();
            else back(close);
            return true;
        }
        if (os.calls().state() == CallManager.State.INCOMING && !callHidden) {
            if (input.key() == GLFW.GLFW_KEY_ENTER) { os.calls().accept(); return true; }
        }
        if (os.locked()) return Walking.active() && MinecraftClient.getInstance().options.jumpKey.matchesKey(input) || lock.keyPressed(input) || closeOnToggle(input, close);
        Ui.Focusable in = ui.focused();
        if (in != null) {
            MinecraftClient client = MinecraftClient.getInstance();
            if (in.keyPressed(input, () -> client.keyboard.getClipboard(), s -> client.keyboard.setClipboard(s))) return true;
            if (input.key() == GLFW.GLFW_KEY_TAB) { ui.focus(null); return true; }
            return true; // swallow everything while typing so nothing leaks into the game
        }
        PhoneApp app = os.currentApp();
        if (app != null && app.keyPressed(input)) return true;
        if (app == null && !recentsOpen && home.keyPressed(input)) return true;
        return closeOnToggle(input, close);
    }

    private static boolean closeOnToggle(KeyInput input, Runnable close) {
        var ctl = dev.craftphone.hold.HeldPhoneController.get();
        if (CraftPhoneClient.toggleKey().matchesKey(input) || ctl.closeKey().matchesKey(input) || ctl.mouseModeKey().matchesKey(input)) close.run();
        return true;
    }

    public boolean charTyped(CharInput input) {
        os.touch();
        if (os.locked()) return lock.charTyped(input);
        Ui.Focusable in = ui.focused();
        if (in != null) return in.charTyped(input);
        PhoneApp app = os.currentApp();
        if (app == null && !recentsOpen) return Walking.active() || home.charTyped(input, ui); // in a world, letters walk
        String typed = input.asString();
        if (app != null && typed.length() == 1) app.charTyped(typed.charAt(0));
        return true;
    }
}
