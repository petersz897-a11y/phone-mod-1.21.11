package dev.craftphone.voice;

import java.util.Random;

/**
 * A desk with speakers and a microphone on two different sound-card clocks, driven by events in true time: call audio
 * and game sounds are played, WASAPI loopback packets arrive with timestamps, the room echoes, microphone frames
 * arrive late by a few milliseconds. Signals repeat every 60 s; the clocks do not.
 */
final class AecSimulation {
    static final int RATE = AudioEngine.RATE, FRAME = AudioEngine.FRAME, LOOP = 60 * RATE;
    private static final java.util.Map<Long, float[]> ECHOES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long T0 = 5_000_000_000L;
    private static final double CAPTURE_LATENCY = 0.040, PLAY_BUFFER = 0.080;
    static final int MIC_BLOCK = 1500; // the driver hands over 31.25 ms at a time (measured with a USB microphone)

    /** The device under test. ownSound: the call frame as the speaker thread writes it (80 ms before it is heard). */
    interface Chain { void loopback(short[] mono, long startNanos); void ownSound(short[] frame, long writtenNanos); void mic(short[] frame, long arrivedNanos); }

    /** The production class on simulated devices. */
    static final class Processor extends VoiceProcessor implements Chain {
        final boolean webrtc, loopback, echo, noise, gain;
        Processor(boolean webrtc, boolean loopback, boolean echo, boolean noise, boolean gain) {
            super(null);
            this.webrtc = webrtc; this.loopback = loopback; this.echo = echo; this.noise = noise; this.gain = gain;
        }
        @Override boolean webRtcAvailable() { return webrtc && dev.craftphone.video.RtcSupport.available(); }
        @Override LoopbackCapture openLoopback() { return null; }
        @Override boolean loopbackActive() { return loopback; }
        @Override public void loopback(short[] mono, long t) {
            if (!loopback) return;
            short[] stereo = new short[mono.length * 2];
            for (int i = 0; i < stereo.length; i++) stereo[i] = mono[i / 2];
            played(stereo, mono.length, t);
        }
        @Override public void ownSound(short[] f, long t) { playback(f, t); }
        @Override public void mic(short[] f, long t) { process(f, t, echo, noise, gain); }
    }

    float[] call = new float[LOOP], game = new float[LOOP], near = new float[LOOP];
    double ppm = 0, nearFrom = 1e9, nearTo = 1e9, jumpAt = 1e9, latency = 0.030, latencyAfter = 0.030, noise = 3e-4;
    boolean gameOn, echoOn = true;
    float[] room = EchoCancellerTest.room(2, 5, 0.3f);

    /** Energy per 20 ms frame. */
    double[] echoE, outE;
    short[] out;
    long processNanos;

    AecSimulation(float[] call, float[] near) {
        fill(this.call, call);
        fill(this.near, near);
        noteBlocks(game, 77);
    }

    private static void fill(float[] into, float[] from) { for (int i = 0; i < into.length; i++) into[i] = from[i % from.length]; }

    /** Minecraft-like: a note block every 150-500 ms (decaying tones with overtones) over quiet rain. */
    static void noteBlocks(float[] g, long seed) {
        Random r = new Random(seed);
        double lp = 0;
        for (int i = 0; i < g.length; i++) { lp += (r.nextGaussian() - lp) * 0.2; g[i] = (float) (lp * 0.02); }
        for (int at = 0; at < g.length; at += (int) (RATE * (0.15 + 0.35 * r.nextDouble()))) {
            double f = 370 * Math.pow(2, r.nextInt(25) / 12.0), a = 0.1 + 0.1 * r.nextDouble();
            for (int i = 0; i < RATE / 2; i++) {
                double t = i / (double) RATE, env = a * Math.exp(-t * 9) * Math.min(1, i / 96.0);
                g[(at + i) % g.length] += (float) (env * (Math.sin(2 * Math.PI * f * t) + 0.4 * Math.sin(4 * Math.PI * f * t) + 0.2 * Math.sin(6 * Math.PI * f * t)));
            }
        }
    }

