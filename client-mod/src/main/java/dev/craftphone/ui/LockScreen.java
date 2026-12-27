package dev.craftphone.ui;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Lock screen with clock, notification previews and an optional PIN pad. */
final class LockScreen {
    private static final int MAX_ATTEMPTS_BEFORE_DELAY = 5;
    private final PhoneOS os = PhoneOS.get();
    private final StringBuilder pin = new StringBuilder();
    private long errorAt, unlockingAt, lockedOutUntil;
    private int failures;

    void render(Ui ui, Rect s) {
        Theme t = ui.theme;
        float slide = 0;
        if (unlockingAt > 0) {
            float p = Math.min(1f, (System.currentTimeMillis() - unlockingAt) / 220f);
            if (p >= 1f || os.settings().reducedMotion) { unlockingAt = 0; os.unlock(pin.toString()); pin.setLength(0); return; }
            slide = p * p * s.h();
        }
        var m = ui.ctx.getMatrices();
        m.pushMatrix();
        m.translate(0, -slide);
        Gfx.vGradient(ui.ctx, s, t.wallpaperTop(), t.wallpaperBottom());
        int fg = Ui.contrastOn(t.wallpaperTop());
        LocalDateTime now = LocalDateTime.now();
        String time = PhoneClock.time(now);
        ui.scaledCentered(time, s.cx(), s.y() + 28, Math.min(3.4f, (s.w() - 20f) / ui.font.getWidth(time)), fg);
        String date = now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH));
        if (ui.font.getWidth(date) > s.w() - 12) date = now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH));
        ui.centered(date, s.cx(), s.y() + 62, Theme.alpha(fg, 0xC0));

        int y = s.y() + 80;
        List<Notification> list = os.notifications().all();
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            Notification n = list.get(i);
            AppInfo app = AppRegistry.byId(n.appId());
            Rect card = new Rect(s.x() + 8, y, s.w() - 16, 26);
            Gfx.round(ui.ctx, card, 7, Theme.alpha(t.surface(), 0xC8));
            boolean hide = os.settings().privatePreviews || os.hasPin();
            ui.text(ui.trim(app == null ? n.title() : app.name() + (hide ? "" : ": " + n.title()), card.w() - 30), card.x() + 7, card.y() + 4, t.text());
            ui.text(ui.trim(hide ? "Unlock to view" : dev.craftphone.record.RecordingRegions.message(n.body()), card.w() - 14), card.x() + 7, card.y() + 14, t.muted());
            ui.right(PhoneScreen.ago(n.time()), card.right() - 6, card.y() + 4, t.muted());
            y += 29;
        }

        if (os.hasPin()) renderPad(ui, s, fg);
        else {
            Rect hint = new Rect(s.x() + 20, s.bottom() - 34, s.w() - 40, 18);
            Gfx.round(ui.ctx, hint, 9, Theme.alpha(t.surface(), ui.hovered(hint) ? 0xE0 : 0x90));
            ui.centered("Click to unlock", hint.cx(), hint.y() + 5, t.text());
            ui.onClick(s, this::beginUnlock);
        }
        m.popMatrix();
    }

    private void renderPad(Ui ui, Rect s, int fg) {
        Theme t = ui.theme;
        long now = System.currentTimeMillis();
        int key = Math.min(26, (s.w() - 40) / 3);
        int padW = key * 3 + 12, padX = s.cx() - padW / 2, padY = s.bottom() - key * 4 - 22;
        boolean shake = now - errorAt < 300;
        int dx = shake ? (int) (Math.sin(now / 25.0) * 4) : 0;
        String label = lockedOutUntil > now ? "Try again in " + ((lockedOutUntil - now) / 1000 + 1) + "s" : shake ? "Wrong PIN" : "Enter PIN";
        ui.centered(label, s.cx(), padY - 22, shake ? t.danger() : fg);
        for (int i = 0; i < Math.max(4, pin.length()); i++) {
            int cx = s.cx() - (Math.max(4, pin.length()) * 10) / 2 + i * 10 + 5 + dx;
            Gfx.circle(ui.ctx, cx, padY - 9, 3, i < pin.length() ? fg : Theme.alpha(fg, 0x50));
        }
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "<", "0", "OK"};
        for (int i = 0; i < 12; i++) {
            Rect r = new Rect(padX + (i % 3) * (key + 6), padY + (i / 3) * (key + 4), key, key);
            Gfx.round(ui.ctx, r, key / 2, Theme.alpha(t.surface(), ui.hovered(r) ? 0xF0 : 0xA0));
            ui.centered(keys[i], r.cx(), r.cy() - 4, t.text());
            String k = keys[i];
            ui.onClick(r, () -> press(k));
        }
    }

    private void press(String k) {
        if (System.currentTimeMillis() < lockedOutUntil) return;
        switch (k) {
            case "<" -> { if (!pin.isEmpty()) pin.setLength(pin.length() - 1); }
            case "OK" -> submit();
            default -> { if (pin.length() < 8) pin.append(k); }
        }
    }

    private void submit() {
        if (pin.length() < 4) { errorAt = System.currentTimeMillis(); return; }
        // Check now; the actual unlock happens after the slide-up animation.
        if (dev.craftphone.os.PinHasher.matches(pin.toString(), os.settings().pinSalt, os.settings().pinHash)) {
            failures = 0;
            beginUnlock();
        } else {
            failures++;
            errorAt = System.currentTimeMillis();
            pin.setLength(0);
            if (failures >= MAX_ATTEMPTS_BEFORE_DELAY) lockedOutUntil = errorAt + 30_000L * (failures - MAX_ATTEMPTS_BEFORE_DELAY + 1);
        }
    }

    private void beginUnlock() { if (unlockingAt == 0) unlockingAt = System.currentTimeMillis(); }

    boolean keyPressed(KeyInput input) {
        int k = input.key();
        if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER || k == GLFW.GLFW_KEY_SPACE) {
            if (os.hasPin()) submit(); else beginUnlock();
            return true;
        }
        if (k == GLFW.GLFW_KEY_BACKSPACE) { press("<"); return true; }
        return false;
    }

    boolean charTyped(CharInput input) {
        String s = input.asString();
        if (os.hasPin() && s.length() == 1 && Character.isDigit(s.charAt(0))) press(s);
        return true;
    }
}
