package dev.craftphone.voice;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.e2ee.CallCrypto;
import dev.craftphone.e2ee.E2eeException;
import dev.craftphone.net.ApiException;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * One call at a time. States: IDLE -> OUTGOING (ringing others) or INCOMING (ringing us) -> IN_CALL -> IDLE.
 * The server is the authority; this class mirrors its call.* events and runs audio only while we are joined.
 * All methods run on the client thread (events are delivered there).
 */
public final class CallManager {
    public enum State { IDLE, OUTGOING, INCOMING, IN_CALL }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final String SIGNAL = "voice-1";

    private final PhoneOS os;
    private volatile State state = State.IDLE; // the recorder's audio thread reads it too
    private JsonObject call;
    private AudioEngine engine;
    private VoiceConnection voice;
    private volatile DirectVoice direct; // null until the server named the STUN and TURN servers, or when switched off
    private volatile Set<Long> others = Set.of();
    private CompletableFuture<?> signals = CompletableFuture.completedFuture(null);
    private long joinedAt;
    private long lastRing;
    private String lastError;
    private BooleanSupplier pushToTalkHeld = () -> false;
    private AudioEngine.FrameSource testSource; // set by tests instead of the microphone
    private final CallRecovery recovery = new CallRecovery();

    public CallManager(PhoneOS os) { this.os = os; }

    public State state() { return state; }
    public JsonObject call() { return call; }
    public long callId() { return call == null ? -1 : call.get("id").getAsLong(); }
    public long joinedAt() { return joinedAt; }
    public String lastError() { return lastError != null ? lastError : engine != null ? engine.error() : null; }
    public AudioEngine engine() { return engine; }
    public boolean active() { return state != State.IDLE; }
    public boolean audioConnected() { return svcRoute || voice != null && voice.ready() || directAudio(); }
    /** True while every other participant is reached without the server carrying the sound. */
    public boolean directAudio() { DirectVoice d = direct; return d != null && d.reaches(others); }
    public void setPushToTalk(BooleanSupplier held) { this.pushToTalkHeld = held; }
    public void setTestSource(AudioEngine.FrameSource source) { this.testSource = source; }

    public boolean muted() { return muted; }

    /** Muted, or push-to-talk is on and not held: nothing from the microphone may reach the call, whichever audio route is used. */
    public boolean micSilenced() { return muted || os.settings().pushToTalk && !pushToTalkHeld.getAsBoolean(); }

    // ---- audio route: CraftPhone relay, or a Simple Voice Chat group formed by the server companion (dev.craftphone.svc) ----
    private boolean muted, audioWanted, svcRoute;
    private volatile long sent, received, directReceived;

    /** Which path carries this call's audio now (voice and video calls alike; video itself always goes over WebRTC). */
    public dev.craftphone.video.AudioRoute audioRoute() {
        return !active() ? dev.craftphone.video.AudioRoute.NONE : svcRoute ? dev.craftphone.video.AudioRoute.SVC_GROUP : dev.craftphone.video.AudioRoute.CRAFTPHONE_VOICE;
    }

    /** Audio packets this client sent and could play from CraftPhone's own voice, directly or over the relay (all calls since start). */
    public long audioPacketsSent() { return sent; }
    public long audioPacketsReceived() { return received; }
    /** Those that came straight from the other player. */
    public long directPacketsReceived() { return directReceived; }

    public int joinedCount() { return call == null || !call.has("participants") ? 0 : call.getAsJsonArray("participants").size(); }

    /** The companion moved this call into (true) or out of (false) a voice chat group: exactly one audio path runs. */
    public void setSvcRoute(long id, boolean svc) {
        if (id != callId() || svc == svcRoute) return;
        svcRoute = svc;
        if (svc) stopAudio();
        else if (audioWanted) startAudio();
    }

    /** True for a video call the user started or saw ringing as one: the server can't open the camera in a voice call. */
    public boolean video() { return chosenVideo && call != null && isVideo(call); }
    private static boolean isVideo(JsonObject call) { return call.has("video") && call.get("video").getAsBoolean(); }