    void run(double seconds, Chain chain) {
        float[] speaker = new float[LOOP], echo;
        for (int i = 0; i < LOOP; i++) speaker[i] = Math.max(-1, Math.min(1, call[i] + (gameOn ? game[i] : 0)));
        long key = java.util.Arrays.hashCode(speaker) * 31L + java.util.Arrays.hashCode(room);
        echo = echoOn ? ECHOES.computeIfAbsent(key, k -> convolveLooped(speaker, room)) : new float[LOOP];
        int frames = (int) (seconds * RATE * (1 + ppm * 1e-6) / FRAME);
        echoE = new double[frames];
        outE = new double[frames];
        out = new short[(int) Math.min(frames, 60 * 50) * FRAME]; // samples kept: the first minute
        Random r = new Random(5);
        short[] packet = new short[480], own = new short[FRAME], mic = new short[FRAME];
        long packets = 0, ownFrames = 0, j = 0;
        for (int m = 0; m < frames; m++) {
            for (int i = 0; i < FRAME; i++, j++) {
                double t = j / (RATE * (1 + ppm * 1e-6)), at = (t - (t < jumpAt ? latency : latencyAfter)) * RATE;
                double e = at < 1 ? 0 : interpolate(echo, at);
                echoE[m] += e * e;
                double v = e + r.nextGaussian() * noise;
                if (t >= nearFrom && t < nearTo) v += near[(int) (j % LOOP)];
                mic[i] = EchoCancellerTest.pcm((float) v);
            }
            long delivered = (j + MIC_BLOCK - 1) / MIC_BLOCK * MIC_BLOCK; // and the driver looks every 480 samples whether a block is full
            double micRate = RATE * (1 + ppm * 1e-6), arrives = (delivered + 479) / 480 * 480 / micRate + CAPTURE_LATENCY + r.nextDouble() * 0.002;
            for (; ownFrames * 0.02 - PLAY_BUFFER + 0.004 < arrives; ownFrames++) {
                for (int i = 0; i < FRAME; i++) own[i] = EchoCancellerTest.pcm(call[(int) ((ownFrames * FRAME + i) % LOOP)]);
                chain.ownSound(own, T0 + (long) ((ownFrames * 0.02 - PLAY_BUFFER + r.nextDouble() * 0.004) * 1e9));
            }
            for (; (packets + 1) * 0.01 + 0.002 < arrives; packets++) {
                for (int i = 0; i < 480; i++) packet[i] = EchoCancellerTest.pcm(speaker[(int) ((packets * 480 + i) % LOOP)]);
                chain.loopback(packet, T0 + packets * 10_000_000L + (long) (r.nextGaussian() * 200_000));
            }
            long t0 = System.nanoTime();
            chain.mic(mic, T0 + (long) ((arrives - (delivered - j) / (double) RATE) * 1e9)); // as AudioEngine.readFrame
            processNanos += System.nanoTime() - t0;
            for (int i = 0; i < FRAME; i++) {
                outE[m] += (mic[i] / 32768.0) * (mic[i] / 32768.0);
                if ((long) m * FRAME + i < out.length) out[m * FRAME + i] = mic[i];
            }
        }
    }

    /** Echo reduction in dB over [from, to) seconds, frames with audible echo only. */
    double erle(double from, double to) {
        double e = 0, o = 0;
        for (int m = (int) (from * 50); m < Math.min(outE.length, (int) (to * 50)); m++) if (echoE[m] / FRAME > 1e-6) { e += echoE[m]; o += outE[m]; }
        return 10 * Math.log10(e / Math.max(1e-15, o));
    }

    /** Level in dBFS over [from, to) seconds: of what is sent, or of the raw echo. */
    double level(double[] energy, double from, double to) {
        double o = 0;
        int n = 0;
        for (int m = (int) (from * 50); m < Math.min(outE.length, (int) (to * 50)); m++) if (echoE[m] / FRAME > 1e-6) { o += energy[m]; n++; }
        return 10 * Math.log10(o / Math.max(1, n) / FRAME + 1e-12);
    }

    /**
     * How long the echo was let through after the jump: milliseconds in which something audible played, up to the last
     * 100 ms window whose echo was neither 20 dB down, nor below -50 dBFS, nor as low (within 6 dB) as in the same run
     * without the jump. Looks at 3 s after the jump.
     */
    int realignMs(double from, AecSimulation steady) {
        int start = (int) (from * 50), heard = 0, last = 0;
        for (int m = start; m < start + 150 && m + 5 <= outE.length; m++) {
            if (echoE[m] / FRAME > 1e-5) heard++;
            double e = 0, o = 0, s = 0;
            for (int k = m; k < m + 5; k++) { e += echoE[k]; o += outE[k]; s += steady.outE[k]; }
            if (o > Math.max(Math.max(e / 100, 1e-5 * 5 * FRAME), 4 * s)) last = heard;
        }
        return last * 20;
    }

    private static double interpolate(float[] x, double at) { // 16-tap windowed sinc: far more exact than what is tested
        long p = (long) Math.floor(at);
        double f = at - p, s = 0;
        for (int k = -7; k <= 8; k++) {
            double d = k - f, w = 0.5 + 0.5 * Math.cos(Math.PI * d / 8.5);
            s += x[(int) Math.floorMod(p + k, (long) x.length)] * (Math.abs(d) < 1e-9 ? 1 : Math.sin(Math.PI * d) / (Math.PI * d) * w);
        }
        return s;
    }

    private static float[] convolveLooped(float[] x, float[] h) {
        float[] y = new float[x.length];
        java.util.stream.IntStream.range(0, x.length).parallel().forEach(n -> {
            double acc = 0;
            for (int k = 0; k < h.length; k++) if (h[k] != 0) acc += h[k] * x[Math.floorMod(n - k, x.length)];
            y[n] = (float) acc;
        });
        return y;
    }
}
