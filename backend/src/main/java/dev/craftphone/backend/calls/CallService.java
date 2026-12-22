package dev.craftphone.backend.calls;

import dev.craftphone.backend.chat.ChatService;
import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Call signalling. A call belongs to a conversation; every member is invited. Live state is in memory (one backend
 * instance), and each start/join/leave/end is written to the calls tables for history. Audio flows through VoiceRelay.
 */
@Service
public class CallService {
    /** Live call state. Guarded by synchronizing on the instance. */
    static final class Call {
        final long id, conversationId, startedBy, createdAt;
        final boolean direct;
        boolean video;       // video call: media peer-to-peer over WebRTC, audio still through VoiceRelay
        int limit;           // max participants for this call
        final Set<Long> invited;
        final Set<Long> joined = new LinkedHashSet<>();
        final Set<Long> muted = new LinkedHashSet<>();
        /** Shared secret for joined participants: lets a Minecraft server group exactly this call's players (Simple Voice Chat). */
        final String routeKey = randomKey();
        long answeredAt;
        boolean ended;

        Call(long id, long conversationId, long startedBy, boolean direct, Set<Long> invited, long createdAt) {
            this.id = id; this.conversationId = conversationId; this.startedBy = startedBy; this.direct = direct;
            this.invited = invited; this.createdAt = createdAt;
        }
    }

