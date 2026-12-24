package dev.craftphone.backend.calls;

import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.shared.SharedState;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Consent for recording a call. WebSocket frames {"type":"call.recording.&lt;what&gt;","callId":N} with what =
 * request | consent | decline | started | stopped | withdrawn. Only users who have joined the call may send them,
 * and they are relayed only to users who have joined that call. "started" is refused until every other participant
 * consented; a decline ends the request; withdrawing, or someone new joining, stops a running recording.
 * The consent state lives in the shared store (compare-and-set), so it holds across backend replicas like the call
 * state does. Recordings themselves stay on the recorder's computer; the server only carries these signals.
 */
@Service
public class RecordingConsentService {
    private static final Set<String> TYPES = Set.of("request", "consent", "decline", "started", "stopped", "withdrawn");
    private static final long TTL_MS = 12 * 3600_000L; // longer than any call; removed when the call ends

    /** requester|recording(0/1)|consented ids. Immutable. */
    record State(long requester, boolean recording, Set<Long> consented) {
        String encode() {
            return requester + "|" + (recording ? 1 : 0) + "|" + consented.stream().map(String::valueOf).collect(Collectors.joining(","));
        }

        static State parse(String s) {
            String[] p = s.split("\\|", -1);
            Set<Long> c = p[2].isEmpty() ? Set.of() : Arrays.stream(p[2].split(",")).map(Long::parseLong).collect(Collectors.toCollection(LinkedHashSet::new));
            return new State(Long.parseLong(p[0]), p[1].equals("1"), Set.copyOf(c));
        }

        State with(boolean rec, Set<Long> c) { return new State(requester, rec, Set.copyOf(c)); }
    }

    /** The next state (null = delete) or an error for the sender; {@code relay} = the event to tell the call about. */
    private record Outcome(State next, String error, String relay, String reason) {
        static Outcome err(String e) { return new Outcome(null, e, null, null); }
    }

    private final CallService calls;
    private final Presence presence;
    private final SharedState shared;

    public RecordingConsentService(CallService calls, Presence presence, SharedState shared) {
        this.calls = calls;
        this.presence = presence;
        this.shared = shared;
        calls.onChange(this::callChanged);
    }

    private static String key(long callId) { return "rec-consent:" + callId; }

    public void handle(long uid, String type, long callId) {
        String what = type.substring("call.recording.".length());
        if (!TYPES.contains(what)) { error(uid, callId, "unknown_event"); return; }
        Set<Long> members = calls.joinedUsers(callId);
        if (!members.contains(uid)) { error(uid, callId, "not_in_call"); return; } // outsiders can neither send nor learn anything
        Outcome o = mutate(callId, cur -> {
            State s = cur.orElse(null);
            return switch (what) {
                // Someone else is recording: refused. The recorder asking again starts over.
                case "request" -> s != null && s.recording() && s.requester() != uid ? Outcome.err("already_recording") : new Outcome(new State(uid, false, Set.of()), null, what, null);
                case "consent" -> {
                    if (s == null || s.requester() == uid) yield Outcome.err("no_request");
                    Set<Long> c = new LinkedHashSet<>(s.consented());
                    c.add(uid);
                    yield new Outcome(s.with(s.recording(), c), null, what, null);
                }
                case "decline" -> s == null || s.requester() == uid ? Outcome.err("no_request") : new Outcome(null, null, what, null);
                case "started" -> {
                    if (s == null || s.requester() != uid) yield Outcome.err("no_request");
                    Set<Long> others = others(members, s.requester());
                    if (others.isEmpty()) yield Outcome.err("nobody_to_ask");
                    if (!s.consented().containsAll(others)) yield Outcome.err("consent_missing");
                    yield new Outcome(s.with(true, s.consented()), null, what, null);
                }
                case "stopped" -> s == null || s.requester() != uid ? Outcome.err("not_recording") : new Outcome(null, null, what, null);
                default -> { // withdrawn
                    if (s == null || !s.consented().contains(uid)) yield Outcome.err("nothing_to_withdraw");
                    Set<Long> c = new LinkedHashSet<>(s.consented());
                    c.remove(uid);
                    yield new Outcome(s.with(false, c), null, what, null);
                }
            };
        });
        if (o.error() != null) { error(uid, callId, o.error()); return; }
        relay(callId, o.relay(), uid, members, null);
    }

    /** Membership changed: a newcomer hasn't agreed, so a running recording stops; a gone requester ends the request. */
    private void callChanged(long callId) {
        if (shared.get(key(callId)).isEmpty()) return;
        Set<Long> members = calls.joinedUsers(callId);
        Outcome o = mutate(callId, cur -> {
            if (cur.isEmpty()) return Outcome.err("none");
            State s = cur.get();
            if (members.isEmpty() || !members.contains(s.requester())) return new Outcome(null, null, "stopped", "requester_left");
            Set<Long> c = new LinkedHashSet<>(s.consented());
            c.retainAll(members);
            if (s.recording() && !c.containsAll(others(members, s.requester()))) return new Outcome(s.with(false, c), null, "stopped", "participant_joined");
            return new Outcome(s.with(s.recording(), c), null, null, null);
        });
        if (o.error() == null && o.relay() != null && !members.isEmpty()) relay(callId, o.relay(), -1, members, o.reason());
    }

    /** Compare-and-set until it sticks (several replicas may handle events of one call at once). */
    private Outcome mutate(long callId, Function<Optional<State>, Outcome> fn) {
        String k = key(callId);
        for (int i = 0; i < 20; i++) {
            Optional<String> raw = shared.get(k);
            Outcome o = fn.apply(raw.map(State::parse));
            if (o.error() != null) return o;
            String next = o.next() == null ? null : o.next().encode();
            boolean ok = raw.isEmpty() ? next == null || shared.putIfAbsent(k, next, TTL_MS) : shared.compareAndSet(k, raw.get(), next, TTL_MS);
            if (ok) return o;
        }
        return Outcome.err("busy");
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
