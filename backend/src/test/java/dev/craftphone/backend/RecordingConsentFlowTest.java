package dev.craftphone.backend;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Call-recording consent over real sockets: only call members send and receive, decline blocks, "started" needs everyone, withdraw stops. */
class RecordingConsentFlowTest extends TwoUserFlowTest {
    record Live(WebSocket ws, BlockingQueue<JsonNode> events) {
        void send(String what, long callId) throws Exception {
            ws.sendText("{\"type\":\"call.recording." + what + "\",\"callId\":" + callId + "}", true).get();
        }
    }

    Live live(String token) throws Exception {
        BlockingQueue<JsonNode> q = new LinkedBlockingQueue<>();
        WebSocket ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
            final StringBuilder buf = new StringBuilder();
            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                buf.append(data);
                if (last) { q.add(json.readTree(buf.toString())); buf.setLength(0); }
                w.request(1);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"auth\",\"token\":\"" + token + "\"}", true).get();
        assertEquals("ready", next(q, "ready").path("type").asString());
        return new Live(ws, q);
    }

    /** No call.recording.* event arrives within the wait. */
    static void silent(BlockingQueue<JsonNode> q, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            JsonNode n = q.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (n != null) assertFalse(n.path("type").asString().startsWith("call.recording."), "unexpected " + n);
        }
    }

    @Test
    void consentIsRequiredFromEveryoneAndOnlyMembersTakePart() throws Exception {
        JsonNode a = register(unique("ann")), b = register(unique("ben")), c = register(unique("cat"));
        String ta = a.path("accessToken").asString(), tb = b.path("accessToken").asString(), tc = c.path("accessToken").asString();
        long aId = a.path("user").path("id").asLong(), bId = b.path("user").path("id").asLong();
        Live al = live(ta), bl = live(tb), cl = live(tc);
        call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bId + "}");
        long req = next(bl.events(), "friend.request").path("data").path("id").asLong();
        call("POST", "/api/v1/friends/requests/" + req + "/accept", tb, null);
        long conv = call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bId + "}").body().path("id").asLong();
        long callId = call("POST", "/api/v1/calls", ta, "{\"conversationId\":" + conv + "}").body().path("id").asLong();

        // Before Ben answers he is not in the call: he can't take part yet.
        bl.send("consent", callId);
        assertEquals("not_in_call", next(bl.events(), "call.recording.error").path("data").path("reason").asString());
        call("POST", "/api/v1/calls/" + callId + "/join", tb, null);

        // Cat is not a member: refused, and nobody hears about it.
        cl.send("request", callId);
        assertEquals("not_in_call", next(cl.events(), "call.recording.error").path("data").path("reason").asString());
        silent(al.events(), 400);
        silent(bl.events(), 100);

        // Ann asks; Ben is asked, Cat learns nothing.
        al.send("request", callId);
        JsonNode asked = next(bl.events(), "call.recording.request").path("data");
        assertEquals(aId, asked.path("userId").asLong());
        assertEquals(2, asked.path("participants").size());
        next(al.events(), "call.recording.request");
        silent(cl.events(), 400);

        // Starting without Ben's consent is refused by the server.
        al.send("started", callId);
        assertEquals("consent_missing", next(al.events(), "call.recording.error").path("data").path("reason").asString());

        // Ben declines: the request is gone and starting stays blocked.
        bl.send("decline", callId);
        assertEquals(bId, next(al.events(), "call.recording.decline").path("data").path("userId").asLong());
        al.send("started", callId);
        assertEquals("no_request", next(al.events(), "call.recording.error").path("data").path("reason").asString());

        // Ask again; Ben agrees; now it may start and both see it.
        al.send("request", callId);
        next(bl.events(), "call.recording.request");
        bl.send("consent", callId);
        next(al.events(), "call.recording.consent");
        al.send("started", callId);
        next(al.events(), "call.recording.started");
        assertEquals(aId, next(bl.events(), "call.recording.started").path("data").path("userId").asLong());
        silent(cl.events(), 300);

        // Ann's connection dropped, so her app stopped by itself without telling the server. Asking again starts over.
        al.send("request", callId);
        next(bl.events(), "call.recording.request");
        al.send("started", callId);
        assertEquals("consent_missing", next(al.events(), "call.recording.error").path("data").path("reason").asString());
        bl.send("consent", callId);
        next(al.events(), "call.recording.consent");
        al.send("started", callId);
        next(bl.events(), "call.recording.started");

        // Ben withdraws: Ann is told, and the recording can't simply restart.
        bl.send("withdrawn", callId);
        assertEquals(bId, next(al.events(), "call.recording.withdrawn").path("data").path("userId").asLong());
        al.send("started", callId);
        assertEquals("consent_missing", next(al.events(), "call.recording.error").path("data").path("reason").asString());

        // Ann stops; the call ends; later events for it are refused.
        al.send("stopped", callId);
        next(bl.events(), "call.recording.stopped");
        call("POST", "/api/v1/calls/" + callId + "/leave", ta, null);
        next(bl.events(), "call.ended");
        al.send("request", callId);
        assertEquals("not_in_call", next(al.events(), "call.recording.error").path("data").path("reason").asString());
    }
}
