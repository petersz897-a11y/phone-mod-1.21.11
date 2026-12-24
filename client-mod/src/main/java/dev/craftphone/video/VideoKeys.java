package dev.craftphone.video;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

/**
 * In-game call keys, usable with the phone put away: quick mute (N; Y with Simple Voice Chat), camera on/off (B), and hang up by holding J
 * for {@link #HOLD_MS} (a tap does nothing, so a stray key press never ends a call). Keys only act during gameplay.
 */
public final class VideoKeys {
    public static final long HOLD_MS = 1000;
    private static KeyBinding mute, camera, hangUp;
    private static long holdStart;

    private VideoKeys() {}

    static void register(KeyBinding.Category category) {
        mute = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.call_mute", InputUtil.Type.KEYSYM, CraftPhoneClient.SVC_KEYS ? GLFW.GLFW_KEY_Y : GLFW.GLFW_KEY_N, category));
        camera = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.call_camera", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_B, category));
        hangUp = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.call_hang_up", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
    }

    static void tick(CallManager cm) {
        if (mute == null) return;
        boolean inCall = cm.state() == CallManager.State.IN_CALL || cm.state() == CallManager.State.OUTGOING;
        while (mute.wasPressed()) if (inCall) cm.toggleMute();
        while (camera.wasPressed()) if (inCall && cm.video()) VideoCalls.get().toggleCamera();
        if (inCall && hangUp.isPressed()) {
            if (holdStart == 0) holdStart = System.currentTimeMillis();
            else if (System.currentTimeMillis() - holdStart >= HOLD_MS) { holdStart = 0; cm.hangUp(); }
        } else holdStart = 0;
    }

    /** 0..1 progress of a hang-up hold in progress, 0 if none (shown on the HUD). */
    public static float hangUpProgress() { return holdStart == 0 ? 0 : Math.min(1f, (System.currentTimeMillis() - holdStart) / (float) HOLD_MS); }

    public static String keyName(String which) {
        KeyBinding k = switch (which) { case "mute" -> mute; case "camera" -> camera; default -> hangUp; };
        return k == null ? "?" : k.getBoundKeyLocalizedText().getString();
    }
}