    // ---- end-to-end encryption of the relay's audio ----
    private volatile CallCrypto crypto = new CallCrypto();
    private String keyProblem;
    private long keysAskedAt;
    private int attempts; // a hang-up during start() makes its answer outdated
    private long chosenChat; // the chat the user called; the server may not pick another one
    private long chosenCaller; // who the user saw calling
    private boolean chosenVideo;
    private boolean answering; // the user pressed answer; until then nothing may switch the microphone on

    public void keysChanged(long conversation) { if (call != null && conversation(call) == conversation) loadKeys(); }

    private void loadKeys() {
        long id = callId(), conversation = conversation(call);
        keysAskedAt = System.currentTimeMillis();
        os.backend().encrypted(x -> x.callKeys(conversation, id)).whenComplete((k, e) -> {
            if (id != callId()) return;
            keyProblem = e == null ? null : BackendClient.message(e);
            if (e == null && !crypto.ready() && !k.has(chosenCaller)) { // rung by one person, but the keys belong to a chat with others (whoever leaves it later is no reason to stop)
                keyProblem = "the caller is not in this chat";
                crypto.clear();
            } else if (e == null) crypto.update(k);
            // Not just offline: the old keys may include someone who left, so the call goes silent instead.
            else if (BackendClient.unwrap(e) instanceof E2eeException) crypto.clear();
        });
    }

    /** True while the sound of this call is end-to-end encrypted by CraftPhone. */
    public boolean endToEnd() { return active() && !svcRoute && crypto.ready(); }
    public long audioKeyId() { return crypto.keyId(); }

    /** What protects the sound of this call, in words for every call screen. */
    public String protection() {
        if (svcRoute) return "Sound is not end-to-end encrypted (Simple Voice Chat)";
        if (!crypto.ready()) return keyProblem == null ? "Setting up encryption..." : "No sound: " + keyProblem;
        var info = os.backend().encryption(call == null ? -1 : conversation(call));
        if (call != null) for (JsonElement p : call.getAsJsonArray("participants")) {
            JsonObject u = p.getAsJsonObject().getAsJsonObject("user");
            if (!info.users().contains(u.get("id").getAsLong())) return u.get("displayName").getAsString() + " can't hear you: no encryption keys";
        }
        if (!info.changed().isEmpty()) return "End-to-end encrypted, but a safety number changed";
        if (!info.added().isEmpty()) return "End-to-end encrypted, but someone was added to this chat";
        if (info.users().size() > 2) return "End-to-end encrypted for the " + info.users().size() + " people in this group";
        return info.verified().containsAll(info.users().stream().filter(u -> u != os.backend().myId()).toList()) ? "End-to-end encrypted, verified" : "End-to-end encrypted";
    }

    /** For the ringing screen, before the user answers. Names come from the server; only a compared safety number in this very chat shows who it is. */
    public String caller() {
        var info = os.backend().encryption(chosenChat);
        String group = info.users().size() > 2 ? ", " + info.users().size() + " people in this chat" : "";
        return (info.verified().contains(chosenCaller) && !info.changed().contains(chosenCaller) && info.added().isEmpty() ? "Caller verified" : "Caller not verified") + group;
    }

    private static long starter(JsonObject call) { return call.getAsJsonObject("startedBy").get("id").getAsLong(); }

    // ---- user actions ----
    public void start(long conversationId) { start(conversationId, false); }

    /** Starts a call; with video, WebRTC carries cameras while audio stays on this voice path. */
    public void start(long conversationId, boolean video) {
        if (active()) { lastError = "You are already in a call"; return; }
        JsonObject b = new JsonObject();
        b.addProperty("conversationId", conversationId);
        if (video) b.addProperty("video", true);
        state = State.OUTGOING;
        lastError = null;
        chosenChat = conversationId;
        chosenCaller = os.backend().myId();
        chosenVideo = video;
        int attempt = ++attempts;
        // First make sure the call can be encrypted: otherwise the others would hear it ring and then nothing.
        os.backend().encrypted(x -> x.prepare(conversationId)).thenCompose(x -> attempt == attempts ? os.backend().post("/api/v1/calls", b)
                : CompletableFuture.<JsonElement>failedFuture(new ApiException(0, "cancelled", "Call cancelled"))).whenComplete((r, e) -> {
            if (attempt != attempts) { // hung up before the call existed
                if (e == null) os.backend().post("/api/v1/calls/" + r.getAsJsonObject().get("id").getAsLong() + "/leave", null);
                return;
            }
            if (e != null) { state = State.IDLE; lastError = BackendClient.message(e); return; }
            // Already told by an event, which is at least as new: this answer would put an answered call back to "calling".
            if (r.getAsJsonObject().get("id").getAsLong() != callId()) update(r.getAsJsonObject());
        });
    }

