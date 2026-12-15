package dev.craftphone.backend.gifts;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/gifts")
public class GiftController {
    private final GiftService gifts;
    private final Presence presence;
    private final RateLimiter limiter;

    public GiftController(GiftService gifts, Presence presence, RateLimiter limiter) {
        this.gifts = gifts;
        this.presence = presence;
        this.limiter = limiter;
    }

    @GetMapping("/catalog")
    public List<Map<String, Object>> catalog() { return gifts.catalog(); }

    @GetMapping("/inventory")
    public Map<String, Object> inventory(@RequestAttribute(AuthInterceptor.UID) long uid) { return gifts.inventory(uid); }

    @GetMapping("/history")
    public List<Map<String, Object>> history(@RequestAttribute(AuthInterceptor.UID) long uid) { return gifts.history(uid); }

    @PostMapping("/daily")
    public Map<String, Object> daily(@RequestAttribute(AuthInterceptor.UID) long uid) { return gifts.claimDaily(uid); }

    @PostMapping("/send")
    public Map<String, Object> send(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("gift:" + uid, 20, 60_000);
        if (!(body.get("toUserId") instanceof Number to)) throw ApiException.badRequest("invalid_request", "toUserId is required");
        if (!(body.get("giftId") instanceof String giftId)) throw ApiException.badRequest("invalid_request", "giftId is required");
        if (!(body.get("idempotencyKey") instanceof String key) || key.isBlank() || key.length() > 64)
            throw ApiException.badRequest("invalid_request", "idempotencyKey is required (max 64 characters)");
        String message = body.get("message") instanceof String s ? s.strip() : "";
        if (message.length() > 120) throw ApiException.badRequest("too_long", "Gift messages are limited to 120 characters");
        boolean repeat = gifts.byKey(uid, key).isPresent();
        Map<String, Object> t;
        try {
            t = gifts.send(uid, to.longValue(), giftId, message, key);
        } catch (DuplicateKeyException e) {
            return gifts.byKey(uid, key).orElseThrow(() -> e);
        }
        if (!repeat) presence.send(to.longValue(), "gift.received", t);
        return t;
    }
}
