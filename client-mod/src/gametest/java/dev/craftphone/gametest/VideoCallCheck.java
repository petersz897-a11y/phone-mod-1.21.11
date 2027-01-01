package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.video.CameraMode;
import dev.craftphone.video.FullScreenVideo;
import dev.craftphone.video.RtcSupport;
import dev.craftphone.video.VideoCall;
import dev.craftphone.video.VideoCalls;
import dev.craftphone.video.VideoFeed;
import dev.craftphone.video.VideoTransport;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Live video calls between two real Minecraft clients (A and B, each in its own world) plus, for the group call, a
 * headless third participant. Phase 1: synthetic moving pattern (frame counter in the pixels) for exact liveness
 * checks. Phase 2: three-way group call. Phase 3: the machine's real webcams, A on "Creative Live! Cam Sync V3",
 * B on "USB Video". Real-camera screenshots are inspected and then deleted by the test runner (captured media).
 */
final class VideoCallCheck {
    static final CameraMode SYNTH = new CameraMode(1280, 720, 30);
    static final String CAM_A = "Creative Live! Cam Sync V3", CAM_B = "USB Video";

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final TwoClients.Sync sync;

    VideoCallCheck(ClientGameTestContext ctx, TwoClients.Sync sync, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.sync = sync; this.check = check; this.log = log;
    }

    // ---- shared helpers ----

    VideoCall video() { return ctx.computeOnClient(c -> VideoCalls.get().current()); }

    VideoFeed feed(long uid) { return ctx.computeOnClient(c -> { VideoCall v = VideoCalls.get().current(); return v == null ? null : v.feeds().get(uid); }); }

    /** The pattern is nowhere black; the picture lies across the middle of the phone. */
    private void seen(java.nio.file.Path window, String what) {
        java.awt.image.BufferedImage image;
        try { image = javax.imageio.ImageIO.read(window.toFile()); } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        int h = image.getHeight(), all = 0, bright = 0;
        for (int y = h * 36 / 100; y < h * 44 / 100; y++)
            for (int x = image.getWidth() / 2 - h * 12 / 100; x < image.getWidth() / 2 + h * 12 / 100; x++) { all++; if ((image.getRGB(x, y) >> 8 & 0xFF) > 0x30) bright++; }
        check.accept(bright > all * 9 / 10, what + " (" + bright * 100 / all + "% of it)");
    }

