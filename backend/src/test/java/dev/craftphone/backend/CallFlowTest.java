package dev.craftphone.backend;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Call signalling and the audio relay with real sockets: ring, answer, audio both ways, mute, outsiders refused, hang up, history. */
class CallFlowTest extends TwoUserFlowTest {

    record Voice(WebSocket ws, BlockingQueue<ByteBuffer> packets, BlockingQueue<String> text) {}

    Voice voice(String token, long callId) throws Exception {
        BlockingQueue<ByteBuffer> q = new LinkedBlockingQueue<>();
        BlockingQueue<String> t = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/voice"), new WebSocket.Listener() {
            @Override public CompletionStage<?> onBinary(WebSocket w, ByteBuffer data, boolean last) {
                ByteBuffer copy = ByteBuffer.allocate(data.remaining()); copy.put(data).flip(); q.add(copy); w.request(1); return null;
            }
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) { t.add(data.toString()); w.request(1); return null; }
            @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { t.add("closed:" + code); return null; }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + token + "\",\"callId\":" + callId + "}", true).get();
        return new Voice(ws, q, t);
    }

    static ByteBuffer packet(int seq, byte fill) {
        ByteBuffer b = ByteBuffer.allocate(2 + 40);
        b.putShort((short) seq);
        for (int i = 0; i < 40; i++) b.put(fill);
        return b.flip();
    }

    @Test
    void callRingAnswerAudioMuteHangUp() throws Exception {
        JsonNode a = register(unique("ann")), b = register(unique("ben")), c = register(unique("cat"));
        String ta = a.path("accessToken").asString(), tb = b.path("accessToken").asString(), tc = c.path("accessToken").asString();
        long aId = a.path("user").path("id").asLong(), bId = b.path("user").path("id").asLong();
        BlockingQueue<JsonNode> aEv = connect(ta), bEv = connect(tb);
        call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bId + "}");
        long req = next(bEv, "friend.request").path("data").path("id").asLong();
        call("POST", "/api/v1/friends/requests/" + req + "/accept", tb, null);
        long conv = call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bId + "}").body().path("id").asLong();

        // Ann rings Ben.
        Res started = call("POST", "/api/v1/calls", ta, "{\"conversationId\":" + conv + "}");
        assertEquals(201, started.status());
        long callId = started.body().path("id").asLong();
        assertEquals("ringing", started.body().path("status").asString());
        JsonNode incoming = next(bEv, "call.incoming");
        assertEquals(callId, incoming.path("data").path("id").asLong());

        // Cat is not in the conversation: cannot join or connect audio.
        assertEquals(404, call("POST", "/api/v1/calls/" + callId + "/join", tc, null).status());
        Voice cv = voice(tc, callId);
        assertTrue(cv.text().poll(5, TimeUnit.SECONDS).startsWith("closed:1008"), "outsider's audio socket is refused");
        // Ben can't use the audio relay before answering.
        Voice early = voice(tb, callId);
        assertTrue(early.text().poll(5, TimeUnit.SECONDS).startsWith("closed:1008"));

        // Ben answers; both connect audio.
        assertEquals("active", call("POST", "/api/v1/calls/" + callId + "/join", tb, null).body().path("status").asString());
        JsonNode upd = next(aEv, "call.updated");
        if (upd.path("data").path("participants").size() < 2) upd = next(aEv, "call.updated"); // first one is Ann's own start
        assertEquals(2, upd.path("data").path("participants").size());
        Voice av = voice(ta, callId), bv = voice(tb, callId);
        assertEquals("{\"type\":\"ready\"}", av.text().poll(5, TimeUnit.SECONDS));
        assertEquals("{\"type\":\"ready\"}", bv.text().poll(5, TimeUnit.SECONDS));

        // Route key (for the Simple Voice Chat companion): same for both participants, refused to outsiders and before joining.
        String keyA = call("GET", "/api/v1/calls/" + callId + "/route-key", ta, null).body().path("key").asString();
        assertEquals(32, keyA.length());
        assertEquals(keyA, call("GET", "/api/v1/calls/" + callId + "/route-key", tb, null).body().path("key").asString());
        assertEquals(403, call("GET", "/api/v1/calls/" + callId + "/route-key", tc, null).status(), "outsiders get no route key");

        av.ws().sendBinary(packet(7, (byte) 1), true).get();
        ByteBuffer got = bv.packets().poll(5, TimeUnit.SECONDS);
        assertNotNull(got, "Ben hears Ann");
        assertEquals(aId, got.getLong(), "relay tags the sender");
        assertEquals(7, got.getShort() & 0xFFFF);
        assertEquals(40, got.remaining());
        bv.ws().sendBinary(packet(1, (byte) 2), true).get();
        assertEquals(bId, av.packets().poll(5, TimeUnit.SECONDS).getLong(), "Ann hears Ben");
        assertNull(av.packets().poll(300, TimeUnit.MILLISECONDS), "no echo of your own audio");

        // Mute is enforced by the server.
        assertTrue(call("POST", "/api/v1/calls/" + callId + "/mute", ta, "{\"muted\":true}").body().path("participants").get(0).path("muted").asBoolean());
        av.ws().sendBinary(packet(8, (byte) 1), true).get();
        assertNull(bv.packets().poll(500, TimeUnit.MILLISECONDS), "muted audio is not forwarded");
        call("POST", "/api/v1/calls/" + callId + "/mute", ta, "{\"muted\":false}");

        // Oversized packets are dropped.
        av.ws().sendBinary(ByteBuffer.allocate(3000), true).get();
        assertNull(bv.packets().poll(300, TimeUnit.MILLISECONDS));

        // Hang up ends a 1:1 call for both.
        assertEquals(204, call("POST", "/api/v1/calls/" + callId + "/leave", tb, null).status());
        assertEquals("ended", next(aEv, "call.ended").path("data").path("reason").asString());
        JsonNode history = call("GET", "/api/v1/calls", tb, null).body();
        assertEquals(callId, history.get(0).path("id").asLong());
        assertFalse(history.get(0).path("missed").asBoolean());
    }

    @Test
    void declineAndCancel() throws Exception {
        JsonNode a = register(unique("dan")), b = register(unique("eve"));
        String ta = a.path("accessToken").asString(), tb = b.path("accessToken").asString();
        long bId = b.path("user").path("id").asLong();
        BlockingQueue<JsonNode> aEv = connect(ta), bEv = connect(tb);
        call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bId + "}");
        call("POST", "/api/v1/friends/requests/" + next(bEv, "friend.request").path("data").path("id").asLong() + "/accept", tb, null);
        long conv = call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bId + "}").body().path("id").asLong();

        long c1 = call("POST", "/api/v1/calls", ta, "{\"conversationId\":" + conv + "}").body().path("id").asLong();
        assertEquals(204, call("POST", "/api/v1/calls/" + c1 + "/decline", tb, null).status());
        assertEquals("declined", next(aEv, "call.ended").path("data").path("reason").asString());

        long c2 = call("POST", "/api/v1/calls", ta, "{\"conversationId\":" + conv + "}").body().path("id").asLong();
        next(bEv, "call.incoming");
        assertEquals(403, call("GET", "/api/v1/calls/" + c2 + "/route-key", tb, null).status(), "no route key before answering");
        call("POST", "/api/v1/calls/" + c2 + "/leave", ta, null);
        assertEquals("cancelled", next(bEv, "call.ended").path("data").path("reason").asString());
        assertTrue(call("GET", "/api/v1/calls", tb, null).body().get(0).path("missed").asBoolean(), "unanswered call is missed for Eve");
        assertEquals(404, call("POST", "/api/v1/calls/" + c2 + "/join", tb, null).status(), "ended calls cannot be joined");
    }

    @Test
    void groupCallOfEight() throws Exception {
        final int seats = 8;
        List<String> tokens = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i <= seats; i++) { // one more than fits
            JsonNode r = register(unique("grp" + i));
            tokens.add(r.path("accessToken").asString());
            ids.add(r.path("user").path("id").asLong());
        }
        BlockingQueue<JsonNode> ownerEvents = connect(tokens.getFirst());
        for (int i = 1; i <= seats; i++) {
            call("POST", "/api/v1/friends/requests", tokens.get(i), "{\"userId\":" + ids.getFirst() + "}");
            long req = next(ownerEvents, "friend.request").path("data").path("id").asLong();
            assertTrue(call("POST", "/api/v1/friends/requests/" + req + "/accept", tokens.getFirst(), null).status() < 300);
        }
        Res group = call("POST", "/api/v1/conversations/group", tokens.getFirst(), "{\"name\":\"Crew\",\"memberIds\":" + ids.subList(1, seats) + "}");
        assertTrue(group.status() < 300, String.valueOf(group.body()));
        long groupId = group.body().path("id").asLong();
        Res started = call("POST", "/api/v1/calls", tokens.getFirst(), "{\"conversationId\":" + groupId + "}");
        assertEquals(201, started.status(), String.valueOf(started.body()));
        long callId = started.body().path("id").asLong();
        assertTrue(call("POST", "/api/v1/conversations/" + groupId + "/members", tokens.getFirst(), "{\"userId\":" + ids.get(seats) + "}").status() < 300, "someone new comes into the group during the call");
        for (int i = 1; i < seats; i++) assertEquals(200, call("POST", "/api/v1/calls/" + callId + "/join", tokens.get(i), null).status());
        assertEquals(409, call("POST", "/api/v1/calls/" + callId + "/join", tokens.get(seats), null).status(), "a ninth person doesn't fit");

        List<Voice> voices = new ArrayList<>();
        for (int i = 0; i < seats; i++) voices.add(voice(tokens.get(i), callId));
        for (Voice v : voices) assertEquals("{\"type\":\"ready\"}", v.text().poll(5, TimeUnit.SECONDS));

        // All speak once: each hears the seven others, once each, and not itself.
        for (int i = 0; i < seats; i++) voices.get(i).ws().sendBinary(packet(i, (byte) i), true).get();
        for (int i = 0; i < seats; i++) assertEquals(others(ids, seats, i), heard(voices.get(i), seats - 1), "person " + i);

        // One hangs up: the call goes on for the others.
        assertEquals(204, call("POST", "/api/v1/calls/" + callId + "/leave", tokens.get(3), null).status());
        voices.getFirst().ws().sendBinary(packet(9, (byte) 9), true).get();
        for (int i = 1; i < seats; i++) if (i != 3) assertEquals(Set.of(ids.getFirst()), heard(voices.get(i), 1), "person " + i + " after one left");
        assertNull(voices.get(3).packets().poll(300, TimeUnit.MILLISECONDS), "whoever left hears nothing more");
        assertEquals(200, call("POST", "/api/v1/calls/" + callId + "/join", tokens.get(seats), null).status(), "the free seat can be taken");
    }

    private static Set<Long> others(List<Long> ids, int seats, int me) {
        Set<Long> others = new HashSet<>(ids.subList(0, seats));
        others.remove(ids.get(me));
        return others;
    }

    /** Who spoke in the next packets; fails when fewer or more arrive. */
    private static Set<Long> heard(Voice v, int packets) throws InterruptedException {
        Set<Long> from = new HashSet<>();
        for (int i = 0; i < packets; i++) {
            ByteBuffer p = v.packets().poll(5, TimeUnit.SECONDS);
            assertNotNull(p, "packet " + i + " of " + packets);
            from.add(p.getLong());
        }
        assertNull(v.packets().poll(100, TimeUnit.MILLISECONDS), "nothing twice");
        return from;
    }

    @Test @Override void fullFlow() {}
    @Test @Override void validationAndErrorsUseTheEnvelope() {}
}
