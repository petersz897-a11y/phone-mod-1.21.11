package dev.craftphone.os;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class JsonStoreTest {
    static final class Doc { String text = ""; }

    @Test void saveNowIsTheLastWordEvenWithOlderSavesStillWaiting(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("notes.json");
        JsonStore<Doc> store = new JsonStore<>(file, Doc.class, Doc::new);
        store.get().text = "old ".repeat(2_000_000);
        for (int i = 0; i < 5; i++) store.save(); // slow enough to be waiting when the game quits
        store.get().text = "new";
        store.saveNow();
        assertEquals("new", new JsonStore<>(file, Doc.class, Doc::new).get().text);
        Thread.sleep(500);
        assertEquals("new", new JsonStore<>(file, Doc.class, Doc::new).get().text, "an older save must not come after it");
    }
}
