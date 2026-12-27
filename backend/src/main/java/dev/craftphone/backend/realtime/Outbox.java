package dev.craftphone.backend.realtime;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A connection with a waiting line of its own: sending never blocks the sender, so one player's bad connection delays
 * nobody else. When the line is full, audio drops its oldest packet; an event connection is closed, and the phone
 * catches up when it reconnects. Also keeps when the other side was last heard and how many frames it sent.
 */
public final class Outbox extends WebSocketSessionDecorator {
    private static final String HEARD = "heard", WINDOW = "window", COUNT = "count";
    // Threads, not virtual ones: a stuck socket write would pin the few carriers a small server has.
    private static final ExecutorService SENDERS = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "ws-send"); t.setDaemon(true); return t; });

    private final int max;
    private final boolean dropOldest;
    private final ArrayDeque<Object> line = new ArrayDeque<>(); // messages, then possibly a CloseStatus; guarded by itself
    private boolean sending, closing;

    public Outbox(WebSocketSession s, int max, boolean dropOldest) { super(s); this.max = max; this.dropOldest = dropOldest; heard(s); }

    @Override public void sendMessage(WebSocketMessage<?> m) {
        synchronized (line) {
            if (closing) return;
            if (line.size() >= max) {
                if (!dropOldest) { line.clear(); add(CloseStatus.SESSION_NOT_RELIABLE); closing = true; return; }
                line.poll();
            }
            add(m);
        }
    }

    /** After what is already waiting. */
    @Override public void close(CloseStatus status) { synchronized (line) { if (!closing) { closing = true; add(status); } } }
    @Override public void close() { close(CloseStatus.NORMAL); }

    private void add(Object o) {
        line.add(o);
        if (!sending) { sending = true; SENDERS.execute(this::drain); }
    }

    private void drain() {
        while (true) {
            Object next;
            synchronized (line) { next = line.poll(); if (next == null) { sending = false; return; } }
            try {
                if (next instanceof CloseStatus c) getDelegate().close(c);
                else if (isOpen()) getDelegate().sendMessage((WebSocketMessage<?>) next);
            } catch (Exception e) {
                try { getDelegate().close(CloseStatus.SESSION_NOT_RELIABLE); } catch (Exception ignored) { }
            }
        }
    }

    // ---- whether somebody is still there ----

    public static void heard(WebSocketSession s) { s.getAttributes().put(HEARD, System.nanoTime()); }

    public static long silentFor(WebSocketSession s) { return s.getAttributes().get(HEARD) instanceof Long at ? (System.nanoTime() - at) / 1_000_000 : 0; }

    /** Asks for a sign of life and closes the connection after too long without one: a lost network never says goodbye. */
    public static boolean alive(WebSocketSession s, long maxSilenceMs) {
        try {
            if (silentFor(s) > maxSilenceMs) { s.close(CloseStatus.SESSION_NOT_RELIABLE); return false; }
            s.sendMessage(new PingMessage());
        } catch (Exception e) { return false; }
        return true;
    }

    /** At most this many frames per window from one connection. */
    public static boolean allow(WebSocketSession s, int frames, long windowMs) {
        var a = s.getAttributes();
        long now = System.currentTimeMillis() / windowMs;
        if (!Long.valueOf(now).equals(a.put(WINDOW, now))) a.put(COUNT, 0);
        int n = (Integer) a.getOrDefault(COUNT, 0) + 1;
        a.put(COUNT, n);
        return n <= frames;
    }
}
