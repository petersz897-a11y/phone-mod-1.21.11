package dev.craftphone.gametest;

import dev.craftphone.apps.CalculatorApp;
import dev.craftphone.apps.NotesApp;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.PhoneLayer;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.ScreenshotRecorder;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The live screen: the real interface rendered into the 3D phone's texture. Reads the texture back to prove it is the
 * real, live UI, clicks an app on the raised phone with the real mouse, checks third-person privacy, and measures the
 * frame cost with the live screen off and on.
 */
final class LiveScreenCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    LiveScreenCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx;
        this.check = check;
        this.log = log;
    }

    private PhoneHold.State state() { return ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()); }

    private void waitFor(BooleanSupplier cond, int maxTicks) {
        for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick();
    }

    /** Forces a refresh, then reads the live texture back from the GPU (and saves it next to the screenshots). */
    private NativeImage texture(String name) {
        ctx.runOnClient(c -> LiveScreen.markDirty());
        ctx.waitTicks(3);
        AtomicReference<NativeImage> img = new AtomicReference<>();
        ctx.runOnClient(c -> ScreenshotRecorder.takeScreenshot(LiveScreen.target(), img::set));
        waitFor(() -> img.get() != null, 40);
        NativeImage image = img.get();
        if (image != null) {
            try {
                Path dir = ctx.computeOnClient(c -> c.runDirectory.toPath().resolve("screenshots"));
                Files.createDirectories(dir);
                image.writeTo(dir.resolve(name + ".png"));
            } catch (Exception e) { log.accept("could not save " + name + ": " + e); }
        }
        return image;
    }

    /** Fraction of pixels in [x0,x1) x [y0,y1) (display units) whose colour clearly differs. */
    private static double diff(NativeImage a, NativeImage b, int x0, int y0, int x1, int y1) {
        int k = a.getWidth() / LiveScreen.W, changed = 0, total = 0;
        for (int y = y0 * k; y < y1 * k; y++) {
            for (int x = x0 * k; x < x1 * k; x++) {
                int p = a.getColorArgb(x, y), q = b.getColorArgb(x, y);
                int d = Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255));
                if (d > 24) changed++;
                total++;
            }
        }
        return total == 0 ? 0 : changed / (double) total;
    }

    private static int distinctColours(NativeImage a) { return distinctColours(a, 0); }

    private static int distinctColours(NativeImage a, int fromY) {
        java.util.Set<Integer> set = new java.util.HashSet<>();
        for (int y = fromY; y < a.getHeight(); y += 3) for (int x = 0; x < a.getWidth(); x += 3) set.add(a.getColorArgb(x, y) & 0xFFF0F0F0);
        return set.size();
    }

    void run() {
        ctx.runOnClient(c -> {
            var s = PhoneOS.get().settings();
            s.liveScreen = true; s.liveScreenQuality = new dev.craftphone.os.Settings().liveScreenQuality; s.liveScreenFps = 30; s.liveScreenAdaptive = true; s.thirdPersonScreen = "preview";
            s.alwaysOnDisplay = false;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            if (PhoneOS.get().locked()) PhoneOS.get().unlock(null);
            PhoneOS.get().goHome();
            PhoneOS.get().touch();
        });
        ctx.setScreen(() -> null);
        if (state() == PhoneHold.State.STORED) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 30);
        ctx.waitTicks(10);
        check.accept(ctx.computeOnClient(c -> LiveScreen.target() != null && LiveScreen.shown() == PhoneDisplay.View.LIVE),
                "held phone: live texture created and showing the live display");
        int texW = ctx.computeOnClient(c -> LiveScreen.target().textureWidth), texH = ctx.computeOnClient(c -> LiveScreen.target().textureHeight);
        check.accept(texW == 576 && texH == 1216, "default resolution High 576x1216 (" + texW + "x" + texH + ")");
        ctx.takeScreenshot("craftphone-30-live-home-held");
        NativeImage home = texture("craftphone-30-texture-home");
        check.accept(home != null && distinctColours(home, home.getHeight() * 7 / 8) > 12, "the dock at the bottom of the live screen is drawn");
        check.accept(home != null && distinctColours(home) > 12, "texture read back: home screen has real content (" + (home == null ? 0 : distinctColours(home)) + " colours)");
        //? if <1.21.2
        //- check.accept(ctx.computeOnClient(c -> {
        //-     java.nio.ByteBuffer pixels = org.lwjgl.BufferUtils.createByteBuffer(texW * texH * 4);
        //-     LiveScreen.target().beginWrite(false);
        //-     org.lwjgl.opengl.GL11.glReadPixels(0, 0, texW, texH, org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, pixels);
        //-     c.getFramebuffer().beginWrite(true);
        //-     int least = 255;
        //-     for (int i = 3; i < pixels.capacity(); i += 4) least = Math.min(least, pixels.get(i) & 255);
        //-     return least;
        //- }) > 250, "the phone's body doesn't shine through its screen");
        //? end

        // A real app with typed content.
        ctx.runOnClient(c -> {
            NotesApp.Note n = new NotesApp.Note();
            n.id = "live-screen-note";
            n.text = "Live screen note\nbuy 3 diamonds";
            n.updated = System.currentTimeMillis();
            NotesApp.store().get().notes.removeIf(x -> x.id.equals(n.id));
            NotesApp.store().get().notes.add(n);
            PhoneOS.get().open("notes");
            PhoneOS.get().touch();
        });
        ctx.waitTicks(5);
        ctx.takeScreenshot("craftphone-31-live-notes-held");
        NativeImage notes = texture("craftphone-31-texture-notes");
        double appSwitch = diff(home, notes, 0, 14, LiveScreen.W, LiveScreen.H - 16);
        check.accept(appSwitch > 0.2, String.format("opening Notes changes the texture (%.0f%% of the content area)", appSwitch * 100));
        ctx.runOnClient(c -> { PhoneOS.get().open("settings"); PhoneOS.get().touch(); });
        ctx.waitTicks(5);
        ctx.takeScreenshot("craftphone-32-live-settings-held");
        texture("craftphone-32-texture-settings");

        // Live update: a notification arrives while the lock screen shows.
        ctx.runOnClient(c -> { PhoneOS.get().notifications().clear(); PhoneOS.get().goHome(); PhoneOS.get().lock(); PhoneOS.get().touch(); });
        ctx.waitTicks(5);
        NativeImage before = texture("craftphone-33-texture-lock");
        ctx.runOnClient(c -> PhoneOS.get().notify("messages", "Alex", "Meet at the portal", null));
        ctx.waitTicks(3);
        NativeImage after = texture("craftphone-33-texture-lock-notified");
        ctx.takeScreenshot("craftphone-33-live-lock-notified");
        // The card is a dark translucent panel on a dark wallpaper: its text is what changes clearly.
        double card = diff(before, after, 8, 80, LiveScreen.W - 8, 106), empty = diff(before, after, 0, 150, LiveScreen.W, 260);
        check.accept(card > 0.05, String.format("notification card appears on the 3D phone's lock screen (%.1f%% of its pixels changed)", card * 100));
        check.accept(empty < 0.01, String.format("the empty part of the lock screen stays the same (%.2f%% changed)", empty * 100));

        // Interaction on the raised phone: same display, real mouse.
        ctx.runOnClient(c -> { PhoneOS.get().unlock(null); PhoneOS.get().goHome(); PhoneOS.get().notifications().clear(); });
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), 20);
        ctx.waitTicks(5);
        check.accept(ctx.computeOnClient(c -> LiveScreen.physical()), "opened phone is used through the raised 3D phone (physical mode)");
        ctx.takeScreenshot("craftphone-34-raised-home");
        // Calculator may be on a later home page: turn pages with the mouse wheel over the 3D screen.
        double middle = ctx.computeOnClient(c -> c.getWindow().getHeight() / 2.0), centre = ctx.computeOnClient(c -> c.getWindow().getWidth() / 2.0);
        ctx.getInput().setCursorPos(centre, middle);
        for (int i = 0; i < 4 && ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("app:calculator")) == null; i++) {
            ctx.getInput().scroll(-1);
            ctx.waitTicks(8);
        }
        Rect icon = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("app:calculator"));
        check.accept(icon != null, "calculator icon located on the 3D screen: " + icon);
        double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        ctx.getInput().setCursorPos((icon.cx() + 0.5) * scale, (icon.cy() + 0.5) * scale);
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-35-raised-hover");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        check.accept("calculator".equals(ctx.computeOnClient(c -> PhoneOS.get().currentId())), "clicking the icon on the 3D phone opened Calculator");
        ctx.getInput().typeChars("7*6");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(5);
        String result = ctx.computeOnClient(c -> PhoneOS.get().currentApp() instanceof CalculatorApp a ? a.result() : "");
        check.accept("42".equals(result), "typing on the raised phone: 7*6 = " + result);
        ctx.takeScreenshot("craftphone-36-raised-calculator");
        ctx.getInput().setCursorPos(2, 2); // off the phone: clicking outside does nothing
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        check.accept("calculator".equals(ctx.computeOnClient(c -> PhoneOS.get().currentId())), "a click beside the phone is ignored");
        // Notes: click "+ New" on the 3D screen and type a note.
        ctx.runOnClient(c -> PhoneOS.get().open("notes"));
        ctx.waitTicks(3);
        Rect add = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("+ New"));
        check.accept(add != null, "Notes' + New button located on the 3D screen: " + add);
        ctx.getInput().setCursorPos((add.cx() + 0.5) * scale, (add.cy() + 0.5) * scale);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        ctx.getInput().typeChars("Typed on the 3D phone");
        ctx.waitTicks(5);
        ctx.takeScreenshot("craftphone-36b-raised-notes-typed");
        texture("craftphone-36b-texture-notes-typed");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // leave the text field
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // close the editor: saves
        ctx.waitTicks(2);
        check.accept(ctx.computeOnClient(c -> NotesApp.store().get().notes.stream().anyMatch(n -> n.text.equals("Typed on the 3D phone"))),
                "note typed on the raised phone was saved");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // notes -> home
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // home -> back into the hand
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
        check.accept(state() == PhoneHold.State.HELD, "Escape: field, editor, app, then back into the hand");

        // Third person: only what the privacy setting allows.
        ctx.runOnClient(c -> { PhoneOS.get().open("weather"); PhoneOS.get().touch(); PhoneOS.get().settings().thirdPersonScreen = "public"; c.options.setPerspective(Perspective.THIRD_PERSON_FRONT); });
        ctx.waitTicks(6);
        check.accept(ctx.computeOnClient(c -> LiveScreen.shown() == PhoneDisplay.View.LIVE), "third person, public content, Weather: the live texture is shown");
        ctx.takeScreenshot("craftphone-37-third-person-public");
        ctx.runOnClient(c -> { PhoneOS.get().settings().thirdPersonScreen = "home"; PhoneOS.get().open("notes"); PhoneOS.get().touch(); });
        ctx.waitTicks(6);
        check.accept(ctx.computeOnClient(c -> LiveScreen.shown() == PhoneDisplay.View.HOME), "third person, home screen setting: notes stay private, home screen shown");
        ctx.takeScreenshot("craftphone-38-third-person-home");
        ctx.runOnClient(c -> PhoneOS.get().settings().thirdPersonScreen = "preview");
        ctx.waitTicks(4);
        check.accept(ctx.computeOnClient(c -> !LiveScreen.holds(LiveScreen.content(false))), "third person, privacy-safe preview: no live pixels used");
        ctx.takeScreenshot("craftphone-39-third-person-preview");
        ctx.runOnClient(c -> { c.options.setPerspective(Perspective.FIRST_PERSON); PhoneOS.get().goHome(); });

        measure();

        // Put away: the GPU resources stay as long as the player is in the world, or the next take-out would begin with a stop.
        ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.STORED, 20);
        ctx.waitTicks(50);
        check.accept(ctx.computeOnClient(c -> LiveScreen.target() != null && PhoneLayer.samplesPerPixel() > 0), "put away: everything stays ready for the next time");
        ctx.runOnClient(c -> {
            NotesApp.store().get().notes.removeIf(x -> x.id.equals("live-screen-note") || x.text.equals("Typed on the 3D phone"));
            NotesApp.store().saveNow();
        });
        log.accept("live screen checks done");
    }

    /** Frame cost with the live screen off and on, phone held on the home screen in first person. */
    private void measure() {
        double[] off = sample(false), on = sample(true); // default: High 576x1216 at 30 Hz
        ctx.runOnClient(c -> PhoneOS.get().settings().liveScreenQuality = 1);
        double[] medium = sample(true);
        ctx.runOnClient(c -> { var s = PhoneOS.get().settings(); s.liveScreenFps = 60; s.liveScreenQuality = 2; });
        double[] high = sample(true);
        ctx.runOnClient(c -> { var s = PhoneOS.get().settings(); s.liveScreenFps = 30; s.liveScreenQuality = 2; });
        log.accept(String.format("PERF live screen off : %.0f frames, %.2f ms/frame render CPU, %.1f FPS wall", off[0], off[1], off[4]));
        log.accept(String.format("PERF 30 Hz, 432x912  : %.0f frames, %.2f ms/frame render CPU, %.0f refreshes at %.2f ms each, %.1f FPS wall", medium[0], medium[1], medium[2], medium[3], medium[4]));
        log.accept(String.format("PERF 30 Hz, 576x1216 : %.0f frames, %.2f ms/frame render CPU, %.0f refreshes at %.2f ms each, %.1f FPS wall", on[0], on[1], on[2], on[3], on[4]));
        log.accept(String.format("PERF 60 Hz, 576x1216 : %.0f frames, %.2f ms/frame render CPU, %.0f refreshes at %.2f ms each, %.1f FPS wall", high[0], high[1], high[2], high[3], high[4]));
        check.accept(off[2] == 0 && on[2] > 0, "refreshes only while the live screen is on (" + (int) off[2] + " / " + (int) on[2] + ")");
        double perFrameOn = on[1] + on[2] * on[3] / Math.max(1, on[0]);
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(perFrameOn < off[1] * 1.5 + 2, String.format("no large regression: %.2f ms vs %.2f ms per frame", perFrameOn, off[1]));
    }

    /** {frames, avg render ms, refreshes, avg refresh ms, wall FPS} over 200 ticks. */
    private double[] sample(boolean live) {
        ctx.runOnClient(c -> { PhoneOS.get().settings().liveScreen = live; PhoneOS.get().touch(); });
        ctx.waitTicks(20);
        ctx.runOnClient(c -> LiveScreen.resetStats());
        long t0 = System.nanoTime();
        for (int i = 0; i < 10; i++) { ctx.runOnClient(c -> PhoneOS.get().touch()); ctx.waitTicks(20); }
        double seconds = (System.nanoTime() - t0) / 1e9;
        double[] s = ctx.computeOnClient(c -> LiveScreen.stats());
        return new double[]{s[0], s[1], s[2], s[3], s[0] / seconds};
    }
}
