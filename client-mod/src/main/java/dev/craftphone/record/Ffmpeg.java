package dev.craftphone.record;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds an installed FFmpeg (never bundled: licensing) and runs it. Every launch is a ProcessBuilder argument list,
 * never a shell, so file names and device names can't inject commands.
 */
public final class Ffmpeg {
    public static final String INSTALL_HELP = "FFmpeg is not installed. Install it (Windows: winget install Gyan.FFmpeg, or download from ffmpeg.org) "
            + "and restart Minecraft, or set the full path to ffmpeg.exe in Recording Studio > Settings.";
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    public record Result(int exit, String out) { public boolean ok() { return exit == 0; } }

    private Ffmpeg() {}

    /** The configured path if it is a real ffmpeg executable, otherwise the first one on PATH; null when none. */
    public static Path locate(String configured) {
        if (configured != null && !configured.isBlank()) {
            Path p = validate(configured);
            return p;
        }
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) continue;
            try {
                Path p = Path.of(dir.strip().replace("\"", "")).resolve(WINDOWS ? "ffmpeg.exe" : "ffmpeg");
                if (Files.isRegularFile(p) && Files.isExecutable(p)) return p;
            } catch (Exception ignored) { /* malformed PATH entry */ }
        }
        return null;
    }

    /** Accepts only an absolute path to an existing executable called ffmpeg(.exe). Returns null otherwise. */
    public static Path validate(String configured) {
        try {
            Path p = Path.of(configured.strip());
            String name = p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!p.isAbsolute() || !(name.equals("ffmpeg.exe") || name.equals("ffmpeg"))) return null;
            return Files.isRegularFile(p) && Files.isExecutable(p) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** ffprobe next to ffmpeg, if present. */
    public static Path ffprobe(Path ffmpeg) {
        Path p = ffmpeg.resolveSibling(WINDOWS ? "ffprobe.exe" : "ffprobe");
        return Files.isRegularFile(p) ? p : null;
    }

    /** Runs a command to completion with a timeout; stdout and stderr together. */
    public static Result run(List<String> cmd, long timeoutSec) throws IOException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(nullFile())).start();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread drain = new Thread(() -> copy(p.getInputStream(), buf), "CraftPhone-ffmpeg-out");
        drain.setDaemon(true);
        drain.start();
        try {
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) { p.destroyForcibly(); drain.join(1000); return new Result(-1, buf.toString(StandardCharsets.UTF_8) + "\n(timed out)"); }
            drain.join(2000);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
        }
        return new Result(p.exitValue(), buf.toString(StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    static java.io.File nullFile() { return new java.io.File(WINDOWS ? "NUL" : "/dev/null"); }

    private static void copy(InputStream in, ByteArrayOutputStream out) {
        byte[] b = new byte[8192];
        try (in) { for (int n; (n = in.read(b)) > 0; ) synchronized (out) { if (out.size() < 1 << 20) out.write(b, 0, n); } } catch (IOException ignored) { }
    }

    // ---- parsing (pure, unit-tested) ----

    private static final Pattern ENCODER_LINE = Pattern.compile("^\\s*([VAS])[.A-Z]{5}\\s+(\\S+)\\s+(.*)$");

    /** Encoder names from `ffmpeg -hide_banner -encoders`. */
    public static Set<String> parseEncoders(String out) {
        Set<String> names = new LinkedHashSet<>();
        boolean list = false;
        for (String line : out.split("\\R")) {
            if (line.strip().equals("------")) { list = true; continue; }
            if (!list) continue;
            Matcher m = ENCODER_LINE.matcher(line);
            if (m.matches()) names.add(m.group(2));
        }
        return names;
    }

    private static final Pattern DSHOW_DEVICE = Pattern.compile("\"([^\"]+)\"\\s+\\(audio\\)");

    /** Audio capture device names from `ffmpeg -list_devices true -f dshow -i dummy` (stderr). */
    public static List<String> parseDshowAudio(String out) {
        List<String> names = new ArrayList<>();
        for (String line : out.split("\\R")) {
            Matcher m = DSHOW_DEVICE.matcher(line);
            if (m.find()) names.add(m.group(1));
        }
        return names;
    }

    /** A DirectShow device name is passed as one argument, but it must still look like a device name. */
    public static boolean safeDeviceName(String s) {
        return s != null && !s.isBlank() && s.length() <= 200 && s.chars().noneMatch(c -> c < 32 || c == '"');
    }
}
