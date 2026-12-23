package dev.craftphone.browserhost;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefRequestContext;
import org.cef.browser.CraftOsrBrowser;
import org.cef.callback.CefBeforeDownloadCallback;
import org.cef.callback.CefDownloadItem;
import org.cef.callback.CefDownloadItemCallback;
import org.cef.callback.CefFileDialogCallback;
import org.cef.callback.CefJSDialogCallback;
import org.cef.handler.CefDialogHandler;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefDownloadHandler;
import org.cef.handler.CefJSDialogHandlerAdapter;
import org.cef.handler.CefLifeSpanHandlerAdapter;
import org.cef.handler.CefLoadHandler;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefRequestHandler;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;

import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The browser helper process. Minecraft starts it with: installDir profileDir frameFile downloadsDir parentPid userAgent.
 * Commands arrive as JSON lines on stdin, events leave as JSON lines on stdout; the visible tab's pixels go through the
 * shared frame file. Chromium (libcef) is only ever loaded here, never inside Minecraft. The process exits when stdin
 * closes or the Minecraft process ends, so it can't outlive the game.
 */
public final class BrowserHost {
    private static final Gson GSON = new Gson();
    private static final Set<String> SCHEMES = Set.of("http", "https", "about", "data", "blob");
    private static final String JS_PREFIX = "\u0001cpjs:", TITLE_PREFIX = "\u0001cptitle:";
    private static PrintStream out;

    private record Tab(int id, CraftOsrBrowser browser, CefRequestContext context) {}

    private final Map<CefBrowser, Tab> byBrowser = new ConcurrentHashMap<>();
    private final Map<Integer, Tab> tabs = new ConcurrentHashMap<>();
    private final Map<Integer, CefBeforeDownloadCallback> pendingDownloads = new ConcurrentHashMap<>();
    private final Map<Integer, CefDownloadItemCallback> runningDownloads = new ConcurrentHashMap<>();
    private final Set<Integer> rejectedDownloads = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Integer> lastPercent = new ConcurrentHashMap<>();
    private final Map<Integer, String> downloadPaths = new ConcurrentHashMap<>();
    private final Path downloads;
    private final FrameSink frames;
    private volatile int visible = -1;
    private CefApp app;
    private CefClient client;

    private BrowserHost(Path downloads, FrameSink frames) { this.downloads = downloads; this.frames = frames; }

