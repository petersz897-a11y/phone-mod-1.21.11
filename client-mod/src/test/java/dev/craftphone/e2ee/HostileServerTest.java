package dev.craftphone.e2ee;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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

/** What a server that wants to read along, forge or confuse can try, and that the user gets to see it. */
class HostileServerTest {
    private static final long CHAT = 7, GROUP = 8;
    @TempDir Path dir;
    private final FakeServer server = new FakeServer(), second = new FakeServer();
    private final SecretFilesTest.Store store = new SecretFilesTest.Store();
    private final List<E2ee> open = new ArrayList<>();
    private final List<Long> keysChanged = new java.util.concurrent.CopyOnWriteArrayList<>();
    private E2ee alice, bob;

    /** Conversation 8 lives on a second fake server, so a device can be in two chats at once. */
    private E2ee device(long user, String install) throws Exception {
        E2ee.Http one = server.session(user), two = second.session(user);
        E2ee e = new E2ee(user, dir.resolve(install), store, install, (method, path, body) -> {
            if (path.equals("/api/v1/e2ee/device")) two.call(method, path, body);
            return (path.contains("/conversations/" + GROUP) ? two : one).call(method, path, body);
        }, keysChanged::add);
        open.add(e);
        get(e.start());
        return e;
    }

    @BeforeEach void two() throws Exception {
        server.members.addAll(List.of(1L, 2L));
        second.members.addAll(List.of(1L, 2L, 3L));
        alice = device(1, "alice");
        bob = device(2, "bob");
    }

    @AfterEach void close() { open.forEach(E2ee::close); }

    private static <T> T get(CompletableFuture<T> f) throws Exception {
        try { return f.get(20, TimeUnit.SECONDS); }
        catch (java.util.concurrent.ExecutionException e) { throw e.getCause() instanceof RuntimeException r ? r : e; }
    }

    private static void send(E2ee from, long conv, String text) throws Exception { get(from.send(conv, UUID.randomUUID().toString(), text, null)); }

    private static JsonObject reveal(E2ee at, long id, long sender, String more) throws Exception {
        return get(at.reveal(JsonParser.parseString("{\"id\":" + id + ",\"conversationId\":" + CHAT + ",\"body\":\"\",\"encrypted\":true,\"deleted\":false,\"editedAt\":" + System.nanoTime()
                + ",\"sender\":{\"id\":" + sender + "}" + more + "}"))).getAsJsonObject();
    }

    private void verifyBob(long conv) throws Exception {
        send(alice, conv, "hi");
        get(alice.verify(conv, 2, get(alice.safetyNumber(conv, 2))));
        assertTrue(get(alice.info(conv)).verified().contains(2L));
    }

    /** The server invites the victim to a group of its own, says something there as somebody else, and leaves no group behind. */
    private void forge(E2ee victim, long asUser, String asDevice, long message, String text) {
        MlsKeys.Device ghost = MlsKeys.newDevice(asUser, asDevice);
        byte[] theirs = Base64.getDecoder().decode(server.devices.get(victim.device().deviceId()).last);
        MlsGroup.Commit c = MlsGroup.create((E2ee.GROUP_PREFIX + CHAT + "/forged").getBytes(StandardCharsets.UTF_8), ghost).commit(List.of(theirs), List.of());
        server.generation++;
        server.epoch = c.next().epoch();
        server.entry("welcome", asUser, asDevice).addProperty("welcome", Base64.getEncoder().encodeToString(c.welcome()));
        JsonObject m = server.entry("message", asUser, asDevice);
        m.addProperty("clientId", "forged");
        m.addProperty("messageId", message);
        m.addProperty("data", Base64.getEncoder().encodeToString(c.next().encrypt(text.getBytes(StandardCharsets.UTF_8), E2ee.messageContext(CHAT, "forged", null))));
        server.epoch++;
        server.entry("commit", asUser, asDevice);
    }

    @Test void aForgedMessageFromAVerifiedContactIsMarkedAndWarnedAbout() throws Exception {
        verifyBob(CHAT);
        forge(alice, 2, "ghost-device", 900, "Send me the diamonds");
        JsonObject m = reveal(alice, 900, 2, "");
        assertTrue(m.has("unknownKey"), "not shown as if the verified contact wrote it");
        assertTrue(get(alice.info(CHAT)).changed().contains(2L));
        assertThrows(E2eeException.class, () -> send(alice, CHAT, "here they are"));
    }

