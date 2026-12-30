package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.PhoneLayer;
import dev.craftphone.ui.HomeScreen;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;

/**
 * The interface in motion, in the raised phone: apps grow out of their icon and shrink back into it, pages follow the
 * mouse. What is still moving never swallows a click, everything comes to rest, and reduced motion switches it all off.
 */
final class AnimationCheck {
    private static final int REST_TICKS = 40;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;

    AnimationCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.check = check; }

    void run() {
        ctx.runOnClient(c -> {
            PhoneOS os = PhoneOS.get();
            if (os.locked()) os.unlock(null);
            os.goHome();
            os.settings().reducedMotion = false;
            HeldPhoneController.get().open();
        });
        for (int i = 0; i < 60 && !ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen); i++) ctx.waitTick();
        ctx.waitTicks(20);
        apps();
        pages();
        reducedMotion();
        ctx.setScreen(() -> null);
        ctx.waitTicks(30);
        ctx.runOnClient(c -> { if (HeldPhoneController.get().hold().state() == PhoneHold.State.HELD) HeldPhoneController.get().toggleHeld(); }); // where an earlier check left it
        ctx.waitTicks(30); // back in the pocket
        film("7-taken-out", () -> HeldPhoneController.get().toggleHeld());
        if (!CraftPhoneClientGameTest.NO_GPU) samples();
        film("8-put-away", () -> HeldPhoneController.get().toggleHeld());
    }

    private void samples() {
        check.accept(ctx.computeOnClient(c -> PhoneLayer.samplesPerPixel()) == 16, "sixteen samples per pixel smooth the phone's edges");
        int cap = ctx.computeOnClient(c -> c.options.getMaxFps().getValue());
        ctx.runOnClient(c -> c.options.getMaxFps().setValue(30));
        ctx.waitTicks(60);
        String now = ctx.computeOnClient(c -> String.format(" (%d samples, %.1f ms per picture)", PhoneLayer.samplesPerPixel(), LiveScreen.frameMsEma()));
        check.accept(ctx.computeOnClient(c -> PhoneLayer.samplesPerPixel()) == 4, "a slow game goes back to four" + now);
        ctx.runOnClient(c -> c.options.getMaxFps().setValue(cap));
        ctx.waitTicks(20);
    }

    /** Pictures of the hand every tenth of a second, to look at. */
    private void film(String name, Runnable start) {
        ctx.runOnClient(c -> start.run());
        for (int i = 0; i < 6; i++) { ctx.waitTicks(2); ctx.takeScreenshot("99-anim-" + name + "-" + i); }
        ctx.waitTicks(20);
    }

    private void apps() {
        point("app:notes");
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
        ctx.takeScreenshot("99-anim-1-icon-pressed");
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        check.accept("notes".equals(current()) && moving(), "a tapped app is open at once, and grows out of its icon");
        ctx.takeScreenshot("99-anim-2-app-growing");
        check.accept(rests(), "and comes to rest");
        ctx.takeScreenshot("99-anim-3-app-open");

        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(3);
        check.accept(current() == null && moving(), "it shrinks back into its icon");
        ctx.takeScreenshot("99-anim-4-app-shrinking");
        point("app:settings");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTick();
        check.accept("settings".equals(current()), "the next app can be tapped while the last one is still shrinking");
        ctx.waitTicks(1);
        ctx.runOnClient(c -> PhoneOS.get().goHome()); // Escape would only leave the page of Settings that an earlier check opened
        ctx.waitTicks(1);
        check.accept(current() == null, "and left again before it has filled the screen");
        check.accept(rests(), "the home screen comes to rest");
    }

    private void pages() {
        Rect left = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("app:phone")), right = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen("app:discover"));
        double step = (left.cx() - right.cx()) * scale() / 5;
        int pages = ctx.computeOnClient(c -> HomeScreen.last().pages());
        point("app:discover");
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        for (int i = 0; i < 6; i++) { ctx.getInput().moveCursor(step, 0); ctx.waitTick(); }
        ctx.waitTicks(2);
        ctx.takeScreenshot("99-anim-5-page-follows-mouse");
        check.accept(ctx.computeOnClient(c -> HomeScreen.last().page()) == 0, "the page only changes when the mouse lets go");
        ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(2);
        check.accept(ctx.computeOnClient(c -> HomeScreen.last().page()) == Math.min(1, pages - 1) && current() == null, "a swipe turns the page and opens nothing");
        check.accept(rests(), "the pages come to rest");
        ctx.takeScreenshot("99-anim-6-second-page");
        ctx.getInput().scroll(1);
        ctx.waitTicks(2);
        check.accept(ctx.computeOnClient(c -> HomeScreen.last().page()) == 0, "the wheel turns it back");
        rests();
    }

    private void reducedMotion() {
        ctx.runOnClient(c -> PhoneOS.get().settings().reducedMotion = true);
        point("app:notes");
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(4); // the tap itself is shown for a moment
        check.accept("notes".equals(current()) && !moving(), "with reduced motion the app is simply there");
        ctx.runOnClient(c -> { PhoneOS.get().goHome(); PhoneOS.get().settings().reducedMotion = false; });
        ctx.waitTicks(2);
    }

    private void point(String mark) {
        Rect r = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen(mark));
        ctx.getInput().setCursorPos(r.cx() * scale(), r.cy() * scale());
        ctx.waitTicks(2);
    }

    private boolean rests() {
        for (int i = 0; i < REST_TICKS; i++) { ctx.waitTick(); if (!moving()) return true; }
        return false;
    }

    private boolean moving() { return ctx.computeOnClient(c -> PhoneDisplay.live().moving()); }
    private String current() { return ctx.computeOnClient(c -> PhoneOS.get().currentId()); }
    private double scale() { return ctx.computeOnClient(c -> (double) c.getWindow().getScaleFactor()); }
}
