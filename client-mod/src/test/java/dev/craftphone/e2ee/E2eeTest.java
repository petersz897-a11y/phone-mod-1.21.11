package dev.craftphone.e2ee;

import com.google.gson.JsonObject;
import dev.craftphone.net.ApiException;
import dev.craftphone.net.BackendClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Whole devices talking through a server that follows the backend's rules. */
class E2eeTest {
    private static final long CHAT = 7;
    @TempDir Path dir;
    private final FakeServer server = new FakeServer();
    private final SecretFilesTest.Store store = new SecretFilesTest.Store();
    private final List<E2ee> open = new ArrayList<>();
    private E2ee alice, bob;

    private E2ee device(long user, String install) throws Exception {
        E2ee e = new E2ee(user, dir.resolve(install), store, install, server.session(user), c -> { });
        open.add(e);
        get(e.start());
        return e;
    }

    @BeforeEach void two() throws Exception {
        server.members.addAll(List.of(1L, 2L));
        alice = device(1, "alice");
        bob = device(2, "bob");
    }

    @AfterEach void close() { open.forEach(E2ee::close); }

    private static <T> T get(CompletableFuture<T> f) throws Exception {
        try { return f.get(20, TimeUnit.SECONDS); }
        catch (java.util.concurrent.ExecutionException e) { throw e.getCause() instanceof RuntimeException r ? r : e; }
    }

    private static long send(E2ee from, String text) throws Exception { return get(from.send(CHAT, UUID.randomUUID().toString(), text, null)).get("id").getAsLong(); }

    private static String read(E2ee at, long id) throws Exception {
        JsonObject m = new JsonObject();
        m.addProperty("id", id);
        m.addProperty("conversationId", CHAT);
        m.addProperty("body", "");
        m.addProperty("encrypted", true);
        m.addProperty("deleted", false);
        m.addProperty("editedAt", System.nanoTime()); // may have been edited since: look again
        JsonObject r = get(at.reveal(m)).getAsJsonObject();
        return r.has("unreadable") ? null : r.get("body").getAsString();
    }

