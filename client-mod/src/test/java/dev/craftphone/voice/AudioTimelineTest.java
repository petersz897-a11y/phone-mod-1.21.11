package dev.craftphone.voice;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AudioTimelineTest {
    private static final int RATE = AudioEngine.RATE, FRAME = AudioEngine.FRAME;
    private static final long T0 = 5_000_000_000L;

    /** A 200 Hz tone whose phase tells which moment of playback a sample belongs to. */
    private static short tone(double seconds) { return (short) Math.round(12000 * Math.sin(2 * Math.PI * 200 * seconds)); }

    /** Largest error against the tone that should be there, over one read frame. */
    private static double error(short[] got, double endSeconds) {
        double worst = 0;
        for (int i = 0; i < FRAME; i++) worst = Math.max(worst, Math.abs(got[i] - tone(endSeconds - 0.02 - (FRAME - i) / (double) RATE)));
        return worst;
    }

    /** How late the tone in the frame is against the tone that should be there, in milliseconds (from its phase). */
    private static double lateMs(short[] got, double endSeconds) {
        double s = 0, c = 0;
        for (int i = 0; i < FRAME; i++) {
            double w = 2 * Math.PI * 200 * (endSeconds - 0.02 - (FRAME - i) / (double) RATE);
            s += got[i] * Math.sin(w);
            c += got[i] * Math.cos(w);
        }
        return -Math.atan2(c, s) / (2 * Math.PI * 200) * 1000;
    }

    @Test void staysAlignedForTenMinutesWhileTheClocksDrift() {
        for (double ppm : new double[]{-300, 0, 150, 300}) {
            AudioTimeline ref = new AudioTimeline(20);
            AudioTimeline.Clock clock = new AudioTimeline.Clock();
            Random r = new Random(1);
            short[] packet = new short[480 * 2], out = new short[FRAME];
            long packets = 0;
            double min = 9, max = -9, shake = 0, before = 0;
            for (long k = 1; k < 30_000; k++) { // microphone frames: 10 minutes
                double t = k * FRAME / (RATE * (1 + ppm * 1e-6));
                for (; (packets + 1) * 0.01 < t; packets++) { // the speaker clock is the true one here
                    for (int i = 0; i < 480; i++) packet[2 * i] = packet[2 * i + 1] = tone(packets * 0.01 + i / (double) RATE);
                    ref.write(packet, 2, 480, T0 + packets * 10_000_000 + (long) (r.nextGaussian() * 200_000));
                }
                long arrival = T0 + (long) (t * 1e9 + r.nextDouble() * 4e6 + (r.nextInt(500) == 0 ? 60e6 : 0)); // up to 4 ms late, sometimes 60
                ref.read(out, FRAME, clock.tick(arrival, 20_000_000));
                if (k > 1500) { double late = lateMs(out, t); min = Math.min(min, late); max = Math.max(max, late); if (k % 50 == 0) { if (before != 0) shake = Math.max(shake, Math.abs(late - before)); before = late; } }
            }
            assertEquals(0, ref.jumps(), ppm + " ppm: no jumps");
            System.out.printf("%+.0f ppm: offset %.3f..%.3f ms over 10 minutes, largest change in 1 s %.4f ms, measured %.1f ppm%n", ppm, min, max, shake, ref.driftPpm());
            assertTrue(min > -2.4 && max < 2.4 && max - min < 0.4, ppm + " ppm: a small constant offset, " + min + ".." + max + " ms");
        }
    }

    @Test void silenceWhileNothingPlaysThenAlignedAtOnce() {
        AudioTimeline ref = new AudioTimeline(20);
        short[] packet = new short[480], out = new short[FRAME];
        for (int p = 0; p < 200; p++) {
            if (p >= 50 && p < 150) continue; // Windows delivers nothing for a second
            for (int i = 0; i < 480; i++) packet[i] = tone(p * 0.01 + i / (double) RATE);
            ref.write(packet, 1, 480, T0 + p * 10_000_000L);
            if (p % 2 == 1) {
                double end = (p + 1) * 0.01;
                ref.read(out, FRAME, T0 + (long) (end * 1e9));
                if (p > 5 && p < 50 || p > 155) assertTrue(error(out, end) < 100, "aligned at packet " + p);
            }
            if (p == 49) for (int q = 51; q < 150; q += 2) {
                ref.read(out, FRAME, T0 + (q + 1) * 10_000_000L);
                if (q > 55) for (short v : out) assertEquals(0, v);
            }
        }
        assertEquals(0, ref.jumps());
    }

    @Test void laterAudioReplacesWhatWasWrittenAheadForTheSameTime() {
        AudioTimeline ref = new AudioTimeline(20);
        short[] ahead = new short[FRAME], out = new short[FRAME], real = new short[FRAME];
        java.util.Arrays.fill(ahead, (short) 1000);
        java.util.Arrays.fill(real, (short) 2000);
        for (int i = 0; i < 10; i++) ref.write(ahead, 1, FRAME, T0 + i * 20_000_000L);
        ref.read(out, FRAME, T0 + 60_000_000L);
        for (int i = 3; i < 10; i++) ref.write(real, 1, FRAME, T0 + i * 20_000_000L); // loopback took over at 60 ms
        for (int k = 4; k <= 8; k++) ref.read(out, FRAME, T0 + k * 20_000_000L);
        for (short v : out) assertEquals(2000, v, 2);
        assertEquals(0, ref.jumps());
    }

    /** As measured with a USB microphone: 31.25 ms at a time, handed over on a 10 ms grid; readFrame subtracts what still waits. */
    @Test void microphoneDriversThatDeliverInBlocksDoNotLookLikeLostAudio() {
        AudioTimeline.Clock clock = new AudioTimeline.Clock();
        Random r = new Random(2);
        double min = 1e9, max = -1e9;
        for (int k = 1; k < 30_000; k++) {
            double block = Math.ceil(k * 20 / 31.25) * 31.25, seen = Math.ceil(block / 10) * 10 + r.nextDouble() * 2;
            double late = clock.tick(T0 + (long) ((seen - (block - k * 20)) * 1e6), 20_000_000) / 1e6 - T0 / 1e6 - k * 20;
            if (k > 250) { min = Math.min(min, late); max = Math.max(max, late); }
        }
        assertTrue(max - min < 2, "the clock wanders by " + (max - min) + " ms");
    }

    @Test void clockMovesOnWithin300MsWhenMicrophoneAudioWasLost() {
        AudioTimeline.Clock clock = new AudioTimeline.Clock();
        long lost = 80_000_000, got = 0;
        for (int k = 0; k < 100; k++) got = clock.tick(T0 + k * 20_000_000L, 20_000_000);
        assertEquals(T0 + 99 * 20_000_000L, got, 100_000);
        for (int k = 100; k < 115; k++) got = clock.tick(T0 + k * 20_000_000L + lost, 20_000_000);
        assertEquals(T0 + 114 * 20_000_000L + lost, got, 1_000_000);
    }
}
