package dev.craftphone.record;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The real pipeline with the installed FFmpeg and synthetic frames (no Minecraft): writer, constant frame rate,
 * audio over loopback TCP, pause, MP4 remux, A/V sync, and a killed encoder. Skipped when FFmpeg isn't installed.
 */
class RecorderPipelineTest {
    static Path ff, probe;
    static final int W = 320, H = 240;
    @TempDir Path dir;

    @BeforeAll static void findFfmpeg() {
        ff = Ffmpeg.locate(null);
        Assumptions.assumeTrue(ff != null, "FFmpeg not installed");
        probe = Ffmpeg.ffprobe(ff);
    }

    private Recorder start(String name, boolean mp4, List<Recorder.Track> tracks) throws Exception {
        Recorder r = launch(name, mp4, tracks);
        while (r.clockNanos() < 1_000_000) Thread.sleep(1); // FFmpeg starts in the background
        return r;
    }

    private Recorder launch(String name, boolean mp4, List<Recorder.Track> tracks) throws Exception {
        String[] why = new String[1];
        RecordingPlan.Output out = RecordingPlan.output(W, H, 0, 0, false, why);
        return Recorder.start(new Recorder.Session(ff.toString(), out, 30, "libx264", 2000, RecordingPlan.Speed.FAST, "aac", 128,
                tracks, dir, name, mp4, "FULL", -1, 0, "test " + out.label()));
    }

    /** Feeds frames like the render thread: a white picture for the first 100 ms of every second, dark otherwise. */
    private static Thread feed(Recorder r, AtomicBoolean run) {
        ByteBuffer white = solid(255), dark = solid(20);
        Thread t = new Thread(() -> {
            while (run.get()) {
                if (r.wantFrame()) {
                    long ns = r.clockNanos();
                    boolean flash = (ns / 1_000_000) % 1000 < 100;
                    r.submit(new Recorder.Frame(flash ? white : dark, W, H, ns, List.of(), () -> { }));
                }
                try { Thread.sleep(2); } catch (InterruptedException e) { return; }
            }
        });
        t.start();
        return t;
    }

    private static ByteBuffer solid(int v) {
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        for (int i = 0; i < W * H; i++) b.put((byte) v).put((byte) v).put((byte) v).put((byte) 255);
        return b.flip();
    }

    private static Path finish(Recorder r) throws Exception {
        r.stop(null);
        Path early = null;
        for (int i = 0; i < 15_000 && r.isActive(); i++) {
            if (early == null) early = r.result();
            Thread.sleep(2);
        }
        assertFalse(r.isActive(), "finished");
        if (early != null) assertEquals(r.result(), early, "a file that is still going to be replaced is not a result");
        return r.result();
    }

