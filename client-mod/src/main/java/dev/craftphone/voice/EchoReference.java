package dev.craftphone.voice;

/**
 * What the speakers play, on one timeline, read in step with the microphone. Writers place audio by the time it was
 * played (gaps become silence: Windows delivers nothing while nothing plays); the reader follows the microphone's
 * clock and resamples very slightly, so two sound cards whose clocks drift apart stay aligned for hours.
 */
final class EchoReference {
    private static final int RATE = AudioEngine.RATE, SIZE = 1 << 17, MASK = SIZE - 1; // 2.7 s
    private static final int LAG = RATE / 50;            // read 20 ms behind the microphone, so the newest packet has arrived
    private static final int GAP = RATE / 100;           // timestamps this close to the previous end are continuous
    private static final int JUMP = RATE / 100, JUMP_AFTER = 5; // this far off for 100 ms: move there instead of drifting
    private static final int MEMORY = 1500;              // drift is measured over the last 30 s
    private static final double MAX_RATE = 1e-3;

    private final float[] ring = new float[SIZE];
    private long written, endNanos;
    private double position = Double.NaN; // NaN: nothing played yet
    private double ideal, drift;          // where position should be, and samples gained per frame
    private int seen, off, jumps;

    /** Audio that is played from {@code startNanos} on (System.nanoTime()). Overlapping audio is replaced. */
    synchronized void write(short[] pcm, int channels, int frames, long startNanos) {
        long gap = written == 0 ? 0 : Math.round((startNanos - endNanos) * (RATE / 1e9));
        if (gap > GAP) {
            for (long i = Math.max(written, written + gap - SIZE); i < written + gap; i++) ring[(int) i & MASK] = 0;
            written += gap;
        } else if (gap < -GAP) written = Math.max(0, written + Math.max(gap, -SIZE / 2));
        for (int i = 0; i < frames; i++) {
            int v = 0;
            for (int c = 0; c < channels; c++) v += pcm[i * channels + c];
            ring[(int) (written + i) & MASK] = v / (32768f * channels);
        }
        written += frames;
        endNanos = startNanos + frames * 1_000_000_000L / RATE;
    }

    /** The reference for the microphone frame that ended at {@code micNanos}; silence where nothing was played. */
    synchronized void read(short[] out, long micNanos) {
        if (written == 0) { java.util.Arrays.fill(out, (short) 0); return; }
        double target = written + (micNanos - endNanos) * (RATE / 1e9) - LAG - out.length;
        // Straight line through the noisy targets: least squares at first, then a memory of 30 s. Following the noise
        // instead would shake the reference by a few samples, which costs the canceller most of its depth.
        ideal += out.length + drift;
        double e = target - ideal;
        if (Double.isNaN(position) || Math.abs(e) > JUMP && ++off >= JUMP_AFTER) {
            if (!Double.isNaN(position)) jumps++;
            position = ideal = target;
            drift = e = seen = off = 0;
        }
        if (Math.abs(e) <= JUMP) {
            off = 0;
            double k = Math.min(++seen, MEMORY);
            ideal += e * (2 * (2 * k - 1) / (k * (k + 1)));
            if (k > 1) drift += e * (6 / (k * (k + 1)));
        }
        double step = 1 + Math.max(-MAX_RATE, Math.min(MAX_RATE, (drift + (ideal - position) / 50) / out.length));
        for (int i = 0; i < out.length; i++, position += step) {
            long p = (long) Math.floor(position);
            float t = (float) (position - p), a = at(p - 1), b = at(p), c = at(p + 1), d = at(p + 2);
            out[i] = (short) Math.max(-32768, Math.min(32767, Math.round(cubic(a, b, c, d, t) * 32768f)));
        }
    }

    /** The value between b and c, at t of the way, on the cubic through four neighbouring samples. */
    static float cubic(float a, float b, float c, float d, float t) {
        return b + t * ((c - a / 3 - b / 2 - d / 6) + t * ((a + c) / 2 - b + t * ((b - c) / 2 + (d - a) / 6)));
    }

    private float at(long i) { return i < 0 || i >= written || i < written - SIZE ? 0 : ring[(int) i & MASK]; }

    /** How often alignment had to jump (diagnostics). */
    synchronized int jumps() { return jumps; }
    /** Measured difference between the two sound cards' clocks in parts per million (diagnostics). */
    synchronized double driftPpm() { return drift / AudioEngine.FRAME * 1e6; }

    /**
     * Turns jittery "frame arrived" times into the steady clock behind them: arrivals are never early, only late, so
     * the earliest ones count. Being late for 10 frames in a row means audio was lost and the clock moves on.
     */
    static final class Clock {
        private static final double CREEP = 5e-4, LATE = 15e6;
        private double next, least;
        private int late;

        long tick(long now, long frameNanos) {
            if (next == 0) next = now; else next += frameNanos;
            double d = now - next;
            if (d < LATE) { late = 0; next += Math.min(d, frameNanos * CREEP); return (long) next; }
            least = late == 0 ? d : Math.min(least, d);
            if (++late >= 10) { next += least; late = 0; }
            return (long) next;
        }
    }
}
