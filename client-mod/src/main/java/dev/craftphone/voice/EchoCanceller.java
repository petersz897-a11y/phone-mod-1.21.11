package dev.craftphone.voice;

import java.util.Arrays;

/**
 * Acoustic echo canceller for calls on speakers: removes the other people's voices, played by the speakers and
 * picked up again by the microphone, before the microphone audio is encoded. Pure Java, no native code.
 *
 * <ul>
 *   <li>Linear canceller: partitioned-block frequency-domain adaptive filter, 256-sample blocks x 32 partitions
 *       (170 ms of room echo at 48 kHz).</li>
 *   <li>Two filters: a background one that always adapts and a foreground one that only takes the background's
 *       coefficients once they are clearly better, so talking over each other can't wreck a converged filter.</li>
 *   <li>Bulk delay estimator (block-energy correlation, up to 0.5 s), so sound-card latency beyond the filter's
 *       170 ms still lands inside it.</li>
 *   <li>Residual echo suppressor: attenuates what is left only when the output is mostly leftover echo.</li>
 * </ul>
 * Echo of sounds this mod does not play (Minecraft itself, music, other apps) cannot be removed.
 * Threads: {@link #playback} is called by the speaker thread, {@link #process} by the microphone thread.
 */
final class EchoCanceller {
    static final int B = 256, N = 2 * B, BINS = B + 1, PARTS = 32;
    private static final int FRAME = AudioEngine.FRAME;
    private static final int MAX_LAG = 96, WINDOW = 300, HIST = 512, ESTIMATE_EVERY = 24;
    private static final double MU = 0.5, REG = PARTS * N * 1e-6, MIN_GAIN = 0.05, MAX_LEAK = 0.3, SILENT = B * 1e-8;

    // ---- reference FIFO: what the speaker thread wrote, consumed in step with the microphone ----
    private final float[] fifo = new float[AudioEngine.RATE];
    private int fifoHead, fifoCount;
    private boolean primed;

    // ---- capture side (microphone thread only) ----
    private final float[] in = new float[B], ref = new float[B];
    private int inCount;
    private final float[] out = new float[B + FRAME];
    private int outCount = B; // one block of latency, so a whole frame is always ready

    private final float[][] refHist = new float[HIST][B];
    private final double[] refEnergy = new double[HIST], micEnergy = new double[HIST];
    private long blocks;
    private int delay, lastCandidate = -100;

    private final double[][] xRe = new double[PARTS][BINS], xIm = new double[PARTS][BINS];
    private final double[][] wfRe = new double[PARTS][BINS], wfIm = new double[PARTS][BINS];
    private final double[][] wbRe = new double[PARTS][BINS], wbIm = new double[PARTS][BINS];
    private int xHead;
    private final float[] prevX = new float[B], yf = new float[B], yb = new float[B], ef = new float[B];
    private final double[] px = new double[BINS], yRe = new double[BINS], yIm = new double[BINS];
    private final double[] re = new double[N], im = new double[N];
    private final Fft fft = new Fft(N);
    private double sF, sB, leak = MAX_LEAK, gain = 1;

    /** Speaker thread: the exact samples just handed to the sound card. */
    void playback(short[] pcm) {
        synchronized (fifo) {
            for (short v : pcm) {
                if (fifoCount == fifo.length) { fifoHead = (fifoHead + 1) % fifo.length; fifoCount--; }
                fifo[(fifoHead + fifoCount) % fifo.length] = v / 32768f;
                fifoCount++;
            }
        }
    }

    /** Microphone thread: runs the canceller on one frame; replaces it with the echo-free audio when {@code apply}. */
    void process(short[] frame, boolean apply) {
        for (short v : frame) {
            in[inCount++] = v / 32768f;
            if (inCount == B) { processBlock(); inCount = 0; }
        }
        if (apply) {
            for (int i = 0; i < frame.length; i++) frame[i] = (short) Math.max(-32768, Math.min(32767, Math.round(out[i] * 32768f)));
        }
        System.arraycopy(out, frame.length, out, 0, outCount - frame.length);
        outCount -= frame.length;
    }

    /** Current bulk delay in 256-sample blocks (for tests and diagnostics). */
    int delayBlocks() { return delay; }

    private void popRef() {
        synchronized (fifo) {
            // Keep the FIFO short: the speaker plays a sample ~60-80 ms after it is written, so the reference must not
            // lag further behind than that or the echo would arrive before its reference.
            if (fifoCount > 4 * FRAME) { int drop = fifoCount - 2 * FRAME; fifoHead = (fifoHead + drop) % fifo.length; fifoCount -= drop; }
            if (!primed && fifoCount >= 2 * FRAME) primed = true;
            if (!primed || fifoCount < B) { primed = false; Arrays.fill(ref, 0); return; } // underrun: delay estimator re-aligns
            for (int i = 0; i < B; i++) ref[i] = fifo[(fifoHead + i) % fifo.length];
            fifoHead = (fifoHead + B) % fifo.length;
            fifoCount -= B;
        }
    }