    public static void main(String[] args) throws Exception {
        out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        System.setOut(System.err); // library chatter must never corrupt the protocol
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { System.err.println("[host] uncaught in " + t.getName()); e.printStackTrace(); System.err.flush(); });
        Path install = Path.of(args[0]), profile = Path.of(args[1]), frameFile = Path.of(args[2]), downloads = Path.of(args[3]);
        long parent = Long.parseLong(args[4]);
        java.util.List<String> flags = java.util.Arrays.asList(args).subList(Math.min(6, args.length), args.length);
        ProcessHandle.of(parent).ifPresent(p -> p.onExit().thenRun(() -> Runtime.getRuntime().halt(0)));
        if (flags.contains("--install-only")) { // unpack a verified package found on the class path, at normal integrity
            try { install(install); emit(ev("installed")); Runtime.getRuntime().halt(0); }
            catch (Throwable t) { t.printStackTrace(); emit(ev("fail").put("msg", t.getClass().getSimpleName() + ": " + t.getMessage())); Runtime.getRuntime().halt(2); }
        }
        BrowserHost host = new BrowserHost(downloads.toAbsolutePath().normalize(), new FrameSink(frameFile)); // mapped before lowering
        try {
            if (flags.contains("--low")) {
                try { LowIntegrity.lower(); }
                catch (Throwable t) { emit(ev("fail").put("code", "LOW_INTEGRITY").put("msg", t.getMessage())); Runtime.getRuntime().halt(3); }
            }
            host.start(install, profile, args.length > 5 ? args[5] : null);
        } catch (Throwable t) {
            t.printStackTrace();
            emit(ev("fail").put("msg", t.getClass().getSimpleName() + ": " + t.getMessage()));
            Runtime.getRuntime().halt(2);
        }
        host.readCommands();
    }

    /** jcefmaven never downloads here: Minecraft downloads and checks the package and puts it on our class path. */
    private static CefAppBuilder builder(Path install) {
        CefAppBuilder b = new CefAppBuilder();
        b.setInstallDir(install.toFile());
        b.setMirrors(java.util.List.of());
        b.setProgressHandler((state, pct) -> emit(ev("progress").put("stage", state.name()).put("pct", pct)));
        return b;
    }

    private static void install(Path install) throws Exception { builder(install).install(); }

    private void start(Path install, Path profile, String userAgent) throws Exception {
        CefAppBuilder b = builder(install);
        b.setSkipInstallation(true); // the (read-only, verified) installation is used as it is
        // No --disable-web-security, no autoplay override: pages get Chromium's normal same-origin and gesture rules.
        b.addJcefArgs("--renderer-process-limit=4", "--disable-features=Translate,MediaRouter");
        CefSettings s = b.getCefSettings();
        s.windowless_rendering_enabled = true;
        s.root_cache_path = profile.toAbsolutePath().toString();
        s.cache_path = s.root_cache_path; // persistent profile for normal tabs; private tabs get in-memory contexts
        s.persist_session_cookies = false;
        s.log_severity = CefSettings.LogSeverity.LOGSEVERITY_WARNING;
        s.log_file = profile.resolveSibling("cef.log").toAbsolutePath().toString();
        s.javascript_flags = "--max-old-space-size=512";
        if (userAgent != null && !userAgent.isBlank()) s.user_agent = userAgent;
        b.setAppHandler(new MavenCefAppHandlerAdapter() {});
        app = b.build();
        client = app.createClient();
        installHandlers();
        emit(ev("ready").put("version", String.valueOf(app.getVersion())).put("pid", ProcessHandle.current().pid())
                .put("integrity", System.getProperty("os.name", "").startsWith("Windows") ? LowIntegrity.current() : "n/a"));
    }

    // ---- commands ----
    private void readCommands() throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            try { handle(GSON.fromJson(line, JsonObject.class)); }
            catch (Exception e) { System.err.println("[host] bad command " + line + ": " + e); }
        }
        shutdown();
    }

    private void handle(JsonObject c) {
        String op = c.get("op").getAsString();
        if (op.equals("shutdown")) { shutdown(); return; }
        if (op.equals("probe")) { probe(c.get("id").getAsInt(), Path.of(c.get("path").getAsString())); return; }
        if (op.equals("download")) { download(c.get("id").getAsInt(), c.has("path") ? c.get("path").getAsString() : null); return; }
        Tab t = c.has("tab") ? tabs.get(c.get("tab").getAsInt()) : null;
        if (op.equals("create")) { create(c); return; }
        if (t == null) return;
        CraftOsrBrowser b = t.browser();
        switch (op) {
            case "nav" -> { String url = c.get("url").getAsString(); if (allowed(url)) b.loadURL(url); }
            case "back" -> b.goBack();
            case "forward" -> b.goForward();
            case "reload" -> b.reload();
            case "stop" -> b.stopLoad();
            case "zoom" -> b.setZoomLevel(c.get("level").getAsDouble());
            case "resize" -> b.resize(Math.min(FrameSink.MAX_W, c.get("w").getAsInt()), Math.min(FrameSink.MAX_H, c.get("h").getAsInt()));
            case "show" -> show(t);
            case "focus" -> b.setFocus(c.get("on").getAsBoolean());
            case "mouse" -> mouse(b, c);
            case "key" -> key(b, c);
            case "js" -> b.executeJavaScript(jsWrapper(c.get("id").getAsInt(), c.get("code").getAsString()), "craftphone://eval", 1);
            case "close" -> close(t);
            default -> System.err.println("[host] unknown op " + op);
        }
    }

    private void create(JsonObject c) {
        int id = c.get("tab").getAsInt();
        String url = c.get("url").getAsString();
        boolean priv = c.has("private") && c.get("private").getAsBoolean();
        CefRequestContext ctx = priv ? CefRequestContext.createContext(null) : CefRequestContext.getGlobalContext(); // empty cache path = in-memory
        CraftOsrBrowser[] self = new CraftOsrBrowser[1];
        self[0] = new CraftOsrBrowser(client, allowed(url) ? url : "about:blank", ctx, c.get("w").getAsInt(), c.get("h").getAsInt(),
                (br, popup, buf, w, h) -> { if (visible == id) frames.paint(id, br, popup, buf, w, h); });
        Tab t = new Tab(id, self[0], priv ? ctx : null);
        tabs.put(id, t);
        byBrowser.put(self[0], t);
        self[0].setCloseAllowed();
        self[0].createImmediately();
        show(t);
    }

    private void show(Tab t) {
        visible = t.id();
        for (Tab o : tabs.values()) o.browser().setWindowlessFrameRate(o == t ? 60 : 1); // hidden tabs barely paint
        t.browser().repaint();
    }

    private void close(Tab t) {
        tabs.remove(t.id());
        if (visible == t.id()) visible = -1;
        t.browser().close(true);
    }

    private void mouse(CraftOsrBrowser b, JsonObject c) {
        String type = c.get("t").getAsString();
        int x = c.get("x").getAsInt(), y = c.get("y").getAsInt();
        int button = Keys.awtButton(c.has("b") ? c.get("b").getAsInt() : 0);
        int mods = Keys.awtMods(c.has("mods") ? c.get("mods").getAsInt() : 0);
        long now = System.currentTimeMillis();
        switch (type) {
            case "press" -> b.mouse(new MouseEvent(b.component(), MouseEvent.MOUSE_PRESSED, now, mods | Keys.buttonMask(button), x, y,
                    c.has("n") ? c.get("n").getAsInt() : 1, false, button));
            case "release" -> b.mouse(new MouseEvent(b.component(), MouseEvent.MOUSE_RELEASED, now, mods, x, y, 1, false, button));
            case "drag" -> b.mouse(new MouseEvent(b.component(), MouseEvent.MOUSE_DRAGGED, now, mods | Keys.buttonMask(button), x, y, 0, false, button));
            case "move" -> b.mouse(new MouseEvent(b.component(), MouseEvent.MOUSE_MOVED, now, mods, x, y, 0, false, MouseEvent.NOBUTTON));
            case "leave" -> b.mouse(new MouseEvent(b.component(), MouseEvent.MOUSE_EXITED, now, 0, x, y, 0, false, MouseEvent.NOBUTTON));
            case "wheel" -> {
                // d > 0 scrolls up. JCEF hands getUnitsToScroll() (amount x rotation) to Chromium as the pixel delta, keeping its
                // sign, and Chromium scrolls up for positive deltas: so the "rotation" here is positive for up. 120 px per notch.
                double d = c.get("d").getAsDouble();
                int notches = (int) Math.signum(d) * Math.max(1, (int) Math.round(Math.abs(d)));
                b.wheel(new MouseWheelEvent(b.component(), MouseEvent.MOUSE_WHEEL, now, mods, x, y, 0, false,
                        MouseWheelEvent.WHEEL_UNIT_SCROLL, 40, notches * 3));
            }
            default -> {}
        }
    }

    private void key(CraftOsrBrowser b, JsonObject c) {
        String type = c.get("t").getAsString();
        int mods = Keys.awtMods(c.has("mods") ? c.get("mods").getAsInt() : 0);
        long now = System.currentTimeMillis();
        if (type.equals("char")) {
            int cp = c.get("c").getAsInt();
            if (Character.isSupplementaryCodePoint(cp)) {
                // JCEF's key path mangles surrogate pairs (emoji). Chromium's own text input queues with the keys, so the order
                // stays right (JavaScript insertion overtook letters). jsEscape's \\u escapes are valid JSON for these characters.
                b.getDevToolsClient().executeDevToolsMethod("Input.insertText", "{\"text\":\"" + jsEscape(new String(Character.toChars(cp))) + "\"}")
                        .exceptionally(t -> { System.err.println("[host] emoji input failed: " + t); return null; });
                return;
            }
            b.key(new KeyEvent(b.component(), KeyEvent.KEY_TYPED, now, mods, KeyEvent.VK_UNDEFINED, (char) cp));
            return;
        }
        int glfw = c.get("k").getAsInt(), scan = c.has("s") ? c.get("s").getAsInt() : 0;
        int vk = Keys.awtKey(glfw);
        if (vk == KeyEvent.VK_UNDEFINED) return;
        char ch = switch (vk) { case KeyEvent.VK_ENTER -> '\r'; case KeyEvent.VK_BACK_SPACE -> '\b'; case KeyEvent.VK_TAB -> '\t'; default -> KeyEvent.CHAR_UNDEFINED; };
        b.key(Keys.withScancode(new KeyEvent(b.component(), KeyEvent.KEY_PRESSED, now, mods, vk, ch), glfw, scan));
        if (vk == KeyEvent.VK_ENTER) b.key(new KeyEvent(b.component(), KeyEvent.KEY_TYPED, now, mods, KeyEvent.VK_UNDEFINED, '\r'));
        b.key(Keys.withScancode(new KeyEvent(b.component(), KeyEvent.KEY_RELEASED, now, mods, vk, ch), glfw, scan)); // Minecraft screens get no key-up
    }

    /**
     * Runs code and reports its (awaited) value as JSON through the console, which the display handler intercepts.
     * JCEF passes strings through JNI's modified UTF-8, which breaks characters outside the BMP (emoji), so text
     * crosses the boundary as ASCII with \\u escapes in both directions.
     */
    private static String jsWrapper(int id, String code) {
        return "(async()=>{let r;try{r={ok:await (" + jsEscapeNonAscii(code) + ")}}catch(e){r={err:String(e)}}console.log('" + JS_PREFIX + id
                + ":'+JSON.stringify(r).replace(/[\\u007f-\\uffff]/g,c=>'\\\\u'+c.charCodeAt(0).toString(16).padStart(4,'0')))})()";
    }

    /** A JavaScript single-quoted string body: every non-ASCII UTF-16 unit, quote and backslash escaped. */
    static String jsEscape(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch < 0x20 || ch > 0x7E || ch == '\'' || ch == '\\') b.append(String.format("\\u%04x", (int) ch));
            else b.append(ch);
        }
        return b.toString();
    }

    /** Source code with non-ASCII characters escaped (valid inside string literals, where tests put them). */
    private static String jsEscapeNonAscii(String code) {
        StringBuilder b = new StringBuilder();
        for (char ch : code.toCharArray()) b.append(ch > 0x7E ? String.format("\\u%04x", (int) ch) : String.valueOf(ch));
        return b.toString();
    }

    private void download(int id, String path) {
        CefBeforeDownloadCallback cb = pendingDownloads.remove(id);
        Path target = path == null ? null : Path.of(path).toAbsolutePath().normalize();
        if (cb != null && target != null && downloads.equals(target.getParent())) { // only directly inside the downloads folder
            cb.Continue(target.toString(), false);
            return;
        }
        rejectedDownloads.add(id); // declined (or a path outside the downloads folder): cancel at the next update
        CefDownloadItemCallback running = runningDownloads.get(id);
        if (running != null) running.cancel();
    }

    /** For the protection test: tries to create (and remove) a file in a folder and reports whether Windows allowed it. */
    private static void probe(int id, Path dir) {
        Path f = dir.resolve("craftphone-probe-" + id + ".txt");
        String result;
        try { java.nio.file.Files.writeString(f, "probe"); java.nio.file.Files.delete(f); result = "written"; }
        catch (java.nio.file.AccessDeniedException e) { result = "denied"; }
        catch (Exception e) { result = e.getClass().getSimpleName() + ": " + e.getMessage(); }
        emit(ev("probe").put("id", id).put("result", result));
    }

    private static boolean allowed(String url) {
        try {
            String scheme = URI.create(url).getScheme();
            return scheme != null && SCHEMES.contains(scheme.toLowerCase(Locale.ROOT));
        } catch (Exception e) { return false; }
    }

    private void shutdown() {
        Thread killer = new Thread(() -> { sleep(3000); Runtime.getRuntime().halt(0); });
        killer.setDaemon(true);
        killer.start();
        for (Tab t : tabs.values()) close(t);
        sleep(300);
        if (app != null) app.dispose();
        Runtime.getRuntime().halt(0);
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); } }

    // ---- events ----
    private void installHandlers() {
        client.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override public void onAddressChange(CefBrowser b, CefFrame f, String url) {
                if (f == null || f.isMain()) tabEvent(b, "url").ifPresent(e -> emit(e.put("url", url)));
            }
            @Override public void onTitleChange(CefBrowser b, String title) {
                tabEvent(b, "title").ifPresent(e -> emit(e.put("title", title)));
                // JNI may have mangled emoji in the title: ask the page for it again, escaped to ASCII
                if (title != null && title.chars().anyMatch(ch -> ch > 0x7E))
                    b.executeJavaScript("console.log('" + TITLE_PREFIX + "'+JSON.stringify(document.title).replace(/[\\u007f-\\uffff]/g,"
                            + "c=>'\\\\u'+c.charCodeAt(0).toString(16).padStart(4,'0')))", "craftphone://title", 1);
            }
            @Override public void onFullscreenModeChange(CefBrowser b, boolean full) { tabEvent(b, "fullscreen").ifPresent(e -> emit(e.put("on", full))); }
            @Override public boolean onConsoleMessage(CefBrowser b, CefSettings.LogSeverity level, String msg, String src, int line) {
                if (msg != null && msg.startsWith(TITLE_PREFIX)) {
                    tabEvent(b, "title").ifPresent(e -> emit(e.put("title", GSON.fromJson(msg.substring(TITLE_PREFIX.length()), String.class))));
                    return true;
                }
                if (msg != null && msg.startsWith(JS_PREFIX)) {
                    int colon = msg.indexOf(':', JS_PREFIX.length());
                    tabEvent(b, "js").ifPresent(e -> emit(e.put("id", Integer.parseInt(msg.substring(JS_PREFIX.length(), colon))).put("result", msg.substring(colon + 1))));
                    return true;
                }
                return false;
            }
        });
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override public void onLoadingStateChange(CefBrowser b, boolean loading, boolean back, boolean fwd) {
                tabEvent(b, "state").ifPresent(e -> emit(e.put("loading", loading).put("back", back).put("fwd", fwd)));
            }
            @Override public void onLoadError(CefBrowser b, CefFrame f, CefLoadHandler.ErrorCode code, String text, String url) {
                if (f != null && f.isMain() && code != CefLoadHandler.ErrorCode.ERR_ABORTED)
                    tabEvent(b, "error").ifPresent(e -> emit(e.put("code", code.name()).put("text", text).put("url", url)));
            }
        });
        client.addLifeSpanHandler(new CefLifeSpanHandlerAdapter() {
            @Override public boolean onBeforePopup(CefBrowser b, CefFrame f, String url, String frameName) {
                tabEvent(b, "popup").ifPresent(e -> emit(e.put("url", url))); // Minecraft opens it as a tab
                return true;
            }
            @Override public void onBeforeClose(CefBrowser b) {
                Tab t = byBrowser.remove(b);
                if (t != null && t.context() != null) t.context().dispose(); // private tab: its cookies and cache go with it
            }
        });
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override public boolean onBeforeBrowse(CefBrowser b, CefFrame f, CefRequest r, boolean gesture, boolean redirect) {
                if (allowed(r.getURL())) return false;
                if (f == null || f.isMain()) tabEvent(b, "blocked").ifPresent(e -> emit(e.put("url", r.getURL())));
                return true;
            }
            @Override public void onRenderProcessTerminated(CefBrowser b, CefRequestHandler.TerminationStatus status, int code, String text) {
                tabEvent(b, "crashed").ifPresent(e -> emit(e.put("status", status.name())));
            }
        });
        client.addJSDialogHandler(new CefJSDialogHandlerAdapter() {
            @Override public boolean onJSDialog(CefBrowser b, String origin, JSDialogType type, String text, String prompt, CefJSDialogCallback cb, BoolRef suppress) {
                tabEvent(b, "dialog").ifPresent(e -> emit(e.put("kind", type.name()).put("text", text == null ? "" : text)));
                cb.Continue(type == JSDialogType.JSDIALOGTYPE_ALERT, ""); // alerts are shown as a notice; confirm/prompt answer "cancel"
                return true;
            }
            @Override public boolean onBeforeUnloadDialog(CefBrowser b, String text, boolean reload, CefJSDialogCallback cb) { cb.Continue(true, ""); return true; }
        });
        client.addDialogHandler((CefBrowser b, CefDialogHandler.FileDialogMode mode, String title, String path, Vector<String> filters,
                                 Vector<String> exts, Vector<String> descs, CefFileDialogCallback cb) -> {
            tabEvent(b, "dialog").ifPresent(e -> emit(e.put("kind", "FILE").put("text", "File uploads are not supported in CraftPhone's browser.")));
            cb.Cancel();
            return true;
        });
        client.addDownloadHandler(new CefDownloadHandler() {
            @Override public boolean onBeforeDownload(CefBrowser b, CefDownloadItem item, String name, CefBeforeDownloadCallback cb) {
                pendingDownloads.put(item.getId(), cb);
                tabEvent(b, "download-ask").ifPresent(e -> emit(e.put("id", item.getId()).put("name", name).put("size", item.getTotalBytes())
                        .put("mime", String.valueOf(item.getMimeType())).put("url", item.getURL())));
                return true;
            }
            @Override public void onDownloadUpdated(CefBrowser b, CefDownloadItem item, CefDownloadItemCallback cb) {
                try { downloadUpdated(item, cb); }
                catch (Throwable t) { System.err.println("[host] download update failed: " + t); t.printStackTrace(); System.err.flush(); }
            }
        });
    }

    /**
     * JCEF 152 never reports a finished download as complete: the last update has inProgress=false, complete=false and
     * zeroed sizes (seen in our logs). So a download counts as complete when it stops without being cancelled and the
     * file is at the path CEF reported while it ran.
     */
    private void downloadUpdated(CefDownloadItem item, CefDownloadItemCallback cb) {
        int id = item.getId();
        if (rejectedDownloads.contains(id)) cb.cancel();
        if (item.isInProgress()) runningDownloads.put(id, cb); else runningDownloads.remove(id);
        String path = item.getFullPath();
        if (path != null && !path.isEmpty()) downloadPaths.put(id, path);
        String known = downloadPaths.get(id);
        boolean finished = item.isComplete() || (!item.isInProgress() && !item.isCanceled() && !rejectedDownloads.contains(id)
                && known != null && java.nio.file.Files.isRegularFile(Path.of(known)));
        String state = finished ? "complete" : item.isCanceled() || (!item.isInProgress() && !finished) ? "canceled" : "progress";
        int pct = finished ? 100 : item.getPercentComplete();
        Integer last = lastPercent.put(id, pct);
        if (state.equals("progress") && last != null && last == pct) return; // throttle: one event per percent
        if (!state.equals("progress")) downloadPaths.remove(id);
        emit(ev("download").put("id", id).put("state", state).put("pct", pct).put("received", item.getReceivedBytes())
                .put("total", item.getTotalBytes()).put("path", known == null ? "" : known));
    }

    // ---- output ----
    private static final class Ev {
        final JsonObject o = new JsonObject();
        Ev put(String k, String v) { o.addProperty(k, v); return this; }
        Ev put(String k, Number v) { o.addProperty(k, v); return this; }
        Ev put(String k, boolean v) { o.addProperty(k, v); return this; }
    }

    private static Ev ev(String name) { return new Ev().put("ev", name); }

    private java.util.Optional<Ev> tabEvent(CefBrowser b, String name) {
        Tab t = byBrowser.get(b);
        return t == null ? java.util.Optional.empty() : java.util.Optional.of(ev(name).put("tab", t.id()));
    }

    private static void emit(Ev e) {
        String line = GSON.toJson(e.o);
        synchronized (BrowserHost.class) { out.println(line); }
    }
}
