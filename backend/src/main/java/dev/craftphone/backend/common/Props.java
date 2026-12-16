package dev.craftphone.backend.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("craftphone")
public record Props(int accessTokenMinutes, int refreshTokenDays, int authAttemptsPerMinute, int messagesPerTenSeconds, int maxGroupMembers,
                    int maxCallParticipants, int callRingSeconds, String mojangSessionUrl) {}
