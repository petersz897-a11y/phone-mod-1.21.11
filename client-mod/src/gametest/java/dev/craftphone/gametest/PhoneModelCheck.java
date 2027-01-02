package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.HeldPhoneRenderer;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.PhoneFeatureRenderer;
import dev.craftphone.render.PhoneMesh;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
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
            s.heldX = on ? HeldPhoneRenderer.restX() : 0; /* from the left hand to the middle */ s.heldY = on ? 0.135f : 0; s.heldZ = on ? 0.2f : 0; s.heldScale = on ? 0.98f : 1f; s.heldTilt = on ? 5 : 0;
            if (!on) HeldPhoneRenderer.inspectYaw = 0;
        });
    }

    private void shot(String name, float yaw) {
        ctx.runOnClient(c -> { HeldPhoneRenderer.inspectYaw = yaw; PhoneOS.get().touch(); });
        ctx.waitTicks(4);
        ctx.takeScreenshot(name);
        check.accept(ctx.computeOnClient(c -> {
            float[] b = dev.craftphone.render.PhoneLayer.bounds();
            float w = c.getWindow().getScaledWidth();
            return b != null && b[0] >= 0 && b[2] <= w;
        }), "nothing of the phone is cut off at the sides of " + name);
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
        cases();
        closeUp(false);
        check.accept(ctx.computeOnClient(c -> HeldPhoneRenderer.inspectYaw == 0), "inspection turn reset");

        // In the hand as played, then raised.
        style("classic", 0, "none");
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-45-held-classic");
        onScreen("held");
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        waitFor(() -> ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), 20);
        ctx.waitTicks(6);
        check.accept(ctx.computeOnClient(c -> LiveScreen.physical()), "raised phone still in physical mode with the new model");
        ctx.takeScreenshot("craftphone-46-raised-classic");
        onScreen("raised");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitFor(() -> state() == PhoneHold.State.HELD, 20);

        // Third person, camera in front and close: the back of the phone with its camera module faces it.
        //? if >=1.21.6
        double distance = ctx.computeOnClient(c -> c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).getBaseValue());
        //? end
        int fov = ctx.computeOnClient(c -> c.options.getFov().getValue());
        ctx.runOnClient(c -> {
            //? if >=1.21.6
            c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).setBaseValue(1.6); // older versions have a fixed distance
            //? end
            c.player.setPitch(-15); // looking up a little: the front camera looks down at the hand
            c.options.getFov().setValue(70);
            c.options.hudHidden = true;
            c.options.setPerspective(Perspective.THIRD_PERSON_FRONT);
        });
        check.accept(ctx.computeOnClient(c -> PhoneFeatureRenderer.holding(c.player) != null), "third person: the player is seen holding the phone (state " + state() + ")");
        for (String[] l : looks) {
            style(l[0], Integer.parseInt(l[1]), l[2]);
            ctx.waitTicks(4);
            ctx.takeScreenshot("craftphone-47-third-front-" + l[0]);
        }
        // Others see it the right way round: upright, screen towards the holder's face (back towards this camera).
        float[] pose = ctx.computeOnClient(c -> {
            Matrix4f mm = PhoneFeatureRenderer.lastPose;
            Vector3f up = mm.transformDirection(new Vector3f(0, 1, 0)).normalize(), screen = mm.transformDirection(new Vector3f(0, 0, 1)).normalize();
            Vec3d look = c.player.getRotationVector();
            return new float[]{up.y, (float) (screen.x * look.x + screen.y * look.y + screen.z * look.z)};
        });
        check.accept(pose[0] > 0.7f && pose[1] < -0.5f, String.format("third person: phone upright (up.y %.2f), screen faces the holder (%.2f)", pose[0], pose[1]));
        // Head turned (the body stays): the camera swings round to see the back and side of the phone at an angle.
        float yaw = ctx.computeOnClient(c -> c.player.getYaw());
        ctx.runOnClient(c -> { c.player.setYaw(yaw + 40); c.player.setHeadYaw(yaw + 40); });
        ctx.waitTicks(3);
        ctx.takeScreenshot("craftphone-47-third-front-oblique-rugged");
        ctx.runOnClient(c -> { c.player.setYaw(yaw); c.player.setHeadYaw(yaw); });
        ctx.runOnClient(c -> c.options.setPerspective(Perspective.THIRD_PERSON_BACK));
        style("classic", 0, "none");
        ctx.waitTicks(4);
        ctx.takeScreenshot("craftphone-48-third-back-classic");
        ctx.runOnClient(c -> {
            //? if >=1.21.6
            c.player.getAttributeInstance(EntityAttributes.CAMERA_DISTANCE).setBaseValue(distance);
            //? end
            c.options.getFov().setValue(fov);
            c.player.setPitch(0);
            c.options.hudHidden = false;
            c.options.setPerspective(Perspective.FIRST_PERSON);
        });

        measure();
        log.accept("phone model checks done");
    }

    /** Every case with its own picture or the player's skin: from behind, and what stands out of it from the front and the side. */
    private void cases() {
        ctx.runOnClient(c -> PhoneOS.get().settings().heldScale = 0.8f); // room for what hangs beside it
        for (PhoneCosmetics.Case k : PhoneCosmetics.CASES) {
            if (!k.picture() && !k.skin()) continue;
            style("classic", 9, k.id());
            if (k.picture()) waitFor(() -> ctx.computeOnClient(c -> dev.craftphone.render.PhoneTextures.casePicture(k.id()) != null), 60);
            shot("craftphone-49-case-" + k.id() + "-back", 180);
            shot("craftphone-49-case-" + k.id() + "-front", 20);
            shot("craftphone-49-case-" + k.id() + "-side", 320);
        }
        for (PhoneCosmetics.Model m : PhoneCosmetics.MODELS) for (String k : new String[]{"skin", "dog"}) { style(m.id(), 3, k); shot("craftphone-49-case-" + k + "-on-" + m.id(), 200); }
    }

    /** A dark page (Settings: the wallpapers are bright) is really in the picture where the phone should be: with shaders it once was somewhere else. */
    private void onScreen(String how) {
        ctx.runOnClient(c -> { PhoneOS.get().open("settings"); PhoneOS.get().touch(); });
        ctx.waitTicks(20);
        java.nio.file.Path picture = ctx.takeScreenshot("craftphone-46-dark-page-" + how);
        float[] b = ctx.computeOnClient(c -> dev.craftphone.render.PhoneLayer.bounds());
        double k = ctx.computeOnClient(c -> (double) c.getWindow().getScaleFactor());
        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(picture.toFile());
            double w = (b[2] - b[0]) * k, h = (b[3] - b[1]) * k;
            int dark = 0, all = 0;
            for (int y = (int) (b[1] * k + h * 0.2); y < b[1] * k + h * 0.8; y += 2) for (int x = (int) (b[0] * k + w * 0.2); x < b[0] * k + w * 0.8; x += 2) {
                int p = img.getRGB(x, y);
                all++;
                if (Math.max(p >> 16 & 255, Math.max(p >> 8 & 255, p & 255)) < 80) dark++;
            }
            check.accept(dark > all * 0.15, // some shader packs make the page glow; elsewhere it was 4%
                     "the " + how + " phone is seen where it should be (" + dark * 100 / all + "% of its place is the dark page)");
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        ctx.runOnClient(c -> { PhoneOS.get().goHome(); PhoneOS.get().touch(); });
        ctx.waitTicks(20);
    }

    /** Frame cost of the held phone (mesh, plus the live screen when on) against the phone in the pocket. */
    private void measure() {
        style("rugged", 7, "carbon"); // the largest mesh
        // In turns, and the fastest round of each: other work on the computer only ever makes a frame slower, by tenths of a millisecond.
        // Five rounds are sometimes all disturbed; then up to ten more, which can't hide a phone that is really slow.
        java.util.List<java.util.List<double[]>> rounds = java.util.List.of(new java.util.ArrayList<>(), new java.util.ArrayList<>(), new java.util.ArrayList<>());
        double[] stored, heldOff, heldOn;
        do {
            for (int i = 0; i < 5; i++) { rounds.get(0).add(sample(false, false)); rounds.get(1).add(sample(true, false)); rounds.get(2).add(sample(true, true)); }
            rounds.forEach(k -> k.sort(java.util.Comparator.comparingDouble(s -> s[1])));
            stored = rounds.get(0).get(0); heldOff = rounds.get(1).get(0); heldOn = rounds.get(2).get(0);
        } while (heldOff[1] >= stored[1] + 0.5 && rounds.get(0).size() < 15);
        style("classic", 0, "none");
        log.accept("PERF all rounds, ms/frame (stored, held, held live): " + rounds.stream().map(k -> k.stream().map(s -> String.format("%.3f", s[1])).toList()).toList());
        log.accept(String.format("PERF phone stored          : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", stored[0], stored[1], stored[2]));
        log.accept(String.format("PERF held, live screen off : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", heldOff[0], heldOff[1], heldOff[2]));
        log.accept(String.format("PERF held, live screen on  : %.0f frames, %.3f ms/frame render CPU, %.1f FPS wall", heldOn[0], heldOn[1], heldOn[2]));
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(heldOff[1] < stored[1] + 0.5, String.format("the phone mesh costs little: %.3f ms vs %.3f ms per frame", heldOff[1], stored[1]));
    }

    /** {frames, avg render CPU ms (refreshes excluded), wall FPS} over 60 ticks. */
    private double[] sample(boolean held, boolean live) {
        ctx.runOnClient(c -> { PhoneOS.get().settings().liveScreen = live; PhoneOS.get().touch(); });
        boolean isHeld = state() != PhoneHold.State.STORED;
        if (held != isHeld) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        waitFor(() -> (state() == PhoneHold.State.HELD) == held && (state() == PhoneHold.State.STORED) != held, 30);
        ctx.waitTicks(20);
        ctx.runOnClient(c -> LiveScreen.resetStats());
        long t0 = System.nanoTime();
        for (int i = 0; i < 3; i++) { ctx.runOnClient(c -> PhoneOS.get().touch()); ctx.waitTicks(20); }
        double seconds = (System.nanoTime() - t0) / 1e9;
        double[] s = ctx.computeOnClient(c -> LiveScreen.stats());
        ctx.runOnClient(c -> PhoneOS.get().settings().liveScreen = true);
        return new double[]{s[0], s[1], s[0] / seconds};
    }
}
