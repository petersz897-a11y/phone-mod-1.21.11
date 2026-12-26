package dev.craftphone.hold;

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

    /** The phone is open in a world and no text field or web page has the keyboard. */
    public static boolean active() {
        MinecraftClient c = MinecraftClient.getInstance();
        return c.player != null && c.currentScreen instanceof PhoneScreen && !PhoneDisplay.live().typing();
    }

    static void tick(MinecraftClient c) {
        GameOptions o = c.options;
        boolean now = active();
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

    private static boolean held(MinecraftClient c, KeyBinding k) {
        InputUtil.Key key = KeyBindingHelper.getBoundKeyOf(k);
        return key.getCategory() == InputUtil.Type.KEYSYM && !k.isUnbound() && InputUtil.isKeyPressed(c.getWindow(), key.getCode()); // mouse buttons are for the phone
    }

    /** The mouse was dragged beside the open phone, by this much in GUI units: turns the camera as far as the game itself would. */
    public static void look(double dx, double dy) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.player == null) return;
        Window w = c.getWindow();
        double s = c.options.getMouseSensitivity().getValue() * 0.6 + 0.2, k = s * s * s * 8 * w.getWidth() / w.getScaledWidth();
        //? if >=1.21.9
        c.player.changeLookDirection(dx * k * (c.options.getInvertMouseX().getValue() ? -1 : 1), dy * k * (c.options.getInvertMouseY().getValue() ? -1 : 1));
        //? else
        //- c.player.changeLookDirection(dx * k, dy * k * (c.options.getInvertYMouse().getValue() ? -1 : 1));
        //? end
    }
}
