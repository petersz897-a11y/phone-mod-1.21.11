package dev.craftphone.backend.maintenance;

import dev.craftphone.backend.calls.CallService;
import dev.craftphone.backend.chat.ConversationLifecycle;
import dev.craftphone.backend.e2ee.E2eeService;
import dev.craftphone.backend.shared.SharedState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Periodic, idempotent tidy-up: running it twice changes nothing the second time. With several replicas only one runs
 * it per interval (a lock in the shared state). Covers what the request paths can leave behind: conversations nobody
 * is in, groups without an owner, memberships pointing at missing rows (only possible if foreign keys were bypassed),
 * friend requests older than 90 days, sessions that ended over a week ago, audit entries older than 90 days, key changes every device has, and call history rows still marked ringing/active for calls no replica has.
 */
@Component
public class CleanupJob {
    private static final Logger LOG = LoggerFactory.getLogger(CleanupJob.class);
    static final long FRIEND_REQUEST_MAX_AGE_MS = TimeUnit.DAYS.toMillis(90);
    /** A call row is written just before its shared state; give a starting call this long before judging it stale. */
    static final long CALL_MIN_AGE_MS = TimeUnit.MINUTES.toMillis(2);

    static final long KEY_CHANGE_MIN_AGE_MS = TimeUnit.DAYS.toMillis(90);

    static final long ENDED_SESSION_MS = TimeUnit.DAYS.toMillis(7), AUDIT_MAX_AGE_MS = TimeUnit.DAYS.toMillis(90);

    public record Result(int orphanedMemberships, int ownersPromoted, int emptyConversations, int friendRequests, int staleCalls, int keyChanges, int sessions, int auditEntries) {
        int total() { return orphanedMemberships + ownersPromoted + emptyConversations + friendRequests + staleCalls + keyChanges + sessions + auditEntries; }
    }

    private final JdbcClient db;
    private final ConversationLifecycle lifecycle;
    private final CallService calls;
    private final SharedState shared;
    private final E2eeService e2ee;
    private final long intervalMs;

    public CleanupJob(JdbcClient db, ConversationLifecycle lifecycle, CallService calls, SharedState shared, E2eeService e2ee,
                      @Value("${craftphone.cleanup.interval-ms:3600000}") long intervalMs) {
        this.db = db; this.lifecycle = lifecycle; this.calls = calls; this.shared = shared; this.e2ee = e2ee; this.intervalMs = intervalMs;
    }

    @Scheduled(initialDelayString = "${craftphone.cleanup.initial-delay-ms:60000}", fixedDelayString = "${craftphone.cleanup.interval-ms:3600000}")
    public void scheduled() {
        try {
            if (!shared.putIfAbsent("cp:cleanup", shared.instanceId(), intervalMs / 2)) return; // another replica has it
            Result r = run(System.currentTimeMillis());
            if (r.total() > 0) LOG.info("Cleanup: {}", r);
        } catch (RuntimeException e) {
            LOG.warn("Cleanup failed, will retry next interval", e);
        }
    }

    public Result run(long now) {
        int orphans = db.sql("DELETE FROM conversation_members WHERE user_id NOT IN (SELECT id FROM users) "
                + "OR conversation_id NOT IN (SELECT id FROM conversations)").update();
        List<Long> ownerless = db.sql("SELECT c.id FROM conversations c WHERE c.type = 'group' "
                + "AND EXISTS (SELECT 1 FROM conversation_members m WHERE m.conversation_id = c.id) "
                + "AND NOT EXISTS (SELECT 1 FROM conversation_members m WHERE m.conversation_id = c.id AND m.role = 'owner')").query(Long.class).list();
        lifecycle.afterMembersLeft(ownerless);
        int empty = db.sql("DELETE FROM conversations WHERE NOT EXISTS "
                + "(SELECT 1 FROM conversation_members m WHERE m.conversation_id = conversations.id)").update();
        int requests = db.sql("DELETE FROM friend_requests WHERE created_at < ?").param(now - FRIEND_REQUEST_MAX_AGE_MS).update();
        int stale = 0;
        for (Long id : db.sql("SELECT id FROM calls WHERE status <> 'ended' AND created_at < ?").param(now - CALL_MIN_AGE_MS).query(Long.class).list()) {
            if (calls.closeIfAbandoned(id)) stale++;
        }
        // A session with an encryption device stays: that phone may come back, and nobody else may take its device id.
        int sessions = db.sql("DELETE FROM sessions WHERE (refresh_expires < ? OR revoked = TRUE AND last_used < ?) AND id NOT IN (SELECT session_id FROM e2ee_devices)").params(now - ENDED_SESSION_MS, now - ENDED_SESSION_MS).update();
        int audit = db.sql("DELETE FROM audit_log WHERE created_at < ?").param(now - AUDIT_MAX_AGE_MS).update();
        return new Result(orphans, ownerless.size(), empty, requests, stale, e2ee.trimKeyChanges(now - KEY_CHANGE_MIN_AGE_MS), sessions, audit);
    }
}
