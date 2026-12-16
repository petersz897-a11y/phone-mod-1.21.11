package dev.craftphone.video;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Profiles offered from real camera modes, adaptive quality, camera loss detection, test pattern round trip. */
class VideoLogicTest {
    // The two cameras on the development machine, as they report themselves.
    static final List<CameraMode> CREATIVE = List.of(new CameraMode(640, 480, 30), new CameraMode(960, 544, 30), new CameraMode(1280, 720, 30),
            new CameraMode(1920, 1080, 30), new CameraMode(2560, 1440, 3), new CameraMode(2560, 1440, 30));
    static final List<CameraMode> USB = List.of(new CameraMode(640, 480, 60), new CameraMode(800, 600, 60), new CameraMode(1280, 720, 60),
            new CameraMode(1920, 1080, 10), new CameraMode(1920, 1080, 60));
    static final List<CameraMode> CAM_1080P30 = List.of(new CameraMode(1280, 720, 30), new CameraMode(1920, 1080, 30));

    static List<String> ids(List<VideoProfile.Choice> l) { return l.stream().map(VideoProfile.Choice::id).toList(); }

    @Test
    void profilesAreOfferedOnlyUpToTheCamerasRealModes() {
        assertEquals(List.of("STANDARD@30", "HD@30", "FULL_HD@30", "QHD@30"), ids(VideoProfile.offered(CREATIVE)), "QHD 30 yes, no 60 fps, no 4K");
        assertEquals(List.of("STANDARD@30", "STANDARD@60", "HD@30", "HD@60", "FULL_HD@30", "FULL_HD@60"), ids(VideoProfile.offered(USB)));
        List<VideoProfile.Choice> p = VideoProfile.offered(CAM_1080P30);
        assertFalse(ids(p).contains("ULTRA_4K@30"), "a 1080p camera never offers 4K");
        assertFalse(ids(p).contains("QHD@30"));
        assertEquals(new CameraMode(1280, 720, 30), p.get(0).capture(), "Standard is scaled down from the smallest mode that covers it");
        assertEquals(new CameraMode(2560, 1440, 30), VideoProfile.offered(CREATIVE).get(3).capture(), "QHD from the 30 fps mode, not the 3 fps one");
        assertTrue(VideoProfile.offered(List.of()).isEmpty());
        // Picking: exact, or the best offered below the saved choice when the camera changed.
        assertEquals("FULL_HD@30", VideoProfile.pick(VideoProfile.offered(CAM_1080P30), "ULTRA_4K@60").id());
        assertEquals("HD@60", VideoProfile.pick(VideoProfile.offered(USB), "HD@60").id());
        assertNull(VideoProfile.pick(List.of(), "HD@30"));
    }

    static QualityController.Sample good(double bps) { return new QualityController.Sample(bps, false, 0, 20, false, 30, 30, 30, 8); }
    static QualityController.Sample limited(double bps) { return new QualityController.Sample(bps, true, 0, 20, false, 30, 30, 30, 8); }

    static QualityController controller(String selected) {
        List<VideoProfile.Choice> offered = VideoProfile.offered(USB);
        VideoProfile.Choice sel = VideoProfile.pick(offered, selected);
        List<VideoProfile.Choice> ladder = VideoProfile.ladder(offered, sel);
        return new QualityController(ladder, sel.capture(), ladder.size() - 1, true);
    }

    @Test
    void stepsDownFastOnBadNetworkAndUpSlowly() {
        QualityController q = controller("FULL_HD@30");
        assertEquals("FULL_HD@30", q.decision().choice().id());
        assertEquals(1.0, q.decision().scaleDownBy(), 1e-9);
        // A low estimate alone (still ramping up) is not a reason to step down.
        for (int i = 0; i < 5; i++) assertEquals(2, q.update(good(1_000_000)).level());
        // One bandwidth-limited sample is noise; two in a row step down.
        assertEquals(2, q.update(limited(1_000_000)).level());
        QualityController.Decision d = q.update(limited(1_000_000));
        assertEquals(1, d.level());
        assertEquals("bandwidth", d.reason());
        assertEquals(1.5, d.scaleDownBy(), 1e-9, "1080p capture scaled to 720p");
        // Cooldown prevents a second immediate step.
        assertEquals(1, q.update(limited(300_000)).level());
        for (int i = 0; i < 4; i++) q.update(limited(300_000));
        assertEquals(0, q.decision().level(), "keeps stepping down while it stays bad");
        // Plenty of bandwidth again: no instant jump; needs a long clean streak (backed off after failures).
        for (int i = 0; i < 8; i++) assertEquals(0, q.update(good(20_000_000)).level());
        int samples = 0;
        while (q.decision().level() == 0 && samples < 100) { q.update(good(20_000_000)); samples++; }
        assertEquals(1, q.decision().level());
        assertTrue(samples >= 8, "stepped up only after a sustained clean period: " + samples);
    }

