package dev.craftphone.backend;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.video.IceServers;
import dev.craftphone.backend.video.VideoProps;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;

import static org.junit.jupiter.api.Assertions.*;

/** Video call signalling: only current participants of a call can signal each other; ICE config endpoint. */
class VideoSignalTest extends TwoUserFlowTest {

    private String signal(long to, String kind) { return "{\"to\":" + to + ",\"kind\":\"" + kind + "\",\"payload\":{\"sid\":\"s1\",\"type\":\"offer\",\"sdp\":\"v=0\"}}"; }

    @Test
    void onlyParticipantsCanSignalEachOther() throws Exception {
        JsonNode a = register(unique("vid_a")), b = register(unique("vid_b")), c = register(unique("vid_c"));
        String ta = a.path("accessToken").asString(), tb = b.path("accessToken").asString(), tc = c.path("accessToken").asString();
        long aId = a.path("user").path("id").asLong(), bId = b.path("user").path("id").asLong(), cId = c.path("user").path("id").asLong();
        BlockingQueue<JsonNode> aEv = connect(ta), bEv = connect(tb), cEv = connect(tc);
        call("POST", "/api/v1/friends/requests", ta, "{\"userId\":" + bId + "}");
        long req = next(bEv, "friend.request").path("data").path("id").asLong();
        call("POST", "/api/v1/friends/requests/" + req + "/accept", tb, null);
        long conv = call("POST", "/api/v1/conversations/direct", ta, "{\"userId\":" + bId + "}").body().path("id").asLong();

        Res started = call("POST", "/api/v1/calls", ta, "{\"conversationId\":" + conv + ",\"video\":true}");
        assertEquals(201, started.status());
        assertTrue(started.body().path("video").asBoolean(), "call carries the video flag");
        long callId = started.body().path("id").asLong();
        assertTrue(next(bEv, "call.incoming").path("data").path("video").asBoolean());

        // B has not answered yet: A may not signal B.
        assertEquals(403, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(bId, "offer")).status());
        call("POST", "/api/v1/calls/" + callId + "/join", tb, null);

        // Now both are in the call: relayed as rtc.signal, with the sender set by the server.
        assertEquals(204, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(bId, "offer")).status());
        JsonNode ev = next(bEv, "rtc.signal").path("data");
        assertEquals(aId, ev.path("from").asLong());
        assertEquals(callId, ev.path("callId").asLong());
        assertEquals("offer", ev.path("kind").asString());
        assertEquals("v=0", ev.path("payload").path("sdp").asString());
        assertEquals(204, call("POST", "/api/v1/calls/" + callId + "/signal", tb, signal(aId, "answer")).status());
        assertEquals(bId, next(aEv, "rtc.signal").path("data").path("from").asLong());

        // Outsider C: can't signal into the call, and can't be signalled.
        assertEquals(403, call("POST", "/api/v1/calls/" + callId + "/signal", tc, signal(aId, "offer")).status());
        assertEquals(403, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(cId, "offer")).status());
        // Bad shapes.
        assertEquals(400, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(aId, "offer")).status(), "not to yourself");
        assertEquals(400, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(bId, "exec")).status(), "unknown kind");
        assertEquals(400, call("POST", "/api/v1/calls/" + callId + "/signal", ta, "{\"to\":" + bId + ",\"kind\":\"offer\",\"payload\":\"x\"}").status());
        String huge = "{\"to\":" + bId + ",\"kind\":\"offer\",\"payload\":{\"sdp\":\"" + "x".repeat(40_000) + "\"}}";
        assertEquals(400, call("POST", "/api/v1/calls/" + callId + "/signal", ta, huge).status(), "payload size limit");
        assertEquals(401, call("POST", "/api/v1/calls/" + callId + "/signal", null, signal(bId, "offer")).status());

        // After B leaves, signalling to B stops.
        call("POST", "/api/v1/calls/" + callId + "/leave", tb, null);
        assertEquals(403, call("POST", "/api/v1/calls/" + callId + "/signal", ta, signal(bId, "candidate")).status());
        assertTrue(cEv.stream().noneMatch(e -> e.path("type").asString().equals("rtc.signal")), "outsider saw no signals");
    }

    @Test
    void iceEndpointReturnsStunByDefault() throws Exception {
        String t = register(unique("vid_ice")).path("accessToken").asString();
        Res r = call("GET", "/api/v1/calls/ice", t, null);
        assertEquals(200, r.status());
        JsonNode servers = r.body().path("iceServers");
        assertTrue(servers.size() >= 1);
        assertTrue(servers.get(0).path("urls").get(0).asString().startsWith("stun:"));
        assertTrue(r.body().path("maxParticipants").asInt() >= 2);
        assertEquals(401, call("GET", "/api/v1/calls/ice", null, null).status());
    }

    @Test
    void turnCredentialsAreCoturnRestStyleAndExpire() throws Exception {
        VideoProps p = new VideoProps(4, List.of("stun:s.example:3478"), List.of("turn:t.example:3478"), "s3cret", 3600);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> servers = (List<Map<String, Object>>) IceServers.forUser(p, 42, 1_000_000_000L).get("iceServers");
        Map<String, Object> turn = servers.get(1);
        assertEquals("1003600:42", turn.get("username"), "expiry (unix seconds) : user id");
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec("s3cret".getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        assertEquals(Base64.getEncoder().encodeToString(mac.doFinal("1003600:42".getBytes(StandardCharsets.UTF_8))), turn.get("credential"));
        VideoProps noTurn = new VideoProps(4, List.of("stun:s.example:3478"), List.of("turn:t.example:3478"), "", 3600);
        assertEquals(1, ((List<?>) IceServers.forUser(noTurn, 42, 0).get("iceServers")).size(), "no secret, no TURN");
    }
}
