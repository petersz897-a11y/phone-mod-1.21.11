package dev.craftphone.record;

import dev.craftphone.voice.AudioTimeline;
import dev.craftphone.voice.LoopbackCapture;

import java.util.function.BooleanSupplier;

/**
 * Game sound for recordings, taken from what Windows plays: this game only, or everything on the output device.
 * Placed by the time Windows says it was played, so it stays in step with the picture however long the recording is.
 *
 * <p>Voices of a CraftPhone call are part of the game's sound. While {@code mayRecord} says no, silence is written:
 * the recording is stopped anyway when a call starts, but not a single word may slip in before that.
 */
final class LoopbackSource implements AudioSources.Source {
    static final String GAME = "Game audio (this game only)", EVERYTHING = "Everything you hear";
    private static final int LAG_MS = 15;              // Windows hands over 10 ms packets about 0.2 ms after they end
    private static final long QUIET_AFTER = 500_000_000L; // the last words are still in the buffers when a call ends

    private final AudioTimeline left = new AudioTimeline(LAG_MS), right = new AudioTimeline(LAG_MS);
    private final BooleanSupplier mayRecord;
    private final LoopbackCapture capture;
    private final String name;
    private short[] l = new short[0], r = new short[0], inL = new short[0], inR = new short[0];
    private long blockedAt, began, frames;
    private volatile boolean restart = true;
    private boolean blocked;
    private volatile float level;

    /** Opens the capture. Without game-only capture (before Windows 10 2004) it records everything, and is named so. */
    static LoopbackSource open(boolean everything, BooleanSupplier mayRecord) {
        LoopbackSource s = new LoopbackSource(everything, mayRecord);
        if (s.capture.awaitOpen(1500)) return s;
        String why = s.capture.error();
        s.close();
        if (everything) throw new IllegalArgumentException("Game sound can't be recorded: " + why);
        return open(true, mayRecord);
    }

    private LoopbackSource(boolean everything, BooleanSupplier mayRecord) {
        this.mayRecord = mayRecord;
        name = everything ? EVERYTHING : GAME;
        capture = everything ? LoopbackCapture.device(null, this::write) : LoopbackCapture.process(ProcessHandle.current().pid(), this::write);
    }

    /** For tests: no capture, audio comes through {@link #write}. */
    LoopbackSource(BooleanSupplier mayRecord) { this.mayRecord = mayRecord; name = GAME; capture = null; }

    void write(short[] stereo, int frames, long startNanos) {
        if (inL.length < frames) { inL = new short[frames]; inR = new short[frames]; }
        boolean quiet = quiet(startNanos + frames * 1_000_000_000L / AudioSources.RATE); // here too: the recorder may read it much later
        for (int i = 0; i < frames; i++) { inL[i] = quiet ? 0 : stereo[2 * i]; inR[i] = quiet ? 0 : stereo[2 * i + 1]; }
        left.write(inL, 1, frames, startNanos);
        right.write(inR, 1, frames, startNanos);
    }

    @Override public int read(short[] dst, int frames) { return read(dst, frames, System.nanoTime()); }

    int read(short[] dst, int n, long now) {
        if (l.length < n) { l = new short[n]; r = new short[n]; }
        // The recorder asks for exactly the time that passed, but on a busy PC it may ask late: count, don't look at the clock.
        if (restart) { restart = false; began = Long.MAX_VALUE; frames = 0; }
        frames += n;
        long length = frames * 1_000_000_000L / AudioSources.RATE;
        if (now - length < began) {
            if (began - (now - length) > 1_000_000) { left.reset(); right.reset(); } // the reads before were late: go to the right place at once
            began = now - length;
        }
        left.read(l, n, began + length);
        right.read(r, n, began + length);
        boolean quiet = quiet(now);
        double sum = 0;
        for (int i = 0; i < n; i++) {
            dst[2 * i] = quiet ? 0 : l[i];
            dst[2 * i + 1] = quiet ? 0 : r[i];
            sum += (double) dst[2 * i] * dst[2 * i];
        }
        if (n > 0) level = level * 0.7f + (float) Math.min(1, Math.sqrt(sum / n) / 32768 * 4) * 0.3f;
        return n;
    }

    /** Whether nothing may be recorded: during a call without everyone's OK, and shortly after it. */
    private synchronized boolean quiet(long now) {
        if (!mayRecord.getAsBoolean()) { blocked = true; blockedAt = now; }
        else if (blocked && now - blockedAt > QUIET_AFTER) blocked = false;
        return blocked;
    }

    @Override public String name() { return name; }
    @Override public void start() { }
    @Override public void flush() { restart = true; left.reset(); right.reset(); }
    @Override public float level() { return level; }
    @Override public String error() { return capture == null ? null : capture.error(); }
    @Override public void close() { if (capture != null) capture.close(); }
}
