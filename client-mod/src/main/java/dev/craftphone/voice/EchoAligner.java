package dev.craftphone.voice;

/**
 * Finds how long the echo takes from the reference to the microphone (up to half a second) and delays the reference
 * so that the echo always follows it by {@link #TARGET}. When the delay jumps (another device, a buffer that grew)
 * the reference moves with it within a few hundred milliseconds and the canceller's learned room still fits;
 * WebRTC's own search takes about two seconds. Microphone thread only.
 */
final class EchoAligner {
    static final int RECALL = 12;
    private static final int RATE = AudioEngine.RATE, FRAME = AudioEngine.FRAME;
    private static final int N = 1 << 15, WINDOW = RECALL * FRAME, MAX_LAG = RATE / 2; // 240 ms of microphone; echoes up to 500 ms late
    private static final int TARGET = RATE / 100, EVERY = 2, SAME = RATE / 1000;
    private static final int LOW = 200 * (N / 2) / (RATE / 2), HIGH = 6000 * (N / 2) / (RATE / 2);
    static double CLEAR = 9, KEEP = 0.5, RAMP = 2; static int EV = 2;
    private static final double SILENT = 1e-7;

    private final float[] ref = new float[N], mic = new float[WINDOW]; // newest sample last
    private final double[] re = new double[N], im = new double[N];
    private final EchoCanceller.Fft fft = new EchoCanceller.Fft(N);
    private double delay; // samples the reference is held back
    private int seen = -1, candidate = -1; // where the echo is; where it might have gone
    private int frames, moves;

    /**
     * Replaces the reference frame with the one the echo in this microphone frame belongs to. True when the delay
     * just changed: {@link #recall} then gives the last {@link #RECALL} frames again, correctly aligned this time.
     */
    boolean align(short[] micFrame, short[] refFrame) {
        push(ref, refFrame);
        push(mic, micFrame);
        int before = moves;
        if (++frames % EV == 0) search();
        recall(0, micFrame, refFrame);
        return moves != before;
    }

    /** The microphone and reference frame from {@code ago} frames before the newest. */
    void recall(int ago, short[] micFrame, short[] refFrame) {
        int back = (ago + 1) * FRAME;
        for (int i = 0; i < FRAME; i++) {
            micFrame[i] = (short) Math.round(mic[WINDOW - back + i] * 32768f);
            refFrame[i] = at(N - back + i - delay);
        }
    }

    /** Milliseconds the reference is held back, and how often that changed (diagnostics). */
    double delayMs() { return delay * 1000 / RATE; }
    int moves() { return moves; }

    private static void push(float[] to, short[] frame) {
        System.arraycopy(to, FRAME, to, 0, to.length - FRAME);
        for (int i = 0; i < FRAME; i++) to[to.length - FRAME + i] = frame[i] / 32768f;
    }

    private short at(double x) {
        int p = (int) Math.floor(x), from = p - (AudioTimeline.TAPS / 2 - 1);
        if (from < 0) return 0; // older than what is kept
        if (x == p) return (short) Math.round(ref[p] * 32768f);
        float[] taps = AudioTimeline.taps(x - p);
        float v = 0;
        for (int k = 0; k < taps.length; k++) v += taps[k] * ref[from + k];
        return (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768f)));
    }

    private static double power(float[] s) {
        double e = 0;
        for (float v : s) e += v * v;
        return e / s.length;
    }

    private static int peak(double[] c, int from, int to) {
        int best = Math.max(0, from);
        for (int i = best; i <= to; i++) if (c[i] > c[best]) best = i;
        return best;
    }

    private void search() {
        if (power(mic) < SILENT || power(ref) < SILENT) return;
        // one transform for both real signals; the microphone window sits at the end, later samples count more
        for (int i = 0; i < N; i++) { re[i] = ref[i]; im[i] = 0; }
        for (int i = 0; i < WINDOW; i++) im[N - WINDOW + i] = mic[i] * Math.min(1, (i + 1.0) / WINDOW * RAMP) * Math.min(1, (WINDOW - i) / 480.0);
        fft.transform(re, im, false);
        // cross spectrum with its magnitude removed (GCC-PHAT): a sharp peak at the delay, whatever the sound is
        double[] cr = new double[N], ci = new double[N];
        for (int k = LOW; k < HIGH; k++) {
            int n = N - k;
            double xr = (re[k] + re[n]) / 2, xi = (im[k] - im[n]) / 2, yr = (im[k] + im[n]) / 2, yi = (re[n] - re[k]) / 2;
            double r = xr * yr + xi * yi, i = xr * yi - xi * yr, m = Math.sqrt(r * r + i * i) + 1e-12;
            cr[k] = r / m;
            ci[k] = i / m;
        }
        fft.transform(cr, ci, true);
        int best = 0;
        double sum = 0;
        for (int lag = 0; lag < MAX_LAG; lag++) { sum += cr[lag] * cr[lag]; if (cr[lag] > cr[best]) best = lag; }
        double enough = cr[best] / 2, keep = cr[best] * KEEP;
        if (cr[best] < CLEAR * Math.sqrt(sum / MAX_LAG)) { candidate = -1; return; }
        // still (also) where it was: a room has several strong reflections, and which one is strongest keeps changing
        int near = peak(cr, seen - SAME, seen + SAME);
        if (seen >= 0 && cr[near] >= keep) { seen = near; candidate = -1; return; }
        int first = 0;
        while (cr[first] < enough) first++;
        first = peak(cr, first, first + SAME);
        boolean twice = candidate >= 0 && Math.abs(first - candidate) < SAME;
        candidate = first;
        if (!twice) return;
        // a parabola through the peak gives the fraction of a sample
        double l = cr[Math.max(0, first - 1)], c = cr[first], r = cr[first + 1], bend = l - 2 * c + r;
        seen = first;
        double wanted = first + (bend < 0 ? (l - r) / (2 * bend) : 0) - TARGET;
        delay = wanted < AudioTimeline.TAPS ? 0 : wanted; // interpolation needs a few newer samples
        moves++;
    }
}
