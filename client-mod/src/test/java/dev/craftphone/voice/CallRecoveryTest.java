package dev.craftphone.voice;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CallRecoveryTest {
    private static JsonArray active(String status, long... participants) {
        StringBuilder p = new StringBuilder();
        for (long id : participants) p.append(p.isEmpty() ? "" : ",").append("{\"user\":{\"id\":").append(id).append("},\"muted\":false}");
        return JsonParser.parseString("[{\"id\":7,\"status\":\"" + status + "\",\"participants\":[" + p + "]}]").getAsJsonArray();
    }

    @Test
    void decidesHowToGetBackIntoTheCall() {
        assertEquals(CallRecovery.Action.GONE, CallRecovery.decide(CallRecovery.find(active("active", 1, 2), 8), 1, true), "call not listed");
        assertEquals(CallRecovery.Action.GONE, CallRecovery.decide(CallRecovery.find(active("ended", 1, 2), 7), 1, true));
        assertEquals(CallRecovery.Action.KEEP, CallRecovery.decide(CallRecovery.find(active("active", 1, 2), 7), 1, true), "still a participant");
        assertEquals(CallRecovery.Action.REJOIN, CallRecovery.decide(CallRecovery.find(active("active", 2), 7), 1, true), "server dropped us: rejoin same id");
        assertEquals(CallRecovery.Action.KEEP, CallRecovery.decide(CallRecovery.find(active("ringing", 2), 7), 1, false), "being rung: never auto-answer");
    }

    @Test
    void throttlesRepeatedResyncs() {
        CallRecovery r = new CallRecovery();
        assertTrue(r.due(10_000));
        assertFalse(r.due(10_000 + CallRecovery.MIN_INTERVAL_MS - 1));
        assertTrue(r.due(10_000 + CallRecovery.MIN_INTERVAL_MS));
    }
}
