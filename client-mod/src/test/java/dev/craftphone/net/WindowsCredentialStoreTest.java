package dev.craftphone.net;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The real Windows Credential Manager, with a dummy secret under a test-only target that is always deleted. */
@EnabledOnOs(OS.WINDOWS)
class WindowsCredentialStoreTest {
    @Test void writeReadDeleteADummyCredential() {
        WindowsCredentialStore s = new WindowsCredentialStore();
        String target = "CraftPhone-unit-test/" + UUID.randomUUID();
        String secret = "dummy-" + UUID.randomUUID();
        try {
            assertNull(s.read(target), "nothing there yet");
            s.write(target, secret);
            assertEquals(secret, s.read(target));
            s.write(target, secret + "-2");
            assertEquals(secret + "-2", s.read(target), "overwrite");
            assertTrue(new TokenVault(s, () -> target).save("vault-check"), "vault verifies by reading back");
        } finally {
            s.delete(target);
        }
        assertNull(s.read(target), "deleted");
        s.delete(target); // deleting again is fine
    }
}
