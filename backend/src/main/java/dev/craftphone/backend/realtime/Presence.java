package dev.craftphone.backend.realtime;

import dev.craftphone.backend.shared.SharedState;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/**
 * Live connections per user (one user may have several devices, on any replica). Sockets are held by the replica they
 * connected to; each one also has a lease in the shared state, renewed by a heartbeat, so a user is online while any
 * lease lives anywhere and a crashed replica's sessions expire on their own. Events are published once to the shared
 * channel and every replica delivers them to its own sockets, so each socket gets each event exactly once.
 * Events are a convenience on top of the database: everything important is stored first, and clients re-fetch what
 * they missed after reconnecting.
 */
@Component
public class Presence {
    private static final Logger LOG = LoggerFactory.getLogger(Presence.class);
    public static final String EVENTS = "cp:events";
    private static final String ONLINE = "cp:online";
    private static final long ACTIVITY_TTL_MS = TimeUnit.DAYS.toMillis(1);

    private final Map<Long, Set<WebSocketSession>> sessions = new ConcurrentHashMap<>(); // this replica's sockets
    private final JsonMapper json;
    private final SharedState shared;
    private final long leaseMs;
    private final List<LongConsumer> expiredListeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "presence-heartbeat");
        t.setDaemon(true);
        return t;
    });

    /** What the user's game reports about itself. Only meaningful while connected; never inferred from the connection alone. */
    public record Activity(boolean inMinecraft, boolean phoneOpen, String server, boolean holdingPhone) {
        public static final Activity NONE = new Activity(false, false, null, false);
    }

    public Presence(JsonMapper json, SharedState shared, @Value("${craftphone.presence.lease-ms:30000}") long leaseMs) {
        this.json = json;
        this.shared = shared;
        this.leaseMs = leaseMs;
        shared.subscribe(EVENTS, this::deliver);
        long beat = Math.max(100, leaseMs / 3);
        heartbeat.scheduleWithFixedDelay(this::beat, beat, beat, TimeUnit.MILLISECONDS);
    }

    /** Called (on one replica) when a user's last session vanished without a clean close, e.g. its replica crashed. */
    public void onExpired(LongConsumer listener) { expiredListeners.add(listener); }

    public Activity activity(long userId) {
        if (!isConnected(userId)) return Activity.NONE;
        return shared.get(activityKey(userId)).map(s -> json.readValue(s, Activity.class)).orElse(Activity.NONE);
    }

    /** Returns true if it changed. */
    public boolean setActivity(long userId, Activity a) {
        String next = json.writeValueAsString(a);
        String prev = shared.get(activityKey(userId)).orElse(null);
        shared.put(activityKey(userId), next, ACTIVITY_TTL_MS);
        return !next.equals(prev);
    }

    /** Users with at least one live connection on any replica (snapshot). */
    public Set<Long> connectedUsers() {
        return shared.leaseMembers(ONLINE).stream().map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
    }

    /** Returns true if this is the user's first live connection anywhere. */
    boolean add(long userId, WebSocketSession s) {
        sessions.compute(userId, (k, set) -> { // in one step, or a set that is just being removed would take it along
            Set<WebSocketSession> all = set == null ? ConcurrentHashMap.newKeySet() : set;
            all.add(s);
            return all;
        });
        int live = shared.leaseAdd(userKey(userId), leaseId(s), leaseMs);
        shared.leaseAdd(ONLINE, String.valueOf(userId), leaseMs);
        if (live == 1) shared.delete(activityKey(userId)); // a fresh start: never show a previous session's activity
        return live == 1;
    }

    /** Returns true if the user has no live connections left anywhere. */
    boolean remove(long userId, WebSocketSession s) {
        boolean[] had = {false};
        sessions.computeIfPresent(userId, (k, set) -> { had[0] = set.remove(s); return set.isEmpty() ? null : set; });
        if (!had[0]) return false;
        if (shared.leaseRemove(userKey(userId), leaseId(s)) > 0) return false;
        shared.leaseRemove(ONLINE, String.valueOf(userId));
        shared.delete(activityKey(userId));
        return true;
    }

    public boolean isConnected(long userId) {
        Set<WebSocketSession> s = sessions.get(userId);
        return s != null && !s.isEmpty() || !shared.leaseMembers(userKey(userId)).isEmpty();
    }

    public void send(long userId, String type, Object data) { sendAll(List.of(userId), type, data); }

    public void sendAll(Collection<Long> userIds, String type, Object data) {
        if (userIds.isEmpty()) return;
        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("type", type);
        ev.put("data", data);
        String ids = userIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        publish("E " + ids + "\n" + json.writeValueAsString(ev));
    }

    /** Closes the user's sockets on every replica. */
    public void closeAll(long userId) { publish("C " + userId); }

    /** Cuts the live connections (events and call audio) of one signed-out session, or of all but one. */
    public void closeSession(long userId, long sid) { publish("C " + userId + " only " + sid); }
    public void closeOthers(long userId, long sid) { publish("C " + userId + " but " + sid); }

    /** Whether a "C" frame of the event channel means this connection. */
    public static boolean closes(String frame, Object uid, Object sid) {
        String[] p = frame.strip().split(" ");
        if (!p[0].equals("C") || !p[1].equals(String.valueOf(uid))) return false;
        return p.length < 4 || p[3].equals(String.valueOf(sid)) == p[2].equals("only");
    }

    public int connections(long userId) { Set<WebSocketSession> s = sessions.get(userId); return s == null ? 0 : s.size(); }

    /** Within a transaction the events wait for its end: a phone that is told earlier would still read the old state. */
    private void publish(String frame) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { publishNow(frame); }
        });
        else publishNow(frame);
    }

    private void publishNow(String frame) {
        try {
            shared.publish(EVENTS, frame.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            LOG.warn("Event not published (clients will catch up on reconnect): {}", e.toString());
        }
    }

    /** Runs on every replica for every published frame; touches only this replica's sockets. */
    private void deliver(byte[] raw) {
        String frame = new String(raw, StandardCharsets.UTF_8);
        if (frame.startsWith("C ")) {
            Set<WebSocketSession> set = sessions.get(Long.parseLong(frame.strip().split(" ")[1]));
            if (set != null) for (WebSocketSession s : List.copyOf(set)) if (closes(frame, s.getAttributes().get(RealtimeHandler.UID), s.getAttributes().get(RealtimeHandler.SID)))
                try { s.close(); } catch (Exception ignored) { }
            return;
        }
        int nl = frame.indexOf('\n');
        if (!frame.startsWith("E ") || nl < 0) return;
        TextMessage msg = null;
        for (String id : frame.substring(2, nl).split(",")) {
            Set<WebSocketSession> set = sessions.get(Long.parseLong(id));
            if (set == null || set.isEmpty()) continue;
            if (msg == null) msg = new TextMessage(frame.substring(nl + 1));
            for (WebSocketSession s : set) {
                try {
                    if (s.isOpen()) s.sendMessage(msg);
                } catch (Exception e) {
                    LOG.debug("Dropping event for user {}: {}", id, e.toString());
                }
            }
        }
    }

    /** Renews this replica's leases and reports users whose leases all ran out (their replica died). */
    private void beat() {
        try {
            for (Map.Entry<Long, Set<WebSocketSession>> e : sessions.entrySet()) {
                boolean any = false;
                for (WebSocketSession s : e.getValue()) {
                    if (!s.isOpen() || !Outbox.alive(s, 2 * leaseMs)) continue; // gone without a word: no longer online
                    shared.leaseAdd(userKey(e.getKey()), leaseId(s), leaseMs);
                    any = true;
                }
                if (any) shared.leaseAdd(ONLINE, String.valueOf(e.getKey()), leaseMs);
            }
            for (String m : shared.leaseExpired(ONLINE)) {
                if (!shared.leaseClaimExpired(ONLINE, m)) continue; // another replica handles it
                long uid = Long.parseLong(m);
                if (isConnected(uid)) continue; // still connected somewhere; that replica's next beat re-adds it
                shared.delete(activityKey(uid));
                for (LongConsumer l : expiredListeners) l.accept(uid);
            }
        } catch (RuntimeException e) {
            LOG.warn("Presence heartbeat failed: {}", e.toString());
        }
    }

    @PreDestroy
    void stop() { heartbeat.shutdownNow(); }

    private String leaseId(WebSocketSession s) { return shared.instanceId() + "/" + s.getId(); }

    private static String userKey(long userId) { return "cp:presence:" + userId; }

    private static String activityKey(long userId) { return "cp:activity:" + userId; }
}
