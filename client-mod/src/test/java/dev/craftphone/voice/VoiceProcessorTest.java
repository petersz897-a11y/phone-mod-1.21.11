package dev.craftphone.voice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** The whole microphone processing in a simulated room with drifting clocks (see {@link AecSimulation}), WebRTC and fallback. */
class VoiceProcessorTest {
    private static AecSimulation room() {
        AecSimulation s = new AecSimulation(EchoCancellerTest.speech(1, 60 * AudioEngine.RATE), EchoCancellerTest.speech(8, 60 * AudioEngine.RATE));
        s.ppm = 100;
        return s;
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void removesCallAndGameSoundWithLoopback(boolean webrtc) {
        AecSimulation s = room();
        s.gameOn = true;
        s.run(12, new AecSimulation.Processor(webrtc, true, true, false, false));
        double erle = s.erle(4, 12);
        System.out.printf("webrtc=%b, call+game: ERLE %.1f dB%n", webrtc, erle);
        assertTrue(erle > (webrtc ? 20 : 8), "echo reduced by " + erle + " dB");
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void removesTheCallsOwnSoundWithoutLoopback(boolean webrtc) {
        AecSimulation s = room();
        s.run(12, new AecSimulation.Processor(webrtc, false, true, false, false));
        double erle = s.erle(4, 12);
        System.out.printf("webrtc=%b, own sound: ERLE %.1f dB%n", webrtc, erle);
        assertTrue(erle > (webrtc ? 20 : 8), "echo reduced by " + erle + " dB");
    }

    /** Loud game sound that is not in the reference teaches the built-in canceller a wrong room (5 dB louder with real sounds). */
    @Test void builtInCancellerDoesNotMakeUnknownSoundLouder() {
        AecSimulation s = room();
        s.gameOn = true;
        for (int i = 0; i < s.call.length; i++) { if (i / AudioEngine.RATE % 10 >= 4) s.call[i] *= 0.3f; s.game[i] *= 3; }
        s.run(40, new AecSimulation.Processor(false, false, true, false, false));
        for (int t = 0; t < 40; t += 5) assertTrue(s.erle(t, t + 5) > -0.1, "from " + t + " s: " + s.erle(t, t + 5) + " dB");
    }

    @Test void echoIsGoneHalfASecondAfterADelayJump() {
        for (double[] j : new double[][]{{0.03, 0.15}, {0.13, 0.01}}) {
            AecSimulation s = room(), steady = room();
            s.jumpAt = 9;
            s.latency = j[0];
            s.latencyAfter = steady.latency = steady.latencyAfter = j[1];
            s.run(12.2, new AecSimulation.Processor(true, true, true, false, false));
            steady.run(12.2, new AecSimulation.Processor(true, true, true, false, false));
            int ms = s.realignMs(9, steady);
            System.out.printf("jump %.0f -> %.0f ms: echo let through for %d ms%n", j[0] * 1000, j[1] * 1000, ms);
            assertTrue(ms < 500, "echo let through for " + ms + " ms");
        }
    }

    /** Call and game sound: the reference is right again in time (how fast WebRTC then settles depends on the sound, see reports/aec.md). */
    @Test void findsTheNewDelayWithinHalfASecond() {
        for (double at = 7; at < 12; at += 0.7) {
            AecSimulation s = room();
            s.gameOn = true;
            s.jumpAt = at;
            s.latencyAfter = 0.15;
            AudioTimeline reference = new AudioTimeline(20);
            AudioTimeline.Clock clock = new AudioTimeline.Clock();
            EchoAligner aligner = new EchoAligner();
            short[] ref = new short[AudioEngine.FRAME];
            double[] before = {0};
            s.run(at + 0.5, new AecSimulation.Chain() {
                private int frames;
                public void loopback(short[] mono, long t) { reference.write(mono, 1, mono.length, t); }
                public void ownSound(short[] f, long t) { }
                public void mic(short[] f, long t) {
                    long now = clock.tick(t, 20_000_000);
                    if (++frames == VoiceProcessor.SETTLED) reference.reset();
                    reference.read(ref, ref.length, now);
                    if (frames == (int) (s.jumpAt * 50)) before[0] = aligner.delayMs();
                    aligner.align(f, ref);
                }
            });
            assertEquals(before[0] + 120, aligner.delayMs(), 5, "delay after the jump at " + at);
        }
    }

    @Test void leavesTheVoiceAloneOnHeadphones() {
        AecSimulation s = room();
        s.echoOn = false; s.gameOn = true; s.nearFrom = 0;
        s.run(20, new AecSimulation.Processor(true, true, true, false, false));
        double in = 0, out = 0;
        for (int i = 0; i < 19 * AudioEngine.RATE; i++) { in += s.near[i] * s.near[i]; out += Math.pow(s.out[i] / 32768.0, 2); }
        double db = 10 * Math.log10(out / in);
        assertTrue(Math.abs(db) < 2, "voice changed by " + db + " dB");
    }

    @Test void leavesTheMicrophoneAloneWhenEverythingIsOff() {
        AecSimulation s = room();
        s.echoOn = false; s.noise = 0; s.nearFrom = 0;
        s.run(2, new AecSimulation.Processor(true, true, false, false, false));
        for (int i = 0; i < 2 * AudioEngine.RATE - AudioEngine.FRAME; i++) assertEquals(EchoCancellerTest.pcm(s.near[i]), s.out[i], 0);
    }
}
