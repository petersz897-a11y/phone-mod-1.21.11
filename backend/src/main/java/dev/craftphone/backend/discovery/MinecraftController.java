package dev.craftphone.backend.discovery;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Minecraft identity and same-server features.
 *
 * <p>Linking uses Mojang's own server-join check, the same proof a Minecraft server gets: the backend hands out a
 * random server id, the player's game announces "joining" that id to Mojang's session server (its own login stays in
 * the game; CraftPhone never sees a password or token), and the backend asks Mojang {@code hasJoined}. Only a
 * confirmed answer sets the link, so typed-in names are never shown as verified.
 *
 * <p>"Nearby": each game reports the Minecraft UUIDs it currently sees on its server. Two linked players count as
 * together only when both report each other within two minutes, so nobody can probe arbitrary UUIDs.
 */
@RestController
@RequestMapping("/api/v1/minecraft")
public class MinecraftController {
    private static final Logger LOG = LoggerFactory.getLogger(MinecraftController.class);
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}");
    private static final long CHALLENGE_MS = 120_000, SIGHTING_MS = 120_000;

    private record Challenge(String serverId, long expires) {}
    private record Sighting(Set<String> uuids, long at) {}

    private final org.springframework.transaction.support.TransactionTemplate transaction;
    private final JdbcClient db;
    private final UserService users;
    private final Presence presence;
    private final RateLimiter limiter;
    private final Props props;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final SecureRandom random = new SecureRandom();
    private final Map<Long, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<Long, Sighting> sightings = new ConcurrentHashMap<>();

    public MinecraftController(JdbcClient db, UserService users, Presence presence, RateLimiter limiter, Props props, JsonMapper json, org.springframework.transaction.support.TransactionTemplate transaction) {
        this.transaction = transaction;
        this.db = db;
        this.users = users;
        this.presence = presence;
        this.limiter = limiter;
        this.props = props;
        this.json = json;
    }

    @PostMapping("/link/start")
    public Map<String, Object> start(@RequestAttribute(AuthInterceptor.UID) long uid) {
        limiter.check("mclink:" + uid, 5, 60_000);
        byte[] b = new byte[20];
        random.nextBytes(b);
        String serverId = HexFormat.of().formatHex(b);
        challenges.values().removeIf(c -> c.expires() < System.currentTimeMillis());
        challenges.put(uid, new Challenge(serverId, System.currentTimeMillis() + CHALLENGE_MS));
        return Map.of("serverId", serverId);
    }

    @PostMapping("/link/verify")
    public Map<String, Object> verify(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("mcverify:" + uid, 5, 60_000);
        Challenge c = challenges.remove(uid);
        if (c == null || c.expires() < System.currentTimeMillis() || !c.serverId().equals(body.get("serverId")))
            throw ApiException.badRequest("link_expired", "Start linking again");
        if (!(body.get("username") instanceof String name) || !NAME.matcher(name).matches())
            throw ApiException.badRequest("invalid_request", "username must be a Minecraft name");
        JsonNode profile = hasJoined(name, c.serverId());
        if (profile == null) throw ApiException.forbidden("not_verified", "Mojang did not confirm this Minecraft account");
        String uuid = dashed(profile.path("id").asString(""));
        String confirmedName = profile.path("name").asString(name);
        try { // only now: Mojang can take seconds to answer, and an open transaction would keep a database connection from the others
            transaction.executeWithoutResult(t -> {
                // The newest proof wins: a Minecraft account can only be linked to one CraftPhone account.
                db.sql("UPDATE users SET mc_uuid = NULL, mc_name = NULL, mc_verified_at = NULL WHERE mc_uuid = ? AND id <> ?").params(uuid, uid).update();
                db.sql("UPDATE users SET mc_uuid = ?, mc_name = ?, mc_verified_at = ? WHERE id = ?").params(uuid, confirmedName, System.currentTimeMillis(), uid).update();
            });
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("link_conflict", "Try again");
        }
        return users.self(uid);
    }

    @DeleteMapping("/link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unlink(@RequestAttribute(AuthInterceptor.UID) long uid) {
        db.sql("UPDATE users SET mc_uuid = NULL, mc_name = NULL, mc_verified_at = NULL WHERE id = ?").param(uid).update();
    }

    /**
     * Body {"players": ["uuid", ...]} (the Minecraft players this game sees on its server, at most 200).
     * Answers which of them are holding their phone, for those who really see each other and allow it,
     * and records "recently met" for both sides when both allow it.
     */
    @PostMapping("/nearby")
    public Map<String, Object> nearby(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("nearby:" + uid, 30, 60_000);
        if (!(body.get("players") instanceof List<?> list) || list.size() > 200) throw ApiException.badRequest("invalid_request", "players: up to 200 UUIDs");
        Set<String> seen = new HashSet<>();
        for (Object o : list) if (o instanceof String s && UUID_RE.matcher(s).matches()) seen.add(dashed(s));
        long now = System.currentTimeMillis();
        sightings.values().removeIf(s -> now - s.at() > SIGHTING_MS);
        sightings.put(uid, new Sighting(Set.copyOf(seen), now));
        Map<String, Object> me = users.row(uid);
        String myUuid = me.get("mc_verified_at") == null ? null : (String) me.get("mc_uuid");
        Map<String, Object> holding = new LinkedHashMap<>();
        if (myUuid == null) return Map.of("players", holding, "linked", false);
        if (seen.isEmpty()) return Map.of("players", holding, "linked", true);
        for (Map<String, Object> r : db.sql("SELECT id, mc_uuid, show_held_phone, allow_encounters FROM users WHERE mc_uuid IN (:seen) AND mc_verified_at IS NOT NULL")
                .param("seen", seen).query().listOfRows()) {
            String uuid = (String) r.get("mc_uuid");
            long other = ((Number) r.get("id")).longValue();
            Sighting theirs = sightings.get(other);
            if (other == uid || theirs == null || now - theirs.at() > SIGHTING_MS || !theirs.uuids().contains(myUuid)) continue;
            if (users.blockedEitherWay(uid, other)) continue;
            if (Boolean.TRUE.equals(r.get("allow_encounters")) && Boolean.TRUE.equals(me.get("allow_encounters"))) recordEncounter(uid, other, now);
            if (Boolean.TRUE.equals(r.get("show_held_phone"))) holding.put(uuid, presence.activity(other).holdingPhone());
        }
        return Map.of("players", holding, "linked", true);
    }

    private void recordEncounter(long uid, long other, long now) {
        if (db.sql("UPDATE encounters SET last_seen = ? WHERE user_id = ? AND other_id = ?").params(now, uid, other).update() == 0) {
            try {
                db.sql("INSERT INTO encounters (user_id, other_id, last_seen) VALUES (?, ?, ?)").params(uid, other, now).update();
            } catch (DuplicateKeyException ignored) { /* raced with our own previous report */ }
        }
    }

    /** Mojang's answer for a server join with this id, or null when not confirmed. */
    private JsonNode hasJoined(String name, String serverId) {
        String url = props.mojangSessionUrl() + "/session/minecraft/hasJoined?username=" + URLEncoder.encode(name, StandardCharsets.UTF_8)
                + "&serverId=" + serverId;
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200 || r.body().isBlank()) return null;
            JsonNode n = json.readTree(r.body());
            return UUID_RE.matcher(n.path("id").asString("")).matches() ? n : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.unavailable("Mojang's session server did not answer");
        } catch (Exception e) {
            LOG.warn("hasJoined check failed: {}", e.toString());
            throw ApiException.unavailable("Mojang's session server did not answer");
        }
    }

    static String dashed(String id) {
        String h = id.replace("-", "").toLowerCase(Locale.ROOT);
        return h.substring(0, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16) + "-" + h.substring(16, 20) + "-" + h.substring(20);
    }
}
