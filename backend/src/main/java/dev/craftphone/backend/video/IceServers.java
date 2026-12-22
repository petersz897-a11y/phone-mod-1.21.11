package dev.craftphone.backend.video;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ICE servers for a user: public STUN plus, when configured, TURN with coturn "REST API" credentials
 * (use-auth-secret): username = "expiryUnixSeconds:userId", credential = base64(HMAC-SHA1(secret, username)).
 * The secret never leaves the backend; credentials expire on their own.
 */
public final class IceServers {
    private IceServers() {}

    public static Map<String, Object> forUser(VideoProps p, long uid, long nowMillis) {
        List<Map<String, Object>> servers = new ArrayList<>();
        if (!p.stunUrls().isEmpty()) servers.add(Map.of("urls", p.stunUrls()));
        long expires = nowMillis / 1000 + p.turnTtlSeconds();
        if (p.turnEnabled()) {
            String user = expires + ":" + uid;
            servers.add(Map.of("urls", p.turnUrls(), "username", user, "credential", turnCredential(p.turnSecret(), user)));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("iceServers", servers);
        out.put("expiresAt", p.turnEnabled() ? expires * 1000 : null);
        out.put("maxParticipants", p.maxParticipants());
        return out;
    }

    static String turnCredential(String secret, String username) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(username.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1 unavailable", e);
        }
    }
}
