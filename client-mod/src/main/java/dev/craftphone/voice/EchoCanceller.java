package dev.craftphone.voice;

import java.util.Arrays;

/**
 * Acoustic echo canceller in pure Java, used when WebRTC's native library can't load: removes what the speakers played
 * and the microphone picked up again. {@link EchoAligner} keeps the reference in step with the echo.
 *
 * <ul>
 *   <li>Linear canceller: partitioned-block frequency-domain adaptive filter, 256-sample blocks x 32 partitions
 *       (170 ms of room echo at 48 kHz).</li>
 *   <li>Two filters: a background one that always adapts and a foreground one that only takes the background's
 *       coefficients once they are clearly better, so talking over each other can't wreck a converged filter.</li>
 *   <li>Residual echo suppressor: attenuates what is left only when the output is mostly leftover echo.</li>
 * </ul>
 * Microphone thread only.
 */
final class EchoCanceller {
    static final int B = 256, N = 2 * B, BINS = B + 1, PARTS = 32;
    private static final int FRAME = AudioEngine.FRAME;
    private static final double MU = 0.5, REG = PARTS * N * 1e-6, MIN_GAIN = 0.05, MAX_LEAK = 0.3, SILENT = B * 1e-8;

    private final float[] in = new float[B], ref = new float[B];
    private int inCount;
    private final float[] out = new float[B + FRAME];
    private int outCount = B; // one block of latency, so a whole frame is always ready

    private int blocks;

    private final double[][] xRe = new double[PARTS][BINS], xIm = new double[PARTS][BINS];
    private final double[][] wfRe = new double[PARTS][BINS], wfIm = new double[PARTS][BINS];
    private final double[][] wbRe = new double[PARTS][BINS], wbIm = new double[PARTS][BINS];
    private int xHead;
    private final float[] prevX = new float[B], yf = new float[B], yb = new float[B], ef = new float[B];
    private final double[] px = new double[BINS], yRe = new double[BINS], yIm = new double[BINS];
    private final double[] re = new double[N], im = new double[N];
    private final Fft fft = new Fft(N);
    private double sF, sB, sM, leak = MAX_LEAK, gain = 1;

    /** Removes the echo of {@code reference} (what the speakers played, already aligned) from the microphone frame. */
    void process(short[] reference, short[] frame) {
        for (int i = 0; i < frame.length; i++) {
            ref[inCount] = reference[i] / 32768f;
            in[inCount++] = frame[i] / 32768f;
            if (inCount == B) { cancel(ref); inCount = 0; }
        }
        for (int i = 0; i < frame.length; i++) frame[i] = (short) Math.max(-32768, Math.min(32767, Math.round(out[i] * 32768f)));
        System.arraycopy(out, frame.length, out, 0, outCount - frame.length);
        outCount -= frame.length;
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
        double see = 0, sbb = 0, syy = 0, smm = 0;
        for (int i = 0; i < B; i++) {
            ef[i] = in[i] - yf[i];
            float eb = in[i] - yb[i];
            see += ef[i] * ef[i];
            sbb += eb * eb;
            syy += yf[i] * yf[i];
            smm += in[i] * in[i];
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
        int c = blocks++ % PARTS;
        constrain(wbRe[c], wbIm[c]);

        // foreground takes the background when it is clearly better; background is reset when it diverged (double talk)
        sF = 0.85 * sF + 0.15 * see;
        sB = 0.85 * sB + 0.15 * sbb;
        sM = 0.85 * sM + 0.15 * smm;
        if (sB < 0.75 * sF) { copy(wbRe, wbIm, wfRe, wfIm); sF = sB; }
        else if (sB > 4 * sF + SILENT) { copy(wfRe, wfIm, wbRe, wbIm); sB = sF; }

        // worse than doing nothing: it learned from sound that is not in the reference
        if (sF > sM + SILENT) {
            for (int m = 0; m < PARTS; m++) { Arrays.fill(wfRe[m], 0); Arrays.fill(wfIm[m], 0); }
            sF = sM;
            for (int i = 0; i < B; i++) ef[i] = in[i];
            see = smm;
            syy = 0;
        }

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