    public void accept() {
        if (state != State.INCOMING || answering) return;
        long id = callId();
        answering = true;
        os.backend().post("/api/v1/calls/" + id + "/join", null).whenComplete((r, e) -> {
            if (id != callId()) { // hung up in the meantime
                if (e == null) os.backend().post("/api/v1/calls/" + id + "/leave", null);
                return;
            }
            if (e != null) { lastError = BackendClient.message(e); reset(); return; }
            update(r.getAsJsonObject());
        });
    }

    public void decline() {
        if (state != State.INCOMING) return;
        os.backend().post("/api/v1/calls/" + callId() + "/decline", null);
        reset();
    }

    public void hangUp() {
        if (!active()) return;
        if (call == null) { reset(); return; } // still being set up: start() cleans up
        if (state != State.INCOMING) os.backend().post("/api/v1/calls/" + callId() + "/leave", null);
        else os.backend().post("/api/v1/calls/" + callId() + "/decline", null);
        reset();
    }

    public void toggleMute() {
        if (!active()) return;
        boolean m = muted = !muted;
        if (engine != null) engine.setMuted(m); // stop sending at once; the server also drops our audio once it knows
        // in a voice chat group, the companion drops our microphone packets (announced by SvcClient)
        if (call != null) sendMute(m); // else update() does it once the call exists
    }

    private void sendMute(boolean m) {
        JsonObject b = new JsonObject();
        b.addProperty("muted", m);
        os.backend().post("/api/v1/calls/" + callId() + "/mute", b);
    }

    /** Applies changed audio settings to a running call. */
    public void settingsChanged() { if (engine != null) engine.setOptions(options(os.settings())); }

    static AudioEngine.Options options(Settings s) {
        return new AudioEngine.Options(s.micDevice, s.speakerDevice, s.callVolume / 100f, s.noiseGate, s.pushToTalk, s.echoCancellation, s.noiseSuppression, s.autoGain);
    }

    // ---- server events ----
    public void onEvent(JsonObject ev) {
        String type = ev.get("type").getAsString();
        if (type.equals("rtc.signal")) { onSignal(ev.getAsJsonObject("data")); return; }
        if (!type.startsWith("call.")) {
            if (type.equals("ready") && call != null) refreshActive(); // reconnected: resync call state
            return;
        }
        JsonObject d = ev.getAsJsonObject("data");
        switch (type) {
            case "call.incoming" -> {
                if (starter(d) == os.backend().myId()) return; // our own calls never ring here, so this is made up
                if (active()) { // busy: the caller keeps ringing until timeout; we don't interrupt this call
                    if (d.get("id").getAsLong() != callId()) os.notify("phone", "Missed call", d.getAsJsonObject("startedBy").get("displayName").getAsString() + " called while you were in a call", null);
                    return;
                }
                call = d;
                lastError = null;
                chosenChat = conversation(d);
                chosenCaller = starter(d);
                os.backend().encrypted(x -> x.info(chosenChat)); // for caller()
                chosenVideo = isVideo(d);
                state = State.INCOMING;
                String who = d.getAsJsonObject("startedBy").get("displayName").getAsString();
                os.notify("phone", "Incoming call", who + " is calling - open your phone to answer", null);
            }
            case "call.updated" -> { if (call != null && d.get("id").getAsLong() == callId() || state == State.OUTGOING && call == null && conversation(d) == chosenChat) update(d); }
            case "call.ended" -> {
                if (d.get("callId").getAsLong() != callId()) return;
                String reason = d.get("reason").getAsString();
                if (state == State.INCOMING) {
                    os.notify("phone", "Missed call", call.getAsJsonObject("startedBy").get("displayName").getAsString(), null);
                }
                lastError = switch (reason) { case "declined" -> "Call declined"; case "missed" -> "No answer"; default -> null; };
                reset();
            }
            default -> { }
        }
    }

