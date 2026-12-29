package dev.craftphone.backend.shared;

import com.github.fppt.jedismock.RedisServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The same contract for the in-memory and the Redis implementation (Redis: jedis-mock, a Redis-protocol server in Java). */
class SharedStateTest {
    private static RedisServer redis;

    @BeforeAll
    static void start() throws Exception {
        redis = RedisServer.newRedisServer();
        redis.start();
    }

    @AfterAll
    static void stop() throws Exception { redis.stop(); }

    private static SharedState make(String kind) {
        return kind.equals("memory") ? new InMemorySharedState() : new RedisSharedState(System.getenv().getOrDefault("TEST_REDIS", "redis://" + redis.getHost() + ":" + redis.getBindPort()));
    }

    private static String k() { return "t:" + UUID.randomUUID(); }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "redis"})
    void countersWindowsAndCompareAndSet(String kind) throws Exception {
        try (SharedState s = make(kind)) {
            String c = k();
            assertEquals(1, s.hit(c, 300));
            assertEquals(2, s.hit(c, 300));
            Thread.sleep(450);
            assertEquals(1, s.hit(c, 300), "window expired");

            String key = k();
            assertTrue(s.putIfAbsent(key, "a", 5000));
            assertFalse(s.putIfAbsent(key, "b", 5000));
            assertFalse(s.compareAndSet(key, "b", "c", 5000));
            assertTrue(s.compareAndSet(key, "a", "c", 5000));
            assertEquals("c", s.get(key).orElseThrow());
            assertTrue(s.compareAndSet(key, "c", null, 0), "null deletes");
            assertTrue(s.get(key).isEmpty());
            s.put(key, "x", 200);
            Thread.sleep(350);
            assertTrue(s.get(key).isEmpty(), "ttl expired");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "redis"})
    void leasesExpireAndAreClaimedOnce(String kind) throws Exception {
        try (SharedState a = make(kind)) {
            SharedState b = kind.equals("memory") ? a : make(kind); // two replicas share one Redis
            try {
                String set = k();
                assertEquals(1, a.leaseAdd(set, "s1", 300));
                assertEquals(2, b.leaseAdd(set, "s2", 5000));
                assertEquals(1, a.leaseRemove(set, "s2"));
                assertEquals(List.of("s1"), b.leaseMembers(set));
                Thread.sleep(450);
                assertTrue(a.leaseMembers(set).isEmpty(), "lease ran out without a heartbeat");
                assertEquals(List.of("s1"), b.leaseExpired(set));
                assertTrue(a.leaseClaimExpired(set, "s1"));
                assertFalse(b.leaseClaimExpired(set, "s1"), "only one replica claims an expiry");
                assertTrue(a.leaseExpired(set).isEmpty());
                assertEquals(1, a.leaseAdd(set, "s3", 5000));
                assertFalse(a.leaseClaimExpired(set, "s3"), "live leases cannot be claimed");
            } finally {
                if (b != a) b.close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"memory", "redis"})
    void publishReachesEverySubscriberOnce(String kind) throws Exception {
        try (SharedState a = make(kind)) {
            SharedState b = kind.equals("memory") ? a : make(kind);
            try {
                String ch = k();
                BlockingQueue<String> got = new LinkedBlockingQueue<>();
                a.subscribe(ch, m -> got.add("a:" + new String(m, StandardCharsets.UTF_8)));
                if (b != a) b.subscribe(ch, m -> got.add("b:" + new String(m, StandardCharsets.UTF_8)));
                Thread.sleep(200); // let SUBSCRIBE reach the server
                a.publish(ch, "hello".getBytes(StandardCharsets.UTF_8));
                List<String> expected = b != a ? List.of("a:hello", "b:hello") : List.of("a:hello");
                List<String> seen = new java.util.ArrayList<>();
                long end = System.currentTimeMillis() + 1500;
                while (System.currentTimeMillis() < end) { String m = got.poll(100, TimeUnit.MILLISECONDS); if (m != null) seen.add(m); }
                assertEquals(expected, seen.stream().sorted().toList(), "each subscriber exactly once");
                assertTrue(a.ping());
            } finally {
                if (b != a) b.close();
            }
        }
    }
}
