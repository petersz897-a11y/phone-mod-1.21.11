package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.LiveScreenPolicy;
import dev.craftphone.render.PhoneLayer;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * What the player sees: the held phone is large enough to read, neither pose covers the hotbar or fills the window (the
 * world stays visible on both sides), and chat keeps clear of it, in a small and a full HD window.
 */
final class PhoneViewCheck {
    /** Height of capitals of phone text (GUI units); at least this many window pixels are needed to read them. */
    private static final float CAP_HEIGHT = 7, READABLE_PX = 6;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    PhoneViewCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx;
        this.check = check;
        this.log = log;
    }

    private PhoneHold.State state() { return ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()); }

    private void waitFor(BooleanSupplier cond, int maxTicks) {
        for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick();
    }

    private void show(String app) {
        ctx.runOnClient(c -> { if (app == null) PhoneOS.get().goHome(); else PhoneOS.get().open(app); PhoneOS.get().touch(); LiveScreen.markDirty(); });
    }

    void run() {
        int[] size = ctx.computeOnClient(c -> new int[]{c.getWindow().getWidth(), c.getWindow().getHeight()});
        ctx.runOnClient(c -> {
            Settings s = PhoneOS.get().settings();
            s.liveScreen = true; s.smoothEdges = true; s.phoneModel = "classic"; s.phoneCase = "none"; s.phoneColour = 0;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.player.setPitch(0);
            if (PhoneOS.get().locked()) PhoneOS.get().unlock(null);
        });
        ctx.setScreen(() -> null);
        for (int[] to : new int[][]{{854, 480}, {1920, 1080}}) {
            ctx.getInput().resizeWindow(to[0], to[1]);
            ctx.waitTicks(3);
            look(to[1] + "p");
        }
        everyApp();
        transition();
        frameCost();
        ctx.getInput().resizeWindow(size[0], size[1]);
        ctx.waitTicks(3);
        check.accept(state() == PhoneHold.State.HELD, "phone still held after the view checks");
    }

    private void look(String at) {
        if (state() == PhoneHold.State.STORED) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 30);
        check.accept(state() == PhoneHold.State.HELD, at + ": phone in the hand");
        show(null);
        ctx.runOnClient(c -> { for (int i = 1; i <= 4; i++) c.inGameHud.getChatHud().addMessage(Text.literal("<Alex> chat line " + i + ": the phone must not cover this text")); });
        ctx.waitTicks(8);
        float[] held = boxed(at + " held");
        float px = (held[3] - held[1]) * scale() / LiveScreenPolicy.H * CAP_HEIGHT;
        check.accept(px >= READABLE_PX, String.format("%s held: capitals about %.1f pixels high", at, px));
        ctx.takeScreenshot("craftphone-50-held-home-" + at);
        for (String app : new String[]{"settings", "calculator", "messages"}) {
            show(app);
            ctx.waitTicks(8);
            ctx.takeScreenshot("craftphone-51-held-" + app + "-" + at);
        }
        show(null);
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), 20);
        ctx.waitTicks(8);
        float[] raised = boxed(at + " raised");
        float w = ctx.computeOnClient(c -> c.getWindow().getScaledWidth()), h = ctx.computeOnClient(c -> c.getWindow().getScaledHeight());
        check.accept(raised[3] - raised[1] > h * 0.65f, String.format("%s raised: fills %.0f%% of the height", at, 100 * (raised[3] - raised[1]) / h));
        check.accept(raised[0] > w * 0.25f && raised[2] < w * 0.75f, String.format("%s raised: world visible left and right (phone from %.0f%% to %.0f%%)", at, 100 * raised[0] / w, 100 * raised[2] / w));
        ctx.takeScreenshot("craftphone-52-raised-home-" + at);
        show("settings");
        ctx.waitTicks(8);
        ctx.takeScreenshot("craftphone-53-raised-settings-" + at);
        show(null); // Escape inside an app only goes back
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
    }

    /** Screenshots of every app on the raised phone, to look at. */
    private void everyApp() {
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), 20);
        for (dev.craftphone.app.AppInfo app : dev.craftphone.app.AppRegistry.all()) {
            show(app.id());
            ctx.waitTicks(8);
            ctx.takeScreenshot("craftphone-55-raised-app-" + app.id());
        }
        show(null);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.HELD, 20);
    }

    private float scale() { return ctx.computeOnClient(c -> (float) c.getWindow().getScaleFactor()); }

    /** The phone's box; it must leave the hotbar (182 x 22 at the bottom centre) free. */
    private float[] boxed(String what) {
        float[] b = ctx.computeOnClient(c -> PhoneLayer.bounds());
        check.accept(b != null, what + ": phone in view");
        float w = ctx.computeOnClient(c -> c.getWindow().getScaledWidth()), h = ctx.computeOnClient(c -> c.getWindow().getScaledHeight());
        boolean clear = b[3] <= h - 22 || b[2] <= w / 2 - 91 || b[0] >= w / 2 + 91;
        check.accept(clear, String.format("%s: hotbar not covered (phone %.0f,%.0f to %.0f,%.0f of %.0fx%.0f)", what, b[0], b[1], b[2], b[3], w, h));
        return b;
    }

    /** Opening an app from the home screen passes through in-between pictures instead of switching at once. */
    private void transition() {
        show(null);
        ctx.waitTicks(10);
        show("calculator");
        ctx.waitTicks(1);
        boolean moving = ctx.computeOnClient(c -> dev.craftphone.ui.PhoneDisplay.live().moving());
        ctx.takeScreenshot("craftphone-54-opening-app");
        check.accept(moving, "opening an app is animated");
        ctx.waitTicks(12);
        check.accept(!ctx.computeOnClient(c -> dev.craftphone.ui.PhoneDisplay.live().moving()), "and comes to rest");
    }

    private void frameCost() {
        int cap = ctx.computeOnClient(c -> c.options.getMaxFps().getValue());
        boolean vsync = ctx.computeOnClient(c -> c.options.getEnableVsync().getValue());
        ctx.runOnClient(c -> { c.options.getMaxFps().setValue(260); c.options.getEnableVsync().setValue(false); }); // 260: unlimited
        for (boolean smooth : new boolean[]{false, true, false, true}) {
            ctx.runOnClient(c -> { PhoneOS.get().settings().smoothEdges = smooth; PhoneOS.get().touch(); });
            ctx.waitTicks(20);
            int fps = ctx.computeOnClient(c -> c.getCurrentFps());
            ctx.waitTicks(20);
            log.accept("PERF 1080p held, smooth edges " + (smooth ? "on: " : "off: ") + Math.max(fps, ctx.computeOnClient(c -> c.getCurrentFps())) + " fps");
        }
        ctx.runOnClient(c -> { c.options.getMaxFps().setValue(cap); c.options.getEnableVsync().setValue(vsync); });
    }
}
