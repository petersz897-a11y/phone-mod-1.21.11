package dev.craftphone.browser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * The Chromium package for this exact version, pinned by SHA-256. CraftPhone downloads it itself (jcefmaven's own
 * downloader is switched off), checks the hash before anything is unpacked, and deletes the file on a mismatch.
 */
public final class ChromiumPackage {
    public static final String TAG = "jcef-17e805a+cef-152.0.6+g708dc14+chromium-152.0.7977.83";
    /** Only platforms whose package hash was taken and pinned here can use the in-phone browser. */
    private static final String WINDOWS_X64_SHA256 = "0dc2ce28766d267f551398e24af7a9bec244b888e651bd97a14ac2d128550875";
    public static final long WINDOWS_X64_BYTES = 171_200_308L;

    /** Thrown when the downloaded bytes are not the pinned package. */
    public static final class ChecksumMismatch extends IOException {
        ChecksumMismatch(String got) { super("The Chromium download failed its SHA-256 check (got " + got.substring(0, 16) + "...). It was deleted."); }
    }

    private ChromiumPackage() {}

    /** "windows-amd64" etc., or null when this platform has no pinned package. */
    public static String platform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT), arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return os.contains("win") && (arch.equals("amd64") || arch.equals("x86_64")) ? "windows-amd64" : null;
    }

    public static String sha256() { return WINDOWS_X64_SHA256; }

    public static String url(String platform) {
        return "https://repo1.maven.org/maven2/me/friwi/jcef-natives-" + platform + "/" + TAG + "/jcef-natives-" + platform + "-" + TAG + ".jar";
    }

    /** Downloads url to target, hashing as it goes; on a hash mismatch the file is deleted and ChecksumMismatch thrown. */
    public static void download(String url, Path target, String expectedSha256, IntConsumer percent) throws IOException, InterruptedException {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
        HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(30)).build(), HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() != 200) { res.body().close(); throw new IOException("Chromium download failed: HTTP " + res.statusCode()); }
        long total = res.headers().firstValueAsLong("Content-Length").orElse(WINDOWS_X64_BYTES);
        Files.createDirectories(target.getParent());
        MessageDigest sha = sha();
        try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(target)) {
            byte[] buf = new byte[1 << 16];
            long done = 0;
            int last = -1;
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
                done += n;
                int p = (int) (done * 100 / Math.max(1, total));
                if (p != last) percent.accept(last = p);
            }
        } catch (IOException e) {
            Files.deleteIfExists(target);
            throw e;
        }
        String got = HexFormat.of().formatHex(sha.digest());
        if (!got.equalsIgnoreCase(expectedSha256)) {
            Files.deleteIfExists(target);
            throw new ChecksumMismatch(got);
        }
    }

    /** SHA-256 of a file as lower-case hex. */
    public static String sha256Of(Path file) throws IOException {
        MessageDigest sha = sha();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) sha.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
