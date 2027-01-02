package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Local calendar: month grid and events per day. */
public final class CalendarApp extends PhoneApp {
    public static final class Event { public String id; public String date; public String title; }
    public static final class Data { public List<Event> events = new ArrayList<>(); }

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("calendar", Data.class, Data::new);
        return store;
    }

    private YearMonth month = YearMonth.now();
    private LocalDate selected = LocalDate.now();
    private final TextInput input = new TextInput(120, false).placeholder("New event, e.g. 18:00 Build night").onSubmit(this::add);

    private void add(String text) {
        if (text.isBlank()) return;
        Event e = new Event();
        e.id = UUID.randomUUID().toString();
        e.date = selected.toString();
        e.title = text.strip();
        store().get().events.add(e);
        store().save();
        input.clear();
    }

    @Override public void render(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)), null, "Today", () -> {
            month = YearMonth.now();
            selected = LocalDate.now();
        });
        Rect prev = new Rect(body.x() + 8, body.y(), 16, 12), next = new Rect(body.right() - 24, body.y(), 16, 12);
        ui.button(prev, "<", () -> month = month.minusMonths(1));
        ui.button(next, ">", () -> month = month.plusMonths(1));
        String[] dn = {"M", "T", "W", "T", "F", "S", "S"};
        int cw = (body.w() - 16) / 7, ch = 14;
        int top = body.y() + 16;
        for (int i = 0; i < 7; i++) ui.scaledCentered(dn[i], body.x() + 8 + i * cw + cw / 2, top, 0.85f, ui.theme.muted());
        int first = month.atDay(1).getDayOfWeek().getValue() - 1;
        List<Event> events = store().get().events;
        for (int d = 1; d <= month.lengthOfMonth(); d++) {
            int slot = first + d - 1;
            LocalDate date = month.atDay(d);
            Rect r = new Rect(body.x() + 8 + (slot % 7) * cw, top + 11 + (slot / 7) * ch, cw - 1, ch - 1);
            boolean sel = date.equals(selected), today = date.equals(LocalDate.now());
            Rect spot = new Rect(r.cx() - ch / 2, r.y(), ch, r.h());
            if (sel) Gfx.round(ui.ctx, spot, ch / 2, ui.theme.accent());
            else if (ui.hovered(r)) Gfx.round(ui.ctx, spot, ch / 2, ui.theme.surfaceHover());
            ui.scaledCentered(String.valueOf(d), r.cx(), r.y() + 3, 0.85f, sel ? Ui.contrastOn(ui.theme.accent()) : today ? ui.theme.accent() : ui.theme.text());
            String ds = date.toString();
            if (events.stream().anyMatch(e -> e.date.equals(ds))) Gfx.circle(ui.ctx, r.cx(), r.bottom() - 1, 1, sel ? 0xFFFFFFFF : ui.theme.accent());
            ui.onClick(r, () -> selected = date);
        }
        int y = top + 11 + 6 * ch + 4;
        ui.text(selected.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH)), body.x() + 10, y, ui.theme.text());
        y += 12;
        ui.input(new Rect(body.x() + 8, y, body.w() - 16, 15), input);
        y += 19;
        String ds = selected.toString();
        for (Event e : new ArrayList<>(events)) {
            if (!e.date.equals(ds) || y + 16 > body.bottom()) continue;
            Rect r = new Rect(body.x() + 8, y, body.w() - 16, 15);
            ui.row(r, e.title, null, null, null);
            ui.button(new Rect(r.right() - 14, r.y() + 1, 13, 13), "x", () -> { events.remove(e); store().save(); });
            y += 17;
        }
    }
}
