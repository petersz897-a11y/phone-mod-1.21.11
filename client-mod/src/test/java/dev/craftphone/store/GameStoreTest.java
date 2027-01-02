package dev.craftphone.store;

import dev.craftphone.os.PhoneOS;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GameStoreTest {
    private static final String HASH = "a".repeat(64);

    private static String game(String id, int bytes) {
        return "{\"id\":\"" + id + "\",\"name\":\"A game\",\"tagline\":\"t\",\"about\":\"a\",\"controls\":\"c\",\"colour\":\"#2FA84F\",\"bytes\":" + bytes + ",\"sha256\":\"" + HASH + "\",\"iconBytes\":9,\"iconSha256\":\"" + HASH + "\"}";
    }

    private static List<String> ids(String... games) { return GameStore.parse("{\"format\":1,\"games\":[" + String.join(",", games) + "]}").stream().map(GameStore.Game::id).toList(); }

    @Test void brokenEntriesAreLeftOutAndTheOthersStay() {
        assertEquals(List.of("snake", "bat"), ids(game("snake", 10), "{\"id\":\"half\"}", "7", game("../../mods/x", 10), game("Snake", 10), game("big", 9 << 20), game("none", 0), game("snake", 11), game("bat", 10)));
        assertEquals(0xFF2FA84F, GameStore.parse("{\"format\":1,\"games\":[" + game("snake", 10) + "]}").get(0).colour());
    }

    @Test void aNewerFormatIsRefused() { assertThrows(IllegalStateException.class, () -> GameStore.parse("{\"format\":2,\"games\":[]}")); }

    @Test void idsCanOnlyBePlainFileNames() {
        for (String bad : new String[]{null, "", "a", "..", "a/b", "a\\b", "a.b", "1a", "A1", "a b", "a\n", "a".repeat(25)}) assertFalse(GameStore.validId(bad), bad);
        assertTrue(GameStore.validId("snake2"));
    }

    @Test void onlyExactlyTheAnnouncedFileIsAccepted() {
        byte[] file = "abc".getBytes(StandardCharsets.UTF_8);
        String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assertSame(file, GameStore.checked(file, 3, hash));
        assertThrows(IllegalStateException.class, () -> GameStore.checked(file, 4, hash));
        assertThrows(IllegalStateException.class, () -> GameStore.checked("abd".getBytes(StandardCharsets.UTF_8), 3, hash));
    }

    /** What is in the repository's folder "store" is what the phone downloads. */
    @Test void theCatalogueMatchesItsFiles() throws Exception {
        Path store = Path.of("../store");
        List<GameStore.Game> games = GameStore.parse(Files.readString(store.resolve("catalogue.json")));
        assertEquals(8, games.size());
        for (GameStore.Game g : games) {
            byte[] page = GameStore.checked(Files.readAllBytes(store.resolve(g.id() + ".html")), g.bytes(), g.sha256());
            GameStore.checked(Files.readAllBytes(store.resolve(g.id() + ".png")), g.iconBytes(), g.iconSha256());
            assertFalse(new String(page, StandardCharsets.UTF_8).contains("//www"), g.id() + " needs nothing from elsewhere");
        }
    }

    @Test void gamesAreServedToThisComputerWithTheirRules(@TempDir Path dir) throws Exception {
        PhoneOS.initForTest(dir);
        Files.createDirectories(dir.resolve("games"));
        Files.writeString(dir.resolve("games/snake.html"), "<p>snake");
        Files.writeString(dir.resolve("store.json"), "{}");
        int port = GameServer.start(0);
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/snake").toURL().openConnection();
        assertEquals(200, c.getResponseCode());
        try (InputStream in = c.getInputStream()) { assertEquals("<p>snake", new String(in.readAllBytes(), StandardCharsets.UTF_8)); }
        assertTrue(c.getHeaderField("Content-Security-Policy").contains("default-src 'none'"));
        for (String path : new String[]{"/", "/bat", "/snake.html", "/../store.json", "/%2e%2e/store", "/snake/"}) assertEquals("404", status(port, "GET " + path, "127.0.0.1:" + port), path);
        assertEquals("404", status(port, "GET /snake", "evil.example:" + port), "another name for this computer");
        assertEquals("404", status(port, "POST /snake", "127.0.0.1:" + port));
        assertNotEquals(port, GameServer.start(port), "a taken port is no problem");
    }

    private static String status(int port, String request, String host) throws IOException {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            s.getOutputStream().write((request + " HTTP/1.1\r\nHost: " + host + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            return new String(s.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).split(" ")[1];
        }
    }
}
