package dev.craftphone.svc;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Pure routing rule (unit-tested). Players are grouped by the call they announce (call id + route key). A call goes through
 * Simple Voice Chat only when every joined participant of that call announced it from this server, all of them agree on the
 * participant count, there are at least two, each is connected to voice chat, the server's voice chat is available, and no
 * participant opted out by leaving the group. Anything else keeps the CraftPhone relay, which works across servers.
 */
public final class RouteDecision {
    private RouteDecision() {}

    public record Announcement(long callId, String key, int participants, boolean muted) {
        public String callKey() { return callId + ":" + key; }
        public boolean inCall() { return callId > 0 && key != null && !key.isEmpty(); }
    }

    /** Per player: SVC group (with the call key) or relay, and why. */
    public record Decision(long callId, String callKey, boolean svc, String detail) {}

    public static Map<UUID, Decision> decide(Map<UUID, Announcement> announced, boolean svcAvailable, Predicate<UUID> eligible, Set<String> optedOut) {
        Map<String, Set<UUID>> byCall = new HashMap<>();
        for (Map.Entry<UUID, Announcement> e : announced.entrySet()) {
            if (e.getValue().inCall()) byCall.computeIfAbsent(e.getValue().callKey(), k -> new HashSet<>()).add(e.getKey());
        }
        Map<UUID, Decision> out = new HashMap<>();
        for (Map.Entry<String, Set<UUID>> call : byCall.entrySet()) {
            Set<UUID> members = call.getValue();
            String reason = null;
            if (!svcAvailable) reason = "Simple Voice Chat is not running on this server";
            else if (members.size() < 2) reason = "The other participants are not on this server";
            else {
                for (UUID m : members) if (announced.get(m).participants() != members.size()) { reason = "Not every participant is on this server"; break; }
            }
            if (reason == null) for (UUID m : members) if (!eligible.test(m)) { reason = "Not everyone is connected to Simple Voice Chat"; break; }
            if (reason == null && optedOut.contains(call.getKey())) reason = "Voice chat group not used for this call (a participant left it, or it could not be formed)";
            for (UUID m : members) {
                long id = announced.get(m).callId();
                out.put(m, new Decision(id, call.getKey(), reason == null, reason == null ? "Simple Voice Chat group on this server" : reason));
            }
        }
        return out;
    }
}
