package dev.craftphone.voice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Getting back into a call after a socket dropped (the backend restarted, or the client now reaches another replica).
 * The call itself lives on in the backend's shared state, so the client re-reads /api/v1/calls/active and, if the
 * server no longer counts it as joined, joins the same call id again. Audio pauses while the sockets reconnect
 * (typically a few seconds); it is not a seamless handover.
 */
final class CallRecovery {
    enum Action { KEEP, REJOIN, GONE }

    static final long MIN_INTERVAL_MS = 3000;
    private long lastAttempt = Long.MIN_VALUE / 2;

    /** Throttles resyncs triggered by repeated reconnect failures. */
    boolean due(long now) {
        if (now - lastAttempt < MIN_INTERVAL_MS) return false;
        lastAttempt = now;
        return true;
    }

    /** The call with this id in the /calls/active answer, or null. */
    static JsonObject find(JsonArray active, long callId) {
        for (JsonElement c : active) if (c.getAsJsonObject().get("id").getAsLong() == callId) return c.getAsJsonObject();
        return null;
    }

    /** wasJoined: we were in the call (not just being rung) before the connection dropped. */
    static Action decide(JsonObject call, long me, boolean wasJoined) {
        if (call == null || "ended".equals(call.get("status").getAsString())) return Action.GONE;
        for (JsonElement p : call.getAsJsonArray("participants"))
            if (p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong() == me) return Action.KEEP;
        return wasJoined ? Action.REJOIN : Action.KEEP; // still ringing for us: leave the choice to the user
    }
}
