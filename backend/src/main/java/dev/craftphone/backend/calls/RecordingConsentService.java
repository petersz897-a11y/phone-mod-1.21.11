package dev.craftphone.backend.calls;

import dev.craftphone.backend.realtime.Presence;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Consent for recording a call. WebSocket frames {"type":"call.recording.&lt;what&gt;","callId":N} with what =
 * request | consent | decline | started | stopped | withdrawn. Only users who have joined the call may send them,
 * and they are relayed only to users who have joined that call. "started" is refused until every other participant
 * consented; a decline ends the request; withdrawing, or someone new joining, stops a running recording.
 * Recordings themselves stay on the recorder's computer; the server only carries these signals and stores nothing.
 */
@Service
public class RecordingConsentService {
    private static final Set<String> TYPES = Set.of("request", "consent", "decline", "started", "stopped", "withdrawn");

    private static final class State {
        final long requester;
        final Set<Long> consented = new LinkedHashSet<>();
        boolean recording;
        State(long requester) { this.requester = requester; }
    }

    private final CallService calls;
    private final Presence presence;
    private final Map<Long, State> states = new HashMap<>(); // guarded by this

    public RecordingConsentService(CallService calls, Presence presence) {
        this.calls = calls;
        this.presence = presence;
        calls.onChange(this::callChanged);
    }

    public void handle(long uid, String type, long callId) {
        String what = type.substring("call.recording.".length());
        if (!TYPES.contains(what)) { error(uid, callId, "unknown_event"); return; }
        Set<Long> members = calls.joinedUsers(callId);
        if (!members.contains(uid)) { error(uid, callId, "not_in_call"); return; } // outsiders can neither send nor learn anything
        synchronized (this) {
            State s = states.get(callId);
            switch (what) {
                case "request" -> {
                    if (s != null && s.recording) { error(uid, callId, "already_recording"); return; }
                    states.put(callId, new State(uid));
                }
                case "consent" -> {
                    if (s == null || s.requester == uid) { error(uid, callId, "no_request"); return; }
                    s.consented.add(uid);
                }
                case "decline" -> {
                    if (s == null || s.requester == uid) { error(uid, callId, "no_request"); return; }
                    states.remove(callId);
                }
                case "started" -> {
                    if (s == null || s.requester != uid) { error(uid, callId, "no_request"); return; }
                    Set<Long> others = others(members, s.requester);
                    if (others.isEmpty()) { error(uid, callId, "nobody_to_ask"); return; }
                    if (!s.consented.containsAll(others)) { error(uid, callId, "consent_missing"); return; }
                    s.recording = true;
                }
                case "stopped" -> {
                    if (s == null || s.requester != uid) return;
                    states.remove(callId);
                }
                case "withdrawn" -> {
                    if (s == null || !s.consented.remove(uid)) { error(uid, callId, "nothing_to_withdraw"); return; }
                    s.recording = false;
                }
                default -> { }
            }
        }
        relay(callId, what, uid, members, null);
    }

    /** Membership changed: a newcomer hasn't agreed, so a running recording stops; a gone requester ends the request. */
    private void callChanged(long callId) {
        Set<Long> members = calls.joinedUsers(callId);
        String reason = null;
        synchronized (this) {
            State s = states.get(callId);
            if (s == null) return;
            if (members.isEmpty() || !members.contains(s.requester)) { states.remove(callId); reason = "requester_left"; }
            else {
                s.consented.retainAll(members);
                if (s.recording && !s.consented.containsAll(others(members, s.requester))) { s.recording = false; reason = "participant_joined"; }
            }
        }
        if (reason != null && !members.isEmpty()) relay(callId, "stopped", -1, members, reason);
    }

    private static Set<Long> others(Set<Long> members, long requester) {
        Set<Long> o = new LinkedHashSet<>(members);
        o.remove(requester);
        return o;
    }

    private void relay(long callId, String what, long userId, Set<Long> members, String reason) {
        Map<String, Object> data = new HashMap<>();
        data.put("callId", callId);
        data.put("userId", userId);
        data.put("participants", List.copyOf(members));
        if (reason != null) data.put("reason", reason);
        for (Long m : members) presence.send(m, "call.recording." + what, data);
    }

    private void error(long uid, long callId, String reason) {
        presence.send(uid, "call.recording.error", Map.of("callId", callId, "reason", reason));
    }
}
