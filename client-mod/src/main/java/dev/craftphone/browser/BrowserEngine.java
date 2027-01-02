package dev.craftphone.browser;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Runs the browser behind the phone's pages and keeps Minecraft's view of its tabs. Normally that is the computer's
 * own Edge or Chrome, invisible and with a profile of its own ({@link EdgeHost}); without one, a Chromium downloaded
 * with the player's consent, in a separate helper JVM (see browserHost source set). Either way Minecraft never loads
 * browser code: if it crashes, Minecraft keeps running and the phone shows a reload state. Everything here runs on the
 * client thread except starting, stopping and the event readers.
 */
public final class BrowserEngine {
    public enum State { OFF, STARTING, READY, FAILED, CRASHED }

    /** Something that reacts to page events (the Browser app): popups, downloads, dialogs, history. */
    public interface Listener { void onEvent(String ev, WebTab tab, JsonObject e); }

    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final Gson GSON = new Gson();
    public static final String JCEF_VERSION = "152.0.6";
    /** Size of the Windows x64 Chromium package jcefmaven downloads from Maven Central (about 370 MB once unpacked). */
    public static final long DOWNLOAD_MB = 171;
    static final int HEADER = 64;
    private static final String UA = "Mozilla/5.0 (Linux; Android 14; PhoneOS) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/152.0.0.0 Mobile Safari/537.36";
    private static final BrowserEngine INSTANCE = new BrowserEngine();

    /** Close the helper after this long with no open tab; suspend tabs not drawn for this long (phone put away). */
    public static long idleStopMillis = 60_000, suspendMillis = 120_000;
    /** Use the downloaded Chromium although the computer has a browser (the player's choice, or a game test). */
    public static boolean ownChromium;
    private static Path installOverride;
    private static String downloadOverride;

    public static BrowserEngine get() { return INSTANCE; }

    private State state = State.OFF;
    private String stage = "", error, version;
    private Process process;
    private Writer stdin;
    private final ConcurrentLinkedQueue<JsonObject> inbox = new ConcurrentLinkedQueue<>();
    private final Map<Integer, WebTab> tabs = new LinkedHashMap<>();
    private final Map<Integer, Consumer<String>> js = new HashMap<>();
    private volatile List<ProcessHandle> helpers = List.of();
    private int nextTab = 1, nextJs = 1;
    private WebTab visible;
    private MappedByteBuffer frame;
    private Path frameFile;
    private Listener listener;
    private boolean stopping;
    private long lastUse = System.currentTimeMillis(), lastDrawn, lastSnapshot;

    private final Path pcBrowser = Cdp.find();
    private static final int ON_SCREEN_MILLIS = 500;
    private volatile EdgeHost edge;
    private double density = 1;
    private volatile Thread closer, launcher; // launcher: null once the start it makes is no longer wanted

    private BrowserEngine() {}

    /** Whether this computer has a browser that can show pages in the phone, without downloading anything. */
    public boolean hasPcBrowser() { return pcBrowser != null; }
    public boolean usesPcBrowser() { return pcBrowser != null && !ownChromium; }
    boolean ownClipboard() { return edge != null; }

    /** Page size for a rectangle on screen; see {@link WebPolicy#viewSize}. */
    int[] viewSize(int w, int h, boolean fullScreen, double pixelsPerUnit) {
        return usesPcBrowser() ? WebPolicy.viewSize(w, h, fullScreen, pixelsPerUnit, density, WebPolicy.MAX_PICTURE_W, WebPolicy.MAX_PICTURE_H)
                : WebPolicy.viewSize(w, h, fullScreen, pixelsPerUnit, 1, WebPolicy.MAX_W, WebPolicy.MAX_H);
    }

    // ---- paths ----
    /** Per-user folder shared by all game instances, kept short: Chromium's DLLs fail to load from very long paths. */
    public static Path baseDir() {
        String override = System.getProperty("craftphone.browser.base");
        if (override != null) return Path.of(override);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win") && System.getenv("LOCALAPPDATA") != null) return Path.of(System.getenv("LOCALAPPDATA"), "CraftPhone", "browser");
        if (os.contains("mac")) return Path.of(home, "Library", "Application Support", "CraftPhone", "browser");
        String xdg = System.getenv("XDG_DATA_HOME");
        return (xdg != null ? Path.of(xdg) : Path.of(home, ".local", "share")).resolve("craftphone").resolve("browser");
    }

