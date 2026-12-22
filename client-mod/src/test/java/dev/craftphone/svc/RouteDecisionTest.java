package dev.craftphone.svc;

import dev.craftphone.svc.RouteDecision.Announcement;
import dev.craftphone.svc.RouteDecision.Decision;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RouteDecisionTest {
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();

    private static Map<UUID, Decision> decide(Map<UUID, Announcement> m) { return RouteDecision.decide(m, true, u -> true, Set.of()); }

    @Test
    void bothParticipantsHereAndConnectedGetTheGroup() {
        Map<UUID, Decision> d = decide(Map.of(a, new Announcement(7, "k", 2, false), b, new Announcement(7, "k", 2, true)));
        assertTrue(d.get(a).svc() && d.get(b).svc());
        assertEquals(d.get(a).callKey(), d.get(b).callKey());
        assertEquals(7, d.get(a).callId());
    }

    @Test
    void participantOnAnotherServerKeepsTheRelay() {
        Map<UUID, Decision> d = decide(Map.of(a, new Announcement(7, "k", 2, false)));
        assertFalse(d.get(a).svc());
        // 3-person call with only two here: all on the relay
        d = decide(Map.of(a, new Announcement(7, "k", 3, false), b, new Announcement(7, "k", 3, false)));
        assertFalse(d.get(a).svc() || d.get(b).svc());
    }

    @Test
    void wrongKeyOrCallIsNotGroupedWithTheCall() {
        // c guesses the call id but has no key: a separate "call", nobody joins a's group
        Map<UUID, Decision> d = decide(Map.of(a, new Announcement(7, "k", 2, false), b, new Announcement(7, "k", 2, false), c, new Announcement(7, "guess", 2, false)));
        assertTrue(d.get(a).svc() && d.get(b).svc());
        assertFalse(d.get(c).svc());
        assertNotEquals(d.get(a).callKey(), d.get(c).callKey());
    }

    @Test
    void extraAnnouncerWithTheKeyBreaksTheCountSoNobodyIsGrouped() {
        Map<UUID, Decision> d = decide(Map.of(a, new Announcement(7, "k", 2, false), b, new Announcement(7, "k", 2, false), c, new Announcement(7, "k", 2, false)));
        assertFalse(d.get(a).svc() || d.get(b).svc() || d.get(c).svc());
    }

    @Test
    void notConnectedToVoiceChatOrNoVoiceChatServerKeepsTheRelay() {
        Map<UUID, Announcement> m = Map.of(a, new Announcement(7, "k", 2, false), b, new Announcement(7, "k", 2, false));
        Map<UUID, Decision> d = RouteDecision.decide(m, true, u -> !u.equals(b), Set.of());
        assertFalse(d.get(a).svc() || d.get(b).svc());
        assertTrue(d.get(a).detail().contains("connected"));
        d = RouteDecision.decide(m, false, u -> true, Set.of());
        assertFalse(d.get(a).svc());
        assertTrue(d.get(a).detail().contains("not running"));
    }

    @Test
    void optedOutCallStaysOnTheRelayAndOtherCallsAreUnaffected() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        Map<UUID, Announcement> m = new HashMap<>();
        m.put(a, new Announcement(7, "k", 2, false));
        m.put(b, new Announcement(7, "k", 2, false));
        m.put(d1, new Announcement(9, "q", 2, false));
        m.put(d2, new Announcement(9, "q", 2, false));
        Map<UUID, Decision> d = RouteDecision.decide(m, true, u -> true, Set.of("7:k"));
        assertFalse(d.get(a).svc());
        assertTrue(d.get(d1).svc() && d.get(d2).svc());
    }

    @Test
    void notInACallGivesNoDecision() {
        Map<UUID, Decision> d = decide(Map.of(a, new Announcement(-1, "", 0, false), b, new Announcement(5, "", 2, false)));
        assertTrue(d.isEmpty());
    }

    @Test
    void apiVersionCheck() {
        assertTrue(SvcStatus.compatible("2.6.0"));
        assertTrue(SvcStatus.compatible("2.6.27"));
        assertFalse(SvcStatus.compatible("2.5.36"));
        assertFalse(SvcStatus.compatible(null));
        assertFalse(SvcStatus.compatible("garbage"));
    }
}
