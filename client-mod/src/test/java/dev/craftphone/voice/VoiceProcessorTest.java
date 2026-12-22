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
        assertTrue(erle > (webrtc ? 25 : 10), "echo reduced by " + erle + " dB");
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void removesTheCallsOwnSoundWithoutLoopback(boolean webrtc) {
        AecSimulation s = room();
        s.run(12, new AecSimulation.Processor(webrtc, false, true, false, false));
        double erle = s.erle(4, 12);
        System.out.printf("webrtc=%b, own sound: ERLE %.1f dB%n", webrtc, erle);
        assertTrue(erle > (webrtc ? 25 : 10), "echo reduced by " + erle + " dB");
    }

    @Test void realignsWithinHalfASecondAfterADelayJump() {
        for (double[] j : new double[][]{{0.03, 0.15}, {0.13, 0.01}}) {
            AecSimulation s = room(), steady = room();
            s.gameOn = steady.gameOn = true;
            s.jumpAt = 9;
            s.latency = j[0];
            s.latencyAfter = steady.latency = steady.latencyAfter = j[1];
            s.run(12.2, new AecSimulation.Processor(true, true, true, false, false));
            steady.run(12.2, new AecSimulation.Processor(true, true, true, false, false));
            int ms = s.realignMs(9, steady);
            System.out.printf("jump %.0f -> %.0f ms: realigned in %d ms%n", j[0] * 1000, j[1] * 1000, ms);
            assertTrue(ms < 500, "realigned in " + ms + " ms");
        }
    }

    @Test void leavesTheMicrophoneAloneWhenEverythingIsOff() {
        AecSimulation s = room();
        s.echoOn = false; s.noise = 0; s.nearFrom = 0;
        s.run(2, new AecSimulation.Processor(true, true, false, false, false));
        for (int i = 0; i < 2 * AudioEngine.RATE - AudioEngine.FRAME; i++) assertEquals(EchoCancellerTest.pcm(s.near[i]), s.out[i], 0);
    }
}
