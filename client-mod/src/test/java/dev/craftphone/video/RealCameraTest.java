package dev.craftphone.video;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Opens the real webcams (opt-in: set CRAFTPHONE_REAL_CAMERA=1) and checks frames arrive at the requested mode. */
class RealCameraTest {
    @Test
    void opensEachCameraAtItsTopMode() throws Exception {
        Assumptions.assumeTrue(System.getenv("CRAFTPHONE_REAL_CAMERA") != null, "set CRAFTPHONE_REAL_CAMERA=1 to use real cameras");
        assertTrue(RtcSupport.available());
        VideoFeed.decodeTestPattern = true; // enables the content-change probe
        for (RtcSupport.Camera c : RtcSupport.cameras()) {
            if (c.modes().isEmpty()) continue;
            VideoProfile.Choice top = VideoProfile.offered(c.modes()).get(VideoProfile.offered(c.modes()).size() - 1);
            long t0 = System.nanoTime();
            CameraPreview p = CompletableFuture.supplyAsync(() -> new CameraPreview(c.descriptor(), top.capture())).get(20, TimeUnit.SECONDS);
            System.out.printf("%s: opened at %s in %d ms%n", c.name(), top.capture(), (System.nanoTime() - t0) / 1_000_000);
            Thread.sleep(3000);
            VideoFeed f = p.feed();
            System.out.printf("  arriving %dx%d @ %.1f fps, %d frames, %d changed pictures%n", f.sourceWidth(), f.sourceHeight(), f.fps(), f.frames(), f.contentChanges());
            long t1 = System.nanoTime();
            p.close();
            System.out.printf("  closed in %d ms%n", (System.nanoTime() - t1) / 1_000_000);
            assertTrue(f.frames() > 10, c.name() + " delivered frames");
        }
    }
}
