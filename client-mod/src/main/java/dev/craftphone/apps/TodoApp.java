package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class TodoApp extends PhoneApp {
    public static final class Item { public String id; public String text; public boolean done; public long created; }
    public static final class Data { public List<Item> items = new ArrayList<>(); }

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("todo", Data.class, Data::new);
        return store;
    }

    private final Scroll scroll = new Scroll();
    private final TextInput input = new TextInput(200, false).placeholder("Add a task and press Enter").onSubmit(this::add);

    private void add(String text) {
        if (text.isBlank()) return;
        Item i = new Item();
        i.id = UUID.randomUUID().toString();
        i.text = text.strip();
        i.created = System.currentTimeMillis();
        store().get().items.add(0, i);
        store().save();
        input.clear();
    }

    @Override public void render(Ui ui, Rect a) {
        List<Item> items = store().get().items;
        long done = items.stream().filter(i -> i.done).count();
        Rect body = AppHeader.draw(ui, a, "To-do", null, done > 0 ? "Clear done" : null, () -> {
            items.removeIf(i -> i.done);
            store().save();
        });
        Rect in = new Rect(body.x() + 8, body.y(), body.w() - 16, 16);
        ui.input(in, input);
        Rect list = new Rect(body.x(), in.bottom() + 6, body.w(), body.bottom() - in.bottom() - 6);
        if (items.isEmpty()) { AppHeader.empty(ui, list, "Nothing to do", "Type a task above."); return; }
        ui.scrollClip(list, scroll);
        int y = list.y() - scroll.offset();
        for (Item i : new ArrayList<>(items)) {
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 20);
            Gfx.round(ui.ctx, r, 5, ui.hovered(r) ? ui.theme.surfaceHover() : ui.theme.card());
            Rect box = new Rect(r.x() + 5, r.y() + 5, 10, 10);
            Gfx.round(ui.ctx, box, 3, i.done ? ui.theme.accent() : ui.theme.muted());
            if (!i.done) Gfx.round(ui.ctx, box.inset(1), 2, ui.theme.card());
            ui.fit(i.text, r.x() + 20, r.y() + 6, r.w() - 40, i.done ? ui.theme.muted() : ui.theme.text());
            if (i.done) ui.ctx.fill(r.x() + 20, r.y() + 10, r.x() + 20 + Math.min(r.w() - 40, ui.font.getWidth(i.text)), r.y() + 11, ui.theme.muted());
            Rect del = new Rect(r.right() - 16, r.y() + 3, 13, 14);
            ui.onClick(r, () -> { i.done = !i.done; store().save(); });
            ui.button(del, "x", () -> { items.remove(i); store().save(); });
            y += 23;
        }
        scroll.measure(items.size() * 23, list.h());
        ui.setClip(a);
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
