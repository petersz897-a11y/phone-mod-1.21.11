package dev.craftphone.gametest;

import com.google.gson.JsonParser;
import dev.craftphone.apps.NotesApp;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.TextArea;
import dev.craftphone.ui.TextEditor;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The Notes editor driven like a person would: real keyboard and mouse (click to place the caret, drag to select),
 * clipboard shortcuts, word and document navigation, emoji, undo, save, reopen, and draft recovery.
 * Restores the system clipboard afterwards.
 */
final class NotesEditorCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    NotesEditorCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
    }

    private NotesApp app() { return (NotesApp) PhoneOS.get().currentApp(); }
    private String text() { return ctx.computeOnClient(c -> app().editor().get()); }
    private TextEditor ed() { return app().editor().editor(); }

    /** Screen pixel position of a text offset (middle of its line). */
    private double[] point(int offset) {
        return ctx.computeOnClient(c -> {
            TextArea a = app().editor();
            TextEditor e = a.editor();
            int line = e.lineOf(offset);
            double s = c.getWindow().getScaleFactor();
            int x = a.area().x() + 5 + e.xOf(offset);
            int y = a.area().y() + 5 + (line - a.scrollLine()) * 10 + 4;
            return new double[]{(x + 0.3) * s, (y + 0.5) * s};
        });
    }

    private void ctrl(int key) {
        ctx.getInput().holdControl();
        ctx.getInput().pressKey(key);
        ctx.getInput().releaseControl();
        ctx.waitTick();
    }

    private void key(int key) { ctx.getInput().pressKey(key); ctx.waitTick(); }

    void run() {
        String savedClipboard = ctx.computeOnClient(c -> c.keyboard.getClipboard());
        try { runChecked(); }
        finally { ctx.runOnClient(c -> c.keyboard.setClipboard(savedClipboard == null ? "" : savedClipboard)); }
    }

    private void runChecked() {
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); PhoneOS.get().open("notes"); });
        ctx.waitTicks(3);
        check.accept(TwoClients.click(ctx, "+ New"), "Notes: '+ New' button clicked with the mouse");
        ctx.waitTicks(2);
        String p1 = "The first paragraph has two sentences. This one gets moved.";
        String p2 = "Second paragraph is here.";
        String p3 = "Third paragraph ends the note.";
        ctx.getInput().typeChars(p1);
        key(GLFW.GLFW_KEY_ENTER);
        ctx.getInput().typeChars(p2);
        key(GLFW.GLFW_KEY_ENTER);
        ctx.getInput().typeChars(p3);
        ctx.waitTicks(2);
        check.accept(text().equals(p1 + "\n" + p2 + "\n" + p3), "typed three paragraphs with Enter between them");
        check.accept(ctx.computeOnClient(c -> ed().lines().size() > 3), "long paragraphs soft-wrap (" + ctx.computeOnClient(c -> ed().lines().size()) + " visual lines)");
        ctx.takeScreenshot("craftphone-30-notes-typed");

        // Click into the middle of the second paragraph and insert a word there.
        int afterSecond = p1.length() + 1 + "Second ".length();
        double[] at = point(afterSecond);
        ctx.getInput().setCursorPos(at[0], at[1]);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        int caret = ctx.computeOnClient(c -> ed().caret());
        check.accept(caret == afterSecond, "mouse click placed the caret in the middle (" + caret + ", expected " + afterSecond + ")");
        ctx.getInput().typeChars("big ");
        ctx.waitTick();
        p2 = "Second big paragraph is here.";
        check.accept(text().equals(p1 + "\n" + p2 + "\n" + p3), "text inserted at the caret, not at the end");

        // Select "This one gets moved." by dragging with the mouse.
        String sentence = "This one gets moved.";
        int from = p1.indexOf(sentence), to = from + sentence.length();
        double[] a = point(from), b = point(to);
        ctx.getInput().setCursorPos(a[0], a[1]);
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTick();
        ctx.getInput().moveCursor((b[0] - a[0]) / 2, (b[1] - a[1]) / 2);
        ctx.waitTick();
        ctx.getInput().setCursorPos(b[0], b[1]);
        ctx.waitTick();
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        String sel = ctx.computeOnClient(c -> ed().selectedText());
        check.accept(sel.equals(sentence), "mouse drag selected the sentence: '" + sel + "'");
        ctx.takeScreenshot("craftphone-31-notes-selection");

        // Copy, delete, then paste it on a new line at the end of the document.
        ctrl(GLFW.GLFW_KEY_C);
        check.accept(sentence.equals(ctx.computeOnClient(c -> c.keyboard.getClipboard())), "Ctrl+C copied the selection to the clipboard");
        key(GLFW.GLFW_KEY_DELETE);
        key(GLFW.GLFW_KEY_BACKSPACE); // the space before it
        p1 = "The first paragraph has two sentences.";
        check.accept(text().equals(p1 + "\n" + p2 + "\n" + p3), "Delete removed the selected sentence");
        ctrl(GLFW.GLFW_KEY_END);
        key(GLFW.GLFW_KEY_ENTER);
        ctrl(GLFW.GLFW_KEY_V);
        String expected = p1 + "\n" + p2 + "\n" + p3 + "\n" + sentence;
        check.accept(text().equals(expected), "Ctrl+End, Enter, Ctrl+V pasted it on its own line" + (text().equals(expected) ? "" : ": " + text()));

        // Keyboard navigation: Ctrl+Home, Down, End, Ctrl+Left, Shift+Ctrl+Right selects a word.
        int p2Start = p1.length() + 1;
        ctrl(GLFW.GLFW_KEY_HOME);
        key(GLFW.GLFW_KEY_DOWN);
        check.accept(ctx.computeOnClient(c -> ed().lineOf(ed().caret()) >= 1), "Down moved to the next line");
        ctx.runOnClient(c -> ed().setCaret(p2Start, false)); // start of paragraph 2 (layout-independent)
        key(GLFW.GLFW_KEY_END);
        int endCaret = ctx.computeOnClient(c -> ed().caret());
        check.accept(endCaret > p2Start, "End moved along the line (" + endCaret + ")");
        ctx.runOnClient(c -> ed().setCaret(p2Start, false));
        ctx.getInput().holdShift();
        ctrl(GLFW.GLFW_KEY_RIGHT);
        ctx.getInput().releaseShift();
        String word = ctx.computeOnClient(c -> ed().selectedText());
        check.accept(word.equals("Second "), "Shift+Ctrl+Right selected a word: '" + word + "'");
        key(GLFW.GLFW_KEY_RIGHT);

        // Unicode: an emoji (surrogate pair) is typed, moved over and deleted as one character.
        ctrl(GLFW.GLFW_KEY_END);
        ctx.getInput().typeChars(" café ");
        ctx.getInput().typeChar(0x1F600);
        ctx.waitTick();
        check.accept(text().endsWith(" café 😀"), "typed accented letters and an emoji");
        key(GLFW.GLFW_KEY_LEFT);
        int beforeEmoji = ctx.computeOnClient(c -> ed().caret());
        check.accept(beforeEmoji == text().length() - 2, "Left steps over the whole emoji");
        key(GLFW.GLFW_KEY_RIGHT);
        key(GLFW.GLFW_KEY_BACKSPACE);
        check.accept(text().endsWith(" café ") && !text().contains("\uD83D"), "Backspace deleted the whole emoji, no half pair left");
        ctrl(GLFW.GLFW_KEY_BACKSPACE);
        check.accept(text().equals(expected + " "), "Ctrl+Backspace deleted the last word");
        key(GLFW.GLFW_KEY_BACKSPACE);
        check.accept(text().equals(expected), "back to the expected text");

        // Undo/redo.
        ctx.getInput().typeChars("oops");
        ctx.waitTick();
        ctrl(GLFW.GLFW_KEY_Z);
        check.accept(text().equals(expected), "Ctrl+Z undid the typing");
        ctrl(GLFW.GLFW_KEY_Y);
        check.accept(text().equals(expected + "oops"), "Ctrl+Y redid it");
        ctrl(GLFW.GLFW_KEY_Z);
        check.accept(text().equals(expected), "undone again");

        // Ctrl+A selects everything.
        ctrl(GLFW.GLFW_KEY_A);
        check.accept(ctx.computeOnClient(c -> ed().selectedText().equals(expected)), "Ctrl+A selected all");
        key(GLFW.GLFW_KEY_RIGHT);

        // Save, leave, reopen: text is exactly the same, also on disk.
        ctrl(GLFW.GLFW_KEY_S);
        String id = ctx.computeOnClient(c -> app().editing().id);
        key(GLFW.GLFW_KEY_ESCAPE); // leave the text field
        key(GLFW.GLFW_KEY_ESCAPE); // back to the list
        check.accept(ctx.computeOnClient(c -> app().editing() == null), "Escape closed the editor");
        ctx.runOnClient(c -> PhoneOS.get().closeApp("notes")); // drop the app instance entirely
        ctx.runOnClient(c -> PhoneOS.get().open("notes", id));
        ctx.waitTicks(3);
        check.accept(text().equals(expected), "reopened note has exactly the saved text");
        Path file = ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("data/notes.json"));
        boolean onDisk = false;
        try {
            for (var n : JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("notes"))
                if (n.getAsJsonObject().get("id").getAsString().equals(id)) onDisk = n.getAsJsonObject().get("text").getAsString().equals(expected);
        } catch (Exception e) { log.accept("could not read notes.json: " + e); }
        check.accept(onDisk, "notes.json holds exactly the same text");
        ctx.takeScreenshot("craftphone-32-notes-reopened");

        // Draft recovery: unsaved edits survive the app vanishing before the autosave.
        ctx.getInput().typeChars(" unsaved tail");
        ctx.waitTicks(10); // > draft delay, < autosave delay
        Path draftFile = ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("data/notes-draft.json"));
        String draft = "";
        for (int i = 0; i < 20 && !draft.contains("unsaved tail"); i++) { ctx.waitTick(); try { draft = Files.readString(draftFile); } catch (Exception ignored) {} }
        check.accept(draft.contains("unsaved tail"), "draft written within half a second of typing");
        boolean offered = ctx.computeOnClient(c -> { NotesApp fresh = new NotesApp(); fresh.onOpen(); return fresh.recoveredDraft() != null && fresh.recoveredDraft().text.endsWith("unsaved tail"); });
        check.accept(offered, "a fresh Notes app (as after a crash) offers to restore the draft");
        ctx.waitTicks(40); // autosave
        check.accept(ctx.computeOnClient(c -> { NotesApp fresh = new NotesApp(); fresh.onOpen(); return fresh.recoveredDraft() == null; }),
                "after the autosave the draft is cleared and nothing is offered");

        // Clean up the test note.
        ctx.runOnClient(c -> {
            PhoneOS.get().closeApp("notes");
            NotesApp.store().get().notes.removeIf(n -> n.id.equals(id));
            NotesApp.store().saveNow();
            PhoneOS.get().goHome();
        });
        log.accept("Notes editor checks done");
    }
}
