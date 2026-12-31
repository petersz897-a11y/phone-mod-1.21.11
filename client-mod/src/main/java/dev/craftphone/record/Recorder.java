package dev.craftphone.record;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * One recording. Threads:
 * <ul>
 *   <li>render thread: only {@link #wantFrame()} and {@link #submit} (never blocks; a full queue drops the frame and counts it);</li>
 *   <li>start: launches FFmpeg, which can take Windows seconds; the clock runs from then on;</li>
 *   <li>writer: converts pictures to I420, repeats/drops for a constant frame rate, writes to FFmpeg's stdin;</li>
 *   <li>audio: pulls exactly the clock's due samples from each track's sources, writes PCM to FFmpeg over loopback TCP;</li>
 *   <li>monitor: file size, free space, FFmpeg health, CPU/GPU load, once a second.</li>
 * </ul>
 * FFmpeg writes Matroska (playable up to the last cluster after a crash); MP4 is made from it on stop.
 * MC-free, so the whole pipeline also runs in plain unit tests with synthetic frames.
 */
public final class Recorder {
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    public static final int QUEUE = 4; // frames in flight; also the number of GPU readback buffers
    private static final long ENCODER_START_NANOS = 3_000_000_000L; // pictures lost until then say nothing about the load
    private static final long LATE_NANOS = 250_000_000L; // the graphics card hands a picture over 1 to 3 frames later: an older one is not expected any more
    private static final long STALLED_NANOS = 15_000_000_000L; // FFmpeg writes twice a second; the start at 4K takes up to 3 s
    public static final String MARKER = ".recording"; // next to an MKV that is still being written; left behind by a crash

    public enum State { RECORDING, PAUSED, STOPPING, DONE, FAILED }

    /** One captured picture. data == null means a black frame. release() returns the GPU buffer. */
    public record Frame(ByteBuffer data, int w, int h, long t, List<YuvConverter.Mask> masks, Runnable release) {}

    public record Track(String name, List<AudioSources.Source> sources) {}

    /** Everything decided before starting (see RecordingStudio). */
    public record Session(String ffmpeg, RecordingPlan.Output out, int fps, String encoder, int bitrateKbps, RecordingPlan.Speed speed,
                          String audioCodec, int audioKbps, List<Track> tracks, Path folder, String baseName, boolean mp4,
                          String mode, long callId, long minFreeBytes, String description) {}

    public record Stats(State state, long durationMs, long fileBytes, long framesCaptured, long framesWritten, long duplicated,
                        long dropped, double captureFps, double bitrateKbps, double gameCpu, double ffmpegCpu,
                        String gpu, long freeBytes, String warning) {}

    private static volatile Recorder current;

    private final Session s;
    private final RecordingClock clock = new RecordingClock(System::nanoTime);
    private final RecordingClock.Pacer pacer;
    private final BlockingQueue<Frame> queue = new ArrayBlockingQueue<>(QUEUE);
    private final Path mkv, marker;
    private volatile Process ffmpeg; // null until Windows has started it
    private final List<ServerSocket> servers = new ArrayList<>();
    private final Deque<String> ffmpegLog = new ArrayDeque<>();
    private final Thread starter;
    private volatile Thread writer, audio;
    private final List<Consumer<Recorder>> onFinish = new ArrayList<>();
    private volatile State state = State.RECORDING;
    private volatile boolean ready, stopVideo, stopAudio, writerDone, stalled;
    private boolean finished; // guarded by onFinish
    private volatile long audioFrames;
    private volatile long endNanos = -1;
    private volatile long captured, dropQueue, fileBytes, freeBytes = Long.MAX_VALUE;
    private volatile double captureFps, gameCpu, ffmpegCpu;
    private volatile String gpu = "", warning, error, stopReason;
    private volatile Path result;
    private volatile int gameFps = Integer.MAX_VALUE;
    private long lastCaptured, lastCpuNanos, lastFfmpegCpu, lastSample, lastLost;

    private Recorder(Session s) throws IOException {
        this.s = s;
        clock.pause(); // until FFmpeg runs
        this.pacer = new RecordingClock.Pacer(s.fps());
        if (RecordingPlan.hardware(s.encoder())) gameFps = RecordingPlan.GAME_FPS;
        Files.createDirectories(s.folder());
        this.mkv = s.folder().resolve(s.baseName() + ".mkv");
        this.marker = s.folder().resolve(s.baseName() + ".mkv" + MARKER);
        Files.writeString(marker, s.description() + "\n", StandardCharsets.UTF_8);
        List<Integer> ports = new ArrayList<>();
        List<String> command;
        try {
            for (int i = 0; i < s.tracks().size(); i++) {
                ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                ss.setSoTimeout(15_000);
                servers.add(ss);
                ports.add(ss.getLocalPort());
            }
            var enc = new RecordingPlan.Encode(s.ffmpeg(), s.out(), s.fps(), s.encoder(), s.bitrateKbps(), s.speed(), s.audioCodec(), s.audioKbps(),
                    ports, s.tracks().stream().map(Track::name).toList(), "PhoneOS recording " + s.baseName(), s.description(), mkv.toString());
            command = RecordingPlan.encodeArgs(enc);
        } catch (IOException e) {
            closeServers();
            Files.deleteIfExists(marker);
            throw e;
        }
        starter = daemon(() -> launch(command), "PhoneOS-RecStart");
    }

    /** Not on the render thread: from the running game, Windows took up to 3.3 s to start FFmpeg (reports/recording-stall.md). */
    private void launch(List<String> command) {
        try {
            ffmpeg = new ProcessBuilder(command).start();
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(marker); } catch (IOException ignored) { }
            fail("Could not start FFmpeg: " + e.getMessage());
            return;
        }
        daemon(this::drainStderr, "PhoneOS-RecFfmpegLog");
        for (Track t : s.tracks()) for (AudioSources.Source src : t.sources()) {
            try { src.start(); } catch (IOException | RuntimeException e) { warning = src.name() + " could not start: " + e.getMessage(); }
        }
        synchronized (this) {
            ready = true;
            if (state == State.RECORDING) startClock();
        }
        writer = daemon(this::writeVideo, "PhoneOS-RecWriter");
        audio = daemon(this::writeAudio, "PhoneOS-RecAudio");
        daemon(this::watch, "PhoneOS-RecMonitor");
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** Starts a recording; only one at a time. */
    public static synchronized Recorder start(Session s) throws IOException {
        Recorder r = current;
        if (r != null && r.isActive()) throw new IllegalStateException("A recording is already running");
        long free = Files.getFileStore(Files.createDirectories(s.folder())).getUsableSpace();
        if (free < s.minFreeBytes()) throw new IOException("Not enough free space: " + (free >> 20) + " MB left in " + s.folder());
        current = new Recorder(s);
        LOG.info("[PhoneOS] Recording started: {} ({}x{} -> {}x{} @{} {}), {}", current.mkv.getFileName(), s.out().srcW(), s.out().srcH(),
                s.out().outW(), s.out().outH(), s.fps(), s.encoder(), s.out().label());
        return current;
    }

    /** The running (or last) recording, or null. */
    public static Recorder current() { return current; }

    /** The running or paused recording, or null. */
    public static Recorder active() { Recorder r = current; return r != null && r.isActive() ? r : null; }

    public boolean isActive() { return state == State.RECORDING || state == State.PAUSED || state == State.STOPPING; }
    public State state() { return state; }
    public Session session() { return s; }
    public Path result() { return result; }
    public Path mkv() { return mkv; }
    /** What the game should not draw faster than, so that the encoder gets its turn on the graphics card. */
    public int gameFps() { return gameFps; }
    public String error() { return error; }
    public long clockNanos() { return clock.nanos(); }
    public long ffmpegPid() { return ffmpeg.pid(); }
    public void onFinish(Consumer<Recorder> c) {
        synchronized (onFinish) { if (!finished) { onFinish.add(c); return; } }
        c.accept(this);
    }

    // ---- render thread ----

    /** True when a picture should be taken now (at most one per output frame, never while starting, paused or stopping). */
    public boolean wantFrame() { return ready && state == State.RECORDING && pacer.wantCapture(clock.nanos()); }

    /** Hands a picture to the writer. Never blocks: when the writer is behind, the frame is dropped (and counted). */
    public void submit(Frame f) {
        if (writerDone || state != State.RECORDING && state != State.STOPPING || !queue.offer(f)) {
            dropQueue++;
            f.release().run();
            return;
        }
        captured++;
        if (writerDone) drainQueue(); // the writer finished meanwhile: nobody else will return this buffer
    }

    private void drainQueue() { for (Frame f; (f = queue.poll()) != null; ) f.release().run(); }

    /** Render thread: a picture was due but every readback buffer was still busy. */
    public void dropCapture() { dropQueue++; }

    // ---- controls ----

    public synchronized void pause() {
        if (state != State.RECORDING) return;
        clock.pause();
        state = State.PAUSED;
    }

    public synchronized void resume() {
        if (state != State.PAUSED) return;
        if (ready) startClock();
        state = State.RECORDING;
    }

    private void startClock() {
        for (Track t : s.tracks()) for (AudioSources.Source src : t.sources()) src.flush(); // nothing from the pause, or from before the start, leaks in
        clock.resume();
    }

    /** Why it stopped by itself (consent, a call, disk space), or null when the user stopped it. */
    public String stopReason() { return stopReason; }

    /** Stops in the background; listeners get the finished recording. */
    public synchronized void stop(String reason) {
        if (state == State.STOPPING || state == State.DONE || state == State.FAILED) return;
        clock.pause();
        endNanos = Math.max(clock.nanos(), 1_000_000_000L / s.fps()); // at least one picture, or FFmpeg makes no file
        state = State.STOPPING;
        stopReason = reason;
        daemon(this::finish, "PhoneOS-RecStop");
    }

    // ---- writer ----

    private void writeVideo() {
        int threads = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 4));
        long[] repeat = new long[1];
        boolean any = false;
        try (YuvConverter conv = new YuvConverter(s.out().srcW(), s.out().srcH(), threads); OutputStream out = ffmpeg.getOutputStream()) {
            byte[] frame = conv.black();
            long late = LATE_NANOS;
            while (true) {
                Frame f = queue.poll(20, TimeUnit.MILLISECONDS);
                if (f == null) {
                    if (stopVideo) break;
                    // The game stands still: fill the gap now. Afterwards it would take NVENC as long again at 4K, and cost the new pictures.
                    for (long i = pacer.fill(clock.nanos() - late); i > 0; i--) out.write(frame);
                    continue;
                }
                late = Math.max(LATE_NANOS, 2 * (clock.nanos() - f.t())); // at a few FPS they all come later than that
                if (endNanos >= 0 && f.t() > endNanos) { f.release().run(); continue; }
                int n;
                try {
                    n = pacer.place(f.t(), repeat);
                    if (n == 0) continue;
                    for (long i = 0; i < repeat[0] && any; i++) out.write(frame);
                    frame = f.data() == null ? conv.black() : conv.convert(f.data(), f.w(), f.h(), scaleMasks(f, conv));
                } finally {
                    f.release().run(); // the GPU buffer goes back as soon as it is converted, before the (slow) pipe write
                }
                for (int i = 0; i < n; i++) out.write(frame);
                any = true;
            }
            long owed = pacer.tail(endNanos);
            for (long i = 0; i < owed; i++) out.write(frame);
        } catch (Exception e) {
            if (state != State.FAILED) fail(ffmpegGone() ? "FFmpeg stopped unexpectedly; the part recorded so far was kept" : "Video writer: " + e.getMessage());
        } finally {
            writerDone = true;
            drainQueue();
        }
    }

    private List<YuvConverter.Mask> scaleMasks(Frame f, YuvConverter conv) {
        if (f.masks().isEmpty() || (f.w() == s.out().srcW() && f.h() == s.out().srcH())) return f.masks();
        double kx = s.out().srcW() / (double) f.w(), ky = s.out().srcH() / (double) f.h();
        return f.masks().stream().map(m -> new YuvConverter.Mask((int) (m.x() * kx), (int) (m.y() * ky), (int) Math.ceil(m.w() * kx), (int) Math.ceil(m.h() * ky))).toList();
    }

    // ---- audio ----

    private void writeAudio() {
        if (s.tracks().isEmpty()) return;
        List<Socket> sockets = new ArrayList<>();
        try {
            for (ServerSocket ss : servers) { Socket so = ss.accept(); so.setSendBufferSize(1 << 20); sockets.add(so); }
            List<OutputStream> outs = new ArrayList<>();
            for (Socket so : sockets) outs.add(so.getOutputStream());
            int max = AudioSources.RATE / 10;
            short[] scratch = new short[max * 2], pcm = new short[max * 2];
            int[] acc = new int[max * 2];
            byte[] bytes = new byte[max * 4];
            long written = 0, behind = LoopbackSource.LAG_MS * 1_000_000L; // game sound arrives this late: written later, it is in its place
            while (true) {
                boolean ending = endNanos >= 0;
                if (ending && behind > 0) { Thread.sleep(LoopbackSource.LAG_MS); behind = 0; } // the last sounds are still arriving
                long until = ending ? endNanos : clock.nanos() - behind;
                long due = until * AudioSources.RATE / 1_000_000_000L;
                int n = (int) Math.min(max, due - written);
                if (n <= 0) {
                    if (ending) break;
                    Thread.sleep(10);
                    continue;
                }
                boolean silent = ending && endNanos > clock.nanos(); // stopped before the clock ran: what was heard since is not part of it
                for (int t = 0; t < outs.size(); t++) {
                    AudioSources.mix(silent ? List.of() : s.tracks().get(t).sources(), scratch, acc, pcm, n);
                    for (int i = 0; i < n * 2; i++) { bytes[2 * i] = (byte) pcm[i]; bytes[2 * i + 1] = (byte) (pcm[i] >> 8); }
                    outs.get(t).write(bytes, 0, n * 4);
                }
                written += n;
                audioFrames = written;
            }
        } catch (Exception e) {
            if (state != State.FAILED && !stopAudio) fail(ffmpegGone() ? "FFmpeg stopped unexpectedly; the part recorded so far was kept" : "Audio writer: " + e.getMessage());
        } finally {
            for (Socket so : sockets) try { so.close(); } catch (IOException ignored) { }
            closeServers();
        }
    }

    private boolean ffmpegGone() {
        try { return ffmpeg.waitFor(500, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    }

    private void closeServers() { for (ServerSocket ss : servers) try { ss.close(); } catch (IOException ignored) { } }

    // ---- monitor ----

    private void watch() {
        var os = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        Path smi = NvidiaSmi.find();
        int tick = 0;
        long grownAt = System.nanoTime(), grownTo = 0;
        while (isActive()) {
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            try {
                if (Files.exists(mkv)) fileBytes = Files.size(mkv);
                freeBytes = Files.getFileStore(s.folder()).getUsableSpace();
            } catch (IOException ignored) { }
            long now = System.nanoTime();
            if (fileBytes != grownTo || state == State.PAUSED || !ffmpeg.isAlive()) { grownTo = fileBytes; grownAt = now; }
            else if (now - grownAt > STALLED_NANOS) { stalled(); return; }
            long lost = pacer.dropped + dropQueue;
            if (gameFps != Integer.MAX_VALUE && state == State.RECORDING && clock.nanos() > ENCODER_START_NANOS) gameFps = RecordingPlan.gameFps(gameFps, lost - lastLost, s.fps());
            lastLost = lost;
            if (lastSample != 0) {
                double secs = (now - lastSample) / 1e9;
                captureFps = (captured - lastCaptured) / secs;
                long fcpu = ffmpeg.info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(0L);
                ffmpegCpu = (fcpu - lastFfmpegCpu) / 1e9 / secs * 100 / Runtime.getRuntime().availableProcessors();
                lastFfmpegCpu = fcpu;
            }
            lastSample = now;
            lastCaptured = captured;
            gameCpu = Math.max(0, os.getProcessCpuLoad() * 100);
            if (smi != null && tick++ % 2 == 0) gpu = NvidiaSmi.query(smi);
            if (state == State.RECORDING || state == State.PAUSED) {
                if (!ffmpeg.isAlive()) { fail("FFmpeg stopped unexpectedly (exit " + ffmpeg.exitValue() + "): " + lastLog()); return; }
                if (freeBytes < s.minFreeBytes()) { stop("Stopped safely: less than " + (s.minFreeBytes() >> 30) + " GB free"); }
                else if (freeBytes < s.minFreeBytes() * 3) warning = "Low disk space: " + (freeBytes >> 30) + " GB free";
            }
        }
    }

    /** The encoder hangs but doesn't exit. Killing it frees the writer thread, and everything written so far can be played. */
    private void stalled() {
        stalled = true;
        ffmpeg.destroyForcibly();
        if (state != State.STOPPING) fail(""); // else finish() is waiting for the encoder and goes on now
    }

    private String stalledText() {
        return "The encoder stopped responding. The part before that was kept. If it happens again, choose another encoder in the recording settings.";
    }

    // ---- finishing ----

    private void finish() {
        stopVideo = true;
        join(starter, 0);
        if (ffmpeg == null) return; // it could not start: launch() has told everybody
        join(writer, 20_000);
        join(audio, 20_000);
        stopAudio = true;
        closeSources();
        try {
            if (!ffmpeg.waitFor(60, TimeUnit.SECONDS)) { ffmpeg.destroyForcibly(); error = "FFmpeg did not finish in time"; }
        } catch (InterruptedException e) { ffmpeg.destroyForcibly(); Thread.currentThread().interrupt(); }
        int exit = ffmpeg.isAlive() ? -1 : ffmpeg.exitValue();
        if (state == State.FAILED) return; // fail() has told everybody
        if (exit != 0) error = stalled ? stalledText() : "FFmpeg exited with " + exit + ": " + lastLog();
        Path file = mkv; // result() names it once it is final: the MKV disappears after a conversion
        if (exit == 0 && s.mp4()) {
            Path mp4 = s.folder().resolve(s.baseName() + ".mp4");
            try {
                Ffmpeg.Result r = Ffmpeg.run(RecordingPlan.remuxArgs(s.ffmpeg(), mkv.toString(), mp4.toString()), 300);
                if (r.ok() && Files.size(mp4) > 0) { Files.delete(mkv); file = mp4; }
                else { error = "MP4 conversion failed; kept the MKV. " + r.out().strip(); Files.deleteIfExists(mp4); }
            } catch (IOException e) { error = "MP4 conversion failed; kept the MKV. " + e.getMessage(); }
        }
        try { Files.deleteIfExists(marker); } catch (IOException ignored) { }
        result = file;
        state = exit == 0 ? State.DONE : State.FAILED;
        LOG.info("[PhoneOS] Recording finished: {} ({} frames, {} repeated, {} dropped, {} audio frames){}", result.getFileName(), pacer.written,
                pacer.duplicated, pacer.dropped + dropQueue, audioFrames, error == null ? "" : " - " + error);
        done();
    }

    private void fail(String why) {
        synchronized (this) {
            if (state == State.FAILED || state == State.DONE) return;
            error = why = stalled ? stalledText() : why; // the killed encoder also breaks the writers' pipes: their message would hide the cause
            state = State.FAILED;
        }
        LOG.error("[PhoneOS] Recording failed: {}", why);
        stopVideo = true;
        stopAudio = true;
        clock.pause();
        if (endNanos < 0) endNanos = clock.nanos();
        closeSources();
        closeServers();
        if (ffmpeg != null && ffmpeg.isAlive()) { try { ffmpeg.getOutputStream().close(); } catch (IOException ignored) { } }
        result = Files.exists(mkv) ? mkv : null; // whatever was written stays playable; the marker lets the library recover it
        done();
    }

    private void done() {
        List<Consumer<Recorder>> l;
        synchronized (onFinish) { finished = true; l = List.copyOf(onFinish); }
        for (Consumer<Recorder> c : l) try { c.accept(this); } catch (RuntimeException e) { LOG.warn("[PhoneOS] recording listener failed", e); }
    }

    private void closeSources() { for (Track t : s.tracks()) for (AudioSources.Source src : t.sources()) src.close(); }

    private static void join(Thread t, long ms) {
        try { t.join(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void drainStderr() {
        try (var in = new java.io.BufferedReader(new java.io.InputStreamReader(ffmpeg.getErrorStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                synchronized (ffmpegLog) { ffmpegLog.addLast(line); if (ffmpegLog.size() > 20) ffmpegLog.removeFirst(); }
            }
        } catch (IOException ignored) { }
    }

    public String lastLog() { synchronized (ffmpegLog) { return ffmpegLog.isEmpty() ? "" : ffmpegLog.peekLast(); } }

    public Stats stats() {
        long ms = clock.nanos() / 1_000_000;
        double kbps = ms > 1000 ? fileBytes * 8.0 / ms : 0;
        return new Stats(state, ms, fileBytes, captured, pacer.written, pacer.duplicated, pacer.dropped + dropQueue, captureFps, kbps,
                gameCpu, ffmpegCpu, gpu, freeBytes, error != null ? error : warning);
    }

    /** GPU and encoder load from nvidia-smi, only if it is installed; queried with an argument list. */
    static final class NvidiaSmi {
        static Path find() {
            String path = System.getenv("PATH");
            if (path == null) return null;
            for (String dir : path.split(java.io.File.pathSeparator)) {
                try {
                    Path p = Path.of(dir.strip()).resolve(System.getProperty("os.name", "").toLowerCase().contains("win") ? "nvidia-smi.exe" : "nvidia-smi");
                    if (Files.isRegularFile(p)) return p;
                } catch (Exception ignored) { }
            }
            return null;
        }

        static String query(Path smi) {
            try {
                Ffmpeg.Result r = Ffmpeg.run(List.of(smi.toString(), "--query-gpu=utilization.gpu,utilization.encoder", "--format=csv,noheader,nounits"), 5);
                String[] p = r.out().strip().split("\\R")[0].split(",");
                return r.ok() && p.length == 2 ? "GPU " + p[0].strip() + "%, encoder " + p[1].strip() + "%" : "";
            } catch (IOException | RuntimeException e) { return ""; }
        }
    }
}
