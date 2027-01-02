package dev.craftphone;

import dev.craftphone.companion.HeldS2C;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.HeldPhones;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.PhoneFeatureRenderer;
import dev.craftphone.ui.HoldPrompt;
import dev.craftphone.ui.NotificationToast;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.text.Text;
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
    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static KeyBinding toggleKey, pushToTalkKey;

    public static KeyBinding toggleKey() { return toggleKey; }

    /** Simple Voice Chat binds M, N, H and V by default, and Minecraft triggers every action on a shared key: with it installed, PhoneOS defaults to K, U and Y (call mute). */
    public static final boolean SVC_KEYS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("voicechat");

    @Override
    public void onInitializeClient() {
        PhoneOS.init();
        dev.craftphone.store.GameStore.init();
        //? if >=1.21.9
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        //? else
        //- String category = "key.category." + MOD_ID + ".main";
        //? end
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.toggle",
                InputUtil.Type.KEYSYM, SVC_KEYS ? GLFW.GLFW_KEY_K : GLFW.GLFW_KEY_M, category)); // P is vanilla's Social Interactions key
        pushToTalkKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.craftphone.push_to_talk",
                InputUtil.Type.KEYSYM, InputUtil.UNKNOWN_KEY.getCode(), category)); // unbound until the player picks a key
        dev.craftphone.voice.PushToTalk.init(pushToTalkKey); // read from GLFW every tick, so it also works with the phone open
        PhoneOS.get().calls().setPushToTalk(dev.craftphone.voice.PushToTalk::talking);
        HeldPhoneController.get().setKeys(toggleKey,
                register("key.craftphone.hold", SVC_KEYS ? GLFW.GLFW_KEY_U : GLFW.GLFW_KEY_H, category),
                register("key.craftphone.close", InputUtil.UNKNOWN_KEY.getCode(), category),
                register("key.craftphone.interact", GLFW.GLFW_KEY_G, category),
                register("key.craftphone.mouse_mode", GLFW.GLFW_KEY_LEFT_ALT, category));
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of(MOD_ID, "hold_prompt"), new HoldPrompt());
        dev.craftphone.render.LiveScreen.register();
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((type, renderer, helper, ctx) -> {
            if (renderer instanceof PlayerEntityRenderer<?> player) helper.register(new PhoneFeatureRenderer(player));
        });
        ClientPlayNetworking.registerGlobalReceiver(HeldS2C.ID, (payload, ctx) -> HeldPhones.set(payload.player(), payload.held(), payload.screenOn(), "server"));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> { HeldPhones.clear(); HeldPhoneController.get().hold().forceStore(); }));
        // A visible way in without remembering a key: "Phone" on the pause menu.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof GameMenuScreen menu && menu.shouldShowMenu() && client.world != null) {
                Screens.getButtons(screen).add(ButtonWidget.builder(Text.translatable("craftphone.menu.open"), b -> {
                    client.setScreen(null);
                    HeldPhoneController.get().open();
                }).dimensions(6, 6, 64, 20).build());
            }
        });
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of(MOD_ID, "toast"), new NotificationToast());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.of(MOD_ID, "call"), new dev.craftphone.ui.CallIndicator());
        dev.craftphone.record.RecordingStudio.init(category); // Recording Studio: hotkey, REC indicator, call-recording consent
        dev.craftphone.svc.SvcClient.init(); // call audio routing with a server companion (Simple Voice Chat groups)
        dev.craftphone.video.VideoCalls.init(category); // video calls: keys, HUD overlay, call glue (WebRTC loads lazily)
        ClientTickEvents.END_CLIENT_TICK.register(CraftPhoneClient::onEndTick);
        dev.craftphone.browser.BrowserHooks.register(); // in-phone browser: helper events, idle release, shutdown
        ClientLifecycleEvents.CLIENT_STARTED.register(c -> PhoneOS.get().backend().start());
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> { dev.craftphone.voice.GameAudioDucker.reset(); PhoneOS.get().calls().shutdown(); PhoneOS.get().closeAll(); });
        // Don't ask GLFW for the key's name here: GLFW is not initialised yet and Minecraft treats that as fatal.
        LOG.info("[PhoneOS] Ready. Default keys: {} open phone, {} take out / put away, G interact (change them in Controls).", SVC_KEYS ? "K" : "M", SVC_KEYS ? "U" : "H");
    }

    private static KeyBinding register(String name, int key, KeyBinding.Category category) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding(name, InputUtil.Type.KEYSYM, key, category));
    }

    private static void onEndTick(MinecraftClient client) {
        dev.craftphone.voice.PushToTalk.tick(client);
        dev.craftphone.voice.GameAudioDucker.tick(client);
        // Keys (open, hold, interact) are read by the controller, only during gameplay: never from chat or other screens.
        HeldPhoneController.get().tick(client);
        dev.craftphone.apps.ClockApp.tickTimers();
        PhoneOS.get().calls().tick();
    }
}
