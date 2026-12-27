package dev.craftphone.voice;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** Real WebRTC connections between players in this process; signals go through a relay in memory. */
class DirectVoiceTest {
    private final Map<Long, DirectVoice> phones = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> heard = new ConcurrentHashMap<>();
    private final ScheduledExecutorService relay = Executors.newSingleThreadScheduledExecutor();
    private volatile String last;

    private DirectVoice join(long id) {
        AtomicInteger n = new AtomicInteger();
        heard.put(id, n);
        DirectVoice v = new DirectVoice(id, JsonParser.parseString("{\"iceServers\":[]}").getAsJsonObject(), (to, p) -> {
            String copy = p.toString();
            relay.execute(() -> { DirectVoice d = phones.get(to); if (d != null) d.onSignal(id, JsonParser.parseString(copy).getAsJsonObject()); });
        }, (sender, seq, frame) -> { n.incrementAndGet(); last = sender + ":" + seq + ":" + new String(frame); });
        phones.put(id, v);
        return v;
    }

    private static boolean waitFor(BooleanSupplier c, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (!c.getAsBoolean()) { if (System.currentTimeMillis() > end) return false; Thread.sleep(20); }
        return true;
    }

    @Test void connectsDirectlyCarriesFramesAndSurvivesARejoin() throws Exception {
        DirectVoice a = join(1), b = join(2);
        assertFalse(a.reaches(Set.of(2L)), "the relay is used until the connection is open");
        a.sync(Set.of(2L));
        b.sync(Set.of(1L));
        assertTrue(waitFor(() -> a.reaches(Set.of(2L)) && b.reaches(Set.of(1L)), 15_000));
        assertFalse(a.reaches(Set.of(2L, 3L)), "someone without a direct connection still needs the relay");
        for (int i = 0; i < 50; i++) { a.send(65500 + i, "frame".getBytes()); b.send(i, "back".getBytes()); Thread.sleep(10); }
        assertTrue(waitFor(() -> heard.get(2L).get() >= 45 && heard.get(1L).get() >= 45, 3000), heard.toString());
        a.send(40_000, "hello".getBytes());
        assertTrue(waitFor(() -> "1:40000:hello".equals(last), 3000), last);

        b.close(); // B's game restarts and joins the same call again; A only sees the same participant
        DirectVoice again = join(2);
        again.sync(Set.of(1L));
        assertTrue(waitFor(() -> again.reaches(Set.of(1L)) && a.reaches(Set.of(2L)), 15_000));
        a.send(7, "again".getBytes());
        assertTrue(waitFor(() -> "1:7:again".equals(last), 3000), last);

        a.sync(Set.of());
        assertTrue(waitFor(() -> !a.reaches(Set.of(2L)), 3000));
        a.close();
        again.close();
        relay.shutdownNow();
    }

    @Test void nonsenseFromTheOtherSideIsHarmless() throws Exception {
        DirectVoice a = join(1);
        a.sync(Set.of(2L));
        for (String s : new String[]{"{}", "{\"id\":1}", "{\"id\":\"x\",\"msg\":{\"type\":\"offer\"}}", "{\"hello\":3}"}) a.onSignal(2, JsonParser.parseString(s).getAsJsonObject());
        a.onSignal(9, new JsonObject());
        Thread.sleep(500);
        assertFalse(a.reaches(Set.of(2L)));
        a.close();
        relay.shutdownNow();
    }
}
