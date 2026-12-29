package dev.craftphone.video;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.onvoid.webrtc.RTCDegradationPreference;
import dev.onvoid.webrtc.RTCPeerConnection;
import dev.onvoid.webrtc.RTCRtpCodecCapability;
import dev.onvoid.webrtc.RTCRtpCodecParameters;
import dev.onvoid.webrtc.RTCRtpEncodingParameters;
import dev.onvoid.webrtc.RTCRtpSendParameters;
import dev.onvoid.webrtc.RTCRtpSender;
import dev.onvoid.webrtc.RTCRtpTransceiver;
import dev.onvoid.webrtc.RTCStats;
import dev.onvoid.webrtc.RTCStatsType;
import dev.onvoid.webrtc.client.*;
import dev.onvoid.webrtc.media.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Full mesh: one DTLS-SRTP peer connection per remote participant, each carrying our camera (send) and theirs
 * (receive). Perfect negotiation (the higher user id is polite) resolves simultaneous offers; ICE restarts are
 * automatic. Each link has a random session id so a participant who rejoins is told apart from stale signals.
 */
final class MeshTransport implements VideoTransport {
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");

    /** A STUN or TURN server from the backend (GET /api/v1/calls/ice). */
    record Ice(java.util.List<String> urls, String username, String credential) {}

    private final WebRtc rtc;
    private final long me;
    private final java.util.List<Ice> ice;
    private final Signaller signaller;
    private final Map<Long, Link> links = new ConcurrentHashMap<>();
    private final Map<Long, VideoFeed> feeds = new ConcurrentHashMap<>();
    private final Map<Long, Boolean> remoteCamera = new ConcurrentHashMap<>();
    private final CustomVideo placeholder; // stands in while our camera is off, so the sender exists; never sends a frame
    private volatile Set<Long> remotes = Set.of();
    private volatile LocalVideo local;
    private volatile boolean cameraOn = true;
    private volatile QualityController.Decision decision;
    private volatile String codec = "VP8";
    private volatile boolean closed;
    // Signals from someone not (yet) in our participant list: the relay only passes signals between participants, so
    // this is a joiner whose arrival we have not synced yet. Dropping their offer left the link stuck until the 15 s
    // watchdog (the impolite side waits for an answer to an offer the other side never saw); replay them on sync.
    private record Early(String kind, JsonObject payload, long at) {}
    private final Map<Long, java.util.List<Early>> early = new HashMap<>(); // guarded by this
    private static final long EARLY_TTL_NANOS = 10_000_000_000L;
    private static final int EARLY_MAX = 64;

    MeshTransport(WebRtc rtc, long me, java.util.List<Ice> ice, Signaller signaller) {
        this.rtc = rtc; this.me = me; this.ice = ice; this.signaller = signaller;
        this.placeholder = rtc.media().customVideo("camera-off");
    }

    private final class Link {
        final long uid;
        final String sid = UUID.randomUUID().toString().substring(0, 8);
        volatile String remoteSid;
        volatile boolean described, wasConnected;
        final Peer peer;
        final Sender sender;
        volatile LocalVideo sent;
        volatile LinkStats stats = LinkStats.NONE;
        final long createdAt = System.nanoTime();
        long lastDecoded = -1, lastReceived = -1, lastNanos;

        Link(long uid) {
            this.uid = uid;
            PeerOptions.Builder b = PeerOptions.builder().name("video-" + uid).polite(me > uid)
                    .signaling(this::signal)
                    .recovery(RecoveryPolicy.builder().maxAttempts(6).build());
            for (Ice s : ice) for (String url : s.urls()) {
                if (s.username() != null) b.iceServer(url, s.username(), s.credential()); else b.iceServer(url);
            }
            peer = rtc.createPeer(b.build());
            VideoFeed feed = feeds.computeIfAbsent(uid, k -> new VideoFeed());
            peer.onTrack(t -> { if (t.kind() == MediaKind.VIDEO) t.asVideo().onFrame(FrameDelivery.LATEST, feed::accept); });
            peer.onStateChange(s -> {
                LOG.info("[PhoneOS] video link to {}: {}", uid, s);
                if (s == PeerState.CONNECTED) { wasConnected = true; configure(this, true); }
            });
            peer.onError(e -> LOG.warn("[PhoneOS] video link to {}: {}", uid, e.toString()));
            sender = peer.addTrack(sent = picture(), "craftphone");
            hello();
        }

        void signal(SignalMessage m) {
            String kind = switch (m.type()) { case OFFER -> "offer"; case ANSWER -> "answer"; default -> "candidate"; };
            JsonObject p = new JsonObject();
            p.addProperty("sid", sid);
            p.add("msg", JsonParser.parseString(m.toJson()));
            signaller.send(uid, kind, p);
        }

        void hello() {
            JsonObject p = new JsonObject();
            p.addProperty("sid", sid);
            signaller.send(uid, "renegotiate", p);
            sendState();
        }

        void sendState() {
            JsonObject p = new JsonObject();
            p.addProperty("sid", sid);
            p.addProperty("camera", cameraOn && local != null);
            signaller.send(uid, "state", p);
        }

