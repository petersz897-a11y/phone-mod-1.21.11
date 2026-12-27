package dev.craftphone.voice;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;
import io.github.jaredmdobson.concentus.OpusSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/**
 * Microphone capture -> echo, noise and gain processing -> noise gate -> Opus encode -> sender, and receiver -> per-speaker jitter buffer -> Opus decode
 * -> mix -> speakers. 48 kHz mono, 20 ms frames. Runs on two daemon threads, never on Minecraft's render thread.
 * All audio lines are closed in stop().
 */
public final class AudioEngine {
    public static final int RATE = 48_000, FRAME = 960, FRAME_BYTES = FRAME * 2;
    static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");

    /** Supplies 20 ms PCM frames instead of a microphone (tests, or no capture device). */
    public interface FrameSource { boolean read(short[] frame); }

    public interface PacketSink { void send(int seq, byte[] opus, int len); }

    public record Options(String micDevice, String speakerDevice, float volume, boolean noiseGate, boolean pushToTalk, boolean echoCancellation,
                          boolean noiseSuppression, boolean autoGain) {}

    private static final class Speaker {
        final JitterBuffer buffer = new JitterBuffer();
        final OpusDecoder decoder;
        volatile float level;
        volatile long lastPacket;
        Speaker() throws OpusException { decoder = new OpusDecoder(RATE, 1); }
    }

    /** Recording Studio's tap on the decoded call mix (48 kHz mono, 20 ms frames); null when not recording. */
    public static volatile java.util.function.Consumer<short[]> recordingTap;

    private final Map<Long, Speaker> speakers = new ConcurrentHashMap<>();
    private final PacketSink sink;
    private final FrameSource testSource;
    private volatile Options options;
    private volatile boolean running, muted;
    private volatile BooleanSupplier pushToTalkHeld = () -> false;
    private volatile float micLevel;
    private volatile String error;
    private volatile long packetsSent, packetsReceived, framesPlayed;
    private volatile TargetDataLine mic;
    private volatile SourceDataLine out;
    private volatile boolean stopped; // for good: a start that comes late must not switch the microphone on again
    private Thread captureThread, playbackThread;
    private volatile VoiceProcessor processor;

    public AudioEngine(Options options, PacketSink sink, FrameSource testSource) {
        this.options = options;
        this.sink = sink;
        this.testSource = testSource;
    }

    // ---- devices ----
    public static List<String> captureDevices() { return devices(TargetDataLine.class); }
    public static List<String> playbackDevices() { return devices(SourceDataLine.class); }

