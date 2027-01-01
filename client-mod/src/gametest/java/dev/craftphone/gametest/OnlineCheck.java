package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.craftphone.apps.BrowserApp;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.WebTab;
import dev.craftphone.browser.WinSecurity;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreenPolicy;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Ui;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import org.lwjgl.glfw.GLFW;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Online apps inside the phone with the computer's own Edge or Chrome, in the real game: a local page touched, typed
 * into, swiped, downloaded from and crashed; then the real sites (YouTube, TikTok, Twitch, Discord, Google). What the
 * sites themselves decide (a puzzle, a sign-in page) is logged, not asserted. Nothing is signed in to.
 */
final class OnlineCheck {
    private static final String BASE = "http://127.0.0.1:18107", UNTRUSTED = "S-1-16-0";
    private static final int TICKS = 20;
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final BrowserCheck b;

    OnlineCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
        b = new BrowserCheck(ctx, check, log);
    }

    private BrowserEngine engine() { return BrowserEngine.get(); }
    private boolean shown(String button) { return ctx.computeOnClient(c -> Ui.lastButton(button) != null); }
    private String notice() { return ctx.computeOnClient(c -> ((BrowserApp) PhoneOS.get().currentApp()).web().noticeText()); }

    void run() {
        if (!ctx.computeOnClient(c -> engine().hasPcBrowser())) { log.accept("SKIP online checks: this computer has no Edge or Chrome"); return; }
        int[] size = ctx.computeOnClient(c -> new int[]{c.getWindow().getWidth(), c.getWindow().getHeight()});
        String clipboard = ctx.computeOnClient(c -> c.keyboard.getClipboard()); // the player's; games on one PC share it, so run only one at a time
        try {
            b.startServer();
            b.server.createContext("/links", x -> {
                byte[] d = ("<!doctype html><meta name=viewport content='width=device-width'><title>links</title><style>*{position:absolute;margin:0}button{left:20px;width:200px;height:50px}</style>"
                        + "<button style='top:20px' onclick=\"window.open('/?popup')\">window</button><button style='top:90px' onclick=\"location.href='discord://-/channels/@me'\">app</button>"
                        + "<button style='top:160px' onclick=\"document.body.requestFullscreen()\">full</button>").getBytes(StandardCharsets.UTF_8);
                x.getResponseHeaders().add("Content-Type", "text/html");
                x.sendResponseHeaders(200, d.length);
                x.getResponseBody().write(d);
                x.close();
            });
            if ("online-watch".equals(System.getProperty("craftphone.gametestOnly"))) { watching(); return; }
            if (System.getProperty("craftphone.gametestOnly", "").startsWith("online-video")) { videoSpeed(); return; }
            if (!"online-sites".equals(System.getProperty("craftphone.gametestOnly"))) {
                localPage();
                endings();
            }
            if (!"online-local".equals(System.getProperty("craftphone.gametestOnly"))) realSites();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (b.server != null) b.server.stop(0);
            ctx.runOnClient(c -> c.keyboard.setClipboard(clipboard == null ? "" : clipboard));
            ctx.runOnClient(c -> { PhoneOS.get().closeApp("browser"); engine().stop(); });
            ctx.getInput().resizeWindow(size[0], size[1]);
            ctx.setScreen(() -> null); // client game tests must end on the title screen
        }
    }

    // ---- a page of our own ----
    private void localPage() throws Exception {
        ctx.runOnClient(c -> { BrowserApp.store().get().embedded = false; engine().closeAll(); }); // nothing was agreed to, nothing is downloaded
        long t0 = System.currentTimeMillis();
        if (!ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen)) ctx.setScreen(PhoneScreen::new);
        ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); PhoneOS.get().open("browser", BASE + "/"); });
        check.accept(b.waitFor(() -> engine().ready(), 400), "the computer's own browser starts without a question or download (" + engine().version() + ")");
        b.loaded("start", 300, "local test page loaded in the phone after " + (System.currentTimeMillis() - t0) + " ms");
        check.accept(b.waitFor(() -> ((BrowserApp) PhoneOS.get().currentApp()).web().page().drawn(), 20), "and its picture is on the phone");
        List<Long> pids = processes();
        check.accept(pids.size() >= 3 && !pages().isEmpty(),
                "it runs in separate processes (" + pids.size() + "), pages in the browser's own sandbox");
        ctx.waitTicks(10);
        ctx.takeScreenshot("online-01-local-page");

        b.clickPage(120, 60);
        check.accept(b.waitFor(() -> "clicked".equals(engine().visible().title), 60), "a tap runs page JavaScript (" + b.title() + ")");
        String played = b.eval("(()=>{const a=new AudioContext(),o=a.createOscillator(),g=a.createGain();g.gain.value=0.03;o.frequency.value=" + GameSoundCheck.TONE + ";o.connect(g).connect(a.destination);o.start();o.stop(a.currentTime+4);return a.state})()");
        if (WinSecurity.windows()) GameSoundCheck.webSound(ctx, engine().hostPid(), played, check, log);

        b.clickPage(150, 150);
        String text = "Hello Мир ñ 日本 ";
        ctx.getInput().typeChars(text);
        ctx.getInput().typeChar(0x1F389);
        String[] got = new String[1];
        check.accept(b.waitForValue(text + "\uD83C\uDF89", got), "typed letters, other alphabets and emoji arrive (" + got[0] + ")");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_BACKSPACE);
        check.accept(b.waitForValue(text, got), "one Backspace deletes the whole emoji (" + got[0] + ")");
        key(GLFW.GLFW_KEY_A);
        key(GLFW.GLFW_KEY_C);
        check.accept(b.waitFor(() -> text.strip().equals(net.minecraft.client.MinecraftClient.getInstance().keyboard.getClipboard().strip()), 40), "Ctrl+A and Ctrl+C copy out of the page");
        ctx.runOnClient(c -> c.keyboard.setClipboard("pasted 日本"));
        key(GLFW.GLFW_KEY_A);
        key(GLFW.GLFW_KEY_V);
        check.accept(b.waitForValue("pasted 日本", got), "Ctrl+V pastes into the page (" + got[0] + ")");

        double[] from = b.pageToWindow(180, 480), to = b.pageToWindow(180, 120);
        ctx.getInput().setCursorPos(from[0], from[1]);
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        for (int i = 1; i <= 6; i++) { ctx.getInput().setCursorPos(from[0], from[1] + (to[1] - from[1]) * i / 6); ctx.waitTick(); }
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(10);
        String y = b.eval("scrollY");
        check.accept(number(y) > 100, "a swipe scrolls like on a phone (" + y + ")");
        b.eval("scrollTo(0,0)");
        ctx.getInput().scroll(-5);
        ctx.waitTicks(10);
        check.accept(number(b.eval("scrollY")) > 100, "the mouse wheel scrolls");

        String px = b.eval("innerWidth*devicePixelRatio");
        int want = LiveScreenPolicy.W * LiveScreenPolicy.visibleScale(monitorHeight());
        check.accept(Math.abs(number(px) - want) < 1, "the page has one picture pixel per phone pixel (" + px + " of " + want + ")");

        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/links"));
        b.loaded("links", 200, "page with links");
        b.clickPage(100, 110);
        check.accept(b.waitFor(() -> String.valueOf(((BrowserApp) PhoneOS.get().currentApp()).web().noticeText()).contains("another program"), 60), "a link to the Discord program is blocked, nothing starts outside (" + notice() + ")");
        check.accept(b.eval("location.href").contains("/links"), "and the page stays");
        ctx.waitTicks(TICKS);
        b.clickPage(100, 180);
        check.accept(b.waitFor(() -> PhoneDisplay.live().sideways(), 60), "a page's full screen turns the phone onto its side");
        ctx.waitTicks(30);
        log.accept("full screen: picture " + b.eval("innerWidth*devicePixelRatio+'x'+innerHeight*devicePixelRatio") + " in a window of " + ctx.computeOnClient(c -> c.getWindow().getFramebufferWidth()));
        check.accept(b.eval("innerWidth>innerHeight&&!!document.fullscreenElement").contains("true"), "and the page is laid out for the wide screen");
        shot("online-01b-full-screen");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(10);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen && !PhoneDisplay.live().sideways()) && b.eval("!!document.fullscreenElement").contains("false"), "Esc ends it, in the page too");
        ctx.waitTicks(20);
        b.clickPage(100, 40);
        check.accept(b.waitFor(() -> engine().tabs().size() == 2 && engine().visible().url.endsWith("?popup"), 100), "a new window becomes a tab in the phone (" + ctx.computeOnClient(c -> engine().tabs().stream().map(t -> t.url + " '" + t.title + "' " + t.error + t.crashed).toList()) + ", notice " + notice() + ")");
        ctx.runOnClient(c -> engine().closeTab(engine().visible()));

        String perms = b.eval("""
                Promise.all([new Promise(r=>navigator.geolocation.getCurrentPosition(()=>r('granted'),e=>r('denied:'+e.code))),
                  navigator.mediaDevices.getUserMedia({audio:true}).then(()=>'granted',e=>'denied:'+e.name),navigator.mediaDevices.getUserMedia({video:true}).then(()=>'granted',e=>'denied:'+e.name),
                  Notification.requestPermission()].map(p=>Promise.race([p,new Promise(r=>setTimeout(()=>r('no answer'),3000))])))""");
        check.accept(perms != null && !perms.contains("granted\"") && perms.contains("denied"), "microphone, camera, location and notifications are refused by default (" + perms + ")");
        downloads();
        privateTab();
    }

    private void downloads() throws Exception {
        Path dir = ctx.computeOnClient(c -> BrowserEngine.downloadsDir()), saved = dir.resolve("_craftphone-test.txt");
        Files.deleteIfExists(saved);
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/file"));
        check.accept(b.waitFor(() -> Ui.lastButton("Save") != null, 200), "a download asks first");
        check.accept(!Files.exists(saved), "and nothing is in the downloads folder before the answer");
        ctx.takeScreenshot("online-02-download");
        check.accept(TwoClients.click(ctx, "Save"), "clicked Save");
        check.accept(b.waitFor(() -> { try { return Files.readString(saved).equals(BrowserCheck.DOWNLOAD); } catch (java.io.IOException e) { return false; } }, 100), "the file is complete");
        if (WinSecurity.windows()) check.accept(b.waitFor(() -> String.valueOf(WinSecurity.zoneIdentifier(saved)).contains("ZoneId=3"), 60), "and marked as coming from the web");
        Path mods = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mods");
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/file2"));
        check.accept(b.waitFor(() -> ((BrowserApp) PhoneOS.get().currentApp()).web().pendingDownloadId() >= 0, 200), "second download asks");
        int id = ctx.computeOnClient(c -> ((BrowserApp) PhoneOS.get().currentApp()).web().pendingDownloadId());
        ctx.runOnClient(c -> engine().answerDownload(id, mods.resolve("evil.jar"))); // bypasses the app's own check on purpose
        ctx.waitTicks(20);
        check.accept(!Files.exists(mods.resolve("evil.jar")), "a download aimed at the mods folder is refused");
        if (shown("Cancel")) TwoClients.click(ctx, "Cancel");
    }

    private void privateTab() {
        ctx.runOnClient(c -> engine().navigate(engine().visible(), BASE + "/"));
        b.loaded("start", 200, "back on the local page");
        b.eval("document.cookie='craft=normal; max-age=600'");
        ctx.runOnClient(c -> engine().openTab(BASE + "/?private", true));
        b.loaded("start", 200, "private tab loaded");
        String cookie = b.eval("document.cookie");
        check.accept(cookie != null && !cookie.contains("craft=normal"), "a private tab sees no normal cookies (" + cookie + ")");
        check.accept(ctx.computeOnClient(c -> BrowserApp.store().get().history.stream().noneMatch(l -> l.url.endsWith("?private"))), "and leaves no history");
        ctx.runOnClient(c -> engine().closeTab(engine().visible()));
    }

    /** A crashed page, a crashed browser, closing. */
    private void endings() {
        pages().forEach(p -> ProcessHandle.of(p).ifPresent(ProcessHandle::destroyForcibly));
        check.accept(b.waitFor(() -> engine().visible().crashed != null, 200), "a crashed page is reported (" + ctx.computeOnClient(c -> engine().visible().crashed) + ")");
        check.accept(ctx.computeOnClient(c -> engine().ready()) && b.waitFor(() -> Ui.lastButton("Reload") != null, 20) && TwoClients.click(ctx, "Reload"), "the browser itself goes on; Reload clicked");
        b.loaded("start", 300, "the page is back");
        List<Long> all = processes();
        ProcessHandle.of(ctx.computeOnClient(c -> engine().hostPid())).ifPresent(ProcessHandle::destroyForcibly);
        check.accept(b.waitFor(() -> engine().state() == BrowserEngine.State.CRASHED, 200), "a crashed browser is reported: " + ctx.computeOnClient(c -> engine().error()));
        check.accept(b.waitFor(() -> Ui.lastButton("Restart") != null, 20) && TwoClients.click(ctx, "Restart"), "Restart clicked");
        b.waitFor(() -> engine().ready(), 400);
        b.loaded("start", 400, "the tab is back after the restart");
        check.accept(b.waitFor(() -> all.stream().noneMatch(OnlineCheck::alive), 100), "nothing is left of the crashed browser");
        List<Long> second = processes();
        ctx.runOnClient(c -> { PhoneOS.get().closeApp("browser"); engine().stop(); });
        check.accept(b.waitFor(() -> second.stream().noneMatch(OnlineCheck::alive), 200), "stopping ends all " + second.size() + " processes");
        for (int i = 0; i < 3; i++) { // at different moments of the start
            int ticks = 1 + 4 * i;
            ctx.runOnClient(c -> engine().start());
            ctx.waitTicks(ticks);
            ctx.runOnClient(c -> engine().stop());
        }
        ctx.runOnClient(c -> engine().start());
        check.accept(b.waitFor(() -> engine().ready() || engine().state() == BrowserEngine.State.FAILED, 400) && engine().ready(),
                "a browser that was stopped while it started doesn't block the next one (" + engine().error() + ")");
        List<Long> third = processes();
        ctx.runOnClient(c -> engine().stop());
        check.accept(b.waitFor(() -> third.stream().noneMatch(OnlineCheck::alive), 200), "and nothing is left of any of them");
    }

    // ---- the real sites, on the 3D phone in a world ----
    private void realSites() {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            int h = Math.min(2160, monitorHeight());
            ctx.getInput().resizeWindow(h * 16 / 9, h);
            ctx.waitTicks(20);
            ctx.setScreen(PhoneScreen::new);
            ctx.waitTicks(30);
            ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); });
            if (open("youtube", "youtube.com")) {
                shot("online-10-youtube-home");
                ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/watch?v=aqz-KE-bpKQ")); // Big Buck Bunny, 4K, free licence
                video("YouTube video");
                shot("online-11-youtube-video");
                closeAdvert();
                long t0 = System.currentTimeMillis();
                check.accept(reaches(1080), "YouTube's picture is 1080p in the phone (after " + (System.currentTimeMillis() - t0) / 1000 + " more s)");
                fullScreen();
                ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/shorts"));
                video("YouTube Shorts");
                shot("online-15-shorts");
                feed("Shorts");
                shot("online-16-shorts-after-scrolling");
            }
            if (open("tiktok", "tiktok.com")) {
                video("TikTok");
                shot("online-20-tiktok");
                feed("TikTok");
                check.accept(TwoClients.click(ctx, PhoneScreen.TURN) && ctx.computeOnClient(c -> ((PhoneScreen) c.currentScreen).lookingAround()), "TikTok: the eye button lets the mouse turn the view");
                float yaw = ctx.computeOnClient(c -> c.player.getYaw());
                for (int i = 0; i < 10; i++) { ctx.getInput().moveCursor(20, 0); ctx.waitTick(); }
                check.accept(Math.abs(ctx.computeOnClient(c -> c.player.getYaw()) - yaw) > 5, "TikTok: and it does");
                ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
                ctx.waitTicks(3);
                shot("online-21-tiktok-after-scrolling");
            }
            if (open("twitch", "twitch.tv")) {
                shot("online-30-twitch-home");
                String live = string(b.eval("(async()=>{const r=/^\\/[a-z0-9_]{4,25}(\\/home)?$/;for(let i=0;i<20;i++){const a=[...document.querySelectorAll('a')].map(x=>x.getAttribute('href')||'').find(x=>r.test(x)&&!/activity|browse|profile|following|home|directory|login|signup|search|settings|downloads|turbo/.test(x));if(a)return a.replace('/home','');await new Promise(r=>setTimeout(r,400))}return ''})()"));
                log.accept("Twitch channel found on the page: " + live);
                if (live != null && live.startsWith("/")) {
                    ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.twitch.tv" + live));
                    video("Twitch");
                    shot("online-31-twitch-stream");
                }
            }
            if (open("discord", "discord.com")) shot("online-40-discord");
            if (open("google", "google.com")) shot("online-50-google");
            check.accept(ctx.computeOnClient(c -> engine().tabs().size() >= 4), "each online app has its own tab (" + ctx.computeOnClient(c -> engine().tabs().size()) + ")");
            ctx.setScreen(() -> null);
            ctx.waitTicks(20);
        }
        check.accept(b.waitFor(() -> engine().state() == BrowserEngine.State.OFF, 100), "leaving the world ends the browser");
    }

    /** What a real video costs the game: in the phone, and in full screen. */
    private void videoSpeed() {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            boolean uhd = "online-video-4k".equals(System.getProperty("craftphone.gametestOnly"));
            ctx.getInput().resizeWindow(uhd ? 3840 : 2560, uhd ? 2160 : 1440);
            ctx.waitTicks(60);
            log.accept("SPEED in a window of " + ctx.computeOnClient(c -> c.getWindow().getFramebufferWidth() + "x" + c.getWindow().getFramebufferHeight()));
            log.accept("SPEED without the phone: " + FrameTimes.measure(ctx, 60));
            ctx.setScreen(PhoneScreen::new);
            ctx.waitTicks(30);
            ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); });
            ctx.waitTicks(20);
            log.accept("SPEED with the phone open: " + FrameTimes.measure(ctx, 60));
            if (open("youtube", "youtube.com")) {
                ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/watch?v=aqz-KE-bpKQ")); // Big Buck Bunny, 4K, free licence
                video("YouTube video");
                closeAdvert();
                reaches(1080);
                log.accept("SPEED video in the phone: " + FrameTimes.measure(ctx, 100));
                fullScreen();
            }
            ctx.setScreen(() -> null);
            ctx.waitTicks(20);
        }
    }

    /** Walking and looking around while a video plays: in the page, in full screen, in Shorts. And typing into a page still types. */
    private void watching() {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            ctx.getInput().resizeWindow(1920, 1080);
            ctx.waitTicks(20);
            ctx.setScreen(PhoneScreen::new);
            ctx.waitTicks(30);
            ctx.runOnClient(c -> { if (PhoneOS.get().locked()) PhoneOS.get().unlock(""); PhoneOS.get().open("browser", BASE + "/"); });
            b.loaded("start", 400, "local page");
            ctx.waitTicks(20);
            b.clickPage(150, 150);
            check.accept(b.waitFor(() -> PhoneDisplay.live().typing(), 40), "a text field of the page takes the keyboard");
            double still = walked(GLFW.GLFW_KEY_W);
            ctx.getInput().typeChars("wasd");
            check.accept(still < 0.05 && b.waitFor(() -> "typed:wasd".equals(engine().visible().title), 60), String.format("letters are typed there and nobody walks (%.2f blocks, '%s')", still, b.title()));
            b.clickPage(120, 60);
            check.accept(b.waitFor(() -> !PhoneDisplay.live().typing(), 40), "a tap beside the text field ends the typing");
            check.accept(walked(GLFW.GLFW_KEY_W) > 2, "and the keys walk again, with the page still in use");
            if (open("youtube", "youtube.com")) {
                ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/watch?v=aqz-KE-bpKQ")); // Big Buck Bunny, free licence
                video("YouTube video");
                closeAdvert();
                watch("YouTube video", "watch-01-video", true);
                fullScreen(() -> watch("full screen video", "watch-02-full-screen", false));
                ctx.runOnClient(c -> engine().navigate(engine().visible(), "https://m.youtube.com/shorts"));
                video("YouTube Shorts");
                watch("Shorts", "watch-03-shorts", true);
            }
            ctx.setScreen(() -> null);
            ctx.waitTicks(20);
        }
    }

    private double walked(int key) {
        double[] from = ctx.computeOnClient(c -> new double[]{c.player.getX(), c.player.getZ()});
        ctx.getInput().holdKeyFor(key, 20);
        ctx.waitTicks(6);
        return ctx.computeOnClient(c -> Math.hypot(c.player.getX() - from[0], c.player.getZ() - from[1]));
    }

    private void watch(String what, String picture, boolean tap) {
        if (tap) { // the page has the keyboard then, but no text field
            b.clickPage(200, 300);
            ctx.waitTicks(10);
            b.eval("(()=>{window.cpV=[...document.querySelectorAll('video')].find(x=>x.videoWidth);return cpV.play().then(()=>1)})()");
            double far = walked(GLFW.GLFW_KEY_S);
            check.accept(far > 2, String.format("%s: walking after a tap on the page (%.1f blocks)", what, far));
            if (what.equals("Shorts")) check.accept(TwoClients.click(ctx, PhoneScreen.TURN), "Shorts: the eye button is under the video");
            else ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
            ctx.waitTicks(3);
        }
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen s && s.lookingAround()), what + (tap ? ": then the mouse turns the view" : ": the mouse turns the view at once"));
        double t0 = number(b.eval("cpV.currentTime"));
        float yaw = ctx.computeOnClient(c -> c.player.getYaw());
        double[] from = ctx.computeOnClient(c -> new double[]{c.player.getX(), c.player.getZ()});
        ctx.getInput().holdKey(GLFW.GLFW_KEY_W);
        for (int i = 0; i < 30; i++) {
            ctx.getInput().moveCursor(15, 0);
            ctx.waitTick();
            if (i == 15) ctx.takeScreenshot(picture + "-walking");
        }
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_W);
        ctx.waitTicks(10);
        float turned = ctx.computeOnClient(c -> c.player.getYaw()) - yaw;
        double far = ctx.computeOnClient(c -> Math.hypot(c.player.getX() - from[0], c.player.getZ() - from[1])), t1 = number(b.eval("cpV.currentTime"));
        check.accept(Math.abs(turned) > 10 && far > 1, String.format("%s: walked %.1f blocks and turned %.0f degrees", what, far, turned));
        check.accept(t1 > t0 + 0.5, String.format("%s: and it went on playing (%.1f to %.1f s)", what, t0, t1));
        ctx.takeScreenshot(picture);
        if (what.equals("Shorts")) {
            String first = shownVideo();
            ctx.getInput().scroll(-1);
            ctx.waitTicks(2 * TICKS);
            check.accept(!String.valueOf(first).equals(shownVideo()), "Shorts: the wheel shows the next video without the pointer");
        }
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        ctx.waitTicks(3);
        check.accept(ctx.computeOnClient(c -> !((PhoneScreen) c.currentScreen).lookingAround()), what + ": another right click brings the pointer back");
    }

    /** Taps the app; its site must appear in the phone, with no page of buttons in between. False: the site did not load. */
    private boolean open(String app, String host) {
        ctx.runOnClient(c -> { PhoneOS.get().goHome(); PhoneOS.get().open(app); });
        ctx.waitTicks(3);
        check.accept(b.waitFor(() -> "browser".equals(PhoneOS.get().currentId()) && engine().visible() != null && engine().visible().url.contains(host), 60),
                "the " + app + " app shows its site in the phone (" + ctx.computeOnClient(c -> engine().visible() == null ? null : engine().visible().url) + ")");
        ctx.waitTicks(TICKS);
        boolean ok = b.waitFor(() -> { WebTab t = engine().visible(); return t.error == null && t.crashed == null && !t.loading && !t.title.isEmpty() && t.url.contains(host); }, 20 * TICKS);
        ctx.waitTicks(3 * TICKS);
        log.accept("SITE " + app + ": loaded " + ok + ", '" + b.title() + "' at " + ctx.computeOnClient(c -> engine().visible().url) + ", error " + ctx.computeOnClient(c -> engine().visible().error));
        return ok;
    }

    /** Plays for a few seconds and measures: what the site sends, what reaches the game, and the game's own speed. */
    private boolean reaches(int height) {
        for (int i = 0; i < 40; i++) {
            if (b.eval("window.cpV.videoHeight>=" + height).contains("true")) return true;
            ctx.waitTicks(TICKS);
        }
        return false;
    }

    private void video(String what) {
        ctx.waitTicks(6 * TICKS);
        String state = b.eval("(async()=>{let v;for(let i=0;i<20&&!(v=[...document.querySelectorAll('video')].find(x=>x.videoWidth));i++)await new Promise(r=>setTimeout(r,300));if(!v)return null;"
                + "if(v.paused)try{await v.play()}catch(e){return 'play refused '+e.name}window.cpV=v;window.cpT=v.currentTime;window.cpF=v.getVideoPlaybackQuality().totalVideoFrames;window.cpD=v.getVideoPlaybackQuality().droppedVideoFrames;return 'playing'})()");
        if (state == null || !state.contains("playing")) { log.accept("VIDEO " + what + ": " + state + ", page text: " + b.eval("document.body.innerText.slice(0,200)")); return; }
        int seq = ctx.computeOnClient(c -> engine().frameSeq());
        long t0 = System.nanoTime();
        // 4 of the 5 s: Twitch streams stall for 2 s by themselves
        int sleep = ctx.computeOnClient(c -> { int was = PhoneOS.get().settings().sleepTimeoutSec; PhoneOS.get().settings().sleepTimeoutSec = 4; return was; });
        ctx.waitTicks(5 * TICKS);
        boolean awake = ctx.computeOnClient(c -> { PhoneOS.get().settings().sleepTimeoutSec = sleep; return !PhoneOS.get().locked(); });
        double s = (System.nanoTime() - t0) / 1e9;
        int pictures = ctx.computeOnClient(c -> engine().frameSeq()) - seq, fps = ctx.computeOnClient(c -> c.getCurrentFps());
        String q = b.eval("(()=>{const v=window.cpV,q=v.getVideoPlaybackQuality();return {seconds:v.currentTime-window.cpT,frames:q.totalVideoFrames-window.cpF,dropped:q.droppedVideoFrames-window.cpD,w:v.videoWidth,h:v.videoHeight,shownW:Math.round(v.clientWidth*devicePixelRatio),muted:v.muted,paused:v.paused}})()");
        log.accept(String.format(java.util.Locale.ROOT, "VIDEO %s: %s; %.0f page pictures a second reach the game, game at %d fps", what, q, pictures / s, fps));
        check.accept(awake, what + ": the phone does not lock itself while something plays");
        check.accept(q != null && !q.contains("\"seconds\":0,"), what + " plays inside the phone");
    }

    /** On the first visit YouTube lays "Watch in YouTube app" over the video: tap its X, like a person. */
    /** One notch of the wheel is one video, down and up again, and nothing asks to open the site's app. */
    private void feed(String what) {
        double[] middle = b.pageToWindow(200, 300);
        ctx.getInput().setCursorPos(middle[0], middle[1]);
        ctx.waitTicks(4);
        String first = shownVideo(), last = first;
        int moved = 0;
        for (int i = 0; i < 2; i++) {
            ctx.getInput().scroll(-1);
            ctx.waitTicks(2 * TICKS);
            String now = shownVideo();
            if (now != null && !now.equals(last)) moved++;
            last = now;
        }
        check.accept(moved == 2, what + ": every notch of the mouse wheel shows the next video (" + moved + " of 2)");
        ctx.getInput().scroll(1);
        ctx.waitTicks(2 * TICKS);
        String back = shownVideo();
        check.accept(back != null && !back.equals(last), what + ": and back up (" + first + " / " + last + " / " + back + ")");
        String asks = string(b.eval("[...document.querySelectorAll('[data-e2e=\"fyp-launch-popup\"],[class*=\"DivOpenTikTokButtonWrapper\"],yt-enforcement-message-view-model:has(a[href^=\"intent:\"])')].filter(e=>e.getBoundingClientRect().height>0).length+''"));
        check.accept("0".equals(asks), what + ": nothing asks to open the app (" + asks + ")");
    }

    /** What tells one video of a feed from another: its address in Shorts, the file that plays in the middle in TikTok. */
    private String shownVideo() {
        return string(b.eval("(()=>{if(/^\\/shorts/.test(location.pathname))return location.pathname;const y=innerHeight/2,v=[...document.querySelectorAll('video')].find(e=>{const r=e.getBoundingClientRect();return !e.paused&&r.top<y&&r.bottom>y});return v?v.currentSrc.slice(-60):null})()"));
    }

    private void closeAdvert() {
        for (int i = 0; i < 6; i++) {
            String x = b.eval("(()=>{for(const e of document.querySelectorAll('button,[role=button]')){const n=(e.ariaLabel||e.title||'')+' '+(e.querySelector('[aria-label]')?.ariaLabel||'');const r=e.getBoundingClientRect(),x=r.x+r.width/2,y=r.y+r.height/2;"
                    + "if(/close|dismiss/i.test(n)&&r.width&&e.contains(document.elementFromPoint(x,y)))return [x,y,n]}return 'none'})()");
            JsonElement at = JsonParser.parseString(x).getAsJsonObject().get("ok");
            if (at != null && at.isJsonArray()) {
                log.accept("YouTube's own advert closed with its X: " + x);
                b.clickPage(at.getAsJsonArray().get(0).getAsInt(), at.getAsJsonArray().get(1).getAsInt());
                ctx.waitTicks(20);
                return;
            }
            ctx.waitTicks(10);
        }
    }

    private static final String FULL_SCREEN_BUTTON = "(()=>{const e=document.querySelector('.fullscreen-icon');if(!e)return 'no button';const r=e.getBoundingClientRect(),x=r.x+r.width/2,y=r.y+r.height/2;return e.contains(document.elementFromPoint(x,y))?[x,y]:'hidden'})()";

    private void fullScreen() { fullScreen(() -> {}); }

    private void fullScreen(Runnable watching) {
        String box = b.eval("(()=>{const r=window.cpV.getBoundingClientRect();return [r.x+r.width/2,r.y+r.height/2]})()");
        var at = JsonParser.parseString(box).getAsJsonObject().getAsJsonArray("ok");
        if (at == null) return;
        String button = null;
        JsonElement full = null;
        long seen = 0;
        for (int i = 0; i < 5 && (full == null || !full.isJsonArray()); i++) { // the first tap turns the sound on, the next shows the buttons for two seconds
            b.clickPage(at.get(0).getAsInt(), at.get(1).getAsInt());
            ctx.waitTicks(6);
            button = b.eval(FULL_SCREEN_BUTTON);
            seen = System.nanoTime();
            full = JsonParser.parseString(button).getAsJsonObject().get("ok");
        }
        check.accept(full != null && full.isJsonArray(), "YouTube shows its full screen button (" + button + ")");
        long wait = (System.nanoTime() - seen) / 1_000_000;
        double[] tap = {full.getAsJsonArray().get(0).getAsDouble(), full.getAsJsonArray().get(1).getAsDouble()};
        FrameTimes.Result turning = FrameTimes.measure(ctx, 30, () -> b.clickPage((int) tap[0], (int) tap[1]));
        log.accept("SPEED while the phone turns: " + turning);
        check.accept(turning.longest() < 60, String.format("turning doesn't freeze the game (longest picture %.1f ms)", turning.longest()));
        boolean on = b.waitFor(() -> PhoneDisplay.live().sideways(), 60);
        check.accept(on, "full screen turns the phone onto its side (tapped " + wait + " ms after the button was seen; page in full screen "
                + b.eval("!!document.fullscreenElement") + ", button " + b.eval(FULL_SCREEN_BUTTON) + ")");
        if (!on) return;
        video("YouTube full screen");
        log.accept("SPEED video in full screen: " + FrameTimes.measure(ctx, 160) + ", " + dev.craftphone.render.PhoneLayer.samplesPerPixel() + " samples");
        log.accept("YouTube quality: " + b.eval("(()=>{const p=document.getElementById('movie_player');return [p.getPlaybackQualityLabel(),localStorage['craftphone-quality'],localStorage['craftphone-quality-step'],localStorage['yt-player-quality'],innerWidth,innerHeight,devicePixelRatio].join(' ; ')})()"));
        String share = b.eval("(()=>{const r=window.cpV.getBoundingClientRect();return Math.max(r.width/innerWidth,r.height/innerHeight)})()");
        check.accept(number(share) > 0.98 && number(share) < 1.02, "the full screen video fills the phone's screen (" + share + ")");
        shot("online-12-youtube-full-screen");
        watching.run();
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        for (int i = 0; i < 4; i++) { ctx.waitTicks(1); ctx.takeScreenshot("online-12-turning-back-" + i); }
        ctx.waitTicks(TICKS);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen && !PhoneDisplay.live().sideways()), "Esc turns the phone upright");
        shot("online-13-youtube-upright-again");
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(dev.craftphone.render.PhoneLayer.samplesPerPixel() == 16, "and its edges are as smooth as before");
    }

    // ---- helpers ----
    private void shot(String name) { ctx.waitTicks(5); ctx.takeScreenshot(name); }

    /** Ctrl and this key. */
    private void key(int key) {
        ctx.runOnClient(c -> c.currentScreen.keyPressed(new net.minecraft.client.input.KeyInput(key, 0, GLFW.GLFW_MOD_CONTROL))); // the test input always sends "no modifiers"
        ctx.waitTicks(4);
    }

    private static double number(String js) {
        JsonElement ok = js == null ? null : JsonParser.parseString(js).getAsJsonObject().get("ok");
        return ok == null || ok.isJsonNull() ? Double.NaN : ok.getAsDouble();
    }

    private static String string(String js) {
        JsonElement ok = js == null ? null : JsonParser.parseString(js).getAsJsonObject().get("ok");
        return ok == null || ok.isJsonNull() ? null : ok.getAsString();
    }

    private int monitorHeight() {
        return ctx.computeOnClient(c -> Math.max(c.getWindow().getFramebufferHeight(), GLFW.glfwGetVideoMode(GLFW.glfwGetPrimaryMonitor()).height()));
    }

    private List<Long> processes() { return ctx.computeOnClient(c -> engine().helperProcesses().stream().map(ProcessHandle::pid).toList()); }
    /** The processes that show pages: in the lowest Windows sandbox; elsewhere told apart by their arguments. */
    private List<Long> pages() {
        return processes().stream().filter(p -> WinSecurity.windows() ? UNTRUSTED.equals(WinSecurity.integrityOf(p)) : arguments(p).contains("--type=renderer")).toList();
    }
    private static String arguments(long pid) { // Java can't read them: the browser rewrites its own
        try { return new String(new ProcessBuilder("ps", "-o", "args=", "-p", "" + pid).start().getInputStream().readAllBytes(), StandardCharsets.UTF_8); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }
    private static boolean alive(long pid) { return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false); }
}
