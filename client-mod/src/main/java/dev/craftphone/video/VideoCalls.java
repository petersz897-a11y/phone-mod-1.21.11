package dev.craftphone.video;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Glue between the call (CallManager, server events) and video: starts a {@link VideoCall} when a video call is
 * live, keeps its participants in step with the server's call, relays rtc.signal events, and closes it when the call
 * ends. Runs on the client thread; opening and closing WebRTC happen on a worker so the game never stalls.
 */
public final class VideoCalls {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final VideoCalls INSTANCE = new VideoCalls();

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "CraftPhone-VideoSetup"); t.setDaemon(true); return t; });
    private volatile VideoCall current;
    private long startingFor = -1;
    // Signals that arrive before our side of the call is set up (e.g. an offer that overtakes our own join response).
    private final List<JsonObject> early = new ArrayList<>();
    private final List<Long> earlyAt = new ArrayList<>();
    private Set<Long> lastParticipants = Set.of();
    private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);
    private String error;
    private CameraMode testCamera;
    private String testCameraDevice;
    private boolean testCameraSet;

    private VideoCalls() {}

    public static VideoCalls get() { return INSTANCE; }

    /** Called once from the client entrypoint. */
    public static void init(KeyBinding.Category category) {
        VideoKeys.register(category);
        ClientTickEvents.END_CLIENT_TICK.register(c -> INSTANCE.tick());
        ClientLifecycleEvents.CLIENT_STARTED.register(c -> PhoneOS.get().backend().addListener(INSTANCE::onEvent));
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> INSTANCE.closeNow());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of("craftphone", "video_hud"), new VideoHud());
    }

    /** Tests: use the synthetic pattern instead of a camera (null mode = real camera from settings), or force a real camera. */
    public void setTestCamera(CameraMode synthetic, String realDevice) { testCamera = synthetic; testCameraDevice = realDevice; testCameraSet = synthetic != null || realDevice != null; }

    public VideoCall current() { return current; }
    public String error() { return error; }

    /** True while the phone should show the video call UI. */
    public boolean showsVideo() {
        CallManager cm = PhoneOS.get().calls();
        return cm.video() && cm.state() != CallManager.State.INCOMING && cm.active();
    }

    // ---- client thread ----

    private void tick() {
        PhoneOS os = PhoneOS.get();
        if (os == null) return;
        CallManager cm = os.calls();
        AudioRoute.set(cm.audioRoute());
        VideoKeys.tick(cm);
        CameraSettingsSection.tick();
        boolean want = cm.video() && (cm.state() == CallManager.State.IN_CALL || cm.state() == CallManager.State.OUTGOING);
        VideoCall v = current;
        if (!want || v != null && v.callId() != cm.callId()) {
            if (v != null || startingFor != -1) stop();
            return;
        }
        if (v == null && startingFor == -1) start(os, cm.callId());
        if (v != null) syncParticipants(os, v);
    }

    private void start(PhoneOS os, long callId) {
        startingFor = callId;
        long conversation = os.calls().call().get("conversationId").getAsLong();
        error = null;
        lastParticipants = Set.of();
        if (!RtcSupport.available()) { error = RtcSupport.error(); return; } // stays a voice call; startingFor blocks retries
        os.backend().get("/api/v1/calls/ice").whenComplete((ice, e) -> {
            if (startingFor != callId) return;
            if (e != null) { error = "Video setup failed: " + BackendClient.message(e); return; }
            Settings s = os.settings();
            String camera = testCameraSet ? testCameraDevice : pickCamera(s.camera);
            CameraMode synthetic = testCameraSet ? testCamera : null;
            if (camera == null && synthetic == null) { error = "No camera found - you can still talk. Connect a camera and pick it in Settings > Camera & video."; }
            long me = os.backend().myId();
            MinecraftClient mc = MinecraftClient.getInstance();
            VideoCall.Config cfg = new VideoCall.Config(callId, me, ice.getAsJsonObject(), camera,
                    synthetic, s.videoQuality, s.videoAutoQuality, s.videoCodec,
                    () -> 1000.0 / Math.max(1, mc.getCurrentFps()));
            daemon("CraftPhone-VideoSetup", () -> {
                VideoCall call;
                try {
                    call = new VideoCall(cfg, (to, kind, payload) -> mc.execute(() -> send(conversation, callId, to, kind, payload)));
                } catch (RuntimeException ex) {
                    LOG.error("[CraftPhone] video call setup failed", ex);
                    mc.execute(() -> { if (startingFor == callId) error = "Video unavailable: " + ex.getMessage(); });
                    return;
                }
                mc.execute(() -> {
                    if (startingFor != callId) { daemon("CraftPhone-VideoClose", call::close); return; }
                    current = call;
                    syncParticipants(os, call);
                    for (JsonObject ev : early) if (ev.get("callId").getAsLong() == callId) deliver(call, ev);
                    early.clear();
                    earlyAt.clear();
                });
            });
        });
    }

    /** Settings camera if present, else the first camera that reports capture modes; null if none. */
    private static String pickCamera(String saved) {
        List<RtcSupport.Camera> cams = RtcSupport.cameras();
        for (RtcSupport.Camera c : cams) if (c.descriptor().equals(saved) || c.name().equals(saved)) return c.descriptor();
        for (RtcSupport.Camera c : cams) if (!c.modes().isEmpty()) return c.descriptor();
        return null;
    }

    private void syncParticipants(PhoneOS os, VideoCall v) {
        JsonObject call = os.calls().call();
        if (call == null) return;
        long me = os.backend().myId();
        Set<Long> others = new LinkedHashSet<>();
        for (JsonElement p : call.getAsJsonArray("participants")) {
            long id = p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong();
            if (id != me) others.add(id);
        }
        if (!others.equals(lastParticipants)) {
            lastParticipants = Set.copyOf(others);
            v.syncParticipants(others);
        }
    }

    /** Signals carry the fingerprints of the video encryption, so they are encrypted and signed with the chat's keys. */
    private void send(long conversation, long callId, long to, String kind, JsonObject payload) {
        BackendClient backend = PhoneOS.get().backend();
        // One at a time, in order: an answer must not overtake its offer, nor a candidate its description.
        sendChain = sendChain.handle((r, e) -> null).thenCompose(x -> backend.encrypted(k -> k.sealSignal(conversation, callId, to, kind, payload.toString()))).thenCompose(sealed -> {
            JsonObject b = new JsonObject();
            b.addProperty("to", to);
            b.addProperty("kind", kind);
            b.add("payload", JsonParser.parseString(sealed));
            return backend.post("/api/v1/calls/" + callId + "/signal", b);
        }).handle((r, e) -> { if (e != null) LOG.debug("[CraftPhone] signal {} to {} failed: {}", kind, to, BackendClient.message(e)); return null; });
    }

    private void onEvent(JsonObject ev) {
        if (!"rtc.signal".equals(ev.has("type") ? ev.get("type").getAsString() : "")) return;
        JsonObject d = ev.getAsJsonObject("data");
        if (d.get("kind").getAsString().equals("voice")) return; // for CallManager
        long callId = d.get("callId").getAsLong();
        VideoCall v = current;
        if (v != null && v.callId() == callId) deliver(v, d);
        else {
            long now = System.currentTimeMillis();
            while (!earlyAt.isEmpty() && (now - earlyAt.get(0) > 30_000 || early.size() >= 200)) { earlyAt.remove(0); early.remove(0); }
            early.add(d);
            earlyAt.add(now);
        }
    }

    private static void deliver(VideoCall v, JsonObject d) {
        JsonObject call = PhoneOS.get().calls().call();
        if (call == null || !d.has("payload") || !d.get("payload").isJsonObject()) return;
        long from = d.get("from").getAsLong(), conversation = call.get("conversationId").getAsLong();
        String kind = d.get("kind").getAsString();
        PhoneOS.get().backend().encrypted(k -> k.openSignal(conversation, v.callId(), from, kind, d.get("payload").toString())).whenComplete((payload, e) -> {
            if (e != null) LOG.warn("[CraftPhone] A video signal was refused: {}", BackendClient.message(e));
            else v.onSignal(from, kind, JsonParser.parseString(payload).getAsJsonObject());
        });
    }

    private void stop() {
        VideoCall v = current;
        current = null;
        startingFor = -1;
        lastParticipants = Set.of();
        if (v != null) daemon("CraftPhone-VideoClose", v::close); // own thread: never queued behind a stuck camera
    }

    private static void daemon(String name, Runnable r) { Thread t = new Thread(r, name); t.setDaemon(true); t.start(); }

    private void closeNow() {
        VideoCall v = current;
        current = null;
        if (v != null) v.close();
    }

    // ---- actions from UI and keys ----

    public void toggleCamera() { VideoCall v = current; if (v != null) worker.execute(() -> v.setCamera(!v.cameraOn())); }

    public void selectCamera(String descriptor) { VideoCall v = current; if (v != null) worker.execute(() -> v.selectCamera(descriptor)); }

    public void setQuality(String id) { VideoCall v = current; if (v != null) worker.execute(() -> v.setQuality(id)); }

    /** Next camera with capture modes after the one in use (wraps). */
    public void switchCamera() {
        VideoCall v = current;
        if (v == null) return;
        worker.execute(() -> {
            List<RtcSupport.Camera> cams = RtcSupport.cameras().stream().filter(c -> !c.modes().isEmpty()).toList();
            if (cams.size() < 2) return;
            int i = 0;
            for (int k = 0; k < cams.size(); k++) if (cams.get(k).name().equals(v.cameraName())) i = k;
            v.selectCamera(cams.get((i + 1) % cams.size()).descriptor());
        });
    }

    /** Runs on the video worker thread (tests use this to wait for camera changes). */
    public CompletableFuture<Void> onWorker(Runnable r) { return CompletableFuture.runAsync(r, worker); }
}
