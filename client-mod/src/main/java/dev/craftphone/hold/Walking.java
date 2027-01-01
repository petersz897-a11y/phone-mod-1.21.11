package dev.craftphone.hold;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.Window;

/**
 * Walking and looking around while the phone is open. Minecraft gives a screen every key, so the movement keys are read
 * here instead, except while the player types on the phone: then letters are letters.
 */
public final class Walking {
    private Walking() {}

    private static boolean walking, sneakDown, sprintDown;

    /** The phone is open in a world and nothing is being written, on the phone or in a web page. */
    public static boolean active() {
        MinecraftClient c = MinecraftClient.getInstance();
        return c.player != null && c.currentScreen instanceof PhoneScreen && !PhoneDisplay.live().typing();
    }

    private static final int STOPPED_TICKS = 20;  // standing still for this long, the player is using the phone again
    private static final double TURNED = 20;      // three degrees at once, more than a nudge of the mouse
    private static boolean onTheMove;
    private static int still;
    private static double turned;

    /** The player walks or looks around with the phone open. While the mouse turns the view it stays so until the pointer is back. */
    public static boolean onTheMove() { return onTheMove; }

    private static void follow(MinecraftClient c, boolean walks) {
        if (c.player == null || !(c.currentScreen instanceof PhoneScreen s)) { onTheMove = false; turned = 0; return; }
        if (walks || turned > TURNED) { onTheMove = true; still = 0; }
        else if (!s.lookingAround() && ++still > STOPPED_TICKS) onTheMove = false;
        if (s.lookingAround()) still = STOPPED_TICKS; // the pointer coming back means: back to the phone
        turned *= 0.8;
    }

    static void tick(MinecraftClient c) {
        GameOptions o = c.options;
        boolean now = active();
        follow(c, now && (held(c, o.forwardKey) || held(c, o.backKey) || held(c, o.leftKey) || held(c, o.rightKey)));
        // Another screen, or none, sets the keys itself.
        if (!now && !(walking && c.currentScreen instanceof PhoneScreen)) { walking = false; return; }
        //? if >=1.21.9
        if (now && !walking) KeyBinding.restoreToggleStates(); // opening the phone doesn't end a toggled sneak or sprint
        //? end
        for (KeyBinding k : new KeyBinding[]{o.forwardKey, o.backKey, o.leftKey, o.rightKey, o.jumpKey, o.sneakKey, o.sprintKey}) {
            boolean held = now && held(c, k);
            if (!toggles(o, k) && held != k.isPressed()) k.setPressed(held);
        }
        sneakDown = held(c, o.sneakKey);
        sprintDown = held(c, o.sprintKey);
        walking = now;
    }

    private static boolean toggles(GameOptions o, KeyBinding k) {
        return k == o.sneakKey && o.getSneakToggled().getValue() || k == o.sprintKey && o.getSprintToggled().getValue();
    }

    /** A key went down on the open phone: a toggled sneak or sprint flips with it, however short the press. Repeats don't count. */
    public static void keyPressed(KeyInput input) {
        GameOptions o = MinecraftClient.getInstance().options;
        if (!active()) return;
        if (o.sneakKey.matchesKey(input) && toggles(o, o.sneakKey) && !sneakDown) { sneakDown = true; o.sneakKey.setPressed(true); }
        if (o.sprintKey.matchesKey(input) && toggles(o, o.sprintKey) && !sprintDown) { sprintDown = true; o.sprintKey.setPressed(true); }
    }

    /** Whether a key pressed on the open phone moves the player. */
    public static boolean moves(KeyInput input) {
        GameOptions o = MinecraftClient.getInstance().options;
        return active() && (o.forwardKey.matchesKey(input) || o.backKey.matchesKey(input) || o.leftKey.matchesKey(input) || o.rightKey.matchesKey(input)
                || o.jumpKey.matchesKey(input) || o.sneakKey.matchesKey(input) || o.sprintKey.matchesKey(input));
    }

    private static boolean held(MinecraftClient c, KeyBinding k) {
        InputUtil.Key key = KeyBindingHelper.getBoundKeyOf(k);
        return key.getCategory() == InputUtil.Type.KEYSYM && !k.isUnbound() && InputUtil.isKeyPressed(c.getWindow(), key.getCode()); // mouse buttons are for the phone
    }

    /** The mouse was dragged beside the open phone, or moved while it turns the view, by this much in GUI units: turns the camera as far as the game itself would. */
    public static void look(double dx, double dy) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.player == null) return;
        Window w = c.getWindow();
        double s = c.options.getMouseSensitivity().getValue() * 0.6 + 0.2, k = s * s * s * 8 * w.getWidth() / w.getScaledWidth();
        turned += Math.hypot(dx, dy) * k;
        //? if >=1.21.9
        lookX += dx * k * (c.options.getInvertMouseX().getValue() ? -1 : 1);
        lookY += dy * k * (c.options.getInvertMouseY().getValue() ? -1 : 1);
        //? else
        //- lookX += dx * k;
        //- lookY += dy * k * (c.options.getInvertYMouse().getValue() ? -1 : 1);
        //? end
    }

    private static final double LOOK_MS = 45; // the camera follows the hand this softly
    private static double lookX, lookY;       // how far the camera still has to turn
    private static long lookedAt;

    /** One frame of the turning that {@link #look} asked for. */
    public static void glide() {
        long now = System.nanoTime();
        double ms = Math.min(100, (now - lookedAt) / 1e6);
        lookedAt = now;
        if (lookX == 0 && lookY == 0) return;
        var player = MinecraftClient.getInstance().player;
        boolean end = player == null || PhoneOS.get().settings().reducedMotion || Math.hypot(lookX, lookY) < 0.05;
        double part = end ? 1 : 1 - Math.exp(-ms / LOOK_MS);
        if (player != null) player.changeLookDirection(lookX * part, lookY * part);
        lookX *= 1 - part;
        lookY *= 1 - part;
    }
}