    private static List<String> devices(Class<?> lineType) {
        List<String> out = new ArrayList<>();
        DataLine.Info info = new DataLine.Info(lineType, FORMAT);
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
            try { if (AudioSystem.getMixer(mi).isLineSupported(info)) out.add(mi.getName()); } catch (Exception ignored) {}
        }
        return out;
    }

    private static Mixer.Info find(String name) {
        if (name == null || name.isEmpty()) return null;
        for (Mixer.Info mi : AudioSystem.getMixerInfo()) if (mi.getName().equals(name)) return mi;
        return null; // device unplugged: fall back to the system default
    }

    // ---- lifecycle ----
    /** Opening and closing sound devices can take long, so the game never waits for it. */
    public void startLater() { later("CraftPhone-AudioStart", this::start); }
    public void stopLater() { stopped = true; later("CraftPhone-AudioStop", this::stop); }
    private static void later(String name, Runnable r) { Thread t = new Thread(r, name); t.setDaemon(true); t.start(); }

    public synchronized void start() {
        if (running || stopped) return;
        running = true;
        error = null;
        Mixer.Info speaker = find(options.speakerDevice());
        processor = new VoiceProcessor(speaker == null || speaker.equals(AudioSystem.getMixer(null).getMixerInfo()) ? null : speaker.getName());
        try {
            out = (SourceDataLine) AudioSystem.getMixer(speaker).getLine(new DataLine.Info(SourceDataLine.class, FORMAT));
            out.open(FORMAT, FRAME_BYTES * 4);
            out.start();
        } catch (Exception e) {
            error = "Speaker unavailable: " + e.getMessage();
            LOG.warn("[CraftPhone] {}", error);
        }
        if (testSource == null) {
            try {
                mic = (TargetDataLine) AudioSystem.getMixer(find(options.micDevice())).getLine(new DataLine.Info(TargetDataLine.class, FORMAT));
                mic.open(FORMAT, FRAME_BYTES * 10); // read as soon as it arrives, so only a stall ever fills it
                mic.start();
            } catch (Exception e) {
                error = "Microphone unavailable (check Windows privacy settings): " + e.getMessage();
                LOG.warn("[CraftPhone] {}", error);
            }
        }
        VoiceProcessor p = processor;
        captureThread = new Thread(() -> { try (p) { captureLoop(p); } }, "CraftPhone-Mic"); // its native parts are closed by the thread that uses them
        playbackThread = new Thread(this::playbackLoop, "CraftPhone-Speaker");
        captureThread.setDaemon(true);
        playbackThread.setDaemon(true);
        captureThread.start();
        playbackThread.start();
    }

    public void stop() {
        Thread c, p;
        stopped = true;
        synchronized (this) {
            if (!running) return;
            running = false;
            c = captureThread; p = playbackThread;
        }
        if (mic != null) { mic.stop(); mic.close(); }
        if (out != null) { out.stop(); out.close(); }
        try { if (c != null) c.join(500); if (p != null) p.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        mic = null; out = null;
        speakers.clear();
        micLevel = 0;
    }

    public boolean running() { return running; }
    /** Whether audio can be captured: a microphone opened, or a test source. */
    public boolean micAvailable() { return testSource != null || mic != null; }
    public void setMuted(boolean m) { muted = m; }
    public boolean muted() { return muted; }
    public void setOptions(Options o) { options = o; }
    public void setPushToTalk(BooleanSupplier held) { pushToTalkHeld = held; }
    public float micLevel() { return micLevel; }
    public String error() { return error; }
    /** Which echo canceller runs and what it removes, for the user; null while it is off. */
    public String echoStatus() { VoiceProcessor p = processor; return running && p != null ? p.status() : null; }
    public long packetsSent() { return packetsSent; }
    public long packetsReceived() { return packetsReceived; }
    public long framesPlayed() { return framesPlayed; }

    /** Smoothed loudness 0..1 of a remote speaker, for "speaking" indicators. */
    public float speakerLevel(long userId) {
        Speaker s = speakers.get(userId);
        return s == null || System.currentTimeMillis() - s.lastPacket > 300 ? 0 : s.level;
    }

    /** Whether the microphone frame would currently be sent (not muted, gate open, push-to-talk held if enabled). */
    public boolean transmitting() { return transmitting; }
    private volatile boolean transmitting;

    // ---- receive ----
    public void receive(long sender, int seq, byte[] opus) {
        Speaker s = speakers.computeIfAbsent(sender, k -> {
            try { return new Speaker(); } catch (OpusException e) { throw new IllegalStateException(e); }
        });
        s.lastPacket = System.currentTimeMillis();
        s.buffer.push(seq, opus);
        packetsReceived++;
    }

    public void forget(long sender) { speakers.remove(sender); }

    // ---- capture ----
    private void captureLoop(VoiceProcessor processor) {
        OpusEncoder enc;
        try {
            enc = new OpusEncoder(RATE, 1, OpusApplication.OPUS_APPLICATION_VOIP);
            enc.setBitrate(24_000);
            enc.setSignalType(OpusSignal.OPUS_SIGNAL_VOICE);
            enc.setComplexity(5);
            enc.setUseInbandFEC(true);
            enc.setPacketLossPercent(10);
        } catch (OpusException e) { error = "Opus encoder failed: " + e.getMessage(); return; }
        short[] pcm = new short[FRAME];
        byte[] raw = new byte[FRAME_BYTES], packet = new byte[1275];
        int seq = 0;
        NoiseGate gate = new NoiseGate();
        long nextTestFrame = System.nanoTime();
        while (running) {
            boolean got;
            long arrived;
            TargetDataLine line;
            if (testSource != null) {
                got = testSource.read(pcm);
                nextTestFrame = Math.max(nextTestFrame + 20_000_000L, System.nanoTime() - 100_000_000L); // on time like a sound card: sleeping 20 ms each takes longer and leaves gaps
                LockSupport.parkNanos(nextTestFrame - System.nanoTime());
                arrived = System.nanoTime();
            } else if ((line = mic) != null) {
                arrived = readFrame(line, raw, () -> running);
                for (int i = 0; i < FRAME; i++) pcm[i] = (short) ((raw[2 * i] & 0xFF) | (raw[2 * i + 1] << 8));
                got = arrived != 0;
            } else { sleepFrame(); continue; }
            if (!got) continue;
            Options o = options;
            processor.process(pcm, arrived, o.echoCancellation(), o.noiseSuppression(), o.autoGain());
            float rms = rms(pcm);
            micLevel = micLevel * 0.7f + Math.min(1f, rms * 4f) * 0.3f;
            boolean open = !options.noiseGate() || gate.open(rms);
            boolean ptt = !options.pushToTalk() || pushToTalkHeld.getAsBoolean();
            transmitting = !muted && open && ptt;
            if (!transmitting) continue; // nothing is sent while muted or silent
            try {
                int len = enc.encode(pcm, 0, FRAME, packet, 0, packet.length);
                sink.send(seq & 0xFFFF, packet, len);
                seq++;
                packetsSent++;
            } catch (Exception e) {
                LOG.debug("[CraftPhone] encode/send failed: {}", e.toString());
            }
        }
    }

    /**
     * Reads 20 ms from the microphone and returns when they arrived (0: stopped). Drivers hand over larger blocks (31 ms
     * with a USB microphone) and a blocking read looks only every 15 ms: that jitter would shake the echo reference.
     */
    static long readFrame(TargetDataLine mic, byte[] raw, BooleanSupplier running) {
        while (mic.available() < FRAME_BYTES) {
            if (!running.getAsBoolean()) return 0;
            LockSupport.parkNanos(1_000_000);
        }
        if (mic.read(raw, 0, FRAME_BYTES) < FRAME_BYTES) return 0;
        return System.nanoTime() - mic.available() / 2 * 1_000_000_000L / RATE; // what is still waiting came after this frame
    }

    // ---- playback ----
    private void playbackLoop() {
        short[] frame = new short[FRAME], played = new short[FRAME];
        int[] mix = new int[FRAME];
        byte[] bytes = new byte[FRAME_BYTES];
        long nextFrameAt = System.nanoTime();
        while (running) {
            java.util.Arrays.fill(mix, 0);
            float vol = options.volume();
            for (Speaker s : speakers.values()) {
                byte[] p = s.buffer.pull();
                if (p == null) { s.level *= 0.8f; continue; }
                int n;
                try {
                    if (p == JitterBuffer.LOST) {
                        byte[] nextPkt = s.buffer.peekNext();
                        n = nextPkt != null ? s.decoder.decode(nextPkt, 0, nextPkt.length, frame, 0, FRAME, true) // in-band FEC
                                : s.decoder.decode(null, 0, 0, frame, 0, FRAME, false);                            // concealment
                    } else {
                        n = s.decoder.decode(p, 0, p.length, frame, 0, FRAME, false);
                    }
                } catch (OpusException e) { continue; }
                for (int i = 0; i < n; i++) mix[i] += frame[i];
                s.level = s.level * 0.6f + Math.min(1f, rms(frame) * 4f) * 0.4f;
            }
            for (int i = 0; i < FRAME; i++) {
                int v = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(mix[i] * vol)));
                played[i] = (short) v;
                bytes[2 * i] = (byte) v;
                bytes[2 * i + 1] = (byte) (v >> 8);
            }
            processor.playback(played, System.nanoTime());
            java.util.function.Consumer<short[]> tap = recordingTap;
            if (tap != null) tap.accept(played.clone()); // Recording Studio: the call mix, only while a consented recording runs
            SourceDataLine line = out; // stop() may clear it at any moment
            if (line != null && line.isOpen()) {
                line.write(bytes, 0, FRAME_BYTES); // blocks: the sound card paces this loop
            } else {
                nextFrameAt += 20_000_000L;
                long wait = nextFrameAt - System.nanoTime();
                if (wait > 0) try { Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000)); } catch (InterruptedException e) { return; }
            }
            framesPlayed++;
        }
    }

    private static void sleepFrame() { try { Thread.sleep(20); } catch (InterruptedException ignored) { } }

    static float rms(short[] pcm) {
        double sum = 0;
        for (short v : pcm) sum += (double) v * v;
        return (float) (Math.sqrt(sum / pcm.length) / 32768.0);
    }

    /** Opens above a threshold that adapts to background noise; stays open 300 ms after speech so words aren't clipped. */
    static final class NoiseGate {
        private float noiseFloor = 0.01f;
        private int hold;
        boolean open(float rms) {
            if (rms < noiseFloor * 2f) noiseFloor = noiseFloor * 0.995f + rms * 0.005f; // learn background noise slowly
            float threshold = Math.max(0.008f, noiseFloor * 2.5f);
            if (rms > threshold) hold = 15;
            else if (hold > 0) hold--;
            return hold > 0;
        }
    }
}