    @Test
    void lossRttCpuAndGameFrameTimeAllStepDown() {
        for (QualityController.Sample bad : List.of(
                new QualityController.Sample(Double.NaN, false, 0.15, 20, false, 30, 30, 30, 8),
                new QualityController.Sample(Double.NaN, false, 0, 900, false, 30, 30, 30, 8),
                new QualityController.Sample(Double.NaN, false, 0, 20, true, 30, 30, 30, 8),
                new QualityController.Sample(Double.NaN, false, 0, 20, false, 30, 10, 30, 8),
                new QualityController.Sample(Double.NaN, false, 0, 20, false, 30, 30, 30, 60))) {
            QualityController q = controller("HD@30");
            int start = q.level();
            for (int i = 0; i < 3; i++) q.update(bad);
            assertEquals(start - 1, q.level(), "steps down for " + bad);
        }
    }

    @Test
    void manualOverrideAndMeshCaps() {
        QualityController q = controller("FULL_HD@60");
        q.setAuto(false);
        for (int i = 0; i < 5; i++) q.update(good(100_000));
        assertEquals("FULL_HD@60", q.decision().choice().id(), "manual quality is not adapted");
        q.setRemotes(3);
        assertEquals("HD@60", q.update(good(100_000_000)).choice().id(), "4-person mesh: at most 720p per stream");
        assertEquals((int) (VideoProfile.HD.bitrate(60) * 0.5), q.decision().maxBitratePerSender(), "per-sender cap scaled to participants");
        q.setRemotes(1);
        q.setManualLevel(q.ladder().size() - 1);
        assertEquals("FULL_HD@60", q.update(good(100_000_000)).choice().id());
    }

    @Test
    void cameraLossIsDetectedOnce() {
        CameraMonitor m = new CameraMonitor("usb#1");
        assertFalse(m.devicesChanged(List.of("usb#1", "other")));
        assertTrue(m.devicesChanged(List.of("other")));
        assertEquals(CameraMonitor.Status.DISCONNECTED, m.status());
        assertFalse(m.devicesChanged(List.of()), "reported once");
        assertFalse(m.trackEnded());
        CameraMonitor t = new CameraMonitor("cam");
        assertTrue(t.trackEnded());
        assertEquals("Camera stopped delivering video", t.reason());
    }

    @Test
    void testPatternRoundTrip() {
        for (int[] size : new int[][]{{1280, 720}, {320, 180}, {854, 480}}) {
            int w = size[0], h = size[1], cw = (w + 1) / 2, ch = (h + 1) / 2;
            ByteBuffer y = ByteBuffer.allocate(w * h), u = ByteBuffer.allocate(cw * ch), v = ByteBuffer.allocate(cw * ch);
            for (int counter : new int[]{0, 1, 77, 4242, 65535}) {
                TestPattern.fillI420(y, w, u, cw, v, cw, w, h, counter);
                ByteBuffer rgba = ByteBuffer.allocate(w * h * 4);
                for (int i = 0; i < w * h; i++) { byte l = y.get(i); rgba.put(i * 4, l).put(i * 4 + 1, l).put(i * 4 + 2, l).put(i * 4 + 3, (byte) 255); }
                assertEquals(counter, TestPattern.decodeRgba(rgba, w, h), w + "x" + h);
            }
        }
        assertEquals(-1, TestPattern.decodeRgba(ByteBuffer.allocate(64 * 36 * 4), 64, 36), "no pattern in a black frame");
        // Scaled down to the size of a tile on screen (as the renderer requests), the counter still reads.
        int w = 1280, h = 720, cw = 640, ch = 360;
        ByteBuffer y = ByteBuffer.allocate(w * h), u = ByteBuffer.allocate(cw * ch), v = ByteBuffer.allocate(cw * ch);
        TestPattern.fillI420(y, w, u, cw, v, cw, w, h, 31337);
        for (int[] t : new int[][]{{300, 168}, {427, 240}, {854, 480}, {146, 82}, {1920, 1080}}) {
            ByteBuffer rgba = ByteBuffer.allocate(t[0] * t[1] * 4);
            for (int ty = 0; ty < t[1]; ty++) for (int tx = 0; tx < t[0]; tx++) {
                int sum = 0, n = 0; // box filter like libyuv's scaler
                for (int sy = ty * h / t[1]; sy < Math.max(ty * h / t[1] + 1, (ty + 1) * h / t[1]); sy++)
                    for (int sx = tx * w / t[0]; sx < Math.max(tx * w / t[0] + 1, (tx + 1) * w / t[0]); sx++) { sum += y.get(sy * w + sx) & 0xFF; n++; }
                byte l = (byte) (sum / n);
                int o = (ty * t[0] + tx) * 4;
                rgba.put(o, l).put(o + 1, l).put(o + 2, l).put(o + 3, (byte) 255);
            }
            assertEquals(31337, TestPattern.decodeRgba(rgba, t[0], t[1]), "scaled to " + t[0] + "x" + t[1]);
        }
    }
}