    private void processBlock() {
        popRef();
        int slot = (int) (blocks % HIST);
        System.arraycopy(ref, 0, refHist[slot], 0, B);
        refEnergy[slot] = logEnergy(ref);
        micEnergy[slot] = logEnergy(in);
        blocks++;
        if (blocks % ESTIMATE_EVERY == 0 && blocks >= WINDOW + MAX_LAG) estimateDelay();
        long src = blocks - 1 - delay;
        cancel(src >= 0 ? refHist[(int) (src % HIST)] : new float[B]);
    }

    // ---- linear canceller ----
    private void cancel(float[] x) {
        for (int i = 0; i < B; i++) { re[i] = prevX[i]; re[B + i] = x[i]; }
        Arrays.fill(im, 0);
        fft.transform(re, im, false);
        xHead = (xHead + PARTS - 1) % PARTS;
        System.arraycopy(re, 0, xRe[xHead], 0, BINS);
        System.arraycopy(im, 0, xIm[xHead], 0, BINS);
        System.arraycopy(x, 0, prevX, 0, B);

        Arrays.fill(px, REG);
        for (int m = 0; m < PARTS; m++) for (int k = 0; k < BINS; k++) px[k] += xRe[m][k] * xRe[m][k] + xIm[m][k] * xIm[m][k];

        filter(wfRe, wfIm, yf);
        filter(wbRe, wbIm, yb);
        double see = 0, sbb = 0, syy = 0;
        for (int i = 0; i < B; i++) {
            ef[i] = in[i] - yf[i];
            float eb = in[i] - yb[i];
            see += ef[i] * ef[i];
            sbb += eb * eb;
            syy += yf[i] * yf[i];
            re[i] = 0;
            re[B + i] = eb;
        }

        // background filter: unconstrained NLMS step, one partition constrained per block (rotating)
        Arrays.fill(im, 0);
        fft.transform(re, im, false);
        for (int m = 0; m < PARTS; m++) {
            double[] xr = xRe[(xHead + m) % PARTS], xi = xIm[(xHead + m) % PARTS], wr = wbRe[m], wi = wbIm[m];
            for (int k = 0; k < BINS; k++) {
                double s = MU / px[k];
                wr[k] += s * (xr[k] * re[k] + xi[k] * im[k]); // conj(X) * E
                wi[k] += s * (xr[k] * im[k] - xi[k] * re[k]);
            }
        }
        int c = (int) (blocks % PARTS);
        constrain(wbRe[c], wbIm[c]);

        // foreground takes the background when it is clearly better; background is reset when it diverged (double talk)
        sF = 0.85 * sF + 0.15 * see;
        sB = 0.85 * sB + 0.15 * sbb;
        if (sB < 0.75 * sF) { copy(wbRe, wbIm, wfRe, wfIm); sF = sB; }
        else if (sB > 4 * sF + SILENT) { copy(wfRe, wfIm, wbRe, wbIm); sB = sF; }

        // residual echo suppression: "leak" tracks the smallest recent leftover-to-echo-estimate ratio
        double target = 1;
        if (syy > SILENT) {
            double r = see / syy;
            leak = r < leak ? 0.7 * leak + 0.3 * r : Math.min(MAX_LEAK, leak * 1.003);
            target = Math.max(MIN_GAIN, Math.min(1, 1 - 2 * leak * syy / (see + 1e-12)));
        }
        for (int i = 0; i < B; i++) out[outCount + i] = (float) (ef[i] * (gain + (target - gain) * (i + 1) / B));
        outCount += B;
        gain = target;
    }

    private void filter(double[][] wr, double[][] wi, float[] y) {
        Arrays.fill(yRe, 0);
        Arrays.fill(yIm, 0);
        for (int m = 0; m < PARTS; m++) {
            double[] xr = xRe[(xHead + m) % PARTS], xi = xIm[(xHead + m) % PARTS], a = wr[m], b = wi[m];
            for (int k = 0; k < BINS; k++) {
                yRe[k] += a[k] * xr[k] - b[k] * xi[k];
                yIm[k] += a[k] * xi[k] + b[k] * xr[k];
            }
        }
        inverseHalf(yRe, yIm);
        for (int i = 0; i < B; i++) y[i] = (float) re[B + i];
    }

