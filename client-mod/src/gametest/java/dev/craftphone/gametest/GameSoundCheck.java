package dev.craftphone.gametest;

import dev.craftphone.record.Recorder;
import dev.craftphone.voice.LoopbackCapture;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * "Game audio (this game only)" against the truth: another process plays a quiet tone meanwhile. The file must have the
 * note blocks at the moment Windows played them, and not the tone, which a capture of the whole device does hear.
 */
final class GameSoundCheck {
    private static final int RATE = 48000, NOTES = 6;
    /** The game is muted in the volume mixer, so that the tests disturb nobody: Windows then hands over silence. */
    static final boolean MUTED = System.getenv("CRAFTPHONE_TEST_MUTED") != null;
    static final double TONE = 3137; // Hz, between the harmonics of the note
    private static final double FRAME_MS = 1000 / 60.0;

    /** Audio placed by its timestamps on the recording's clock. */
    private static final class Placed {
        final float[] pcm = new float[RATE * 20];
        private final long zero;
        Placed(long zero) { this.zero = zero; }
        void write(short[] stereo, int frames, long start) {
            int at = (int) Math.round((start - zero) * (RATE / 1e9));
            for (int i = 0; i < frames; i++) if (at + i >= 0 && at + i < pcm.length) pcm[at + i] = (stereo[2 * i] + stereo[2 * i + 1]) / 65536f;
        }
    }

    private final Placed game, device;
    private final LoopbackCapture gameCapture, deviceCapture;
    private final ProcessHandle tone;
    private final double[] played = new double[NOTES]; // recording clock, ms

