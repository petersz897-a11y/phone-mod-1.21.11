package dev.craftphone.backend.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live connections per user (one user may have several devices). Events are a convenience on top of the
 * database: everything important is stored first, and clients re-fetch what they missed after reconnecting.
 */
@Component
public class Presence {
    private static final Logger LOG = LoggerFactory.getLogger(Presence.class);
    private final Map<Long, Set<WebSocketSession>> sessions = new ConcurrentHashMap<>();
    private final JsonMapper json;

    public Presence(JsonMapper json) { this.json = json; }

    /** Returns true if this is the user's first live connection. */
    boolean add(long userId, WebSocketSession s) {
        Set<WebSocketSession> set = sessions.computeIfAbsent(userId, k -> ConcurrentHashMap.newKeySet());
        set.add(s);
        return set.size() == 1;
    }

    /** Returns true if the user has no live connections left. */
    boolean remove(long userId, WebSocketSession s) {
        Set<WebSocketSession> set = sessions.get(userId);
        if (set == null) return false;
        set.remove(s);
        if (set.isEmpty()) { sessions.remove(userId, set); return true; }
        return false;
    }

    public boolean isConnected(long userId) {
        Set<WebSocketSession> s = sessions.get(userId);
        return s != null && !s.isEmpty();
    }

    public void send(long userId, String type, Object data) {
        Set<WebSocketSession> set = sessions.get(userId);
        if (set == null || set.isEmpty()) return;
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", type);
        ev.put("data", data);
        TextMessage msg = new TextMessage(json.writeValueAsString(ev));
        for (WebSocketSession s : set) {
            try {
                if (s.isOpen()) s.sendMessage(msg);
            } catch (Exception e) {
                LOG.debug("Dropping event for user {}: {}", userId, e.toString());
            }
        }
    }

    public void sendAll(Collection<Long> userIds, String type, Object data) {
        for (Long id : userIds) send(id, type, data);
    }

    public void closeAll(long userId) {
        Set<WebSocketSession> set = sessions.remove(userId);
        if (set != null) for (WebSocketSession s : set) try { s.close(); } catch (Exception ignored) {}
    }
}
