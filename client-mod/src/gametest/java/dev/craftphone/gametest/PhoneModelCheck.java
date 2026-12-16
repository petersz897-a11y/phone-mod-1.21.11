package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.HeldPhoneRenderer;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.PhoneMesh;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.attribute.EntityAttributes;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The 3D phone model up close: every model and case from the front, back and side in first person (the held phone is
 * turned with {@link HeldPhoneRenderer#inspectYaw}), raised, and in third person from the front (showing the back and
 * camera module), plus the frame cost of drawing it.
 */
final class PhoneModelCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;

    PhoneModelCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx;
        this.check = check;
        this.log = log;
    }

    private PhoneHold.State state() { return ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()); }

    private void waitFor(BooleanSupplier cond, int maxTicks) {
        for (int i = 0; i < maxTicks && !cond.getAsBoolean(); i++) ctx.waitTick();
    }

    private void style(String model, int colour, String phoneCase) {
        ctx.runOnClient(c -> { Settings s = PhoneOS.get().settings(); s.phoneModel = model; s.phoneColour = colour; s.phoneCase = phoneCase; PhoneOS.get().touch(); });
    }

    /** Moves the held phone close to the camera, centred, upright. */
    private void closeUp(boolean on) {
        ctx.runOnClient(c -> {
            Settings s = PhoneOS.get().settings();
            s.heldX = on ? -0.27f : 0; s.heldY = on ? 0.16f : 0; s.heldZ = on ? 0.2f : 0; s.heldScale = on ? 1.5f : 1f; s.heldTilt = on ? 10 : 0;
            if (!on) HeldPhoneRenderer.inspectYaw = 0;
        });
    }

    private void shot(String name, float yaw) {
        ctx.runOnClient(c -> { HeldPhoneRenderer.inspectYaw = yaw; PhoneOS.get().touch(); });
        ctx.waitTicks(4);
        ctx.takeScreenshot(name);
    }

    void run() {
        ctx.runOnClient(c -> {
            Settings s = PhoneOS.get().settings();
            s.liveScreen = true; s.alwaysOnDisplay = false;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.player.setPitch(0);
            if (PhoneOS.get().locked()) PhoneOS.get().unlock(null);
            PhoneOS.get().goHome();
            PhoneOS.get().touch();
        });
        ctx.setScreen(() -> null);
        if (state() == PhoneHold.State.STORED) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> state() == PhoneHold.State.HELD, 30);
        check.accept(state() == PhoneHold.State.HELD, "phone held for the model checks");
        for (PhoneCosmetics.Model m : PhoneCosmetics.MODELS) log.accept("MESH " + m.id() + ": " + PhoneMesh.of(m).vertexCount() + " vertices");

        // Every model up close: front (live screen), back (camera module, logo) and side (buttons, frame, port).
        String[][] looks = {{"classic", "0", "none"}, {"slim", "3", "leather"}, {"mini", "6", "grid"}, {"rugged", "7", "carbon"}};
        closeUp(true);
        for (int i = 0; i < looks.length; i++) {
            String[] l = looks[i];
            style(l[0], Integer.parseInt(l[1]), l[2]);
            String base = "craftphone-4" + i + "-" + l[0];
            shot(base + "-a-front", 0);
            shot(base + "-b-back", 200);
            shot(base + "-c-side", 105);
            shot(base + "-d-edge", 250);
        }
        // The other cases on the back of the classic model.
        String[][] cases = {{"stripes", "2"}, {"sparkle", "8"}, {"plain", "9"}};
        for (String[] k : cases) {
            style("classic", Integer.parseInt(k[1]), k[0]);
            shot("craftphone-44-case-" + k[0], 200);
        }
        closeUp(false);
        check.accept(ctx.computeOnClient(c -> HeldPhoneRenderer.inspectYaw == 0), "inspection turn reset");

        // In the hand as played, then raised.
        style("classic", 0, "none");
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-45-held-classic");
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), 20);
        ctx.waitTicks(6);
        check.accept(ctx.computeOnClient(c -> LiveScreen.physical()), "raised phone still in physical mode with the new model");
        ctx.takeScreenshot("craftphone-46-raised-classic");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.HELD, 20);

        // Third person, camera in front and close: the back of the phone with its camera module faces it.
        double distance = ctx.computeOnClient(c -> c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).getBaseValue());
        ctx.runOnClient(c -> {
            c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).setBaseValue(1.4);
            c.player.setPitch(-20);
            c.options.setPerspective(Perspective.THIRD_PERSON_FRONT);
        });
        for (String[] l : looks) {
            style(l[0], Integer.parseInt(l[1]), l[2]);
            ctx.waitTicks(4);
            ctx.takeScreenshot("craftphone-47-third-front-" + l[0]);
        }
        ctx.runOnClient(c -> { c.options.setPerspective(Perspective.THIRD_PERSON_BACK); c.player.setPitch(20); });
        style("classic", 0, "none");
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-48-third-back-classic");
        ctx.runOnClient(c -> {
            c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).setBaseValue(distance);
            c.player.setPitch(0);
            c.options.setPerspective(Perspective.FIRST_PERSON);
        });

        measure();
        log.accept("phone model checks done");
    }

    /** Frame cost of the held phone (mesh, plus the live screen when on) against the phone in the pocket. */
    private void measure() {
        style("rugged", 7, "carbon"); // the largest mesh
        double[] stored = sample(false, false), heldOff = sample(true, false), heldOn = sample(true, true);
        style("classic", 0, "none");
        log.accept(String.format("PERF phone stored          : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", stored[0], stored[1], stored[2]));
        log.accept(String.format("PERF held, live screen off : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", heldOff[0], heldOff[1], heldOff[2]));
        log.accept(String.format("PERF held, live screen on  : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", heldOn[0], heldOn[1], heldOn[2]));
        check.accept(heldOff[1] < stored[1] + 0.5, String.format("the phone mesh costs little: %.3f ms vs %.3f ms per frame", heldOff[1], stored[1]));
    }

    /** {frames, avg render CPU ms (refreshes excluded), wall FPS} over 200 ticks. */
    private double[] sample(boolean held, boolean live) {
        ctx.runOnClient(c -> { PhoneOS.get().settings().liveScreen = live; PhoneOS.get().touch(); });
        boolean isHeld = state() != PhoneHold.State.STORED;
        if (held != isHeld) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> (state() == PhoneHold.State.HELD) == held && (state() == PhoneHold.State.STORED) != held, 30);
        ctx.waitTicks(20);
        ctx.runOnClient(c -> LiveScreen.resetStats());
        long t0 = System.nanoTime();
        for (int i = 0; i < 10; i++) { ctx.runOnClient(c -> PhoneOS.get().touch()); ctx.waitTicks(20); }
        double seconds = (System.nanoTime() - t0) / 1e9;
        double[] s = ctx.computeOnClient(c -> LiveScreen.stats());
        ctx.runOnClient(c -> PhoneOS.get().settings().liveScreen = true);
        return new double[]{s[0], s[1], s[0] / seconds};
    }
}
