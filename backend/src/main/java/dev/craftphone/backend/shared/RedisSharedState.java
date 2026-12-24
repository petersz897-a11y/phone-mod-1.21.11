package dev.craftphone.backend.shared;

import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * {@link SharedState} on Redis (Lettuce). Multi-step operations run as Lua scripts so they are atomic across replicas.
 * Pub/sub messages are handed to one delivery thread per instance, which keeps their order and keeps Redis calls
 * off Lettuce's event loop.
 */
public final class RedisSharedState implements SharedState {
    private static final Logger LOG = LoggerFactory.getLogger(RedisSharedState.class);
    private static final RedisCodec<String, byte[]> BYTES = RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE);

    private static final String HIT = """
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n""";
    private static final String CAS = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            if ARGV[2] == '' then redis.call('DEL', KEYS[1]) else redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3]) end
            return 1""";
    // ARGV: member, '(now', '(now-ttl', now+ttl, 2*ttl. Bounds are computed in Java to avoid Lua number formatting.
    private static final String LEASE_ADD = """
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[3])
            redis.call('ZADD', KEYS[1], ARGV[4], ARGV[1])
            if redis.call('PTTL', KEYS[1]) < tonumber(ARGV[5]) then redis.call('PEXPIRE', KEYS[1], ARGV[5]) end
            return redis.call('ZCOUNT', KEYS[1], ARGV[2], '+inf')""";
    private static final String LEASE_REMOVE = """
            redis.call('ZREM', KEYS[1], ARGV[1])
            local n = redis.call('ZCOUNT', KEYS[1], ARGV[2], '+inf')
            if redis.call('ZCARD', KEYS[1]) == 0 then redis.call('DEL', KEYS[1]) end
            return n""";
    private static final String CLAIM = """
            local s = redis.call('ZSCORE', KEYS[1], ARGV[1])
            if s and tonumber(s) <= tonumber(ARGV[2]) then redis.call('ZREM', KEYS[1], ARGV[1]) return 1 end
            return 0""";

    private final String instanceId = UUID.randomUUID().toString();
    private final RedisClient client;
    private final StatefulRedisConnection<String, String> conn;
    private final StatefulRedisConnection<String, byte[]> pubConn;
    private final StatefulRedisPubSubConnection<String, byte[]> subConn;
    private final Map<String, List<Consumer<byte[]>>> listeners = new ConcurrentHashMap<>();
    private final ExecutorService delivery = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shared-state-events");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean closed = new AtomicBoolean();

    public RedisSharedState(String url) {
        RedisURI uri = RedisURI.create(url);
        uri.setTimeout(Duration.ofSeconds(2));
        client = RedisClient.create(uri);
        conn = client.connect();
        pubConn = client.connect(BYTES);
        subConn = client.connectPubSub(BYTES);
        subConn.addListener(new RedisPubSubAdapter<>() {
            @Override public void message(String channel, byte[] message) { delivery.execute(() -> dispatch(channel, message)); }
        });
        LOG.info("Shared state: Redis at {}:{} (instance {})", uri.getHost(), uri.getPort(), instanceId); // never the password
    }

    private RedisCommands<String, String> r() { return conn.sync(); }

    @Override public String instanceId() { return instanceId; }

    @Override
    public long hit(String key, long windowMs) {
        return r().eval(HIT, ScriptOutputType.INTEGER, new String[]{key}, String.valueOf(windowMs));
    }

    @Override public Optional<String> get(String key) { return Optional.ofNullable(r().get(key)); }

    @Override public void put(String key, String value, long ttlMs) { r().set(key, value, SetArgs.Builder.px(ttlMs)); }

    @Override
    public boolean putIfAbsent(String key, String value, long ttlMs) {
        return "OK".equals(r().set(key, value, SetArgs.Builder.nx().px(ttlMs)));
    }

    @Override
    public boolean compareAndSet(String key, String expected, String value, long ttlMs) {
        Long ok = r().eval(CAS, ScriptOutputType.INTEGER, new String[]{key}, expected, value == null ? "" : value, String.valueOf(Math.max(1, ttlMs)));
        return ok == 1;
    }

    @Override public void delete(String key) { r().del(key); }

    @Override
    public int leaseAdd(String set, String member, long ttlMs) {
        long now = System.currentTimeMillis();
        Long n = r().eval(LEASE_ADD, ScriptOutputType.INTEGER, new String[]{set},
                member, "(" + now, "(" + (now - ttlMs), String.valueOf(now + ttlMs), String.valueOf(2 * ttlMs));
        return n.intValue();
    }

    @Override
    public int leaseRemove(String set, String member) {
        Long n = r().eval(LEASE_REMOVE, ScriptOutputType.INTEGER, new String[]{set}, member, "(" + System.currentTimeMillis());
        return n.intValue();
    }

    @Override
    public List<String> leaseMembers(String set) {
        return r().zrangebyscore(set, Range.from(Range.Boundary.excluding(System.currentTimeMillis()), Range.Boundary.unbounded()));
    }

    @Override
    public List<String> leaseExpired(String set) {
        return r().zrangebyscore(set, Range.from(Range.Boundary.unbounded(), Range.Boundary.including(System.currentTimeMillis())));
    }

    @Override
    public boolean leaseClaimExpired(String set, String member) {
        Long ok = r().eval(CLAIM, ScriptOutputType.INTEGER, new String[]{set}, member, String.valueOf(System.currentTimeMillis()));
        return ok == 1;
    }

    @Override public void publish(String channel, byte[] message) { pubConn.sync().publish(channel, message); }

    @Override
    public void subscribe(String channel, Consumer<byte[]> listener) {
        boolean first = listeners.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>()).isEmpty();
        listeners.get(channel).add(listener);
        if (first) subConn.sync().subscribe(channel); // Lettuce re-subscribes by itself after a reconnect
    }

    private void dispatch(String channel, byte[] message) {
        for (Consumer<byte[]> l : listeners.getOrDefault(channel, List.of())) {
            try { l.accept(message); } catch (RuntimeException e) { LOG.warn("Listener on {} failed", channel, e); }
        }
    }

    @Override
    public boolean ping() {
        try { return "PONG".equals(r().ping()); } catch (RuntimeException e) { return false; }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        delivery.shutdownNow();
        client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
    }
}
