package dev.craftphone.browser;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * One invisible run of the browser that is already on this computer (Edge, else Chrome or Chromium), steered through
 * its documented DevTools protocol. It uses a profile of its own, so the player's own browser, sign-ins and history
 * are never touched, and it keeps the browser's own sandbox. The connection is a private pipe: no network port that
 * other programs could use, and the browser quits by itself when the pipe breaks, so also when the game crashes.
 * Callbacks arrive on the reading thread.
 */
final class Cdp implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final Gson GSON = new Gson();
    private static final int START_SECONDS = 20, BUFFER = 1 << 20;

    private final Process process;
    private final OutputStream out;
    private final Consumer<JsonObject> onEvent;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> daemon(r, "PhoneOS-Browser-Write"));
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<JsonObject>> waiting = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /** The browser to use, best first, or null when this computer has none. */
    static Path find() {
        String override = System.getProperty("craftphone.browser.exe");
        if (override != null) return Files.isRegularFile(Path.of(override)) ? Path.of(override) : null;
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<Path> places = new ArrayList<>();
        if (os.contains("win")) {
            for (String app : new String[]{"Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe"})
                for (String root : new String[]{"ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"})
                    if (System.getenv(root) != null) places.add(Path.of(System.getenv(root), app));
        } else if (os.contains("mac")) {
            for (String app : new String[]{"Microsoft Edge", "Google Chrome", "Chromium"}) places.add(Path.of("/Applications/" + app + ".app/Contents/MacOS/" + app));
        } else for (String dir : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator))
            for (String app : new String[]{"microsoft-edge", "google-chrome", "chromium", "chromium-browser"}) if (!dir.isBlank()) places.add(Path.of(dir, app));
        return places.stream().filter(Files::isRegularFile).findFirst().orElse(null);
    }

    /**
     * Starts the browser and connects. Blocks for up to {@link #START_SECONDS}.
     * density: picture pixels per page pixel; pictures are only pixel-exact at the density the browser was started with.
     */
    Cdp(Path exe, Path profile, Path log, String userAgent, double density, Consumer<JsonObject> onEvent) throws IOException {
        this.onEvent = onEvent;
        Files.createDirectories(profile);
        List<String> command = new ArrayList<>(List.of(exe.toString(), "--headless=new", "--remote-debugging-pipe", "--user-data-dir=" + profile.toAbsolutePath(),
                "--no-first-run", "--no-default-browser-check", "--disable-sync", "--hide-scrollbars", "--force-device-scale-factor=" + density,
                "--user-agent=" + userAgent, "--window-size=360,740"));
        InputStream in;
        if (WinSecurity.windows()) {
            try (WinPipes pipes = new WinPipes()) {
                command.add("--remote-debugging-io-pipes=" + pipes.childRead() + "," + pipes.childWrite());
                command.add("about:blank");
                process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
                in = pipes.in();
                out = pipes.out();
            }
        } else { // the browser wants the pipe as its files 3 and 4; the arguments are never read by the shell
            command.add("about:blank");
            command.addAll(0, List.of("/bin/sh", "-c", "exec \"$0\" \"$@\" 3<&0 4>&1 >/dev/null </dev/null"));
            process = new ProcessBuilder(command).redirectError(log.toFile()).start();
            in = process.getInputStream();
            out = process.getOutputStream();
        }
        daemon(() -> read(in), "PhoneOS-Browser-Read").start();
        try { awaitStart(send(null, "Browser.getVersion")); }
        catch (IOException e) {
            kill();
            try { process.waitFor(3, TimeUnit.SECONDS); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); } // until then it holds the profile
            throw e;
        }
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private void awaitStart(CompletableFuture<JsonObject> version) throws IOException {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(START_SECONDS); System.nanoTime() < end; ) {
            try { version.get(100, TimeUnit.MILLISECONDS); return; }
            catch (TimeoutException e) { if (!process.isAlive()) break; }
            catch (ExecutionException e) { break; }
            catch (InterruptedException e) { throw new IOException("Stopped while starting", e); }
        }
        throw new IOException(process.isAlive() ? "The browser did not start in " + START_SECONDS + " seconds" : "The browser closed right after starting (code " + process.exitValue() + ")");
    }

    long pid() { return process.pid(); }
    Process process() { return process; }
    List<ProcessHandle> children() { return process.descendants().toList(); }

    /** Sends a command to a page session, or to the browser itself when session is null. Fails with the browser's message. */
    CompletableFuture<JsonObject> send(String session, String method, Object... params) {
        JsonObject p = new JsonObject();
        for (int i = 0; i < params.length; i += 2) p.add((String) params[i], params[i + 1] instanceof JsonElement e ? e : GSON.toJsonTree(params[i + 1]));
        JsonObject o = new JsonObject();
        int id = ids.incrementAndGet();
        o.addProperty("id", id);
        o.addProperty("method", method);
        o.add("params", p);
        if (session != null) o.addProperty("sessionId", session);
        CompletableFuture<JsonObject> answer = new CompletableFuture<>();
        waiting.put(id, answer);
        byte[] text = (GSON.toJson(o) + '\0').getBytes(StandardCharsets.UTF_8);
        try {
            writer.execute(() -> { // in order, without blocking the caller
                try { out.write(text); out.flush(); }
                catch (IOException e) { waiting.remove(id); answer.completeExceptionally(e); }
            });
        } catch (RejectedExecutionException e) { LOG.debug("[PhoneOS] {} after closing", method); }
        if (closed && waiting.remove(id) != null) answer.completeExceptionally(new IOException("The browser was closed"));
        return answer;
    }

    /** Messages end with a zero byte. */
    private void read(InputStream in) {
        ByteArrayOutputStream message = new ByteArrayOutputStream(BUFFER);
        byte[] buffer = new byte[BUFFER];
        try (in) {
            for (int n; (n = in.read(buffer)) > 0; ) {
                int from = 0;
                for (int i = 0; i < n; i++) {
                    if (buffer[i] != 0) continue;
                    message.write(buffer, from, i - from);
                    from = i + 1;
                    receive(message.toString(StandardCharsets.UTF_8));
                    message.reset();
                }
                message.write(buffer, from, n - from);
            }
        } catch (IOException e) { LOG.debug("[PhoneOS] The browser's pipe ended: {}", e.toString()); }
        closed = true;
        waiting.values().forEach(f -> f.completeExceptionally(new IOException("The browser was closed")));
        waiting.clear();
        writer.execute(() -> { try { out.close(); } catch (IOException e) { LOG.debug("[PhoneOS] {}", e.toString()); } });
        writer.shutdown();
    }

    private void receive(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            if (!o.has("id")) { onEvent.accept(o); return; }
            CompletableFuture<JsonObject> f = waiting.remove(o.get("id").getAsInt());
            if (f == null) return;
            if (o.has("error")) f.completeExceptionally(new CompletionException(o.getAsJsonObject("error").get("message").getAsString(), null));
            else f.complete(o.getAsJsonObject("result"));
        } catch (RuntimeException e) { LOG.warn("[PhoneOS] Ignored a bad browser message: {}", e.toString()); }
    }

    /** Asks the browser to quit (so cookies are saved) and makes sure every one of its processes is gone. */
    @Override public void close() {
        List<ProcessHandle> all = children();
        send(null, "Browser.close");
        try { process.waitFor(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        kill();
        all.forEach(ProcessHandle::destroyForcibly);
    }

    void kill() {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }
}