        void show(LocalVideo v) { sent = v; sender.replaceTrack(v); sendState(); }

        void close() { try { peer.close(); } catch (RuntimeException e) { LOG.debug("closing link: {}", e.toString()); } }
    }

    private Link open(long uid) {
        Link l = new Link(uid);
        links.put(uid, l);
        // The camera opens on another thread: ready before the line above, it didn't find this link. No lock, because WebRTC's own threads get there too.
        if (l.sent != picture()) l.show(picture());
        return l;
    }

    @Override public synchronized void sync(Set<Long> now) {
        if (closed) return;
        remotes = Set.copyOf(now);
        for (Long uid : now) if (uid != me && !links.containsKey(uid)) open(uid);
        for (Long uid : now) {
            java.util.List<Early> held = early.remove(uid);
            if (held != null) for (Early e : held) if (System.nanoTime() - e.at() < EARLY_TTL_NANOS) onSignal(uid, e.kind(), e.payload());
        }
        for (Long uid : Set.copyOf(links.keySet())) if (!now.contains(uid)) {
            Link l = links.remove(uid);
            if (l != null) l.close();
            feeds.remove(uid);
            remoteCamera.remove(uid);
        }
    }

    @Override public synchronized void onSignal(long from, String kind, JsonObject payload) {
        if (closed) return;
        if (!remotes.contains(from)) {
            if (from != me) {
                java.util.List<Early> held = early.computeIfAbsent(from, k -> new java.util.ArrayList<>());
                held.removeIf(e -> System.nanoTime() - e.at() >= EARLY_TTL_NANOS);
                if (held.size() < EARLY_MAX) held.add(new Early(kind, payload, System.nanoTime()));
            }
            return;
        }
        Link l = links.get(from);
        if (l == null) l = open(from);
        String rsid = payload.has("sid") ? payload.get("sid").getAsString() : "";
        if (l.remoteSid == null) l.remoteSid = rsid;
        else if (!l.remoteSid.equals(rsid)) {
            // A new session id means the other side started its link over. The polite side follows a restart of a
            // link that never connected (so it drops a stale pending offer); either side follows one that had connected.
            boolean polite = me > from;
            if (l.wasConnected || polite && !kind.equals("candidate") && (l.described || l.peer.state() != PeerState.CONNECTED)) { // they restarted their side of the call: start this link over
                LOG.info("[PhoneOS] video link to {} restarted by the other side", from);
                l.close();
                feeds.computeIfPresent(from, (k, f) -> { f.clear(); return f; });
                l = open(from);
            }
            l.remoteSid = rsid;
        }
        switch (kind) {
            case "state" -> remoteCamera.put(from, !payload.has("camera") || payload.get("camera").getAsBoolean());
            case "renegotiate" -> { }
            default -> {
                JsonElement msg = payload.get("msg");
                if (msg == null || !msg.isJsonObject()) return;
                if (kind.equals("offer") || kind.equals("answer")) l.described = true;
                try { l.peer.signal(SignalMessage.fromJson(msg.toString())); }
                catch (RuntimeException e) { LOG.warn("[PhoneOS] bad video signal from {}: {}", from, e.toString()); }
            }
        }
    }

    LocalVideo sentTo(long uid) { return links.get(uid).sent; }

    @Override public void setLocalVideo(LocalVideo track) {
        local = track;
        announceCamera(track != null);
    }

    @Override public void announceCamera(boolean on) {
        cameraOn = on && local != null;
        for (Link l : links.values()) {
            l.show(picture());
        }
    }

    /** What others get from us now. */
    private LocalVideo picture() { LocalVideo l = local; return l != null && cameraOn ? l : placeholder; }

    @Override public void apply(QualityController.Decision d, String codec) {
        this.decision = d;
        this.codec = codec;
        for (Link l : links.values()) if (l.peer.state() == PeerState.CONNECTED) configure(l, false);
    }

    /** Sets bitrate cap, scale-down, frame rate and the preferred negotiated codec on our sender. */
    private void configure(Link l, boolean first) {
        QualityController.Decision d = decision;
        if (d == null) return;
        String want = codec;
        l.peer.withNative((RTCPeerConnection pc) -> {
            if (first) pc.setBitrate(150_000, Math.min(d.maxBitratePerSender(), 3_000_000), null); // start near the target, not at 300 kbps
            for (RTCRtpTransceiver t : pc.getTransceivers()) {
                RTCRtpSender s = t.getSender();
                try {
                    RTCRtpSendParameters p = s.getParameters();
                    if (p.encodings == null || p.encodings.isEmpty()) continue;
                    RTCRtpCodecCapability cap = null;
                    if (p.codecs != null) for (RTCRtpCodecParameters c : p.codecs) {
                        if (c.codecName.equalsIgnoreCase(want)) { cap = new RTCRtpCodecCapability(MediaType.VIDEO, c.codecName, c.clockRate, null, c.parameters); break; }
                    }
                    for (RTCRtpEncodingParameters e : p.encodings) {
                        e.maxBitrate = d.maxBitratePerSender();
                        e.scaleResolutionDownBy = d.scaleDownBy();
                        e.maxFramerate = (double) d.maxFps();
                        if (cap != null) e.codec = cap;
                    }
                    p.degradationPreference = RTCDegradationPreference.BALANCED;
                    s.setParameters(p);
                } catch (RuntimeException e) {
                    LOG.debug("[PhoneOS] sender parameters: {}", e.toString());
                } finally {
                    s.dispose();
                    t.getReceiver().dispose();
                    t.dispose();
                }
            }
            return null;
        });
    }

