package dev.craftphone.voice;

/**
 * What the speakers play, on one timeline, read in step with another clock: the microphone's, or a recording's.
 * Writers place audio by the time it was played (gaps become silence: Windows may deliver nothing while nothing
 * plays); the reader resamples very slightly, so clocks that drift apart stay aligned for hours.
 */
public final class AudioTimeline {
    private static final int RATE = AudioEngine.RATE, SIZE = 1 << 17, MASK = SIZE - 1; // 2.7 s
    private static final int GAP = RATE / 100;           // timestamps this close to the previous end are continuous
    private static final int JUMP = RATE / 100, JUMP_AFTER = 5; // this far off for 100 ms: move there instead of drifting
    // How far to trust what is measured, in samples (per read): one time stamp (its errors repeat, so they average out
    // slowly; 100 to 1000 did about equally well in simulated calls), the drift expected of two sound cards (100 ppm), and its changes.
    private static final double NOISE = 300 * 300, DRIFT = 0.1 * 0.1, CHANGE = 3e-4 * 3e-4;
    private static final double MAX_RATE = 1e-3;

    private final int lag; // how far behind "now" to read, so the newest packet has arrived
    private final float[] ring = new float[SIZE];
    private long written, endNanos;
    private double position = Double.NaN; // NaN: nothing played yet
    private double ideal, drift;          // where position should be, and samples gained per sample
    private double pOffset, pBoth, pDrift; // how uncertain the two are (Kalman filter)
    private int off, jumps;

    public AudioTimeline(int lagMs) { lag = lagMs * RATE / 1000; }

    /** Audio that is played from {@code startNanos} on (System.nanoTime()). Overlapping audio is replaced. */
    public synchronized void write(short[] pcm, int channels, int frames, long startNanos) {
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

    /** What played during the {@code frames} samples that ended at {@code endsAt} (minus the lag); silence where nothing did. */
    public synchronized void read(short[] out, int frames, long endsAt) {
        if (written == 0) { java.util.Arrays.fill(out, 0, frames, (short) 0); return; }
        double target = written + (endsAt - endNanos) * (RATE / 1e9) - lag - frames;
        // Straight line through the noisy targets. Following the noise, or a drift guessed from too little data, would
        // shake the reference by a few samples, which costs the canceller most of its depth.
        double e = target - ideal;
        if (Double.isNaN(position) || Math.abs(e) > JUMP && ++off >= JUMP_AFTER) {
            if (!Double.isNaN(position)) jumps++;
            position = ideal = target;
            drift = e = off = 0;
            pOffset = NOISE;
            pBoth = 0;
            pDrift = DRIFT;
        }
        if (Math.abs(e) <= JUMP) {
            off = 0;
            pOffset += 2 * pBoth + pDrift;
            pBoth += pDrift;
            pDrift += CHANGE;
            double k = pOffset / (pOffset + NOISE), kDrift = pBoth / (pOffset + NOISE);
            ideal += k * e;
            drift += kDrift * e / frames;
            pDrift -= kDrift * pBoth;
            pOffset *= 1 - k;
            pBoth *= 1 - k;
        }
        double step = 1 + Math.max(-MAX_RATE, Math.min(MAX_RATE, drift + (ideal - position) / (RATE + frames)));
        for (int i = 0; i < frames; i++, position += step) {
            long p = (long) Math.floor(position);
            float[] taps = taps(position - p);
            float v = 0;
            for (int k = 0; k < TAPS; k++) v += taps[k] * at(p + k - (TAPS / 2 - 1));
            out[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768f)));
        }
        ideal += frames * (1 + drift); // where the next read, of whatever size, starts
    }

    /** Forgets the reader's place: the next read starts exactly at its time instead of catching up. */
    public synchronized void reset() { position = Double.NaN; }

    // ---- windowed-sinc interpolation ----
    static final int TAPS = 16;
    private static final int PHASES = 1024;
    private static final float[][] SINC = new float[PHASES + 1][TAPS];
    static {
        for (int p = 0; p <= PHASES; p++) {
            double sum = 0;
            for (int k = 0; k < TAPS; k++) {
                double d = k - (TAPS / 2 - 1) - p / (double) PHASES;
                double v = (Math.abs(d) < 1e-9 ? 1 : Math.sin(Math.PI * d) / (Math.PI * d)) * (0.5 + 0.5 * Math.cos(Math.PI * d / (TAPS / 2.0 + 0.5)));
                SINC[p][k] = (float) v;
                sum += v;
            }
            for (int k = 0; k < TAPS; k++) SINC[p][k] /= (float) sum;
        }
    }

    /** Weights of the {@link #TAPS} samples around a point {@code t} (0..1) past the middle-left one. */
    static float[] taps(double t) { return SINC[(int) Math.round(t * PHASES)]; }

    private float at(long i) { return i < 0 || i >= written || i < written - SIZE ? 0 : ring[(int) i & MASK]; }

    /** How often alignment had to jump (diagnostics). */
    synchronized int jumps() { return jumps; }
    /** Measured difference between the two sound cards' clocks in parts per million (diagnostics). */
    synchronized double driftPpm() { return drift * 1e6; }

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
