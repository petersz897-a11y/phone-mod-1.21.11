package dev.craftphone.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class OldFolderTest {
    @TempDir Path plugins;

    @Test void keysAndSettingsMoveToTheNewNameOnce() throws Exception {
        Path old = plugins.resolve("CraftPhone"), now = plugins.resolve("PhoneOS");
        assertFalse(OldFolder.takeOver(old, now), "nothing to take over on a new server");
        Files.createDirectories(old.resolve("keys"));
        Files.writeString(old.resolve("keys/state.enc"), "secret");
        assertTrue(OldFolder.takeOver(old, now));
        assertEquals("secret", Files.readString(now.resolve("keys/state.enc")));
        assertFalse(Files.exists(old));
    }

    @Test void aFolderInUseIsNeverReplaced() throws Exception {
        Path old = Files.createDirectory(plugins.resolve("CraftPhone")), now = Files.createDirectory(plugins.resolve("PhoneOS"));
        Files.writeString(now.resolve("config.yml"), "new");
        assertFalse(OldFolder.takeOver(old, now));
        assertEquals("new", Files.readString(now.resolve("config.yml")));
        assertTrue(Files.exists(old));
    }
}
