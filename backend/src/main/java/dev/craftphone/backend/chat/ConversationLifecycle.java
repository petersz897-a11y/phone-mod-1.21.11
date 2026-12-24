package dev.craftphone.backend.chat;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

/**
 * What happens to conversations when members go away. A conversation lives while it has members: the others keep it
 * and its history. One left with no members is deleted with its messages (and call history). A group that lost its
 * owner gets a new one (the longest-standing admin, else the longest-standing member), so it can still be managed.
 * The deleted user's own messages go with their account (ON DELETE CASCADE), as before.
 */
@Service
public class ConversationLifecycle {
    private final JdbcClient db;

    public ConversationLifecycle(JdbcClient db) { this.db = db; }

    /** Deletes the user and tidies their conversations, all in the caller's transaction. */
    @Transactional
    public void deleteUser(long uid) {
        List<Long> convs = db.sql("SELECT conversation_id FROM conversation_members WHERE user_id = ?").param(uid).query(Long.class).list();
        db.sql("DELETE FROM users WHERE id = ?").param(uid).update(); // memberships, messages, friendships... cascade
        afterMembersLeft(convs);
    }

    @Transactional
    public void removeMember(long conv, long uid) {
        db.sql("DELETE FROM conversation_members WHERE conversation_id = ? AND user_id = ?").params(conv, uid).update();
        afterMembersLeft(List.of(conv));
    }

    /** Call after removing members. Returns how many conversations were deleted for being empty. */
    @Transactional
    public int afterMembersLeft(Collection<Long> convs) {
        int deleted = 0;
        for (long conv : convs) {
            deleted += db.sql("DELETE FROM conversations WHERE id = ? AND NOT EXISTS "
                    + "(SELECT 1 FROM conversation_members m WHERE m.conversation_id = conversations.id)").param(conv).update();
            promoteOwnerIfMissing(conv);
        }
        return deleted;
    }

    /** Returns true if a group had members but no owner and one was promoted. */
    boolean promoteOwnerIfMissing(long conv) {
        boolean ownerless = db.sql("SELECT COUNT(*) FROM conversations c WHERE c.id = ? AND c.type = 'group' "
                        + "AND EXISTS (SELECT 1 FROM conversation_members m WHERE m.conversation_id = c.id) "
                        + "AND NOT EXISTS (SELECT 1 FROM conversation_members m WHERE m.conversation_id = c.id AND m.role = 'owner')")
                .param(conv).query(Long.class).single() > 0;
        if (!ownerless) return false;
        Long next = db.sql("SELECT user_id FROM conversation_members WHERE conversation_id = ? "
                        + "ORDER BY CASE WHEN role = 'admin' THEN 0 ELSE 1 END, joined_at, user_id LIMIT 1")
                .param(conv).query(Long.class).single();
        db.sql("UPDATE conversation_members SET role = 'owner' WHERE conversation_id = ? AND user_id = ?").params(conv, next).update();
        return true;
    }
}
