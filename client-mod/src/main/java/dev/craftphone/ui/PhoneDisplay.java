package dev.craftphone.ui;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.hold.Spring;
import dev.craftphone.hold.Walking;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.voice.CallManager;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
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
    private static final String LOCKED = "\0lock", RECENTS = "\0recents", HOME = "\0home";
    /** 1 / stiffness: an app has filled the screen, or is back in its icon, after about half a second. */
    private static final double WINDOW_MS = 82;
    private static final float CORNER = 15;
    private String page;     // what fills the screen (an app, home, recents, the lock screen)
    private final Spring enter = new Spring(1 / Ui.EASE_MS, 1), shade = new Spring(1 / Ui.EASE_MS); // how far the page has come in, and the shade is pulled down (0..1)
    /** An app that is growing out of its icon on the home screen, or shrinking back into it. */
    private record Window(String app, Rect icon) {}
    private Window window;
    private final Spring opened = new Spring(1 / WINDOW_MS, 1);

    /** @param publishButtons whether button positions are published for game tests (only the live display does) */
    public PhoneDisplay(boolean publishButtons) { ui = new Ui(publishButtons); }

    /** A fresh start when the phone is opened: no shade, switcher, half-typed PIN or focus left over. */
    public void reset() {
        recentsOpen = shadeOpen = callHidden = false;
        shade.snap(0);
        window = null;
        page = null;
        home = new HomeScreen();
        lock = new LockScreen();
        ui.focus(null);
    }

    /** Whether something on the screen is still gliding into place. */
    public boolean moving() { return ui.moving(); }

    public void blur() { ui.focus(null); }

    /** Whether a text field on the phone has keyboard focus (push-to-talk is ignored while typing). */
    public boolean typing() { return ui.focused() != null && ui.focused().typing(); }

    /** The app on the screen, with nothing over it, or null. */
    private PhoneApp front() { return os.locked() || recentsOpen || shadeOpen || os.calls().active() && !callHidden ? null : os.currentApp(); }

    boolean looksAround() { return front() != null && front().looksAround(); }
    boolean clickedLookingAround() { os.touch(); return front() != null && front().clickedLookingAround(); }

    private static final long HINT_MS = 4000;
    private String hint, hintApp;
    private long hintAt;

    /** A short line over the app on the screen, for a few seconds or until another one is opened; null takes it away. */
    public void hint(String text) { hint = text; hintApp = os.currentId(); hintAt = System.currentTimeMillis(); LiveScreen.markDirty(); }

    private void renderHint(Rect s, int y) {
        if (hint == null) return;
        if (System.currentTimeMillis() - hintAt > HINT_MS || !java.util.Objects.equals(hintApp, os.currentId())) { hint = null; return; }
        ui.stir(); // or it would stay until something else moves
        int w = Math.min(s.w() - 8, ui.font.getWidth(hint) + 14);
        Gfx.round(ui.ctx, s.cx() - w / 2, y, w, 14, 7, 0xC8000000);
        ui.fit(hint, new Rect(s.cx() - w / 2, y, w, 14), 0xFFFFFFFF);
    }

    /** An app fills the whole screen and the phone lies on its side. Whatever comes over it is upright again. */
    public boolean sideways() {
        PhoneApp app = os.currentApp();
        return app != null && app.sideways() && !os.locked() && !recentsOpen && !shadeOpen && !(os.calls().active() && !callHidden);
    }

    /** The phone goes out of the player's sight: it is upright the next time. */
    void leaveSideways() { if (sideways()) os.currentApp().back(); }

    private Rect upright; // the screen's place while what is on it lies on its side; null when nothing has to be turned

    private double[] turned(double x, double y) { return upright == null ? new double[]{x, y} : new double[]{y - upright.y(), upright.right() - x}; }

    /** Where something an app drew is on the screen, however the phone lies. */
    Rect placed(Rect r) { return upright == null ? r : new Rect(upright.right() - r.bottom(), upright.y() + r.x(), r.h(), r.w()); }

    /** On the 3D phone, whose picture turns with it, everything is drawn a quarter turned. The flat phone gives a wide screen. */
    private void renderSideways(DrawContext ctx, Rect screen, int mx, int my) {
        boolean wide = screen.w() > screen.h();
        upright = wide ? null : screen;
        double[] mouse = mx < 0 ? new double[]{-1, -1} : turned(mx, my);
        Rect area = wide ? screen : new Rect(0, 0, screen.h(), screen.w());
        if (!wide) Gfx.quarter(ctx, screen);
        ui.begin(ctx, os.theme(), (int) mouse[0], (int) mouse[1], area);
        shownApp = page = ui.app = os.currentId();
        window = null;
        ctx.fill(area.x(), area.y(), area.right(), area.bottom(), 0xFF000000);
        os.currentApp().render(ui, area);
        renderHint(area, area.y() + 20);
        ui.end();
        Gfx.round(ctx, area.x() + 3, area.cy() - 14, 8, 28, 4, 0xFF000000); // the camera
        Gfx.circle(ctx, area.x() + 7, area.cy() - 8, 2, 0xFF1A2230);
        if (!wide) Gfx.pop(ctx);
    }

    public void render(DrawContext ctx, Rect screen, int mx, int my, View view) {
        Theme t = os.theme();
        boolean live = view == View.LIVE;
        if (live && sideways()) { renderSideways(ctx, screen, mx, my); return; }
        if (live) upright = null;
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

        Gfx.clip(ctx, screen);
        ui.begin(ctx, t, mx, my, screen);
        dev.craftphone.app.Scroll.smooth = !os.settings().reducedMotion;
        String nowOn = locked ? LOCKED : recents ? RECENTS : app == null ? HOME : os.currentId();
        if (page != null && !nowOn.equals(page)) change(page, nowOn);
        page = nowOn;
        float grown = window == null ? 1 : ui.glide(opened, app == null ? 0 : 1, 0.002);
        if (window != null && grown == (app == null ? 0 : 1)) window = null;
        home.flying = window == null ? null : window.app;
        PhoneApp front = window != null && grown < 0.6f ? null : window != null ? os.app(window.app) : app; // whose colours the bars have
        boolean unlocking = locked && live && lock.unlocking(); // the lock screen slides away over what is behind it
        if (!locked || unlocking) {
            ui.inert = unlocking;
            Rect content = new Rect(screen.x(), screen.y() + STATUS_H, screen.w(), screen.h() - STATUS_H - NAV_H);
            Gfx.wallpaper(ctx, screen, t);
            ui.app = window != null ? window.app : os.currentId();
            if (window != null) renderWindow(screen, content, app != null, grown);
            else {
                float in = ui.glide(enter, 1, 0.004);
                Gfx.push(ctx, screen, 0.92f + 0.08f * in); // grows around the middle; clicks already count where things end up
                if (app != null && !recents) Gfx.round(ctx, screen, in < 1 ? (int) CORNER : 0, t.surface());
                renderPage(content, () -> { if (recents) renderRecents(content); else if (app == null) home.render(ui, content); else app.render(ui, content); });
                Gfx.pop(ctx);
                if (in < 1) Gfx.wallpaper(ctx, screen, t, 1 - in);
            }
            ui.setClip(screen);
            renderNavBar(new Rect(screen.x(), screen.bottom() - NAV_H, screen.w(), NAV_H), front, recents);
            float down = live ? ui.glide(shade, shadeOpen ? 1 : 0, 0.004) : 0;
            if (down > 0) {
                Gfx.clip(ctx, content);
                Gfx.push(ctx, 0, (down - 1) * content.h(), 1);
                boolean inert = ui.inert;
                ui.inert |= !shadeOpen; // on its way out it takes no clicks
                ui.setClip(content);
                renderShade(content);
                ui.setClip(screen);
                ui.inert = inert;
                Gfx.pop(ctx);
                ctx.disableScissor();
            }
            ui.inert = false;
        }
        if (locked) lock.render(ui, screen);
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
        renderStatusBar(new Rect(screen.x(), screen.y(), screen.w(), STATUS_H), locked, front, recents, live);
        if (live && !locked) renderHint(screen, screen.y() + STATUS_H + 24);
        ui.end();
        ctx.disableScissor();
        // Camera cut-out over the screen edge.
        Gfx.round(ctx, screen.cx() - 14, screen.y() + 3, 28, 8, 4, 0xFF000000);
        Gfx.circle(ctx, screen.cx() + 8, screen.y() + 7, 2, 0xFF1A2230);
    }

    /** Another page: an app grows out of its icon and shrinks back into it, anything else comes in from a little behind. */
    private void change(String from, String to) {
        Window before = window;
        window = null;
        enter.snap(1);
        if (from.equals(LOCKED) || to.equals(LOCKED)) return;
        String id = to.equals(HOME) ? from : from.equals(HOME) ? to : null;
        Rect icon = id == null || os.app(id) == null ? null : before != null && before.app.equals(id) ? before.icon : home.placeOf(id);
        if (icon == null) { enter.snap(0); return; }
        if (before == null || !before.app.equals(id)) opened.snap(to.equals(HOME) ? 1 : 0);
        window = new Window(id, icon);
    }

    /** Draws a page; it never runs over the bars. */
    private void renderPage(Rect content, Runnable draw) {
        Gfx.clip(ui.ctx, content);
        ui.setClip(content);
        ui.beginPage(content);
        draw.run();
        ui.endClip();
        ui.endPage();
        ui.ctx.disableScissor();
    }

    /** The home screen with an app between its icon (p = 0) and the whole screen (1). */
    private void renderWindow(Rect screen, Rect content, boolean opening, float p) {
        DrawContext ctx = ui.ctx;
        Theme t = os.theme();
        boolean inert = ui.inert;
        ui.inert |= opening;
        Gfx.push(ctx, screen, 1 - 0.07f * p); // the home screen moves back a little
        renderPage(content, () -> home.render(ui, content));
        Gfx.pop(ctx);
        Rect now = opening ? null : home.placeOf(window.app);
        if (now != null) window = new Window(window.app, now);
        ctx.fill(screen.x(), screen.y(), screen.right(), screen.bottom(), Math.round(0x70 * p) << 24);

        Rect icon = window.icon;
        float iw = icon.w() * home.flyingScale, ih = icon.h() * home.flyingScale;
        float x = lerp(p, icon.x() + (icon.w() - iw) / 2, screen.x()), y = lerp(p, icon.y() + (icon.h() - ih) / 2, screen.y());
        float w = lerp(p, iw, screen.w()), h = lerp(p, ih, screen.h()), scale = w / screen.w();
        float corner = lerp(p, Math.min(iw, ih) * 0.24f, CORNER);
        Gfx.round(ctx, x, y, w, h, corner, Theme.alpha(t.surface(), Math.round(255 * Math.min(1, p * 8))));
        int left = (int) Math.floor(x), top = (int) Math.floor(y);
        Gfx.clip(ctx, new Rect(left, top, (int) Math.ceil(x + w) - left, (int) Math.ceil(y + h) - top));
        if (p > CONTENT_FROM) {
            ui.inert = inert || !opening;
            Gfx.push(ctx, x - screen.x() * scale, y - screen.y() * scale, scale);
            renderPage(content, () -> os.app(window.app).render(ui, content));
            Gfx.pop(ctx);
            Gfx.round(ctx, x, y, w, h, corner, Theme.alpha(t.surface(), Math.round(255 * Math.max(0, 1 - (p - CONTENT_FROM) * 2.8f))));
        }
        float size = Math.min(w, h), picture = 1 - Math.max(0, Math.min(1, (p - 0.08f) / 0.27f)); // almost gone when the page appears: hardly one through the other, and no empty box between them
        if (picture > 0 && icon.w() == icon.h()) { // not for the search bar or the clock
            Gfx.push(ctx, x + (w - size) / 2, y + (h - size) / 2, size / ICON);
            Gfx.appIcon(ctx, window.app, 0, 0, ICON, Theme.alpha(0xFFFFFF, Math.round(255 * picture)));
            Gfx.pop(ctx);
        }
        ctx.disableScissor();
        ui.inert = inert;
    }

    private static final float CONTENT_FROM = 0.2f;
    private static final int ICON = 64;

    private static float lerp(float p, float from, float to) { return from + (to - from) * p; }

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
        } else ui.text(PhoneClock.bare(LocalDateTime.now()), r.x() + 12, r.y() + 4, fg);
        BackendClient.State s = os.backend().state();
        int x = r.right() - 12;
        int unread = os.notifications().unreadCount();
        if (unread > 0) {
            String u = String.valueOf(unread);
            int w = ui.font.getWidth(u) + 6;
            Gfx.round(ui.ctx, x - w, r.y() + 3, w, 9, 4, t.accent());
            ui.text(u, x - w + 3, r.y() + 4, Ui.contrastOn(t.accent()));
            x -= w + 4;
        }
        signal(x - BARS_W, r.y() + 3, s, fg);
        if (dev.craftphone.record.RecordingIndicator.showing()) Gfx.circle(ui.ctx, r.x() + 44, r.y() + 7, 3, 0xFFFF3B30); // recording
        if (os.settings().doNotDisturb && r.w() >= 130) ui.right("DND", x - BARS_W - 3, r.y() + 4, fg);
        if (live && !locked && !(cm.active() && !callHidden)) ui.onClick(new Rect(r.x() + 50, r.y(), r.w() - 50, r.h()), () -> { shadeOpen = !shadeOpen; recentsOpen = false; });
    }

    private static final int BARS = 4, BARS_W = 11;

    /** The connection to the phone's server as a phone shows it: full bars, bars that come and go, or faint ones with a red dot. */
    private void signal(int x, int y, BackendClient.State s, int fg) {
        boolean connecting = s == BackendClient.State.CONNECTING;
        int lit = s == BackendClient.State.ONLINE ? BARS : connecting ? 1 + (int) (ui.now / 300 % BARS) : 0;
        for (int i = 0; i < BARS; i++) Gfx.round(ui.ctx, x + i * 2.9f, y + 6.6f - i * 1.6f, 2f, 2.2f + i * 1.6f, 0.7f, Theme.alpha(fg, i < lit ? 0xFF : 0x50));
        if (s == BackendClient.State.OFFLINE) Gfx.round(ui.ctx, x - 0.5f, y, 3.6f, 3.6f, 1.8f, os.theme().danger());
    }

    private void renderNavBar(Rect r, PhoneApp app, boolean recents) {
        Theme t = os.theme();
        boolean onWallpaper = app == null || recents;
        int fg = onWallpaper ? Ui.contrastOn(t.wallpaperBottom()) : t.muted();
        int third = r.w() / 3;
        Rect back = new Rect(r.x(), r.y(), third, r.h()), homeR = new Rect(r.x() + third, r.y(), third, r.h()),
                rec = new Rect(r.x() + 2 * third, r.y(), r.w() - 2 * third, r.h());
        Gfx.push(ui.ctx, back, 1 - 0.25f * ui.press("nav:back"));
        Gfx.symbol(ui.ctx, "<", back.cx(), r.y() + 8, 12, Theme.mix(fg, t.accent(), ui.hover("nav:back", back)));
        Gfx.pop(ui.ctx);
        Gfx.push(ui.ctx, homeR, 1 - 0.2f * ui.press("nav:home"));
        Gfx.round(ui.ctx, homeR.cx() - 16, r.y() + 7, 32, 3, 1, Theme.mix(fg, t.accent(), ui.hover("nav:home", homeR)));
        Gfx.pop(ui.ctx);
        Rect box = new Rect(rec.cx() - 4, r.y() + 4, 8, 8);
        Gfx.push(ui.ctx, box, 1 - 0.25f * ui.press("nav:recents"));
        Gfx.round(ui.ctx, box, 2, Theme.mix(fg, t.accent(), ui.hover("nav:recents", rec)));
        Gfx.round(ui.ctx, box.inset(1), 1, onWallpaper ? t.wallpaperBottom() : t.surface());
        Gfx.pop(ui.ctx);
        ui.onClick(back, "nav:back", () -> back(null));
        ui.onClick(homeR, "nav:home", this::goHome);
        ui.onClick(rec, "nav:recents", () -> { recentsOpen = !recentsOpen; shadeOpen = false; });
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
            String key = "recent:" + id;
            Gfx.push(ui.ctx, 0, ui.ease(key + "~y", y) - y, 1); // closes up when one is closed
            Gfx.push(ui.ctx, card, 1 - 0.04f * ui.press(key));
            Gfx.round(ui.ctx, card, 7, Theme.mix(t.card(), t.surfaceHover(), ui.hover(key, card)));
            HomeScreen.icon(ui, info, card.x() + 4, card.y() + 4, 20);
            ui.text(info.name(), card.x() + 30, card.y() + 10, t.text());
            Rect x = new Rect(card.right() - 20, card.y() + 6, 16, 16);
            Gfx.pop(ui.ctx);
            ui.onClick(card, key, () -> { os.open(id); recentsOpen = false; });
            ui.button(x, "x", () -> os.closeApp(id));
            Gfx.pop(ui.ctx);
            y += 32;
        }
    }

    private void renderShade(Rect area) {
        Theme t = os.theme();
        Gfx.round(ui.ctx, area, 10, Theme.alpha(t.surface(), 0xF4));
        Rect inner = area.inset(8);
        int half = (inner.w() - 4) / 2;
        boolean narrow = half < 56; // no room for a name beside its switch: one below the other
        ui.toggle(new Rect(inner.x(), inner.y(), narrow ? inner.w() : half, 18), "DND", os.settings().doNotDisturb,
                () -> { os.settings().doNotDisturb = !os.settings().doNotDisturb; os.saveSettings(); });
        ui.toggle(narrow ? new Rect(inner.x(), inner.y() + 22, inner.w(), 18) : new Rect(inner.x() + half + 4, inner.y(), half, 18), "Sound", os.settings().notificationSound,
                () -> { os.settings().notificationSound = !os.settings().notificationSound; os.saveSettings(); });
        int y = inner.y() + (narrow ? 48 : 26);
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
            double[] p = turned(x, y);
            return ui.click(p[0], p[1]);
        } finally {
            ui.rightClick = false;
            this.close = null;
        }
    }

    public boolean drag(double x, double y) { os.touch(); double[] p = turned(x, y); return ui.drag(p[0], p[1]); }

    /** Mouse released: ends whatever the press captured (a text selection, a dragged icon). */
    public void release(double x, double y) { double[] p = turned(x, y); ui.release(p[0], p[1]); }

    public void scroll(double x, double y, double amount) {
        os.touch();
        if (os.locked() || recentsOpen || shadeOpen) return;
        PhoneApp app = os.currentApp();
        double[] p = turned(x, y);
        if (app != null) app.mouseScrolled(p[0], p[1], amount);
        else home.scroll(amount);
    }

    public boolean keyPressed(KeyInput input, Runnable close) {
        os.touch();
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (sideways()) back(close);
            else if (ui.focused() != null) ui.focus(null);
            else if (os.locked()) close.run();
            else back(close);
            return true;
        }
        if (os.calls().state() == CallManager.State.INCOMING && !callHidden) {
            if (input.key() == GLFW.GLFW_KEY_ENTER) { os.calls().accept(); return true; }
        }
        if (os.locked()) return Walking.active() && MinecraftClient.getInstance().options.jumpKey.matchesKey(input) || lock.keyPressed(input) || closeOnToggle(input, close);
        Ui.Focusable in = ui.focused();
        if (in != null && !in.typing()) { // a web page in which nothing is being written: walking and the phone's own keys come first
            if (Walking.moves(input)) return true;
            if (isToggle(input) && Walking.active()) return closeOnToggle(input, close);
        }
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
        if (isToggle(input)) close.run();
        return true;
    }

    private static boolean isToggle(KeyInput input) {
        var ctl = dev.craftphone.hold.HeldPhoneController.get();
        return CraftPhoneClient.toggleKey().matchesKey(input) || ctl.closeKey().matchesKey(input) || ctl.mouseModeKey().matchesKey(input);
    }

    public boolean charTyped(CharInput input) {
        os.touch();
        if (os.locked()) return lock.charTyped(input);
        Ui.Focusable in = ui.focused();
        if (in != null) return !in.typing() && Walking.active() || in.charTyped(input);
        PhoneApp app = os.currentApp();
        if (app == null && !recentsOpen) return Walking.active() || home.charTyped(input, ui); // in a world, letters walk
        String typed = input.asString();
        if (app != null && typed.length() == 1) app.charTyped(typed.charAt(0));
        return true;
    }
}
