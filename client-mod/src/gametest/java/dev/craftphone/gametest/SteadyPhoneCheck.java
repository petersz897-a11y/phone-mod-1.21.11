package dev.craftphone.gametest;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.PhoneLayer;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.function.BiConsumer;

/** The phone stays where it is while the player turns and walks, and the player can walk and look around while using it. */
final class SteadyPhoneCheck {
    private static final float STILL_PX = 1; // window pixels
    private static float lastYaw, biggestTurn;
    private static final float[] SEEN = new float[4]; // smallest and largest x and y of the phone's top left corner
    private static boolean recording, registered;

    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;

    SteadyPhoneCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.check = check; }

    /** How far the phone wandered in the window, in pixels, over every frame drawn while the action ran. */
    private float wander(Runnable action) {
        ctx.runOnClient(c -> { SEEN[0] = SEEN[2] = Float.MAX_VALUE; SEEN[1] = SEEN[3] = -Float.MAX_VALUE; recording = true; });
        action.run();
        return ctx.computeOnClient(c -> { recording = false; return Math.max(SEEN[1] - SEEN[0], SEEN[3] - SEEN[2]); });
    }

    private void turn() {
        for (int i = 0; i < 24; i++) {
            int tick = i;
            ctx.runOnClient(c -> c.player.changeLookDirection(tick < 12 ? 120 : -90, tick % 12 < 6 ? 30 : -30)); // as the mouse does
            ctx.waitTick();
        }
        ctx.waitTicks(10);
    }

    private float[] bounds() { return ctx.computeOnClient(c -> PhoneLayer.bounds()); }
    private static double apart(float[] a, float[] b) { return Math.max(Math.hypot(a[0] - b[0], a[1] - b[1]), Math.hypot(a[2] - b[2], a[3] - b[3])); }

    private Vec3d pos() { return ctx.computeOnClient(c -> c.player.getEntityPos()); }
    private double walk(int key) {
        Vec3d from = pos();
        ctx.getInput().holdKeyFor(key, 20);
        ctx.waitTicks(10);
        Vec3d to = pos();
        return Math.hypot(to.x - from.x, to.z - from.z);
    }

    private void still(String what, float px) { check.accept(px >= 0 && px < STILL_PX, String.format("%s: the phone stays still (moved %.2f px)", what, px)); }

    void run() {
        ctx.runOnClient(c -> {
            if (!registered) HudElementRegistry.addLast(Identifier.of("craftphone-gametest", "steady"), (d, t) -> {
                float[] b = PhoneLayer.bounds();
                float yaw = c.player.getYaw();
                if (recording) biggestTurn = Math.max(biggestTurn, Math.abs(yaw - lastYaw));
                lastYaw = yaw;
                if (!recording || b == null) return;
                float s = c.getWindow().getScaleFactor();
                SEEN[0] = Math.min(SEEN[0], b[0] * s); SEEN[1] = Math.max(SEEN[1], b[0] * s);
                SEEN[2] = Math.min(SEEN[2], b[1] * s); SEEN[3] = Math.max(SEEN[3], b[1] * s);
            });
            registered = true;
            PhoneOS os = PhoneOS.get();
            os.settings().liveScreen = true;
            c.options.setPerspective(Perspective.FIRST_PERSON);
            c.options.getBobView().setValue(true);
            if (os.locked()) os.unlock(null);
            os.goHome();
            c.player.setPitch(0);
        });
        ctx.setScreen(() -> null);
        if (ctx.computeOnClient(c -> HeldPhoneController.get().hold().state()) == PhoneHold.State.STORED) ctx.getInput().pressKey(HeldPhoneController.get().holdKey());
        ctx.waitTicks(40);
        still("in the hand, turning", wander(this::turn));
        double[] far = {0};
        still("in the hand, walking", wander(() -> far[0] = walk(GLFW.GLFW_KEY_W)));
        check.accept(far[0] > 2, String.format("walked with the phone in the hand (%.1f blocks)", far[0]));

        float[] hand = bounds();
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        ctx.waitTicks(40);
        check.accept(ctx.computeOnClient(c -> c.currentScreen instanceof PhoneScreen), "the phone is open");
        float[] front = bounds();
        check.accept(apart(hand, front) > 50, "open, it is in front of the player");
        ctx.getInput().holdKey(GLFW.GLFW_KEY_W);
        TwoClients.settled(ctx);
        check.accept(apart(hand, bounds()) < 2, String.format("walking takes it down to where it is held (%.2f off)", apart(hand, bounds())));
        float open = wander(() -> { Vec3d from = pos(); ctx.waitTicks(20); far[0] = from.distanceTo(pos()); });
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_W);
        check.accept(far[0] > 2, String.format("walking while the phone is open (%.1f blocks)", far[0]));
        still("open, walking", open);
        ctx.waitTicks(60);
        check.accept(apart(front, bounds()) < 2, String.format("standing still brings it back in front (%.2f off)", apart(front, bounds())));
        check.accept(ctx.computeOnClient(c -> PhoneOS.get().currentApp() == null), "walking doesn't start a search on the home screen");
        jumpAndSneak();
        useWhileWalking();
        lookAround();
        typing();
        ctx.setScreen(() -> null);
        ctx.waitTicks(30);
    }

    private boolean sneaking() { ctx.waitTicks(3); return ctx.computeOnClient(c -> c.player.isSneaking()); }

    private void jumpAndSneak() {
        double ground = pos().y;
        ctx.getInput().holdKeyFor(GLFW.GLFW_KEY_SPACE, 3);
        check.accept(pos().y > ground + 0.2, "jumping while the phone is open");
        ctx.waitTicks(20);
        ctx.getInput().holdKey(GLFW.GLFW_KEY_LEFT_SHIFT);
        boolean held = sneaking();
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_LEFT_SHIFT);
        check.accept(held && !sneaking(), "sneaking for as long as the key is held");
        ctx.runOnClient(c -> c.options.getSneakToggled().setValue(true));
        ctx.setScreen(() -> null);
        ctx.waitTicks(30);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_LEFT_SHIFT);
        boolean before = sneaking();
        ctx.getInput().pressKey(HeldPhoneController.get().interactKey());
        ctx.waitTicks(40);
        check.accept(before && sneaking(), "a toggled sneak goes on when the phone opens");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_LEFT_SHIFT);
        check.accept(!sneaking(), "and ends with the next press");
        ctx.runOnClient(c -> c.options.getSneakToggled().setValue(false));
    }

    private void click(String label) {
        TwoClients.settled(ctx);
        double scale = ctx.computeOnClient(c -> c.getWindow().getScaleFactor());
        Rect r = ctx.computeOnClient(c -> PhoneScreen.buttonOnScreen(label));
        check.accept(r != null, "found on the phone: " + label);
        ctx.getInput().setCursorPos((r.cx() + 0.5) * scale, (r.cy() + 0.5) * scale);
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        ctx.waitTicks(3);
    }

    private void useWhileWalking() {
        ctx.runOnClient(c -> PhoneOS.get().open("notes"));
        ctx.waitTicks(10);
        ctx.getInput().holdKey(GLFW.GLFW_KEY_S);
        ctx.waitTicks(5);
        Vec3d from = pos();
        ctx.takeScreenshot("craftphone-90-open-walking");
        click("+ New");
        check.accept(from.distanceTo(pos()) > 0.3, "a button is pressed while walking");
        ctx.waitTicks(15); // the new note took the keyboard: S is a letter now
        Vec3d stopped = pos();
        ctx.waitTicks(10);
        check.accept(stopped.distanceTo(pos()) < 0.05, "typing stops the walk, although the key is still down");
        ctx.getInput().releaseKey(GLFW.GLFW_KEY_S);
    }

    private void typing() {
        ctx.runOnClient(c -> PhoneOS.get().open("notes"));
        ctx.waitTicks(10);
        ctx.takeScreenshot("craftphone-91-open-notes");
        click("+ New");
        double far = walk(GLFW.GLFW_KEY_W);
        ctx.getInput().typeChars("was wide awake");
        ctx.waitTicks(5);
        check.accept(far < 0.05, String.format("letters typed on the phone don't walk (%.2f blocks)", far));
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // leave the text
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // save
        ctx.waitTicks(3);
        check.accept(ctx.computeOnClient(c -> dev.craftphone.apps.NotesApp.store().get().notes.stream().anyMatch(n -> n.text.contains("was wide awake"))), "the note has every letter");
        ctx.runOnClient(c -> dev.craftphone.apps.NotesApp.store().get().notes.removeIf(n -> n.text.contains("was wide awake")));
    }

    private void lookAround() {
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE); // out of the text field
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitTicks(3);
        ctx.waitTicks(60);
        ctx.getInput().setCursorPos(60, 200);
        ctx.waitTick();
        ctx.getInput().holdMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        for (int i = 0; i < 30; i++) { ctx.getInput().moveCursor(10, 0); ctx.waitTick(); } // takes it down to the hand
        ctx.waitTicks(10);
        float yaw = ctx.computeOnClient(c -> c.player.getYaw());
        ctx.runOnClient(c -> biggestTurn = 0);
        still("open, looking around", wander(() -> {
            for (int i = 0; i < 10; i++) { ctx.getInput().moveCursor(10, 0); ctx.waitTick(); }
            ctx.getInput().releaseMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            ctx.waitTicks(10);
        }));
        float turned = ctx.computeOnClient(c -> c.player.getYaw()) - yaw;
        check.accept(turned > 5, String.format("dragging beside the phone turns the camera (%.1f degrees)", turned));
        if (!CraftPhoneClientGameTest.NO_GPU) check.accept(biggestTurn < turned / 15, String.format("in one glide, not in ten jerks (biggest step %.2f degrees)", biggestTurn));
    }
}
