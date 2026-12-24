package dev.craftphone.backend.shared;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Redis when craftphone.redis.url (env CRAFTPHONE_REDIS_URL) is set, otherwise in-process state for a single instance. */
@Configuration
public class SharedStateConfig {
    private static final String REDIS_SET = "'${craftphone.redis.url:}' != ''";

    @Bean(destroyMethod = "close")
    public SharedState sharedState(@Value("${craftphone.redis.url:}") String url) {
        return url.isBlank() ? new InMemorySharedState() : new RedisSharedState(url);
    }

    /** Shows up as "redis" in /actuator/health; the compose file adds it to the readiness group. */
    @Bean
    @ConditionalOnExpression(REDIS_SET)
    public HealthIndicator redisHealthIndicator(SharedState shared) {
        return () -> shared.ping() ? Health.up().build() : Health.down().withDetail("error", "Redis did not answer PING").build();
    }
}