    /** Keeps a partition's impulse response to its first B taps (the gradient constraint). */
    private void constrain(double[] wr, double[] wi) {
        inverseHalf(wr, wi);
        Arrays.fill(re, B, N, 0);
        Arrays.fill(im, 0);
        fft.transform(re, im, false);
        System.arraycopy(re, 0, wr, 0, BINS);
        System.arraycopy(im, 0, wi, 0, BINS);
    }

    /** Inverse FFT of a real signal's half spectrum into {@link #re}. */
    private void inverseHalf(double[] hr, double[] hi) {
        for (int k = 0; k < BINS; k++) { re[k] = hr[k]; im[k] = hi[k]; }
        for (int k = 1; k < B; k++) { re[N - k] = hr[k]; im[N - k] = -hi[k]; }
        fft.transform(re, im, true);
    }

    private static void copy(double[][] ar, double[][] ai, double[][] br, double[][] bi) {
        for (int m = 0; m < PARTS; m++) { System.arraycopy(ar[m], 0, br[m], 0, BINS); System.arraycopy(ai[m], 0, bi[m], 0, BINS); }
    }

    private void resetFilters() {
        for (int m = 0; m < PARTS; m++) {
            Arrays.fill(wfRe[m], 0); Arrays.fill(wfIm[m], 0); Arrays.fill(wbRe[m], 0); Arrays.fill(wbIm[m], 0);
            Arrays.fill(xRe[m], 0); Arrays.fill(xIm[m], 0);
        }
        Arrays.fill(prevX, 0);
        sF = sB = 0;
        leak = MAX_LEAK;
    }

    // ---- bulk delay estimation ----
    private static double logEnergy(float[] b) {
        double e = 0;
        for (float v : b) e += v * v;
        return Math.log(e / b.length + 1e-9);
    }

    /** Correlates microphone and reference block-energy envelopes over the last 1.6 s to find where the echo sits. */
    private void estimateDelay() {
        long now = blocks - 1;
        double rm = 0, rv = 0;
        int span = WINDOW + MAX_LAG;
        for (int t = 0; t < span; t++) rm += refEnergy[(int) ((now - t) % HIST)];
        rm /= span;
        for (int t = 0; t < span; t++) { double d = refEnergy[(int) ((now - t) % HIST)] - rm; rv += d * d; }
        if (rv / span < 1.0) return; // the others were mostly silent: nothing to align on
        double best = -1;
        int bestLag = -1;
        for (int lag = 0; lag <= MAX_LAG; lag++) {
            double sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
            for (int t = 0; t < WINDOW; t++) {
                double a = micEnergy[(int) ((now - t) % HIST)], b = refEnergy[(int) ((now - t - lag) % HIST)];
                sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b;
            }
            double cov = sab - sa * sb / WINDOW, va = saa - sa * sa / WINDOW, vb = sbb - sb * sb / WINDOW;
            if (va <= 0 || vb <= 0) continue;
            double corr = cov / Math.sqrt(va * vb);
            if (corr > best) { best = corr; bestLag = lag; }
        }
        if (best > 0.5 && Math.abs(bestLag - lastCandidate) <= 1) {
            int rel = bestLag - delay;
            if (rel < 1 || rel > PARTS - 8) { delay = Math.max(0, bestLag - 3); resetFilters(); }
        }
        lastCandidate = best > 0.5 ? bestLag : -100;
    }

    /** In-place iterative radix-2 complex FFT. */
    static final class Fft {
        private final int n;
        private final int[] rev;
        private final double[] cos, sin;

        Fft(int n) {
            this.n = n;
            rev = new int[n];
            int bits = Integer.numberOfTrailingZeros(n);
            for (int i = 0; i < n; i++) rev[i] = Integer.reverse(i) >>> (32 - bits);
            cos = new double[n / 2];
            sin = new double[n / 2];
            for (int i = 0; i < n / 2; i++) { cos[i] = Math.cos(2 * Math.PI * i / n); sin[i] = Math.sin(2 * Math.PI * i / n); }
        }

        void transform(double[] re, double[] im, boolean inverse) {
            for (int i = 0; i < n; i++) {
                int j = rev[i];
                if (j > i) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
            }
            for (int len = 2; len <= n; len <<= 1) {
                int half = len / 2, step = n / len;
                for (int i = 0; i < n; i += len) {
                    for (int j = 0; j < half; j++) {
                        double wr = cos[j * step], wi = inverse ? sin[j * step] : -sin[j * step];
                        int a = i + j, b = a + half;
                        double tr = re[b] * wr - im[b] * wi, ti = re[b] * wi + im[b] * wr;
                        re[b] = re[a] - tr; im[b] = im[a] - ti;
                        re[a] += tr; im[a] += ti;
                    }
                }
            }
            if (inverse) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
        }
    }
}
