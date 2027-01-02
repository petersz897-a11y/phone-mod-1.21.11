package dev.craftphone.gametest;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.apps.CalculatorApp;
import dev.craftphone.apps.NotesApp;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Launches the real 1.21.11 client: lock screen, unlock with the keyboard, every app rendered, calculator typing,
 * notes persistence, PIN lock, themes, and the P keybind inside a singleplayer world. Writes run/craftphone-gametest.txt.
 */
public class CraftPhoneClientGameTest implements FabricClientGameTest {
    /** -PnoGpu: the processor draws the game (as on GitHub), so what a frame costs says nothing. */
    static final boolean NO_GPU = Boolean.getBoolean("craftphone.noGpu");
    private final List<String> report = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext ctx) {
        if ("B".equals(System.getProperty("craftphone.role"))) { // second client of the two-client test
            try { new ClientB(ctx, this::check, this::log).run(); log("RESULT: ALL CHECKS PASSED"); }
            catch (Throwable t) { log("RESULT: FAILED - " + t); throw t; }
            finally { try { Files.write(FabricLoader.getInstance().getGameDir().resolve("craftphone-gametest.txt"), report); } catch (Exception ignored) {} }
            return;
        }
        try {
            if (Boolean.getBoolean("craftphone.otherMods")) defaultKeysAreFree(ctx);
            if ("model".equals(System.getProperty("craftphone.gametestOnly"))) { // quick iteration on the 3D model only
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    new PhoneModelCheck(ctx, this::check, this::log).run();
                    new PhoneViewCheck(ctx, this::check, this::log).run();
                }
                log("RESULT: ALL CHECKS PASSED (model checks only)");
                return;
            }
            if ("steady".equals(System.getProperty("craftphone.gametestOnly"))) { // standing still in the hand, walking while it is used
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    new SteadyPhoneCheck(ctx, this::check).run();
                }
                log("RESULT: ALL CHECKS PASSED (steady checks only)");
                return;
            }
            if ("look".equals(System.getProperty("craftphone.gametestOnly"))) { // icons, 12-hour clock, the server that starts by itself
                new LookCheck(ctx, this::check, this::log).run();
                new GamesCheck(ctx, this::check).alone();
                ctx.setScreen(PhoneScreen::new);
                pinLock(ctx);
                ctx.setScreen(() -> null);
                log("RESULT: ALL CHECKS PASSED (look checks only)");
                return;
            }
            if ("store".equals(System.getProperty("craftphone.gametestOnly"))) { // the App Store: games and cases
                new StoreCheck(ctx, this::check, this::log).run();
                log("RESULT: ALL CHECKS PASSED (store checks only)");
                return;
            }
            if ("tour".equals(System.getProperty("craftphone.gametestOnly"))) { // pictures of every app, to look at
                new GamesCheck(ctx, this::check).alone();
                new GamesCheck(ctx, this::check).tour();
                log("RESULT: ALL CHECKS PASSED (pictures only)");
                return;
            }
            if ("hands".equals(System.getProperty("craftphone.gametestOnly"))) { // how many hands are seen
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    new HandsCheck(ctx, this::check).run();
                }
                log("RESULT: ALL CHECKS PASSED (hands checks only)");
                return;
            }
            if ("motion".equals(System.getProperty("craftphone.gametestOnly"))) { // opening and closing, frame by frame
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    new PhoneMotionCheck(ctx, this::check, this::log).run(); // first: it also measures the very first take-out
                    new AnimationCheck(ctx, this::check).run();
                }
                ctx.waitTicks(50);
                check(ctx.computeOnClient(c -> dev.craftphone.render.LiveScreen.target() == null && dev.craftphone.render.PhoneLayer.samplesPerPixel() == 0), "out of the world the phone gives its graphics memory back");
                log("RESULT: ALL CHECKS PASSED (motion checks only)");
                return;
            }
            if (System.getProperty("craftphone.gametestOnly", "").startsWith("online")) { // online apps in the computer's own browser
                new OnlineCheck(ctx, this::check, this::log).run();
                log("RESULT: ALL CHECKS PASSED (online checks only)");
                return;
            }
            if ("browser".equals(System.getProperty("craftphone.gametestOnly"))) { // quick iteration on the in-phone browser
                new BrowserCheck(ctx, this::check, this::log).run();
                log("RESULT: ALL CHECKS PASSED (browser checks only)");
                return;
            }
            if ("camera".equals(System.getProperty("craftphone.gametestOnly"))) { // the Camera app: photos and videos
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    new CameraCheck(ctx, this::check, this::log).run();
                } catch (Exception e) { throw new RuntimeException(e); }
                log("RESULT: ALL CHECKS PASSED (camera checks only)");
                return;
            }
            if ("recording".equals(System.getProperty("craftphone.gametestOnly"))) { // Recording Studio checks only
                try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
                    sp.getClientWorld().waitForChunksRender();
                    ctx.waitTicks(20);
                    recording(ctx);
                }
                log("RESULT: ALL CHECKS PASSED (recording checks only)");
                return;
            }
            if ("paper".equals(System.getProperty("craftphone.gametestOnly"))) { // the server plugin on a real Paper server, see paper-test.sh
                new PaperCheck(ctx, System.getProperty("craftphone.testBackend"), this::check).run();
                log("RESULT: ALL CHECKS PASSED (Paper checks only)");
                return;
            }
            defaultKeysAreFree(ctx);
            if ("live".equals(System.getProperty("craftphone.gametestOnly"))) log("SKIP the checks without a backend (-PgametestOnly=live)");
            else offline(ctx);
            String backend = System.getProperty("craftphone.testBackend");
            if (backend != null) {
                new LiveBackendCheck(ctx, backend, this::check, this::log).run();
                try { new TwoClientCheck(ctx, backend, this::check, this::log).run(); }
                catch (RuntimeException | Error e) { throw e; }
                catch (Exception e) { throw new RuntimeException(e); }
            }
            else log("SKIP live backend checks (run with -PtestBackend=<url>)");
            log("RESULT: ALL CHECKS PASSED");
        } catch (Throwable t) {
            log("RESULT: FAILED - " + t);
            throw t;
        } finally {
            try { Files.write(FabricLoader.getInstance().getGameDir().resolve("craftphone-gametest.txt"), report); } catch (Exception ignored) {}
        }
    }

    /** Minecraft triggers every action bound to a pressed key, so no default key of ours may belong to something else (run it with -PwithSvc too). */
    private void defaultKeysAreFree(ClientGameTestContext ctx) {
        List<String> clashes = ctx.computeOnClient(c -> {
            List<String> found = new java.util.ArrayList<>();
            for (KeyBinding ours : c.options.allKeys) {
                if (!ours.getId().startsWith("key.craftphone.") || ours.getDefaultKey().equals(InputUtil.UNKNOWN_KEY)) continue;
                for (KeyBinding other : c.options.allKeys) {
                    //? if >=1.21.11
                    boolean onlyWithF3 = other.getCategory() == KeyBinding.Category.DEBUG;
                    //? else
                    //- boolean onlyWithF3 = false; // F3 combinations are no key bindings there yet
                    //? end
                    boolean onlyOnSomeServers = other.getId().equals("key.quickActions"); // G: does nothing unless the server offers a quick-actions dialog
                    if (other != ours && !onlyWithF3 && !onlyOnSomeServers && other.getDefaultKey().equals(ours.getDefaultKey())) found.add(ours.getId() + " = " + other.getId());
                }
            }
            return found;
        });
        if (Boolean.getBoolean("craftphone.otherMods")) { // there are more mods than letters: choose free keys, as a player does
            log("keys shared with the other mods: " + clashes);
            ctx.runOnClient(c -> {
                int free = GLFW.GLFW_KEY_F13;
                for (KeyBinding k : c.options.allKeys) if (k.getId().startsWith("key.craftphone.") && !k.getDefaultKey().equals(InputUtil.UNKNOWN_KEY)) k.setBoundKey(InputUtil.Type.KEYSYM.createFromCode(free++));
                KeyBinding.updateKeysByCode();
            });
        } else check(clashes.isEmpty(), "no default key of the phone is used by anything else " + clashes);
    }

    private void offline(ClientGameTestContext ctx) {
        titleScreenPhone(ctx);
        everyApp(ctx);
        calculatorTyping(ctx);
        notesPersist(ctx);
        try (Alone clipboard = new Alone(ctx)) { new NotesEditorCheck(ctx, this::check, this::log).run(); }
        new HomeScreenCheck(ctx, this::check, this::log).run();
        pinLock(ctx);
        themes(ctx);
        new LookCheck(ctx, this::check, this::log).run();
        new GamesCheck(ctx, this::check).alone();
        new StoreCheck(ctx, this::check, this::log).run();
        inWorld(ctx);
        if (Boolean.getBoolean("craftphone.browserTest")) new OnlineCheck(ctx, this::check, this::log).run();
        if (Boolean.getBoolean("craftphone.browserTest")) new BrowserCheck(ctx, this::check, this::log).run();
        else log("SKIP in-phone browser checks (run with -PbrowserTest)");
    }

    private void titleScreenPhone(ClientGameTestContext ctx) {
        ctx.runOnClient(c -> PhoneOS.get().lock());
        ctx.setScreen(PhoneScreen::new);
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-01-lock");
        check(ctx.computeOnClient(c -> PhoneOS.get().locked()), "phone starts locked");
        check(ctx.computeOnClient(c -> dev.craftphone.ui.PhoneFont.get().getWidth("iiii") * 2 < dev.craftphone.ui.PhoneFont.get().getWidth("WWWW")
                && dev.craftphone.ui.PhoneFont.big().getWidth("iiii") * 2 < dev.craftphone.ui.PhoneFont.big().getWidth("WWWW")), "the phone's own fonts are loaded"); // a missing font has boxes, all of one width
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(15);
        check(ctx.computeOnClient(c -> !PhoneOS.get().locked()), "Enter unlocks (no PIN) after the animation");
        ctx.takeScreenshot("craftphone-02-home");
    }

    private void everyApp(ClientGameTestContext ctx) {
        List<AppInfo> apps = AppRegistry.all();
        for (int i = 0; i < apps.size(); i++) {
            String id = apps.get(i).id();
            // These go straight to their site (OnlineCheck); here their own page of shortcuts, which needs no internet.
            boolean site = List.of("google", "youtube", "twitch", "tiktok", "discord").contains(id);
            ctx.runOnClient(c -> { if (site) PhoneOS.get().open(id, "shortcuts"); else PhoneOS.get().open(id); });
            ctx.waitTicks(3);
            check(ctx.computeOnClient(c -> id.equals(PhoneOS.get().currentId())), "app opens: " + id);
            ctx.takeScreenshot(String.format("craftphone-app-%02d-%s", i, id));
        }
        ctx.runOnClient(c -> PhoneOS.get().goHome());
        int running = ctx.computeOnClient(c -> PhoneOS.get().recents().size());
        check(running == apps.size(), "switcher lists every opened app (" + running + ")");
        ctx.runOnClient(c -> PhoneOS.get().closeAll());
        check(ctx.computeOnClient(c -> PhoneOS.get().recents().isEmpty()), "close all releases apps");
    }

    private void calculatorTyping(ClientGameTestContext ctx) {
        ctx.runOnClient(c -> PhoneOS.get().open("calculator"));
        ctx.waitTicks(2);
        ctx.getInput().typeChars("12*(3+4)");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(2);
        String result = ctx.computeOnClient(c -> ((CalculatorApp) PhoneOS.get().currentApp()).result());
        check("84".equals(result), "calculator via real keyboard: 12*(3+4) = " + result);
        ctx.takeScreenshot("craftphone-03-calculator-typed");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(2);
        check(ctx.computeOnClient(c -> PhoneOS.get().currentApp() == null && c.currentScreen instanceof PhoneScreen), "ESC in an app goes home, phone stays open");
    }

    private void notesPersist(ClientGameTestContext ctx) {
        ctx.runOnClient(c -> {
            NotesApp.Note n = new NotesApp.Note();
            n.id = "gametest-note";
            n.text = "Shopping list\ndiamonds, redstone";
            n.updated = System.currentTimeMillis();
            NotesApp.store().get().notes.removeIf(x -> x.id.equals(n.id));
            NotesApp.store().get().notes.add(n);
            NotesApp.store().saveNow();
            PhoneOS.get().open("notes");
        });
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-04-notes");
        Path file = ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("data/notes.json"));
        check(read(file).contains("diamonds, redstone"), "note saved to " + file.getFileName());
        ctx.runOnClient(c -> PhoneOS.get().open("search", "diamond"));
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-05-search");
        ctx.runOnClient(c -> { NotesApp.store().get().notes.removeIf(x -> x.id.equals("gametest-note")); NotesApp.store().saveNow(); PhoneOS.get().goHome(); });
    }

    private void pinLock(ClientGameTestContext ctx) {
        ctx.runOnClient(c -> { PhoneOS.get().setPin("2468"); PhoneOS.get().lock(); });
        ctx.waitTicks(3);
        ctx.getInput().typeChars("1111");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-06-pin-wrong");
        check(ctx.computeOnClient(c -> PhoneOS.get().locked()), "wrong PIN keeps the phone locked");
        for (int i = 0; i < 4; i++) { ctx.getInput().typeChars("1111"); ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER); ctx.waitTicks(2); }
        ctx.setScreen(() -> null);
        ctx.waitTicks(2);
        ctx.setScreen(PhoneScreen::new);
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-06-pin-wait");
        ctx.getInput().typeChars("2468");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(15);
        check(ctx.computeOnClient(c -> PhoneOS.get().locked()), "five wrong PINs: the wait goes on after opening the phone again");
        ctx.runOnClient(c -> PhoneOS.get().setPin("2468")); // ends the wait
        ctx.getInput().typeChars("2468");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(15);
        check(ctx.computeOnClient(c -> !PhoneOS.get().locked()), "right PIN unlocks");
        ctx.runOnClient(c -> PhoneOS.get().setPin(null));
        String settings = read(ctx.computeOnClient(c -> PhoneOS.get().dir().resolve("settings.json")));
        check(!settings.contains("2468"), "PIN never written in plain text");
    }

    private void themes(ClientGameTestContext ctx) {
        for (String theme : new String[]{"cyberpunk", "modern_light", "minecraft"}) {
            ctx.runOnClient(c -> { PhoneOS.get().settings().themeId = theme; PhoneOS.get().goHome(); });
            ctx.waitTicks(2);
            ctx.takeScreenshot("craftphone-07-theme-" + theme);
        }
        ctx.runOnClient(c -> { PhoneOS.get().settings().themeId = "premium_dark"; PhoneOS.get().saveSettings(); });
        ctx.setScreen(() -> null);
    }

    private void inWorld(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
            sp.getClientWorld().waitForChunksRender();
            ctx.waitTicks(20);
            ctx.getInput().pressKey(CraftPhoneClient.toggleKey());
            ctx.waitTicks(20); // takes the phone out of the pocket, then opens it
            check(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), "P opens the phone in a world");
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            ctx.waitTicks(15);
            ctx.runOnClient(c -> PhoneOS.get().open("waypoints"));
            ctx.waitTicks(3);
            ctx.takeScreenshot("craftphone-08-in-world-waypoints");
            ctx.runOnClient(c -> PhoneOS.get().goHome());
            ctx.waitTicks(3);
            ctx.takeScreenshot("craftphone-09-in-world-home");
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
            ctx.waitTicks(3);
            check(ctx.computeOnClient(c -> c.currentScreen == null), "ESC on home closes the phone back to the game");
            ctx.runOnClient(c -> PhoneOS.get().notify("messages", "Steve", "Want to go mining?", null));
            ctx.waitTicks(5);
            ctx.takeScreenshot("craftphone-10-in-game-toast");
            check(ctx.computeOnClient(c -> PhoneOS.get().notifications().unreadCount() > 0), "notification posted while phone closed");
            ctx.waitTicks(20);
            new PhysicalPhoneCheck(ctx, sp, this::check, this::log).run();
            new LiveScreenCheck(ctx, this::check, this::log).run();
            new PhoneModelCheck(ctx, this::check, this::log).run();
            new PhoneViewCheck(ctx, this::check, this::log).run();
            new HandsCheck(ctx, this::check).run();
            new SteadyPhoneCheck(ctx, this::check).run();
            new AnimationCheck(ctx, this::check).run();
            new PhoneMotionCheck(ctx, this::check, this::log).run();
            recording(ctx);
        }
    }

    private void recording(ClientGameTestContext ctx) {
        try (Alone encoder = new Alone(ctx)) { new RecordingCheck(ctx, this::check, this::log).run(); }
        catch (RuntimeException | Error e) { throw e; }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String read(Path p) {
        try { return Files.readString(p); } catch (Exception e) { return ""; }
    }

    void check(boolean ok, String what) {
        log((ok ? "PASS " : "FAIL ") + what);
        if (!ok) throw new AssertionError(what);
    }

    void log(String s) { report.add(s); System.out.println("[CraftPhone-GameTest] " + s); }
}