    /**
     * Restarts links that never connected within 15 s (e.g. a signal was lost while a client reconnected). Only the
     * impolite side does it; its new session id makes the other side adopt the new link.
     */
    synchronized void watchdog() {
        if (closed) return;
        for (Link l : java.util.List.copyOf(links.values())) {
            boolean stuck = l.peer.state() != PeerState.CONNECTED && System.nanoTime() - l.createdAt > 15_000_000_000L;
            if (stuck && me < l.uid) {
                LOG.info("[PhoneOS] video link to {} did not connect ({}); starting it over", l.uid, l.peer.state());
                l.close();
                open(l.uid);
            }
        }
    }

    /** Samples getStats on every link (call about once a second). */
    void refreshStats() {
        for (Link l : links.values()) {
            l.peer.stats().thenAccept(ps -> l.stats = toStats(l, ps)).exceptionally(e -> null);
        }
    }

    private LinkStats toStats(Link l, PeerStats ps) {
        Map<String, RTCStats> all = ps.report().getStats();
        Map<String, Object> out = null, in = null;
        double avail = Double.NaN;
        for (RTCStats s : all.values()) {
            Map<String, Object> a = s.getAttributes();
            if (s.getType() == RTCStatsType.OUTBOUND_RTP && "video".equals(a.get("kind"))) out = a;
            else if (s.getType() == RTCStatsType.INBOUND_RTP && "video".equals(a.get("kind"))) in = a;
            else if (s.getType() == RTCStatsType.CANDIDATE_PAIR && Boolean.TRUE.equals(a.get("nominated")) && a.get("availableOutgoingBitrate") instanceof Number n)
                avail = n.doubleValue();
        }
        long now = System.nanoTime();
        long decoded = num(in, "framesDecoded"), received = num(in, "framesReceived");
        double dt = l.lastNanos == 0 ? 0 : (now - l.lastNanos) / 1e9;
        double decRate = dt > 0 && l.lastDecoded >= 0 && decoded >= 0 ? (decoded - l.lastDecoded) / dt : -1;
        double recRate = dt > 0 && l.lastReceived >= 0 && received >= 0 ? (received - l.lastReceived) / dt : -1;
        l.lastDecoded = decoded; l.lastReceived = received; l.lastNanos = now;
        return new LinkStats(l.peer.state().name().toLowerCase(),
                (int) Math.max(0, num(out, "frameWidth")), (int) Math.max(0, num(out, "frameHeight")), dbl(out, "framesPerSecond"), codecName(all, out),
                str(out, "encoderImplementation"), out != null && Boolean.TRUE.equals(out.get("powerEfficientEncoder")), str(out, "qualityLimitationReason"),
                (int) Math.max(0, num(in, "frameWidth")), (int) Math.max(0, num(in, "frameHeight")), dbl(in, "framesPerSecond"), codecName(all, in), str(in, "decoderImplementation"),
                ps.roundTripTime() == null ? -1 : ps.roundTripTime().toNanos() / 1e6, Math.max(0, ps.recentPacketLoss()),
                Math.max(0, ps.outgoingBitrate()), Math.max(0, ps.incomingBitrate()), avail, ps.candidateType(),
                decRate, recRate, Math.max(0, num(in, "framesDropped")));
    }

    private static String codecName(Map<String, RTCStats> all, Map<String, Object> rtp) {
        if (rtp == null || !(rtp.get("codecId") instanceof String id) || !all.containsKey(id)) return null;
        Object mime = all.get(id).getAttributes().get("mimeType");
        return mime == null ? null : mime.toString().replace("video/", "");
    }

    private static long num(Map<String, Object> m, String k) { return m != null && m.get(k) instanceof Number n ? n.longValue() : (m == null ? -1 : 0); }
    private static double dbl(Map<String, Object> m, String k) { return m != null && m.get(k) instanceof Number n ? n.doubleValue() : 0; }
    private static String str(Map<String, Object> m, String k) { return m == null || m.get(k) == null ? null : m.get(k).toString(); }

    @Override public Map<Long, VideoFeed> feeds() { return feeds; }

    @Override public Map<Long, LinkStats> stats() {
        Map<Long, LinkStats> m = new HashMap<>();
        for (Link l : links.values()) m.put(l.uid, l.stats);
        return m;
    }

    @Override public boolean remoteCamera(long uid) { return remoteCamera.getOrDefault(uid, true); }

    int linkCount() { return links.size(); }

    @Override public synchronized void close() {
        closed = true;
        for (Link l : links.values()) l.close();
        links.clear();
        feeds.clear();
        early.clear();
        try { placeholder.close(); } catch (RuntimeException ignored) { }
    }
}
