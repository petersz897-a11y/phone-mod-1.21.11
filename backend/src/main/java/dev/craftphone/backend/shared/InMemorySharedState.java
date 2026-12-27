package dev.craftphone.backend.shared;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Single-instance {@link SharedState}: the same semantics as the Redis version, kept in this process. */
public final class InMemorySharedState implements SharedState {
    private static final Logger LOG = LoggerFactory.getLogger(InMemorySharedState.class);
    private static final int PURGE_ABOVE = 50_000;

    private record Entry(String value, long expiresAt) {
        boolean live(long now) { return expiresAt > now; }
    }

    private final String instanceId = UUID.randomUUID().toString();
    private final Map<String, Entry> kv = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Long>> leases = new HashMap<>(); // guarded by this
    private final Map<String, List<Consumer<byte[]>>> listeners = new ConcurrentHashMap<>();

    @Override public String instanceId() { return instanceId; }

    @Override
    public long hit(String key, long windowMs) {
        long now = System.currentTimeMillis();
        Entry e = kv.compute(key, (k, old) -> old == null || !old.live(now)
                ? new Entry("1", now + windowMs)
                : new Entry(String.valueOf(Long.parseLong(old.value()) + 1), old.expiresAt()));
        purgeIfLarge(now);
        return Long.parseLong(e.value());
    }

    @Override
    public Optional<String> get(String key) {
        Entry e = kv.get(key);
        return e != null && e.live(System.currentTimeMillis()) ? Optional.of(e.value()) : Optional.empty();
    }

    @Override
    public void put(String key, String value, long ttlMs) {
        long now = System.currentTimeMillis();
        kv.put(key, new Entry(value, now + ttlMs));
        purgeIfLarge(now);
    }

    @Override
    public boolean putIfAbsent(String key, String value, long ttlMs) {
        long now = System.currentTimeMillis();
        Entry fresh = new Entry(value, now + ttlMs);
        return kv.compute(key, (k, old) -> old == null || !old.live(now) ? fresh : old) == fresh;
    }

    @Override
    public boolean compareAndSet(String key, String expected, String value, long ttlMs) {
        long now = System.currentTimeMillis();
        boolean[] done = {false};
        kv.compute(key, (k, old) -> {
            if (old == null || !old.live(now) || !old.value().equals(expected)) return old;
            done[0] = true;
            return value == null ? null : new Entry(value, now + ttlMs);
        });
        return done[0];
    }

    @Override public void delete(String key) { kv.remove(key); }

    @Override
    public synchronized int leaseAdd(String set, String member, long ttlMs) {
        long now = System.currentTimeMillis();
        Map<String, Long> m = leases.computeIfAbsent(set, k -> new HashMap<>());
        m.values().removeIf(exp -> exp < now - ttlMs); // expired and left unclaimed for a whole extra TTL
        m.put(member, now + ttlMs);
        return live(m, now);
    }

    @Override
    public synchronized int leaseRemove(String set, String member) {
        Map<String, Long> m = leases.get(set);
        if (m == null) return 0;
        m.remove(member);
        if (m.isEmpty()) leases.remove(set);
        return live(m, System.currentTimeMillis());
    }

    @Override
    public synchronized List<String> leaseMembers(String set) {
        long now = System.currentTimeMillis();
        List<String> out = new ArrayList<>();
        leases.getOrDefault(set, Map.of()).forEach((k, exp) -> { if (exp > now) out.add(k); });
        return out;
    }

    @Override
    public synchronized List<String> leaseExpired(String set) {
        long now = System.currentTimeMillis();
        List<String> out = new ArrayList<>();
        leases.getOrDefault(set, Map.of()).forEach((k, exp) -> { if (exp <= now) out.add(k); });
        return out;
    }

    @Override
    public synchronized boolean leaseClaimExpired(String set, String member) {
        Map<String, Long> m = leases.get(set);
        Long exp = m == null ? null : m.get(member);
        if (exp == null || exp > System.currentTimeMillis()) return false;
        m.remove(member);
        if (m.isEmpty()) leases.remove(set);
        return true;
    }

    @Override
    public void publish(String channel, byte[] message) {
        for (Consumer<byte[]> l : listeners.getOrDefault(channel, List.of())) {
            try { l.accept(message); } catch (RuntimeException e) { LOG.warn("Listener on {} failed", channel, e); }
        }
    }

    @Override
    public void subscribe(String channel, Consumer<byte[]> listener) {
        listeners.computeIfAbsent(channel, k -> new CopyOnWriteArrayList<>()).add(Objects.requireNonNull(listener));
    }

    @Override public boolean ping() { return true; }

    @Override public void close() { listeners.clear(); }

    private static int live(Map<String, Long> m, long now) {
        int n = 0;
        for (long exp : m.values()) if (exp > now) n++;
        return n;
    }

    private long purgedAt;

    private void purgeIfLarge(long now) {
        if (kv.size() > PURGE_ABOVE && now - purgedAt > 1000) purgedAt = now; else return; // not on every request, it walks through all
        kv.entrySet().removeIf(e -> !e.getValue().live(now));
    }
}
