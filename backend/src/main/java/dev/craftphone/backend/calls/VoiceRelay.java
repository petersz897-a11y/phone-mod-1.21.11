package dev.craftphone.backend.calls;

import dev.craftphone.backend.auth.TokenService;
import dev.craftphone.backend.shared.SharedState;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /voice: forwards audio packets between participants of a call (a selective forwarding relay). The payload is an SFrame
 * (RFC 9605) the clients encrypted end to end; the server has no key for it and never looks inside.
 * First frame (text): {"type":"auth","token":"...","callId":N}; the user must have joined that call.
 * Client -> server binary: [seq:u16][payload]. Server -> client binary: [senderUserId:i64][seq:u16][payload].
 * Muted participants' packets are dropped. Slow receivers lose packets instead of building up delay.
 * Sockets stay on the replica they connected to; each packet is also published once on the shared audio channel so
 * participants connected to other replicas hear it (each replica forwards to its own sockets only). After a replica
 * restarts, its clients reconnect /voice (to any replica) and audio resumes: a short gap, not a seamless handover.
 * shortcut: every replica receives every call's audio; switch to one channel per call past a handful of replicas.
 */
@Component
public class VoiceRelay extends AbstractWebSocketHandler {
    static final int MAX_PAYLOAD = 1275 + 17 + 16; // largest legal Opus packet, SFrame header and tag
    static final int MAX_PACKETS_PER_SECOND = 100;
    private static final String UID = "uid", CALL = "call", WINDOW = "win", COUNT = "cnt";
    static final String AUDIO = "cp:audio";

    private final TokenService tokens;
    private final CallService calls;
    private final JsonMapper json;
    private final SharedState shared;
    private final long origin = ThreadLocalRandom.current().nextLong(); // tags this replica's published packets
    /** callId -> (userId -> session) */
    private final Map<Long, Map<Long, WebSocketSession>> rooms = new ConcurrentHashMap<>();

    public VoiceRelay(TokenService tokens, CallService calls, JsonMapper json, SharedState shared) {
        this.tokens = tokens;
        this.calls = calls;
        this.json = json;
        this.shared = shared;
        shared.subscribe(CallService.VOICE_CONTROL, this::control);
        shared.subscribe(AUDIO, this::remote);
    }

    @Override
    protected void handleTextMessage(WebSocketSession s, TextMessage message) {
        if (s.getAttributes().containsKey(UID)) return;
        JsonNode ev;
        try { ev = json.readTree(message.getPayload()); } catch (Exception e) { close(s, CloseStatus.BAD_DATA); return; }
        var session = tokens.resolveAccess(ev.path("token").asString(""));
        long callId = ev.path("callId").asLong(-1);
        if (session.isEmpty() || !calls.isJoined(callId, session.get().userId())) { close(s, CloseStatus.POLICY_VIOLATION.withReason("not in call")); return; }
        long uid = session.get().userId();
        s.getAttributes().put(UID, uid);
        s.getAttributes().put(CALL, callId);
        WebSocketSession wrapped = new ConcurrentWebSocketSessionDecorator(s, 1000, 64 * 1024, ConcurrentWebSocketSessionDecorator.OverflowStrategy.DROP);
        WebSocketSession old = rooms.computeIfAbsent(callId, k -> new ConcurrentHashMap<>()).put(uid, wrapped);
        if (old != null) close(old, CloseStatus.NORMAL.withReason("replaced"));
        try { wrapped.sendMessage(new TextMessage("{\"type\":\"ready\"}")); } catch (Exception ignored) {}
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession s, BinaryMessage message) {
        Object uidAttr = s.getAttributes().get(UID);
        if (uidAttr == null) { close(s, CloseStatus.POLICY_VIOLATION); return; }
        long uid = (Long) uidAttr, callId = (Long) s.getAttributes().get(CALL);
        ByteBuffer in = message.getPayload();
        int len = in.remaining();
        if (len < 3 || len > 2 + MAX_PAYLOAD || !allow(s)) return;
        if (!calls.canSpeak(callId, uid)) return;
        ByteBuffer out = ByteBuffer.allocate(8 + len);
        out.putLong(uid).put(in.duplicate()).flip();
        forward(callId, uid, out);
        ByteBuffer bridged = ByteBuffer.allocate(16 + out.remaining());
        bridged.putLong(origin).putLong(callId).put(out.duplicate());
        try { shared.publish(AUDIO, bridged.array()); } catch (RuntimeException e) { /* other replicas miss this packet; audio is loss-tolerant */ }
    }

    /** Sends [sender][seq][payload] to this replica's sockets in the call, except the sender's. */
    private void forward(long callId, long sender, ByteBuffer out) {
        Map<Long, WebSocketSession> room = rooms.get(callId);
        if (room == null) return;
        for (Map.Entry<Long, WebSocketSession> e : room.entrySet()) {
            if (e.getKey() == sender) continue;
            try { if (e.getValue().isOpen()) e.getValue().sendMessage(new BinaryMessage(out.duplicate())); } catch (Exception ignored) { }
        }
    }

    /** A packet published by another replica: [origin][callId][sender][seq][payload]. */
    private void remote(byte[] msg) {
        if (msg.length < 16 + 8 + 3) return;
        ByteBuffer b = ByteBuffer.wrap(msg);
        if (b.getLong() == origin) return; // already forwarded locally
        long callId = b.getLong();
        ByteBuffer out = b.slice();
        forward(callId, out.getLong(0), out);
    }

    /** "D call user": drop one participant's socket; "E call": close the call's sockets (sent by CallService on any replica). */
    private void control(byte[] msg) {
        String[] p = new String(msg, StandardCharsets.UTF_8).split(" ");
        try {
            if (p[0].equals("D") && p.length == 3) disconnect(Long.parseLong(p[1]), Long.parseLong(p[2]));
            else if (p[0].equals("E") && p.length == 2) closeCall(Long.parseLong(p[1]));
        } catch (NumberFormatException ignored) { }
    }

    /** Simple per-connection packet rate limit (one-second windows). */
    private static boolean allow(WebSocketSession s) {
        long now = System.currentTimeMillis() / 1000;
        Map<String, Object> a = s.getAttributes();
        if (!Long.valueOf(now).equals(a.get(WINDOW))) { a.put(WINDOW, now); a.put(COUNT, 0); }
        int c = (Integer) a.get(COUNT) + 1;
        a.put(COUNT, c);
        return c <= MAX_PACKETS_PER_SECOND;
    }

    @Override
    public void afterConnectionClosed(WebSocketSession s, CloseStatus status) {
        Object uid = s.getAttributes().get(UID), call = s.getAttributes().get(CALL);
        if (uid == null) return;
        Map<Long, WebSocketSession> room = rooms.get((Long) call);
        if (room != null) {
            room.computeIfPresent((Long) uid, (k, v) -> v.getId().equals(s.getId()) ? null : v);
            if (room.isEmpty()) rooms.remove((Long) call, room);
        }
    }

    void disconnect(long callId, long uid) {
        Map<Long, WebSocketSession> room = rooms.get(callId);
        if (room == null) return;
        WebSocketSession s = room.remove(uid);
        if (s != null) close(s, CloseStatus.NORMAL);
    }

    void closeCall(long callId) {
        Map<Long, WebSocketSession> room = rooms.remove(callId);
        if (room != null) room.values().forEach(s -> close(s, CloseStatus.NORMAL.withReason("call ended")));
    }

    private static void close(WebSocketSession s, CloseStatus st) { try { s.close(st); } catch (Exception ignored) {} }
}
