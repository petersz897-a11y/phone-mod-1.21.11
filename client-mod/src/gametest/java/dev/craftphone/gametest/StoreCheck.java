package dev.craftphone.gametest;

import com.sun.net.httpserver.HttpServer;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.apps.StoreGameApp;
import dev.craftphone.browser.BrowserEngine;
import dev.craftphone.browser.WebTab;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.store.GameStore;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The App Store with real clicks: closed, then open with the repository's own folder "store" behind it, games downloaded, played
 * in the computer's browser, updated and removed, a damaged download refused, and the cases.
 */
final class StoreCheck {
    private static final int PORT = 18108, DOWNLOAD_TICKS = 200, START_TICKS = 400;
    private static final Path FOLDER = Path.of(System.getProperty("craftphone.testStore"));

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private final BrowserCheck browser;
    /** Files that the store hands out instead of its own. */
    private final Map<String, byte[]> changed = new ConcurrentHashMap<>();
    private final AtomicInteger asked = new AtomicInteger();

    StoreCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
        browser = new BrowserCheck(ctx, check, log);
    }

    private void click(String mark) { check.accept(TwoClients.click(ctx, mark), "clicked " + mark); }
    private void picture(String name) { ctx.waitTicks(6); ctx.takeScreenshot("craftphone-97-store-" + name); }
    private boolean wait(java.util.function.BooleanSupplier onClient, int ticks) { return TwoClients.waitFor(ctx, onClient, ticks); }
    private static boolean onPhone(String game) { return AppRegistry.all().stream().anyMatch(a -> a.id().equals(GameStore.APP + game)); }
    private static Path file(String game) { return PhoneOS.get().dir().resolve("games").resolve(game + ".html"); }
    private void store() { ctx.runOnClient(c -> PhoneOS.get().closeApp("store")); TwoClients.openPhone(ctx, "store", null); }

    void run() {
        store();
        check.accept(wait(() -> GameStore.error() != null, DOWNLOAD_TICKS), "without a connection the store says so");
        picture("closed");
        HttpServer server = serve();
        try {
            click("Try again");
            check.accept(wait(() -> GameStore.games().size() == 8, DOWNLOAD_TICKS), "the store shows its eight games");
            picture("games");
            click("store:snake");
            picture("page");
            click("get:snake");
            check.accept(wait(() -> GameStore.installed("snake") && onPhone("snake"), DOWNLOAD_TICKS), "the game is downloaded and is an app of the phone");
            check.accept(ctx.computeOnClient(c -> Files.isRegularFile(file("snake"))), "its file is on this computer");
            picture("page-installed");
            damaged();
            for (GameStore.Game g : ctx.computeOnClient(c -> GameStore.games())) ctx.runOnClient(c -> { if (!GameStore.installed(g.id())) GameStore.install(g); });
            check.accept(wait(() -> GameStore.games().stream().allMatch(g -> onPhone(g.id())), DOWNLOAD_TICKS), "all games are installed");
            ctx.runOnClient(c -> PhoneOS.get().goHome());
            ctx.waitTicks(15);
            picture("home");
            if (ctx.computeOnClient(c -> BrowserEngine.get().hasPcBrowser())) play();
            else log.accept("SKIP playing the games: this computer has no Edge or Chrome");
            updateAndRemove();
            cases();
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        finally {
            server.stop(0);
            ctx.runOnClient(c -> {
                for (GameStore.Game g : GameStore.games()) GameStore.remove(g.id());
                PhoneOS.get().closeApp("store");
                BrowserEngine.get().stop();
            });
            ctx.setScreen(() -> null);
        }
    }

    private HttpServer serve() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
            s.createContext("/", x -> {
                try (x) {
                    asked.incrementAndGet();
                    String name = x.getRequestURI().getPath().substring(1);
                    byte[] d = changed.containsKey(name) ? changed.get(name) : Files.readAllBytes(FOLDER.resolve(name));
                    x.sendResponseHeaders(200, d.length);
                    x.getResponseBody().write(d);
                }
            });
            s.start();
            return s;
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private void damaged() throws IOException {
        byte[] bat = Files.readAllBytes(FOLDER.resolve("bat.html"));
        bat[bat.length / 2] ^= 1;
        changed.put("bat.html", bat);
        ctx.runOnClient(c -> GameStore.install(GameStore.games().stream().filter(g -> g.id().equals("bat")).findFirst().orElseThrow()));
        check.accept(wait(() -> GameStore.failure("bat") != null, DOWNLOAD_TICKS), "a game with one wrong bit is refused (" + ctx.computeOnClient(c -> GameStore.failure("bat")) + ")");
        check.accept(ctx.computeOnClient(c -> !GameStore.installed("bat") && !onPhone("bat") && !Files.exists(file("bat"))), "and nothing of it stays");
        changed.clear();
    }

    // ---- in the browser ----
    private static WebTab tab() { return PhoneOS.get().currentApp() instanceof StoreGameApp g ? g.tab() : null; }
    private boolean state(String want) { for (int i = 0; i < 40; i++) { if (browser.eval("state").contains(want)) return true; ctx.waitTicks(2); } return false; }

    private void open(GameStore.Game g) {
        ctx.runOnClient(c -> { PhoneOS.get().touch(); PhoneOS.get().open(GameStore.APP + g.id()); });
        check.accept(wait(() -> tab() != null && !tab().loading && g.name().equals(tab().title) && ((StoreGameApp) PhoneOS.get().currentApp()).page().drawn(), START_TICKS), g.name() + " starts on the phone");
    }

    private void play() {
        List<GameStore.Game> games = ctx.computeOnClient(c -> GameStore.games());
        for (GameStore.Game g : games) {
            open(g);
            check.accept(state("ready"), g.name() + " waits for the player");
            picture("play-" + g.id() + "-start");
            browser.clickPage(190, 440);
            check.accept(state("play"), g.name() + " begins with a tap");
            if (g.id().equals("snake")) keys();
            ctx.waitTicks(8);
            picture("play-" + g.id());
            if (g.id().equals("stack")) { scoreIsKept(g); leavingPauses(g); rules(); }
            ctx.runOnClient(c -> PhoneOS.get().closeApp(GameStore.APP + g.id()));
            check.accept(wait(() -> BrowserEngine.get().tabs().stream().noneMatch(t -> t.game), 40), g.name() + " is over when its app is closed");
        }
    }

    private void keys() {
        ctx.getInput().pressKey(GLFW.GLFW_KEY_UP);
        // The game moves at most a small step per frame it draws: a busy graphics card makes it slower.
        boolean up = false;
        for (int i = 0; i < 50 && !up; i++) { ctx.waitTicks(2); up = browser.eval("dir[1]").contains("-1"); }
        check.accept(up, "the arrow keys steer the snake");
    }

    private void scoreIsKept(GameStore.Game g) {
        browser.eval("(()=>{slab.x=tower[tower.length-1].x;game.down();slab.x=-999;game.down();return state})()");
        check.accept(state("over"), "a missed slab ends the game");
        String best = browser.eval("best");
        picture("play-stack-over");
        ctx.runOnClient(c -> PhoneOS.get().closeApp(GameStore.APP + g.id()));
        ctx.waitTicks(5);
        open(g);
        check.accept(!best.equals("0") && browser.eval("best").equals(best), "the best score is still there (" + best + ")");
        browser.clickPage(190, 440);
        check.accept(state("play"), "and it goes on");
    }

    private void leavingPauses(GameStore.Game g) {
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        ctx.waitTicks(30);
        open(g);
        check.accept(state("pause"), "a game nobody looks at waits");
        picture("play-stack-paused");
    }

    /** The browser itself keeps a game from the Internet, other programs of this computer, new windows and the phone's files. */
    private void rules() {
        int before = asked.get();
        browser.eval("(()=>{window.out='';for(const u of ['http://127.0.0.1:" + PORT + "/catalogue.json','https://example.com/'])fetch(u,{mode:'no-cors'}).then(()=>out+='open ',()=>out+='blocked ');new Image().src='http://127.0.0.1:" + PORT + "/snake.png';return 1})()");
        ctx.waitTicks(40);
        String got = browser.eval("out");
        check.accept(got.contains("blocked blocked") && asked.get() == before, "a game can't reach the Internet or this computer's other programs (" + got + ")");
        check.accept(browser.eval("window.open('about:blank')===null").contains("true") && ctx.computeOnClient(c -> BrowserEngine.get().tabs().stream().filter(t -> !t.game).count() == 0), "or open windows");
    }

    private void updateAndRemove() {
        store();
        check.accept(wait(() -> !GameStore.loading(), DOWNLOAD_TICKS), "the store is open again");
        try {
            byte[] page = (Files.readString(FOLDER.resolve("snake.html")) + "<!-- 2 -->\n").getBytes(StandardCharsets.UTF_8);
            String list = Files.readString(FOLDER.resolve("catalogue.json")), before = Files.readString(FOLDER.resolve("snake.html"));
            changed.put("snake.html", page);
            changed.put("catalogue.json", list.replace(sha(before.getBytes(StandardCharsets.UTF_8)), sha(page)).replace("\"bytes\": " + before.getBytes(StandardCharsets.UTF_8).length + ",", "\"bytes\": " + page.length + ",").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new RuntimeException(e); }
        ctx.runOnClient(c -> GameStore.refresh());
        check.accept(wait(() -> GameStore.games().stream().anyMatch(GameStore::outdated), DOWNLOAD_TICKS), "a new version is offered");
        picture("update");
        click("get:snake");
        check.accept(wait(() -> GameStore.games().stream().noneMatch(GameStore::outdated), DOWNLOAD_TICKS), "and installed");
        click("store:snake");
        ctx.waitTicks(3);
        click("Remove");
        check.accept(wait(() -> !GameStore.installed("snake") && !onPhone("snake") && !Files.exists(file("snake")), 40), "a removed game is gone from the phone and the computer");
        check.accept(ctx.computeOnClient(c -> onPhone("bat")), "the others stay");
        changed.clear();
    }

    private static String sha(byte[] b) throws java.security.NoSuchAlgorithmException { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b)); }

    // ---- cases ----
    private void cases() {
        ctx.runOnClient(c -> { PhoneOS.get().closeApp("store"); PhoneOS.get().open("store", "cases"); });
        check.accept(wait(() -> dev.craftphone.render.PhoneTextures.casePreviews() != null, 100), "the pictures of the cases are loaded");
        picture("cases");
        for (String id : new String[]{"dog", "frog", "skin", "none"}) {
            click("case:" + id);
            check.accept(ctx.computeOnClient(c -> PhoneOS.get().settings().phoneCase).equals(id), "the phone wears the case " + id);
            if (id.equals("frog")) picture("cases-frog");
        }
        ctx.getInput().scroll(-20);
        picture("cases-more");
    }
}
