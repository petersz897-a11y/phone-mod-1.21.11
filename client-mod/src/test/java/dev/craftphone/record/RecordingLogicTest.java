package dev.craftphone.record;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecordingLogicTest {
    private static final Set<String> NV = Set.of("h264_nvenc", "hevc_nvenc", "libx264");

    @Test void nativeOnlyWhenTheFramebufferReallyIs4k() {
        String[] why = new String[1];
        RecordingPlan.Output o = RecordingPlan.output(3840, 2160, 3840, 2160, false, why);
        assertEquals("Native 4K (3840x2160)", o.label());
        assertFalse(o.scaled());
        assertNull(RecordingPlan.output(1920, 1080, 3840, 2160, false, why), "no 4K preset for a 1080p window without permission to scale");
        assertTrue(why[0].contains("1920x1080"));
        RecordingPlan.Output up = RecordingPlan.output(1920, 1080, 3840, 2160, true, why);
        assertEquals(3840, up.outW());
        assertTrue(up.upscaled());
        assertEquals("Source 1920x1080 scaled to 3840x2160 (upscaled, not native)", up.label());
        assertFalse(up.label().toLowerCase().contains("native 4k"));
    }

    @Test void downscaleKeepsShapeAndEvenSizes() {
        String[] why = new String[1];
        RecordingPlan.Output o = RecordingPlan.output(2561, 1601, 1920, 1080, false, why);
        assertEquals(2560, o.srcW(), "odd edge pixel dropped");
        assertEquals(1600, o.srcH());
        assertEquals(0, o.outW() % 2);
        assertEquals(1080, o.outH());
        assertEquals(1728, o.outW(), "16:10 stays 16:10");
        assertTrue(o.label().startsWith("Source 2560x1600 downscaled to 1728x1080"));
        assertEquals("Native 540x1140", RecordingPlan.output(540, 1140, 0, 0, false, why).label());
    }

    @Test void presetsSayWhyTheyCantRun() {
        assertNull(RecordingPlan.unavailable(RecordingPlan.Preset.SMOOTH_4K, NV, Set.of("hevc_nvenc"), 3840, 2160, false));
        assertTrue(RecordingPlan.unavailable(RecordingPlan.Preset.SMOOTH_4K, Set.of("libx264"), Set.of(), 3840, 2160, false).contains("hardware"));
        assertTrue(RecordingPlan.unavailable(RecordingPlan.Preset.SMOOTH_4K, NV, Set.of(), 3840, 2160, false).contains("4K test"));
        assertTrue(RecordingPlan.unavailable(RecordingPlan.Preset.ULTRA_4K, NV, Set.of("hevc_nvenc"), 1920, 1080, false).contains("scaling"));
        assertNull(RecordingPlan.unavailable(RecordingPlan.Preset.HQ_1080, Set.of("libx264"), Set.of(), 1920, 1080, false), "software 1080p is fine");
        assertTrue(RecordingPlan.unavailable(RecordingPlan.Preset.HQ_1080, Set.of(), Set.of(), 1920, 1080, false).contains("Test encoders"));
        assertEquals("hevc_nvenc", RecordingPlan.pickEncoder(RecordingPlan.Codec.HEVC, NV));
        assertEquals("h264_nvenc", RecordingPlan.pickEncoder(RecordingPlan.Codec.AV1, NV), "no AV1 encoder: H.264");
        assertEquals("libx264", RecordingPlan.pickEncoder(RecordingPlan.Codec.H264, Set.of("libx264")));
    }

    @Test void encodeArgsAreAnArgumentListWithHonestMetadata() {
        String[] why = new String[1];
        RecordingPlan.Output up = RecordingPlan.output(1920, 1080, 3840, 2160, true, why);
        var e = new RecordingPlan.Encode("ffmpeg", up, 60, "hevc_nvenc", 80000, RecordingPlan.Speed.BALANCED, "aac", 192,
                List.of(5000, 5001), List.of("Game audio", "Microphone"), "t", up.label(), "C:\\rec\\a b.mkv");
        List<String> a = RecordingPlan.encodeArgs(e);
        assertTrue(a.contains("tcp://127.0.0.1:5001"));
        assertTrue(a.contains("scale=3840:2160:flags=lanczos"));
        assertTrue(a.contains("comment=Source 1920x1080 scaled to 3840x2160 (upscaled, not native)"));
        assertEquals("C:\\rec\\a b.mkv", a.get(a.size() - 1), "a path with spaces stays one argument");
        assertTrue(a.containsAll(List.of("-map", "1:a", "2:a", "-metadata:s:a:1", "title=Microphone")));
        assertEquals("1920x1080", a.get(a.indexOf("-s") + 1), "the pipe carries the source size");
    }

    @Test void parsesEncodersAndDevices() {
        String enc = " V....D = Video\n ------\n V....D libx264              libx264 H.264 / AVC\n V....D h264_nvenc           NVIDIA NVENC H.264 encoder\n A....D aac                  AAC\n";
        assertEquals(Set.of("libx264", "h264_nvenc", "aac"), Ffmpeg.parseEncoders(enc));
        String dev = "[in#0 @ 1] \"USB Video\" (video)\n[in#0 @ 1] \"Microphone (fifine Microphone)\" (audio)\n[in#0 @ 1]   Alternative name \"@device_cm_x\"\n[in#0 @ 1] \"Chat Mix (Elgato Virtual Audio)\" (audio)\n";
        assertEquals(List.of("Microphone (fifine Microphone)", "Chat Mix (Elgato Virtual Audio)"), Ffmpeg.parseDshowAudio(dev));
        assertFalse(Ffmpeg.safeDeviceName("x\" -i evil"));
        assertNull(Ffmpeg.validate("ffmpeg.exe"), "relative paths are refused");
        assertNull(Ffmpeg.validate("C:\\Windows\\System32\\cmd.exe"), "only ffmpeg itself");
    }

    @Test void pacerRepeatsAndDropsForConstantFrameRate() {
        RecordingClock.Pacer p = new RecordingClock.Pacer(60);
        assertEquals(0, new RecordingClock.Pacer(60).fill(1_000_000_000), "nothing to repeat yet: the first picture fills the start");
        long f = 16_666_667; // one 60 fps frame, rounded up
        assertTrue(p.wantCapture(0));
        assertFalse(p.wantCapture(f / 2), "one picture per output frame");
        assertTrue(p.wantCapture(f));
        long[] rep = new long[1];
        assertEquals(1, p.place(0, rep));
        assertEquals(1, p.place(f, rep));
        assertEquals(0, rep[0]);
        assertEquals(1, p.place(4 * f, rep), "two frames missed");
        assertEquals(2, rep[0], "filled by repeating the previous picture");
        assertEquals(0, p.place(3 * f, rep), "late picture dropped");
        assertEquals(1, p.dropped);
        assertEquals(1, p.fill(6 * f), "no picture for a while: the previous one again");
        assertEquals(0, p.fill(5 * f));
        assertEquals(0, p.place(5 * f, rep), "its place is taken");
        assertEquals(4, p.tail(10 * f), "the video lasts as long as the clock");
        assertEquals(10, p.written);
    }

    @Test void clockFreezesWhilePaused() {
        long[] now = {0};
        RecordingClock c = new RecordingClock(() -> now[0]);
        now[0] = 1_000;
        c.pause();
        now[0] = 5_000;
        assertEquals(1_000, c.nanos());
        c.resume();
        now[0] = 6_000;
        assertEquals(2_000, c.nanos());
    }

    @Test void convertsBottomUpRgbaToTopDownBt709() throws Exception {
        int w = 4, h = 4;
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean topRowInImage = y == h - 1; // GL stores the bottom row first
            b.put((byte) (topRowInImage ? 255 : 0)).put((byte) (topRowInImage ? 255 : 0)).put((byte) (topRowInImage ? 255 : 0)).put((byte) 255);
        }
        b.flip();
        try (YuvConverter c = new YuvConverter(w, h, 2)) {
            byte[] out = c.convert(b, w, h, List.of());
            assertEquals(235, out[0] & 0xFF, "white is Y=235 and lands on the top row");
            assertEquals(16, out[w * 3] & 0xFF, "black is Y=16");
            assertEquals(128, out[w * h] & 0xFF, "grey has no colour");
            byte[] masked = c.convert(b, w, h, List.of(new YuvConverter.Mask(0, 0, 2, 2)));
            assertEquals(16, masked[0] & 0xFF, "masked area is black");
            assertEquals(235, masked[2] & 0xFF);
            byte[] scaled = c.convert(ByteBuffer.allocateDirect(8 * 8 * 4), 8, 8, List.of()); // resized source still fills the fixed output
            assertEquals(w * h * 3 / 2, scaled.length);
        }
    }

    @Test void aCallOrALostConnectionStopsARecordingWithoutValidConsent() {
        assertNull(ConsentState.stopReason(-1, false, false), "gameplay without a call needs nobody, online or not");
        assertNotNull(ConsentState.stopReason(-1, true, true), "started before the call: nobody was asked");
        assertNull(ConsentState.stopReason(7, true, true), "call recording with consent");
        assertNotNull(ConsentState.stopReason(7, true, false), "offline we can't hear a withdrawal");
    }

    @Test void autoDeleteOnlyTouchesOldFilesWeNamed(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var old = java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 40L * 86_400_000);
        for (String n : List.of("CraftPhone_2026-01-02_03-04-05.mp4", "PhoneOS_2026-01-02_03-04-05.mp4", "Holiday.mp4", "PhoneOS best moments.mkv", "wedding.mkv")) {
            java.nio.file.Files.writeString(dir.resolve(n), "x");
            java.nio.file.Files.setLastModifiedTime(dir.resolve(n), old);
        }
        java.nio.file.Files.writeString(dir.resolve("CraftPhone_2026-12-20_03-04-05.mp4"), "new");
        assertEquals(2, RecordingLibrary.cleanup(dir, 30), "named by us, before and after the new name");
        assertFalse(java.nio.file.Files.exists(dir.resolve("CraftPhone_2026-01-02_03-04-05.mp4")));
        try (var s = java.nio.file.Files.list(dir)) { assertEquals(4, s.count(), "the user's own and renamed videos stay"); }
    }

    @Test void consentNeedsEveryoneAndDeclineOrWithdrawStops() {
        ConsentState a = new ConsentState(7, 1);
        a.apply("request", 1, Set.of(1L, 2L, 3L));
        assertTrue(a.iAmRequester());
        assertFalse(a.everyoneAgreed());
        a.apply("consent", 2, null);
        assertFalse(a.everyoneAgreed(), "one of two");
        a.apply("consent", 3, null);
        assertTrue(a.everyoneAgreed());
        a.apply("started", 1, null);
        assertTrue(a.recording());
        assertTrue(a.apply("withdrawn", 3, null), "withdrawing stops a running recording");
        assertFalse(a.recording());

        ConsentState b = new ConsentState(7, 2);
        b.apply("request", 1, Set.of(1L, 2L));
        assertTrue(b.askMe(), "the other participant is asked");
        assertTrue(b.apply("decline", 2, null));
        assertEquals(ConsentState.Phase.DECLINED, b.phase());
        assertFalse(b.everyoneAgreed(), "a decline blocks");
    }

    @Test void messageTextIsHiddenOnlyWhileThePrivacyOptionIsOn() {
        try {
            assertEquals("hello", RecordingRegions.message("hello"));
            RecordingRegions.setHideMessages(true);
            assertEquals("(hidden while recording)", RecordingRegions.message("hello"));
        } finally { RecordingRegions.setHideMessages(false); }
    }

    @Test void gameSlowsDownOnlyWhilePicturesAreLost() {
        assertEquals(66, RecordingPlan.gameFps(66, 15, 60));
        assertEquals(49, RecordingPlan.gameFps(66, 16, 60));
        int limit = 66;
        for (int i = 0; i < 10; i++) limit = RecordingPlan.gameFps(limit, 60, 60);
        assertEquals(30, limit, "still playable");
        assertEquals(30, RecordingPlan.gameFps(30, 1, 60), "a few pictures are still lost: no faster");
        for (int i = 0; i < 10; i++) limit = RecordingPlan.gameFps(limit, 0, 60);
        assertEquals(66, limit, "one bad moment doesn't slow down the rest of the recording");
    }
}
