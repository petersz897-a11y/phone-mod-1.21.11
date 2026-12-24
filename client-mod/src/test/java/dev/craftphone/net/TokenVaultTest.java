package dev.craftphone.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.os.PhoneOS;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TokenVaultTest {
    @Test void savesOnlyWhatReadsBack() {
        FakeStore s = new FakeStore();
        TokenVault v = new TokenVault(s, () -> "t");
        assertTrue(v.save("abc"));
        assertTrue(v.secure());
        assertEquals("abc", v.load());
        s.corruptRead = true;
        assertFalse(v.save("def"), "read-back mismatch is a failure");
        assertFalse(v.secure());
        assertNull(s.data.get("t"), "nothing half-saved is left behind");
        assertNotNull(v.problem());
    }

    @Test void refusingOrMissingStoresKeepTheTokenInMemoryOnly() {
        FakeStore s = new FakeStore();
        s.failWrite = true;
        TokenVault v = new TokenVault(s, () -> "t");
        assertFalse(v.save("abc"));
        assertTrue(v.problem().contains("not available"));
        TokenVault none = new TokenVault(null, () -> "t");
        assertFalse(none.save("abc"));
        assertNull(none.load());
        assertTrue(none.problem().contains("no secure credential store"));
        s.failWrite = false;
        s.failRead = true;
        assertNull(v.load(), "a locked store reads as no saved session");
    }

    @Test void clearRemoves() {
        FakeStore s = new FakeStore();
        TokenVault v = new TokenVault(s, () -> "t");
        v.save("abc");
        v.clear();
        assertTrue(s.data.isEmpty());
        assertFalse(v.secure());
    }

    // ---- migration from account.json through the real BackendClient ----
    private static BackendClient client(Path dir, FakeStore store) {
        PhoneOS.initForTest(dir);
        return new BackendClient(PhoneOS.get(), new TokenVault(store, () -> "CraftPhone/test"));
    }

    private static JsonObject tokens(String refresh) {
        JsonObject r = new JsonObject();
        r.addProperty("accessToken", "access-1");
        r.addProperty("refreshToken", refresh);
        r.addProperty("expiresIn", 900);
        return r;
    }

    private static String accountFile(Path dir) throws Exception { return Files.readString(dir.resolve("data/account.json")); }

    @Test void legacyTokenIsUsedThenMovedToTheStoreOnceTheServerAcceptsIt(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("data"));
        Files.writeString(dir.resolve("data/account.json"), "{\"refreshToken\":\"legacy-token\",\"user\":{\"id\":7}}");
        FakeStore store = new FakeStore();
        BackendClient b = client(dir, store);
        assertTrue(b.signedIn(), "the old file's token still signs in");
        assertTrue(accountFile(dir).contains("legacy-token"), "not removed before the server accepted it");
        b.acceptTokens(tokens("rotated-token")); // what a successful refresh does
        b.flushAccount();
        assertEquals("rotated-token", store.data.get("CraftPhone/test"), "new token in the secure store");
        assertFalse(accountFile(dir).contains("token\""), "account.json no longer holds a token: " + accountFile(dir));
        assertTrue(JsonParser.parseString(accountFile(dir)).getAsJsonObject().has("user"), "profile kept");
        assertTrue(b.sessionSaved());
        // Next start: the token comes from the store.
        BackendClient again = client(dir, store);
        assertTrue(again.signedIn());
    }

    @Test void withoutASecureStoreTheTokenIsNeitherInTheFileNorSaved(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("data"));
        Files.writeString(dir.resolve("data/account.json"), "{\"refreshToken\":\"legacy-token\"}");
        FakeStore store = new FakeStore();
        store.failWrite = true;
        BackendClient b = client(dir, store);
        b.acceptTokens(tokens("rotated-token"));
        b.flushAccount();
        assertTrue(b.signedIn(), "still signed in for this session");
        assertFalse(b.sessionSaved());
        assertNotNull(b.sessionProblem(), "the Account app can explain why");
        assertFalse(accountFile(dir).contains("rotated-token") || accountFile(dir).contains("legacy-token"), "no token written to disk");
        assertFalse(client(dir, new FakeStore()).signedIn(), "after a restart the session is gone");
    }

    @Test void signOutRemovesTheSavedToken(@TempDir Path dir) {
        FakeStore store = new FakeStore();
        BackendClient b = client(dir, store);
        b.acceptTokens(tokens("tok"));
        assertFalse(store.data.isEmpty());
        b.logout();
        b.flushAccount(); // the save in the background is done before the folder is deleted
        assertTrue(store.data.isEmpty());
        assertFalse(b.signedIn());
    }
}
