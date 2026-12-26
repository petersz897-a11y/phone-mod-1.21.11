package dev.craftphone.backend.gifts;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.users.UserService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Free cosmetic gifts. The database is the only authority on ownership: a transfer decrements the sender with
 * "count > 0" in the WHERE clause, so concurrent sends can never go below zero, and the (sender, idempotency key)
 * unique constraint makes a retried send a no-op.
 */
@Service
public class GiftService {
    public static final long DAILY_COOLDOWN_MS = 20 * 3_600_000L;
    private static final Map<String, Integer> STARTER = Map.of("rose", 5, "heart", 3, "star", 2);
    private static final Map<String, Integer> DAILY = Map.of("rose", 3, "heart", 1);

    private final JdbcClient db;
    private final UserService users;

    public GiftService(JdbcClient db, UserService users) {
        this.db = db;
        this.users = users;
    }

    public void grantStarter(long uid) { STARTER.forEach((g, n) -> add(uid, g, n)); }

    private void add(long uid, String gift, int n) {
        int updated = db.sql("UPDATE gift_inventory SET count = count + ? WHERE user_id = ? AND gift_id = ?").params(n, uid, gift).update();
        if (updated == 0) db.sql("INSERT INTO gift_inventory (user_id, gift_id, count) VALUES (?, ?, ?)").params(uid, gift, n).update();
    }

    public List<Map<String, Object>> catalog() {
        return db.sql("SELECT id, name, glyph, color, rarity, collection FROM gifts ORDER BY sort_order").query().listOfRows();
    }

    public Map<String, Object> inventory(long uid) {
        var items = db.sql("SELECT gift_id, count FROM gift_inventory WHERE user_id = ? AND count > 0").param(uid).query().listOfRows().stream()
                .map(r -> Map.<String, Object>of("giftId", r.get("gift_id"), "count", r.get("count"))).toList();
        long last = db.sql("SELECT last_daily_claim FROM users WHERE id = ?").param(uid).query(Long.class).single();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("nextDailyAt", last + DAILY_COOLDOWN_MS > System.currentTimeMillis() ? last + DAILY_COOLDOWN_MS : null);
        return out;
    }

    @Transactional
    public Map<String, Object> claimDaily(long uid) {
        long now = System.currentTimeMillis();
        int ok = db.sql("UPDATE users SET last_daily_claim = ? WHERE id = ? AND last_daily_claim <= ?").params(now, uid, now - DAILY_COOLDOWN_MS).update();
        if (ok == 0) throw ApiException.conflict("not_yet", "Daily gifts were already claimed. Come back later.");
        DAILY.forEach((g, n) -> add(uid, g, n));
        return inventory(uid);
    }

    public Optional<Map<String, Object>> byKey(long from, String key) {
        return db.sql("SELECT * FROM gift_transfers WHERE from_id = ? AND idempotency_key = ?").params(from, key).query().listOfRows().stream().findFirst().map(this::toJson);
    }

    @Transactional
    public Map<String, Object> send(long from, long to, String giftId, String message, String key) {
        Optional<Map<String, Object>> done = byKey(from, key);
        if (done.isPresent()) return done.get();
        if (from == to) throw ApiException.badRequest("invalid_request", "You cannot gift yourself");
        users.requirePerson(to);
        if (!users.areFriends(from, to) || users.blockedEitherWay(from, to)) throw ApiException.forbidden("not_friends", "You can only send gifts to friends");
        if (db.sql("SELECT COUNT(*) FROM gifts WHERE id = ?").param(giftId).query(Long.class).single() == 0) throw ApiException.notFound("Gift");
        int taken = db.sql("UPDATE gift_inventory SET count = count - 1 WHERE user_id = ? AND gift_id = ? AND count > 0").params(from, giftId).update();
        if (taken == 0) throw ApiException.conflict("not_owned", "You don't have that gift");
        add(to, giftId, 1);
        db.sql("INSERT INTO gift_transfers (from_id, to_id, gift_id, message, idempotency_key, created_at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(from, to, giftId, message, key, System.currentTimeMillis()).update();
        return byKey(from, key).orElseThrow();
    }

    public List<Map<String, Object>> history(long uid) {
        return db.sql("SELECT * FROM gift_transfers WHERE from_id = ? OR to_id = ? ORDER BY created_at DESC LIMIT 100").params(uid, uid)
                .query().listOfRows().stream().map(this::toJson).toList();
    }

    private Map<String, Object> toJson(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        String giftId = (String) r.get("gift_id");
        m.put("id", ((Number) r.get("id")).longValue());
        m.put("giftId", giftId);
        m.put("giftName", db.sql("SELECT name FROM gifts WHERE id = ?").param(giftId).query(String.class).single());
        m.put("from", users.summary(((Number) r.get("from_id")).longValue()));
        m.put("to", users.summary(((Number) r.get("to_id")).longValue()));
        m.put("message", r.get("message"));
        m.put("createdAt", r.get("created_at"));
        return m;
    }
}