    @Test void messagesEditsAndRepliesArriveInBothDirections() throws Exception {
        long m1 = send(alice, "Want to go mining?");
        assertEquals("Want to go mining?", read(bob, m1));
        long m2 = get(bob.send(CHAT, "r1", "Yes! Meet at spawn", m1)).get("id").getAsLong();
        assertEquals("Yes! Meet at spawn", read(alice, m2));
        get(alice.edit(CHAT, m1, "Want to go fishing?"));
        assertEquals("Want to go fishing?", read(bob, m1));
        assertEquals("Want to go fishing?", read(alice, m1), "my own copy too");
        String seen = server.seen.toString();
        for (String s : List.of("mining", "spawn", "fishing")) {
            assertFalse(seen.contains(s));
            assertFalse(seen.contains(Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)).substring(0, 6)), "not even encoded");
        }
    }

    /** The message as the server presents it, with whatever sender and reply it claims. */
    private static JsonObject shown(E2ee at, long id, long sender, Long replyTo) throws Exception {
        JsonObject m = com.google.gson.JsonParser.parseString("{\"id\":" + id + ",\"conversationId\":" + CHAT + ",\"body\":\"\",\"encrypted\":true,\"deleted\":false,\"sender\":{\"id\":" + sender + "}"
                + (replyTo == null ? "" : ",\"replyTo\":{\"id\":" + replyTo + ",\"body\":\"\"}") + "}").getAsJsonObject();
        return get(at.reveal(m)).getAsJsonObject();
    }

    @Test void theServerCannotShowAMessageUnderAnotherNameOrAsAnAnswerToSomethingElse() throws Exception {
        long question = send(alice, "Do you like creepers?"), other = send(alice, "Pizza?");
        long answer = get(bob.send(CHAT, "r", "No!", question)).get("id").getAsLong();
        for (E2ee at : List.of(alice, bob)) {
            JsonObject ok = shown(at, answer, 2, question);
            assertEquals("No!", ok.get("body").getAsString());
            assertEquals("Do you like creepers?", ok.getAsJsonObject("replyTo").get("body").getAsString());
            assertTrue(shown(at, answer, 1, question).has("unreadable"), "sent by bob, shown as alice");
            assertFalse(shown(at, answer, 2, other).has("replyTo"), "an answer to the other question");
            assertFalse(shown(at, other, 1, question).has("replyTo"), "not an answer at all");
        }
        get(bob.edit(CHAT, answer, "Never!"));
        assertEquals("Do you like creepers?", shown(alice, read(alice, answer) == null ? 0 : answer, 2, question).getAsJsonObject("replyTo").get("body").getAsString(), "still an answer after the edit");
    }

    @Test void aMemberCannotEditSomeoneElsesMessageEvenWithTheServersHelp() throws Exception {
        long id = send(alice, "I like cats");
        assertEquals("I like cats", read(bob, id));
        get(bob.edit(CHAT, id, "I like dogs")); // the real server refuses this; the fake one plays along
        assertEquals("I like cats", read(alice, id));
    }

    @Test void historyAndKeysSurviveARestart() throws Exception {
        long m1 = send(alice, "before"), m2 = send(bob, "answer");
        assertEquals("before", read(bob, m1));
        bob.close();
        long m3 = send(alice, "while you were away");
        E2ee again = device(2, "bob");
        assertEquals("before", read(again, m1));
        assertEquals("answer", read(again, m2));
        assertEquals("while you were away", read(again, m3));
        assertEquals("ok", read(alice, send(again, "ok")));
        assertEquals(1, server.generation, "nobody had to start over");
    }

    @Test void whenTheServersReplyIsLostTheMessageIsStillStoredOnce() throws Exception {
        send(alice, "first");
        server.loseNextReply = true;
        assertThrows(ApiException.class, () -> get(alice.send(CHAT, "same", "important", null)));
        long id = get(alice.send(CHAT, "same", "important", null)).get("id").getAsLong();
        assertEquals("important", read(alice, id));
        assertEquals("important", read(bob, id));
        assertEquals(1, server.log.stream().filter(e -> e.has("clientId") && e.get("clientId").getAsString().equals("same")).count());
    }

    @Test void whenTheReplyToAKeyChangeIsLostTheDeviceStillFollows() throws Exception {
        send(alice, "first");
        server.members.add(3L);
        E2ee carol = device(3, "carol");

        server.beforeNextPost = () -> server.beforeNextPost = () -> server.loseNextReply = true; // claim, then the commit's reply gets lost
        assertThrows(ApiException.class, () -> send(alice, "x"));
        alice.close(); // and the game crashes right after
        alice = device(1, "alice");
        long id = send(alice, "hello all");
        assertEquals("hello all", read(bob, id));
        assertEquals("hello all", read(carol, id));
        assertEquals(1, server.generation);
    }

    @Test void newMembersReadOnlyWhatComesAfterThemAndRemovedOnesNothingMore() throws Exception {
        long before = send(alice, "before carol");
        server.members.add(3L);
        E2ee carol = device(3, "carol");
        long with = send(bob, "hi carol");
        assertEquals("hi carol", read(carol, with));
        assertNull(read(carol, before));
        long epoch = server.epoch;
        server.members.remove(2L);
        get(alice.changed(CHAT)); // the event the server sends when someone leaves
        assertTrue(server.epoch > epoch, "the keys changed at once, not with the next message");
        long after = send(carol, "bob is gone");
        assertEquals("bob is gone", read(alice, after));
        server.members.add(2L); // even if the server showed him the ciphertext again
        assertNull(read(bob, after));
    }

    @Test void aSignedOutDeviceIsDroppedAndASecondDeviceIsAdded() throws Exception {
        long old = send(alice, "one device");
        E2ee tablet = device(2, "bob-tablet");
        long id = send(alice, "both devices");
        assertEquals("both devices", read(bob, id));
        assertEquals("both devices", read(tablet, id));
        assertNull(read(tablet, old), "a new device has no old messages");
        assertEquals("from the tablet", read(bob, send(tablet, "from the tablet")));
        server.devices.values().stream().filter(d -> d.user == 2).findFirst().orElseThrow().signedIn = false;
        long later = send(alice, "tablet only");
        assertEquals("tablet only", read(tablet, later));
        assertNull(read(bob, later));
    }

    @Test void twoDevicesChangingTheGroupAtOnceDoNotFork() throws Exception {
        send(alice, "start");
        server.members.add(3L);
        E2ee carol = device(3, "carol");
        var a = alice.send(CHAT, "ca", "from alice", null);
        var b = bob.send(CHAT, "cb", "from bob", null);
        long ia = get(a).get("id").getAsLong(), ib = get(b).get("id").getAsLong();
        for (E2ee e : List.of(alice, bob, carol)) { assertEquals("from alice", read(e, ia)); assertEquals("from bob", read(e, ib)); }
        assertEquals(1, server.generation);
    }

    @Test void aDamagedStateMeansANewDeviceAndNothingReadable() throws Exception {
        long m = send(alice, "secret plans");
        assertEquals("secret plans", read(bob, m));
        bob.close();
        Path state = dir.resolve("bob/state.enc");
        byte[] raw = Files.readAllBytes(state);
        raw[raw.length - 5] ^= 1;
        Files.write(state, raw);
        E2ee fresh = device(2, "bob");
        assertNotNull(fresh.notice(), "the user is told");
        assertEquals("secret plans", read(fresh, m), "history has its own file and is still fine");
        assertEquals("again", read(fresh, send(alice, "again")));
        assertTrue(get(alice.info(CHAT)).changed().contains(2L), "the contact sees a changed identity");

        // A damaged chat file only loses that chat's history.
        fresh.close();
        Files.write(dir.resolve("bob/chat-7.enc"), new byte[]{1, 2, 3});
        E2ee third = device(2, "bob");
        assertNull(read(third, m));
        assertEquals("back", read(alice, send(third, "back")));
    }

    @Test void aServerRestoredFromABackupDoesNotGetOldTextsUnderNewMessages() throws Exception {
        long id = 0;
        for (int i = 0; i < 4; i++) read(bob, id = send(alice, "old " + i));
        // The server lost everything and gives the same numbers again.
        server.log.clear();
        server.messages.clear();
        server.since.clear();
        server.generation = server.epoch = 0;
        long again = 0;
        for (int i = 0; i < 4; i++) again = send(alice, "new " + i);
        assertEquals(id, again);
        assertEquals("new 3", read(bob, again));
        assertEquals("new 3", read(alice, again));
    }

    @Test void withoutACredentialStoreEverythingStaysOffAndUnwritten() {
        store.fail = true;
        E2ee e = new E2ee(3, dir.resolve("carol"), store, "carol", server.session(3), c -> { });
        open.add(e);
        assertThrows(E2eeException.class, () -> get(e.start()));
        assertThrows(E2eeException.class, () -> send(e, "never sent"));
        assertNotNull(e.problem());
        assertFalse(server.seen.toString().contains("never sent"));
        assertFalse(Files.exists(dir.resolve("carol/state.enc")));
    }

    @Test void nothingIsSentWhenNobodyElseCanReadIt() throws Exception {
        server.members.clear();
        server.members.addAll(List.of(1L, 9L));
        E2eeException e = assertThrows(E2eeException.class, () -> send(alice, "hello?"));
        assertTrue(e.getMessage().contains("encryption"), e.getMessage());
        assertFalse(server.seen.toString().contains("hello?"));
        assertTrue(server.log.isEmpty());
    }

    @Test void safetyNumbersMatchAndAChangedVerifiedContactBlocksSending() throws Exception {
        send(alice, "hi");
        read(bob, send(alice, "hi"));
        String number = get(alice.safetyNumber(CHAT, 2));
        assertEquals(number, get(bob.safetyNumber(CHAT, 1)));
        assertFalse(get(alice.info(CHAT)).changed().contains(2L), "the first key is trusted on first use");
        get(alice.verify(CHAT, 2, number));
        assertTrue(get(alice.info(CHAT)).verified().contains(2L));

        E2ee intruder = device(2, "someone-else"); // the server adds a device to Bob's account
        E2eeException e = assertThrows(E2eeException.class, () -> send(alice, "for bob only"));
        assertTrue(e.getMessage().contains("safety number"), e.getMessage());
        assertFalse(server.messages.values().stream().anyMatch(m -> m.toString().contains("for bob only")));
        assertTrue(get(alice.info(CHAT)).changed().contains(2L));
        assertNotEquals(number, get(alice.safetyNumber(CHAT, 2)));
        assertThrows(E2eeException.class, () -> get(alice.verify(CHAT, 2, number)), "only the number that was compared can be confirmed");
        get(alice.accept(CHAT, 2));
        assertEquals("ok then", read(intruder, send(alice, "ok then")));
    }

    @Test void aServerThatSwapsKeysOrSendersIsCaught() throws Exception {
        long id = send(alice, "real");
        server.log.getLast().addProperty("senderId", 2); // claims it came from Bob
        assertNull(read(bob, id));
        // A key package that belongs to somebody else is not used for Carol.
        server.members.add(3L);
        device(3, "carol");
        FakeServer.Dev carol = server.devices.values().stream().filter(d -> d.user == 3).findFirst().orElseThrow();
        MlsKeys.Device mallory = MlsKeys.newDevice(3, carol.id);
        carol.packages.clear();
        carol.last = Base64.getEncoder().encodeToString(MlsKeys.newPackage(mallory).publicBytes());
        send(alice, "x");
        assertFalse(get(alice.info(CHAT)).users().contains(3L));
    }

    @Test void aGroupMemberWhoseKeyIsNotThatDevicesRegisteredKeyIsRemoved() throws Exception {
        server.members.add(3L);
        E2ee impostor = device(3, "carol");
        assertEquals("hi", read(impostor, send(alice, "hi")));
        // The device list now names another key for that device: the one in the group was smuggled in by a member.
        FakeServer.Dev carol = server.devices.values().stream().filter(d -> d.user == 3).findFirst().orElseThrow();
        carol.key = Base64.getEncoder().encodeToString(MlsKeys.newDevice(3, carol.id).signaturePublic());
        long id = send(alice, "without the impostor");
        assertEquals("without the impostor", read(bob, id));
        assertNull(read(impostor, id));
        assertFalse(get(alice.info(CHAT)).users().contains(3L));
    }

    @Test void callKeysMatchAndChangeWithTheGroup() throws Exception {
        send(alice, "hi");
        CallKeys a = get(alice.callKeys(CHAT, 42)), b = get(bob.callKeys(CHAT, 42));
        assertArrayEquals(a.audioKey, b.audioKey);
        server.members.add(3L);
        device(3, "carol");
        CallKeys a2 = get(alice.callKeys(CHAT, 42));
        assertFalse(java.util.Arrays.equals(a.audioKey, a2.audioKey));
        // Bob has not seen the change yet: a signal with the new keys makes him catch up, and one with the old keys still opens.
        String old = a.sealSignal(alice.device(), 2, "offer", "old sdp");
        assertEquals("sdp", get(bob.openSignal(CHAT, 42, 1, "offer", get(alice.sealSignal(CHAT, 42, 2, "offer", "sdp")))));
        assertEquals("old sdp", get(bob.openSignal(CHAT, 42, 1, "offer", old)));
        String s = get(alice.sealSignal(CHAT, 42, 2, "offer", "sdp"));
        assertThrows(E2eeException.class, () -> get(bob.openSignal(CHAT, 42, 3, "offer", s)), "another sender");
        assertThrows(E2eeException.class, () -> get(bob.openSignal(CHAT, 43, 1, "offer", s)), "another call");
        assertThrows(E2eeException.class, () -> get(bob.openSignal(CHAT, 42, 1, "offer", "{\"sid\":\"x\"}")), "not encrypted at all");
        server.members.remove(1L);
        get(bob.changed(CHAT));
        assertThrows(E2eeException.class, () -> get(bob.openSignal(CHAT, 42, 1, "offer", s)), "someone who left");
    }

    @Test void filesHoldNoKeysOrTextInTheClear() throws Exception {
        for (int i = 0; i < 10; i++) read(bob, send(alice, "PLAINTEXT-CANARY " + i));
        List<byte[]> secrets = List.of(alice.device().signaturePrivate(), bob.device().signaturePrivate(), get(alice.callKeys(CHAT, 1)).audioKey, "PLAINTEXT-CANARY".getBytes(StandardCharsets.UTF_8));
        try (var files = Files.walk(dir)) {
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                String raw = new String(p.endsWith("lock") ? new byte[0] : Files.readAllBytes(p), StandardCharsets.ISO_8859_1) + p;
                for (byte[] s : secrets) {
                    assertFalse(raw.contains(new String(s, StandardCharsets.ISO_8859_1)), p.toString());
                    assertFalse(raw.contains(Base64.getEncoder().encodeToString(s)), p.toString());
                }
            }
        }
        String seen = server.seen.toString();
        for (byte[] s : secrets) assertFalse(seen.contains(Base64.getEncoder().encodeToString(s)) || seen.contains(new String(s, StandardCharsets.ISO_8859_1)));
        assertFalse((alice.device() + " " + get(alice.callKeys(CHAT, 1))).contains(Base64.getEncoder().encodeToString(alice.device().signaturePrivate())));
    }
}
