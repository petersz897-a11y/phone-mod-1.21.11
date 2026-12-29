package dev.craftphone.os;

import dev.craftphone.net.BackendClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

/** https://localhost:8080 was accepted but can never work: the server on this computer has no certificate. */
class ServerAddressTest {
    @TempDir Path dir;

    @Test
    void httpsBecomesHttpOnlyForThisComputer() {
        assertEquals("http://localhost:8080", Settings.serverAddress("https://localhost:8080"));
        assertEquals("http://127.0.0.1:8080/", Settings.serverAddress(" HTTPS://127.0.0.1:8080/ "));
        for (String same : new String[]{"http://localhost:8080", "https://phone.example.com", "https://phone.example.com:8443", "https://localhost.example.com:8080", "https://localhost", "https://192.168.1.5:8080"})
            assertEquals(same, Settings.serverAddress(same));
    }

    @Test
    void anAddressSavedEarlierIsCorrectedAndAMissingServerIsNamed() throws Exception {
        Files.writeString(dir.resolve("settings.json"), "{\"backendUrl\":\"https://localhost:1\"}");
        PhoneOS.initForTest(dir);
        assertEquals("http://localhost:1", PhoneOS.get().settings().backendUrl);
        CompletionException e = assertThrows(CompletionException.class, () -> PhoneOS.get().backend().login("someone", "not a real password").join());
        assertEquals("No CraftPhone server is running on this computer. Start it and try again.", BackendClient.message(e));
    }

    @Test void theAddressFromTheBuildIsTheDefault() {
        assertEquals(System.getProperty("craftphone.serverUrl"), new Settings().backendUrl);
        assertTrue(new Settings().backendUrl.matches("https?://[^$ ]+"));
    }
}