    /** Call when the recording runs; plays the notes. */
    GameSoundCheck(ClientGameTestContext ctx, Recorder r) throws Exception {
        long zero = System.nanoTime() - r.clockNanos();
        game = new Placed(zero);
        device = new Placed(zero);
        gameCapture = LoopbackCapture.process(ProcessHandle.current().pid(), game::write);
        deviceCapture = LoopbackCapture.device(null, device::write);
        tone = unrelated('"' + ProcessHandle.current().info().command().orElseThrow() + "\" -cp \""
                + Path.of(GameSoundCheck.class.getProtectionDomain().getCodeSource().getLocation().toURI()) + "\" " + Tone.class.getName());
        try {
            ctx.waitTicks(40);
            for (int i = 0; i < NOTES; i++) {
                int n = i;
                ctx.runOnClient(c -> {
                    played[n] = r.clockNanos() / 1e6;
                    c.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1f, 1f));
                });
                ctx.waitTicks(30);
            }
        } finally {
            tone.destroy();
            gameCapture.close();
            deviceCapture.close();
        }
    }

    /** Starts a program that is not a child of the game (Windows starts it): the capture includes the game's children. */
    private static ProcessHandle unrelated(String command) throws Exception {
        ProcessBuilder b = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                "(Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{CommandLine=$env:TONE}).ProcessId");
        b.environment().put("TONE", command);
        return ProcessHandle.of(Long.parseLong(new String(b.start().getInputStream().readAllBytes()).strip())).orElseThrow();
    }

    /** A web page plays the tone meanwhile: which captures hear it. Chromium plays it from a process below its helper. */
    static void webSound(ClientGameTestContext ctx, long helper, String state, BiConsumer<Boolean, String> check, Consumer<String> log) {
        long zero = System.nanoTime();
        Placed game = new Placed(zero), host = new Placed(zero), device = new Placed(zero);
        try (LoopbackCapture a = LoopbackCapture.process(ProcessHandle.current().pid(), game::write);
             LoopbackCapture b = LoopbackCapture.process(helper, host::write); LoopbackCapture c = LoopbackCapture.device(null, device::write)) {
            ctx.waitTicks(50);
        }
        int from = RATE / 2, to = RATE * 2;
        double all = tone(device.pcm, from, to);
        log.accept(String.format(Locale.ROOT, "RECORDING web page tone (audio %s) above its surroundings: this game only %.1f dB, browser helper only %.1f dB, whole device %.1f dB",
                state, tone(game.pcm, from, to), tone(host.pcm, from, to), all));
        log.accept(String.format(Locale.ROOT, "loudness (0 dB is full scale): browser %.1f dB, whole device %.1f dB", loudness(host.pcm, from, to), loudness(device.pcm, from, to)));
        check.accept(Math.max(all, tone(host.pcm, from, to)) > 20, "the web page's tone really played (or the lines above say nothing)");
    }

    private static double loudness(float[] pcm, int from, int to) {
        double sum = 0;
        for (int i = from; i < Math.min(to, pcm.length); i++) sum += pcm[i] * pcm[i];
        return 10 * Math.log10(sum / Math.max(1, to - from) + 1e-12);
    }

    void verify(Path ffmpeg, Path file, BiConsumer<Boolean, String> check, Consumer<String> log) throws Exception {
        float[] recorded = decode(ffmpeg, file);
        double worst = 0;
        for (double at : played) {
            double inFile = onset(recorded, at), byWindows = onset(game.pcm, at);
            log.accept(String.format(Locale.ROOT, "GAME SOUND note at %.1f ms: Windows played it %.1f ms later, in the file %.1f ms later", at, byWindows - at, inFile - at));
            worst = Math.max(worst, Math.abs(inFile - byWindows));
            check.accept(!Double.isNaN(inFile) && !Double.isNaN(byWindows), "the note is in the file");
        }
        check.accept(worst <= FRAME_MS, String.format(Locale.ROOT, "game sound within one 60 fps frame of when it was played (worst %.1f ms)", worst));
        int from = (int) (played[0] * RATE / 1000), to = (int) (played[NOTES - 1] * RATE / 1000);
        double inFile = tone(recorded, from, to), onDevice = tone(device.pcm, from, to);
        log.accept(String.format(Locale.ROOT, "GAME SOUND other program's tone above its surroundings: %.1f dB on the device, %.1f dB in the file", onDevice, inFile));
        check.accept(onDevice > 10, "the other program's tone was really playing"); // 18 to 22 dB on a quiet PC, 11 while it plays other things too; chance reaches 9
        check.accept(inFile < 10, "and is not in the recording of this game only"); // chance alone reaches 9 dB (6 in 1.6% of cases), a tone that leaked about 20
    }

    /** First loud sample (ms) in the second after {@code ms}. The note before has faded by then. */
    private static double onset(float[] pcm, double ms) {
        int from = (int) (ms * RATE / 1000), to = Math.min(pcm.length, from + RATE);
        float max = 0;
        for (int i = from; i < to; i++) max = Math.max(max, Math.abs(pcm[i]));
        if (max < 0.003) return Double.NaN;
        for (int i = from; i < to; i++) if (Math.abs(pcm[i]) > max * 0.3) return i * 1000.0 / RATE;
        return Double.NaN;
    }

    /** Level of the tone in dB against the frequencies 20 to 60 Hz beside it. */
    private static double tone(float[] pcm, int from, int to) { return tone(pcm, from, to, TONE); }

    static double tone(float[] pcm, int from, int to, double hz) {
        double beside = 0;
        for (int d = 20; d <= 60; d += 10) beside += power(pcm, from, to, hz - d) + power(pcm, from, to, hz + d);
        return 10 * Math.log10((power(pcm, from, to, hz) + 1e-15) / (beside / 10 + 1e-15));
    }

    private static double power(float[] pcm, int from, int to, double hz) {
        double re = 0, im = 0;
        for (int i = from; i < to; i++) {
            double w = pcm[i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * (i - from) / (to - from))), a = 2 * Math.PI * hz * i / RATE;
            re += w * Math.cos(a);
            im += w * Math.sin(a);
        }
        return (re * re + im * im) / ((double) (to - from) * (to - from));
    }

    static float[] decode(Path ffmpeg, Path file) throws Exception {
        Path raw = Files.createTempFile("craftphone-check", ".raw");
        try {
            int code = new ProcessBuilder(ffmpeg.toString(), "-y", "-v", "error", "-i", file.toString(), "-map", "0:a:0", "-ac", "1", "-ar", "" + RATE, "-f", "s16le", raw.toString()).inheritIO().start().waitFor();
            if (code != 0) throw new IllegalStateException("FFmpeg could not decode the sound (" + code + ")");
            ShortBuffer s = ByteBuffer.wrap(Files.readAllBytes(raw)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            float[] pcm = new float[s.remaining()];
            for (int i = 0; i < pcm.length; i++) pcm[i] = s.get(i) / 32768f;
            return pcm;
        } finally { Files.deleteIfExists(raw); }
    }

    /** The other program: a quiet steady tone until it is stopped (30 s at most). */
    static final class Tone {
        public static void main(String[] args) throws Exception {
            try (SourceDataLine line = AudioSystem.getSourceDataLine(new AudioFormat(RATE, 16, 1, true, false))) {
                line.open();
                line.start();
                byte[] b = new byte[960];
                for (int i = 0; i < RATE * 30; ) {
                    for (int k = 0; k < b.length; k += 2, i++) { int v = (int) (Math.sin(2 * Math.PI * TONE * i / RATE) * 1400); b[k] = (byte) v; b[k + 1] = (byte) (v >> 8); }
                    line.write(b, 0, b.length);
                }
            }
        }
    }
}