    private final Map<Long, Call> calls = new ConcurrentHashMap<>();
    private final JdbcClient db;
    private final ChatService chat;
    private final UserService users;
    private final Presence presence;
    private final Props props;
    private VoiceRelay relay;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "call-timeouts");
        t.setDaemon(true);
        return t;
    });

    public CallService(JdbcClient db, ChatService chat, UserService users, Presence presence, Props props) {
        this.db = db; this.chat = chat; this.users = users; this.presence = presence; this.props = props;
    }

    void setRelay(VoiceRelay relay) { this.relay = relay; }

    Call require(long callId) {
        Call c = calls.get(callId);
        if (c == null) throw ApiException.notFound("Call");
        return c;
    }

    /** True if the user has joined this live call (used by the audio relay). */
    public boolean isJoined(long callId, long uid) {
        Call c = calls.get(callId);
        if (c == null) return false;
        synchronized (c) { return !c.ended && c.joined.contains(uid); }
    }

    public boolean isMuted(long callId, long uid) {
        Call c = calls.get(callId);
        if (c == null) return true;
        synchronized (c) { return c.muted.contains(uid); }
    }

    public Map<String, Object> start(long uid, long conversationId) { return start(uid, conversationId, false, props.maxCallParticipants()); }

    /** Starts (or joins) the conversation's call. Video calls have their own, usually smaller, participant limit. */
    public Map<String, Object> start(long uid, long conversationId, boolean video, int limit) {
        String type = db.sql("SELECT type FROM conversations WHERE id = ?").param(conversationId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Conversation"));
        chat.role(conversationId, uid); // membership
        List<Long> members = chat.members(conversationId);
        boolean direct = type.equals("direct");
        if (direct) for (Long m : members) if (m != uid && (!users.areFriends(uid, m) || users.blockedEitherWay(uid, m)))
            throw ApiException.forbidden("not_friends", "You can only call friends");
        if (members.size() > limit && !direct)
            throw ApiException.badRequest("too_many_members", (video ? "Video calls" : "Group calls") + " are limited to " + limit + " people");
        for (Call existing : calls.values()) {
            if (existing.conversationId == conversationId && !existing.ended) return join(uid, existing.id); // already ringing or active
        }
        long now = System.currentTimeMillis();
        db.sql("INSERT INTO calls (conversation_id, started_by, status, created_at) VALUES (?, ?, 'ringing', ?)").params(conversationId, uid, now).update();
        long id = db.sql("SELECT MAX(id) FROM calls WHERE conversation_id = ?").param(conversationId).query(Long.class).single();
        Call c = new Call(id, conversationId, uid, direct, new LinkedHashSet<>(members), now);
        c.video = video;
        c.limit = limit;
        calls.put(id, c);
        synchronized (c) { addJoined(c, uid, now); }
        Map<String, Object> json = json(c);
        for (Long m : members) if (m != uid) presence.send(m, "call.incoming", json);
        presence.send(uid, "call.updated", json); // the caller's other devices
        timer.schedule(() -> ringTimeout(id), props.callRingSeconds(), TimeUnit.SECONDS);
        return json;
    }

    private void ringTimeout(long id) {
        Call c = calls.get(id);
        if (c == null) return;
        synchronized (c) {
            if (c.ended || c.answeredAt != 0) return;
        }
        end(c, "missed");
    }

    public Map<String, Object> join(long uid, long callId) {
        Call c = require(callId);
        long now = System.currentTimeMillis();
        synchronized (c) {
            if (c.ended) throw ApiException.conflict("call_ended", "The call has ended");
            if (!c.invited.contains(uid)) throw ApiException.notFound("Call");
            if (c.joined.contains(uid)) return json(c);
            if (c.joined.size() >= c.limit) throw ApiException.conflict("call_full", "The call is full");
            addJoined(c, uid, now);
            if (c.answeredAt == 0 && c.joined.size() >= 2) {
                c.answeredAt = now;
                db.sql("UPDATE calls SET status = 'active', answered_at = ? WHERE id = ?").params(now, c.id).update();
            }
        }
        broadcast(c, "call.updated");
        return json(c);
    }

    private void addJoined(Call c, long uid, long now) {
        c.joined.add(uid);
        int n = db.sql("UPDATE call_participants SET left_at = NULL WHERE call_id = ? AND user_id = ?").params(c.id, uid).update();
        if (n == 0) db.sql("INSERT INTO call_participants (call_id, user_id, joined_at) VALUES (?, ?, ?)").params(c.id, uid, now).update();
    }

    public void decline(long uid, long callId) {
        Call c = require(callId);
        boolean endIt;
        synchronized (c) {
            if (!c.invited.contains(uid) || c.joined.contains(uid)) throw ApiException.badRequest("invalid_request", "Nothing to decline");
            c.invited.remove(uid);
            // A direct call ends when the other person declines; a group call ends when nobody is left to answer.
            endIt = c.answeredAt == 0 && (c.direct || c.invited.size() <= c.joined.size());
        }
        if (endIt) end(c, "declined");
        else broadcast(c, "call.updated");
    }

    public void leave(long uid, long callId) {
        Call c = require(callId);
        String reason = null;
        synchronized (c) {
            if (!c.joined.remove(uid)) return;
            c.muted.remove(uid);
            db.sql("UPDATE call_participants SET left_at = ? WHERE call_id = ? AND user_id = ?").params(System.currentTimeMillis(), c.id, uid).update();
            if (c.answeredAt == 0 && uid == c.startedBy) reason = "cancelled";
            else if (c.answeredAt != 0 && c.joined.size() < 2) reason = "ended";
        }
        if (reason != null) end(c, reason);
        else broadcast(c, "call.updated");
        if (relay != null) relay.disconnect(callId, uid);
    }

    /** The call's route key, only for users who joined it. Clients give it to a CraftPhone server companion to prove call membership. */
    public Map<String, Object> routeKey(long uid, long callId) {
        Call c = require(callId);
        synchronized (c) {
            if (c.ended || !c.joined.contains(uid)) throw ApiException.forbidden("not_in_call", "You are not in this call");
            return Map.of("callId", c.id, "key", c.routeKey);
        }
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    static String randomKey() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return java.util.HexFormat.of().formatHex(b);
    }

    public Map<String, Object> setMuted(long uid, long callId, boolean muted) {
        Call c = require(callId);
        synchronized (c) {
            if (!c.joined.contains(uid)) throw ApiException.forbidden("not_in_call", "You are not in this call");
            if (muted) c.muted.add(uid); else c.muted.remove(uid);
        }
        broadcast(c, "call.updated");
        return json(c);
    }

    /** Called when a user's last live connection drops. After a grace period for reconnects, they leave their calls. */
    public void userWentOffline(long uid) {
        timer.schedule(() -> { if (!presence.isConnected(uid)) leaveAll(uid); }, 20, TimeUnit.SECONDS);
    }

    private void leaveAll(long uid) {
        for (Call c : calls.values()) {
            boolean in;
            synchronized (c) { in = c.joined.contains(uid); }
            if (in) leave(uid, c.id);
        }
    }

    void end(Call c, String reason) {
        synchronized (c) {
            if (c.ended) return;
            c.ended = true;
        }
        calls.remove(c.id);
        long now = System.currentTimeMillis();
        db.sql("UPDATE calls SET status = 'ended', end_reason = ?, ended_at = ? WHERE id = ?").params(reason, now, c.id).update();
        db.sql("UPDATE call_participants SET left_at = ? WHERE call_id = ? AND left_at IS NULL").params(now, c.id).update();
        presence.sendAll(new ArrayList<>(c.invited), "call.ended", Map.of("callId", c.id, "conversationId", c.conversationId, "reason", reason));
        if (relay != null) relay.closeCall(c.id);
        changed(c.id);
    }

    private void broadcast(Call c, String type) { presence.sendAll(new ArrayList<>(c.invited), type, json(c)); changed(c.id); }

    // ---- for call-recording consent (RecordingConsentService) ----
    private final List<java.util.function.LongConsumer> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Called with the call id after anyone joins, leaves or the call ends. */
    public void onChange(java.util.function.LongConsumer l) { listeners.add(l); }

    private void changed(long callId) { for (var l : listeners) l.accept(callId); }

    /** Who has joined a live call right now (empty when it has ended). */
    public Set<Long> joinedUsers(long callId) {
        Call c = calls.get(callId);
        if (c == null) return Set.of();
        synchronized (c) { return c.ended ? Set.of() : Set.copyOf(c.joined); }
    }

    Map<String, Object> json(Call c) {
        synchronized (c) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id);
            m.put("conversationId", c.conversationId);
            m.put("direct", c.direct);
            m.put("video", c.video);
            m.put("startedBy", users.summary(c.startedBy));
            List<Map<String, Object>> parts = new ArrayList<>();
            for (Long j : c.joined) parts.add(Map.of("user", users.summary(j), "muted", c.muted.contains(j)));
            m.put("participants", parts);
            m.put("invited", new ArrayList<>(c.invited));
            m.put("status", c.ended ? "ended" : c.answeredAt != 0 ? "active" : "ringing");
            m.put("createdAt", c.createdAt);
            m.put("answeredAt", c.answeredAt == 0 ? null : c.answeredAt);
            return m;
        }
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

    public List<Map<String, Object>> active(long uid) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Call c : calls.values()) {
            boolean invited;
            synchronized (c) { invited = c.invited.contains(uid) && !c.ended; }
            if (invited) out.add(json(c));
        }
        return out;
    }
}