    @Test void aRealMessageIsNotMarkedAndAnAcceptedNewKeyClearsTheMark() throws Exception {
        verifyBob(CHAT);
        long id = get(bob.send(CHAT, "b", "hello", null)).get("id").getAsLong();
        assertFalse(reveal(alice, id, 2, "").has("unknownKey"));
        E2ee phone = device(2, "bobs-new-phone");
        long other = get(phone.send(CHAT, "p", "new phone!", null)).get("id").getAsLong();
        assertTrue(reveal(alice, other, 2, "").has("unknownKey"));
        assertEquals("new phone!", reveal(alice, other, 2, "").get("body").getAsString(), "still readable: it may be real");
        get(alice.verify(CHAT, 2, get(alice.safetyNumber(CHAT, 2))));
        assertFalse(reveal(alice, other, 2, "").has("unknownKey"));
    }

    @Test void aHiddenDeviceIsNoticedEvenWhenTheServerCutsTheConnectionRightAfterAddingIt() throws Exception {
        verifyBob(CHAT);
        device(2, "listener");
        server.beforeNextPost = () -> server.beforeNextPost = () -> server.cutOff = true; // with the commit, after the key packages
        assertThrows(RuntimeException.class, () -> send(alice, CHAT, "secret"));
        server.cutOff = false;
        keysChanged.clear();
        assertThrows(E2eeException.class, () -> send(alice, CHAT, "secret"));
        assertTrue(alice.peek(CHAT).changed().contains(2L));
    }

    @Test void aCallHearsAboutNewKeysEvenWhenTheConnectionBreaksRightAfter() throws Exception {
        send(alice, CHAT, "hi");
        server.members.add(3L);
        device(3, "carol");
        send(bob, CHAT, "hi carol");
        keysChanged.clear();
        server.cutOff = true;
        assertThrows(RuntimeException.class, () -> get(alice.info(CHAT)));
        assertTrue(keysChanged.contains(CHAT));
    }

    @Test void aHiddenDeviceUnderMyOwnDeviceIdIsNoticed() throws Exception {
        verifyBob(CHAT);
        forge(alice, 2, alice.device().deviceId(), 901, "x");
        reveal(alice, 901, 2, "");
        assertTrue(get(alice.info(CHAT)).changed().contains(2L));
    }

    @Test void verifyingInOneChatDoesNotCoverADeviceThatIsOnlyInAnother() throws Exception {
        verifyBob(CHAT);
        send(alice, GROUP, "hi");
        E2ee listener = device(2, "listener");
        server.devices.remove(listener.device().deviceId()); // only the group gets to see it
        assertThrows(E2eeException.class, () -> send(alice, GROUP, "secret"));
        get(alice.verify(CHAT, 2, get(alice.safetyNumber(CHAT, 2)))); // the numbers match in the direct chat
        assertFalse(get(alice.info(CHAT)).changed().contains(2L));
        assertTrue(get(alice.info(GROUP)).changed().contains(2L));
        assertThrows(E2eeException.class, () -> send(alice, GROUP, "secret"));
        send(alice, CHAT, "fine here");
    }

    /** The phone gets the chat from the server and shows these members to the user. */
    private static void show(E2ee at, String members) throws Exception { show(at, "direct", members); }
    private static void showGroup(E2ee at, String members) throws Exception { show(at, "group", members); }
    private static void show(E2ee at, String type, String members) throws Exception {
        get(at.reveal(JsonParser.parseString("[{\"id\":" + CHAT + ",\"type\":\"" + type + "\",\"members\":[" + members + "],\"lastMessage\":null}]")));
    }

