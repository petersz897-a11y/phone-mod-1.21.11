package dev.craftphone.voice;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Simulated rooms: far-end speech -> speaker -> (delay + reverberant room) -> microphone, plus near-end speech. */
class EchoCancellerTest {
    private static final int RATE = AudioEngine.RATE, FRAME = AudioEngine.FRAME, LAT = EchoCanceller.B;

    /** Speech-like test signal: coloured noise in 150-350 ms syllables separated by pauses, RMS ~0.1 while active. */
    static float[] speech(long seed, int n) {
        Random r = new Random(seed);
        float[] s = new float[n];
        double y1 = 0, y2 = 0;
        int i = 0;
        while (i < n) {
            int len = (int) (RATE * (0.15 + 0.2 * r.nextDouble())), pause = (int) (RATE * (0.05 + 0.25 * r.nextDouble()));
            double a1 = 1.2 + 0.5 * r.nextDouble(); // vary the "formant" per syllable
            for (int k = 0; k < len && i < n; k++, i++) {
                double y = a1 * y1 - 0.8 * y2 + r.nextGaussian();
                y2 = y1; y1 = y;
                s[i] = (float) (y * 0.025 * Math.sin(Math.PI * k / len));
            }
            i += pause;
        }
        return s;
    }

    /** Room impulse response: bulk delay, direct path, exponentially decaying reflections (~30 ms). */
    static float[] room(long seed, int delayMs, float gain) {
        Random r = new Random(seed);
        int d = delayMs * RATE / 1000, tail = RATE * 30 / 1000;
        float[] h = new float[d + tail];
        h[d] = gain;
        for (int k = 1; k < tail; k++) h[d + k] = (float) (gain * 0.3 * r.nextGaussian() * Math.exp(-k / (0.006 * RATE)));
        return h;
    }

    static float[] convolve(float[] x, float[] h, int from, int to, float[] into) {
        int start = 0;
        while (start < h.length && h[start] == 0) start++;
        for (int n = from; n < to; n++) {
            double acc = 0;
            for (int k = start; k < h.length && k <= n; k++) acc += h[k] * x[n - k];
            into[n] += (float) acc;
        }
        return into;
    }

    static float[] noise(long seed, int n, double rms) {
        Random r = new Random(seed);
        float[] s = new float[n];
        for (int i = 0; i < n; i++) s[i] = (float) (r.nextGaussian() * rms);
        return s;
    }

    /** Feeds the canceller exactly as the audio engine does: speaker frame written, then microphone frame processed. */
    static float[] run(EchoCanceller aec, float[] far, float[] mic) {
        float[] out = new float[mic.length];
        short[] f = new short[FRAME], m = new short[FRAME];
        for (int off = 0; off + FRAME <= mic.length; off += FRAME) {
            for (int i = 0; i < FRAME; i++) { f[i] = pcm(far[off + i]); m[i] = pcm(mic[off + i]); }
            aec.playback(f);
            aec.process(m, true);
            for (int i = 0; i < FRAME; i++) out[off + i] = m[i] / 32768f;
        }
        return out;
    }

