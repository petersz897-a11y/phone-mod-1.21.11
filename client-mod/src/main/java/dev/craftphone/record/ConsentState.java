package dev.craftphone.record;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Client view of "may this call be recorded?" for the current call. Mirrors the backend's call.recording.* events;
 * the backend is the authority (it refuses "started" until everyone in the call agreed). Pure, unit-tested.
 */
public final class ConsentState {
    public enum Phase { NONE, REQUESTED, DECLINED, RECORDING }

    private final long callId, me;
    private Phase phase = Phase.NONE;
    private long requester = -1, declinedBy = -1;
    private final Set<Long> consented = new LinkedHashSet<>();
    private Set<Long> others = Set.of(); // joined participants except the requester
    private String note;

    public ConsentState(long callId, long me) { this.callId = callId; this.me = me; }

    public long callId() { return callId; }
    public Phase phase() { return phase; }
    public long requester() { return requester; }
    public long declinedBy() { return declinedBy; }
    public String note() { return note; }
    public boolean iAmRequester() { return requester == me; }
    public boolean iConsented() { return consented.contains(me); }
    public boolean recording() { return phase == Phase.RECORDING; }
    /** Someone asked and I (not the requester) haven't answered: show Allow / Decline. */
    public boolean askMe() { return phase == Phase.REQUESTED && !iAmRequester() && !consented.contains(me); }
    public int consentCount() { return consented.size(); }
    public int needed() { return others.size(); }

    /** True when every other participant in the call agreed (the condition the backend checks too). */
    public boolean everyoneAgreed() { return phase == Phase.REQUESTED && !others.isEmpty() && consented.containsAll(others); }

    /** Why a running recording must stop now, or null. recordingCallId: the call it has consent for, -1 = none. */
    static String stopReason(long recordingCallId, boolean inCall, boolean online) {
        if (recordingCallId < 0) return inCall ? "A call started, so recording stopped. Start again to ask everyone for permission" : null;
        return online ? null : "Connection lost, so recording the call stopped (a withdrawn consent could not reach you)";
    }

    /** Applies one event (type without the "call.recording." prefix). Returns true if a recording must stop now. */
    public boolean apply(String type, long userId, Set<Long> participants) {
        if (type.equals("request")) { requester = userId; declinedBy = -1; consented.clear(); note = null; }
        if (participants != null) {
            Set<Long> o = new LinkedHashSet<>(participants);
            o.remove(requester);
            others = o;
        }
        switch (type) {
            case "request" -> phase = Phase.REQUESTED;
            case "consent" -> { if (phase == Phase.REQUESTED || phase == Phase.RECORDING) consented.add(userId); }
            case "decline" -> { phase = Phase.DECLINED; declinedBy = userId; consented.clear(); note = "declined"; return true; }
            case "started" -> phase = Phase.RECORDING;
            case "withdrawn" -> { consented.remove(userId); boolean was = phase == Phase.RECORDING; phase = Phase.NONE; note = "withdrawn"; return was; }
            case "stopped" -> { boolean was = phase == Phase.RECORDING; phase = Phase.NONE; consented.clear(); requester = -1; return was; }
            default -> { }
        }
        return false;
    }
}
