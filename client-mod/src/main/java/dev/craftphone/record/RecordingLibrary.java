package dev.craftphone.record;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The recordings folder: list, rename, delete, thumbnails, crash recovery and optional clean-up. Files stay local. */
public final class RecordingLibrary {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    public static final String RECOVERED = " (recovered)";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9 _.()\\-]{1,80}");

    public record Item(Path path, long size, long modified, boolean recovered) {
        public String name() { return path.getFileName().toString(); }
    }

    private static final Pattern OUR_NAME = Pattern.compile("CraftPhone_\\d{4}-\\d{2}-\\d{2}.*");

    private RecordingLibrary() {}

    public static List<Item> list(Path dir) {
        List<Item> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(RecordingLibrary::isVideo).forEach(p -> {
                try {
                    if (Files.exists(p.resolveSibling(p.getFileName() + Recorder.MARKER)) && isBeingWritten(p)) return; // the live recording
                    out.add(new Item(p, Files.size(p), Files.getLastModifiedTime(p).toMillis(), p.getFileName().toString().contains(RECOVERED)));
                } catch (IOException ignored) { }
            });
        } catch (IOException e) { LOG.warn("[CraftPhone] Can't list {}: {}", dir, e.toString()); }
        out.sort(Comparator.comparingLong(Item::modified).reversed());
        return out;
    }

    static boolean isVideo(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return Files.isRegularFile(p) && (n.endsWith(".mp4") || n.endsWith(".mkv"));
    }

    private static boolean isBeingWritten(Path p) {
        Recorder r = Recorder.active();
        return r != null && r.mkv().equals(p);
    }

    /**
     * MKVs whose ".recording" marker survived a crash (game or FFmpeg killed): rewrite the index with a stream copy
     * so players see the right length, name them "... (recovered).mkv". If the copy fails the original is kept as is.
     * Returns how many were recovered.
     */
    public static int recover(Path dir, Path ff) {
        if (!Files.isDirectory(dir)) return 0;
        int n = 0;
        List<Path> markers;
        try (Stream<Path> s = Files.list(dir)) { markers = s.filter(p -> p.getFileName().toString().endsWith(".mkv" + Recorder.MARKER)).toList(); }
        catch (IOException e) { return 0; }
        for (Path marker : markers) {
            String file = marker.getFileName().toString();
            Path mkv = marker.resolveSibling(file.substring(0, file.length() - Recorder.MARKER.length()));
            if (isBeingWritten(mkv)) continue;
            try {
                if (!Files.exists(mkv) || Files.size(mkv) == 0) { Files.deleteIfExists(mkv); Files.delete(marker); continue; }
                String base = mkv.getFileName().toString().replaceAll("\\.mkv$", "");
                Path fixed = mkv.resolveSibling(base + RECOVERED + ".mkv");
                boolean ok = ff != null && Ffmpeg.run(List.of(ff.toString(), "-hide_banner", "-loglevel", "error", "-y", "-i", mkv.toString(),
                        "-map", "0", "-c", "copy", "-f", "matroska", fixed.toString()), 300).ok() && Files.size(fixed) > 0;
                if (ok) Files.delete(mkv);
                else { Files.deleteIfExists(fixed); Files.move(mkv, fixed); }
                Files.delete(marker);
                n++;
                LOG.info("[CraftPhone] Recovered an interrupted recording: {}", fixed.getFileName());
            } catch (IOException e) { LOG.warn("[CraftPhone] Could not recover {}: {}", mkv, e.toString()); }
        }
        return n;
    }

    /** Renames keeping the extension. Returns an error or null. */
    public static String rename(Item item, String newName) {
        String n = newName == null ? "" : newName.strip();
        if (!NAME.matcher(n).matches() || n.startsWith(".")) return "Use letters, digits, spaces and - _ . ( ) only";
        String ext = item.name().substring(item.name().lastIndexOf('.'));
        Path target = item.path().resolveSibling(n.toLowerCase(Locale.ROOT).endsWith(ext) ? n : n + ext);
        if (!target.getParent().equals(item.path().getParent())) return "Invalid name";
        if (Files.exists(target)) return "A recording with that name exists";
        try { Files.move(item.path(), target); Files.deleteIfExists(thumb(item.path())); return null; }
        catch (IOException e) { return "Rename failed: " + e.getMessage(); }
    }

    /** Permanently deletes (after the app asked for confirmation). */
    public static String delete(Item item) {
        try { Files.deleteIfExists(item.path()); Files.deleteIfExists(thumb(item.path())); return null; }
        catch (IOException e) { return "Delete failed: " + e.getMessage(); }
    }

    public static Path thumb(Path video) { return video.resolveSibling(".thumbs").resolve(video.getFileName() + ".png"); }

    /** Makes the thumbnail with FFmpeg if missing (background thread). */
    public static Path ensureThumb(Path ffmpeg, Path video) {
        Path t = thumb(video);
        if (Files.exists(t)) return t;
        try {
            Files.createDirectories(t.getParent());
            if (Ffmpeg.run(RecordingPlan.thumbnailArgs(ffmpeg.toString(), video.toString(), t.toString()), 30).ok() && Files.exists(t)) return t;
            // Clips shorter than a second: take the first frame.
            Ffmpeg.run(List.of(ffmpeg.toString(), "-hide_banner", "-loglevel", "error", "-y", "-i", video.toString(), "-frames:v", "1", "-vf", "scale=160:-2", t.toString()), 30);
        } catch (IOException ignored) { }
        return Files.exists(t) ? t : null;
    }

    /**
     * Optional (off by default): deletes recordings older than {@code days}. Returns how many. Only files that still have
     * the name we gave them: the folder may hold the user's own videos, and a renamed recording is one they want to keep.
     */
    public static int cleanup(Path dir, int days) {
        long cutoff = System.currentTimeMillis() - Math.max(1, days) * 86_400_000L;
        int n = 0;
        for (Item i : list(dir)) if (OUR_NAME.matcher(i.name()).matches() && i.modified() < cutoff && delete(i) == null) n++;
        return n;
    }
}
