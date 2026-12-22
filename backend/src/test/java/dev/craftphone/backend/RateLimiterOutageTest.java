package dev.craftphone.backend;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.shared.SharedState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

/** With Redis down, limits must keep working on each instance instead of switching off. */
class RateLimiterOutageTest {
    @Test
    void stillLimitsWhenSharedStateIsUnreachable() {
        SharedState down = (SharedState) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{SharedState.class},
                (p, m, a) -> { throw new IllegalStateException("redis down"); });
        RateLimiter limiter = new RateLimiter(down);
        for (int i = 0; i < 3; i++) limiter.check("login:x", 3, 60_000);
        assertThrows(ApiException.class, () -> limiter.check("login:x", 3, 60_000));
        assertDoesNotThrow(() -> limiter.check("login:y", 3, 60_000), "other keys are unaffected");
    }
}
