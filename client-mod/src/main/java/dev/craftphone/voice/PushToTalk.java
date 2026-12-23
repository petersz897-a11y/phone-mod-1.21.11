package dev.craftphone.voice;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import net.minecraft.client.gui.screen.ingame.BookSigningScreen;
import net.minecraft.client.gui.screen.option.KeybindsScreen;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * Push-to-talk that works with any screen open, including the phone. Minecraft only updates key bindings during
 * gameplay, so the bound key's physical state is read from GLFW every client tick instead. Ignored while text is being
 * typed (phone text fields, chat, signs, books, the controls screen, any focused text field) and, if the player
 * chooses, while other non-CraftPhone screens are open. Hold or toggle mode.
 */
public final class PushToTalk {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");

    /** Microphone state shown by the HUD indicator and the call screen. */
    public enum MicState { IDLE, TALKING, MUTED, UNAVAILABLE }

    /** Hold/toggle state machine, fed one "is the key down (and allowed)" sample per tick. */
    static final class Latch {
        private boolean on, wasDown;
        /** @param tapped a press happened since the last sample (it may already be released again) */
        boolean update(boolean toggleMode, boolean down, boolean tapped) {
            if (toggleMode) { if (tapped || down && !wasDown) on = !on; }
            else on = down || tapped;
            wasDown = down;
            return on;
        }
        void reset() { on = false; wasDown = false; }
    }

    private static KeyBinding key;
    private static final Latch latch = new Latch();
    private static volatile boolean talking, tapped;
    private static String conflict;
    private static boolean conflictChecked;

    private PushToTalk() {}

    public static void init(KeyBinding binding) { key = binding; }

    /** A press event of the bound key or button (from the input mixins), so taps shorter than a tick count. */
    public static void notePress() { tapped = true; }
    public static KeyBinding key() { return key; }

    /** Read by the audio capture thread: is the player allowed to talk right now (only meaningful when push-to-talk is on). */
    public static boolean talking() { return talking; }

    public static MicState micState(CallManager calls) {
        AudioEngine e = calls.engine();
        if (e != null) return micState(e.micAvailable(), calls.muted(), e.transmitting());
        // Simple Voice Chat owns the microphone: we know both mutes and our push-to-talk, not whether it hears speech.
        return micState(true, calls.muted() || Boolean.TRUE.equals(dev.craftphone.svc.SvcStatus.clientMuted), PhoneOS.get().settings().pushToTalk && talking);
    }

    static MicState micState(boolean micAvailable, boolean muted, boolean transmitting) {
        if (!micAvailable) return MicState.UNAVAILABLE;
        if (muted) return MicState.MUTED;
        return transmitting ? MicState.TALKING : MicState.IDLE;
    }

    public static void tick(MinecraftClient client) {
        Settings s = PhoneOS.get().settings();
        if (!conflictChecked && client.options != null) { conflictChecked = true; checkConflict(client); }
        if (!s.pushToTalk || key == null || client.getWindow() == null) { latch.reset(); talking = false; tapped = false; return; }
        boolean allowed = !suppressed(client.currentScreen, s.pushToTalkInOtherScreens);
        boolean tap = tapped;
        tapped = false;
        talking = latch.update("toggle".equals(s.pushToTalkMode), allowed && physicallyDown(client), allowed && tap);
    }

    /** The bound key or mouse button, straight from GLFW (works whatever screen is open). */
    static boolean physicallyDown(MinecraftClient client) {
        InputUtil.Key bound = KeyBindingHelper.getBoundKeyOf(key);
        if (bound == null || bound.equals(InputUtil.UNKNOWN_KEY)) return false;
        return switch (bound.getCategory()) {
            case MOUSE -> GLFW.glfwGetMouseButton(client.getWindow().getHandle(), bound.getCode()) == GLFW.GLFW_PRESS;
            case KEYSYM -> InputUtil.isKeyPressed(client.getWindow(), bound.getCode());
            default -> false;
        };
    }

    /** True while the player is typing somewhere, or (optionally) while a non-CraftPhone screen is open. */
    static boolean suppressed(Screen screen, boolean allowInOtherScreens) {
        if (screen == null) return false;
        if (screen instanceof PhoneScreen) return PhoneDisplay.live().typing();
        if (screen instanceof dev.craftphone.browser.BrowserFullScreen f) return f.typing(); // typing into a full-screen web page
        if (screen instanceof ChatScreen || screen instanceof AbstractSignEditScreen || screen instanceof BookEditScreen
                || screen instanceof BookSigningScreen || screen instanceof KeybindsScreen) return true;
        if (screen.getFocused() instanceof TextFieldWidget || screen.getFocused() instanceof EditBoxWidget) return true;
        return !allowInOtherScreens;
    }

    /** Short text for the microphone state, e.g. "Talking" or "Hold V to talk". */
    public static String label(MicState st) {
        Settings s = PhoneOS.get().settings();
        String k = key == null || key.isUnbound() ? "the push-to-talk key" : key.getBoundKeyLocalizedText().getString();
        return switch (st) {
            case TALKING -> "Talking";
            case MUTED -> "Muted";
            case UNAVAILABLE -> "No microphone";
            case IDLE -> !s.pushToTalk ? "Mic on" : "toggle".equals(s.pushToTalkMode) ? "Press " + k + " to talk" : "Hold " + k + " to talk";
        };
    }

    /** Indicator colour: green talking, grey idle, red muted, orange unavailable. */
    public static int color(MicState st) {
        return switch (st) { case TALKING -> 0xFF30D158; case MUTED -> 0xFFFF3B30; case UNAVAILABLE -> 0xFFFF9F0A; case IDLE -> 0xFF8E8E93; };
    }

    // ---- Simple Voice Chat key conflict ----
    /** A warning when Simple Voice Chat's push-to-talk uses the same key as ours; null when there is none. */
    public static String conflict() { return conflict; }

    /** Re-checks after the player changes keys. */
    public static void recheckConflict() { conflictChecked = false; }

    static boolean looksLikeSvcPushToTalk(String id) {
        String i = id.toLowerCase(Locale.ROOT);
        return i.contains("push_to_talk") || i.contains("pushtotalk") || i.contains("voicechat") && i.contains("talk");
    }

    private static void checkConflict(MinecraftClient client) {
        String found = null;
        if (key != null && !key.isUnbound() && FabricLoader.getInstance().isModLoaded("voicechat")) {
            for (KeyBinding k : client.options.allKeys) {
                // Looked up by name, so CraftPhone needs no compile-time dependency on Simple Voice Chat.
                if (k == key || k.getId().startsWith("key.craftphone") || !looksLikeSvcPushToTalk(k.getId()) || !k.equals(key)) continue;
                found = "Simple Voice Chat's push-to-talk also uses " + key.getBoundKeyLocalizedText().getString()
                        + ". Both will transmit; pick another key in Controls.";
                break;
            }
        }
        if (found != null && !found.equals(conflict)) LOG.warn("[CraftPhone] {}", found);
        conflict = found;
    }
}
