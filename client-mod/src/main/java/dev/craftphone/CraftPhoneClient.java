package dev.craftphone;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.ui.NotificationToast;
import dev.craftphone.ui.PhoneScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CraftPhoneClient implements ClientModInitializer {
    public static final String MOD_ID = "craftphone";
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static KeyBinding toggleKey, pushToTalkKey;

    public static KeyBinding toggleKey() { return toggleKey; }

    @Override
    public void onInitializeClient() {
        PhoneOS.init();
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.toggle",
                InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_P, category));
        pushToTalkKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.push_to_talk",
                InputUtil.Type.KEYSYM, InputUtil.UNKNOWN_KEY.getCode(), category)); // unbound until the player picks a key
        PhoneOS.get().calls().setPushToTalk(() -> pushToTalkKey.isPressed());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of(MOD_ID, "toast"), new NotificationToast());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of(MOD_ID, "call"), new dev.craftphone.ui.CallIndicator());
        ClientTickEvents.END_CLIENT_TICK.register(CraftPhoneClient::onEndTick);
        ClientLifecycleEvents.CLIENT_STARTED.register(c -> PhoneOS.get().backend().start());
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> { PhoneOS.get().calls().shutdown(); PhoneOS.get().closeAll(); });
        // Don't ask GLFW for the key's name here: GLFW is not initialised yet and Minecraft treats that as fatal.
        LOG.info("[CraftPhone] Ready. Default key to open the phone: P (change it in Controls).");
    }

    private static void onEndTick(MinecraftClient client) {
        while (toggleKey.wasPressed()) {
            // Only from gameplay: never steal the key from chat, inventories or other screens.
            if (client.currentScreen == null) client.setScreen(new PhoneScreen());
        }
        dev.craftphone.apps.ClockApp.tickTimers();
        PhoneOS.get().calls().tick();
    }
}
