package dev.craftphone.video;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real WebRTC (encode, DTLS-SRTP, decode) between three in-process VideoCalls in a mesh, signalling through an
 * in-memory relay that, like the backend, only passes signals between current participants. Synthetic pattern.
 */
class WebRtcLoopbackTest {
    final Map<Long, VideoCall> calls = new HashMap<>();
    final ScheduledExecutorService relay = Executors.newSingleThreadScheduledExecutor();

    VideoCall join(long id, String quality) {
        VideoCall.Config cfg = new VideoCall.Config(1, id, JsonParser.parseString("{\"iceServers\":[]}").getAsJsonObject(), null,
                new CameraMode(1280, 720, 30), quality, true, "auto", () -> 8.0);
        VideoCall c = new VideoCall(cfg, (to, kind, payload) -> {
            String copy = payload.toString();
            relay.execute(() -> { VideoCall dst = calls.get(to); if (dst != null && calls.containsKey(id)) dst.onSignal(id, kind, JsonParser.parseString(copy).getAsJsonObject()); });
        });
        calls.put(id, c);
        return c;
    }

    static boolean waitFor(BooleanSupplier cond, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) { if (cond.getAsBoolean()) return true; Thread.sleep(50); }
        return cond.getAsBoolean();
    }

    static int webrtcThreads() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive() && (t.getName().startsWith("webrtc-client") || t.getName().startsWith("PhoneOS-Video") || t.getName().startsWith("PhoneOS-TestPattern"))) n++;
        return n;
    }

    @Test
    void threeWayMeshSendsLivePatternAndReleasesEverything() throws Exception {
        VideoFeed.decodeTestPattern = true;
        int threadsBefore = webrtcThreads();
        VideoCall a = join(1, "HD@30"), b = join(2, "HD@30"), c = join(3, "HD@30");
        a.syncParticipants(Set.of(2L, 3L));
        b.syncParticipants(Set.of(1L, 3L));
        c.syncParticipants(Set.of(1L, 2L));
        for (VideoCall me : calls.values()) for (long other : calls.keySet()) {
            if (other == me.callId() || calls.get(other) == me) continue;
            VideoFeed f = me.feeds().get(other);
            assertNotNull(f);
            assertTrue(waitFor(() -> f.frames() > 30 && f.patternCounter() >= 0, 15_000), "frames arrive from " + other);
            int first = f.patternCounter();
            Thread.sleep(700);
            assertTrue(f.patternCounter() > first, "the counter advances (live, not a frozen frame): " + first + " -> " + f.patternCounter());
        }
        Thread.sleep(6000); // let bandwidth estimation and stats settle
        VideoTransport.LinkStats ab = a.stats().get(2L);
        System.out.println("A->B " + ab);
        System.out.println(a.lastStatsLine());
        assertNotNull(ab.sendCodec(), "codec negotiated");
        assertTrue(ab.sendWidth() > 0 && ab.recvWidth() > 0, "send and receive resolution reported");
        assertTrue(ab.sendFps() > 10, "frame rate reported");
        assertEquals(3, calls.size());
        // A computer too slow for six videos at once rightly gets a lower step; any other reason is a bug.
        if (!Set.of("decoding slow", "encoder CPU").contains(a.decision().reason()))
            assertEquals("HD 1280x720@30", a.decision().choice().label(), "2 remotes allow 720p30 from a 720p30 source; reason: " + a.decision().reason());

        // Camera off on A: B stops getting A's frames and learns the camera is off.
        a.setCamera(false);
        VideoFeed bFromA = b.feeds().get(1L);
        assertTrue(waitFor(() -> bFromA.stalled() && !b.remoteCamera(1), 5000), "B sees A's camera off and no frames");
        long framesAtOff = bFromA.frames();
        Thread.sleep(1500);
        assertEquals(framesAtOff, bFromA.frames(), "nothing is sent while the camera is off");
        a.setCamera(true);
        assertTrue(waitFor(() -> bFromA.live() && b.remoteCamera(1), 8000), "video resumes after camera on");

        // C leaves: A and B drop their links to C; A<->B keeps going.
        calls.remove(3L).close();
        a.syncParticipants(Set.of(2L));
        b.syncParticipants(Set.of(1L));
        assertFalse(a.feeds().containsKey(3L));
        long before = b.feeds().get(1L).frames();
        Thread.sleep(1000);
        assertTrue(b.feeds().get(1L).frames() > before, "A->B still flowing after C left");

        // Camera disconnect (simulated by closing the capture track underneath): video stops with a message.
        a.simulateCameraDisconnect();
        assertTrue(waitFor(() -> a.message() != null && !a.cameraOn(), 5000), "camera loss detected: " + a.message());

        for (VideoCall v : calls.values()) v.close();
        calls.clear();
        relay.shutdownNow();
        assertTrue(waitFor(() -> webrtcThreads() <= threadsBefore, 5000), "WebRTC and video threads released, left: " + webrtcThreads());
    }
}
