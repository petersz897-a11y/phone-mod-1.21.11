package dev.craftphone.net;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.*;

class OutboxTest {
    /** A server that can be away, lose its answer, or refuse. Stores each client id once, like the real one. */
    private static final class Server implements Outbox.Link {
        final List<String> stored = new ArrayList<>();
        final Set<String> ids = new HashSet<>();
        final List<Runnable> later = new ArrayList<>();
        final List<Runnable> held = new ArrayList<>();
        RuntimeException problem;
        boolean answerLost, hold;
        String saved;

        @Override public void send(Outbox.Item i, BiConsumer<JsonObject, Throwable> done) {
            Runnable r = () -> {
                if (problem != null) { done.accept(null, problem); return; }
                if (ids.add(i.clientId)) stored.add(i.text);
                if (answerLost) done.accept(null, new ApiException(0, "network", "gone")); else done.accept(new JsonObject(), null);
            };
            if (hold) held.add(r); else r.run();
        }
        @Override public void save(String json) { saved = json; }
        @Override public void later(Runnable r) { later.add(r); }
    }

    private static final ApiException OFFLINE = new ApiException(0, "network", "Cannot reach the server");

    @Test void waitsWhileOfflineAndSendsInOrderAfterwards() {
        Server s = new Server();
        Outbox o = new Outbox(s);
        s.problem = OFFLINE;
        for (String t : List.of("one", "two", "three")) o.add(1, t, null, null);
        o.add(2, "other chat", null, null);
        assertEquals(4, o.waiting());
        assertEquals(1, s.later.size(), "one retry is planned, not one per text");
        s.problem = null;
        o.flush();
        assertEquals(List.of("one", "two", "three", "other chat"), s.stored.stream().sorted(java.util.Comparator.comparing(t -> t.equals("other chat"))).toList());
        assertEquals(0, o.waiting());
        assertEquals("[]", s.saved);
    }

    @Test void aTextWhoseAnswerWasLostIsStoredOnce() {
        Server s = new Server();
        Outbox o = new Outbox(s);
        s.answerLost = true;
        o.add(1, "hi", null, null);
        assertEquals(1, o.waiting());
        s.answerLost = false;
        s.later.get(0).run();
        assertEquals(List.of("hi"), s.stored);
        assertEquals(0, o.waiting());
    }

    @Test void survivesARestart() {
        Server before = new Server(), after = new Server();
        before.problem = OFFLINE;
        Outbox o = new Outbox(before);
        o.add(1, "written offline", 7L, "quoted");
        after.hold = true;
        Outbox next = new Outbox(after);
        next.restore(before.saved);
        next.add(1, "written later", null, null);
        assertEquals(7L, next.of(1).get(0).replyTo);
        while (!after.held.isEmpty()) after.held.remove(0).run();
        assertEquals(List.of("written offline", "written later"), after.stored);
        next.restore("not json");
        next.restore(null);
        assertEquals(0, next.waiting());
    }

    @Test void whatTheServerRefusesDoesNotHoldUpTheRest() {
        Server s = new Server();
        Outbox o = new Outbox(s);
        s.problem = new ApiException(403, "not_friends", "You are not friends");
        o.add(1, "refused", null, null);
        s.problem = null;
        o.add(1, "fine", null, null);
        assertEquals(List.of("fine"), s.stored);
        Outbox.Item i = o.of(1).get(0);
        assertEquals("You are not friends", i.refused);
        o.retry(i);
        assertEquals(List.of("fine", "refused"), s.stored);
    }

    @Test void anAnswerForTheAccountBeforeIsIgnored() {
        Server s = new Server();
        s.hold = true;
        Outbox o = new Outbox(s);
        o.add(1, "mine", null, null);
        o.clear();
        o.add(1, "someone else's", null, null);
        s.held.get(0).run();
        assertEquals(1, o.waiting());
        assertEquals("someone else's", o.of(1).get(0).text);
    }
}
