package dev.craftphone.backend.common;

import dev.craftphone.backend.shared.SharedState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Fixed-window limiter on the shared state, so with Redis the limits are global across replicas. A window starts at a
 * key's first hit and lasts windowMs (up to 2x the limit can pass across a window boundary; fine for abuse limits).
 * If the shared store is unreachable, each replica keeps counting on its own and logs a warning: an outage of Redis
 * neither locks every user out nor turns the limits off.
 */
@Component
public class RateLimiter {
    private static final Logger LOG = LoggerFactory.getLogger(RateLimiter.class);
    private static final String PREFIX = "cp:rl:";
    private final SharedState shared;
    /** While Redis is unreachable each replica counts on its own: limits get looser, never off (login guessing). */
    private final SharedState local = new dev.craftphone.backend.shared.InMemorySharedState();

    public RateLimiter(SharedState shared) { this.shared = shared; }

    public void check(String key, int limit, long windowMs) {
        long n;
        try {
            n = shared.hit(PREFIX + key, windowMs);
        } catch (RuntimeException e) {
            LOG.warn("Shared state unavailable, rate limiting on this instance only: {}", e.toString());
            n = local.hit(PREFIX + key, windowMs);
        }
        if (n > limit) throw new ApiException(429, "rate_limited", "Too many requests. Slow down and try again shortly.");
    }
}