    public static Path installDir() { return installOverride != null ? installOverride : baseDir().resolve("jcef-" + JCEF_VERSION); }

    /** For the start-failure game test: point the engine at a broken install. Null restores the real one. */
    public static void overrideInstallDir(Path p) { installOverride = p; }

    /** For the checksum game test: download the package from somewhere else (a tampered copy). Null restores Maven Central. */
    public static void overrideDownloadUrl(String url) { downloadOverride = url; }

    private static final String VERIFIED_MARKER = "craftphone-verified.txt";

    /** Installed by PhoneOS from a package that passed the pinned SHA-256 check (older unchecked installs don't count). */
    public static boolean installed() {
        try {
            Path dir = installDir();
            return Files.exists(dir.resolve("install.lock")) && Files.exists(dir.resolve(VERIFIED_MARKER))
                    && Files.readString(dir.resolve(VERIFIED_MARKER)).strip().equals(ChromiumPackage.sha256());
        } catch (IOException e) { return false; }
    }

    private static Path gameBrowserDir() { return FabricLoader.getInstance().getGameDir().resolve("craftphone").resolve("browser"); }

    public static Path downloadsDir() { return FabricLoader.getInstance().getGameDir().resolve("craftphone").resolve("downloads"); }

    /**
     * Everything the (Low integrity) browser may write, except downloads: profile, cache, its TEMP folder, the frame
     * file and its log. One per game folder. This folder, and downloads, are the only ones given a Low label.
     */
    public static Path workDir() {
        return baseDir().resolve("run-" + gameKey());
    }

    private static String gameKey() { return Integer.toHexString(FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize().toString().hashCode()); }

    private static Path profileDir() { return workDir().resolve("profile"); }
    private static Path tempDir() { return workDir().resolve("tmp"); }

    // ---- state ----
    public State state() { return state; }
    public String stage() { return stage; }
    public String error() { return error; }
    public String version() { return version; }
    public boolean ready() { return state == State.READY; }
    public void setListener(Listener l) { listener = l; }
    public long hostPid() { Process p = process; return p == null ? -1 : p.pid(); }

    // ---- protection ----
    public enum Protection { BROWSER_SANDBOX, LOW_INTEGRITY, NONE_CHOSEN, NONE_UNSUPPORTED }
    private boolean allowUnprotected, protectionFailed;
    private String helperIntegrity;

    /** What protects the player while browsing; see reports/browser.md. */
    public Protection protection() {
        if (usesPcBrowser()) return Protection.BROWSER_SANDBOX;
        if (!WinSecurity.windows()) return Protection.NONE_UNSUPPORTED;
        return allowUnprotected ? Protection.NONE_CHOSEN : Protection.LOW_INTEGRITY;
    }

    /** The helper's integrity level as read from outside after start ("S-1-16-4096" = Low), or null. */
    public String helperIntegrity() { return helperIntegrity; }

    /** The Low integrity step failed (start stopped); the player may choose to continue without it. */
    public boolean protectionFailed() { return protectionFailed; }

    /** The player's explicit choice after a protection failure, for this game session only. */
    public void continueWithoutProtection() { allowUnprotected = true; protectionFailed = false; start(); }

    /** For game tests: back to the default (protected) mode. */
    public void resetProtectionChoice() { allowUnprotected = false; protectionFailed = false; }

    /** For the game test of the failure path: behave as if the Low integrity step failed. */
    public static boolean simulateProtectionFailure;

    /** Chromium's own processes (renderer, GPU, network...), children of the helper. */
    public List<ProcessHandle> helperProcesses() {
        Process p = process;
        return p == null ? List.of() : p.descendants().filter(ProcessHandle::isAlive).toList();
    }

    public void touch() { lastUse = System.currentTimeMillis(); }

