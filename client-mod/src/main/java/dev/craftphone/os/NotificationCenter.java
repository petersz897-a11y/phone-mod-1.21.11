package dev.craftphone.os;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe: network threads post, the render thread reads. Bounded so it cannot grow forever. */
public final class NotificationCenter {
    private static final int MAX = 100;
    private final List<Notification> items = new ArrayList<>();
    private final Set<Long> unread = new HashSet<>();
    private final Set<String> mutedApps = new HashSet<>();
    private final AtomicLong ids = new AtomicLong();
    private volatile Notification latestToast;
    private volatile long latestToastAt;

    public synchronized Notification post(String appId, String title, String body, String target) {
        if (mutedApps.contains(appId)) return null;
        Notification n = new Notification(ids.incrementAndGet(), appId, title, body, System.currentTimeMillis(), target);
        items.add(0, n);
        unread.add(n.id());
        while (items.size() > MAX) unread.remove(items.remove(items.size() - 1).id());
        latestToast = n;
        latestToastAt = n.time();
        return n;
    }

    public synchronized List<Notification> all() { return Collections.unmodifiableList(new ArrayList<>(items)); }
    public synchronized int unreadCount() { return unread.size(); }
    public synchronized int unreadFor(String appId) {
        int c = 0;
        for (Notification n : items) if (n.appId().equals(appId) && unread.contains(n.id())) c++;
        return c;
    }
    public synchronized void markRead(long id) { unread.remove(id); }
    public synchronized void markAppRead(String appId) { for (Notification n : items) if (n.appId().equals(appId)) unread.remove(n.id()); }
    public synchronized void markAllRead() { unread.clear(); }
    public synchronized void dismiss(long id) { items.removeIf(n -> n.id() == id); unread.remove(id); }
    public synchronized void clear() { items.clear(); unread.clear(); }
    public synchronized boolean isMuted(String appId) { return mutedApps.contains(appId); }
    public synchronized void setMuted(String appId, boolean muted) { if (muted) mutedApps.add(appId); else mutedApps.remove(appId); }

    public Notification latestToast() { return latestToast; }
    public long latestToastAt() { return latestToastAt; }
}
