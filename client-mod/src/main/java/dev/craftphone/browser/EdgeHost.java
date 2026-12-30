package dev.craftphone.browser;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Pages in the computer's own Edge or Chrome, run invisibly by {@link Cdp}. Understands the same commands and reports
 * the same events as the downloaded Chromium helper ({@code BrowserHost}), so {@link BrowserEngine} treats both alike.
 * Commands come from the client thread, answers from the connection's thread; the tab tables are guarded by this object.
 */
final class EdgeHost implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final int JPEG_QUALITY = 95, WHEEL_PIXELS = 120, NEWEST_KNOWN = 159, DECODERS = 4;
    private static final String NEW_TAB = "about:blank#craftphone-", TELL = "craftphoneTell";
    /**
     * Runs in every page. Reports what DevTools has no event for: a new title, and a page's video going full screen or
     * back. Also stops links to other programs (discord://) before they start: the browser would ask "Open this
     * program?" in a window nobody can see here, and the page takes no taps under it. For frames a content policy does that; taking its tag
     * away again leaves the policy in force and the page's own content as it was.
     */
    private static final String REPORTER = "(()=>{const tell=(k,v)=>{try{" + TELL + "(k+':'+v)}catch(e){}};let last,seen;"
            + "window.navigation&&navigation.addEventListener('navigate',e=>{const u=e.destination.url;if(!/^(https?|about|blob|data|javascript|file):/i.test(u)&&e.cancelable){e.preventDefault();tell('program',u)}});"
            + "const rule=()=>{if(!document.head)return false;const m=document.createElement('meta');m.httpEquiv='Content-Security-Policy';m.content='frame-src http: https: blob: data:';document.head.prepend(m);m.remove();return true};"
            + "if(!rule())new MutationObserver((l,o)=>{if(rule())o.disconnect()}).observe(document,{childList:true,subtree:true});"
            + "if(top!==self)return;"
            + "const title=()=>{if(document.title&&document.title!==last)tell('title',last=document.title)};"
            + "const watch=()=>{const t=document.querySelector('head>title');if(t&&t!==seen){seen=t;new MutationObserver(title).observe(t,{childList:true,characterData:true,subtree:true})}title()};"
            + "const go=()=>{watch();if(document.head)new MutationObserver(watch).observe(document.head,{childList:true})};"
            + "document.readyState==='loading'?addEventListener('DOMContentLoaded',go):go();"
            + "addEventListener('fullscreenchange',()=>tell('full',!!document.fullscreenElement),true)})()";

    private static final class Tab {
        final int id;
        String target, session, context, url;
        int w, h;
        boolean shown = true, loading, desktop, touch, microphone;
        double zoom = 1, fit = 1;
        Tab(int id) { this.id = id; }
    }

    private static final class Download { final int id; final String guid, name, url; final Tab tab; Path to; boolean asked, complete, declined; int pct = -1; long total;
        Download(int id, String guid, String name, String url, Tab tab) { this.id = id; this.guid = guid; this.name = name; this.url = url; this.tab = tab; } }

    private final Cdp cdp;
    private final Consumer<JsonObject> emit;
    private final double density;
    private final String major;
    private final Path downloads, pendingDir;
    private final Map<Integer, Tab> tabs = new HashMap<>();
    private final Map<String, Tab> bySession = new HashMap<>(), byTarget = new HashMap<>();
    private final Map<String, Download> downloading = new HashMap<>();
    private final ExecutorService decoders = Executors.newFixedThreadPool(DECODERS, r -> {
        Thread t = new Thread(r, "PhoneOS-Browser-Picture");
        t.setPriority(Thread.NORM_PRIORITY - 2); // when the computer has too much to do, the game comes first
        t.setDaemon(true);
        return t;
    });
    private int nextDownload = 1;

    /**
     * @param density picture pixels per page pixel, fixed for this run
     * @param work    PhoneOS's own folder for this browser: profile, log and downloads not yet confirmed
     */
    EdgeHost(Path exe, Path work, Path downloads, double density, Consumer<JsonObject> emit) throws IOException {
        this.emit = emit;
        this.density = density;
        this.downloads = downloads.toAbsolutePath().normalize();
        major = majorVersion(exe);
        pendingDir = work.resolve("pending").toAbsolutePath();
        Files.createDirectories(pendingDir);
        try (Stream<Path> old = Files.list(pendingDir)) { for (Path p : old.toList()) Files.deleteIfExists(p); } // never confirmed
        cdp = new Cdp(exe, work.resolve("profile"), work.resolve("browser.log"), userAgent(false), density, this::event);
        cdp.process().onExit().thenAccept(p -> emit(ev("exit"), "code", p.exitValue(), "pid", p.pid()));
        cdp.send(null, "Target.setDiscoverTargets", "discover", true);
        saveDownloadsAside(null);
    }

    private static String majorVersion(Path exe) {
        try (Stream<Path> near = Files.list(exe.getParent())) { // Windows: Application\159.0.4402.78 next to the program
            return near.map(p -> p.getFileName().toString()).filter(n -> n.matches("\\d+(\\.\\d+){3}"))
                    .map(n -> Integer.parseInt(n.substring(0, n.indexOf('.')))).max(Integer::compare).orElse(NEWEST_KNOWN).toString();
        } catch (IOException e) { return String.valueOf(NEWEST_KNOWN); }
    }

    private String userAgent(boolean desktop) {
        return "Mozilla/5.0 (" + (desktop ? "Windows NT 10.0; Win64; x64" : "Linux; Android 14; PhoneOS") + ") AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + major + ".0.0.0 " + (desktop ? "" : "Mobile ") + "Safari/537.36";
    }

    long pid() { return cdp.pid(); }
    Process process() { return cdp.process(); }

    // ---- commands ----
    synchronized void command(JsonObject o) {
        String op = o.get("op").getAsString();
        if (op.equals("download")) { answer(o.get("id").getAsInt(), o.has("path") ? Path.of(o.get("path").getAsString()) : null); return; }
        if (op.equals("drop")) { cdp.send(null, "Target.closeTarget", "targetId", o.get("target").getAsString()); return; }
        int id = o.get("tab").getAsInt();
        if (op.equals("create")) { create(id, o); return; }
        Tab t = tabs.get(id);
        if (t == null) return;
        if (op.equals("resize")) { t.w = o.get("w").getAsInt(); t.h = o.get("h").getAsInt(); t.touch = o.get("touch").getAsBoolean(); if (t.session != null) size(t); return; }
        if (op.equals("show")) { show(t); return; }
        if (op.equals("close")) { close(t); return; }
        if (t.session == null) return; // still opening
        switch (op) {
            case "nav" -> navigate(t, o.get("url").getAsString());
            case "back" -> history(t, -1);
            case "forward" -> history(t, 1);
            case "reload" -> cdp.send(t.session, "Page.reload");
            case "stop" -> cdp.send(t.session, "Page.stopLoading");
            case "zoom" -> { t.zoom = Math.pow(1.2, o.get("level").getAsDouble()); zoom(t); }
            case "js" -> eval(t, o.get("id").getAsInt(), o.get("code").getAsString());
            case "mouse" -> mouse(t, o);
            case "key" -> key(t, o);
            case "text" -> cdp.send(t.session, "Input.insertText", "text", o.get("text").getAsString());
            case "desktop" -> { t.desktop = o.get("on").getAsBoolean(); identity(t); size(t); }
            case "mic" -> microphone(t, o.get("origin").getAsString(), o.get("on").getAsBoolean());
            case "window" -> cdp.send(t.session, "Runtime.evaluate", "expression", "document.fullscreenElement&&document.exitFullscreen()");
            default -> {}
        }
    }

    private void create(int id, JsonObject o) {
        Tab t = new Tab(id);
        t.w = o.get("w").getAsInt();
        t.h = o.get("h").getAsInt();
        t.desktop = o.get("desktop").getAsBoolean();
        t.touch = o.get("touch").getAsBoolean();
        tabs.put(id, t);
        for (Tab other : tabs.values()) if (other != t) hide(other);
        if (o.has("target")) { // a window the page itself opened: keep it, so sign-in pop-ups can report back to their page
            t.target = o.get("target").getAsString();
            attach(t, null);
            return;
        }
        String url = t.url = o.get("url").getAsString();
        CompletableFuture<JsonObject> context = o.get("private").getAsBoolean() ? cdp.send(null, "Target.createBrowserContext") : CompletableFuture.completedFuture(new JsonObject());
        context.thenCompose(c -> {
            if (!c.has("browserContextId")) return cdp.send(null, "Target.createTarget", "url", NEW_TAB + id);
            t.context = c.get("browserContextId").getAsString();
            saveDownloadsAside(t.context);
            return cdp.send(null, "Target.createTarget", "url", NEW_TAB + id, "browserContextId", t.context);
        }).thenAccept(r -> { t.target = r.get("targetId").getAsString(); attach(t, url); }).exceptionally(e -> failed(t, e));
    }

    private void attach(Tab t, String url) {
        cdp.send(null, "Target.attachToTarget", "targetId", t.target, "flatten", true).thenAccept(r -> {
            synchronized (this) {
                t.session = r.get("sessionId").getAsString();
                if (tabs.get(t.id) != t) { closeTarget(t); return; } // closed while it was opening
                bySession.put(t.session, t);
                byTarget.put(t.target, t);
                for (String domain : new String[]{"Page.enable", "Runtime.enable", "Inspector.enable"}) cdp.send(t.session, domain);
                cdp.send(t.session, "Runtime.addBinding", "name", TELL);
                cdp.send(t.session, "Page.addScriptToEvaluateOnNewDocument", "source", REPORTER + ";" + SiteQuality.SCRIPT + ";" + SiteFeed.SCRIPT);
                cdp.send(t.session, "Page.setInterceptFileChooserDialog", "enabled", true);
                cdp.send(t.session, "Emulation.setFocusEmulationEnabled", "enabled", true);
                identity(t);
                size(t).thenRun(() -> begin(t, url)).exceptionally(e -> failed(t, e)); // Edge can crash when a page loads into a tab still being set up
            }
        }).exceptionally(e -> failed(t, e));
    }

    private synchronized void begin(Tab t, String url) {
        if (url != null) navigate(t, url);
        else { cdp.send(t.session, "Runtime.evaluate", "expression", REPORTER); state(t); }
        if (t.shown && url == null) cast(t); // else as soon as the page is there
    }

    private Void failed(Tab t, Throwable e) {
        LOG.warn("[PhoneOS] The browser could not open a tab: {}", e.toString());
        emit(ev("crashed", t), "status", "TAB_NOT_OPENED");
        return null;
    }

    private void navigate(Tab t, String url) {
        if (!WebPolicy.loadable(url)) { emit(ev("blocked", t), "url", url); return; }
        cdp.send(t.session, "Page.navigate", "url", url).whenComplete((r, e) -> {
            String why = e != null ? e.getMessage() : r.has("errorText") ? r.get("errorText").getAsString() : null;
            if (why != null && !why.contains("ERR_ABORTED")) emit(ev("error", t), "code", why.replace("net::", ""), "text", why, "url", url); // aborted: it became a download
        });
    }

    private void history(Tab t, int step) {
        cdp.send(t.session, "Page.getNavigationHistory").thenAccept(h -> {
            int to = h.get("currentIndex").getAsInt() + step;
            var all = h.getAsJsonArray("entries");
            if (to >= 0 && to < all.size() && WebPolicy.loadable(all.get(to).getAsJsonObject().get("url").getAsString()))
                cdp.send(t.session, "Page.navigateToHistoryEntry", "entryId", all.get(to).getAsJsonObject().get("id").getAsInt());
        });
    }

    private CompletableFuture<JsonObject> size(Tab t) {
        t.fit = fit(t);
        int w = (int) Math.round(t.w * t.fit), h = (int) Math.round(t.h * t.fit);
        boolean wide = t.w > t.h; // a phone turned on its side: YouTube lays out its full screen video by this and the screen size
        cdp.send(t.session, "Emulation.setDeviceMetricsOverride", "width", w, "height", h, "deviceScaleFactor", density / t.fit, "mobile", !t.desktop,
                "screenWidth", w, "screenHeight", h, "screenOrientation", Map.of("type", wide ? "landscapePrimary" : "portraitPrimary", "angle", wide ? 90 : 0));
        return cdp.send(t.session, "Emulation.setTouchEmulationEnabled", "enabled", t.touch, "maxTouchPoints", t.touch ? 5 : 1);
    }

    /** TikTok's computer version needs a page this wide, or its right side is cut off: the same picture, with everything a little smaller. */
    private static final double TIKTOK_WIDTH = 500;

    private static double fit(Tab t) { return t.desktop && t.w < TIKTOK_WIDTH && WebPolicy.sameSite(t.url, WebPolicy.TIKTOK) ? TIKTOK_WIDTH / t.w : 1; }

    /** Phone or desktop version of web sites. */
    private void identity(Tab t) {
        JsonObject meta = new JsonObject();
        meta.addProperty("platform", t.desktop ? "Windows" : "Android");
        meta.addProperty("platformVersion", t.desktop ? "15.0.0" : "14.0.0");
        meta.addProperty("architecture", t.desktop ? "x86" : "");
        meta.addProperty("model", t.desktop ? "" : "PhoneOS");
        meta.addProperty("mobile", !t.desktop);
        cdp.send(t.session, "Emulation.setUserAgentOverride", "userAgent", userAgent(t.desktop), "platform", t.desktop ? "Win32" : "Linux armv81", "userAgentMetadata", meta);
    }

    private void zoom(Tab t) { cdp.send(t.session, "Runtime.evaluate", "expression", "document.documentElement.style.zoom=" + t.zoom); }

    private void microphone(Tab t, String origin, boolean on) {
        t.microphone = on;
        List<Object> p = new ArrayList<>(on ? List.of("origin", origin, "permissions", List.of("audioCapture")) : List.of());
        if (t.context != null) p.addAll(List.of("browserContextId", t.context));
        cdp.send(null, on ? "Browser.grantPermissions" : "Browser.resetPermissions", p.toArray());
    }

    private void eval(Tab t, int id, String code) {
        cdp.send(t.session, "Runtime.evaluate", "awaitPromise", true, "returnByValue", true,
                "expression", "(async()=>{try{return {ok:await (" + code + ")}}catch(e){return {err:String(e)}}})()").whenComplete((r, e) -> {
            JsonElement value = r == null ? null : r.getAsJsonObject("result").get("value");
            JsonObject bad = new JsonObject();
            bad.addProperty("err", String.valueOf(e != null ? e.getMessage() : r));
            emit(ev("js", t), "id", id, "result", (value == null ? bad : value).toString());
        });
    }

    // ---- showing and closing ----
    private void show(Tab t) {
        for (Tab other : tabs.values()) if (other != t) hide(other);
        t.shown = true;
        if (t.session != null) cast(t);
    }

    private void hide(Tab t) {
        if (!t.shown) return;
        t.shown = false;
        if (t.session == null) return;
        cdp.send(t.session, "Page.stopScreencast");
        if (!t.microphone) cdp.send(t.session, "Runtime.evaluate", "expression", "document.querySelectorAll('video,audio').forEach(m=>m.pause())"); // like a phone; a voice call goes on
    }

    /** Asking again while pictures already come is refused by the browser, which is fine. */
    private void cast(Tab t) { cdp.send(t.session, "Page.startScreencast", "format", "jpeg", "quality", JPEG_QUALITY, "maxWidth", 8000, "maxHeight", 8000); }

    /** Starting afresh always brings a picture. While a page loads the first one can get lost, and a page that does not move sends no other. */
    private void recast(Tab t) {
        if (!t.shown) return;
        cdp.send(t.session, "Page.stopScreencast");
        cast(t);
    }

    private void close(Tab t) {
        tabs.remove(t.id);
        if (t.session != null) closeTarget(t);
    }

    private void closeTarget(Tab t) {
        bySession.remove(t.session);
        byTarget.remove(t.target);
        cdp.send(null, "Target.closeTarget", "targetId", t.target);
        if (t.context != null) cdp.send(null, "Target.disposeBrowserContext", "browserContextId", t.context); // private: cookies and cache go with it
    }

    // ---- input ----
    private void mouse(Tab t, JsonObject o) {
        String type = o.get("t").getAsString();
        int x = (int) (o.get("x").getAsInt() * t.fit), y = (int) (o.get("y").getAsInt() * t.fit), mods = CdpKeys.mods(o.get("mods").getAsInt()), button = o.get("b").getAsInt();
        if (type.equals("wheel")) {
            cdp.send(t.session, "Input.dispatchMouseEvent", "type", "mouseWheel", "x", x, "y", y, "deltaX", 0, "deltaY", -o.get("d").getAsDouble() * WHEEL_PIXELS, "modifiers", mods);
            return;
        }
        if (t.touch && button == 0) { // a finger on the phone: tap, swipe
            String touch = switch (type) { case "press" -> "touchStart"; case "drag" -> "touchMove"; case "release" -> "touchEnd"; default -> null; };
            if (touch == null) return;
            cdp.send(t.session, "Input.dispatchTouchEvent", "type", touch, "touchPoints", touch.equals("touchEnd") ? List.of() : List.of(Map.of("x", x, "y", y)), "modifiers", mods);
            return;
        }
        String event = switch (type) { case "press" -> "mousePressed"; case "release" -> "mouseReleased"; default -> "mouseMoved"; };
        boolean moving = type.equals("move"), down = type.equals("press") || type.equals("drag");
        String name = moving ? "none" : button == 1 ? "right" : button == 2 ? "middle" : "left"; // GLFW: 1 right, 2 middle
        cdp.send(t.session, "Input.dispatchMouseEvent", "type", event, "x", x, "y", y, "button", name, "buttons", down ? button == 1 ? 2 : button == 2 ? 4 : 1 : 0,
                "clickCount", o.get("n").getAsInt(), "modifiers", mods);
    }

    private void key(Tab t, JsonObject o) {
        if (o.get("t").getAsString().equals("char")) {
            cdp.send(t.session, "Input.dispatchKeyEvent", "type", "char", "text", Character.toString(o.get("c").getAsInt()));
            return;
        }
        CdpKeys k = CdpKeys.of(o.get("k").getAsInt());
        if (k == null) return;
        int mods = CdpKeys.mods(o.get("mods").getAsInt());
        List<Object> p = new ArrayList<>(Arrays.asList("windowsVirtualKeyCode", k.windowsCode(), "code", k.code(), "key", k.key(), "modifiers", mods));
        List<Object> down = new ArrayList<>(p);
        boolean enter = k.windowsCode() == 13;
        down.addAll(List.of("type", enter ? "keyDown" : "rawKeyDown"));
        if (enter) down.addAll(List.of("text", "\r"));
        cdp.send(t.session, "Input.dispatchKeyEvent", down.toArray());
        p.addAll(List.of("type", "keyUp")); // Minecraft screens get no key-up
        cdp.send(t.session, "Input.dispatchKeyEvent", p.toArray());
    }

    // ---- events ----
    private void event(JsonObject o) {
        String method = o.get("method").getAsString();
        JsonObject p = o.getAsJsonObject("params");
        if (method.equals("Page.screencastFrame")) { picture(o.get("sessionId").getAsString(), p); return; }
        synchronized (this) {
            if (o.has("sessionId")) { Tab t = bySession.get(o.get("sessionId").getAsString()); if (t != null) pageEvent(t, method, p); }
            else browserEvent(method, p);
        }
    }

    private void pageEvent(Tab t, String method, JsonObject p) {
        boolean main = !p.has("frameId") || p.get("frameId").getAsString().equals(t.target);
        switch (method) {
            case "Page.frameStartedLoading" -> { if (main) { t.loading = true; state(t); } }
            case "Page.frameStoppedLoading" -> { if (main) { t.loading = false; recast(t); state(t); } }
            case "Page.frameNavigated" -> {
                JsonObject f = p.getAsJsonObject("frame");
                if (f.has("parentId")) return;
                if (f.has("unreachableUrl")) {
                    emit(ev("url", t), "url", f.get("unreachableUrl").getAsString());
                    emit(ev("error", t), "code", "The page could not be loaded", "text", "", "url", f.get("unreachableUrl").getAsString());
                } else if (!f.get("url").getAsString().startsWith("about:")) emit(ev("url", t), "url", f.get("url").getAsString());
                if (t.shown) cast(t); // another site may mean another process, which has to be asked again
                state(t);
            }
            case "Page.navigatedWithinDocument" -> { if (main) { emit(ev("url", t), "url", p.get("url").getAsString()); state(t); } }
            case "Page.domContentEventFired" -> { if (t.zoom != 1) zoom(t); recast(t); }
            case "Page.javascriptDialogOpening" -> {
                String type = p.get("type").getAsString();
                cdp.send(t.session, "Page.handleJavaScriptDialog", "accept", type.equals("alert") || type.equals("beforeunload")); // questions are answered "cancel"
                if (!type.equals("beforeunload")) emit(ev("dialog", t), "kind", type, "text", p.get("message").getAsString());
            }
            case "Page.fileChooserOpened" -> emit(ev("dialog", t), "kind", "FILE", "text", "File uploads are not supported in PhoneOS's browser.");
            case "Runtime.bindingCalled" -> { if (p.get("name").getAsString().equals(TELL)) told(t, p.get("payload").getAsString()); }
            case "Inspector.targetCrashed" -> emit(ev("crashed", t), "status", "PROCESS_CRASHED");
            default -> {}
        }
    }

    private void told(Tab t, String what) { // a page could call this itself: all it can fake is its own title, full screen and a notice
        if (what.startsWith("title:")) emit(ev("title", t), "title", what.substring(6, Math.min(what.length(), 500)));
        else if (what.startsWith("program:")) emit(ev("blocked", t), "url", what.substring(8, Math.min(what.length(), 500)));
        else if (what.startsWith("full:")) emit(ev("fullscreen", t), "on", what.endsWith("true"));
    }

    private void state(Tab t) {
        boolean loading = t.loading;
        cdp.send(t.session, "Page.getNavigationHistory").thenAccept(h -> {
            int at = h.get("currentIndex").getAsInt(), n = h.getAsJsonArray("entries").size();
            String url = h.getAsJsonArray("entries").get(at).getAsJsonObject().get("url").getAsString();
            if (WebPolicy.loadable(url) && !url.equals(t.url)) { emit(ev("url", t), "url", t.url = url); if (fit(t) != t.fit) size(t); } // also for a window that was loading before we took it over
            boolean back = at > 0 && !h.getAsJsonArray("entries").get(at - 1).getAsJsonObject().get("url").getAsString().startsWith("about:");
            emit(ev("state", t), "loading", loading, "back", back, "fwd", at < n - 1);
        });
    }

    private void browserEvent(String method, JsonObject p) {
        switch (method) {
            case "Target.targetCreated" -> {
                JsonObject i = p.getAsJsonObject("targetInfo");
                if (!i.get("type").getAsString().equals("page") || !i.has("openerId")) return; // only windows a page opened
                Tab from = byTarget.get(i.get("openerId").getAsString());
                String id = i.get("targetId").getAsString();
                if (from == null) cdp.send(null, "Target.closeTarget", "targetId", id);
                else emit(ev("popup", from), "url", i.get("url").getAsString(), "target", id);
            }
            case "Target.targetDestroyed" -> { Tab t = byTarget.get(p.get("targetId").getAsString()); if (t != null) emit(ev("closed", t)); }
            case "Browser.downloadWillBegin" -> {
                Tab t = byTarget.get(p.get("frameId").getAsString());
                String guid = p.get("guid").getAsString();
                // From a frame inside a page: the tab, and so whether it is private, is unknown. Keep the address to ourselves then.
                downloading.put(guid, new Download(nextDownload++, guid, p.get("suggestedFilename").getAsString(), t == null ? "" : p.get("url").getAsString(), t));
            }
            case "Browser.downloadProgress" -> { Download d = downloading.get(p.get("guid").getAsString()); if (d != null) progress(d, p); }
            default -> {}
        }
    }

    // ---- downloads: kept aside under a random name until the player agrees ----
    private void saveDownloadsAside(String context) {
        List<Object> p = new ArrayList<>(List.of("behavior", "allowAndName", "downloadPath", pendingDir.toString(), "eventsEnabled", true));
        if (context != null) p.addAll(List.of("browserContextId", context));
        cdp.send(null, "Browser.setDownloadBehavior", p.toArray()).exceptionally(e -> { LOG.warn("[PhoneOS] Downloads are not available: {}", e.toString()); return null; });
    }

    private void progress(Download d, JsonObject p) {
        String state = p.get("state").getAsString();
        d.total = p.get("totalBytes").getAsLong();
        long received = p.get("receivedBytes").getAsLong();
        if (!d.asked) {
            d.asked = true;
            emit(d.tab == null ? ev("download-ask") : ev("download-ask", d.tab), "id", d.id, "name", d.name, "size", d.total, "mime", "", "url", d.url);
        }
        if (state.equals("canceled")) { finish(d, "canceled"); return; }
        if (state.equals("completed")) { d.complete = true; if (d.to != null) keep(d); else if (d.declined) finish(d, "canceled"); return; }
        int pct = d.total > 0 ? (int) (received * 100 / d.total) : 0;
        if (d.to != null && pct != d.pct) { d.pct = pct; report(d, "progress", pct); }
    }

    private void answer(int id, Path path) {
        Download d = downloading.values().stream().filter(x -> x.id == id).findFirst().orElse(null);
        if (d == null) return;
        Path to = path == null ? null : path.toAbsolutePath().normalize();
        if (to != null && downloads.equals(to.getParent())) { d.to = to; if (d.complete) keep(d); return; } // only directly inside the downloads folder
        d.declined = true;
        if (d.complete) finish(d, "canceled"); else cdp.send(null, "Browser.cancelDownload", "guid", d.guid);
    }

    private void keep(Download d) {
        try { Files.move(pendingDir.resolve(d.guid), d.to); finish(d, "complete"); }
        catch (IOException e) { LOG.warn("[PhoneOS] Could not save the download {}: {}", d.to, e.toString()); finish(d, "canceled"); }
    }

    private void finish(Download d, String state) {
        downloading.remove(d.guid);
        try { Files.deleteIfExists(pendingDir.resolve(d.guid)); }
        catch (IOException e) { LOG.debug("[PhoneOS] {} is removed at the next start: {}", d.guid, e.toString()); }
        report(d, state, state.equals("complete") ? 100 : 0);
    }

    private void report(Download d, String state, int pct) {
        emit(ev("download"), "id", d.id, "state", state, "pct", pct, "received", 0, "total", d.total, "path", d.to == null ? "" : d.to.toString());
    }

    // ---- pictures ----
    // The browser sends at most two pictures ahead and waits for the answers. While the game keeps taking pictures we
    // answer at once, so the next one is made during decoding (a third more pictures at 4K). As soon as one lies there
    // untaken we answer only when it is taken: a phone that is put away costs nothing.
    private PageFrame ready;
    private final List<Runnable> owed = new ArrayList<>();
    private int received, published, decoding;
    private boolean closed;
    private final Object pictures = new Object();

    private void picture(String session, JsonObject p) {
        int ack = p.get("sessionId").getAsInt(), seq, tab;
        synchronized (this) { Tab t = bySession.get(session); tab = t == null ? -1 : t.id; seq = ++received; }
        Runnable answer = () -> cdp.send(session, "Page.screencastFrameAck", "sessionId", ack);
        String data = p.get("data").getAsString();
        boolean ahead;
        synchronized (pictures) { ahead = ready == null && owed.isEmpty() && decoding < DECODERS - 1; decoding++; }
        if (ahead) answer.run();
        Runnable rest = ahead ? () -> {} : answer;
        try {
            decoders.execute(() -> {
                try { decode(tab, seq, data, rest); } finally { synchronized (pictures) { decoding--; } }
            });
        }
        catch (java.util.concurrent.RejectedExecutionException e) { LOG.debug("[PhoneOS] Picture after closing"); }
    }

    private void decode(int tab, int seq, String base64, Runnable answer) {
        byte[] jpeg = Base64.getDecoder().decode(base64);
        ByteBuffer in = MemoryUtil.memAlloc(jpeg.length).put(jpeg).flip();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1), channels = stack.mallocInt(1);
            ByteBuffer rgba = STBImage.stbi_load_from_memory(in, w, h, channels, 4);
            if (rgba == null) { answer.run(); return; }
            publish(new PageFrame(tab, seq, w.get(0), h.get(0), rgba, () -> STBImage.stbi_image_free(rgba)), answer);
        } finally { MemoryUtil.memFree(in); }
    }

    private void publish(PageFrame f, Runnable answer) {
        synchronized (pictures) {
            owed.add(answer);
            if (closed || f.seq() < published) { f.close(); return; } // a newer one overtook it
            if (ready != null) ready.close();
            ready = f;
            published = f.seq();
        }
    }

    /** Number of the newest picture. */
    int newest() { synchronized (pictures) { return published; } }

    /** The newest picture not taken yet, or null. */
    PageFrame take() {
        List<Runnable> answers;
        PageFrame f;
        synchronized (pictures) {
            f = ready;
            ready = null;
            answers = List.copyOf(owed);
            owed.clear();
        }
        answers.forEach(Runnable::run);
        return f;
    }

    @Override public void close() {
        cdp.close();
        decoders.shutdown();
        synchronized (pictures) { closed = true; if (ready != null) ready.close(); ready = null; }
    }

    // ---- output ----
    private static JsonObject ev(String name) { JsonObject o = new JsonObject(); o.addProperty("ev", name); return o; }
    private static JsonObject ev(String name, Tab t) { JsonObject o = ev(name); o.addProperty("tab", t.id); return o; }

    private void emit(JsonObject o, Object... values) {
        for (int i = 0; i < values.length; i += 2) {
            String k = (String) values[i];
            Object v = values[i + 1];
            if (v instanceof Number n) o.addProperty(k, n); else if (v instanceof Boolean b) o.addProperty(k, b); else o.addProperty(k, String.valueOf(v));
        }
        emit.accept(o);
    }
}
