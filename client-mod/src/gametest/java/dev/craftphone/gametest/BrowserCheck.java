package dev.craftphone.gametest;

import com.sun.net.httpserver.HttpServer;
import dev.craftphone.apps.BrowserApp;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.BrowserFullScreen;
import dev.craftphone.browser.WebTab;
import dev.craftphone.browser.WinSecurity;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.lwjgl.glfw.GLFW;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The in-phone browser in the real game: Chromium in its helper process, a deterministic local page (served here on
 * 127.0.0.1:18107) clicked, typed into, dragged and scrolled through mapped phone coordinates, JavaScript, HTTPS,
 * audio, HTML5 video, downloads, private tabs, permissions, full screen, a killed renderer, a killed helper, cleanup on
 * close / world exit, FPS with and without a page, and the start-failure fallback.
 */
final class BrowserCheck {
    private static final int PORT = 18107;
    private static final String BASE = "http://127.0.0.1:" + PORT;
    private static final String PAGE = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>start</title>
            <style>body{margin:0;font:16px sans-serif}#btn{position:absolute;left:20px;top:20px;width:200px;height:80px;font-size:24px;background:#2a7;color:#fff;border:0}
            #inp{position:absolute;left:20px;top:130px;width:300px;height:40px;font-size:20px}#sel{position:absolute;left:20px;top:200px;width:320px;font-size:22px}
            #tall{height:3000px;background:linear-gradient(#fff,#36c)}</style></head><body>
            <button id="btn" onclick="this.textContent='clicked';document.title='clicked';beep()">Click me</button>
            <input id="inp" oninput="document.title='typed:'+this.value">
            <p id="sel">Select this sentence by dragging across it.</p><div id="tall"></div>
            <script>function beep(){const a=new AudioContext();const o=a.createOscillator();const g=a.createGain();g.gain.value=0.05;
            o.connect(g).connect(a.destination);o.frequency.value=440;o.start();o.stop(a.currentTime+0.4);window.audioState=a.state;}</script>
            </body></html>""";

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private HttpServer server;

    BrowserCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
    }

    void run() {
        try {
            startServer();
            runChecked();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (server != null) server.stop(0);
            ctx.runOnClient(c -> { BrowserEngine.overrideInstallDir(null); BrowserEngine.get().stop(); });
            ctx.setScreen(() -> null); // client game tests must end on the title screen
        }
    }

    private void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/", ex -> {
            byte[] body = PAGE.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/file", ex -> {
            byte[] body = "CraftPhone download test\n".repeat(4000).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/octet-stream");
            ex.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"../craftphone-test.txt\"");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/file2", ex -> {
            byte[] body = "MZ fake program\n".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/octet-stream");
            ex.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"evil.jar\"");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/login", ex -> {
            byte[] body = "<!doctype html><title>Sign in</title><form><input name=u><input type=password name=p></form>".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/tampered.jar", ex -> { // stands in for a Chromium package that was changed on the way
            byte[] body = "PK not the real Chromium package".repeat(1000).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    // ---- helpers ----
    private BrowserEngine engine() { return BrowserEngine.get(); }

    private boolean waitFor(Supplier<Boolean> cond, int ticks) {
        for (int i = 0; i < ticks; i++) {
            if (ctx.computeOnClient(c -> cond.get())) return true;
            ctx.waitTick();
        }
        return false;
    }

    private WebTab tab() { return ctx.computeOnClient(c -> engine().visible()); }
    private String title() { return ctx.computeOnClient(c -> engine().visible() == null ? "" : engine().visible().title); }

    private String eval(String code) {
        AtomicReference<String> out = new AtomicReference<>();
        ctx.runOnClient(c -> engine().eval(engine().visible(), code, out::set));
        waitFor(() -> out.get() != null, 200);
        return out.get();
    }

    /** Window pixel position of a page pixel of the visible tab, as drawn on the phone. */
    private double[] pageToWindow(int px, int py) {
        return ctx.computeOnClient(c -> {
            BrowserApp app = (BrowserApp) PhoneOS.get().currentApp();
            Rect r = app.web().page().rect();
            WebTab t = engine().visible();
            double s = c.getWindow().getScaleFactor();
            return new double[]{(r.x() + (px + 0.5) * r.w() / (double) t.viewW()) * s, (r.y() + (py + 0.5) * r.h() / (double) t.viewH()) * s};
        });
    }

    private void clickPage(int px, int py) {
        double[] p = pageToWindow(px, py);
        ctx.getInput().setCursorPos(p[0], p[1]);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(4);
    }

    private static List<Long> jcefHelpers() {
        try {
            Process p = new ProcessBuilder("tasklist", "/FI", "IMAGENAME eq jcef_helper.exe", "/FO", "CSV", "/NH").redirectErrorStream(true).start();
            List<Long> pids = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) {
                    String[] f = line.split("\",\"");
                    if (f.length > 1 && f[0].contains("jcef_helper.exe")) pids.add(Long.parseLong(f[1].replace("\"", "")));
                }
            }
            p.waitFor();
            return pids;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** PIDs of Chromium renderer processes (from their command lines; Java can't read other processes' arguments on Windows). */
    private static Set<Long> rendererPids() {
        try {
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    // no double quotes: Java's Windows argument quoting would mangle them
                    "Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'jcef_helper.exe' -and $_.CommandLine -like '*--type=renderer*' } | ForEach-Object { $_.ProcessId }")
                    .redirectErrorStream(true);
            pb.environment().remove("PSModulePath"); // a PowerShell 7 module path (inherited from the build shell) breaks Windows PowerShell's CIM cmdlets
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            Set<Long> pids = out.lines().map(String::strip).filter(l -> l.matches("\\d+")).map(Long::parseLong).collect(Collectors.toSet());
            if (pids.isEmpty()) System.out.println("[CraftPhone-GameTest] powershell output: " + out.strip());
            return pids;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private void openBrowser(String url) {
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> {
            if (PhoneOS.get().locked()) PhoneOS.get().unlock("");
            BrowserApp.store().get().embedded = true;
            PhoneOS.get().open("browser", url);
        });
    }

    private void loaded(String expectTitle, int ticks, String what) {
        check.accept(waitFor(() -> { WebTab t = engine().visible(); return t != null && !t.loading && expectTitle.equals(t.title); }, ticks),
                what + " (title '" + title() + "', state " + ctx.computeOnClient(c -> engine().state() + " " + engine().error()) + ")");
    }

    // ---- the checks ----
    private void runChecked() throws Exception {
        tamperedDownload();
        consentScreen();
        List<Long> before = jcefHelpers();
        log.accept("Chromium processes before start: " + before.size() + "; installed: " + ctx.computeOnClient(c -> BrowserEngine.installed()));
        long t0 = System.currentTimeMillis();
        openBrowser(BASE + "/");
        check.accept(waitFor(() -> engine().ready(), 20 * 600), "Chromium helper started (" + ctx.computeOnClient(c -> engine().version()) + ")");
        log.accept("helper ready after " + (System.currentTimeMillis() - t0) + " ms; host pid " + ctx.computeOnClient(c -> engine().hostPid())
                + ", Minecraft pid " + ProcessHandle.current().pid());
        loaded("start", 600, "local test page loaded in the phone");
        ctx.waitTicks(10);
        ctx.takeScreenshot("browser-01-local-page");
        check.accept(ctx.computeOnClient(c -> engine().helperProcesses().size()) >= 2,
                "Chromium runs as separate processes under the helper (" + ctx.computeOnClient(c -> engine().helperProcesses().size()) + ")");
        lowIntegrity();

        // click: the button sits at page (20..220, 20..100)
        clickPage(120, 60);
        check.accept(waitFor(() -> "clicked".equals(engine().visible().title), 100), "mouse click on mapped coordinates runs page JavaScript (title '" + title() + "')");
        String audio = eval("window.audioState");
        log.accept("Web Audio after the click: " + audio + " (a 440 Hz beep played through the speakers)");
        check.accept(audio != null && audio.contains("running"), "audio context runs after a real click");
        String played = eval("(()=>{const a=new AudioContext(),o=a.createOscillator(),g=a.createGain();g.gain.value=0.03;o.frequency.value=" + GameSoundCheck.TONE + ";o.connect(g).connect(a.destination);o.start();o.stop(a.currentTime+4);return a.state})()");
        GameSoundCheck.webSound(ctx, engine().hostPid(), played, check, log);

        // keyboard + Unicode into the input at page (20..320, 130..170)
        clickPage(150, 150);
        check.accept(ctx.computeOnClient(c -> PhoneDisplay.live().typing()), "clicking the page takes keyboard focus (counts as typing for push-to-talk)");
        String text = "Hello Мир ñ 日本 🎉";
        ctx.getInput().typeChars("Hello Мир ñ 日本 ");
        ctx.getInput().typeChar(0x1F389); // the test API's typeChars splits surrogate pairs; GLFW delivers whole code points
        ctx.waitTicks(5);
        String typed = eval("document.getElementById('inp').value");
        check.accept(com.google.gson.JsonParser.parseString(typed).getAsJsonObject().get("ok").getAsString().equals(text),
                "typed Unicode text incl. emoji reaches the page (" + typed + "; title seen by Minecraft '" + title() + "')");
        check.accept(waitFor(() -> ("typed:" + text).equals(engine().visible().title), 60), "page title with emoji reaches Minecraft intact (" + title() + ")");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_BACKSPACE);
        ctx.waitTicks(5);
        String afterBack = eval("document.getElementById('inp').value");
        check.accept(com.google.gson.JsonParser.parseString(afterBack).getAsJsonObject().get("ok").getAsString().equals(text.substring(0, text.length() - 2)),
                "one Backspace deletes the whole emoji (" + afterBack + ")");
        ctx.takeScreenshot("browser-02-typed");

        // fast mixed typing: every character must arrive in order (emoji once took a faster way in and overtook letters)
        eval("(document.getElementById('inp').value='')");
        StringBuilder want = new StringBuilder();
        for (int i = 0; i < 40; i++) for (int cp : new int[]{'a' + i % 26, 0x65E5, 0x1F389, '0' + i % 10, 0x1F600}) {
            ctx.getInput().typeChar(cp);
            want.appendCodePoint(cp);
        }
        String[] mixed = new String[1];
        check.accept(waitForValue(want.toString(), mixed), "200 characters typed fast, letters and emoji mixed, arrive in order (" + (want.toString().equals(mixed[0]) ? "all" : mixed[0]) + ")");

        // drag to select text in the paragraph at page y ~ 215
        double[] a = pageToWindow(22, 222), b = pageToWindow(300, 222);
        ctx.getInput().setCursorPos(a[0], a[1]);
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        for (int i = 1; i <= 6; i++) { ctx.getInput().setCursorPos(a[0] + (b[0] - a[0]) * i / 6, a[1]); ctx.waitTick(); }
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        String sel = eval("getSelection().toString()");
        check.accept(sel != null && sel.contains("Select"), "mouse drag selects page text (" + sel + ")");

        // wheel
        double[] mid = pageToWindow(180, 400);
        ctx.getInput().setCursorPos(mid[0], mid[1]);
        ctx.getInput().scroll(-5);
        ctx.waitTicks(10);
        String sy = eval("scrollY");
        check.accept(sy != null && !sy.equals("{\"ok\":0}"), "mouse wheel scrolls the page (scrollY " + sy + ")");
        ctx.takeScreenshot("browser-03-scrolled");

        // HTML5 video: record a canvas into WebM in the page, then play it in a <video>
        String video = eval("""
                new Promise(async res => { const c=document.createElement('canvas');c.width=160;c.height=90;const g=c.getContext('2d');
                  const rec=new MediaRecorder(c.captureStream(30),{mimeType:'video/webm;codecs=vp9'});const parts=[];rec.ondataavailable=e=>parts.push(e.data);
                  let f=0;const iv=setInterval(()=>{g.fillStyle='hsl('+(f++*20)+',80%,50%)';g.fillRect(0,0,160,90)},33);rec.start();
                  await new Promise(r=>setTimeout(r,1200));rec.stop();await new Promise(r=>rec.onstop=r);clearInterval(iv);
                  const v=document.createElement('video');v.muted=true;v.src=URL.createObjectURL(new Blob(parts,{type:'video/webm'}));document.body.prepend(v);
                  await v.play();await new Promise(r=>setTimeout(r,600));res({time:v.currentTime,w:v.videoWidth,
                  h264:MediaSource.isTypeSupported('video/mp4; codecs="avc1.42E01E"'),aac:MediaSource.isTypeSupported('audio/mp4; codecs="mp4a.40.2"'),
                  vp9:MediaSource.isTypeSupported('video/webm; codecs="vp9"'),av1:MediaSource.isTypeSupported('video/mp4; codecs="av01.0.05M.08"'),
                  opus:MediaSource.isTypeSupported('audio/webm; codecs="opus"')}) })""");
        log.accept("HTML5 video + codec support: " + video);
        check.accept(video != null && video.contains("\"w\":160") && !video.contains("\"time\":0,"), "HTML5 video (VP9 WebM) decodes and plays");

        // permissions: no handler in JCEF 152, so Chromium denies them
        String perms = eval("""
                Promise.all([new Promise(r=>navigator.geolocation.getCurrentPosition(()=>r('granted'),e=>r('denied:'+e.code))),
                  navigator.mediaDevices.getUserMedia({audio:true}).then(()=>'granted',e=>'denied:'+e.name),
                  Notification.requestPermission()].map(p=>Promise.race([p,new Promise(r=>setTimeout(()=>r('no answer'),3000))])))""");
        log.accept("permission requests (geolocation, microphone, notifications): " + perms);
        check.accept(perms != null && !perms.contains("granted\""), "camera/mic/location/notification requests are denied by default");

        // file:// and other schemes are refused by the helper
        String fileNav = eval("location.href='file:///C:/Windows/win.ini', new Promise(r=>setTimeout(()=>r(location.href),800))");
        check.accept(fileNav != null && fileNav.contains("127.0.0.1"), "file:// navigation blocked (" + fileNav + ")");

        // download with confirmation into craftphone/downloads
        Path downloads = ctx.computeOnClient(c -> BrowserEngine.downloadsDir());
        // Chromium already turns the hostile "../craftphone-test.txt" into "_craftphone-test.txt"; CraftPhone keeps it inside downloads.
        Path saved = downloads.resolve("_craftphone-test.txt");
        if (Files.isDirectory(downloads)) try (var old = Files.list(downloads)) { for (Path f : old.toList()) Files.deleteIfExists(f); }
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/file"));
        check.accept(waitFor(() -> dev.craftphone.ui.Ui.lastButton("Download") != null, 200), "download asks for confirmation");
        ctx.takeScreenshot("browser-04-download-ask");
        check.accept(TwoClients.click(ctx, "Download"), "clicked Download");
        check.accept(waitFor(() -> Files.exists(saved), 300), "download saved under craftphone/downloads with a safe name");
        check.accept(waitFor(() -> {
            try { return Files.size(saved) == 25 * 4000; } catch (Exception e) { return false; }
        }, 200), "downloaded file complete (100000 bytes)");

        check.accept(waitFor(() -> { String z = WinSecurity.zoneIdentifier(saved); return z != null && z.contains("ZoneId=3"); }, 100),
                "downloaded file carries the Mark of the Web (" + String.valueOf(WinSecurity.zoneIdentifier(saved)).replace("\r\n", " ") + ")");
        downloadIntoMods();
        signInHint();

        // HTTPS + a real site
        ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://example.com/"));
        loaded("Example Domain", 600, "https://example.com loads over HTTPS");
        ctx.waitTicks(10);
        ctx.takeScreenshot("browser-05-example-com");
        String tls = eval("location.protocol + ' ' + (window.isSecureContext)");
        check.accept(tls != null && tls.contains("https: true"), "page is a secure context (" + tls + ")");

        // private tab: separate cookie jar, no history
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/"));
        loaded("start", 400, "back on the local page");
        eval("document.cookie='craft=normal; max-age=600'");
        ctx.runOnClient(c -> engine().openTab(BASE + "/?private", true));
        loaded("start", 400, "private tab loaded");
        String privCookie = eval("document.cookie");
        check.accept(privCookie != null && !privCookie.contains("craft=normal"), "private tab does not see normal cookies (" + privCookie + ")");
        check.accept(ctx.computeOnClient(c -> BrowserApp.store().get().history.stream().noneMatch(l -> l.url.endsWith("?private"))), "private tab adds no history");
        check.accept(ctx.computeOnClient(c -> BrowserApp.store().get().history.stream().anyMatch(l -> l.url.contains("example.com"))), "normal browsing is in history");
        ctx.takeScreenshot("browser-06-private-tab");
        ctx.runOnClient(c -> engine().closeTab(engine().visible()));

        // a real media site, mobile layout
        ctx.runOnClient(c -> PhoneOS.get().open("youtube"));
        ctx.waitTicks(3);
        check.accept(TwoClients.click(ctx, "Home"), "YouTube launcher's Home shortcut clicked");
        ctx.waitTicks(5);
        check.accept(ctx.computeOnClient(c -> "browser".equals(PhoneOS.get().currentId()) && engine().visible() != null
                && engine().visible().url.contains("youtube.com")), "YouTube launcher opens inside the phone");
        waitFor(() -> engine().visible() != null && !engine().visible().loading && engine().visible().title.contains("YouTube"), 900);
        ctx.waitTicks(60);
        log.accept("YouTube: " + title() + " at " + ctx.computeOnClient(c -> engine().visible().url));
        ctx.takeScreenshot("browser-07-youtube");
        // a real video on the mobile site (the first YouTube upload, 19 s); YouTube decides formats, so this is logged, not asserted
        ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/watch?v=jNQXAC9IVRw"));
        waitFor(() -> engine().visible() != null && !engine().visible().loading, 600);
        ctx.waitTicks(200);
        String yt = eval("""
                (async()=>{const v=document.querySelector('video');if(!v)return 'no <video> element';
                  if(v.paused){v.muted=true;try{await v.play()}catch(e){return 'play() refused: '+e.name}}
                  await new Promise(r=>setTimeout(r,3000));
                  return {time:v.currentTime,paused:v.paused,w:v.videoWidth,h:v.videoHeight,muted:v.muted,
                    q:(v.getVideoPlaybackQuality&&v.getVideoPlaybackQuality().totalVideoFrames)}})()""");
        log.accept("YouTube video element: " + yt);
        ctx.takeScreenshot("browser-07b-youtube-video");

        // FPS with a page open vs the home screen
        ctx.waitTicks(60);
        int fpsPage = ctx.computeOnClient(c -> c.getCurrentFps());
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        ctx.waitTicks(80);
        int fpsHome = ctx.computeOnClient(c -> c.getCurrentFps());
        log.accept("FPS with YouTube open in the phone: " + fpsPage + "; phone home screen (tabs still alive): " + fpsHome);
        ctx.runOnClient(c -> PhoneOS.get().open("browser"));
        ctx.waitTicks(5);

        // full screen
        check.accept(TwoClients.click(ctx, "\u2922"), "full-screen button clicked");
        ctx.waitTicks(40);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof BrowserFullScreen), "full screen opens");
        ctx.takeScreenshot("browser-08-full-screen");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(5);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), "Esc returns from full screen to the phone");

        // kill a renderer: the page shows a reload state, Minecraft and the helper live on
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/"));
        loaded("start", 400, "local page before renderer kill");
        Set<Long> helperPids = ctx.computeOnClient(c -> engine().helperProcesses().stream().map(ProcessHandle::pid).collect(Collectors.toSet()));
        Set<Long> renderers = new java.util.HashSet<>(rendererPids());
        log.accept("helper children " + helperPids + ", renderer processes on the system " + renderers);
        renderers.retainAll(helperPids);
        check.accept(!renderers.isEmpty(), "found renderer processes " + renderers);
        renderers.forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly));
        check.accept(waitFor(() -> engine().visible().crashed != null, 200), "killed renderer reported (" + ctx.computeOnClient(c -> engine().visible().crashed) + ")");
        ctx.waitTicks(5);
        ctx.takeScreenshot("browser-09-renderer-killed");
        check.accept(ctx.computeOnClient(c -> engine().ready()), "helper still running after the renderer died");
        check.accept(TwoClients.click(ctx, "Reload"), "Reload clicked");
        loaded("start", 400, "page reloads in a new renderer");

        // kill the whole helper: Minecraft survives, the app offers a restart
        long host = ctx.computeOnClient(c -> engine().hostPid());
        ProcessHandle.of(host).ifPresent(ProcessHandle::destroyForcibly);
        check.accept(waitFor(() -> engine().state() == BrowserEngine.State.CRASHED, 200), "helper death detected: " + ctx.computeOnClient(c -> engine().error()));
        ctx.waitTicks(10);
        ctx.takeScreenshot("browser-10-helper-killed");
        List<Long> leftover = new ArrayList<>();
        for (int i = 0; i < 30; i++) { // Chromium's children notice the dead browser process within a few seconds
            ctx.waitTicks(10);
            leftover = jcefHelpers();
            leftover.removeAll(before);
            if (leftover.isEmpty()) break;
        }
        check.accept(leftover.isEmpty(), "no Chromium processes left after the helper died (" + leftover + ")");
        check.accept(TwoClients.click(ctx, "Restart"), "Restart clicked");
        check.accept(waitFor(() -> engine().ready(), 600), "helper restarted");
        loaded("start", 600, "tab restored after the restart");

        // closing the app frees tabs; stopping frees every process
        int during = jcefHelpers().size() - before.size();
        ctx.runOnClient(c -> PhoneOS.get().closeApp("browser"));
        ctx.waitTicks(20);
        check.accept(ctx.computeOnClient(c -> engine().tabs().isEmpty()), "closing the Browser app closes its tabs");
        ctx.runOnClient(c -> engine().stop());
        ctx.waitTicks(60);
        List<Long> after = jcefHelpers();
        after.removeAll(before);
        log.accept("Chromium processes: before " + before.size() + ", while browsing +" + during + ", after stop +" + after.size());
        check.accept(after.isEmpty() && !ProcessHandle.of(host).map(ProcessHandle::isAlive).orElse(false), "no Chromium or helper process leaks after close");

        worldExit(before);
        protectionFailure();
        startFailure();
    }

    /** A changed Chromium package is refused before unpacking and deleted. */
    private void tamperedDownload() throws Exception {
        Path dir = Files.createTempDirectory("cp-tamper").resolve("jcef");
        Path partial = dir.resolveSibling("jcef.download.jar");
        ctx.runOnClient(c -> { BrowserEngine.overrideInstallDir(dir); BrowserEngine.overrideDownloadUrl(BASE + "/tampered.jar"); });
        openBrowser(BASE + "/");
        check.accept(waitFor(() -> engine().state() == BrowserEngine.State.FAILED, 400), "tampered Chromium package rejected: " + ctx.computeOnClient(c -> engine().error()));
        check.accept(ctx.computeOnClient(c -> engine().error()).contains("SHA-256"), "the error names the SHA-256 check");
        check.accept(waitFor(() -> dev.craftphone.ui.Ui.lastButton("System browser") != null, 40), "and the system browser is offered");
        check.accept(!Files.exists(partial) && !Files.exists(dir.resolve("install.lock")), "the tampered file was deleted and nothing was unpacked");
        ctx.waitTicks(3);
        ctx.takeScreenshot("browser-00-tampered-package");
        ctx.runOnClient(c -> { BrowserEngine.overrideInstallDir(null); BrowserEngine.overrideDownloadUrl(null); engine().stop(); PhoneOS.get().closeApp("browser"); });
        Files.deleteIfExists(dir.getParent());
    }

    /** The first-use screen says what is downloaded and which protection is on. */
    private void consentScreen() {
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); BrowserApp.store().get().embedded = false; PhoneOS.get().open("browser"); });
        ctx.waitTicks(3);
        check.accept(TwoClients.click(ctx, "Browse inside the phone"), "fallback browser offers the in-phone browser");
        ctx.waitTicks(3);
        ctx.takeScreenshot("browser-00b-first-use-safety-notice");
        check.accept(ctx.computeOnClient(c -> dev.craftphone.ui.Ui.lastButton("Not now") != null
                && (dev.craftphone.ui.Ui.lastButton("Enable") != null || dev.craftphone.ui.Ui.lastButton("Download and enable") != null)),
                "first-use screen asks before downloading, buttons in view");
        String shown = ctx.computeOnClient(c -> dev.craftphone.apps.BrowserApp.protectionTextForTests());
        check.accept(shown.contains("Low integrity") && shown.contains("system browser"), "first-use screen states the active protection: " + shown);
        ctx.runOnClient(c -> PhoneOS.get().closeApp("browser"));
    }

    /** Helper and every Chromium process at Low integrity, read from outside; writes outside the browser's folders refused. */
    private void lowIntegrity() {
        long host = ctx.computeOnClient(c -> engine().hostPid());
        String hostLevel = WinSecurity.integrityOf(host);
        log.accept("integrity: Minecraft " + WinSecurity.integrityOf(ProcessHandle.current().pid()) + ", helper " + hostLevel);
        check.accept(WinSecurity.LOW.equals(hostLevel), "helper JVM runs at Low integrity (" + hostLevel + ")");
        List<Long> kids = ctx.computeOnClient(c -> engine().helperProcesses().stream().map(ProcessHandle::pid).toList());
        Map<Long, String> lines = commandLines();
        boolean allLow = true;
        for (long pid : kids) {
            String level = WinSecurity.integrityOf(pid), line = lines.getOrDefault(pid, "?");
            String type = line.contains("--type=") ? line.replaceAll(".*--type=(\\S+).*", "$1")
                    : ProcessHandle.of(pid).flatMap(h -> h.info().command()).map(cmd -> Path.of(cmd).getFileName().toString()).orElse("?");
            log.accept("  pid " + pid + " " + type + " integrity " + level);
            allLow &= WinSecurity.LOW.equals(level);
        }
        check.accept(allLow && !kids.isEmpty(), "every Chromium process (" + kids.size() + ") runs at Low integrity");
        for (String t : new String[]{"renderer", "gpu-process", "utility"}) // the switches each process type really got, for the report
            lines.values().stream().filter(l -> l.contains("--type=" + t)).findFirst().ifPresent(l -> log.accept("switches " + t + ": " + l));
        Path game = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
        record Target(String name, Path dir, String expect) {}
        for (Target tg : new Target[]{new Target("home folder", Path.of(System.getProperty("user.home")), "denied"),
                new Target("game folder", game, "denied"), new Target("mods folder", game.resolve("mods"), "denied"),
                new Target("downloads folder", ctx.computeOnClient(c -> BrowserEngine.downloadsDir()), "written"),
                new Target("browser work folder", ctx.computeOnClient(c -> BrowserEngine.workDir()), "written")}) {
            AtomicReference<String> r = new AtomicReference<>();
            ctx.runOnClient(c -> engine().probeWrite(tg.dir(), r::set));
            waitFor(() -> r.get() != null, 100);
            check.accept(tg.expect().equals(r.get()), "helper writing into the " + tg.name() + ": " + r.get());
        }
        String gl = eval("(()=>{const g=document.createElement('canvas').getContext('webgl');if(!g)return 'no WebGL';"
                + "const d=g.getExtension('WEBGL_debug_renderer_info');return d?g.getParameter(d.UNMASKED_RENDERER_WEBGL):g.getParameter(g.RENDERER)})()");
        log.accept("WebGL renderer at Low integrity: " + gl);
        check.accept(gl != null && !gl.contains("no WebGL"), "GPU/WebGL works at Low integrity");
        String line = ctx.computeOnClient(c -> ((BrowserApp) PhoneOS.get().currentApp()).web().protectionLine());
        check.accept(line.equals("Protection: Low integrity (checked)"), "browser menu shows the checked protection: " + line);
    }

    private static Map<Long, String> commandLines() {
        try {
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'jcef_helper.exe' } | ForEach-Object { [string]$_.ProcessId + ' ' + $_.CommandLine }")
                    .redirectErrorStream(true);
            pb.environment().remove("PSModulePath");
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            Map<Long, String> m = new java.util.HashMap<>();
            for (String l : out.lines().map(String::strip).toList()) {
                int sp = l.indexOf(' ');
                if (sp > 0 && l.substring(0, sp).matches("\\d+")) m.put(Long.parseLong(l.substring(0, sp)), l.substring(sp + 1));
            }
            return m;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** A download aimed at the mods folder is refused by the helper (and the Low process couldn't write there anyway). */
    private void downloadIntoMods() throws Exception {
        Path mods = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mods");
        Files.createDirectories(mods);
        Files.deleteIfExists(mods.resolve("evil.jar"));
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/file2"));
        check.accept(waitFor(() -> ((BrowserApp) PhoneOS.get().currentApp()).web().pendingDownloadId() >= 0, 200), "second download asks for confirmation");
        int id = ctx.computeOnClient(c -> ((BrowserApp) PhoneOS.get().currentApp()).web().pendingDownloadId());
        ctx.runOnClient(c -> engine().answerDownload(id, mods.resolve("evil.jar"))); // bypasses the app's own check on purpose
        ctx.waitTicks(60);
        check.accept(!Files.exists(mods.resolve("evil.jar")), "a download aimed at the mods folder is refused");
        check.accept(TwoClients.click(ctx, "Cancel"), "download card dismissed");
    }

    private boolean waitForValue(String want, String[] got) {
        for (int i = 0; i < 20; i++) {
            got[0] = com.google.gson.JsonParser.parseString(eval("document.getElementById('inp').value")).getAsJsonObject().get("ok").getAsString();
            if (want.equals(got[0])) return true;
            ctx.waitTicks(5);
        }
        return false;
    }

    /** Sign-in pages keep an "Open in system browser" button in view. */
    private void signInHint() {
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/login"));
        loaded("Sign in", 300, "sign-in test page loaded");
        check.accept(waitFor(() -> dev.craftphone.ui.Ui.lastButton("System browser") != null, 100), "sign-in page shows the system-browser button");
        ctx.takeScreenshot("browser-04b-sign-in-hint");
    }

    /** Low integrity can't be applied: the player is asked, and only an explicit choice runs unprotected. */
    private void protectionFailure() {
        ctx.runOnClient(c -> { engine().stop(); BrowserEngine.simulateProtectionFailure = true; });
        openBrowser(BASE + "/");
        check.accept(waitFor(() -> engine().protectionFailed(), 300), "a protection failure stops the start (" + ctx.computeOnClient(c -> engine().error()) + ")");
        ctx.waitTicks(3);
        ctx.takeScreenshot("browser-13-protection-failed");
        check.accept(TwoClients.click(ctx, "Run unprotected"), "player chose to continue without protection");
        check.accept(waitFor(() -> engine().ready(), 600), "browser runs after the explicit choice");
        check.accept(WinSecurity.MEDIUM.equals(WinSecurity.integrityOf(ctx.computeOnClient(c -> engine().hostPid()))),
                "and then really runs at Medium (normal) integrity: " + ctx.computeOnClient(c -> engine().protection()));
        String off = ctx.computeOnClient(c -> ((BrowserApp) PhoneOS.get().currentApp()).web().protectionLine());
        check.accept(off.equals("Protection: OFF (your choice)"), "browser menu says protection is off: " + off);
        ctx.runOnClient(c -> { BrowserEngine.simulateProtectionFailure = false; engine().resetProtectionChoice(); engine().stop(); });
    }

    private void worldExit(List<Long> before) {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            openBrowser(BASE + "/");
            check.accept(waitFor(() -> engine().ready(), 600), "helper starts in a world");
            waitFor(() -> engine().visible() != null && "start".equals(engine().visible().title), 400);
            ctx.waitTicks(20);
            ctx.takeScreenshot("browser-11-in-world");
            ctx.setScreen(() -> null);
        }
        ctx.waitTicks(40);
        check.accept(waitFor(() -> engine().state() == BrowserEngine.State.OFF, 100), "leaving the world stops the browser helper ("
                + ctx.computeOnClient(c -> engine().state() + ", screen " + (c.currentScreen == null ? null : c.currentScreen.getClass().getSimpleName())) + ")");
        List<Long> after = jcefHelpers();
        after.removeAll(before);
        check.accept(after.isEmpty(), "no Chromium processes after world exit (" + after + ")");
    }

    private void startFailure() throws Exception {
        // Missing natives: an install that claims to be complete (same marker files) but has no Chromium libraries.
        Path broken = Files.createTempDirectory("cp-broken-jcef");
        Path real = ctx.computeOnClient(c -> BrowserEngine.installDir());
        for (String f : new String[]{"install.lock", "build_meta.json", "craftphone-verified.txt"}) Files.copy(real.resolve(f), broken.resolve(f));
        ctx.runOnClient(c -> { engine().stop(); BrowserEngine.overrideInstallDir(broken); });
        openBrowser(BASE + "/");
        check.accept(waitFor(() -> engine().state() == BrowserEngine.State.FAILED, 600), "broken Chromium install fails cleanly: " + ctx.computeOnClient(c -> engine().error()));
        ctx.waitTicks(5);
        ctx.takeScreenshot("browser-12-start-failure");
        check.accept(ctx.computeOnClient(c -> dev.craftphone.ui.Ui.lastButton("System browser") != null), "failure screen offers the system browser");
        check.accept(ctx.computeOnClient(c -> !BrowserApp.embeddedEnabled()), "other apps fall back to the system browser while Chromium can't start");
        ctx.runOnClient(c -> { BrowserEngine.overrideInstallDir(null); engine().stop(); PhoneOS.get().closeApp("browser"); BrowserApp.store().get().embedded = false; });
        try (var files = Files.list(broken)) { for (Path f : files.toList()) Files.deleteIfExists(f); }
        Files.deleteIfExists(broken);
    }
}
