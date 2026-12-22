package dev.craftphone.backend.video;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Video call settings (craftphone.video.*). TURN is optional: set CRAFTPHONE_TURN_URLS (comma separated, e.g.
 * turn:turn.example.com:3478?transport=udp,turns:turn.example.com:5349) and CRAFTPHONE_TURN_SECRET (coturn
 * static-auth-secret) to hand out time-limited TURN credentials.
 */
@ConfigurationProperties("craftphone.video")
public record VideoProps(int maxParticipants, List<String> stunUrls, List<String> turnUrls, String turnSecret, int turnTtlSeconds) {
    public VideoProps {
        if (maxParticipants < 2) maxParticipants = 4;
        stunUrls = stunUrls == null ? List.of() : stunUrls.stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
        turnUrls = turnUrls == null ? List.of() : turnUrls.stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (turnTtlSeconds <= 0) turnTtlSeconds = 6 * 3600;
    }

    public boolean turnEnabled() { return !turnUrls.isEmpty() && turnSecret != null && !turnSecret.isBlank(); }
}
