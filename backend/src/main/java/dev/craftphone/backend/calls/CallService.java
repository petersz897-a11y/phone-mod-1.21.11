package dev.craftphone.backend.calls;

import dev.craftphone.backend.chat.ChatService;
import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.shared.SharedState;
import dev.craftphone.backend.users.UserService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

/**
 * Call signalling. A call belongs to a conversation; every member is invited. The logical call (participants, ring
 * deadline, mute, who is away) lives in the shared state with a TTL, so any replica can serve it and a restarted
 * replica picks it up again; every change is a compare-and-set, so concurrent changes from several replicas never
 * lose updates or add a participant twice. A sweeper (one replica per tick) ends unanswered calls, removes joined
 * users who stayed offline longer than the grace period, keeps live calls' TTL fresh and closes out abandoned ones.
 * Each start/join/leave/end is also written to the calls tables as history. Audio flows through VoiceRelay.
 */
@Service
public class CallService {
    private static final Logger LOG = LoggerFactory.getLogger(CallService.class);
    static final String VOICE_CONTROL = "cp:voice-ctl";
    private static final String INDEX = "cp:calls", SWEEP_LOCK = "cp:calls:sweep", PENDING = "pending";
    private static final long CACHE_MS = 500, START_LOCK_MS = 10_000;
    private static final int CAS_ATTEMPTS = 100;

    /**
     * Logical call state, stored as JSON in the shared state. Immutable: each change makes a copy.
     * routeKey: shared secret for joined participants, lets a Minecraft server group exactly this call's players (Simple Voice Chat).
     */
    record CallState(long id, long conversationId, long startedBy, boolean direct, boolean video, int limit, long createdAt, long ringDeadline,
                     long answeredAt, boolean ended, List<Long> invited, List<Long> joined, List<Long> muted, Map<Long, Long> away, String routeKey) {
        CallState with(List<Long> invited, List<Long> joined, List<Long> muted, Map<Long, Long> away, long answeredAt, boolean ended) {
            return new CallState(id, conversationId, startedBy, direct, video, limit, createdAt, ringDeadline, answeredAt, ended,
                    List.copyOf(invited), List.copyOf(joined), List.copyOf(muted), Map.copyOf(away), routeKey);
        }

        String status() { return ended ? "ended" : answeredAt != 0 ? "active" : "ringing"; }
    }

    private record Change(CallState before, CallState after) {
        boolean changed() { return before != after; }
    }

    private record Cached(CallState state, long at) {}