    /** Resyncs after a reconnect; rejoins the same call if the server dropped us meanwhile (see CallRecovery). */
    private void refreshActive() {
        long id = callId();
        boolean wasJoined = state == State.IN_CALL || state == State.OUTGOING && engine != null;
        crypto.renew();
        os.backend().get("/api/v1/calls/active").whenComplete((r, e) -> {
            if (e != null || id != callId()) return; // offline: the next reconnect tries again
            JsonObject c = CallRecovery.find(r.getAsJsonArray(), id);
            switch (CallRecovery.decide(c, os.backend().myId(), wasJoined)) {
                case GONE -> reset();
                case KEEP -> update(c);
                case REJOIN -> os.backend().post("/api/v1/calls/" + id + "/join", null).whenComplete((j, je) -> {
                    if (id != callId()) return;
                    if (je == null) { update(j.getAsJsonObject()); return; }
                    if (BackendClient.unwrap(je) instanceof ApiException a && (a.status == 404 || a.status == 409)) reset();
                });
            }
        });
    }

    /** The audio socket dropped (backend restart or replica change): media pauses until it reconnects. */
    private void voiceLost() {
        if (voice != null && recovery.due(System.currentTimeMillis())) refreshActive();
    }

    private static long conversation(JsonObject call) { return call.get("conversationId").getAsLong(); }

    private void update(JsonObject c) {
        if (conversation(c) != chosenChat) { // the chat decides who can hear us
            lastError = "The server changed this call, so it was ended";
            os.backend().post("/api/v1/calls/" + c.get("id").getAsLong() + "/leave", null);
            reset();
            return;
        }
        long me = os.backend().myId();
        boolean joined = false;
        for (JsonElement p : c.getAsJsonArray("participants")) if (p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong() == me) joined = true;
        if (state == State.INCOMING && joined && !answering) { reset(); return; } // answered on another device
        if (call == null && muted) { call = c; sendMute(true); } // muted while it was still being set up
        call = c;
        Set<Long> now = new HashSet<>();
        for (JsonElement p : c.getAsJsonArray("participants")) now.add(p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong());
        now.remove(me);
        others = Set.copyOf(now);
        if (direct != null) direct.sync(others);
        String status = c.get("status").getAsString();
        if (status.equals("ended")) { reset(); return; }
        if (joined) loadKeys();
        if (joined && status.equals("active")) {
            if (state != State.IN_CALL) { state = State.IN_CALL; joinedAt = System.currentTimeMillis(); }
            startAudio();
        } else if (joined) {
            state = State.OUTGOING;
            startAudio(); // connect early so audio flows the moment they answer
        }
    }

    private void startAudio() {
        audioWanted = true;
        if (engine != null || svcRoute) return; // in a voice chat group the relay stays off: no duplicate audio
        long id = callId();
        CallCrypto keys = crypto;
        engine = new AudioEngine(options(os.settings()), (seq, opus, len) -> {
            VoiceConnection v = voice;
            DirectVoice d = direct;
            byte[] frame = v == null ? null : keys.seal(seq, Arrays.copyOf(opus, len));
            if (frame == null) return; // without keys nothing is sent, never plain audio
            if (d != null) d.send(seq, frame);
            if (d == null || !d.reaches(others)) v.send(seq, frame, frame.length);
            sent++;
        }, testSource);
        engine.setPushToTalk(pushToTalkHeld);
        engine.setMuted(muted);
        voice = new VoiceConnection(os.settings().backendUrl.replaceAll("/+$", ""), id, () -> os.backend().accessToken(),
                (sender, seq, frame) -> {
                    AudioEngine e = engine;
                    byte[] opus = e == null ? null : keys.open(sender, seq, frame);
                    if (opus != null) { e.receive(sender, seq, opus); received++; }
                });
        if (os.settings().directVoice) startDirect(id, keys);
        voice.onLost(() -> MinecraftClient.getInstance().execute(this::voiceLost));
        voice.connect();
        engine.startLater();
    }