    @Test void recordsConstantRateMp4WithSyncedTone() throws Exception {
        Recorder r = start("sync", true, List.of(new Recorder.Track("Test tone", List.of(new AudioSources.BeepSource(100)))));
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run);
        Thread.sleep(4200);
        Path p = finish(r);
        run.set(false);
        t.join();
        System.out.println("[pipeline] ffmpeg log: " + r.lastLog() + " stats " + r.stats() + " probe " + MediaProbe.streams(probe, p).replace("\n", " / "));
        assertNull(r.error(), r.error());
        assertTrue(p.toString().endsWith(".mp4"));
        assertFalse(Files.exists(dir.resolve("sync.mkv")), "MKV removed after a good remux");
        assertFalse(Files.exists(dir.resolve("sync.mkv" + Recorder.MARKER)));
        String info = MediaProbe.streams(probe, p);
        System.out.println("[pipeline] " + info.replace('\n', ' '));
        assertTrue(info.contains("width=320") && info.contains("r_frame_rate=30/1") && info.contains("codec_name=aac"), info);
        double d = MediaProbe.duration(probe, p);
        assertEquals(4.2, d, 0.25);
        List<Double> off = MediaProbe.offsetsMs(MediaProbe.flashOnsets(ff, p), MediaProbe.soundOnsets(ff, p));
        System.out.println("[pipeline] A/V offsets (ms, + = sound later): " + off);
        assertTrue(off.size() >= 3, "flashes and beeps found: " + off);
        for (double o : off) assertTrue(Math.abs(o) <= 45, "in sync within ~1 frame: " + off);
    }

    /** Game sound as Windows delivers it: 10 ms packets, each handed over when it has been played. */
    @Test void gameSoundIsInTheFileWhenItWasPlayed() throws Exception {
        LoopbackSource game = new LoopbackSource(() -> true);
        Recorder r = start("game", true, List.of(new Recorder.Track("Game", List.of(game))));
        long zero = System.nanoTime() - r.clockNanos();
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run), windows = new Thread(() -> {
            short[] packet = new short[960];
            for (long at = 0; run.get(); at += 480) {
                for (int i = 0; i < 480; i++)
                    packet[2 * i] = packet[2 * i + 1] = (at + i) % 48000 < 4800 ? (short) (Math.sin(2 * Math.PI * (at + i) / 48) * 16000) : 0;
                long start = zero + at * 1_000_000_000L / 48000, wait = start + 10_200_000 - System.nanoTime();
                if (wait > 0) java.util.concurrent.locks.LockSupport.parkNanos(wait);
                game.write(packet, 480, start);
            }
        });
        windows.start();
        Thread.sleep(4200);
        Path p = finish(r);
        run.set(false);
        t.join();
        windows.join();
        List<Double> onsets = MediaProbe.soundOnsets(ff, p);
        System.out.println("[pipeline] game sound of every full second, in the file at: " + onsets);
        assertTrue(onsets.size() >= 3, "beeps found: " + onsets);
        for (double o : onsets) if (o > 0.5) assertEquals(0, (o - Math.round(o)) * 1000, 8, "ms off: " + onsets);
    }

    /** The game stands still for a moment: the gap is filled while it lasts, so that new pictures don't have to wait for it afterwards. */
    @Test void gapIsFilledWhileTheGameStandsStill() throws Exception {
        Recorder r = start("hitch", true, List.of());
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run);
        Thread.sleep(1500);
        run.set(false);
        t.join();
        Thread.sleep(1500);
        long behind = r.clockNanos() * 30 / 1_000_000_000L - r.stats().framesWritten();
        assertTrue(behind <= 12, "pictures owed after 1.5 s without a new one: " + behind);
        run.set(true);
        t = feed(r, run);
        Thread.sleep(1000);
        long clock = r.clockNanos();
        Path p = finish(r);
        run.set(false);
        t.join();
        assertEquals(clock / 1e9, MediaProbe.duration(probe, p), 0.15, "still as long as the clock");
        assertTrue(r.stats().duplicated() < 60, "only the gap is repeated: " + r.stats());
    }

    @Test void ffmpegThatCannotStartIsReported() throws Exception {
        RecordingPlan.Output out = RecordingPlan.output(W, H, 0, 0, false, new String[1]);
        Recorder r = Recorder.start(new Recorder.Session(dir.resolve("no-ffmpeg.exe").toString(), out, 30, "libx264", 2000, RecordingPlan.Speed.FAST, "aac", 128,
                List.of(), dir, "none", true, "FULL", -1, 0, "test"));
        for (int i = 0; i < 1000 && r.isActive(); i++) Thread.sleep(5);
        AtomicBoolean told = new AtomicBoolean();
        r.onFinish(x -> told.set(true));
        assertTrue(told.get(), "told even when it failed before anybody asked");
        assertTrue(r.error().startsWith("Could not start FFmpeg"), r.error());
        assertNull(r.result());
        assertFalse(Files.exists(dir.resolve("none.mkv" + Recorder.MARKER)), "nothing to recover");
    }

    @Test void stoppedBeforeFfmpegRunsIsStillAFile() throws Exception {
        Path p = finish(launch("short", true, List.of(new Recorder.Track("Test tone", List.of(new AudioSources.BeepSource(100))))));
        assertTrue(MediaProbe.streams(probe, p).contains("width=320"), "one black picture");
    }

    /** Stopped (or a consent withdrawn) while FFmpeg was starting: whatever is heard then must not get into the file. */
    @Test void stoppedBeforeFfmpegRunsIsSilent() throws Exception {
        Path p = finish(launch("silent", false, List.of(new Recorder.Track("Mic", List.of(new Mic())))));
        assertTrue(MediaProbe.volume(ff, p, 0)[1] < -80, "loudest sound in dB: " + MediaProbe.volume(ff, p, 0)[1]);
    }

    /** What a source heard while the others were still starting would shift its track for the whole recording. */
    @Test void soundFromBeforeTheStartIsDropped() throws Exception {
        Mic mic = new Mic();
        finish(start("early", false, List.of(new Recorder.Track("Mic", List.of(mic)))));
        assertTrue(mic.flushed, "emptied before the clock starts");
    }

    /** Always loud. */
    private static final class Mic implements AudioSources.Source {
        volatile boolean flushed;
        @Override public String name() { return "Mic"; }
        @Override public void start() { }
        @Override public int read(short[] dst, int frames) { java.util.Arrays.fill(dst, 0, frames * 2, (short) 16000); return frames; }
        @Override public void flush() { flushed = true; }
        @Override public float level() { return 1; }
        @Override public String error() { return null; }
        @Override public void close() { }
    }

    /** At a few pictures a second the graphics card hands them over late: they still belong in the video. */
    @Test void latePicturesOfASlowGameAreRecorded() throws Exception {
        Recorder r = start("slow", false, List.of());
        ByteBuffer picture = solid(255);
        for (int i = 0; i < 15; i++) {
            long taken = r.clockNanos();
            Thread.sleep(400);
            r.submit(new Recorder.Frame(picture, W, H, taken, List.of(), () -> { }));
        }
        finish(r);
        assertTrue(r.stats().dropped() <= 3, "pictures lost of 15: " + r.stats());
    }

    /** An encoder that hangs without exiting (seen with NVENC at 4K): the player hears of it and keeps the part before. */
    @Test void frozenEncoderEndsTheRecordingAndSaysSo() throws Exception {
        Recorder r = start("frozen", true, List.of(new Recorder.Track("Test tone", List.of(new AudioSources.BeepSource(100)))));
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run);
        Thread.sleep(3000);
        freeze(r.ffmpegPid());
        long at = System.nanoTime();
        while (r.isActive() && System.nanoTime() - at < 30_000_000_000L) Thread.sleep(50);
        run.set(false);
        t.join();
        assertEquals(Recorder.State.FAILED, r.state());
        assertTrue(r.error().startsWith("The encoder stopped responding"), r.error());
        assertTrue(ProcessHandle.of(r.ffmpegPid()).filter(ProcessHandle::isAlive).isEmpty(), "the frozen encoder is gone");
        assertTrue(MediaProbe.streams(probe, r.result()).contains("width=320"), "the part before can be played");
    }

    @Test void frozenEncoderDoesNotHoldUpStopping() throws Exception {
        Recorder r = start("frozen2", true, List.of());
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run);
        Thread.sleep(3000);
        freeze(r.ffmpegPid());
        long at = System.nanoTime();
        Path p = finish(r);
        run.set(false);
        t.join();
        assertTrue(System.nanoTime() - at < 25_000_000_000L, "stopping took " + (System.nanoTime() - at) / 1_000_000 + " ms");
        assertTrue(r.error().startsWith("The encoder stopped responding"), r.error());
        assertTrue(MediaProbe.streams(probe, p).contains("width=320"), "the part before can be played");
    }

    /** The process stays, but none of its threads runs any more. */
    private static void freeze(long pid) {
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"), "uses a Windows call");
        var process = com.sun.jna.Function.getFunction("kernel32", "OpenProcess").invokePointer(new Object[]{0x0800, 0, (int) pid}); // PROCESS_SUSPEND_RESUME
        assertEquals(0, com.sun.jna.Function.getFunction("ntdll", "NtSuspendProcess").invokeInt(new Object[]{process}));
        com.sun.jna.Function.getFunction("kernel32", "CloseHandle").invokeInt(new Object[]{process});
    }

    @Test void pauseLeavesNoGap() throws Exception {
        Recorder r = start("pause", true, List.of(new Recorder.Track("Test tone", List.of(new AudioSources.BeepSource(100)))));
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(r, run);
        Thread.sleep(1500);
        r.pause();
        Thread.sleep(1500);
        r.resume();
        Thread.sleep(1500);
        Path p = finish(r);
        run.set(false);
        t.join();
        double d = MediaProbe.duration(probe, p);
        System.out.println("[pipeline] paused 1.5 s inside 4.5 s: duration " + d);
        assertEquals(3.0, d, 0.25, "1.5 s + 1.5 s, the pause is not in the file");
        assertTrue(MediaProbe.decodeFrames(ff, p) >= 85);
    }

    @Test void killedEncoderLeavesPlayableMkvAndRecovers() throws Exception {
        Recorder first = start("earlier", false, List.of());
        AtomicBoolean run = new AtomicBoolean(true);
        Thread t = feed(first, run);
        Thread.sleep(1200);
        Path earlier = finish(first);
        run.set(false);
        t.join();
        byte[] before = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(earlier));

        Recorder r = start("crash", false, List.of());
        run.set(true);
        t = feed(r, run);
        Thread.sleep(3000);
        ProcessHandle.of(r.ffmpegPid()).ifPresent(ProcessHandle::destroyForcibly); // as if FFmpeg crashed
        for (int i = 0; i < 100 && r.isActive(); i++) Thread.sleep(50);
        run.set(false);
        t.join();
        assertEquals(Recorder.State.FAILED, r.state());
        Path mkv = dir.resolve("crash.mkv");
        assertTrue(Files.exists(dir.resolve("crash.mkv" + Recorder.MARKER)), "marker left for recovery");
        long frames = MediaProbe.decodeFrames(ff, mkv);
        System.out.println("[pipeline] killed after ~3 s: MKV decodes " + frames + " frames");
        assertTrue(frames >= 30, "the MKV written before the kill is decodable: " + frames);

        assertEquals(1, RecordingLibrary.recover(dir, ff));
        Path rec = dir.resolve("crash" + RecordingLibrary.RECOVERED + ".mkv");
        assertTrue(Files.exists(rec));
        assertTrue(MediaProbe.decodeFrames(ff, rec) >= 30);
        assertTrue(RecordingLibrary.list(dir).stream().anyMatch(i -> i.recovered() && i.path().equals(rec)), "listed as recovered");
        assertArrayEquals(before, MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(earlier)), "earlier recording untouched");
    }
}