    /** Frames from uid arrive and the pattern counter advances (not a frozen picture). */
    boolean patternLive(long uid, String who) {
        boolean arrived = TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); VideoFeed f = v == null ? null : v.feeds().get(uid);
            return f != null && f.frames() > 30 && f.patternCounter() >= 0; }, 600);
        if (!arrived) { log.accept("no pattern frames from " + who + ": " + describe(uid)); return false; }
        int c1 = feed(uid).patternCounter();
        ctx.waitTicks(20);
        int c2 = feed(uid).patternCounter();
        log.accept("pattern counter from " + who + ": " + c1 + " -> " + c2 + " over 1 s, " + describe(uid));
        return c2 > c1;
    }

    /** Frames from a real camera arrive and keep changing. */
    boolean cameraLive(long uid, String who) {
        boolean arrived = TwoClients.waitFor(ctx, () -> { VideoFeed f = feedOnClient(uid); return f != null && f.frames() > 30; }, 600);
        if (!arrived) { log.accept("no camera frames from " + who + ": " + describe(uid)); return false; }
        long f1 = feed(uid).frames(), ch1 = feed(uid).contentChanges();
        ctx.waitTicks(40);
        long f2 = feed(uid).frames(), ch2 = feed(uid).contentChanges();
        log.accept(String.format("camera frames from %s: %d frames and %d changed pictures in 2 s; %s", who, f2 - f1, ch2 - ch1, describe(uid)));
        return f2 - f1 > 20 && ch2 - ch1 > 20;
    }

    private static VideoFeed feedOnClient(long uid) { VideoCall v = VideoCalls.get().current(); return v == null ? null : v.feeds().get(uid); }

    String describe(long uid) {
        return ctx.computeOnClient(c -> {
            VideoCall v = VideoCalls.get().current();
            if (v == null) return "no video call (" + VideoCalls.get().error() + ")";
            VideoTransport.LinkStats s = v.stats().getOrDefault(uid, VideoTransport.LinkStats.NONE);
            VideoFeed f = v.feeds().get(uid);
            return String.format("link %s via %s; sending %dx%d@%.0f %s (%s%s); receiving %dx%d@%.0f %s (%s); rtt %.0f ms, loss %.1f%%, up %d kbps, down %d kbps, avail %.0f kbps; feed %s fps %.1f; camera native %s; MC %d fps",
                    s.state(), s.candidateType(), s.sendWidth(), s.sendHeight(), s.sendFps(), s.sendCodec(), s.encoder(), s.hardwareEncoder() ? ", GPU" : "",
                    s.recvWidth(), s.recvHeight(), s.recvFps(), s.recvCodec(), s.decoder(), s.rttMs(), s.packetLoss() * 100, s.outBps() / 1000, s.inBps() / 1000,
                    s.availableOutBps() / 1000, f == null ? "-" : f.sourceWidth() + "x" + f.sourceHeight(), f == null ? 0 : f.fps(), v.captureMode(), c.getCurrentFps());
        });
    }

    VideoTransport.LinkStats stats(long uid) {
        return ctx.computeOnClient(c -> { VideoCall v = VideoCalls.get().current(); return v == null ? VideoTransport.LinkStats.NONE : v.stats().getOrDefault(uid, VideoTransport.LinkStats.NONE); });
    }

    static int videoThreads() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive() && (t.getName().startsWith("webrtc-client") || t.getName().startsWith("PhoneOS-VideoStats") || t.getName().startsWith("PhoneOS-TestPattern"))) n++;
        return n;
    }

    /** Runs on the client thread (inside waitFor). */
    static boolean participantMuted(long uid) {
        JsonObject call = PhoneOS.get().calls().call();
        if (call == null) return false;
        for (JsonElement p : call.getAsJsonArray("participants")) if (p.getAsJsonObject().getAsJsonObject("user").get("id").getAsLong() == uid) return p.getAsJsonObject().get("muted").getAsBoolean();
        return false;
    }

    double averageFps(int seconds) {
        int sum = 0;
        for (int i = 0; i < seconds; i++) { ctx.waitTicks(20); sum += ctx.computeOnClient(c -> c.getCurrentFps()); }
        return sum / (double) seconds;
    }

    static String descriptor(String name) {
        if (Boolean.getBoolean("craftphone.noWebcam")) return null; // never open a real camera
        for (RtcSupport.Camera c : RtcSupport.cameras()) if (c.name().equals(name)) return c.descriptor();
        return null;
    }

    /** Brightest colour value in a frame: sensor noise behind a lens cover changes too, but stays near black. */
    static int brightest(VideoFeed.Frame f) {
        int max = 0;
        if (f != null) for (int i = 0; i < f.width() * f.height() * 4; i++) if (i % 4 != 3) max = Math.max(max, f.rgba().get(i) & 0xFF);
        return max;
    }

    /** Opens the camera briefly at its smallest mode, off the test thread, with a timeout. Null if it works, else why not. */
    static String probe(String descriptor) {
        try {
            VideoFeed.decodeTestPattern = true; // counts changed pictures
            RtcSupport.Camera cam = RtcSupport.cameras().stream().filter(c -> c.descriptor().equals(descriptor)).findFirst().orElseThrow();
            dev.craftphone.video.CameraPreview p = java.util.concurrent.CompletableFuture.supplyAsync(() -> new dev.craftphone.video.CameraPreview(descriptor, cam.modes().get(0)))
                    .get(10, java.util.concurrent.TimeUnit.SECONDS);
            Thread.sleep(1500);
            long frames = p.feed().frames(), changes = p.feed().contentChanges();
            int brightest = brightest(p.feed().poll());
            p.close();
            if (frames == 0) return "opened but delivered no frames";
            // A live picture changes with every frame; a covered lens, dark room or capture card without input does not.
            return changes > 3 && brightest > 60 ? null : "opened (" + frames + " frames, " + changes + " changed, brightest pixel " + brightest + "/255) but there is no real picture: lens covered, dark room or no input signal";
        } catch (java.util.concurrent.TimeoutException e) {
            return "camera open did not return within 10 s (driver not responding)";
        } catch (Exception e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            return String.valueOf(c.getMessage()).replaceAll(" for UID.*", "");
        }
    }

    private void startVideoCall(long conv) {
        ctx.runOnClient(c -> PhoneOS.get().calls().start(conv, true));
    }

    private long direct(long other) {
        long[] id = {-1};
        ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/direct", TwoClientCheckBody.of("userId", other))
                .thenAccept(r -> id[0] = r.getAsJsonObject().get("id").getAsLong()));
        for (int i = 0; i < 100 && id[0] < 0; i++) ctx.waitTick();
        return id[0];
    }

    private boolean ended(int ticks) {
        boolean idle = TwoClients.waitFor(ctx, () -> !PhoneOS.get().calls().active() && VideoCalls.get().current() == null, ticks);
        for (int i = 0; i < 100 && videoThreads() > 0; i++) ctx.waitTick();
        return idle;
    }

    // ---- client A ----

    void runA(long bId, String backend) throws Exception {
        log.accept("video: hardware encoders " + ctx.computeOnClient(c -> RtcSupport.available() ? RtcSupport.hardwareEncoders().toString() : RtcSupport.error()));
        check.accept(ctx.computeOnClient(c -> RtcSupport.available()), "A: WebRTC natives load inside Minecraft");
        int threadsBefore = videoThreads();
        ctx.runOnClient(c -> { VideoFeed.decodeTestPattern = true; VideoCalls.get().setTestCamera(SYNTH, null); });
        ctx.setScreen(() -> null);
        double fpsIdle = averageFps(3);

        // ---- Phase 1: 1:1 video call, synthetic pattern ----
        long conv = direct(bId);
        TwoClients.openPhone(ctx, "phone", null);
        startVideoCall(conv);
        sync.put("a-v1", "1");
        check.accept(sync.await(ctx, "b-v1-in", 1500) != null, "B answered A's video call");
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL && PhoneOS.get().calls().video(), 200), "A is in a VIDEO call with B");
        check.accept(patternLive(bId, "B"), "A receives B's moving pattern and the frame counter advances");
        ctx.waitTicks(100); // let bandwidth estimation settle before reading stats
        VideoTransport.LinkStats s = stats(bId);
        log.accept("A<->B stats: " + describe(bId));
        check.accept(s.recvWidth() > 0 && s.recvFps() > 5 && s.recvCodec() != null, "A's stats report receiving resolution, fps and codec: " + s.recvWidth() + "x" + s.recvHeight() + "@" + Math.round(s.recvFps()) + " " + s.recvCodec());
        check.accept(s.sendWidth() > 0 && s.sendCodec() != null, "A's stats report sending " + s.sendWidth() + "x" + s.sendHeight() + "@" + Math.round(s.sendFps()) + " " + s.sendCodec() + " (" + s.encoder() + ")");
        seen(ctx.takeScreenshot("craftphone-two-a-10-video-call"), "B's picture is on the screen, not only received");
        double fpsPhoneOpen = averageFps(3);
        sync.put("a-v1-live", "1");
        check.accept(sync.await(ctx, "b-v1-live", 1200) != null, "B receives A's moving pattern");

        // Mute.
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().muted(), 40) && TwoClients.waitFor(ctx, () -> participantMuted(PhoneOS.get().backend().myId()), 100), "A muted (server knows)");
        sync.put("a-muted", "1");
        check.accept(sync.await(ctx, "b-saw-mute", 600) != null, "B sees A muted");
        ctx.runOnClient(c -> PhoneOS.get().calls().toggleMute());

        // Camera off / on.
        ctx.runOnClient(c -> VideoCalls.get().toggleCamera());
        check.accept(TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); return v != null && !v.cameraOn(); }, 100), "A's camera is off");
        sync.put("a-cam-off", "1");
        check.accept(sync.await(ctx, "b-saw-cam-off", 600) != null, "B gets no frames from A and shows the camera-off placeholder");
        ctx.runOnClient(c -> VideoCalls.get().toggleCamera());
        sync.put("a-cam-on", "1");
        check.accept(sync.await(ctx, "b-saw-cam-on", 600) != null, "B gets A's video again after camera on");

        // Minimise: phone closed and put away, keep playing (the overlay shows the call).
        ctx.setScreen(() -> null);
        var held = dev.craftphone.hold.HeldPhoneController.get();
        ctx.waitTicks(10);
        if (ctx.computeOnClient(c -> held.hold().state() != dev.craftphone.hold.PhoneHold.State.STORED)) ctx.getInput().pressKey(held.holdKey());
        TwoClients.waitFor(ctx, () -> held.hold().state() == dev.craftphone.hold.PhoneHold.State.STORED, 60);
        ctx.waitTicks(20);
        check.accept(patternLive(bId, "B (phone closed)"), "with the phone closed, A still receives B's live video");
        double fpsMinimised = averageFps(3);
        ctx.takeScreenshot("craftphone-two-a-11-minimised-hud");
        sync.put("a-minimised", "1");
        check.accept(sync.await(ctx, "b-saw-minimised", 600) != null, "B still receives A's live video while A plays with the phone closed");
        log.accept(String.format("Minecraft FPS on A: %.0f idle in world, %.0f in video call with phone open, %.0f in video call minimised (HUD on)", fpsIdle, fpsPhoneOpen, fpsMinimised));
        log.accept("A video stats line: " + ctx.computeOnClient(c -> VideoCalls.get().current().lastStatsLine()));

        // Phone in hand: the held 3D phone's live screen shows the video call too.
        var hold = dev.craftphone.hold.HeldPhoneController.get();
        if (ctx.computeOnClient(c -> hold.hold().state() == dev.craftphone.hold.PhoneHold.State.STORED)) ctx.getInput().pressKey(hold.holdKey());
        check.accept(TwoClients.waitFor(ctx, () -> hold.hold().state() == dev.craftphone.hold.PhoneHold.State.HELD, 60), "A holds the phone in hand during the video call");
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-two-a-11b-held-phone-video");
        check.accept(patternLive(bId, "B (phone held)"), "video keeps flowing while the phone is held");
        ctx.getInput().pressKey(hold.holdKey());
        TwoClients.waitFor(ctx, () -> hold.hold().state() == dev.craftphone.hold.PhoneHold.State.STORED, 60);

        // Full-screen view.
        ctx.setScreen(FullScreenVideo::new);
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-two-a-12-fullscreen");
        ctx.setScreen(() -> null);

        // Hang up: everything released.
        ctx.runOnClient(c -> PhoneOS.get().calls().hangUp());
        check.accept(ended(200), "A hung up: video call closed");
        check.accept(videoThreads() <= threadsBefore, "A: WebRTC peer connection and threads released (" + videoThreads() + " left)");
        sync.put("a-v1-end", "1");
        check.accept(sync.await(ctx, "b-v1-done", 600) != null, "B's video call ended and released too");

        // ---- Phase 2: group video call with a headless third participant ----
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        try (HeadlessParticipant cee = new HeadlessParticipant(backend, "pc_" + suffix, "Casey")) {
            JsonObject req = cee.call("POST", "/api/v1/friends/requests", TwoClientCheckBody.of("userId", ctx.computeOnClient(c -> PhoneOS.get().backend().myId()))).getAsJsonObject();
            long reqId = req.get("id").getAsLong();
            ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/friends/requests/" + reqId + "/accept", null));
            ctx.waitTicks(20);
            long[] group = {-1};
            JsonObject gb = new JsonObject();
            gb.addProperty("name", "Video squad");
            com.google.gson.JsonArray ids = new com.google.gson.JsonArray();
            ids.add(bId);
            ids.add(cee.id);
            gb.add("memberIds", ids);
            ctx.runOnClient(c -> PhoneOS.get().backend().post("/api/v1/conversations/group", gb).thenAccept(r -> group[0] = r.getAsJsonObject().get("id").getAsLong()));
            for (int i = 0; i < 100 && group[0] < 0; i++) ctx.waitTick();
            check.accept(group[0] > 0, "A created a group with B and the headless participant C");
            TwoClients.openPhone(ctx, "phone", null);
            startVideoCall(group[0]);
            check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().callId() > 0, 100), "A started a group video call");
            long callId = ctx.computeOnClient(c -> PhoneOS.get().calls().callId());
            sync.put("a-v2", "1");
            check.accept(sync.await(ctx, "b-v2-in", 1500) != null, "B joined the group video call");
            RecordingConsentCheck.thirdPersonA(ctx, sync, check, () -> { cee.joinVideo(callId, SYNTH); return null; });
            check.accept(patternLive(bId, "B (group)"), "group: A receives B");
            check.accept(patternLive(cee.id, "C (group)"), "group: A receives C");
            VideoCall cv = cee.video();
            long aId = ctx.computeOnClient(c -> PhoneOS.get().backend().myId());
            check.accept(TwoClients.waitFor(ctx, () -> cv.feeds().containsKey(aId) && cv.feeds().containsKey(bId)
                    && cv.feeds().get(aId).frames() > 30 && cv.feeds().get(bId).frames() > 30, 400), "group: C receives A and B (3-way mesh)");
            ctx.waitTicks(60);
            ctx.takeScreenshot("craftphone-two-a-13-group-video");
            log.accept("group A->B: " + describe(bId));
            log.accept("group A->C: " + describe(cee.id));
            log.accept("group C: " + cv.lastStatsLine());
            sync.put("a-v2-live", "1");
            check.accept(sync.await(ctx, "b-v2-live", 1200) != null, "group: B receives A and C");
            cee.leave();
            ctx.runOnClient(c -> PhoneOS.get().calls().hangUp());
            check.accept(ended(200), "A left the group video call");
            sync.put("a-v2-end", "1");
            check.accept(sync.await(ctx, "b-v2-done", 600) != null, "group call ended for B");
        }
        check.accept(videoThreads() <= threadsBefore, "after the group call (incl. headless C) all WebRTC threads are released (" + videoThreads() + " left)");

        // ---- Phase 3: real webcams ----
        String camA = ctx.computeOnClient(c -> descriptor(CAM_A));
        String probeA = camA == null ? "camera '" + CAM_A + "' not found" : probe(camA);
        sync.put("a-v3-probe", "1");
        String probeB = sync.await(ctx, "b-v3-probe", 1200);
        if (probeA != null || probeB == null) {
            String why = "A: " + (probeA == null ? "ok" : probeA) + "; B: " + probeB;
            log.accept("BLOCKED real-camera phase (NOT verified): " + why);
            sync.put("a-v3", "skip");
            ctx.runOnClient(c -> { VideoCalls.get().setTestCamera(null, null); VideoFeed.decodeTestPattern = false; });
            return;
        }
        boolean realB = probeB.equals("ok"); // one real webcam is enough: B then sends the synthetic pattern
        if (!realB) log.accept("NOT verified: a second real camera on B (" + probeB + "); B sends the test pattern");
        ctx.runOnClient(c -> { VideoCalls.get().setTestCamera(null, camA); PhoneOS.get().settings().videoQuality = "QHD@30"; });
        TwoClients.openPhone(ctx, "phone", null);
        startVideoCall(conv);
        sync.put("a-v3", "1");
        check.accept(sync.await(ctx, "b-v3-in", 1500) != null, "B answered the real-camera video call");
        check.accept(cameraLive(bId, realB ? "B's USB Video camera" : "B's test pattern"), "A receives B's " + (realB ? "real camera" : "test pattern") + " and the picture keeps changing");
        CameraMode capA = ctx.computeOnClient(c -> VideoCalls.get().current().captureMode());
        check.accept(new CameraMode(2560, 1440, 30).equals(capA), "A's camera opened at its real top mode 2560x1440@30 (camera native " + capA + ")");
        // Bandwidth estimation ramps up; wait for B to receive A's full capture size.
        boolean full = TwoClients.waitFor(ctx, () -> { VideoTransport.LinkStats st = VideoCalls.get().current().stats().get(bId); return st != null && st.sendWidth() >= 2560; }, 900);
        log.accept("real cameras, after ramp-up: " + describe(bId));
        check.accept(full, "A sends 2560x1440 from its QHD camera (stats): " + stats(bId).sendWidth() + "x" + stats(bId).sendHeight() + "@" + Math.round(stats(bId).sendFps()));
        sync.put("a-v3-live", "1");
        check.accept(sync.await(ctx, "b-v3-live", 1500) != null, "B receives A's real camera");
        ctx.waitTicks(40);
        log.accept("real cameras, steady: " + describe(bId));
        ctx.takeScreenshot("craftphone-two-a-20-realcam-phone");
        ctx.setScreen(FullScreenVideo::new);
        ctx.waitTicks(20);
        ctx.takeScreenshot("craftphone-two-a-21-realcam-fullscreen");
        ctx.setScreen(() -> null);
        log.accept(String.format("Minecraft FPS on A with real cameras, minimised: %.0f", averageFps(3)));
        TwoClients.openPhone(ctx, "phone", null);

        // Camera disconnection, simulated in software: the capture track is closed under the running call.
        ctx.runOnClient(c -> VideoCalls.get().current().simulateCameraDisconnect());
        check.accept(TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); return v != null && v.message() != null && !v.cameraOn(); }, 200),
                "A detects the camera loss and shows a warning: " + ctx.computeOnClient(c -> VideoCalls.get().current() == null ? null : VideoCalls.get().current().message()));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL && PhoneOS.get().calls().audioConnected()), "the call and its voice continue after the camera loss");
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-two-a-22-camera-lost");
        sync.put("a-disc", "1");
        check.accept(sync.await(ctx, "b-saw-disc", 600) != null, "B sees A's video stop (camera off placeholder)");
        ctx.runOnClient(c -> VideoCalls.get().selectCamera(camA));
        check.accept(TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); return v != null && v.cameraOn() && v.localFeed().live(); }, 300), "A reselected its camera: video back on");
        sync.put("a-reselect", "1");
        check.accept(sync.await(ctx, "b-saw-reselect", 900) != null, "B receives A's camera again");
        ctx.runOnClient(c -> PhoneOS.get().calls().hangUp());
        check.accept(ended(200), "A hung up the real-camera call");
        check.accept(videoThreads() <= threadsBefore, "A: cameras and WebRTC released after the real-camera call (" + videoThreads() + " left)");
        sync.put("a-v3-end", "1");
        check.accept(sync.await(ctx, "b-v3-done", 600) != null, "B's real-camera call ended");
        ctx.runOnClient(c -> { VideoCalls.get().setTestCamera(null, null); VideoFeed.decodeTestPattern = false; PhoneOS.get().settings().videoQuality = "HD@30"; });
        ctx.setScreen(() -> null);
    }

    // ---- client B ----

    void runB(long aId) {
        int threadsBefore = videoThreads();
        ctx.runOnClient(c -> { VideoFeed.decodeTestPattern = true; VideoCalls.get().setTestCamera(SYNTH, null); });
        check.accept(sync.await(ctx, "a-v1", 3000) != null, "A starts a video call");
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.INCOMING && PhoneOS.get().calls().video(), 600), "B: incoming VIDEO call rings");
        TwoClients.openPhone(ctx, "phone", null);
        ctx.takeScreenshot("craftphone-two-b-10-incoming-video");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 200), "B accepted the video call");
        sync.put("b-v1-in", "1");
        check.accept(patternLive(aId, "A"), "B receives A's moving pattern and the frame counter advances");
        sync.await(ctx, "a-v1-live", 1200);
        log.accept("B<->A stats: " + describe(aId));
        ctx.takeScreenshot("craftphone-two-b-11-video-call");
        sync.put("b-v1-live", "1");

        check.accept(sync.await(ctx, "a-muted", 1200) != null && TwoClients.waitFor(ctx, () -> participantMuted(aId), 200), "B sees A's mic muted");
        sync.put("b-saw-mute", "1");

        sync.await(ctx, "a-cam-off", 1200);
        check.accept(TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); VideoFeed f = feedOnClient(aId);
            return v != null && !v.remoteCamera(aId) && (f == null || f.stalled() || f.frames() == 0); }, 300), "B: A's camera off -> no frames, camera-off state");
        long framesAtOff = feed(aId) == null ? 0 : feed(aId).frames();
        ctx.waitTicks(30);
        check.accept(feed(aId) == null || feed(aId).frames() == framesAtOff, "B: no frames arrive while A's camera is off");
        ctx.takeScreenshot("craftphone-two-b-12-camera-off-placeholder");
        sync.put("b-saw-cam-off", "1");
        sync.await(ctx, "a-cam-on", 1200);
        check.accept(TwoClients.waitFor(ctx, () -> { VideoFeed f = feedOnClient(aId); return f != null && f.live() && VideoCalls.get().current().remoteCamera(aId); }, 300), "B: A's video resumes");
        sync.put("b-saw-cam-on", "1");

        sync.await(ctx, "a-minimised", 1200);
        check.accept(patternLive(aId, "A (A minimised)"), "B still receives A's live video while A's phone is closed");
        sync.put("b-saw-minimised", "1");

        sync.await(ctx, "a-v1-end", 1500);
        check.accept(ended(400), "B: video call ended when A hung up");
        check.accept(videoThreads() <= threadsBefore, "B: WebRTC threads released (" + videoThreads() + " left)");
        sync.put("b-v1-done", "1");

        // Group call.
        sync.await(ctx, "a-v2", 2000);
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.INCOMING && PhoneOS.get().calls().video(), 600), "B: group video call rings");
        TwoClients.openPhone(ctx, "phone", null);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 200), "B joined the group video call");
        sync.put("b-v2-in", "1");
        RecordingConsentCheck.thirdPersonB(ctx, sync, check);
        check.accept(patternLive(aId, "A (group)"), "group: B receives A");
        TwoClients.waitFor(ctx, () -> VideoCalls.get().current().feeds().keySet().stream().anyMatch(id -> id != aId), 600); // C joins last
        long cId = ctx.computeOnClient(c -> { VideoCall v = VideoCalls.get().current(); return v.feeds().keySet().stream().filter(id -> id != aId).findFirst().orElse(-1L); });
        check.accept(cId > 0 && patternLive(cId, "C (group)"), "group: B receives C");
        sync.await(ctx, "a-v2-live", 1200);
        ctx.takeScreenshot("craftphone-two-b-13-group-video");
        sync.put("b-v2-live", "1");
        sync.await(ctx, "a-v2-end", 1500);
        check.accept(ended(600), "B: group video call ended");
        sync.put("b-v2-done", "1");

        // Real camera.
        sync.await(ctx, "a-v3-probe", 3000);
        String camB = ctx.computeOnClient(c -> descriptor(CAM_B));
        String probeB = camB == null ? "camera '" + CAM_B + "' not found" : probe(camB);
        sync.put("b-v3-probe", probeB == null ? "ok" : probeB);
        String v3 = sync.await(ctx, "a-v3", 3000);
        if ("skip".equals(v3)) { log.accept("BLOCKED real-camera phase (NOT verified), B probe: " + (probeB == null ? "ok" : probeB)); return; }
        boolean realB = probeB == null;
        ctx.runOnClient(c -> { VideoCalls.get().setTestCamera(realB ? null : SYNTH, realB ? camB : null); PhoneOS.get().settings().videoQuality = "FULL_HD@60"; });
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.INCOMING, 600), "B: real-camera video call rings");
        TwoClients.openPhone(ctx, "phone", null);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        check.accept(TwoClients.waitFor(ctx, () -> PhoneOS.get().calls().state() == CallManager.State.IN_CALL, 200), "B answered the real-camera call");
        sync.put("b-v3-in", "1");
        check.accept(cameraLive(aId, "A's Creative camera"), "B receives A's real camera and the picture keeps changing");
        CameraMode capB = ctx.computeOnClient(c -> VideoCalls.get().current().captureMode());
        if (realB) check.accept(new CameraMode(1920, 1080, 60).equals(capB), "B's camera opened at 1920x1080@60 (camera native " + capB + ")");
        sync.await(ctx, "a-v3-live", 1500);
        boolean full = TwoClients.waitFor(ctx, () -> { VideoTransport.LinkStats st = VideoCalls.get().current().stats().get(aId); return st != null && st.recvWidth() >= 2560; }, 400);
        log.accept("B real cameras: " + describe(aId));
        check.accept(full, "B receives A at 2560x1440 (stats): " + stats(aId).recvWidth() + "x" + stats(aId).recvHeight() + "@" + Math.round(stats(aId).recvFps()));
        ctx.takeScreenshot("craftphone-two-b-20-realcam-phone");
        sync.put("b-v3-live", "1");
        sync.await(ctx, "a-disc", 1500);
        check.accept(TwoClients.waitFor(ctx, () -> { VideoCall v = VideoCalls.get().current(); VideoFeed f = feedOnClient(aId); return v != null && (!v.remoteCamera(aId) || f != null && f.stalled()); }, 300),
                "B: A's lost camera shows as camera off / paused, call continues");
        sync.put("b-saw-disc", "1");
        sync.await(ctx, "a-reselect", 1500);
        check.accept(TwoClients.waitFor(ctx, () -> { VideoFeed f = feedOnClient(aId); VideoCall v = VideoCalls.get().current(); return v != null && f != null && f.live() && v.remoteCamera(aId); }, 600),
                "B: A's camera is back after reselecting");
        sync.put("b-saw-reselect", "1");
        sync.await(ctx, "a-v3-end", 1500);
        check.accept(ended(600), "B: real-camera call ended, camera released");
        check.accept(videoThreads() <= threadsBefore, "B: WebRTC threads released (" + videoThreads() + " left)");
        sync.put("b-v3-done", "1");
        ctx.runOnClient(c -> { VideoCalls.get().setTestCamera(null, null); VideoFeed.decodeTestPattern = false; PhoneOS.get().settings().videoQuality = "HD@30"; });
        ctx.setScreen(() -> null);
    }

    /** Small JSON body helper. */
    static final class TwoClientCheckBody {
        static JsonObject of(String k, long v) { JsonObject o = new JsonObject(); o.addProperty(k, v); return o; }
    }
}
