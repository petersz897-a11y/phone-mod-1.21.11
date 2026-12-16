package dev.craftphone.net;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where the refresh token lives between game sessions: only in the operating system's secret store. A token is
 * only considered saved once it reads back identically. When no store works the token is kept in memory and the
 * session ends with the game. Tokens are never logged.
 */
public final class TokenVault {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private final CredentialStore store;
    private final java.util.function.Supplier<String> target;
    private volatile boolean secure;
    private volatile String problem;

    public TokenVault(CredentialStore store, java.util.function.Supplier<String> target) { this.store = store; this.target = target; }

    /** Whether the last token was stored securely (verified by reading it back). */
    public boolean secure() { return secure; }
    /** Why the token could not be stored, for the Account app; null when it was. */
    public String problem() { return problem; }
    public String storeName() { return store == null ? "none" : store.name(); }

    /** The saved token, or null. */
    public String load() {
        if (store == null) return null;
        try { String t = store.read(target.get()); secure = t != null; return t; }
        catch (Throwable e) { LOG.warn("[CraftPhone] Could not read the saved sign-in from {}: {}", store.name(), e.getClass().getSimpleName()); return null; }
    }

    /** Stores a token and reads it back; returns true only when the store really holds it. */
    public boolean save(String token) {
        if (store == null) return fail("This system has no secure credential store CraftPhone can use");
        try {
            store.write(target.get(), token);
            if (!token.equals(store.read(target.get()))) return fail(store.name() + " did not return the saved sign-in");
            secure = true;
            problem = null;
            return true;
        } catch (Throwable e) {
            LOG.warn("[CraftPhone] {} refused the sign-in token: {}", store.name(), e.getClass().getSimpleName());
            return fail(store.name() + " is not available");
        }
    }

    private boolean fail(String why) {
        secure = false;
        problem = why;
        try { if (store != null) store.delete(target.get()); } catch (Throwable ignored) { } // never leave a half-written or stale token
        return false;
    }

    public void clear() {
        secure = false;
        problem = null;
        if (store == null) return;
        try { store.delete(target.get()); } catch (Throwable e) { LOG.warn("[CraftPhone] Could not remove the saved sign-in: {}", e.getClass().getSimpleName()); }
    }
}