    private final JdbcClient db;
    private final ChatService chat;
    private final UserService users;
    private final Presence presence;
    private final Props props;
    private final SharedState shared;
    private final JsonMapper json;
    private final long stateTtlMs, graceMs;
    private final Map<Long, Cached> cache = new ConcurrentHashMap<>();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "call-sweeper");
        t.setDaemon(true);
        return t;
    });
    private final long sweepMs;

    public CallService(JdbcClient db, ChatService chat, UserService users, Presence presence, Props props, SharedState shared, JsonMapper json,
                       @Value("${craftphone.calls.state-ttl-seconds:300}") long stateTtlSeconds,
                       @Value("${craftphone.calls.offline-grace-seconds:20}") long graceSeconds,
                       @Value("${craftphone.calls.sweep-ms:1000}") long sweepMs) {
        this.db = db; this.chat = chat; this.users = users; this.presence = presence; this.props = props; this.shared = shared; this.json = json;
        this.stateTtlMs = TimeUnit.SECONDS.toMillis(stateTtlSeconds);
        this.graceMs = TimeUnit.SECONDS.toMillis(graceSeconds);
        this.sweepMs = sweepMs;
        sweeper.scheduleWithFixedDelay(this::sweep, sweepMs, sweepMs, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() { sweeper.shutdownNow(); }

    // ---- shared state access ----

    private static String callKey(long id) { return "cp:call:" + id; }

    private static String convKey(long conversationId) { return "cp:call-conv:" + conversationId; }

    private CallState parse(String raw) { return json.readValue(raw, CallState.class); }

    Optional<CallState> load(long id) { return shared.get(callKey(id)).map(this::parse); }

    /** Applies fn with compare-and-set until it sticks. fn must be free of side effects; it may throw ApiException. */
    private Change mutate(long id, UnaryOperator<CallState> fn) {
        for (int i = 0; i < CAS_ATTEMPTS; i++) {
            String raw = shared.get(callKey(id)).orElseThrow(() -> ApiException.notFound("Call"));
            CallState before = parse(raw);
            CallState after = fn.apply(before);
            if (after == before) return new Change(before, before);
            if (shared.compareAndSet(callKey(id), raw, json.writeValueAsString(after), stateTtlMs)) {
                cache.remove(id);
                return new Change(before, after);
            }
        }
        throw ApiException.unavailable("The call is busy, try again");
    }

    private static List<Long> plus(List<Long> l, long v) {
        List<Long> out = new ArrayList<>(l);
        if (!out.contains(v)) out.add(v);
        return out;
    }

    private static List<Long> minus(List<Long> l, long v) { return l.stream().filter(x -> x != v).toList(); }

    private static Map<Long, Long> minus(Map<Long, Long> m, long k) {
        Map<Long, Long> out = new HashMap<>(m);
        out.remove(k);
        return out;
    }

    private CallState cached(long callId) {
        long now = System.currentTimeMillis();
        Cached c = cache.get(callId);
        if (c == null || now - c.at() > CACHE_MS) {
            c = new Cached(load(callId).orElse(null), now);
            cache.put(callId, c);
        }
        return c.state();
    }

    /** True if the user has joined this live call (checked fresh; used when an audio socket authenticates). */
    public boolean isJoined(long callId, long uid) {
        CallState c = load(callId).orElse(null);
        return c != null && !c.ended() && c.joined().contains(uid);
    }

    /** Per-packet check for the audio relay; may lag a change made on another replica by up to half a second. */
    public boolean canSpeak(long callId, long uid) {
        CallState c = cached(callId);
        return c != null && !c.ended() && c.joined().contains(uid) && !c.muted().contains(uid);
    }

    /** True while the call's state exists in the shared store (used by the cleanup job). */
    public boolean isLive(long callId) { return load(callId).filter(c -> !c.ended()).isPresent(); }

    // ---- signalling ----

    public Map<String, Object> start(long uid, long conversationId) { return start(uid, conversationId, false, props.maxCallParticipants()); }

    /** Starts (or joins) the conversation's call. Video calls (media peer-to-peer over WebRTC, audio still through
     * VoiceRelay) have their own, usually smaller, participant limit. */
    public Map<String, Object> start(long uid, long conversationId, boolean video, int limit) {
        String type = db.sql("SELECT type FROM conversations WHERE id = ?").param(conversationId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Conversation"));
        chat.role(conversationId, uid); // membership
        List<Long> members = chat.members(conversationId);
        boolean direct = type.equals("direct");
        if (direct) for (Long m : members) if (m != uid && (!users.areFriends(uid, m) || users.blockedEitherWay(uid, m)))
            throw ApiException.forbidden("not_friends", "You can only call friends");
        members.forEach(users::requirePerson);
        if (members.size() > limit && !direct)
            throw ApiException.badRequest("too_many_members", (video ? "Video calls" : "Group calls") + " are limited to " + limit + " people");

        // One call per conversation, even when two replicas get a start at the same moment.
        String convKey = convKey(conversationId);
        boolean locked = false;
        for (int i = 0; i < 200 && !locked; i++) {
            Optional<String> cur = shared.get(convKey);
            if (cur.isEmpty()) { locked = shared.putIfAbsent(convKey, PENDING, START_LOCK_MS); continue; }
            if (cur.get().equals(PENDING)) { pause(); continue; }
            long existing = Long.parseLong(cur.get());
            if (load(existing).filter(c -> !c.ended()).isPresent()) return join(uid, existing); // already ringing or active
            shared.compareAndSet(convKey, cur.get(), null, 0); // points at a finished call
        }
        if (!locked) throw ApiException.unavailable("Could not start the call, try again");
        long id = 0;
        try {
            long now = System.currentTimeMillis();
            db.sql("INSERT INTO calls (conversation_id, started_by, status, created_at) VALUES (?, ?, 'ringing', ?)").params(conversationId, uid, now).update();
            id = db.sql("SELECT MAX(id) FROM calls WHERE conversation_id = ?").param(conversationId).query(Long.class).single();
            CallState c = new CallState(id, conversationId, uid, direct, video, limit, now, now + TimeUnit.SECONDS.toMillis(props.callRingSeconds()), 0, false,
                    List.copyOf(members), List.of(uid), List.of(), Map.of(), randomKey());
            shared.put(callKey(id), json.writeValueAsString(c), stateTtlMs);
            shared.leaseAdd(INDEX, String.valueOf(id), stateTtlMs);
            shared.put(convKey, String.valueOf(id), stateTtlMs);
            recordJoin(id, uid, now);
            Map<String, Object> out = json(c);
            for (Long m : members) if (m != uid) presence.send(m, "call.incoming", out);
            presence.send(uid, "call.updated", out); // the caller's other devices
            return out;
        } catch (RuntimeException e) {
            shared.compareAndSet(convKey, PENDING, null, 0);
            if (id != 0) end(id, "failed"); // or it would go on ringing without a caller
            throw e;
        }
    }

    private static void pause() {
        try { Thread.sleep(25); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw ApiException.unavailable("Interrupted"); }
    }

    /** Joins, or rejoins after a reconnect: joining a call you are already in returns it unchanged (no duplicate participant). */
    public Map<String, Object> join(long uid, long callId) {
        long now = System.currentTimeMillis();
        Change ch = mutate(callId, now0 -> {
            CallState s = now0;
            if (s.ended()) throw ApiException.conflict("call_ended", "The call has ended");
            if (!s.invited().contains(uid)) { // declined before, or new in the group: may still join while it runs
                if (s.direct() || !chat.members(s.conversationId()).contains(uid)) throw ApiException.notFound("Call");
                s = s.with(plus(s.invited(), uid), s.joined(), s.muted(), s.away(), s.answeredAt(), false);
            }
            if (s.joined().contains(uid)) return s.away().containsKey(uid) ? s.with(s.invited(), s.joined(), s.muted(), minus(s.away(), uid), s.answeredAt(), false) : s;
            if (s.joined().size() >= s.limit()) throw ApiException.conflict("call_full", "The call is full");
            List<Long> joined = plus(s.joined(), uid);
            long answered = s.answeredAt() == 0 && joined.size() >= 2 ? now : s.answeredAt();
            return s.with(s.invited(), joined, s.muted(), minus(s.away(), uid), answered, false);
        });
        if (ch.changed() && !ch.before().joined().contains(uid)) {
            recordJoin(callId, uid, now);
            if (ch.before().answeredAt() == 0 && ch.after().answeredAt() != 0)
                db.sql("UPDATE calls SET status = 'active', answered_at = ? WHERE id = ?").params(ch.after().answeredAt(), callId).update();
            broadcast(ch.after(), "call.updated");
        }
        return json(ch.after());
    }

    private void recordJoin(long callId, long uid, long now) {
        int n = db.sql("UPDATE call_participants SET left_at = NULL WHERE call_id = ? AND user_id = ?").params(callId, uid).update();
        if (n == 0) db.sql("INSERT INTO call_participants (call_id, user_id, joined_at) VALUES (?, ?, ?)").params(callId, uid, now).update();
    }

    public void decline(long uid, long callId) {
        Change ch = mutate(callId, s -> {
            if (s.ended() || !s.invited().contains(uid) || s.joined().contains(uid)) throw ApiException.badRequest("invalid_request", "Nothing to decline");
            return s.with(minus(s.invited(), uid), s.joined(), s.muted(), s.away(), s.answeredAt(), false);
        });
        CallState s = ch.after();
        // A direct call ends when the other person declines; a group call ends when nobody is left to answer.
        if (s.answeredAt() == 0 && (s.direct() || s.invited().size() <= s.joined().size())) end(callId, "declined");
        else broadcast(s, "call.updated");
    }

    public void leave(long uid, long callId) {
        Change ch = mutate(callId, s -> s.ended() || !s.joined().contains(uid) ? s
                : s.with(s.invited(), minus(s.joined(), uid), minus(s.muted(), uid), minus(s.away(), uid), s.answeredAt(), false));
        if (!ch.changed()) return;
        db.sql("UPDATE call_participants SET left_at = ? WHERE call_id = ? AND user_id = ?").params(System.currentTimeMillis(), callId, uid).update();
        CallState s = ch.after();
        String reason = null;
        if (s.answeredAt() == 0 && uid == s.startedBy()) reason = "cancelled";
        else if (s.answeredAt() != 0 && s.joined().size() < 2) reason = "ended";
        if (reason != null) end(callId, reason);
        else broadcast(s, "call.updated");
        voiceControl("D " + callId + " " + uid);
    }

    /** The call's route key, only for users who joined it. Clients give it to a CraftPhone server companion to prove call membership. */
    public Map<String, Object> routeKey(long uid, long callId) {
        CallState c = load(callId).orElseThrow(() -> ApiException.notFound("Call"));
        if (c.ended() || !c.joined().contains(uid)) throw ApiException.forbidden("not_in_call", "You are not in this call");
        return Map.of("callId", c.id(), "key", c.routeKey());
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    static String randomKey() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return java.util.HexFormat.of().formatHex(b);
    }

    public Map<String, Object> setMuted(long uid, long callId, boolean muted) {
        Change ch = mutate(callId, s -> {
            if (s.ended() || !s.joined().contains(uid)) throw ApiException.forbidden("not_in_call", "You are not in this call");
            if (s.muted().contains(uid) == muted) return s;
            return s.with(s.invited(), s.joined(), muted ? plus(s.muted(), uid) : minus(s.muted(), uid), s.away(), s.answeredAt(), false);
        });
        if (ch.changed()) broadcast(ch.after(), "call.updated");
        return json(ch.after());
    }

    /** Takes a user out of every live call (account deletion). */
    public void removeUser(long uid) {
        for (CallState s : liveCalls()) {
            try {
                if (s.joined().contains(uid)) leave(uid, s.id());
                else if (s.invited().contains(uid)) decline(uid, s.id());
            } catch (ApiException e) {
                LOG.debug("Call {} changed while removing user {}: {}", s.id(), uid, e.getMessage());
            }
        }
    }

    /** Ends the call once: only the replica whose compare-and-set marks it ended writes history and notifies. */
    void end(long callId, String reason) {
        Change ch;
        try {
            ch = mutate(callId, s -> s.ended() ? s : s.with(s.invited(), s.joined(), s.muted(), s.away(), s.answeredAt(), true));
        } catch (ApiException e) {
            return; // already gone
        }
        if (!ch.changed()) return;
        CallState c = ch.after();
        long now = System.currentTimeMillis();
        db.sql("UPDATE calls SET status = 'ended', end_reason = ?, ended_at = ? WHERE id = ?").params(reason, now, callId).update();
        db.sql("UPDATE call_participants SET left_at = ? WHERE call_id = ? AND left_at IS NULL").params(now, callId).update();
        shared.delete(callKey(callId));
        shared.compareAndSet(convKey(c.conversationId()), String.valueOf(callId), null, 0);
        shared.leaseRemove(INDEX, String.valueOf(callId));
        presence.sendAll(c.invited(), "call.ended", Map.of("callId", callId, "conversationId", c.conversationId(), "reason", reason));
        voiceControl("E " + callId);
        changed(callId);
    }

    /** Tells every replica's audio relay to drop a participant ("D call user") or a whole call ("E call"). */
    private void voiceControl(String msg) {
        try { shared.publish(VOICE_CONTROL, msg.getBytes(StandardCharsets.UTF_8)); }
        catch (RuntimeException e) { LOG.warn("Voice control message lost ({}): {}", msg, e.toString()); }
    }

    private void broadcast(CallState c, String type) { presence.sendAll(c.invited(), type, json(c)); changed(c.id()); }

    // ---- for call-recording consent (RecordingConsentService) ----
    private final List<java.util.function.LongConsumer> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Called on the replica that made the change, with the call id, after anyone joins, leaves or the call ends. */
    public void onChange(java.util.function.LongConsumer l) { listeners.add(l); }

    private void changed(long callId) {
        for (var l : listeners) {
            try { l.accept(callId); } catch (RuntimeException e) { LOG.warn("Call change listener failed for call {}: {}", callId, e.toString()); }
        }
    }

    /** Who has joined a live call right now (empty when it has ended or doesn't exist). */
    public java.util.Set<Long> joinedUsers(long callId) {
        return load(callId).filter(c -> !c.ended()).map(c -> (java.util.Set<Long>) new java.util.LinkedHashSet<>(c.joined())).orElse(java.util.Set.of());
    }

    Map<String, Object> json(CallState c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("conversationId", c.conversationId());
        m.put("direct", c.direct());
        m.put("video", c.video());
        m.put("startedBy", users.exists(c.startedBy()) ? users.summary(c.startedBy()) : null);
        List<Map<String, Object>> parts = new ArrayList<>();
        for (Long j : c.joined()) if (users.exists(j)) parts.add(Map.of("user", users.summary(j), "muted", c.muted().contains(j)));
        m.put("participants", parts);
        m.put("invited", c.invited());
        m.put("status", c.status());
        m.put("createdAt", c.createdAt());
        m.put("answeredAt", c.answeredAt() == 0 ? null : c.answeredAt());
        return m;
    }

    /** Recent calls in the user's conversations; "missed" means someone else started it and the user never joined. */
    public List<Map<String, Object>> history(long uid) {
        return db.sql("SELECT c.* FROM calls c JOIN conversation_members m ON m.conversation_id = c.conversation_id "
                        + "WHERE m.user_id = ? ORDER BY c.created_at DESC LIMIT 50").param(uid).query().listOfRows().stream().map(r -> {
            long id = ((Number) r.get("id")).longValue();
            Long starter = r.get("started_by") == null ? null : ((Number) r.get("started_by")).longValue();
            boolean joined = db.sql("SELECT COUNT(*) FROM call_participants WHERE call_id = ? AND user_id = ?").params(id, uid).query(Long.class).single() > 0;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("conversationId", r.get("conversation_id"));
            m.put("startedBy", starter == null ? null : users.summary(starter));
            m.put("outgoing", starter != null && starter == uid);
            m.put("missed", !joined);
            m.put("status", r.get("status"));
            m.put("endReason", r.get("end_reason"));
            m.put("createdAt", r.get("created_at"));
            Object a = r.get("answered_at"), e = r.get("ended_at");
            m.put("durationMs", a != null && e != null ? ((Number) e).longValue() - ((Number) a).longValue() : 0);
            return m;
        }).toList();
    }

    /** Live calls the user is invited to, from any replica. shortcut: scans all live calls; add a per-user index past a few thousand calls. */
    public List<Map<String, Object>> active(long uid) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CallState c : liveCalls()) if (c.invited().contains(uid)) out.add(json(c));
        return out;
    }

    private List<CallState> liveCalls() {
        List<CallState> out = new ArrayList<>();
        for (String m : shared.leaseMembers(INDEX)) load(Long.parseLong(m)).filter(c -> !c.ended()).ifPresent(out::add);
        return out;
    }

    // ---- sweeper ----

    private void sweep() {
        try {
            if (!shared.putIfAbsent(SWEEP_LOCK, shared.instanceId(), sweepMs)) return; // another replica sweeps this tick
            long now = System.currentTimeMillis();
            cache.values().removeIf(c -> now - c.at() > CACHE_MS);
            for (String m : shared.leaseExpired(INDEX)) if (shared.leaseClaimExpired(INDEX, m)) abandon(Long.parseLong(m));
            for (String m : shared.leaseMembers(INDEX)) {
                try { sweepCall(Long.parseLong(m), now); }
                catch (ApiException e) { LOG.debug("Call {} changed during sweep: {}", m, e.getMessage()); }
            }
        } catch (RuntimeException e) {
            LOG.warn("Call sweep failed: {}", e.toString());
        }
    }

    private void sweepCall(long id, long now) {
        Optional<String> raw = shared.get(callKey(id));
        if (raw.isEmpty()) {
            shared.leaseRemove(INDEX, String.valueOf(id));
            abandon(id);
            return;
        }
        CallState s = parse(raw.get());
        if (s.ended()) return;
        if (s.answeredAt() == 0 && now >= s.ringDeadline()) { end(id, "missed"); return; }

        Map<Long, Long> away = new HashMap<>();
        for (Long j : s.joined()) if (!presence.isConnected(j)) away.put(j, s.away().getOrDefault(j, now));
        if (!away.equals(s.away())) {
            s = mutate(id, cur -> {
                if (cur.ended()) return cur;
                Map<Long, Long> a = new HashMap<>(away);
                a.keySet().retainAll(cur.joined());
                return a.equals(cur.away()) ? cur : cur.with(cur.invited(), cur.joined(), cur.muted(), a, cur.answeredAt(), false);
            }).after();
        }
        for (Map.Entry<Long, Long> e : s.away().entrySet()) {
            if (now - e.getValue() < graceMs) continue;
            LOG.info("User {} left call {}: offline for more than {} s", e.getKey(), id, graceMs / 1000);
            leave(e.getKey(), id);
        }
        // Keep a running call's state alive; it expires stateTtl after the last replica stopped sweeping.
        shared.get(callKey(id)).ifPresent(r -> shared.compareAndSet(callKey(id), r, r, stateTtlMs));
        String conv = convKey(s.conversationId());
        shared.get(conv).filter(v -> v.equals(String.valueOf(id))).ifPresent(v -> shared.compareAndSet(conv, v, v, stateTtlMs));
        shared.leaseAdd(INDEX, String.valueOf(id), stateTtlMs);
    }

    /** The shared state of a call vanished (every replica was down longer than its TTL, or Redis lost it): close its record. */
    private boolean abandon(long id) {
        long now = System.currentTimeMillis();
        int n = db.sql("UPDATE calls SET status = 'ended', end_reason = 'failed', ended_at = ? WHERE id = ? AND status <> 'ended'").params(now, id).update();
        db.sql("UPDATE call_participants SET left_at = ? WHERE call_id = ? AND left_at IS NULL").params(now, id).update();
        if (n > 0) LOG.info("Call {} was abandoned and is closed as failed", id);
        return n > 0;
    }

    /** Closes the history row of a call that is not live anywhere (cleanup job). Returns true if a row was closed. */
    public boolean closeIfAbandoned(long id) { return !isLive(id) && abandon(id); }
}
