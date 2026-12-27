package dev.craftphone.backend.e2ee;

import dev.craftphone.backend.chat.ChatService;
import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import org.springframework.web.bind.annotation.*;

import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Devices, key packages and group changes for end-to-end encryption. Everything secret in here is already encrypted by the clients. */
@RestController
@RequestMapping("/api/v1/e2ee")
public class E2eeController {
    private static final int MAX_KEY_PACKAGE = 4000, MAX_HANDSHAKE = 400_000, MAX_MESSAGE = 24_000, MAX_DEVICES = 1000; // Base64 characters
    private final E2eeService e2ee;
    private final ChatService chat;
    private final Presence presence;
    private final RateLimiter limiter;

    public E2eeController(E2eeService e2ee, ChatService chat, Presence presence, RateLimiter limiter) {
        this.e2ee = e2ee; this.chat = chat; this.presence = presence; this.limiter = limiter;
    }

    private static String base64(Object v, String key, int max) {
        if (!(v instanceof String s) || s.isEmpty() || s.length() > max) throw ApiException.badRequest("invalid_request", key + " must be 1-" + max + " Base64 characters");
        try { Base64.getDecoder().decode(s); return s; }
        catch (IllegalArgumentException e) { throw ApiException.badRequest("invalid_request", key + " must be Base64"); }
    }

    private static long num(Object v, String key) {
        if (v instanceof Number n) return n.longValue();
        throw ApiException.badRequest("invalid_request", key + " is required");
    }

    private static List<?> list(Object v, String key, int max) {
        if (v instanceof List<?> l && l.size() <= max) return l;
        throw ApiException.badRequest("invalid_request", key + " must be a list of up to " + max);
    }

    private static String deviceId(Object v) {
        if (v instanceof String s && s.matches("[A-Za-z0-9-]{8,36}")) return s;
        throw ApiException.badRequest("invalid_request", "Invalid device id");
    }

    private static Set<String> devices(Object v) {
        Set<String> out = new HashSet<>();
        for (Object o : list(v, "devices", MAX_DEVICES)) out.add(deviceId(o));
        return out;
    }

    /** The encrypted body of a message request, or null when it has none. */
    public static E2eeService.Cipher cipher(Map<String, Object> body) {
        if (!(body.get("e2ee") instanceof Map<?, ?> c)) return null;
        return new E2eeService.Cipher(num(c.get("generation"), "generation"), num(c.get("epoch"), "epoch"), base64(c.get("data"), "data", MAX_MESSAGE));
    }

    @PutMapping("/device")
    public Map<String, Object> device(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid, @RequestBody Map<String, Object> body) {
        limiter.check("e2ee-device:" + uid, 30, 60_000);
        List<String> packages = list(body.get("keyPackages"), "keyPackages", E2eeService.MAX_KEY_PACKAGES).stream().map(p -> base64(p, "keyPackages", MAX_KEY_PACKAGE)).toList();
        return Map.of("keyPackages", e2ee.register(uid, sid, deviceId(body.get("deviceId")), base64(body.get("signatureKey"), "signatureKey", 100),
                base64(body.get("lastResort"), "lastResort", MAX_KEY_PACKAGE), packages));
    }

    @GetMapping("/conversations/{id}")
    public Map<String, Object> state(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid, @PathVariable long id, @RequestParam(defaultValue = "0") long after) {
        return e2ee.state(uid, sid, id, after);
    }

    @PostMapping("/conversations/{id}/key-packages")
    public List<Map<String, Object>> claim(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        limiter.check("e2ee-claim:" + uid, 60, 60_000); // one-time packages are used up by this
        return e2ee.claim(uid, id, devices(body.get("devices")));
    }

    @PostMapping("/conversations/{id}/commits")
    public Map<String, Object> commit(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        limiter.check("e2ee-commit:" + uid, 60, 60_000);
        limiter.check("e2ee-commits:" + uid, 200, 3_600_000); // the log keeps them, so a member can't fill the disk quickly
        Set<String> devices = devices(body.get("devices"));
        int max = Math.min(MAX_HANDSHAKE, 8_000 + 2_000 * devices.size()); // four times what 50 devices really need
        String commit = body.get("commit") == null ? null : base64(body.get("commit"), "commit", max);
        String welcome = commit != null && body.get("welcome") == null ? null : base64(body.get("welcome"), "welcome", max);
        Map<String, Object> r = e2ee.commit(uid, sid, id, num(body.get("generation"), "generation"), num(body.get("epoch"), "epoch"), commit, welcome, devices);
        presence.sendAll(chat.members(id), "e2ee.changed", Map.of("conversationId", id));
        return r;
    }
}
