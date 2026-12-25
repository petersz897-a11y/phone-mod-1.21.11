package dev.craftphone.voice;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** The call's audio socket (/voice). Reconnects with backoff while the call lasts; packets are dropped while down. */
final class VoiceConnection {
    interface Receiver { void packet(long sender, int seq, byte[] opus); }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String url;
    private final long callId;
    private final Supplier<String> token;
    private final Receiver receiver;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CraftPhone-Voice");
        t.setDaemon(true);
        return t;
    });
    private volatile WebSocket ws;
    private volatile boolean ready, closed;
    private volatile int attempts;
    private volatile Runnable onLost = () -> { };
    private final Object sendLock = new Object();
    private boolean sending;

    VoiceConnection(String baseUrl, long callId, Supplier<String> token, Receiver receiver) {
        this.url = baseUrl.replaceFirst("^http", "ws") + "/voice";
        this.callId = callId;
        this.token = token;
        this.receiver = receiver;
    }

    boolean ready() { return ready; }

    /** Called (on the socket's thread) each time the connection drops while the call lasts. */
    void onLost(Runnable r) { onLost = r; }

    void connect() {
        if (closed) return;
        HTTP.newWebSocketBuilder().buildAsync(URI.create(url), new WebSocket.Listener() {
            private final MessageParts packets = new MessageParts();
            private String text = "";

            @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                if (text.length() < MessageParts.MAX) text += data;
                if (last) {
                    if (text.contains("\"ready\"")) { ready = true; attempts = 0; }
                    text = "";
                }
                w.request(1);
                return null;
            }
            @Override public CompletionStage<?> onBinary(WebSocket w, ByteBuffer part, boolean last) {
                ByteBuffer data = packets.add(part, last);
                if (data != null && data.remaining() > 10) {
                    long sender = data.getLong();
                    int seq = data.getShort() & 0xFFFF;
                    byte[] opus = new byte[data.remaining()];
                    data.get(opus);
                    receiver.packet(sender, seq, opus);
                }
                w.request(1);
                return null;
            }
            @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { lost(); return null; }
            @Override public void onError(WebSocket w, Throwable error) { lost(); }
        }).whenComplete((w, err) -> {
            if (err != null) { lost(); return; }
            ws = w;
            w.sendText("{\"type\":\"auth\",\"token\":\"" + token.get() + "\",\"callId\":" + callId + "}", true);
        });
    }

    private void lost() {
        ready = false;
        ws = null;
        if (closed) return;
        onLost.run();
        long delay = Math.min(8000, 500L << Math.min(attempts++, 4));
        scheduler.schedule(this::connect, delay, TimeUnit.MILLISECONDS);
    }

    /** Sends one packet; skipped if the previous send hasn't finished (never queue up delay). */
    void send(int seq, byte[] opus, int len) {
        WebSocket w = ws;
        if (w == null || !ready) return;
        synchronized (sendLock) {
            if (sending) return;
            sending = true;
        }
        ByteBuffer b = ByteBuffer.allocate(2 + len);
        b.putShort((short) seq).put(opus, 0, len).flip();
        w.sendBinary(b, true).whenComplete((x, e) -> { synchronized (sendLock) { sending = false; } });
    }

    void close() {
        closed = true;
        ready = false;
        WebSocket w = ws;
        if (w != null) w.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        scheduler.shutdownNow();
    }
}
