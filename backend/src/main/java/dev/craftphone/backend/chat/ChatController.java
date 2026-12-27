package dev.craftphone.backend.chat;

import dev.craftphone.backend.common.ApiException;
import dev.craftphone.backend.common.AuthInterceptor;
import dev.craftphone.backend.common.Props;
import dev.craftphone.backend.common.RateLimiter;
import dev.craftphone.backend.e2ee.E2eeController;
import dev.craftphone.backend.e2ee.E2eeService;
import dev.craftphone.backend.realtime.Presence;
import dev.craftphone.backend.users.UserService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ChatController {
    private final ChatService chat;
    private final Presence presence;
    private final RateLimiter limiter;
    private final Props props;
    private final UserService users;
    private final JdbcClient db;

    private final ConversationLifecycle lifecycle;
    private final DeliveryLog log;

    public ChatController(ChatService chat, Presence presence, RateLimiter limiter, Props props, UserService users, JdbcClient db,
                          ConversationLifecycle lifecycle, DeliveryLog log) {
        this.lifecycle = lifecycle; this.log = log;
        this.chat = chat; this.presence = presence; this.limiter = limiter; this.props = props; this.users = users; this.db = db;
    }

    private static long num(Map<String, Object> body, String key) {
        if (body.get(key) instanceof Number n) return n.longValue();
        throw ApiException.badRequest("invalid_request", key + " is required");
    }

    private static String text(Map<String, Object> body, String key, int max) {
        if (!(body.get(key) instanceof String s) || s.isBlank()) throw ApiException.badRequest("invalid_request", key + " is required");
        String v = s.strip();
        if (v.length() > max) throw ApiException.badRequest("too_long", key + " is limited to " + max + " characters");
        return v;
    }

    @GetMapping("/conversations")
    public List<Map<String, Object>> list(@RequestAttribute(AuthInterceptor.UID) long uid) { return chat.list(uid); }

    @PostMapping("/conversations/direct")
    public Map<String, Object> direct(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        long id;
        try { id = chat.direct(uid, num(body, "userId")); }
        catch (DuplicateKeyException e) { id = chat.direct(uid, num(body, "userId")); } // both users opened it at once
        return chat.conversation(id, uid);
    }

    @PostMapping("/conversations/group")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> group(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestBody Map<String, Object> body) {
        if (!(body.get("memberIds") instanceof List<?> ids)) throw ApiException.badRequest("invalid_request", "memberIds is required");
        limiter.check("group:" + uid, 10, 60_000);
        List<Long> members = ids.stream().filter(Number.class::isInstance).map(o -> ((Number) o).longValue()).toList();
        long id = chat.group(uid, body.get("name") instanceof String s ? s : null, members, props.maxGroupMembers());
        Map<String, Object> c = chat.conversation(id, uid);
        for (Long m : chat.members(id)) if (m != uid) presence.send(m, "conversation.new", chat.conversation(id, m));
        return c;
    }

    @PatchMapping("/conversations/{id}")
    public Map<String, Object> rename(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        String role = chat.role(id, uid);
        if (!role.equals("owner") && !role.equals("admin")) throw ApiException.forbidden("not_admin", "Only group admins can rename");
        db.sql("UPDATE conversations SET name = ? WHERE id = ? AND type = 'group'").params(text(body, "name", 40), id).update();
        for (Long m : chat.members(id)) presence.send(m, "conversation.updated", chat.conversation(id, m));
        return chat.conversation(id, uid);
    }

    @PostMapping("/conversations/{id}/members")
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> addMember(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        String role = chat.role(id, uid);
        long add = num(body, "userId");
        if (!role.equals("owner") && !role.equals("admin")) throw ApiException.forbidden("not_admin", "Only group admins can add members");
        users.requirePerson(add);
        if (!users.areFriends(uid, add)) throw ApiException.forbidden("not_friends", "You can only add friends");
        db.sql("SELECT id FROM conversations WHERE id = ? FOR UPDATE").param(id).query(Long.class).single(); // two adds at once must not pass the size limit
        if (chat.members(id).contains(add)) throw ApiException.conflict("already_member", "Already in the group");
        if (chat.members(id).size() >= props.maxGroupMembers()) throw ApiException.badRequest("too_many_members", "Group is full");
        chat.addMember(id, add, "member", System.currentTimeMillis());
        presence.send(add, "conversation.new", chat.conversation(id, add));
        membersChanged(id);
        return chat.conversation(id, uid);
    }

    /** Admins remove members; anyone may remove themselves (leave). */
    @DeleteMapping("/conversations/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @PathVariable long userId) {
        String role = chat.role(id, uid);
        if (userId != uid && !role.equals("owner") && !role.equals("admin")) throw ApiException.forbidden("not_admin", "Only group admins can remove members");
        if (chat.role(id, userId).equals("owner") && userId != uid) throw ApiException.forbidden("owner", "The owner cannot be removed");
        lifecycle.removeMember(id, userId); // last one out deletes it; an owner leaving hands the group on
        membersChanged(id);
    }

    /** Tells the members' devices to change the encryption keys. */
    private void membersChanged(long id) { presence.sendAll(chat.members(id), "e2ee.changed", Map.of("conversationId", id)); }

    @GetMapping("/conversations/{id}/messages")
    public List<Map<String, Object>> messages(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id,
                                              @RequestParam(required = false) Long after, @RequestParam(required = false) Long before,
                                              @RequestParam(defaultValue = "50") int limit) {
        return chat.page(uid, id, after, before, limit);
    }

    @PostMapping("/conversations/{id}/messages")
    public Map<String, Object> send(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        try { return store(uid, sid, id, body); }
        catch (ApiException e) { log.refused(id, uid, e); throw e; }
    }

    private Map<String, Object> store(long uid, long sid, long id, Map<String, Object> body) {
        limiter.check("msg:" + uid, props.messagesPerTenSeconds(), 10_000);
        String clientId = text(body, "clientId", 64);
        E2eeService.Cipher cipher = E2eeController.cipher(body);
        String text = cipher != null ? null : text(body, "body", 4000);
        Long replyTo = body.get("replyToId") instanceof Number n ? n.longValue() : null;
        boolean existed = chat.byClientId(uid, clientId).isPresent();
        Map<String, Object> m;
        try {
            m = chat.send(uid, sid, id, clientId, text, cipher, replyTo);
        } catch (DuplicateKeyException e) {
            return chat.byClientId(uid, clientId).orElseThrow(() -> e); // concurrent retry won the race
        }
        if (!existed) {
            log.stored(id, uid, m.get("id"), m.get("seq"));
            presence.sendAll(chat.members(id), "message.new", m);
        }
        return m;
    }

    @PatchMapping("/messages/{id}")
    public Map<String, Object> edit(@RequestAttribute(AuthInterceptor.UID) long uid, @RequestAttribute(AuthInterceptor.SID) long sid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        E2eeService.Cipher cipher = E2eeController.cipher(body);
        Map<String, Object> m = cipher == null ? chat.edit(uid, sid, id, null, text(body, "body", 4000), null)
                : chat.edit(uid, sid, id, text(body, "clientId", 64), null, cipher);
        presence.sendAll(chat.members(((Number) m.get("conversationId")).longValue()), "message.updated", m);
        return m;
    }

    @DeleteMapping("/messages/{id}")
    public Map<String, Object> delete(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id) {
        Map<String, Object> m = chat.delete(uid, id);
        presence.sendAll(chat.members(((Number) m.get("conversationId")).longValue()), "message.updated", m);
        return m;
    }

    @PostMapping("/conversations/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        chat.markRead(uid, id, num(body, "seq"));
        delivered(uid, id, body);
    }

    /** A device has received everything up to seq. The others are told, unless this player is invisible or hides their status. */
    @PostMapping("/conversations/{id}/delivered")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delivered(@RequestAttribute(AuthInterceptor.UID) long uid, @PathVariable long id, @RequestBody Map<String, Object> body) {
        long seq = num(body, "seq");
        chat.role(id, uid);
        long upTo = chat.markDelivered(uid, id, seq);
        if (upTo == 0) return;
        if (log.watched(id)) log.delivered(id, uid, upTo);
        if (!chat.receipts(uid)) return;
        presence.sendAll(chat.members(id).stream().filter(m -> m != uid).toList(), "receipt.delivered", Map.of("conversationId", id, "userId", uid, "seq", upTo));
    }
}
