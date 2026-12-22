package dev.craftphone.record;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Audio for recordings: every source delivers 48 kHz stereo 16-bit PCM into a ring; the track writer pulls exactly
 * as many samples as the recording clock says are due (silence when a source is late), so all tracks share one clock.
 */
public final class AudioSources {
    public static final int RATE = 48_000;

    private AudioSources() {}

    /** A live source. read() never blocks. */
    public interface Source extends AutoCloseable {
        String name();
        void start() throws IOException;
        /** Fills up to {@code frames} stereo frames (interleaved) and returns how many were available. */
        int read(short[] dst, int frames);
        /** Drops everything buffered (after a pause, old audio must not appear). */
        void flush();
        /** Recent loudness 0..1, for meters and "is it silent?" checks. */
        float level();
        String error();
        @Override void close();
    }

    /** Bounded stereo ring: when full, the oldest audio goes (latency stays capped at one second). */
    static final class Ring {
        private final short[] buf = new short[RATE * 2];
        private int read, size; // in samples (2 per frame)
        private float level;

        synchronized void write(short[] src, int samples) {
            double sum = 0;
            for (int i = 0; i < samples; i++) {
                buf[(read + size) % buf.length] = src[i];
                sum += (double) src[i] * src[i];
                if (size < buf.length) size++; else read = (read + 1) % buf.length;
            }
            if (samples > 0) level = level * 0.7f + (float) Math.min(1, Math.sqrt(sum / samples) / 32768 * 4) * 0.3f;
        }

        synchronized int read(short[] dst, int frames) {
            int n = Math.min(frames * 2, size) & ~1;
            for (int i = 0; i < n; i++) dst[i] = buf[(read + i) % buf.length];
            read = (read + n) % buf.length;
            size -= n;
            return n / 2;
        }

        synchronized void clear() { read = 0; size = 0; }
        float level() { return level; }
    }

    /**
     * Audio read from a separate FFmpeg process as raw PCM on its stdout: a DirectShow device chosen by the user
     * (microphone, a loopback or virtual cable carrying game audio) or, for tests, an lavfi generator.
     */
    public static final class FfmpegSource implements Source {
        private final String name;
        private final List<String> cmd;
        private final Ring ring = new Ring();
        private volatile Process process;
        private volatile String error;
        private volatile boolean closed;

        /** {@code inputArgs} are FFmpeg input options, e.g. ["-f","dshow","-i","audio=Microphone (USB)"]. */
        public FfmpegSource(String name, String ffmpeg, List<String> inputArgs) {
            this.name = name;
            List<String> c = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin"));
            c.addAll(inputArgs);
            c.addAll(List.of("-vn", "-f", "s16le", "-ar", String.valueOf(RATE), "-ac", "2", "pipe:1"));
            this.cmd = List.copyOf(c);
        }

        public static FfmpegSource dshow(String name, String ffmpeg, String device) {
            if (!Ffmpeg.safeDeviceName(device)) throw new IllegalArgumentException("Not a device name: " + device);
            return new FfmpegSource(name, ffmpeg, List.of("-f", "dshow", "-audio_buffer_size", "20", "-i", "audio=" + device));
        }

        List<String> command() { return cmd; }

        @Override public String name() { return name; }

        @Override public void start() throws IOException {
            Process p = new ProcessBuilder(cmd).redirectInput(ProcessBuilder.Redirect.from(Ffmpeg.nullFile())).start();
            process = p;
            Thread reader = new Thread(() -> pump(p), "CraftPhone-RecAudio-" + name);
            reader.setDaemon(true);
            reader.start();
            Thread err = new Thread(() -> {
                try (InputStream in = p.getErrorStream()) {
                    String s = new String(in.readAllBytes()).strip();
                    if (!s.isEmpty() && !closed) error = s.lines().reduce((a, b) -> b).orElse(s);
                } catch (IOException ignored) { }
            }, "CraftPhone-RecAudioErr");
            err.setDaemon(true);
            err.start();
        }

        private void pump(Process p) {
            byte[] b = new byte[3840];
            short[] s = new short[1920];
            int carry = 0;
            try (InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(b, carry, b.length - carry)) > 0; ) {
                    int total = carry + n, samples = total / 2;
                    for (int i = 0; i < samples; i++) s[i] = (short) ((b[2 * i] & 0xFF) | (b[2 * i + 1] << 8));
                    ring.write(s, samples);
                    carry = total - samples * 2;
                    if (carry > 0) b[0] = b[total - 1];
                }
            } catch (IOException ignored) { }
            if (!closed && error == null) error = name + ": capture ended";
        }

        @Override public int read(short[] dst, int frames) { return ring.read(dst, frames); }
        @Override public void flush() { ring.clear(); }
        @Override public float level() { return ring.level(); }
        @Override public String error() { return error; }

        @Override public void close() {
            closed = true;
            Process p = process;
            if (p != null) { p.destroy(); try { if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly(); } catch (InterruptedException e) { p.destroyForcibly(); Thread.currentThread().interrupt(); } }
        }
    }

    /** CraftPhone call audio: the decoded mix the speakers get, tapped from the voice engine (48 kHz mono). */
    public static final class CallSource implements Source {
        private final Ring ring = new Ring();
        private final java.util.function.Consumer<short[]> tap = mono -> {
            short[] st = new short[mono.length * 2];
            for (int i = 0; i < mono.length; i++) { st[2 * i] = mono[i]; st[2 * i + 1] = mono[i]; }
            ring.write(st, st.length);
        };

        @Override public String name() { return "Call audio"; }
        @Override public void start() { dev.craftphone.voice.AudioEngine.recordingTap = tap; }
        @Override public int read(short[] dst, int frames) { return ring.read(dst, frames); }
        @Override public void flush() { ring.clear(); }
        @Override public float level() { return ring.level(); }
        @Override public String error() { return null; }
        @Override public void close() { if (dev.craftphone.voice.AudioEngine.recordingTap == tap) dev.craftphone.voice.AudioEngine.recordingTap = null; }
    }

    /**
     * Synthetic test tone: a 1 kHz beep for the first {@code beepMs} of every second of recording time. Generated
     * from the track position, which is the recording clock, so it lines up with a picture that flashes on the same clock.
     */
    public static final class BeepSource implements Source {
        private final int beepMs;
        private long pos;
        private volatile float level;

        public BeepSource(int beepMs) { this.beepMs = beepMs; }

        @Override public String name() { return "Test tone"; }
        @Override public void start() { }
        @Override public int read(short[] dst, int frames) {
            for (int i = 0; i < frames; i++, pos++) {
                boolean on = (pos % RATE) < (long) RATE * beepMs / 1000;
                short v = on ? (short) (Math.sin(2 * Math.PI * 1000 * pos / RATE) * 16000) : 0;
                dst[2 * i] = v; dst[2 * i + 1] = v;
            }
            level = 0.5f;
            return frames;
        }
        @Override public void flush() { }
        @Override public float level() { return level; }
        @Override public String error() { return null; }
        @Override public void close() { }
    }

    /** Sums sources into {@code out} (frames stereo frames), padding late sources with silence and clipping. */
    static void mix(List<Source> sources, short[] scratch, int[] acc, short[] out, int frames) {
        java.util.Arrays.fill(acc, 0, frames * 2, 0);
        for (Source s : sources) {
            int got = s.read(scratch, frames);
            for (int i = 0; i < got * 2; i++) acc[i] += scratch[i];
        }
        for (int i = 0; i < frames * 2; i++) out[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, acc[i]));
    }
}
