package dev.craftphone.voice;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.video.RtcSupport;
import dev.onvoid.webrtc.client.AudioMode;
import dev.onvoid.webrtc.client.ChannelOptions;
import dev.onvoid.webrtc.client.ChannelState;
import dev.onvoid.webrtc.client.DataChannel;
import dev.onvoid.webrtc.client.Peer;
import dev.onvoid.webrtc.client.PeerOptions;
import dev.onvoid.webrtc.client.PeerState;
import dev.onvoid.webrtc.client.RecoveryPolicy;
import dev.onvoid.webrtc.client.SignalMessage;
import dev.onvoid.webrtc.client.WebRtc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * A call's audio straight between the players over WebRTC: one connection per other participant, found with STUN, or
 * through a TURN server when both networks refuse a direct one. It carries the same end-to-end encrypted Opus frames
 * as the server's relay, unordered and never sent again, because late sound is useless. While someone has no such
 * connection the relay carries the audio as well (see {@link #reaches}); a frame that arrives twice is played once.
 *
 * The participant with the lower id opens the connection; the other answers, and asks with "hello" when it has just
 * joined. Everything about connections runs on one own thread, so nothing here can hold up the game.
 */
final class DirectVoice {
    interface Signaller { void send(long to, JsonObject payload); }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final int STUCK_S = 15, TRIES = 4, MAX_BUFFERED = 4096, MAX_FRAME = 1500;

    private final long me;
    private final JsonObject ice;
    private final Signaller signaller;
    private final VoiceConnection.Receiver receiver;
    private final Map<Long, Link> links = new ConcurrentHashMap<>();
    private final Map<Long, Integer> tries = new HashMap<>(); // connections started for someone without success
    private Set<Long> others = Set.of();
    private WebRtc rtc;
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CraftPhone-DirectVoice");
        t.setDaemon(true);
        return t;
    });

    private final class Link {
        final long user, startedAt = System.nanoTime();
        final String id;
        final Peer peer;
        volatile DataChannel channel;

        Link(long user, String id) {
            this.user = user;
            this.id = id;
            PeerOptions.Builder b = PeerOptions.builder().name("voice-" + user).polite(me > user).signaling(m -> signal(user, id, JsonParser.parseString(m.toJson())))
                    .recovery(RecoveryPolicy.builder().maxAttempts(6).build());
            for (JsonElement e : ice.has("iceServers") ? ice.getAsJsonArray("iceServers") : new JsonArray()) {
                JsonObject s = e.getAsJsonObject();
                for (JsonElement url : s.getAsJsonArray("urls")) {
                    if (s.has("username")) b.iceServer(url.getAsString(), s.get("username").getAsString(), s.get("credential").getAsString());
                    else b.iceServer(url.getAsString());
                }
            }
            peer = rtc.createPeer(b.build());
            peer.onError(e -> LOG.info("[CraftPhone] direct voice to {}: {}", user, e.toString()));
            peer.onStateChange(s -> LOG.info("[CraftPhone] direct voice to {}: {}", user, s));
            if (me < user) use(peer.createChannel("voice", ChannelOptions.builder().ordered(false).maxRetransmits(0).build()));
            else peer.onChannel(this::use);
        }

        void use(DataChannel c) {
            c.onMessage(m -> {
                byte[] b = m.bytes();
                if (m.isText() || b.length <= 2 || b.length > MAX_FRAME) return;
                receiver.packet(user, (b[0] & 0xFF) << 8 | b[1] & 0xFF, java.util.Arrays.copyOfRange(b, 2, b.length));
            });
            channel = c;
        }

        boolean open() { DataChannel c = channel; return c != null && c.state() == ChannelState.OPEN && peer.state() == PeerState.CONNECTED; }
        void close() { try { peer.close(); } catch (RuntimeException e) { LOG.debug("closing direct voice: {}", e.toString()); } }
    }

    /** @param ice the answer of GET /api/v1/calls/ice */
    DirectVoice(long me, JsonObject ice, Signaller signaller, VoiceConnection.Receiver receiver) {
        this.me = me; this.ice = ice; this.signaller = signaller; this.receiver = receiver;
        run(() -> {
            if (!RtcSupport.available()) { LOG.info("[CraftPhone] No direct voice on this system; the server carries the sound"); return; }
            rtc = WebRtc.builder().audio(AudioMode.HEADLESS).errorHandler(e -> LOG.info("[CraftPhone] direct voice: {}", e.toString())).build();
        });
        thread.scheduleWithFixedDelay(guarded(this::restartStuck), STUCK_S, STUCK_S / 3, TimeUnit.SECONDS);
    }

    private void run(Runnable r) { try { thread.execute(guarded(r)); } catch (RejectedExecutionException closed) { LOG.debug("direct voice is closed"); } }
    private static Runnable guarded(Runnable r) { return () -> { try { r.run(); } catch (RuntimeException e) { LOG.warn("[CraftPhone] direct voice: {}", e.toString()); } }; }

    /** The other people in the call now. */
    void sync(Set<Long> now) {
        Set<Long> next = Set.copyOf(now);
        run(() -> {
            if (rtc == null) return;
            for (long gone : others) if (!next.contains(gone)) { tries.remove(gone); drop(gone); }
            for (long u : next) if (!others.contains(u)) { if (me < u) connect(u); else if (!links.containsKey(u)) hello(u); }
            others = next;
        });
    }

    void onSignal(long from, JsonObject p) {
        run(() -> {
            if (rtc == null) return;
            if (p.has("hello")) { if (me < from) { tries.remove(from); connect(from); } return; }
            String id = p.get("id").getAsString();
            SignalMessage m = SignalMessage.fromJson(p.get("msg").toString());
            Link l = links.get(from);
            if (me > from && m.type() == SignalMessage.Type.OFFER && (l == null || !l.id.equals(id))) { drop(from); links.put(from, l = new Link(from, id)); }
            if (l != null && l.id.equals(id)) l.peer.signal(m); // else it belongs to a connection that was replaced
        });
    }

    private void connect(long user) {
        drop(user);
        tries.merge(user, 1, Integer::sum);
        links.put(user, new Link(user, UUID.randomUUID().toString().substring(0, 8)));
    }

    private void drop(long user) { Link l = links.remove(user); if (l != null) l.close(); }

    private void restartStuck() {
        for (Link l : java.util.List.copyOf(links.values())) {
            if (l.open()) { tries.remove(l.user); continue; }
            if (me < l.user && System.nanoTime() - l.startedAt > STUCK_S * 1_000_000_000L && tries.getOrDefault(l.user, 0) < TRIES) connect(l.user);
        }
    }

    private void hello(long to) { JsonObject p = new JsonObject(); p.addProperty("hello", true); signaller.send(to, p); }

    private void signal(long to, String id, JsonElement msg) {
        JsonObject p = new JsonObject();
        p.addProperty("id", id);
        p.add("msg", msg);
        signaller.send(to, p);
    }

    /** Whether everyone in {@code users} has an open direct connection, so that the relay is not needed. */
    boolean reaches(Set<Long> users) {
        if (users.isEmpty()) return false;
        for (long u : users) { Link l = links.get(u); if (l == null || !l.open()) return false; }
        return true;
    }

    /** Sends one encrypted frame to everyone with an open connection; a connection that can't keep up skips it. */
    void send(int seq, byte[] frame) {
        byte[] b = ByteBuffer.allocate(2 + frame.length).putShort((short) seq).put(frame).array();
        for (Link l : links.values()) if (l.open()) try {
            if (l.channel.bufferedAmount() < MAX_BUFFERED) l.channel.send(b);
        } catch (RuntimeException e) { LOG.debug("direct voice send: {}", e.toString()); }
    }

    void close() {
        run(() -> {
            for (long u : java.util.List.copyOf(links.keySet())) drop(u);
            if (rtc != null) rtc.close();
            rtc = null;
        });
        thread.shutdown();
    }
}
