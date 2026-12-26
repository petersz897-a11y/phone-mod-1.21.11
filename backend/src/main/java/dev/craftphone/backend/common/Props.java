package dev.craftphone.backend.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties("craftphone")
public record Props(int accessTokenMinutes, int refreshTokenDays, int authAttemptsPerMinute, int messagesPerTenSeconds, int maxGroupMembers,
                    int maxCallParticipants, int callRingSeconds, String mojangSessionUrl, String inviteCode, List<Peer> peers) {
    public Props { peers = peers == null ? List.of() : List.copyOf(peers); }

    /** A Minecraft server that may connect with the plugin, and the secret it shares with this relay. */
    public record Peer(String name, String secret) {
        @Override public String toString() { return "Peer[" + name + "]"; } // never the secret
    }
}
