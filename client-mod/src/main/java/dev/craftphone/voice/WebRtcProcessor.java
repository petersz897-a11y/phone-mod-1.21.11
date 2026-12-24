package dev.craftphone.voice;

import dev.onvoid.webrtc.media.audio.AudioProcessing;
import dev.onvoid.webrtc.media.audio.AudioProcessingConfig;
import dev.onvoid.webrtc.media.audio.AudioProcessingStreamConfig;

/**
 * WebRTC's Audio Processing Module, the one browsers use: echo cancellation (AEC3), noise suppression and automatic
 * gain, on 10 ms frames. Create it only after
 * {@link dev.craftphone.video.RtcSupport#available()} returned true. Microphone thread only.
 */
final class WebRtcProcessor implements AutoCloseable {
    private static final int HALF = AudioEngine.FRAME / 2;
    private static final AudioProcessingStreamConfig MONO = new AudioProcessingStreamConfig(AudioEngine.RATE, 1);

    private final AudioProcessing apm = new AudioProcessing();
    private final byte[] in = new byte[HALF * 2], ref = new byte[HALF * 2], out = new byte[HALF * 2];

    private boolean noise, gain;

    WebRtcProcessor(boolean echo, boolean noise, boolean gain) { configure(echo, noise, gain); }

    /** Forgets the learned echo path; noise suppression and gain keep what they learned. */
    void restartEcho() {
        configure(false, noise, gain);
        configure(true, noise, gain);
    }

    /** Can be called while running; only the parts that changed start afresh. */
    void configure(boolean echo, boolean noise, boolean gain) {
        this.noise = noise; this.gain = gain;
        AudioProcessingConfig c = new AudioProcessingConfig();
        c.echoCanceller.enabled = echo;
        c.highPassFilter.enabled = true; // below 100 Hz there is only rumble
        c.noiseSuppression.enabled = noise;
        c.noiseSuppression.level = AudioProcessingConfig.NoiseSuppression.Level.MODERATE;
        c.gainControllerDigital.enabled = gain;
        c.gainControllerDigital.adaptiveDigital.enabled = gain;
        c.gainControllerDigital.adaptiveDigital.initialGainDb = 0; // the default, 15 dB, blew up the first second of every call
        apm.applyConfig(c);
    }

    /** Replaces a 20 ms microphone frame with the cleaned one. reference: what the speakers played for the same moment. */
    void process(short[] mic, short[] reference) {
        for (int off = 0; off < mic.length; off += HALF) {
            bytes(reference, off, ref);
            bytes(mic, off, in);
            int e = apm.processReverseStream(ref, MONO, MONO, out);
            if (e == 0) e = apm.processStream(in, MONO, MONO, out);
            if (e != 0) throw new IllegalStateException("WebRTC audio processing failed: " + e);
            for (int i = 0; i < HALF; i++) mic[off + i] = (short) ((out[2 * i] & 0xFF) | (out[2 * i + 1] << 8));
        }
    }

    private static void bytes(short[] from, int off, byte[] to) {
        for (int i = 0; i < HALF; i++) { to[2 * i] = (byte) from[off + i]; to[2 * i + 1] = (byte) (from[off + i] >> 8); }
    }

    @Override public void close() { apm.dispose(); }
}
