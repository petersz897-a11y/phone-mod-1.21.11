package dev.craftphone.os;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** Loads a JSON file into a POJO and saves it atomically off the render thread. */
public final class JsonStore<T> {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CraftPhone-IO");
        t.setDaemon(true);
        return t;
    });

    private final Path path;
    private final Class<T> type;
    private final Supplier<T> defaults;
    private T value;

    public JsonStore(Path path, Class<T> type, Supplier<T> defaults) {
        this.path = path;
        this.type = type;
        this.defaults = defaults;
        this.value = load();
    }

    public T get() { return value; }

    private T load() {
        if (!Files.exists(path)) return defaults.get();
        try {
            T v = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), type);
            return v == null ? defaults.get() : v;
        } catch (Exception e) {
            // Keep the unreadable file for inspection instead of silently overwriting the user's data.
            LOG.warn("[CraftPhone] Could not read {} ({}); using defaults and keeping a .corrupt copy", path, e.toString());
            try { Files.copy(path, path.resolveSibling(path.getFileName() + ".corrupt"), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) {}
            return defaults.get();
        }
    }

    /** Serialises now (on the caller's thread, so the snapshot is consistent) and writes in the background. */
    public void save() {
        String json = GSON.toJson(value);
        IO.execute(() -> write(path, json));
    }

    /** Returns once it is on disk. Takes its turn after saves that are still waiting, or an older one would overwrite it. */
    public void saveNow() {
        String json = GSON.toJson(value);
        CompletableFuture.runAsync(() -> write(path, json), IO).join();
    }

    static void write(Path path, String json) {
        try {
            Files.createDirectories(path.getParent());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOG.error("[CraftPhone] Failed to save {}", path, e);
        }
    }
}
