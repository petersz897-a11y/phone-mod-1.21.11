package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Local notes, saved to config/craftphone/data/notes.json. Works offline. */
public final class NotesApp extends PhoneApp {
    public static final class Note { public String id; public String text = ""; public long updated; }
    public static final class Data { public List<Note> notes = new ArrayList<>(); }

    private static JsonStore<Data> store;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("notes", Data.class, Data::new);
        return store;
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault());
    private final Scroll scroll = new Scroll();
    private final TextInput editor = new TextInput(20_000, true).placeholder("Start typing...");
    private final TextInput filter = new TextInput(60, false).placeholder("Search notes");
    private Note editing;
    private boolean dirty;
    private long lastSave;

    public NotesApp() { editor.onChange(() -> dirty = true); }

    @Override public void render(Ui ui, Rect a) {
        if (editing != null) { renderEditor(ui, a); return; }
        Rect body = AppHeader.draw(ui, a, "Notes", null, "+ New", this::newNote);
        ui.input(new Rect(body.x() + 8, body.y(), body.w() - 16, 16), filter);
        Rect list = new Rect(body.x(), body.y() + 20, body.w(), body.h() - 20);
        List<Note> notes = new ArrayList<>(store().get().notes);
        notes.sort((x, y) -> Long.compare(y.updated, x.updated));
        String q = filter.get().toLowerCase();
        notes.removeIf(n -> !q.isEmpty() && !n.text.toLowerCase().contains(q));
        if (notes.isEmpty()) { AppHeader.empty(ui, list, q.isEmpty() ? "No notes yet" : "No matches", q.isEmpty() ? "Tap + New to write one." : null); return; }
        ui.setClip(list);
        int y = list.y() + 2 - scroll.offset();
        for (Note n : notes) {
            Rect r = new Rect(list.x() + 8, y, list.w() - 16, 28);
            if (r.bottom() > list.y() && r.y() < list.bottom()) ui.row(r, title(n), preview(n), WHEN.format(Instant.ofEpochMilli(n.updated)), () -> open(n));
            y += 31;
        }
        scroll.measure(notes.size() * 31 + 4, list.h());
        ui.setClip(a);
    }

    private void renderEditor(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, title(editing), this::closeEditor, "Delete", () -> {
            store().get().notes.removeIf(n -> n.id.equals(editing.id));
            store().save();
            editing = null;
            dirty = false;
        });
        ui.input(new Rect(body.x() + 6, body.y(), body.w() - 12, body.h() - 6), editor);
        if (ui.focused() == null && editor.isEmpty()) ui.focus(editor);
        if (dirty && System.currentTimeMillis() - lastSave > 1500) persist();
    }

    private void newNote() {
        Note n = new Note();
        n.id = UUID.randomUUID().toString();
        n.updated = System.currentTimeMillis();
        store().get().notes.add(n);
        open(n);
    }

    private void open(Note n) { editing = n; editor.set(n.text); dirty = false; }

    private void persist() {
        if (editing == null) return;
        editing.text = editor.get();
        editing.updated = System.currentTimeMillis();
        store().save();
        dirty = false;
        lastSave = System.currentTimeMillis();
    }

    private void closeEditor() {
        if (dirty) persist();
        if (editing != null && editing.text.isBlank()) { store().get().notes.removeIf(n -> n.id.equals(editing.id)); store().save(); }
        editing = null;
    }

    static String title(Note n) {
        String t = n.text.strip();
        int nl = t.indexOf('\n');
        t = nl >= 0 ? t.substring(0, nl) : t;
        return t.isEmpty() ? "New note" : t;
    }

    private static String preview(Note n) {
        String t = n.text.strip();
        int nl = t.indexOf('\n');
        return nl >= 0 ? t.substring(nl + 1).replace('\n', ' ').strip() : "";
    }

    @Override public boolean back() { if (editing != null) { closeEditor(); return true; } return false; }
    @Override public void onClose() { if (editing != null) closeEditor(); }
    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }

    @Override public void openTarget(String target) {
        for (Note n : store().get().notes) if (n.id.equals(target)) { open(n); return; }
    }
}
