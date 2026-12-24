package dev.craftphone.os;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonStoreTest {
    static class Note { String text = ""; }

    /** Notes saves while typing and once more, at once, when the game quits: the last words must be the ones kept. */
    @Test void anImmediateSaveIsNotOverwrittenByAnEarlierQueuedOne(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("note.json");
        JsonStore<Note> store = new JsonStore<>(file, Note.class, Note::new);
        store.get().text = "old ".repeat(2_000_000); // slow to write, so it is still busy when the next save comes
        store.save();
        store.get().text = "last words";
        store.saveNow();
        TimeUnit.MILLISECONDS.sleep(500);
        assertEquals("last words", new JsonStore<>(file, Note.class, Note::new).get().text);
    }
}
