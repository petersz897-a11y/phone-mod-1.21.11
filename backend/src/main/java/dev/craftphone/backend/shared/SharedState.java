package dev.craftphone.backend.shared;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * State shared by every backend replica: rate-limit counters, presence leases, live call state and event fan-out.
 * {@link InMemorySharedState} serves a single instance; {@link RedisSharedState} is used when craftphone.redis.url is set.
 * Both implement the same semantics, so the code above runs the same way in either mode.
 *
 * Lease sets hold members with an expiry time. A member counts as live until it expires; an expired member stays
 * claimable (see {@link #leaseClaimExpired}) for one more TTL so exactly one replica can act on its expiry, then is pruned.
 */
public interface SharedState extends AutoCloseable {
    /** Random id of this process; differs between replicas (and between two contexts in one JVM). */
    String instanceId();

    /** Adds one to a counter that expires windowMs after its first hit and returns the new count (atomic). */
    long hit(String key, long windowMs);

    Optional<String> get(String key);

    void put(String key, String value, long ttlMs);

    /** Sets the value only if the key is absent; true if it was set. */
    boolean putIfAbsent(String key, String value, long ttlMs);

    /** Replaces the value only if it still equals {@code expected}; a null {@code value} deletes the key. Values must not be empty. */
    boolean compareAndSet(String key, String expected, String value, long ttlMs);

    void delete(String key);

    /** Adds or refreshes a member that stays live for ttlMs; returns the number of live members afterwards (atomic). */
    int leaseAdd(String set, String member, long ttlMs);

    /** Removes a member; returns the number of live members left (atomic). */
    int leaseRemove(String set, String member);

    List<String> leaseMembers(String set);

    /** Members whose lease ran out and that nobody has claimed yet. */
    List<String> leaseExpired(String set);

    /** Removes an expired member; returns true for exactly one caller across all replicas. */
    boolean leaseClaimExpired(String set, String member);

    /** Delivers to every subscriber of the channel on every replica, this one included, once each. */
    void publish(String channel, byte[] message);

    void subscribe(String channel, Consumer<byte[]> listener);

    /** Cheap liveness check for health endpoints. */
    boolean ping();

    @Override
    void close();
}
