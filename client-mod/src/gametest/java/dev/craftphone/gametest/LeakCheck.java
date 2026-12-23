package dev.craftphone.gametest;

import dev.craftphone.e2ee.E2eeSecrets;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.AudioEngine;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Looks for the test's message texts, sound and this device's real keys in everything the server received and sent
 * (recorded by WireTap), its database and log, and the game folder. Each search also has to find something that is
 * there, so an empty or unreadable recording cannot pass.
 */
final class LeakCheck {
    static final String OLD_PLAIN_MESSAGE = "Sent before encryption existed";
    static final List<String> TEXTS = List.of("Want to go mining?", "Yes! Meet at spawn", "Hi from server A", "Hi back from server B");
    /** Unencrypted Opus that {@link LiveCallCheck} sends on purpose; the recording must show it, and nothing else like it. */
    static final List<byte[]> PLANTED = new ArrayList<>();
    private static final int MAX_FRAMES = 300, HEADERS = 24;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final List<byte[]> needles = new ArrayList<>();

    LeakCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) {
        this.ctx = ctx; this.check = check;
        TEXTS.forEach(this::addText);
    }

    void addText(String t) {
        needles.add(t.getBytes(StandardCharsets.UTF_8));
        needles.add(t.getBytes(StandardCharsets.UTF_16LE));
        for (int shift = 0; shift < 3; shift++) { // base64 of the text at any position inside something longer
            byte[] shifted = ("xxx".substring(0, shift) + t).getBytes(StandardCharsets.UTF_8);
            String b64 = Base64.getEncoder().encodeToString(shifted);
            needles.add(b64.substring(4, b64.length() - 4).getBytes(StandardCharsets.US_ASCII));
        }
    }

    /** The folder with "wire", "db" and "backend.log", or null when the outside script is not used. */
    static Path captureDir() { String d = System.getProperty("craftphone.captureDir"); return d == null ? null : Path.of(d); }

    /** Adds this client's keys to the search. Call it while signed in. */
    void addKeys(long conversation, long call) {
        List<List<byte[]>> got = new ArrayList<>();
        ctx.runOnClient(c -> PhoneOS.get().backend().encrypted(e -> E2eeSecrets.of(e, conversation, call)).thenAccept(got::add));
        for (int i = 0; i < 200 && got.isEmpty(); i++) ctx.waitTick();
        check.accept(!got.isEmpty() && got.getFirst().size() > 5, "leak check knows this device's keys");
        for (byte[] k : got.getFirst()) {
            needles.add(k);
            needles.add(HexFormat.of().formatHex(k).getBytes(StandardCharsets.US_ASCII));
            needles.add(Base64.getEncoder().withoutPadding().encodeToString(k).getBytes(StandardCharsets.US_ASCII));
            needles.add(Base64.getUrlEncoder().withoutPadding().encodeToString(k).getBytes(StandardCharsets.US_ASCII));
        }
    }

    void scan(String what, Path root, String control) {
        List<String> leaks = new ArrayList<>(), unread = new ArrayList<>();
        byte[] expected = control.getBytes(StandardCharsets.UTF_8);
        boolean controlFound = false;
        long bytes = 0;
        for (Path f : files(root)) {
            byte[] data;
            try { data = read(f); }
            catch (IOException e) { unread.add(root.relativize(f).toString()); continue; }
            bytes += data.length;
            controlFound |= contains(data, expected);
            for (int i = 0; i < needles.size(); i++) if (contains(data, needles.get(i))) leaks.add(root.relativize(f) + " (needle " + i + ")"); // never print the needle
        }
        unread.removeIf(f -> f.endsWith("lock")); // lock files are empty and held by the running game
        check.accept(controlFound, what + ": the search finds the readable text that is there (" + bytes / 1024 + " KB)");
        check.accept(unread.isEmpty(), what + ": every file could be read " + unread);
        check.accept(leaks.isEmpty(), what + ": no message text and no key (" + needles.size() + " patterns) " + leaks);
    }

    private static byte[] read(Path f) throws IOException {
        if (f.toString().endsWith(".gz")) return new GZIPInputStream(Files.newInputStream(f)).readAllBytes();
        try { return Files.readAllBytes(f); }
        catch (NoSuchFileException e) { // the running phone finished writing: SecretFiles renames its .tmp to .enc
            if (!f.toString().endsWith(".tmp")) throw e;
            return Files.readAllBytes(f.resolveSibling(f.getFileName().toString().replace(".tmp", ".enc")));
        }
    }

    private static List<Path> files(Path root) {
        if (Files.isRegularFile(root)) return List.of(root);
        try (Stream<Path> s = Files.walk(root)) { return s.filter(Files::isRegularFile).toList(); }
        catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static boolean contains(byte[] data, byte[] x) {
        outer:
        for (int i = 0; i <= data.length - x.length; i++) {
            if (data[i] != x[0]) continue;
            for (int j = 1; j < x.length; j++) if (data[i + j] != x[j]) continue outer;
            return true;
        }
        return false;
    }

    /** Plays the relay's packets the way a curious server would: as Opus, from the start and from every place after the public SFrame header. */
    void listenAtTheRelay(Path wire) throws Exception {
        List<byte[]> plain = new ArrayList<>();
        OpusEncoder enc = new OpusEncoder(48000, 1, OpusApplication.OPUS_APPLICATION_VOIP);
        enc.setBitrate(24000);
        byte[] out = new byte[1275];
        for (int f = 0; f < 100; f++) plain.add(Arrays.copyOf(out, enc.encode(LiveCallCheck.tone(f, 440), 0, AudioEngine.FRAME, out, 0, out.length)));
        double heard = tone(plain, 0);
        check.accept(heard > 0.5, "relay: the test ear hears the tone in unencrypted Opus (" + percent(heard) + ")");
        int packets = 0, streams = 0, planted = 0, bare = 0;
        double loudest = 0, noise = 0;
        java.util.Random random = new java.util.Random(1);
        for (Path f : files(wire)) {
            if (!f.toString().endsWith(".voice")) continue;
            List<byte[]> frames = frames(f, f.toString().endsWith("-down.voice") ? 10 : 2);
            int all = frames.size();
            frames.removeIf(p -> PLANTED.stream().anyMatch(x -> Arrays.equals(x, p)));
            planted += all - frames.size();
            bare += (int) frames.stream().filter(p -> headerLength(p) < 0).count();
            frames.removeIf(p -> headerLength(p) < 0);
            if (frames.size() < 20) continue;
            streams++;
            packets += frames.size();
            frames = frames.subList(0, Math.min(MAX_FRAMES, frames.size()));
            loudest = Math.max(loudest, tone(frames, 0));
            // Not from inside the header: a constant key id byte read as an Opus header sounds up to 80% like the tone by chance.
            List<byte[]> sealed = frames.stream().map(p -> Arrays.copyOfRange(p, headerLength(p), p.length)).toList();
            List<byte[]> meaningless = sealed.stream().map(p -> { byte[] b = new byte[p.length]; random.nextBytes(b); return b; }).toList();
            for (int skip = 0; skip <= HEADERS; skip++) { loudest = Math.max(loudest, tone(sealed, skip)); noise = Math.max(noise, tone(meaningless, skip)); }
        }
        check.accept(bare == 0, "relay: every other packet has an SFrame header with a random key id (" + bare + " without)");
        check.accept(streams >= 4 && packets > 400, "relay: recorded " + packets + " audio packets in " + streams + " streams");
        check.accept(!PLANTED.isEmpty() && planted == 2 * PLANTED.size() && tone(PLANTED, 0) > 0.5, "relay: the unencrypted packets planted by the test are found and audible in the recording (" + planted + ")");
        check.accept(loudest < 0.5, "relay: the tone can't be heard in what the server relays (at most " + percent(loudest) + "; random bytes give up to " + percent(noise) + ")");
    }

    /** Length of an SFrame header with a long (random) key id as our calls use it, or -1: the test's Opus never starts like that. */
    private static int headerLength(byte[] p) {
        int key = (p[0] & 0xFF) >> 4, counter = p[0] & 15, length = 1 + key - 7 + Math.max(0, counter - 7);
        return key >= 12 && p.length > length ? length : -1;
    }

    private static String percent(double d) { return Math.round(d * 100) + "% of the sound"; }

    private static List<byte[]> frames(Path f, int prefix) throws IOException {
        List<byte[]> out = new ArrayList<>();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(f)));
        while (in.available() >= 4) {
            int n = in.readInt();
            if (in.available() < n) break; // still being written
            byte[] b = in.readNBytes(n);
            if (n > prefix) out.add(Arrays.copyOfRange(b, prefix, n));
        }
        return out;
    }

    /** The share of the decoded sound that is the 440 or 660 Hz test tone; 0 unless a quarter of the packets have it, so a few loud chance hits don't count. */
    private static double tone(List<byte[]> packets, int skip) throws Exception {
        OpusDecoder dec = new OpusDecoder(48000, 1);
        short[] pcm = new short[5760];
        double total = 0, tones = 0;
        int withTone = 0;
        for (byte[] p : packets) {
            if (p.length <= skip) continue;
            int n;
            try { n = dec.decode(p, skip, p.length - skip, pcm, 0, pcm.length, false); }
            catch (Exception | AssertionError notOpus) { continue; }
            if (n <= 0) continue;
            double all = 0, tone = energy(pcm, n, 440) + energy(pcm, n, 660);
            for (int i = 0; i < n; i++) all += pcm[i] * (double) pcm[i];
            total += all;
            tones += tone;
            if (tone > all / 2) withTone++;
        }
        return withTone * 4 < packets.size() || total == 0 ? 0 : tones / total;
    }

    private static double energy(short[] pcm, int n, double hz) {
        double re = 0, im = 0;
        for (int i = 0; i < n; i++) { double a = 2 * Math.PI * hz * i / 48000; re += pcm[i] * Math.cos(a); im += pcm[i] * Math.sin(a); }
        return 2 * (re * re + im * im) / n;
    }
}
