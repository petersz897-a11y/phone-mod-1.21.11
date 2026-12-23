package dev.craftphone.voice;

import dev.craftphone.video.RtcSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cleans the microphone before it is encoded: echo cancellation, noise suppression, automatic gain. WebRTC's audio
 * processing does the work; if its library can't load, the pure-Java {@link EchoCanceller} removes echo only.
 * What counts as echo is what the speakers really play (loopback of the output device: call, Minecraft, other apps),
 * or just the call's own sound when loopback is not possible. Without an echo (headphones) the voice is left alone.
 * Threads: {@link #playback} speaker thread, {@link #process} microphone thread, loopback writes on its own.
 */
class VoiceProcessor implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final int FRAME = AudioEngine.FRAME;
    private static final long FRAME_NANOS = 20_000_000;
    private static final int SETTLED = 15; // frames until the microphone clock has seen an arrival without delay

    private final AudioTimeline reference = new AudioTimeline(20);
    private final AudioTimeline.Clock micClock = new AudioTimeline.Clock(), ownClock = new AudioTimeline.Clock();
    private final EchoAligner aligner = new EchoAligner();
    private final short[] ref = new short[FRAME], oldMic = new short[FRAME], oldRef = new short[FRAME];
    private final String speaker;
    private WebRtcProcessor webrtc;
    private EchoCanceller java;
    private volatile LoopbackCapture loopback;
    private boolean echo, noise, gain;
    private int frames;
    private volatile boolean cancelling; // an echo was heard
    private volatile String canceller; // null until the first frame, or while echo cancellation is off

    /** speakerDevice: the output the call plays on; null follows the Windows default. */
    VoiceProcessor(String speakerDevice) { speaker = speakerDevice; }

    /** Speaker thread: a frame just before it goes to the sound card. */
    void playback(short[] pcm, long now) {
        long at = ownClock.tick(now, FRAME_NANOS);
        if (!loopbackActive()) reference.write(pcm, 1, pcm.length, at); // it is heard later; the aligner finds out how much
    }

    /** Loopback thread: what the output device plays. */
    void played(short[] stereo, int frames, long startNanos) { reference.write(stereo, 2, frames, startNanos); }

    boolean loopbackActive() { LoopbackCapture l = loopback; return l != null && l.active(); }

    /** Microphone thread: replaces the 20 ms frame that just arrived with the cleaned one. */
    void process(short[] pcm, long now, boolean wantEcho, boolean wantNoise, boolean wantGain) {
        long at = micClock.tick(now, FRAME_NANOS);
        if (++frames == SETTLED) reference.reset(); // or it would glide away from the first guess (up to 10 ms off) for seconds
        if (wantEcho != echo || wantNoise != noise || wantGain != gain || webrtc == null && java == null) configure(wantEcho, wantNoise, wantGain);
        if (!echo) { if (webrtc != null && (noise || gain)) clean(pcm, ref); return; }
        reference.read(ref, FRAME, at);
        if (aligner.align(pcm, ref)) {
            // An echo appeared or moved. The canceller starts over with the last quarter second, aligned this time, so it knows the room at once.
            cancelling = true;
            if (webrtc != null) webrtc.restartEcho();
            for (int ago = EchoAligner.RECALL - 1; ago > 0; ago--) { aligner.recall(ago, oldMic, oldRef); clean(oldMic, oldRef); }
            aligner.recall(0, pcm, ref);
        } else if (cancelling && !aligner.found()) {
            cancelling = false;
            if (webrtc != null) webrtc.configure(false, noise, gain);
        }
        clean(pcm, ref);
    }

    private void clean(short[] pcm, short[] ref) {
        if (webrtc == null) { if (cancelling) java.process(ref, pcm); return; }
        try { webrtc.process(pcm, ref); }
        catch (RuntimeException e) {
            LOG.warn("[CraftPhone] {}; using the built-in echo canceller", e.getMessage());
            fallBack(e.getMessage());
        }
    }

    private void configure(boolean wantEcho, boolean wantNoise, boolean wantGain) {
        echo = wantEcho; noise = wantNoise; gain = wantGain;
        if (webrtc != null) webrtc.configure(echo && cancelling, noise, gain);
        else if (java == null) {
            if (webRtcAvailable()) webrtc = new WebRtcProcessor(echo && cancelling, noise, gain);
            else fallBack(null);
        }
        canceller = !echo ? null : webrtc != null ? "WebRTC" : "built-in";
        if (echo && loopback == null) loopback = openLoopback();
        else if (!echo && loopback != null) { loopback.close(); loopback = null; }
    }

    private void fallBack(String why) {
        if (webrtc != null) webrtc.close();
        webrtc = null;
        java = new EchoCanceller();
        if (echo) canceller = "built-in";
    }

    boolean webRtcAvailable() { return RtcSupport.available(); }
    LoopbackCapture openLoopback() { return LoopbackCapture.device(speaker, this::played); }

    /** One line for the user: which canceller runs and what it treats as echo. Null while echo cancellation is off. */
    String status() {
        String c = canceller;
        LoopbackCapture l = loopback;
        if (c == null || l == null) return null;
        return c + (cancelling ? "" : ", no echo heard yet") + (l.active() ? ", all sound on " + l.deviceName() : ", call sound only (" + (l.error() == null ? "starting" : l.error()) + ")");
    }

    /** After both audio threads ended. */
    @Override public void close() {
        if (loopback != null) loopback.close();
        if (webrtc != null) webrtc.close();
    }
}
