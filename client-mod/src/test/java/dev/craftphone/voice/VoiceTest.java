package dev.craftphone.voice;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoiceTest {
    private static byte[] p(int n) { return new byte[]{(byte) n}; }

    @Test void jitterBufferWaitsThenReordersAndReportsGaps() {
        JitterBuffer jb = new JitterBuffer();
        jb.push(1, p(1));
        assertNull(jb.pull(), "waits for 3 packets before playing");
        jb.push(3, p(3));
        jb.push(2, p(2));
        assertEquals(1, jb.pull()[0]);
        assertEquals(2, jb.pull()[0], "out-of-order arrival is reordered");
        assertEquals(3, jb.pull()[0]);
        jb.push(5, p(5));
        assertSame(JitterBuffer.LOST, jb.pull(), "4 never arrived");
        assertEquals(5, jb.pull()[0]);
        jb.push(2, p(2));
        assertEquals(0, jb.size(), "late packets are dropped");
    }

    @Test void lostPacketExposesTheNextOneForErrorCorrection() {
        JitterBuffer jb = new JitterBuffer();
        jb.push(0, p(0));
        jb.push(2, p(2));
        jb.push(3, p(3));
        assertEquals(0, jb.pull()[0]);
        assertSame(JitterBuffer.LOST, jb.pull());
        assertNotNull(jb.peekNext(), "packet 2 is available to recover packet 1 with in-band FEC");
    }

    @Test void jitterBufferHandles16BitWraparound() {
        JitterBuffer jb = new JitterBuffer();
        jb.push(65534, p(1));
        jb.push(65535, p(2));
        jb.push(0, p(3));
        jb.push(1, p(4));
        for (int want = 1; want <= 4; want++) assertEquals(want, jb.pull()[0]);
    }

    @Test void jitterBufferStopsAfterSilenceAndSkipsAheadWhenFarBehind() {
        JitterBuffer jb = new JitterBuffer();
        for (int i = 0; i < 3; i++) jb.push(i, p(i));
        for (int i = 0; i < 3; i++) jb.pull();
        for (int i = 0; i < JitterBuffer.MAX_MISSES + 1; i++) jb.pull();
        assertFalse(jb.isPlaying(), "long silence ends the talk spurt");
        JitterBuffer behind = new JitterBuffer();
        for (int i = 0; i < 40; i++) behind.push(i, p(i));
        assertTrue(behind.size() <= JitterBuffer.MAX, "queue never exceeds 500 ms");
    }

    @Test void opusRoundTripKeepsTheSignal() throws Exception {
        OpusEncoder enc = new OpusEncoder(48000, 1, OpusApplication.OPUS_APPLICATION_VOIP);
        enc.setBitrate(24000);
        enc.setUseInbandFEC(true);
        enc.setPacketLossPercent(10);
        OpusDecoder dec = new OpusDecoder(48000, 1);
        short[] in = new short[AudioEngine.FRAME], out = new short[AudioEngine.FRAME];
        byte[] pkt = new byte[1275];
        double energyIn = 0, energyOut = 0;
        for (int f = 0; f < 25; f++) { // half a second of a 440 Hz tone
            for (int i = 0; i < in.length; i++) in[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * (f * in.length + i) / 48000.0));
            int len = enc.encode(in, 0, AudioEngine.FRAME, pkt, 0, pkt.length);
            assertTrue(len > 0 && len < 200, "a 20 ms voice frame at 24 kbps is small: " + len);
            int n = dec.decode(pkt, 0, len, out, 0, AudioEngine.FRAME, false);
            assertEquals(AudioEngine.FRAME, n);
            if (f > 5) for (int i = 0; i < n; i++) { energyIn += in[i] * (double) in[i]; energyOut += out[i] * (double) out[i]; }
        }
        double ratio = energyOut / energyIn;
        assertTrue(ratio > 0.5 && ratio < 1.5, "decoded energy close to input: " + ratio);
        assertEquals(AudioEngine.FRAME, dec.decode(null, 0, 0, out, 0, AudioEngine.FRAME, false), "packet-loss concealment produces a frame");
    }

    @Test void noiseGateOpensOnSpeechAndHoldsBriefly() {
        AudioEngine.NoiseGate g = new AudioEngine.NoiseGate();
        for (int i = 0; i < 50; i++) assertFalse(g.open(0.002f), "background hiss stays closed");
        assertTrue(g.open(0.2f), "speech opens the gate");
        assertTrue(g.open(0.001f), "held open right after speech so word endings aren't cut");
        for (int i = 0; i < 20; i++) g.open(0.001f);
        assertFalse(g.open(0.001f));
    }
}