    static short pcm(float v) { return (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768))); }

    static double energy(float[] s, int from, int to) {
        double e = 0;
        for (int i = from; i < to; i++) e += (double) s[i] * s[i];
        return e;
    }

    /** Echo return loss enhancement in dB over [from, to) seconds, accounting for the canceller's one-block delay. */
    static double erle(float[] mic, float[] out, double from, double to) {
        int a = (int) (from * RATE), b = (int) (to * RATE);
        return 10 * Math.log10(energy(mic, a, b) / Math.max(1e-12, energy(out, a + LAT, b + LAT)));
    }

    @Test void cancelsSpeakerEchoInARoom() {
        int n = 10 * RATE;
        float[] far = speech(1, n);
        float[] mic = convolve(far, room(2, 90, 0.5f), 0, n, noise(3, n, 3e-4));
        float[] out = run(new EchoCanceller(), far, mic);
        double erle = erle(mic, out, 6, 9.5);
        System.out.printf("room 90 ms: ERLE %.1f dB (first second %.1f dB)%n", erle, erle(mic, out, 0, 1));
        assertTrue(erle > 25, "echo reduced by " + erle + " dB");
    }

    @Test void findsALongSoundCardDelay() {
        int n = 12 * RATE;
        float[] far = speech(4, n);
        float[] mic = convolve(far, room(5, 330, 0.5f), 0, n, noise(6, n, 3e-4));
        EchoCanceller aec = new EchoCanceller();
        float[] out = run(aec, far, mic);
        double erle = erle(mic, out, 8, 11.5);
        System.out.printf("room 330 ms: ERLE %.1f dB, bulk delay %d blocks%n", erle, aec.delayBlocks());
        assertTrue(aec.delayBlocks() > 20, "delay estimator moved the filter to the echo");
        assertTrue(erle > 20, "echo reduced by " + erle + " dB");
    }

    @Test void keepsTheLocalVoiceWhenBothTalk() {
        int n = 12 * RATE, dtFrom = 6 * RATE, dtTo = 9 * RATE;
        float[] far = speech(7, n), near = speech(8, n);
        float[] mic = convolve(far, room(9, 90, 0.5f), 0, n, noise(10, n, 3e-4));
        for (int i = dtFrom; i < dtTo; i++) mic[i] += near[i];
        float[] out = run(new EchoCanceller(), far, mic);

        double sOn = 0, nn = 0, oo = 0;
        for (int i = dtFrom; i < dtTo; i++) { sOn += near[i] * out[i + LAT]; nn += near[i] * near[i]; oo += out[i + LAT] * out[i + LAT]; }
        double corr = sOn / Math.sqrt(nn * oo), kept = 10 * Math.log10(oo / nn);
        double after = erle(mic, out, 9.5, 11.8);
        System.out.printf("double talk: local voice correlation %.3f, level %.1f dB; ERLE afterwards %.1f dB%n", corr, kept, after);
        assertTrue(corr > 0.9, "local voice comes through clean: " + corr);
        assertTrue(kept > -3 && kept < 1.5, "local voice level kept: " + kept + " dB");
        assertTrue(after > 20, "filter survived double talk: " + after + " dB");
    }

    @Test void leavesTheMicrophoneUntouchedWithoutEcho() {
        int n = 3 * RATE;
        float[] near = speech(11, n);
        float[] out = run(new EchoCanceller(), new float[n], near);
        for (int i = 0; i + LAT < n - FRAME; i++) assertEquals(pcm(near[i]), pcm(out[i + LAT]), 1, "sample " + i);
    }

    @Test void reconvergesWhenTheRoomChanges() {
        int n = 12 * RATE, change = 5 * RATE;
        float[] far = speech(12, n);
        float[] mic = noise(13, n, 3e-4);
        convolve(far, room(14, 80, 0.5f), 0, change, mic);
        convolve(far, room(15, 110, 0.4f), change, n, mic);
        float[] out = run(new EchoCanceller(), far, mic);
        double erle = erle(mic, out, 9, 11.8);
        System.out.printf("room changed: ERLE %.1f dB afterwards%n", erle);
        assertTrue(erle > 20, "echo reduced by " + erle + " dB after the change");
    }

    @Test void survivesSpeakerAndMicThreadsRunningOutOfStep() {
        int n = 12 * RATE;
        float[] far = speech(16, n);
        float[] mic = convolve(far, room(17, 100, 0.5f), 0, n, noise(18, n, 3e-4));
        // The speaker thread writes in bursts (0-2 frames at a time) while the mic thread reads one frame per tick.
        EchoCanceller aec = new EchoCanceller();
        Random r = new Random(19);
        float[] out = new float[n];
        short[] f = new short[FRAME], m = new short[FRAME];
        int written = 0;
        for (int off = 0; off + FRAME <= n; off += FRAME) {
            int burst = r.nextInt(3), target = Math.min(off + FRAME + FRAME, written + burst * FRAME);
            if (written < off) target = Math.max(target, off); // the sound card never runs dry for long
            for (; written + FRAME <= Math.min(target, n); written += FRAME) {
                for (int i = 0; i < FRAME; i++) f[i] = pcm(far[written + i]);
                aec.playback(f);
            }
            for (int i = 0; i < FRAME; i++) m[i] = pcm(mic[off + i]);
            aec.process(m, true);
            for (int i = 0; i < FRAME; i++) out[off + i] = m[i] / 32768f;
        }
        double erle = erle(mic, out, 7, 11.5);
        System.out.printf("jittery threads: ERLE %.1f dB%n", erle);
        assertTrue(erle > 20, "echo reduced by " + erle + " dB");
    }

    @Test void keepsAQuietLocalVoiceWhenBothTalk() {
        int n = 10 * RATE, dtFrom = 6 * RATE, dtTo = 9 * RATE;
        float[] far = speech(20, n), near = speech(21, n);
        float[] mic = convolve(far, room(22, 90, 0.7f), 0, n, noise(23, n, 3e-4));
        for (int i = dtFrom; i < dtTo; i++) mic[i] += near[i] * 0.3f; // local voice ~13 dB below the echo
        float[] out = run(new EchoCanceller(), far, mic);
        double sOn = 0, nn = 0, oo = 0;
        for (int i = dtFrom; i < dtTo; i++) { float v = near[i] * 0.3f; sOn += v * out[i + LAT]; nn += v * v; oo += out[i + LAT] * out[i + LAT]; }
        double corr = sOn / Math.sqrt(nn * oo), kept = 10 * Math.log10(oo / nn);
        System.out.printf("quiet double talk: correlation %.3f, level %.1f dB%n", corr, kept);
        assertTrue(corr > 0.8 && kept > -6, "quiet local voice still comes through: " + corr + ", " + kept + " dB");
    }

    @Test void fftRoundTrip() {
        EchoCanceller.Fft fft = new EchoCanceller.Fft(512);
        double[] re = new double[512], im = new double[512], orig = new double[512];
        Random r = new Random(1);
        for (int i = 0; i < 512; i++) orig[i] = re[i] = r.nextGaussian();
        fft.transform(re, im, false);
        assertEquals(java.util.Arrays.stream(orig).sum(), re[0], 1e-9, "DC bin is the sum");
        fft.transform(re, im, true);
        for (int i = 0; i < 512; i++) assertEquals(orig[i], re[i], 1e-9);
    }
}
