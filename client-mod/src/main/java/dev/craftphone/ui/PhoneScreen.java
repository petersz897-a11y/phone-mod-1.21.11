package dev.craftphone.ui;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** The phone itself: frame, status bar, lock screen, home screen, app host, switcher and notification shade. */
public final class PhoneScreen extends Screen {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH);
    private static final int STATUS_H = 14, NAV_H = 16;

    private final PhoneOS os = PhoneOS.get();
    private final Ui ui = new Ui();
    private final HomeScreen home = new HomeScreen();
    private final LockScreen lock = new LockScreen();
    private final CallScreen callScreen = new CallScreen();
    private boolean callHidden;
    private dev.craftphone.voice.CallManager.State lastCallState;
    private final long openedAt = System.currentTimeMillis();
    private boolean recentsOpen, shadeOpen;
    private String shownApp; // app drawn last frame; focus is dropped whenever it changes
    private Rect phone, screen;

    public PhoneScreen() { super(Text.literal("CraftPhone")); }

    @Override public boolean shouldPause() { return os.settings().pauseInSingleplayer; }

    @Override protected void init() {
        int[] heights = {250, 300, 350};
        int h = Math.min(height - 16, heights[Math.max(0, Math.min(2, os.settings().phoneSize))]);
        int w = Math.round(h * 0.52f);
        phone = new Rect((width - w) / 2, (height - h) / 2, w, h);
        screen = phone.inset(5);
    }

    @Override public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, width, height, 0x66000000); // dim the game without the blur pass, which is costly
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        renderBackground(ctx, mouseX, mouseY, delta);
        Theme t = os.theme();
        if (!java.util.Objects.equals(shownApp, os.currentId())) { shownApp = os.currentId(); ui.focus(null); }
        if (!os.locked() && os.settings().sleepTimeoutSec > 0 && os.idleMillis() > os.settings().sleepTimeoutSec * 1000L) {
            os.lock();
            ui.focus(null);
        }

        float anim = os.settings().reducedMotion ? 1f : Math.min(1f, (System.currentTimeMillis() - openedAt) / 180f);
        int slide = Math.round((1f - easeOut(anim)) * (height - phone.y()));
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(0, slide);
        int mx = mouseX, my = mouseY - slide;

        Gfx.shadow(ctx, phone, 20, 0x60);
        Gfx.round(ctx, phone, 20, t.body());
        Gfx.round(ctx, phone.inset(1), 19, Theme.mix(t.body(), 0xFF3A3F4A, 0.35f));
        Gfx.round(ctx, phone.inset(2), 18, t.body());
        Gfx.round(ctx, screen, 15, t.wallpaperBottom());

        ctx.enableScissor(screen.x(), screen.y(), screen.right(), screen.bottom());
        ui.begin(ctx, t, mx, my, screen);
        if (os.locked()) {
            lock.render(ui, screen);
        } else {
            Rect content = new Rect(screen.x(), screen.y() + STATUS_H, screen.w(), screen.h() - STATUS_H - NAV_H);
            PhoneApp app = os.currentApp();
            if (app == null || recentsOpen) Gfx.vGradient(ctx, screen, t.wallpaperTop(), t.wallpaperBottom());
            else Gfx.round(ctx, screen, 15, t.surface());
            ui.setClip(content);
            ctx.enableScissor(content.x(), content.y(), content.right(), content.bottom()); // apps never draw over the bars
            if (recentsOpen) renderRecents(content);
            else if (app == null) home.render(ui, content);
            else app.render(ui, content);
            ctx.disableScissor();
            ui.setClip(screen);
            renderNavBar(new Rect(screen.x(), screen.bottom() - NAV_H, screen.w(), NAV_H));
            if (shadeOpen) renderShade(new Rect(screen.x(), screen.y() + STATUS_H, screen.w(), screen.h() - STATUS_H - NAV_H));
        }
        var cm = os.calls();
        if (cm.state() != lastCallState) { if (cm.state() == dev.craftphone.voice.CallManager.State.INCOMING) callHidden = false; lastCallState = cm.state(); }
        if (cm.active() && !callHidden) {
            ui.setClip(screen);
            callScreen.render(ui, screen);
            if (cm.state() != dev.craftphone.voice.CallManager.State.INCOMING && !os.locked()) {
                ui.button(new Rect(screen.x() + 8, screen.y() + STATUS_H + 2, 40, 13), "Hide", () -> callHidden = true);
            }
        }
        renderStatusBar(new Rect(screen.x(), screen.y(), screen.w(), STATUS_H));
        ui.end();
        ctx.disableScissor();
        // Camera cut-out over the screen edge.
        Gfx.round(ctx, screen.cx() - 14, screen.y() + 3, 28, 8, 4, 0xFF000000);
        Gfx.circle(ctx, screen.cx() + 8, screen.y() + 7, 2, 0xFF1A2230);
        m.popMatrix();
    }

    private static float easeOut(float t) { return 1f - (1f - t) * (1f - t) * (1f - t); }

    private void renderStatusBar(Rect r) {
        Theme t = os.theme();
        boolean dark = os.locked() || os.currentApp() == null || recentsOpen;
        int fg = dark ? Ui.contrastOn(t.wallpaperTop()) : t.text();
        var cm = os.calls();
        if (cm.active() && callHidden) {
            String label = cm.state() == dev.craftphone.voice.CallManager.State.IN_CALL ? CallScreen.duration(System.currentTimeMillis() - cm.joinedAt()) : "Call";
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
        if (os.settings().doNotDisturb) ui.right("DND", x - 8, r.y() + 4, fg);
        if (!os.locked() && !(cm.active() && !callHidden)) ui.onClick(new Rect(r.x() + 50, r.y(), r.w() - 50, r.h()), () -> { shadeOpen = !shadeOpen; recentsOpen = false; });
    }

    private void renderNavBar(Rect r) {
        Theme t = os.theme();
        boolean onWallpaper = os.currentApp() == null || recentsOpen;
        int fg = onWallpaper ? Ui.contrastOn(t.wallpaperBottom()) : t.muted();
        int third = r.w() / 3;
        Rect back = new Rect(r.x(), r.y(), third, r.h()), homeR = new Rect(r.x() + third, r.y(), third, r.h()),
                rec = new Rect(r.x() + 2 * third, r.y(), r.w() - 2 * third, r.h());
        ui.centered("<", back.cx(), r.y() + 4, ui.hovered(back) ? t.accent() : fg);
        Gfx.round(ui.ctx, homeR.cx() - 16, r.y() + 7, 32, 3, 1, ui.hovered(homeR) ? t.accent() : fg);
        Rect box = new Rect(rec.cx() - 4, r.y() + 4, 8, 8);
        ui.ctx.drawStrokedRectangle(box.x(), box.y(), box.w(), box.h(), ui.hovered(rec) ? t.accent() : fg);
        ui.onClick(back, this::back);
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
            ui.row(row, n.title(), n.body(), ago(n.time()), () -> {
                shadeOpen = false;
                os.notifications().markRead(n.id());
                if (info != null) os.open(n.appId(), n.target());
            });
            y += 31;
        }
    }

    public static String ago(long time) {
        long s = (System.currentTimeMillis() - time) / 1000;
        if (s < 60) return "now";
        if (s < 3600) return (s / 60) + "m";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "d";
    }

    // ---- navigation ----
    private void back() {
        ui.focus(null);
        if (shadeOpen) { shadeOpen = false; return; }
        if (recentsOpen) { recentsOpen = false; return; }
        PhoneApp app = os.currentApp();
        if (app != null && app.back()) return;
        if (app != null) { os.goHome(); return; }
        if (home.back()) return;
        close();
    }

    private void goHome() { ui.focus(null); shadeOpen = false; recentsOpen = false; os.goHome(); }

    // ---- input ----
    @Override public boolean mouseClicked(Click click, boolean doubled) {
        os.touch();
        if (!phone.contains(click.x(), click.y())) return false;
        ui.rightClick = click.button() == 1;
        ui.shift = click.hasShift() || Ui.shiftDown();
        ui.doubleClick = doubled;
        ui.focus(null); // clicking anything but an input field ends typing; inputs re-focus themselves
        ui.click(click.x(), click.y());
        ui.rightClick = false;
        return true;
    }

    @Override public boolean mouseDragged(Click click, double dx, double dy) {
        os.touch();
        return ui.drag(click.x(), click.y()) || super.mouseDragged(click, dx, dy);
    }

    @Override public boolean mouseReleased(Click click) {
        ui.release(click.x(), click.y());
        return super.mouseReleased(click);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double h, double v) {
        os.touch();
        if (os.locked() || recentsOpen || shadeOpen) return true;
        PhoneApp app = os.currentApp();
        if (app != null) app.mouseScrolled(mouseX, mouseY, v);
        else home.scroll(v);
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        os.touch();
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (ui.focused() != null) ui.focus(null);
            else if (os.locked()) close();
            else back();
            return true;
        }
        if (os.calls().state() == dev.craftphone.voice.CallManager.State.INCOMING && !callHidden) {
            if (input.key() == GLFW.GLFW_KEY_ENTER) { os.calls().accept(); return true; }
        }
        if (os.locked()) return lock.keyPressed(input) || closeOnToggle(input);
        Ui.Focusable in = ui.focused();
        if (in != null) {
            if (in.keyPressed(input, () -> client.keyboard.getClipboard(), s -> client.keyboard.setClipboard(s))) return true;
            if (input.key() == GLFW.GLFW_KEY_TAB) { ui.focus(null); return true; }
            return true; // swallow everything while typing so nothing leaks into the game
        }
        PhoneApp app = os.currentApp();
        if (app != null && app.keyPressed(input)) return true;
        if (app == null && !recentsOpen && home.keyPressed(input)) return true;
        return closeOnToggle(input);
    }

    private boolean closeOnToggle(KeyInput input) {
        var ctl = dev.craftphone.hold.HeldPhoneController.get();
        if (CraftPhoneClient.toggleKey().matchesKey(input) || ctl.closeKey().matchesKey(input) || ctl.mouseModeKey().matchesKey(input)) { close(); return true; }
        return true;
    }

    @Override public boolean charTyped(CharInput input) {
        os.touch();
        if (os.locked()) return lock.charTyped(input);
        Ui.Focusable in = ui.focused();
        if (in != null) return in.charTyped(input);
        PhoneApp app = os.currentApp();
        if (app == null && !recentsOpen) return home.charTyped(input, ui);
        String typed = input.asString();
        if (app != null && typed.length() == 1) app.charTyped(typed.charAt(0));
        return true;
    }

    @Override public void removed() { ui.focus(null); }
}
