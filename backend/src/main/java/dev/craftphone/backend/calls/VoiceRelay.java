package dev.craftphone.backend.calls;

import dev.craftphone.backend.auth.TokenService;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /voice: forwards Opus packets between participants of a call (a selective forwarding relay; the server never decodes).
 * First frame (text): {"type":"auth","token":"...","callId":N}; the user must have joined that call.
 * Client -> server binary: [seq:u16][opus payload]. Server -> client binary: [senderUserId:i64][seq:u16][opus payload].
 * Muted participants' packets are dropped. Slow receivers lose packets instead of building up delay.
 */
@Component
public class VoiceRelay extends AbstractWebSocketHandler {
    static final int MAX_PAYLOAD = 1275;      // largest legal Opus packet
    static final int MAX_PACKETS_PER_SECOND = 100;
    private static final String UID = "uid", CALL = "call", WINDOW = "win", COUNT = "cnt";

    private final TokenService tokens;
    private final CallService calls;
    private final JsonMapper json;
    /** callId -> (userId -> session) */
    private final Map<Long, Map<Long, WebSocketSession>> rooms = new ConcurrentHashMap<>();

    public VoiceRelay(TokenService tokens, CallService calls, JsonMapper json) {
        this.tokens = tokens;
        this.calls = calls;
        this.json = json;
        calls.setRelay(this);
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
        if (calls.isMuted(callId, uid) || !calls.isJoined(callId, uid)) return;
        Map<Long, WebSocketSession> room = rooms.get(callId);
        if (room == null) return;
        ByteBuffer out = ByteBuffer.allocate(8 + len);
        out.putLong(uid).put(in.duplicate()).flip();
        for (Map.Entry<Long, WebSocketSession> e : room.entrySet()) {
            if (e.getKey() == uid) continue;
            try { if (e.getValue().isOpen()) e.getValue().sendMessage(new BinaryMessage(out.duplicate())); } catch (Exception ignored) { }
        }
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
