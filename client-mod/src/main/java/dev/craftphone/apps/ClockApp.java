package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Clock, world clock, stopwatch and timer. The timer keeps running and notifies with the phone closed. */
public final class ClockApp extends PhoneApp {
    private static final String[] ZONES = {"UTC", "Europe/London", "America/New_York", "America/Los_Angeles", "Asia/Tokyo", "Australia/Sydney"};

    // Static so they survive the app being closed from the switcher.
    private static long swStart, swAccum;
    private static boolean swRunning;
    private static final List<Long> laps = new ArrayList<>();
    private static long timerEnd, timerRemaining = 5 * 60_000L, timerSet = 5 * 60_000L;
    private static boolean timerRunning;

    private int tab;

    /** Called every client tick (also while the phone is closed). */
    public static void tickTimers() {
        if (timerRunning && System.currentTimeMillis() >= timerEnd) {
            timerRunning = false;
            timerRemaining = timerSet;
            PhoneOS.get().notify("clock", "Timer finished", fmt(timerSet) + " is up", null);
        }
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Clock", null, null, null);
        String[] tabs = {"Clock", "Stopwatch", "Timer"};
        int tw = (body.w() - 16) / 3;
        for (int i = 0; i < 3; i++) {
            Rect r = new Rect(body.x() + 8 + i * tw, body.y(), tw - 2, 14);
            int idx = i;
            if (tab == i) Gfx.round(ui.ctx, r, 7, ui.theme.accent());
            ui.fit(tabs[i], r, tab == i ? Ui.contrastOn(ui.theme.accent()) : ui.theme.muted());
            ui.onClick(r, () -> tab = idx);
        }
        Rect c = new Rect(body.x(), body.y() + 20, body.w(), body.h() - 20);
        switch (tab) {
            case 0 -> clock(ui, c);
            case 1 -> stopwatch(ui, c);
            default -> timer(ui, c);
        }
    }

    private void clock(Ui ui, Rect c) {
        ZonedDateTime now = ZonedDateTime.now();
        String time = PhoneClock.format("HH:mm:ss", now);
        ui.scaledCentered(time, c.cx(), c.y() + 6, Math.min(2.2f, (c.w() - 16f) / ui.font.getWidth(time)), ui.theme.text());
        ui.centered(now.getZone().getId(), c.cx(), c.y() + 28, ui.theme.muted());
        int y = c.y() + 44;
        for (String z : ZONES) {
            if (y + 20 > c.bottom()) break;
            ZonedDateTime t = ZonedDateTime.now(ZoneId.of(z));
            long diffH = (t.getOffset().getTotalSeconds() - now.getOffset().getTotalSeconds()) / 3600;
            Rect r = new Rect(c.x() + 8, y, c.w() - 16, 18);
            String city = z.substring(z.indexOf('/') + 1).replace('_', ' '), there = PhoneClock.time(t), both = there + "  " + (diffH >= 0 ? "+" : "") + diffH + "h";
            ui.row(r, city, null, ui.font.getWidth(city) + ui.font.getWidth(both) + 20 <= r.w() ? both : there, null); // the city matters more than the difference
            y += 21;
        }
    }

    private void stopwatch(Ui ui, Rect c) {
        long elapsed = swAccum + (swRunning ? System.currentTimeMillis() - swStart : 0);
        ui.scaledCentered(fmtMs(elapsed), c.cx(), c.y() + 10, 2.2f, ui.theme.text());
        int bw = (c.w() - 24) / 2;
        Rect left = new Rect(c.x() + 8, c.y() + 40, bw, 18), right = new Rect(left.right() + 8, left.y(), bw, 18);
        ui.button(left, swRunning ? "Lap" : "Reset", () -> {
            if (swRunning) laps.add(0, elapsed);
            else { swAccum = 0; laps.clear(); }
        });
        ui.button(right, swRunning ? "Stop" : "Start", true, () -> {
            if (swRunning) { swAccum += System.currentTimeMillis() - swStart; swRunning = false; }
            else { swStart = System.currentTimeMillis(); swRunning = true; }
        });
        int y = left.bottom() + 8;
        for (int i = 0; i < laps.size() && y + 16 < c.bottom(); i++, y += 16) {
            ui.muted("Lap " + (laps.size() - i), c.x() + 14, y);
            ui.right(fmtMs(laps.get(i)), c.right() - 14, y, ui.theme.text());
        }
    }

    private void timer(Ui ui, Rect c) {
        long left = timerRunning ? Math.max(0, timerEnd - System.currentTimeMillis()) : timerRemaining;
        ui.scaledCentered(fmt(left), c.cx(), c.y() + 10, 2.4f, ui.theme.text());
        float p = timerSet == 0 ? 0 : 1f - left / (float) timerSet;
        Rect bar = new Rect(c.x() + 16, c.y() + 36, c.w() - 32, 3);
        ui.ctx.fill(bar.x(), bar.y(), bar.right(), bar.bottom(), Theme.alpha(ui.theme.muted(), 0x60));
        ui.ctx.fill(bar.x(), bar.y(), bar.x() + Math.round(bar.w() * p), bar.bottom(), ui.theme.accent());
        if (!timerRunning) {
            int[] steps = {-60, -10, -1, 1, 10, 60};
            String[] labels = {"-1h", "-10m", "-1m", "+1m", "+10m", "+1h"};
            int bw = (c.w() - 16 - 5 * 3) / 6;
            for (int i = 0; i < 6; i++) {
                int d = steps[i];
                ui.button(new Rect(c.x() + 8 + i * (bw + 3), c.y() + 46, bw, 16), labels[i], () -> {
                    timerSet = Math.max(60_000L, Math.min(24 * 3600_000L, timerSet + d * 60_000L));
                    timerRemaining = timerSet;
                });
            }
        }
        int bw = (c.w() - 24) / 2;
        Rect l = new Rect(c.x() + 8, c.y() + 70, bw, 18), r = new Rect(l.right() + 8, l.y(), bw, 18);
        ui.button(l, "Reset", () -> { timerRunning = false; timerRemaining = timerSet; });
        ui.button(r, timerRunning ? "Pause" : "Start", true, () -> {
            if (timerRunning) { timerRemaining = Math.max(0, timerEnd - System.currentTimeMillis()); timerRunning = false; }
            else { timerEnd = System.currentTimeMillis() + timerRemaining; timerRunning = true; }
        });
        ui.wrapped("The timer keeps running with the phone closed and sends a notification when it ends.", c.x() + 10, r.bottom() + 10, c.w() - 20, ui.theme.muted());
    }

    static String fmt(long ms) {
        long s = (ms + 999) / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60) : String.format("%02d:%02d", s / 60, s % 60);
    }

    static String fmtMs(long ms) { return String.format("%02d:%02d.%02d", ms / 60000, (ms / 1000) % 60, (ms / 10) % 100); }
}
