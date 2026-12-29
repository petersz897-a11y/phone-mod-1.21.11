package dev.craftphone.e2ee;

import dev.craftphone.net.CredentialStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SecretFilesTest {
    /** In memory, and can be told to fail. */
    static final class Store implements CredentialStore {
        final Map<String, String> data = new HashMap<>();
        boolean fail, forget;
        @Override public String name() { return "Test store"; }
        @Override public void write(String t, String s) { if (fail) throw new IllegalStateException("locked"); if (!forget) data.put(t, s); }
        @Override public String read(String t) { if (fail) throw new IllegalStateException("locked"); return data.get(t); }
        @Override public void delete(String t) { data.remove(t); }
    }

    @TempDir Path dir;
    private final Store store = new Store();
    private static final byte[] SECRET = "meet me at the old mine".getBytes(StandardCharsets.UTF_8);

    @Test void roundTripWithTheKeyOnlyInTheCredentialStore() throws Exception {
        try (SecretFiles f = new SecretFiles(dir, store, "t")) {
            assertNull(f.read("state"));
            f.write("state", SECRET);
        }
        try (SecretFiles f = new SecretFiles(dir, store, "t")) { assertArrayEquals(SECRET, f.read("state")); }
        String key = store.data.get("t");
        try (var files = Files.list(dir)) {
            for (Path p : files.toList()) {
                String raw = new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1);
                assertFalse(raw.contains("old mine") || raw.contains(key), p.toString());
                assertFalse(raw.contains(new String(java.util.Base64.getUrlDecoder().decode(key), StandardCharsets.ISO_8859_1)));
            }
        }
    }

    @Test void erasingRemovesTheKeyAndEveryFile() throws Exception {
        try (SecretFiles f = new SecretFiles(dir, store, "t")) {
            f.write("state", SECRET);
            f.write("chat-1", SECRET);
            f.setAside("chat-1");
            f.erase();
            assertTrue(store.data.isEmpty());
            assertThrows(E2eeException.class, () -> f.write("state", SECRET), "a late step must not bring anything back");
        }
        try (var all = Files.list(dir)) { assertEquals(java.util.List.of("lock"), all.map(p -> p.getFileName().toString()).toList()); }
        try (SecretFiles f = new SecretFiles(dir, store, "t")) { assertNull(f.read("state"), "the next sign-in starts afresh"); }
    }

    @Test void changedSwappedOrForeignFilesAreRefused() throws Exception {
        try (SecretFiles f = new SecretFiles(dir, store, "t")) {
            f.write("state", SECRET);
            f.write("chat-1", new byte[]{1});
            byte[] raw = Files.readAllBytes(dir.resolve("state.enc"));
            Files.copy(dir.resolve("chat-1.enc"), dir.resolve("chat-2.enc"));
            assertThrows(E2eeException.class, () -> f.read("chat-2"), "a file put under another name");
            raw[raw.length / 2] ^= 1;
            Files.write(dir.resolve("state.enc"), raw);
            E2eeException e = assertThrows(E2eeException.class, () -> f.read("state"));
            assertFalse(e.getMessage().contains("mine"));
            f.setAside("state");
            assertNull(f.read("state"));
            try (var all = Files.list(dir)) { assertEquals(1, all.filter(p -> p.getFileName().toString().startsWith("state.enc.damaged-")).count(), "kept, not destroyed"); }
        }
    }

    @Test void withoutAWorkingStoreNothingIsWritten() throws Exception {
        assertThrows(E2eeException.class, () -> new SecretFiles(dir.resolve("a"), null, "t"));
        store.fail = true;
        assertThrows(E2eeException.class, () -> new SecretFiles(dir.resolve("a"), store, "t"));
        store.fail = false;
        store.forget = true; // accepts the key but does not return it
        assertThrows(E2eeException.class, () -> new SecretFiles(dir.resolve("a"), store, "t"));
        try (var files = Files.walk(dir)) { assertTrue(files.noneMatch(p -> p.toString().endsWith(".enc"))); }
    }

    @Test void onlyOneGameAtATimeUsesTheKeys() {
        try (SecretFiles f = new SecretFiles(dir, store, "t")) {
            assertNotNull(f);
            String key = store.data.remove("t");
            assertThrows(E2eeException.class, () -> new SecretFiles(dir, store, "t"));
            assertTrue(store.data.isEmpty(), "the second game must not replace the key of the first");
            store.data.put("t", key);
        }
        SecretFiles closed = new SecretFiles(dir, store, "t");
        closed.close();
        assertThrows(E2eeException.class, () -> closed.write("state", SECRET), "never written with a wiped key");
    }
}
