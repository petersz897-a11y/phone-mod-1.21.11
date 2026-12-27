package dev.craftphone.backend.realtime;

import dev.craftphone.backend.auth.TokenService;
import dev.craftphone.backend.users.UserService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PongMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * /ws protocol: the first frame must be {"type":"auth","token":"<access token>"} within 10 seconds; the token
 * stays out of URLs and logs. Then the server sends {"type":"ready"} and pushes events. Client frames: typing, ping,
 * activity ({"inMinecraft":bool,"phoneOpen":bool,"server":"host"|null,"holdingPhone":bool}).
 */
@Component
public class RealtimeHandler extends TextWebSocketHandler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RealtimeHandler.class);
    static final String UID = "uid", SID = "sid";
    private static final int MAX_CONNECTIONS = 20, FRAMES_PER_TEN_SECONDS = 100;
    private final TokenService tokens;
    private final Presence presence;
    private final UserService users;
    private final JdbcClient db;
    private final JsonMapper json;
    private final dev.craftphone.backend.calls.RecordingConsentService recording;
    private final Map<String, WebSocketSession> wrapped = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ws-auth-timeout");
        t.setDaemon(true);
        return t;
    });

    public RealtimeHandler(TokenService tokens, Presence presence, UserService users, JdbcClient db, JsonMapper json,
                           @org.springframework.context.annotation.Lazy dev.craftphone.backend.calls.RecordingConsentService recording) {
        this.recording = recording;
        this.tokens = tokens;
        this.presence = presence;
        this.users = users;
        this.db = db;
        this.json = json;
        // A replica died with this user's last session: tell friends they went offline (runs on one replica only).
        presence.onExpired(uid -> broadcastPresence(uid, false));
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        WebSocketSession s = new Outbox(raw, 1000, false);
        wrapped.put(raw.getId(), s);
        timer.schedule(() -> {
            if (raw.isOpen() && raw.getAttributes().get(UID) == null) close(raw, CloseStatus.POLICY_VIOLATION.withReason("auth timeout"));
        }, 10, TimeUnit.SECONDS);
    }

    @Override
    protected void handlePongMessage(WebSocketSession raw, PongMessage message) { Outbox.heard(raw); }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        Outbox.heard(raw);
        if (message.getPayloadLength() > 4096) { close(raw, CloseStatus.TOO_BIG_TO_PROCESS); return; }
        JsonNode ev;
        try { ev = json.readTree(message.getPayload()); } catch (Exception e) { close(raw, CloseStatus.BAD_DATA); return; }
        String type = ev.path("type").asString("");
        Object uidAttr = raw.getAttributes().get(UID);
        if (uidAttr == null) {
            if (!type.equals("auth")) { close(raw, CloseStatus.POLICY_VIOLATION.withReason("auth first")); return; }
            var session = tokens.resolveAccess(ev.path("token").asString(""));
            if (session.isEmpty()) { close(raw, CloseStatus.POLICY_VIOLATION.withReason("bad token")); return; }
            long uid = session.get().userId();
            if (presence.connections(uid) >= MAX_CONNECTIONS) { close(raw, CloseStatus.POLICY_VIOLATION.withReason("too many connections")); return; }
            raw.getAttributes().put(SID, session.get().id());
            raw.getAttributes().put(UID, uid);
            WebSocketSession s = wrapped.get(raw.getId());
            boolean first = presence.add(uid, s);
            send(s, Map.of("type", "ready", "data", Map.of("userId", uid)));
            if (first) broadcastPresence(uid, true);
            return;
        }
        if (!Outbox.allow(raw, FRAMES_PER_TEN_SECONDS, 10_000)) return;
        long uid = (Long) uidAttr;
        switch (type) {
            case "typing" -> {
                long conv = ev.path("conversationId").asLong(-1);
                List<Long> members = db.sql("SELECT user_id FROM conversation_members WHERE conversation_id = ?").param(conv).query(Long.class).list();
                if (!members.contains(uid)) return;
                for (Long m : members) if (m != uid) presence.send(m, "typing", Map.of("conversationId", conv, "userId", uid));
            }
            case "ping" -> send(wrapped.get(raw.getId()), Map.of("type", "pong"));
            case "activity" -> {
                String server = ev.path("server").asString("").strip();
                if (server.isEmpty() || server.length() > 64 || !server.matches("[A-Za-z0-9._:\\- ]+")) server = null;
                boolean inGame = ev.path("inMinecraft").asBoolean(false);
                var a = new Presence.Activity(inGame, ev.path("phoneOpen").asBoolean(false), inGame ? server : null,
                        inGame && ev.path("holdingPhone").asBoolean(false));
                if (presence.setActivity(uid, a)) broadcastPresence(uid, true);
            }
            default -> { if (type.startsWith("call.recording.")) recording.handle(uid, type, ev.path("callId").asLong(-1)); }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        WebSocketSession s = wrapped.remove(raw.getId());
        Object uid = raw.getAttributes().get(UID);
        if (uid == null || s == null) return;
        try {
            if (presence.remove((Long) uid, s)) broadcastPresence((Long) uid, false);
        } catch (RuntimeException e) {
            // Shutting down (database or shared store already closed): the session's lease simply expires.
            LOG.debug("Presence cleanup skipped for user {}: {}", uid, e.toString());
        }
    }

    /** Tells friends about a change, showing each of them only what the user's privacy settings allow. */
    public void broadcastPresence(long uid, boolean online) {
        for (Long friend : users.friendIds(uid)) presence.send(friend, "presence", users.presenceView(friend, uid));
    }

    private void send(WebSocketSession s, Object payload) {
        try { if (s != null && s.isOpen()) s.sendMessage(new TextMessage(json.writeValueAsString(payload))); } catch (Exception ignored) {}
    }

    private static void close(WebSocketSession s, CloseStatus st) { try { s.close(st); } catch (Exception ignored) {} }
}