    // ---- lifecycle ----
    public void start() {
        if (state == State.STARTING || state == State.READY) return;
        LOG.info("[PhoneOS] Starting the browser ({})", usesPcBrowser() ? pcBrowser.getFileName() : "PhoneOS's Chromium");
        if (usesPcBrowser()) density = WebPolicy.density(dev.craftphone.render.LiveScreenPolicy.visibleScale(monitorHeight()));
        state = State.STARTING;
        stage = "Starting browser";
        error = null;
        stopping = false;
        touch();
        launcher = new Thread(this::launch, "PhoneOS-Browser-Launch");
        launcher.setDaemon(true);
        launcher.start();
    }

    /** Pages are drawn for the whole monitor, so they stay sharp when the window grows. */
    private static int monitorHeight() {
        var window = net.minecraft.client.MinecraftClient.getInstance().getWindow();
        var mode = org.lwjgl.glfw.GLFW.glfwGetVideoMode(org.lwjgl.glfw.GLFW.glfwGetPrimaryMonitor());
        return Math.max(window.getFramebufferHeight(), mode == null ? 0 : mode.height());
    }

    private void launch() {
        try {
            Thread c = closer;
            if (c != null) c.join(); // the last run still holds the profile
            if (usesPcBrowser()) { launchPcBrowser(); return; }
            Path hostDir = gameBrowserDir().resolve("host");
            copyHostJars(hostDir);
            if (!installed()) install(hostDir);
            boolean low = protection() == Protection.LOW_INTEGRITY;
            Files.createDirectories(profileDir());
            Files.createDirectories(tempDir());
            Files.createDirectories(downloadsDir());
            if (low && simulateProtectionFailure) { failProtection("Simulated failure (game test)."); return; }
            if (low) {
                try { WinSecurity.labelLow(workDir()); WinSecurity.labelLow(downloadsDir()); }
                catch (IOException e) { failProtection("Couldn't prepare the browser's folders: " + e.getMessage()); return; }
            }
            // The browser may write in its work folder, so it could have swapped tmp for a link to somewhere we may write.
            if (!tempDir().toRealPath().equals(workDir().toRealPath().resolve("tmp")))
                throw new IOException("The browser's temporary folder is a link. Delete " + workDir() + " and try again.");
            Path frameFile = mapFrame();
            List<String> cmd = new ArrayList<>(List.of(javaCmd(), "-Xmx192m", "-XX:+UseSerialGC", "-XX:-UsePerfData", "-Djava.awt.headless=true",
                    "-Djava.io.tmpdir=" + tempDir().toAbsolutePath(),
                    "--add-opens", "java.desktop/java.awt.event=ALL-UNNAMED", // JCEF reads KeyEvent's private scancode
                    "-cp", classPath(hostDir), "dev.craftphone.browserhost.BrowserHost",
                    installDir().toAbsolutePath().toString(), profileDir().toAbsolutePath().toString(), frameFile.toString(),
                    downloadsDir().toAbsolutePath().toString(), String.valueOf(ProcessHandle.current().pid()), UA));
            if (low) cmd.add("--low");
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.environment().put("TEMP", tempDir().toAbsolutePath().toString());
            pb.environment().put("TMP", tempDir().toAbsolutePath().toString());
            pb.redirectError(gameBrowserDir().resolve("host.log").toFile());
            Process p = pb.start();
            process = p;
            stdin = new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8);
            Thread reader = new Thread(() -> read(p), "PhoneOS-Browser-Events");
            reader.setDaemon(true);
            reader.start();
        } catch (Exception e) {
            if (usesPcBrowser() && launcher != Thread.currentThread()) return; // stopped meanwhile
            LOG.warn("[PhoneOS] Browser helper could not start", e);
            JsonObject fail = new JsonObject();
            fail.addProperty("ev", "fail");
            fail.addProperty("msg", e.getClass().getSimpleName() + ": " + e.getMessage());
            inbox.add(fail);
        }
    }

    private void launchPcBrowser() throws IOException {
        Path work = baseDir().resolve("pc-" + gameKey());
        Files.createDirectories(downloadsDir());
        EdgeHost host = new EdgeHost(pcBrowser, work, downloadsDir(), density, inbox::add);
        synchronized (this) {
            if (launcher == Thread.currentThread()) { process = host.process(); edge = host; }
        }
        if (edge != host) { host.close(); return; } // stopped meanwhile: left running, it would keep the profile from every later start
        JsonObject ready = new JsonObject();
        ready.addProperty("ev", "ready");
        ready.addProperty("version", pcBrowser.getFileName().toString());
        inbox.add(ready);
    }

    private void failProtection(String why) {
        JsonObject fail = new JsonObject();
        fail.addProperty("ev", "fail");
        fail.addProperty("code", "LOW_INTEGRITY");
        fail.addProperty("msg", why);
        inbox.add(fail);
    }

    /** The game's Java; javaw on Windows, so no console host (conhost.exe, normal integrity) is attached to the helper. */
    private static String javaCmd() {
        Path java = Path.of(ProcessHandle.current().info().command().orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        Path javaw = java.resolveSibling("javaw.exe");
        return java.getFileName().toString().equalsIgnoreCase("java.exe") && Files.exists(javaw) ? javaw.toString() : java.toString();
    }

    /** The helper's jars plus Minecraft's own JNA (used to lower the helper's integrity level). */
    private static String classPath(Path hostDir) {
        String cp = hostDir.toAbsolutePath() + java.io.File.separator + "*";
        try {
            Path jna = Path.of(com.sun.jna.Native.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            cp += java.io.File.pathSeparator + jna.toAbsolutePath();
        } catch (Exception e) {
            LOG.warn("[PhoneOS] JNA not found for the browser helper: {}", e.toString());
        }
        return cp;
    }

    /**
     * First use: download the pinned Chromium package (checked by SHA-256 before anything is unpacked), then let the
     * helper unpack it at normal integrity. The installed files are never labelled Low, so the browser can't change them.
     */
    private void install(Path hostDir) throws Exception {
        String platform = ChromiumPackage.platform();
        if (platform == null) throw new IOException("The in-phone browser's Chromium package is only verified for Windows x64 so far.");
        Path dir = installDir();
        Path jar = dir.resolveSibling(dir.getFileName() + ".download.jar");
        if (Files.exists(dir)) deleteTree(dir); // an older install PhoneOS did not verify
        stage = "Downloading Chromium 0%";
        ChromiumPackage.download(downloadOverride != null ? downloadOverride : ChromiumPackage.url(platform), jar, ChromiumPackage.sha256(),
                pct -> stage = "Downloading Chromium " + pct + "%");
        stage = "Unpacking Chromium";
        Process p = new ProcessBuilder(javaCmd(), "-Xmx256m", "-cp", classPath(hostDir) + java.io.File.pathSeparator + jar.toAbsolutePath(),
                "dev.craftphone.browserhost.BrowserHost", dir.toAbsolutePath().toString(), "-", "-", "-",
                String.valueOf(ProcessHandle.current().pid()), "-", "--install-only")
                .redirectError(gameBrowserDir().resolve("install.log").toFile()).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0 || !out.contains("\"installed\"")) {
            Files.deleteIfExists(jar);
            throw new IOException("Unpacking Chromium failed (see craftphone/browser/install.log)");
        }
        Files.writeString(dir.resolve(VERIFIED_MARKER), ChromiumPackage.sha256());
        Files.deleteIfExists(jar);
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!dir.toAbsolutePath().normalize().startsWith(baseDir().toAbsolutePath().normalize()) && installOverride == null)
            throw new IOException("refusing to delete " + dir);
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path f : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
        }
    }

    private void read(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                try { inbox.add(GSON.fromJson(line, JsonObject.class)); }
                catch (Exception e) { LOG.debug("[PhoneOS] Browser helper said: {}", line); }
            }
        } catch (IOException ignored) {
            // stream closed: the exit event below reports why
        }
        int code;
        try { code = p.waitFor(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); code = -1; }
        JsonObject exit = new JsonObject();
        exit.addProperty("ev", "exit");
        exit.addProperty("code", code);
        exit.addProperty("pid", p.pid());
        inbox.add(exit);
    }

    private static void copyHostJars(Path hostDir) throws IOException {
        Path src = FabricLoader.getInstance().getModContainer("craftphone").flatMap(m -> m.findPath("craftphone/browser-host"))
                .orElseThrow(() -> new IOException("browser helper files are missing from the mod jar"));
        Files.createDirectories(hostDir);
        try (Stream<Path> files = Files.list(src)) {
            for (Path f : files.toList()) {
                Path dst = hostDir.resolve(f.getFileName().toString());
                if (!Files.exists(dst) || Files.mismatch(dst, f) >= 0) Files.copy(f, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** The shared frame file, mapped once per game session and reused by every helper. */
    private Path mapFrame() throws IOException {
        if (frameFile != null && frame != null) return frameFile;
        Path file = tempDir().resolve("craftphone-frame-" + ProcessHandle.current().pid() + ".bin");
        frameFile = file;
        if (frame == null) {
            long size = HEADER + (long) WebPolicy.MAX_W * WebPolicy.MAX_H * 4;
            try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
                raf.setLength(size);
                frame = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, size);
                frame.order(ByteOrder.LITTLE_ENDIAN);
            }
            file.toFile().deleteOnExit();
        }
        return file;
    }

    /** Stops the helper and every Chromium process. Tabs are kept and reopen from their address next time. */
    public synchronized void stop() {
        Process p = process;
        if (p != null) LOG.info("[PhoneOS] Stopping the browser helper");
        suspendAll();
        if (p == null) {
            if (state == State.STARTING && usesPcBrowser()) { // it ends itself, and the next start waits for that
                closer = launcher;
                launcher = null;
                closer.interrupt();
            }
            state = State.OFF;
            return;
        }
        stopping = true;
        EdgeHost host = edge;
        if (host != null) { // saving cookies takes a moment: not on the game's own thread
            edge = null;
            process = null;
            state = State.OFF;
            stage = "";
            closer = new Thread(host::close, "PhoneOS-Browser-Close");
            closer.start();
            return;
        }
        List<ProcessHandle> children = p.descendants().toList();
        send("shutdown", null);
        try { if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly().waitFor(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        children.forEach(h -> { if (h.isAlive()) h.destroyForcibly(); });
        process = null;
        stdin = null;
        state = State.OFF;
        stage = "";
    }

    /** The game is closing: stop and wait, so sign-ins are saved. */
    public void shutDown() {
        stop();
        Thread c = closer;
        try { if (c != null) c.join(4000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Called every client tick: applies helper events, releases idle resources, notices crashes. */
    public void tick() {
        JsonObject e;
        while ((e = inbox.poll()) != null) {
            try { handle(e); } // the helper is not trusted: a malformed event must not take Minecraft down
            catch (RuntimeException bad) { LOG.warn("[PhoneOS] Ignored a bad browser event: {}", bad.toString()); }
        }
        long now = System.currentTimeMillis();
        for (WebTab t : tabs.values()) if (t.game && t.live) {
            boolean away = t != visible || !playerIsUsingPhone() || now - lastDrawn > ON_SCREEN_MILLIS;
            if (away && !t.paused) eval(t, "window.phonePause&&phonePause()", r -> {});
            t.paused = away;
        }
        boolean anyLive = tabs.values().stream().anyMatch(t -> t.live);
        if (state == State.READY && anyLive && lastDrawn > 0 && now - lastDrawn > suspendMillis
                && tabs.values().stream().noneMatch(t -> t.live && t.microphone != null)) suspendAll(); // a voice call goes on in the pocket
        if (state == State.READY && !anyLive && now - lastUse > idleStopMillis) stop();
        Process p = process;
        if (p != null && now - lastSnapshot > 2000) { // remember Chromium's processes, to clean up after a helper crash
            lastSnapshot = now;
            CompletableFuture.runAsync(() -> helpers = p.descendants().toList()); // goes through every process of the PC: 35 ms measured, a visible jerk on this thread
        }
    }

    private void handle(JsonObject e) {
        String ev = e.get("ev").getAsString();
        WebTab tab = e.has("tab") ? tabs.get(e.get("tab").getAsInt()) : null;
        switch (ev) {
            case "progress" -> stage = stageText(e.get("stage").getAsString(), e.get("pct").getAsFloat());
            case "ready" -> { if (edge != null || !usesPcBrowser()) onReady(e); } // else it was stopped meanwhile
            case "fail" -> {
                state = State.FAILED;
                error = e.get("msg").getAsString();
                protectionFailed = e.has("code") && e.get("code").getAsString().equals("LOW_INTEGRITY");
                LOG.warn("[PhoneOS] Browser could not start: {}", error);
            }
            case "exit" -> onExit(e.get("code").getAsInt(), e.get("pid").getAsLong());
            case "probe" -> { Consumer<String> cb = js.remove(-e.get("id").getAsInt()); if (cb != null) cb.accept(e.get("result").getAsString()); }
            default -> {}
        }
        if (tab == null) { if (listener != null && ev.startsWith("download")) listener.onEvent(ev, null, e); return; }
        switch (ev) {
            case "url" -> tab.url = e.get("url").getAsString();
            case "title" -> tab.title = e.get("title").getAsString();
            case "state" -> {
                tab.loading = e.get("loading").getAsBoolean();
                tab.canBack = e.get("back").getAsBoolean();
                tab.canForward = e.get("fwd").getAsBoolean();
                if (tab.loading) { tab.error = null; tab.crashed = null; }
            }
            case "error" -> tab.error = e.get("code").getAsString();
            case "closed" -> { closeTab(tab); return; }
            case "crashed" -> { tab.crashed = e.get("status").getAsString(); tab.loading = false; }
            case "js" -> { Consumer<String> cb = js.remove(e.get("id").getAsInt()); if (cb != null) cb.accept(e.get("result").getAsString()); }
            default -> {}
        }
        if (listener != null) listener.onEvent(ev, tab, e);
    }

    /** Checks from outside that the helper really runs at Low integrity before any page loads. */
    private void onReady(JsonObject e) {
        version = e.get("version").getAsString().replace('\n', ' ');
        stage = "";
        if (edge != null) { state = State.READY; LOG.info("[PhoneOS] Browser ready: {}", version); return; }
        helperIntegrity = WinSecurity.windows() ? WinSecurity.integrityOf(hostPid()) : null;
        if (protection() == Protection.LOW_INTEGRITY && !WinSecurity.LOW.equals(helperIntegrity)) {
            stop();
            state = State.FAILED;
            protectionFailed = true;
            error = "The browser did not run at Low integrity (found " + helperIntegrity + ").";
            return;
        }
        state = State.READY;
        LOG.info("[PhoneOS] Browser helper ready, integrity {}", helperIntegrity);
    }

    /** For the protection test: asks the helper to create a file in dir; the answer is "written", "denied" or an error. */
    public void probeWrite(Path dir, Consumer<String> result) {
        int id = nextJs++;
        js.put(-id, result);
        JsonObject o = new JsonObject();
        o.addProperty("op", "probe");
        o.addProperty("id", id);
        o.addProperty("path", dir.toAbsolutePath().toString());
        write(o);
    }

    private void onExit(int code, long pid) {
        Process p = process;
        if (p == null || p.pid() != pid) return; // an older one we already stopped or replaced
        process = null;
        stdin = null;
        EdgeHost dead = edge;
        edge = null;
        if (dead != null) dead.close();
        for (WebTab t : tabs.values()) t.live = false;
        helpers.forEach(h -> { if (h.isAlive()) h.destroyForcibly(); }); // Chromium children normally exit by themselves
        helpers = List.of();
        if (stopping) { state = State.OFF; return; }
        if (state == State.STARTING || state == State.FAILED) {
            state = State.FAILED;
            if (error == null) error = "The browser helper exited during start-up (code " + code + ").";
        } else {
            state = State.CRASHED;
            error = "The browser engine stopped (code " + code + "). Minecraft is fine.";
        }
        LOG.warn("[PhoneOS] Browser helper exited with code {} ({})", code, state);
    }

    private static String stageText(String stage, float pct) {
        String p = pct >= 0 ? " " + Math.round(pct) + "%" : "";
        return switch (stage) {
            case "DOWNLOADING" -> "Downloading Chromium" + p;
            case "EXTRACTING" -> "Unpacking Chromium";
            case "INSTALL" -> "Installing Chromium";
            case "INITIALIZING", "INITIALIZED" -> "Starting Chromium";
            default -> "Locating Chromium";
        };
    }

    // ---- tabs ----
    public List<WebTab> tabs() { return List.copyOf(tabs.values()); }
    public WebTab visible() { return visible; }

    /** A new tab, shown at once; null when {@link WebPolicy#MAX_TABS} are open. The page loads when first drawn. */
    public WebTab openTab(String url, boolean privateTab) {
        if (tabs.size() >= WebPolicy.MAX_TABS) return null;
        WebTab t = new WebTab(nextTab++, url, privateTab);
        tabs.put(t.id, t);
        show(t);
        return t;
    }

    public void show(WebTab t) {
        visible = t;
        if (t.live) send("show", t);
    }

    public void closeTab(WebTab t) {
        tabs.remove(t.id);
        if (t.live) send("close", t);
        t.live = false;
        if (visible == t) visible = tabs.isEmpty() ? null : tabs.values().stream().reduce((a, b) -> b).orElse(null);
        if (visible != null && visible.live) send("show", visible);
        touch();
    }

    public void closeAll() { for (WebTab t : tabs()) closeTab(t); }

    /** Frees Chromium's tab processes but remembers addresses; private tabs end for good (nothing may be kept). */
    public void suspendAll() {
        for (WebTab t : tabs()) {
            if (t.privateTab) { closeTab(t); continue; }
            if (t.live) send("close", t);
            t.live = false;
        }
        touch();
    }

    /** Whether a page is being shown right now, so new pictures of it are worth a new drawing of the phone. */
    boolean onScreen() { return visible() != null && System.currentTimeMillis() - lastDrawn < ON_SCREEN_MILLIS; }

    /** Makes sure the tab exists in the helper at this page size; called while drawing. */
    void ensure(WebTab t, int w, int h, boolean touch) {
        lastDrawn = System.currentTimeMillis();
        touch();
        if (state == State.OFF && playerIsUsingPhone()) start(); // not from the held phone's screen alone (e.g. while a world closes)
        if (state != State.READY) return;
        if (!t.live) {
            JsonObject o = cmd("create", t);
            o.addProperty("url", t.url);
            o.addProperty("w", w);
            o.addProperty("h", h);
            o.addProperty("private", t.privateTab);
            o.addProperty("desktop", t.desktop);
            o.addProperty("touch", touch);
            if (t.adopt != null) o.addProperty("target", t.adopt);
            t.adopt = null;
            write(o);
            PageView.resetUpload(); // a new helper starts counting frames again
            t.live = true;
            t.viewW = w;
            t.viewH = h;
            t.touch = touch;
            t.crashed = null;
            if (t.zoom != 0) zoom(t, t.zoom);
            if (visible != null && visible != t && visible.live) send("show", visible);
        } else if (t.viewW != w || t.viewH != h || t.touch != touch) {
            t.viewW = w;
            t.viewH = h;
            t.touch = touch;
            JsonObject o = cmd("resize", t);
            o.addProperty("w", w);
            o.addProperty("h", h);
            o.addProperty("touch", touch);
            write(o);
        }
    }

    /** Takes over a window that a page opened (sign-in pop-ups need to stay connected to their page), or drops it. */
    void adopt(WebTab tab, String target) {
        if (tab != null) { tab.adopt = target; return; }
        JsonObject o = cmd("drop", null);
        o.addProperty("target", target);
        write(o);
    }

    void desktop(WebTab t, boolean on) {
        t.desktop = on;
        JsonObject o = cmd("desktop", t);
        o.addProperty("on", on);
        write(o);
        reload(t);
    }

    /** Lets one site use the microphone until the browser stops, or takes that back (null). */
    void microphone(WebTab t, String origin) {
        JsonObject o = cmd("mic", t);
        o.addProperty("origin", origin == null ? t.microphone : origin);
        o.addProperty("on", origin != null);
        t.microphone = origin;
        write(o);
    }

    /** The page's own full screen (a video) ends when the phone is turned upright. */
    void leaveFullScreen(WebTab t) { send("window", t); }

    private static boolean playerIsUsingPhone() {
        return net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof dev.craftphone.ui.PhoneScreen;
    }

    public void navigate(WebTab t, String url) {
        t.url = url;
        t.error = null;
        t.crashed = null;
        if (!t.live) return;
        JsonObject o = cmd("nav", t);
        o.addProperty("url", url);
        write(o);
    }

    public void back(WebTab t) { send("back", t); }
    public void forward(WebTab t) { send("forward", t); }
    public void stopLoading(WebTab t) { send("stop", t); }

    public void reload(WebTab t) {
        if (t.crashed != null && t.live) { send("close", t); t.live = false; } // a fresh browser for a crashed page
        t.crashed = null;
        t.error = null;
        send("reload", t);
    }

    public void zoom(WebTab t, double level) {
        t.zoom = level;
        JsonObject o = cmd("zoom", t);
        o.addProperty("level", level);
        write(o);
    }

    /** Evaluates JavaScript in the page; the callback gets {"ok": value} or {"err": message} as JSON. */
    public void eval(WebTab t, String code, Consumer<String> result) {
        int id = nextJs++;
        js.put(id, result);
        JsonObject o = cmd("js", t);
        o.addProperty("id", id);
        o.addProperty("code", code);
        write(o);
    }

    public void answerDownload(int id, Path path) {
        JsonObject o = new JsonObject();
        o.addProperty("op", "download");
        o.addProperty("id", id);
        if (path != null) o.addProperty("path", path.toAbsolutePath().toString());
        write(o);
    }

    // ---- input (page pixels) ----
    void mouse(WebTab t, String type, int x, int y, int button, int clicks, int mods, double delta) {
        if (!t.live) return;
        JsonObject o = cmd("mouse", t);
        o.addProperty("t", type);
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("b", button);
        o.addProperty("n", clicks);
        o.addProperty("mods", mods);
        o.addProperty("d", delta);
        write(o);
        touch();
    }

    void key(WebTab t, int glfwKey, int scancode, int mods) {
        JsonObject o = cmd("key", t);
        o.addProperty("t", "down");
        o.addProperty("k", glfwKey);
        o.addProperty("s", scancode);
        o.addProperty("mods", mods);
        write(o);
        touch();
    }

    void chr(WebTab t, int codepoint, int mods) {
        JsonObject o = cmd("key", t);
        o.addProperty("t", "char");
        o.addProperty("c", codepoint);
        o.addProperty("mods", mods);
        write(o);
        touch();
    }

    void text(WebTab t, String text) {
        JsonObject o = cmd("text", t);
        o.addProperty("text", text);
        write(o);
    }

    void focus(WebTab t, boolean on) {
        JsonObject o = cmd("focus", t);
        o.addProperty("on", on);
        write(o);
    }

    // ---- frames ----
    /** Number of the newest picture (changes on every paint). */
    public int frameSeq() { EdgeHost e = edge; return e != null ? e.newest() : frame == null || usesPcBrowser() ? 0 : frame.getInt(0); }

    /** The newest picture, to be closed after use, or null. */
    PageFrame takeFrame() {
        EdgeHost e = edge;
        if (e != null) return e.take();
        if (frame == null || usesPcBrowser()) return null;
        int w = frame.getInt(8), h = frame.getInt(12);
        if (w <= 0 || h <= 0 || w > WebPolicy.MAX_W || h > WebPolicy.MAX_H) return null; // the helper is not trusted
        return new PageFrame(frame.getInt(4), frame.getInt(0), w, h, frame.slice(HEADER, w * h * 4), () -> {});
    }

    // ---- protocol ----
    private static JsonObject cmd(String op, WebTab t) {
        JsonObject o = new JsonObject();
        o.addProperty("op", op);
        if (t != null) o.addProperty("tab", t.id);
        return o;
    }

    private void send(String op, WebTab t) {
        if (t != null && !t.live) return;
        write(cmd(op, t));
    }

    private void write(JsonObject o) {
        EdgeHost host = edge;
        if (host != null) { host.command(o); return; }
        Writer w = stdin;
        if (w == null) return;
        try {
            w.write(GSON.toJson(o));
            w.write('\n');
            w.flush();
        } catch (IOException e) {
            LOG.debug("[PhoneOS] Browser helper input closed: {}", e.toString()); // the exit event reports the crash
        }
    }
}
