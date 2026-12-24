package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextArea;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Local notes, saved to config/craftphone/data/notes.json. Works offline. Edits autosave 1.5 s after typing stops;
 * in between, a draft (data/notes-draft.json) is written within a few hundred ms so a crash or a closed game loses
 * nothing: the next time Notes opens it offers to restore it.
 */
public final class NotesApp extends PhoneApp {
    public static final class Note { public String id; public String text = ""; public long updated; }
    public static final class Data { public List<Note> notes = new ArrayList<>(); }
    /** Unsaved edits of one note. */
    public static final class Draft { public String noteId; public String text; public long savedAt; }

    static final long AUTOSAVE_MS = 1500, DRAFT_MS = 300;

    private static JsonStore<Data> store;
    private static JsonStore<Draft> drafts;
    public static JsonStore<Data> store() {
        if (store == null) store = PhoneOS.get().store("notes", Data.class, Data::new);
        return store;
    }
    public static JsonStore<Draft> drafts() {
        if (drafts == null) drafts = PhoneOS.get().store("notes-draft", Draft.class, Draft::new);
        return drafts;
    }

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm").withZone(ZoneId.systemDefault());
    private final Scroll scroll = new Scroll();
    private final TextArea editor = new TextArea(100_000).placeholder("Start typing...");
    private final TextInput filter = new TextInput(60, false).placeholder("Search notes");
    private Note editing;
    private boolean dirty, draftPending, focusEditor;
    private long lastChange, lastDraft;
    private Draft recovered; // offered after a crash or quit with unsaved edits

    public NotesApp() {
        editor.onChange(() -> { dirty = true; draftPending = true; lastChange = System.currentTimeMillis(); }).onSave(this::persist);
    }

    public TextArea editor() { return editor; }
    public Note editing() { return editing; }

    @Override public void onOpen() {
        Draft d = drafts().get();
        if (editing == null && d.noteId != null && d.text != null) {
            Note n = find(d.noteId);
            if (n == null || !n.text.equals(d.text)) recovered = d; else clearDraft();
        }
    }

    private static Note find(String id) {
        for (Note n : store().get().notes) if (n.id.equals(id)) return n;
        return null;
    }

    @Override public void render(Ui ui, Rect a) {
        if (editing != null) { renderEditor(ui, a); return; }
        if (recovered != null) { renderRecovery(ui, a); return; }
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
        Rect box = new Rect(body.x() + 6, body.y(), body.w() - 12, body.h() - 16);
        editor.render(ui, box);
        if (focusEditor || ui.focused() == null && editor.isEmpty()) { ui.focus(editor); focusEditor = false; }
        long now = System.currentTimeMillis();
        String status = dirty ? "Editing..." : "Saved";
        ui.fit(status + "  " + editor.get().length() + " chars", box.x() + 2, box.bottom() + 4, box.w(), ui.theme.muted());
        if (draftPending && now - lastDraft > DRAFT_MS) writeDraft();
        if (dirty && now - lastChange > AUTOSAVE_MS) persist();
    }

    private void renderRecovery(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Notes", null, null, null);
        int x = body.x() + 8, w = body.w() - 16, y = body.y() + 4;
        ui.text("Unsaved changes found", x, y, ui.theme.text()); y += 13;
        y += ui.wrapped("Notes closed before your last edits were saved (" + WHEN.format(Instant.ofEpochMilli(recovered.savedAt)) + ").", x, y, w, ui.theme.muted()) + 4;
        String preview = recovered.text.strip().replace('\n', ' ');
        y += ui.wrapped("\"" + ui.trim(preview, w * 2) + "\"", x, y, w, ui.theme.text()) + 6;
        ui.button(new Rect(x, y, w, 16), "Restore", true, this::restoreDraft); y += 19;
        ui.button(new Rect(x, y, w, 16), "Discard", () -> { recovered = null; clearDraft(); });
    }

    private void restoreDraft() {
        Draft d = recovered;
        recovered = null;
        Note n = find(d.noteId);
        if (n == null) { n = new Note(); n.id = d.noteId; store().get().notes.add(n); }
        open(n);
        editor.set(d.text);
        dirty = true;
        lastChange = System.currentTimeMillis();
        persist();
    }

    private void writeDraft() {
        if (editing == null) return;
        Draft d = drafts().get();
        d.noteId = editing.id;
        d.text = editor.get();
        d.savedAt = System.currentTimeMillis();
        drafts().save();
        draftPending = false;
        lastDraft = d.savedAt;
    }

    private static void clearDraft() {
        Draft d = drafts().get();
        if (d.noteId == null) return;
        d.noteId = null;
        d.text = null;
        drafts().save();
    }

    private void newNote() {
        Note n = new Note();
        n.id = UUID.randomUUID().toString();
        n.updated = System.currentTimeMillis();
        store().get().notes.add(n);
        open(n);
    }

    private void open(Note n) { editing = n; editor.set(n.text); dirty = draftPending = false; focusEditor = true; }

    /** Saves the note now (autosave, Ctrl+S, leaving the editor) and drops the draft it supersedes. */
    public void persist() {
        if (editing == null) return;
        editing.text = editor.get();
        editing.updated = System.currentTimeMillis();
        store().save();
        dirty = draftPending = false;
        clearDraft();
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
    @Override public void onClose() {
        if (editing != null) closeEditor();
        store().saveNow(); // the game may be quitting: don't leave the last save to the background thread
    }

    /** A draft offered for recovery, if any (tests). */
    public Draft recoveredDraft() { return recovered; }
    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (editing != null) editor.scroll(amount); else scroll.scroll(amount);
        return true;
    }

    @Override public void openTarget(String target) {
        Note n = find(target);
        if (n != null) { recovered = null; open(n); }
    }
}
