package dev.craftphone.backend.games;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import dev.craftphone.games.BoardGame;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chess and tic-tac-toe between friends. A game waits for as long as it takes: both can play while the other is
 * offline. The server replays every game with the rules itself, so nobody can make a move or claim a win that isn't one.
 */
@RestController
@RequestMapping("/api/v1/games")
public class GameController {
    private static final int MAX_OPEN = 20;
    private final JdbcClient db;
    private final UserService users;
    private final Presence presence;
    private final RateLimiter limiter;
    private final SecureRandom random = new SecureRandom();

    public GameController(JdbcClient db, UserService users, Presence presence, RateLimiter limiter) {
        this.db = db; this.users = users; this.presence = presence; this.limiter = limiter;
    }

    /** Open games and the last finished ones, newest first. */
    @GetMapping
    public List<Map<String, Object>> list(@RequestAttribute(AuthInterceptor.UID) long uid) {
        return db.sql("SELECT * FROM games WHERE (inviter_id = ? OR invited_id = ?) AND status IN ('invited', 'active', 'finished') "
                + "ORDER BY CASE WHEN status = 'finished' THEN 1 ELSE 0 END, updated_at DESC LIMIT 40").params(uid, uid).query().listOfRows().stream().map(this::json).toList();
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) { return json(row(id, uid, false)); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, Object> invite(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        limiter.check("game:" + uid, 20, 60_000);
        if (!(body.get("type") instanceof String type) || BoardGame.create(type) == null) throw ApiException.badRequest("invalid_request", "type: chess or tictactoe");
        if (!(body.get("opponentId") instanceof Number n)) throw ApiException.badRequest("invalid_request", "opponentId is required");
        long other = n.longValue();
        if (other == uid || !users.areFriends(uid, other) || users.blockedEitherWay(uid, other)) throw ApiException.forbidden("not_friends", "You can only play with friends");
        users.requirePerson(other);
        var same = db.sql("SELECT id FROM games WHERE type = ? AND status IN ('invited', 'active') AND (inviter_id = ? AND invited_id = ? OR inviter_id = ? AND invited_id = ?)")
                .params(type, uid, other, other, uid).query(Long.class).list();
        if (!same.isEmpty()) return json(row(same.get(0), uid, false)); // one at a time: goes on with that one
        if (db.sql("SELECT COUNT(*) FROM games WHERE inviter_id = ? AND status IN ('invited', 'active')").param(uid).query(Long.class).single() >= MAX_OPEN)
            throw ApiException.conflict("too_many_games", "Finish some of your games first");
        long now = System.currentTimeMillis();
        db.sql("INSERT INTO games (type, inviter_id, invited_id, first_id, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'invited', ?, ?)")
                .params(type, uid, other, random.nextBoolean() ? uid : other, now, now).update();
        long id = db.sql("SELECT MAX(id) FROM games WHERE inviter_id = ?").param(uid).query(Long.class).single();
        return tell(id, "game.invited");
    }

    @PostMapping("/{id}/accept")
    @Transactional
    public Map<String, Object> accept(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Map<String, Object> g = row(id, uid, true);
        if (!g.get("status").equals("invited") || num(g, "invited_id") != uid) throw ApiException.conflict("not_invited", "This invitation is no longer open");
        set(id, "active", null, "");
        return tell(id, "game.updated");
    }

    /** The invited player declines; the one who asked takes the invitation back. */
    @PostMapping("/{id}/decline")
    @Transactional
    public Map<String, Object> decline(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Map<String, Object> g = row(id, uid, true);
        if (!g.get("status").equals("invited")) throw ApiException.conflict("not_invited", "This invitation is no longer open");
        set(id, num(g, "invited_id") == uid ? "declined" : "cancelled", null, "");
        return tell(id, "game.updated");
    }

    /** Body {"index": how many moves were made before, "move": "e2e4"}. The index makes a repeated request harmless. */
    @PostMapping("/{id}/moves")
    @Transactional
    public Map<String, Object> move(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        Map<String, Object> g = row(id, uid, true);
        if (!(body.get("move") instanceof String move) || move.length() > 5 || !(body.get("index") instanceof Number index)) throw ApiException.badRequest("invalid_request", "index and move are required");
        List<String> moves = moves(g);
        if (index.intValue() == moves.size() - 1 && moves.get(moves.size() - 1).equals(move)) return json(g); // sent again after a lost answer
        if (!g.get("status").equals("active")) throw ApiException.conflict("not_active", "This game is not running");
        BoardGame game = BoardGame.replay((String) g.get("type"), moves);
        if (index.intValue() != moves.size() || (game.firstToMove() ? num(g, "first_id") : second(g)) != uid) throw ApiException.conflict("not_your_turn", "It is not your turn");
        if (!game.play(move)) throw ApiException.badRequest("illegal_move", "The rules don't allow that move");
        db.sql("UPDATE games SET moves = ? WHERE id = ?").params(String.join(" ", game.moves()), id).update();
        BoardGame.Result r = game.result();
        set(id, r == BoardGame.Result.RUNNING ? "active" : "finished",
                r == BoardGame.Result.FIRST_WINS ? (Long) num(g, "first_id") : r == BoardGame.Result.SECOND_WINS ? (Long) second(g) : null, game.reason());
        return tell(id, "game.updated");
    }

    @PostMapping("/{id}/resign")
    @Transactional
    public Map<String, Object> resign(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Map<String, Object> g = row(id, uid, true);
        if (!g.get("status").equals("active")) throw ApiException.conflict("not_active", "This game is not running");
        set(id, "finished", num(g, "inviter_id") == uid ? num(g, "invited_id") : num(g, "inviter_id"), "resigned");
        return tell(id, "game.updated");
    }

    // ---- helpers ----

    private Map<String, Object> row(long id, long uid, boolean lock) {
        return db.sql("SELECT * FROM games WHERE id = ? AND (inviter_id = ? OR invited_id = ?)" + (lock ? " FOR UPDATE" : "")).params(id, uid, uid).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("Game"));
    }

    private void set(long id, String status, Long winner, String reason) {
        db.sql("UPDATE games SET status = ?, winner_id = ?, reason = ?, updated_at = ? WHERE id = ?").params(status, winner, reason, System.currentTimeMillis(), id).update();
    }

    private Map<String, Object> tell(long id, String event) {
        Map<String, Object> g = db.sql("SELECT * FROM games WHERE id = ?").param(id).query().singleRow(), out = json(g);
        presence.sendAll(List.of(num(g, "inviter_id"), num(g, "invited_id")), event, out);
        return out;
    }

    private static long num(Map<String, Object> g, String k) { return ((Number) g.get(k)).longValue(); }
    private static long second(Map<String, Object> g) { return num(g, "first_id") == num(g, "inviter_id") ? num(g, "invited_id") : num(g, "inviter_id"); }
    private static List<String> moves(Map<String, Object> g) { String m = (String) g.get("moves"); return m.isEmpty() ? new ArrayList<>() : List.of(m.split(" ")); }

    private Map<String, Object> json(Map<String, Object> g) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : List.of("id", "type", "status", "reason")) m.put(k, g.get(k));
        m.put("inviterId", num(g, "inviter_id"));
        m.put("first", users.summary(num(g, "first_id")));
        m.put("second", users.summary(second(g)));
        m.put("moves", moves(g));
        m.put("winnerId", g.get("winner_id"));
        m.put("updatedAt", g.get("updated_at"));
        return m;
    }
}