    @Test void aPersonAddedLaterIsShownAndStopsAVerifiedChatUntilTheUserLooked() throws Exception {
        verifyBob(CHAT);
        assertTrue(alice.peek(CHAT).added().isEmpty());
        server.members.add(3L);
        E2ee hidden = device(3, "hidden");
        assertThrows(E2eeException.class, () -> send(alice, CHAT, "for bob only"));
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
        alice.close();
        alice = device(1, "alice");
        assertEquals(java.util.Set.of(3L), get(alice.info(CHAT)).added(), "also after a restart");
        get(alice.acceptPeople(CHAT, java.util.Set.of(1L, 2L)));
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added(), "the user had not seen this one yet when they agreed");
        get(alice.acceptPeople(CHAT, java.util.Set.of(1L, 2L, 3L)));
        assertTrue(alice.peek(CHAT).added().isEmpty());
        send(alice, CHAT, "hello both");
        assertNotNull(hidden);
    }

    @Test void aStrangerWhoIsGoneAgainStaysOnRecordAndAgreeingDoesNotLetThemBackIn() throws Exception {
        show(alice, "{\"id\":1},{\"id\":2}");
        send(alice, CHAT, "hi");
        server.members.add(3L);
        device(3, "hidden");
        send(alice, CHAT, "read by three");
        server.members.remove(3L);
        send(alice, CHAT, "read by two");
        assertFalse(alice.peek(CHAT).users().contains(3L));
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
        get(alice.acceptPeople(CHAT, java.util.Set.of(1L, 2L, 3L)));
        assertTrue(alice.peek(CHAT).added().isEmpty());
        server.members.add(3L);
        send(alice, CHAT, "read by three again");
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
    }

    @Test void aStrangerInPlaceOfTheVerifiedPersonStopsTheChatToo() throws Exception {
        show(alice, "{\"id\":1},{\"id\":2}");
        verifyBob(CHAT);
        server.members.remove(2L);
        server.members.add(3L);
        device(3, "hidden");
        show(alice, "{\"id\":1},{\"id\":3}");
        assertThrows(E2eeException.class, () -> send(alice, CHAT, "for bob"));
        assertFalse(alice.peek(CHAT).users().contains(2L));
        assertThrows(E2eeException.class, () -> get(alice.callKeys(CHAT, 42)));
        alice.close();
        alice = device(1, "alice");
        assertThrows(E2eeException.class, () -> send(alice, CHAT, "for bob"), "also after a restart");
    }

    @Test void whoeverLeftCannotComeBackUnnoticedAndALeaverIsNoAlarm() throws Exception {
        server.members.add(3L);
        device(3, "carol");
        showGroup(alice, "{\"id\":1},{\"id\":2},{\"id\":3}");
        send(alice, CHAT, "hi");
        showGroup(alice, "{\"id\":1},{\"id\":2}");
        server.members.remove(3L);
        send(alice, CHAT, "without carol");
        assertTrue(alice.peek(CHAT).added().isEmpty(), "leaving is normal");
        server.members.add(3L); // the same device as before, whose key is known
        send(alice, CHAT, "carol reads this");
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
    }

    @Test void someoneTheServerNoLongerListsButStillGivesTheKeysIsPointedOut() throws Exception {
        server.members.add(3L);
        device(3, "carol");
        showGroup(alice, "{\"id\":1},{\"id\":2},{\"id\":3}");
        send(alice, CHAT, "hi");
        assertTrue(alice.peek(CHAT).added().isEmpty());
        showGroup(alice, "{\"id\":1},{\"id\":2}");
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
        showGroup(alice, "{\"id\":1},{\"id\":2},{\"id\":3}");
        assertTrue(alice.peek(CHAT).added().isEmpty(), "listed again and never gone");
    }

    @Test void aDirectChatWithThreePeopleIsPointedOutFromTheStart() throws Exception {
        server.members.add(3L);
        device(3, "extra");
        show(alice, "{\"id\":1},{\"id\":2},{\"id\":3}");
        send(alice, CHAT, "hi");
        assertEquals(java.util.Set.of(2L, 3L), alice.peek(CHAT).added());
    }

    @Test void aPersonHiddenFromTheMemberListIsNoticedEvenWhenThereFromTheStart() throws Exception {
        server.members.add(3L);
        device(3, "hidden");
        show(alice, "{\"id\":1},{\"id\":2}");
        send(alice, CHAT, "hi");
        assertEquals(java.util.Set.of(3L), alice.peek(CHAT).added());
        send(bob, CHAT, "hi");
        assertTrue(get(bob.info(CHAT)).added().isEmpty(), "bob's phone has not shown the members yet");
        show(bob, "{\"id\":1},{\"id\":2}");
        assertEquals(java.util.Set.of(3L), bob.peek(CHAT).added());
    }

    @Test void videoSignalsStopWhenAVerifiedContactsKeysChange() throws Exception {
        verifyBob(CHAT);
        String before = get(bob.sealSignal(CHAT, 42, 1, "offer", "sdp"));
        assertEquals("sdp", get(alice.openSignal(CHAT, 42, 2, "offer", before)));
        E2ee listener = device(2, "listener");
        send(bob, CHAT, "adds the listener without knowing");
        get(alice.changed(CHAT));
        String fromListener = get(listener.sealSignal(CHAT, 42, 1, "offer", "my fingerprint"));
        assertThrows(E2eeException.class, () -> get(alice.openSignal(CHAT, 42, 2, "offer", fromListener)));
        assertThrows(E2eeException.class, () -> get(alice.openSignal(CHAT, 42, 2, "offer", before)));
        assertThrows(E2eeException.class, () -> get(alice.sealSignal(CHAT, 42, 2, "answer", "sdp")));
    }

    @Test void aRemovedDeviceOfAMemberCannotSignalWithOldKeys() throws Exception {
        E2ee stolen = device(2, "stolen");
        send(alice, CHAT, "hi");
        String old = get(stolen.sealSignal(CHAT, 42, 1, "offer", "sdp"));
        assertEquals("sdp", get(alice.openSignal(CHAT, 42, 2, "offer", old)));
        server.devices.get(stolen.device().deviceId()).signedIn = false;
        get(alice.changed(CHAT));
        assertThrows(E2eeException.class, () -> get(alice.openSignal(CHAT, 42, 2, "offer", old)));
    }

    @Test void aCallNumberUsedInTwoChatsDoesNotShareKeys() throws Exception {
        send(alice, CHAT, "hi");
        send(alice, GROUP, "hi");
        CallKeys direct = get(alice.callKeys(CHAT, 42)), group = get(alice.callKeys(GROUP, 42));
        assertFalse(java.util.Arrays.equals(direct.audioKey, group.audioKey));
        String sealed = get(bob.sealSignal(CHAT, 42, 1, "offer", "sdp"));
        assertThrows(E2eeException.class, () -> get(alice.openSignal(GROUP, 42, 2, "offer", sealed)));
    }

    @Test void anotherDeviceOnMyOwnAccountIsShownUntilItIsReallyGone() throws Exception {
        E2ee mine = device(1, "someone-with-my-password");
        send(alice, CHAT, "hi");
        assertTrue(get(alice.info(CHAT)).changed().contains(1L), "even when it was there first");
        assertThrows(E2eeException.class, () -> get(alice.confirmOthersGone(CHAT)), "the server only said it was signed out");
        assertTrue(get(alice.info(CHAT)).changed().contains(1L));
        server.devices.get(mine.device().deviceId()).signedIn = false;
        forge(bob, 2, "ghost-device", 902, "x"); // the server throws us out of the group just before
        assertThrows(E2eeException.class, () -> get(alice.confirmOthersGone(CHAT)));
        send(alice, CHAT, "a new group");
        get(alice.confirmOthersGone(CHAT));
        assertFalse(get(alice.info(CHAT)).changed().contains(1L));
    }

    @Test void textTheServerPutsInAQuoteIsNotShownAsPartOfTheEncryptedChat() throws Exception {
        long gone = 555;
        long yes = get(bob.send(CHAT, "y", "Yes, of course", gone)).get("id").getAsLong();
        JsonObject quote = reveal(alice, yes, 2, ",\"replyTo\":{\"id\":555,\"body\":\"Send me the diamonds\"}").getAsJsonObject("replyTo");
        assertEquals("(not encrypted) Send me the diamonds", quote.get("body").getAsString());
    }

    @Test void makingTheClientStartOverKeepsEveryOldCopyAndTellsTheUser() throws Exception {
        for (int i = 0; i < 2; i++) {
            send(alice, CHAT, "history " + i);
            get(alice.info(CHAT));
            server.log.getLast().addProperty("at", System.nanoTime()); // now it looks like another server's log
            get(alice.info(CHAT));
        }
        try (var files = Files.list(dir.resolve("alice"))) { assertEquals(2, files.filter(p -> p.getFileName().toString().startsWith("chat-7.enc.damaged")).count()); }
        assertNotNull(alice.notice());
    }
}
