package dev.craftphone.record;

import java.util.function.LongSupplier;

/**
 * The one clock for a recording: active time in nanoseconds, frozen while paused. Video frame numbers and audio
 * sample counts are both derived from it, which keeps picture and sound in sync and makes pause seamless.
 */
public final class RecordingClock {
    private final LongSupplier now;
    private long startedAt, pausedAt, pausedTotal;
    private boolean paused;

    public RecordingClock(LongSupplier nanoTime) {
        this.now = nanoTime;
        this.startedAt = nanoTime.getAsLong();
    }

    public synchronized long nanos() { return (paused ? pausedAt : now.getAsLong()) - startedAt - pausedTotal; }

    public synchronized boolean paused() { return paused; }

    public synchronized void pause() { if (!paused) { paused = true; pausedAt = now.getAsLong(); } }

    public synchronized void resume() { if (paused) { pausedTotal += now.getAsLong() - pausedAt; paused = false; } }

    /** Constant-frame-rate accounting: which output frame a captured picture becomes, and how many repeats fill gaps. */
    public static final class Pacer {
        private final double frameNanos;
        private long next;           // next output frame index to write
        private long nextCapture;    // the render thread takes at most one picture per output frame
        public long written, duplicated, dropped;

        public Pacer(int fps) { this.frameNanos = 1e9 / fps; }

        /** Render thread: is a new picture wanted at clock time t? */
        public synchronized boolean wantCapture(long t) {
            long idx = (long) Math.floor(t / frameNanos);
            if (idx < nextCapture) return false;
            nextCapture = idx + 1;
            return true;
        }

        /**
         * Writer thread: a picture taken at clock time t. Returns how many times to write it (0 = stale, dropped).
         * Gaps since the previous picture are filled by repeating the previous one (returned in {@code repeatPrevious[0]}).
         */
        public synchronized int place(long t, long[] repeatPrevious) {
            long idx = (long) Math.floor(t / frameNanos); // same rule as wantCapture: one picture, one slot
            repeatPrevious[0] = 0;
            if (idx < next) { dropped++; return 0; }
            long gap = idx - next;
            if (written == 0) { next = idx + 1; written += gap + 1; duplicated += gap; return (int) (gap + 1); } // nothing before: the first picture fills the start
            repeatPrevious[0] = gap;
            duplicated += gap;
            written += gap + 1;
            next = idx + 1;
            return 1;
        }

        /** Writer thread, while no picture arrives: how often to repeat the previous one so that the video reaches clock time t. */
        public synchronized long fill(long t) {
            long gap = written == 0 ? 0 : Math.max(0, (long) Math.floor(t / frameNanos) - next);
            next += gap;
            written += gap;
            duplicated += gap;
            return gap;
        }

        /** Frames still owed at the end so the video lasts as long as the clock (and the audio). */
        public synchronized long tail(long endNanos) {
            long end = Math.round(endNanos / frameNanos);
            long owed = Math.max(0, end - next);
            next += owed;
            written += owed;
            duplicated += owed;
            return owed;
        }
    }
}