    private void startDirect(long id, CallCrypto keys) {
        AudioEngine mine = engine;
        long conversation = conversation(call);
        os.backend().get("/api/v1/calls/ice").whenComplete((ice, e) -> {
            if (e != null || engine != mine || direct != null) return; // the relay carries the sound alone
            direct = new DirectVoice(os.backend().myId(), ice.getAsJsonObject(), (to, payload) -> MinecraftClient.getInstance().execute(() -> signal(conversation, id, to, payload)),
                    (sender, seq, frame) -> {
                        byte[] opus = keys.open(sender, seq, frame);
                        if (opus != null) { mine.receive(sender, seq, opus); received++; directReceived++; }
                    });
            direct.sync(others);
        });
    }

    /**
     * Sealed under a name of its own: phones from before 1.0 can't open these, so they never mistake them for video signals.
     */
    private void signal(long conversation, long id, long to, JsonObject payload) {
        BackendClient b = os.backend();
        signals = signals.handle((r, e) -> null).thenCompose(x -> id != callId() ? CompletableFuture.<String>completedFuture(null) : b.encrypted(k -> k.sealSignal(conversation, id, to, SIGNAL, payload.toString()))).thenCompose(sealed -> {
            if (sealed == null) return CompletableFuture.<JsonElement>completedFuture(null);
            JsonObject body = new JsonObject();
            body.addProperty("to", to);
            body.addProperty("kind", "voice");
            body.add("payload", JsonParser.parseString(sealed));
            return b.post("/api/v1/calls/" + id + "/signal", body);
        }).handle((r, e) -> { if (e != null) LOG.debug("[CraftPhone] voice signal to {} failed: {}", to, BackendClient.message(e)); return null; });
    }

    private void onSignal(JsonObject d) {
        DirectVoice v = direct;
        if (v == null || !d.get("kind").getAsString().equals("voice") || d.get("callId").getAsLong() != callId() || !d.get("payload").isJsonObject()) return;
        long from = d.get("from").getAsLong(), conversation = conversation(call), id = callId();
        os.backend().encrypted(k -> k.openSignal(conversation, id, from, SIGNAL, d.get("payload").toString())).whenComplete((payload, e) -> {
            if (e != null) LOG.warn("[CraftPhone] A voice signal was refused: {}", BackendClient.message(e));
            else if (v == direct) v.onSignal(from, JsonParser.parseString(payload).getAsJsonObject());
        });
    }

    private void stopAudio() {
        if (voice != null) voice.close();
        if (direct != null) direct.close();
        direct = null;
        if (engine != null) engine.stopLater();
        voice = null;
        engine = null;
    }

    private void reset() {
        attempts++;
        answering = false;
        stopAudio();
        audioWanted = false;
        svcRoute = false;
        muted = false;
        crypto = new CallCrypto();
        keyProblem = null;
        call = null;
        others = Set.of();
        state = State.IDLE;
        joinedAt = 0;
    }

    /** Client tick: ringtone while ringing, and another try while the call has no keys. */
    public void tick() {
        long now = System.currentTimeMillis();
        if (audioWanted && call != null && (!crypto.ready() || keyProblem != null) && now - keysAskedAt > 3000) loadKeys();
        if (state != State.INCOMING && state != State.OUTGOING) return;
        if (now - lastRing < (state == State.INCOMING ? 1500 : 3000)) return;
        lastRing = now;
        if (state == State.INCOMING && os.settings().doNotDisturb) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.getSoundManager().play(PositionedSoundInstance.ui((state == State.INCOMING ? SoundEvents.BLOCK_NOTE_BLOCK_BELL : SoundEvents.BLOCK_NOTE_BLOCK_HAT).value(), 1.0f,
                state == State.INCOMING ? 0.9f : 0.3f));
    }

    /** Called when the game exits or the user signs out. */
    public void shutdown() { if (active()) hangUp(); }
}
