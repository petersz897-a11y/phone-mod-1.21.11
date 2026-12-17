package dev.craftphone.backend.common;

import dev.craftphone.backend.shared.SharedState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Fixed-window limiter on the shared state, so with Redis the limits are global across replicas. A window starts at a
 * key's first hit and lasts windowMs (up to 2x the limit can pass across a window boundary; fine for abuse limits).
 * If the shared store is unreachable the request is allowed and a warning logged: an outage of Redis should not lock
 * every user out.
 */
@Component
public class RateLimiter {
    private static final Logger LOG = LoggerFactory.getLogger(RateLimiter.class);
    private static final String PREFIX = "cp:rl:";
    private final SharedState shared;

    public RateLimiter(SharedState shared) { this.shared = shared; }

    public void check(String key, int limit, long windowMs) {
        long n;
        try {
            n = shared.hit(PREFIX + key, windowMs);
        } catch (RuntimeException e) {
            LOG.warn("Rate limit check skipped, shared state unavailable: {}", e.toString());
            return;
        }
        if (n > limit) throw new ApiException(429, "rate_limited", "Too many requests. Slow down and try again shortly.");
    }
}
