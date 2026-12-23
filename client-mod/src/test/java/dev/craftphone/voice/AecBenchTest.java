package dev.craftphone.voice;

import dev.craftphone.video.RtcSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.File;
import java.util.Locale;

/**
 * Measurements for reports/aec.md (minutes long, so only with CRAFTPHONE_AEC_BENCH=1). CRAFTPHONE_AEC_SPEECH: a folder
 * with far.wav and near.wav (48 kHz mono speech); without it, speech-like noise is used.
 */
@EnabledIfEnvironmentVariable(named = "CRAFTPHONE_AEC_BENCH", matches = "1")
class AecBenchTest {
    private static final int RATE = AudioEngine.RATE;

    static float[] speech(String name, long seed) {
        String dir = System.getenv("CRAFTPHONE_AEC_SPEECH");
        if (dir == null) return EchoCancellerTest.speech(seed, 60 * RATE);
        try (AudioInputStream in = AudioSystem.getAudioInputStream(new File(dir, name))) {
            byte[] b = in.readAllBytes();
            float[] s = new float[b.length / 2];
            for (int i = 0; i < s.length; i++) s[i] = (short) ((b[2 * i] & 0xFF) | (b[2 * i + 1] << 8)) / 32768f;
            return s;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** game.wav (a mix of real Minecraft sounds) if there is one, else synthetic note blocks. */
    static AecSimulation simulation(float[] far, float[] near) {
        AecSimulation s = new AecSimulation(far, near);
        String dir = System.getenv("CRAFTPHONE_AEC_SPEECH");
        if (dir != null && new File(dir, "game.wav").exists()) s.game = speech("game.wav", 0);
        return s;
    }

    private static final String[] NAMES = {"Java, call sound", "Java, loopback", "WebRTC, call sound", "WebRTC, loopback", "WebRTC, loopback +NS", "WebRTC, loopback +NS+AGC"};
    private static AecSimulation.Chain chain(int i) { return new AecSimulation.Processor(i > 1, i == 1 || i > 2, true, i > 3, i > 4); }

    @Test void table() {
        if (!RtcSupport.available()) throw new IllegalStateException(RtcSupport.error());
        float[] far = speech("far.wav", 1), near = speech("near.wav", 8);
        for (int i = 0; i < NAMES.length; i++) {
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "BENCH %-26s", NAMES[i]));
            for (boolean game : new boolean[]{false, true}) {
                AecSimulation s = simulation(far, near);
                s.ppm = 80; s.gameOn = game;
                s.run(20, chain(i));
                line.append(String.format(Locale.ROOT, " | %s ERLE %.1f dB (first 1 s %.1f), echo %.1f -> %.1f dBFS", game ? "call+game" : "call", s.erle(5, 20), s.erle(0, 1),
                        s.level(s.echoE, 5, 20), s.level(s.outE, 5, 20)));
            }
            AecSimulation s = simulation(far, near), alone = simulation(far, near);
            s.ppm = alone.ppm = 80; s.gameOn = true;
            s.nearFrom = alone.nearFrom = 8; s.nearTo = alone.nearTo = 16;
            s.run(20, chain(i));
            alone.call = new float[AecSimulation.LOOP];
            alone.run(20, chain(i)); // the same voice through the same processing, nothing playing
            line.append(" | double talk ").append(compare(s.out, alone.out, 9, 16));
            System.out.println(line);
        }
    }

    /** Correlation and level of the voice sent during double talk against the voice alone (best of +-10 ms). */
    static String compare(short[] got, short[] want, double from, double to) {
        double best = 0;
        int a = (int) (from * RATE), b = (int) (to * RATE);
        for (int lag = -480; lag <= 480; lag += 2) {
            double gw = 0, gg = 0, ww = 0;
            for (int i = a; i < b; i += 3) { gw += (double) got[i + lag] * want[i]; gg += (double) got[i + lag] * got[i + lag]; ww += (double) want[i] * want[i]; }
            best = Math.max(best, gw / Math.sqrt(gg * ww + 1));
        }
        double g = 0, w = 0;
        for (int i = a; i < b; i++) { g += (double) got[i] * got[i]; w += (double) want[i] * want[i]; }
        return String.format(Locale.ROOT, "voice corr %.3f level %+.1f dB", best, 10 * Math.log10(g / w));
    }

    @Test void tenMinutesPerConfiguration() {
        if (!RtcSupport.available()) throw new IllegalStateException(RtcSupport.error());
        float[] far = speech("far.wav", 1), near = speech("near.wav", 8);
        java.util.stream.IntStream.range(0, NAMES.length * 2).parallel().forEach(k -> {
            AecSimulation s = simulation(far, near);
            s.ppm = k % 2 == 0 ? 120 : -120; s.gameOn = true;
            s.run(600, chain(k / 2));
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "TEN MIN %-26s %+.0f ppm, ERLE per minute:", NAMES[k / 2], s.ppm));
            for (int m = 0; m < 10; m++) line.append(String.format(Locale.ROOT, " %.1f", s.erle(m * 60 + (m == 0 ? 5 : 0), m * 60 + 60)));
            double worst = 99;
            for (int t = 5; t < 595; t++) worst = Math.min(worst, s.level(s.echoE, t, t + 1) < -60 ? 99 : s.erle(t, t + 1));
            System.out.println(line.append(String.format(Locale.ROOT, "; worst second %.1f; CPU %.3f ms per 10 ms", worst, s.processNanos / 1e6 / s.outE.length / 2)));
        });
    }

    @Test void jumps() {
        float[] far = speech("far.wav", 1), near = speech("near.wav", 8);
        double[][] variants = System.getenv("CRAFTPHONE_AEC_SWEEP") == null ? new double[][]{{9, .5, 2, 2}} : new double[][]{{9, .5, 2, 2}, {7, .5, 2, 2}, {9, .7, 2, 2}, {9, .5, 1, 2}, {9, .5, 2, 1}, {7, .7, 1, 1}};
        for (double[] v : variants) for (int i = variants.length > 1 ? 3 : 0; i < 4; i++) for (boolean game : new boolean[]{false, true}) {
            EchoAligner.CLEAR = v[0]; EchoAligner.KEEP = v[1]; EchoAligner.RAMP = v[2]; EchoAligner.EV = (int) v[3];
            double[][] cases = new double[56][];
            for (int k = 0; k < cases.length; k++) cases[k] = new double[]{new double[]{.03, .13, .05, .02}[k % 4], new double[]{.15, .01, .07, .30}[k % 4], 7.1 + k * 0.67};
            int which = i;
            int[] ms = java.util.Arrays.stream(cases).parallel().mapToInt(c -> {
                AecSimulation s = simulation(far, near), steady = simulation(far, near);
                s.gameOn = steady.gameOn = game; s.ppm = steady.ppm = 80; s.jumpAt = c[2]; s.latency = c[0]; s.latencyAfter = steady.latency = steady.latencyAfter = c[1];
                s.run(c[2] + 3.2, chain(which));
                steady.run(c[2] + 3.2, chain(which));
                return s.realignMs(c[2], steady);
            }).sorted().toArray();
            System.out.printf(Locale.ROOT, "JUMP %s %-20s %s: %d of %d under 500 ms, median %d, 90%% %d, worst %d ms%n", java.util.Arrays.toString(v), NAMES[i], game ? "call+game" : "call     ",
                    java.util.Arrays.stream(ms).filter(m -> m < 500).count(), ms.length, ms[ms.length / 2], ms[ms.length * 9 / 10], ms[ms.length - 1]);
        }
    }
}
