package dev.craftphone.hold;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.companion.CraftPhoneCommon;
import dev.craftphone.companion.HeldC2S;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.ScreenPainter;
import dev.craftphone.ui.CallScreen;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.RegistryKey;
import net.minecraft.sound.SoundEvents;
import net.minecraft.world.World;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Glue between {@link PhoneHold} and the game: keys and clicks, the phone screen, safety resets (death, disconnect,
 * world and dimension changes), automatic put-away, the live screen snapshot, and telling others (server companion,
 * backend) whether the phone is in hand. Runs on the client thread only.
 */
public final class HeldPhoneController {
    private static final HeldPhoneController INSTANCE = new HeldPhoneController();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm"), DATE = DateTimeFormatter.ofPattern("EEE d MMM");

    public static HeldPhoneController get() { return INSTANCE; }

    private final PhoneHold hold = new PhoneHold();
    private KeyBinding openKey, holdKey, closeKey, interactKey, mouseModeKey;
    private ClientWorld lastWorld;
    private RegistryKey<World> lastDimension;
    private int lastSlot = -1;
    private boolean heldByItem;
    private float wake, lastWake, unlock = 1, glow;
    private boolean lastLocked = true;
    private int lastUnread;
    private long notifiedAt; // a new notification lights the held screen up briefly
    private static final long NOTIFICATION_WAKE_MS = 4000;
    private ScreenPainter.Snapshot snapshot;
    private String sentCompanion = "", sentActivity = "";
    private long lastActivityAt, lastNearbyAt;

    private HeldPhoneController() {}

    public void setKeys(KeyBinding open, KeyBinding hold, KeyBinding close, KeyBinding interact, KeyBinding mouseMode) {
        openKey = open; holdKey = hold; closeKey = close; interactKey = interact; mouseModeKey = mouseMode;
    }

    public PhoneHold hold() { return hold; }
    public KeyBinding closeKey() { return closeKey; }
    public KeyBinding mouseModeKey() { return mouseModeKey; }
    public KeyBinding holdKey() { return holdKey; }
    public KeyBinding interactKey() { return interactKey; }
    public ScreenPainter.Snapshot snapshot() { return snapshot; }
    public float wake(float tickDelta) { return lastWake + (wake - lastWake) * tickDelta; }
    public boolean companionPresent() { return MinecraftClient.getInstance().getNetworkHandler() != null && ClientPlayNetworking.canSend(HeldC2S.ID); }

    private static Settings settings() { return PhoneOS.get().settings(); }
    private boolean allowsMouse() { return !settings().openMethod.equals("keyboard"); }
    private boolean allowsKeyboard() { return !settings().openMethod.equals("mouse"); }

    /** Which hand shows the phone: the companion item's hand, else the setting. */
    public boolean inOffHand(PlayerEntity p) {
        if (p.getMainHandStack().isOf(CraftPhoneCommon.PHONE)) return false;
        if (p.getOffHandStack().isOf(CraftPhoneCommon.PHONE)) return true;
        return settings().heldInOffHand;
    }

    // ---- commands ----
    public void open() {
        if (hold.open()) { PhoneOS.get().touch(); sound(1.3f); }
    }

    public void toggleHeld() {
        boolean wasVisible = hold.visible();
        if (hold.toggleHeld()) {
            if (!wasVisible) PhoneOS.get().touch();
            sound(wasVisible ? 0.8f : 1.1f);
        }
    }

    private void putAway() {
        if (hold.state() == PhoneHold.State.HELD) toggleHeld();
    }

    private void sound(float pitch) {
        if (!settings().phoneSounds) return;
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.ITEM_ARMOR_EQUIP_GENERIC.value(), pitch, 0.5f));
    }

    /** Right-click with the phone in hand. Returns true if the click was used by the phone (not passed to the item). */
    public boolean onUse(MinecraftClient client) {
        if (client.player == null) return false;
        switch (hold.state()) {
            case STORED, PUTTING_AWAY -> { return false; }
            case HELD -> {
                if (inOffHand(client.player) && !client.player.getMainHandStack().isEmpty()) return false; // main-hand item works normally
                if (allowsMouse()) open();
                return true;
            }
            default -> { return true; } // animating: don't fire the item underneath
        }
    }

    /** Left-click: opens only if the player enabled it. */
    public boolean onAttack() {
        if (!settings().leftClickOpens || hold.state() != PhoneHold.State.HELD) return false;
        open();
        return true;
    }

    /** Text for the on-screen prompt while the phone is in hand, or null. */
    public String prompt() {
        if (hold.state() != PhoneHold.State.HELD || !settings().showOpenPrompt) return null;
        List<String> ways = new ArrayList<>();
        if (allowsMouse()) ways.add("Right-click");
        if (allowsKeyboard() && !interactKey.isUnbound()) ways.add("[" + interactKey.getBoundKeyLocalizedText().getString() + "]");
        String open = ways.isEmpty() ? "[" + openKey.getBoundKeyLocalizedText().getString() + "]" : String.join(" or ", ways);
        return open + ": open   [" + holdKey.getBoundKeyLocalizedText().getString() + "]: put away";
    }

    // ---- per tick ----
    public void tick(MinecraftClient client) {
        Settings s = settings();
        hold.setSpeed(s.reducedMotion ? 0 : s.animationSpeed);
        ClientPlayerEntity p = client.player;
        if (p == null || client.world == null) {
            if (hold.visible()) hold.forceStore();
            if (lastWorld != null) { lastWorld = null; HeldPhones.clear(); heldByItem = false; }
            reportActivity(client, false);
            return;
        }
        if (client.world != lastWorld) { // joined, left or switched worlds/servers
            hold.forceStore();
            HeldPhones.clear();
            heldByItem = false;
            lastWorld = client.world;
            lastDimension = client.world.getRegistryKey();
            lastSlot = p.getInventory().getSelectedSlot();
        } else if (!client.world.getRegistryKey().equals(lastDimension)) {
            lastDimension = client.world.getRegistryKey();
            if (s.autoPutAway) putAway();
        }
        if (p.isDead() || client.currentScreen instanceof DeathScreen) { hold.forceStore(); heldByItem = false; }

        boolean item = p.getMainHandStack().isOf(CraftPhoneCommon.PHONE) || p.getOffHandStack().isOf(CraftPhoneCommon.PHONE);
        if (item && !hold.visible()) { toggleHeld(); heldByItem = true; }
        else if (!item && heldByItem) { heldByItem = false; putAway(); }
        int slot = p.getInventory().getSelectedSlot();
        if (slot != lastSlot) { // picking another hotbar slot puts a phone held in the main hand away, like switching items
            lastSlot = slot;
            if (!heldByItem && !s.heldInOffHand) putAway();
        }
        if (s.autoPutAway && (p.isSubmergedInWater() || p.isGliding() || p.isSleeping())) putAway();

        if (client.currentScreen == null) { // keys never fire from chat, inventories or other screens
            while (holdKey.wasPressed()) toggleHeld();
            while (openKey.wasPressed()) { if (hold.state() == PhoneHold.State.HELD || !hold.visible()) open(); }
            while (interactKey.wasPressed()) if (allowsKeyboard() && hold.state() == PhoneHold.State.HELD) open();
            while (mouseModeKey.wasPressed()) if (hold.state() == PhoneHold.State.HELD) open();
        }

        if (hold.tick() == PhoneHold.Event.SHOW_SCREEN) {
            if (client.currentScreen == null) client.setScreen(new PhoneScreen());
            else hold.screenClosed(); // something else took the screen meanwhile: don't stack screens
        }
        boolean phoneScreen = client.currentScreen instanceof PhoneScreen;
        if (hold.state() == PhoneHold.State.OPEN && !phoneScreen) hold.screenClosed();
        else if (phoneScreen && hold.state() != PhoneHold.State.OPEN) hold.screenShown();

        updateScreen();
        reportCompanion();
        reportActivity(client, true);
        pollNearby(client);
    }

    // ---- live screen ----
    private boolean screenOn() {
        PhoneOS os = PhoneOS.get();
        return switch (hold.state()) {
            case STORED, PUTTING_AWAY -> false;
            case HELD -> os.calls().active() || os.idleMillis() < Math.max(5, settings().sleepTimeoutSec) * 1000L
                    || System.currentTimeMillis() - notifiedAt < NOTIFICATION_WAKE_MS;
            default -> true;
        };
    }

    private void updateScreen() {
        PhoneOS os = PhoneOS.get();
        lastWake = wake;
        float speed = settings().reducedMotion ? 1 : 0.25f;
        wake = screenOn() ? Math.min(1, wake + speed) : Math.max(0, wake - speed);
        if (lastLocked && !os.locked()) unlock = 0;
        lastLocked = os.locked();
        unlock = Math.min(1, unlock + (settings().reducedMotion ? 1 : 0.15f));
        int unread = os.notifications().unreadCount();
        if (unread > lastUnread) { glow = 1; notifiedAt = System.currentTimeMillis(); }
        lastUnread = unread;
        glow = Math.max(0, glow - 0.02f);
        snapshot = buildSnapshot(os);
    }

    private ScreenPainter.Snapshot buildSnapshot(PhoneOS os) {
        Settings s = os.settings();
        Theme t = os.theme();
        boolean aod = s.alwaysOnDisplay && hold.state() == PhoneHold.State.HELD && wake <= 0.01f;
        CallManager calls = os.calls();
        ScreenPainter.Mode mode;
        if (aod) mode = ScreenPainter.Mode.ALWAYS_ON;
        else if (wake <= 0.01f && lastWake <= 0.01f) mode = ScreenPainter.Mode.OFF;
        else if (calls.active() && calls.call() != null) mode = ScreenPainter.Mode.CALL;
        else if (os.locked()) mode = ScreenPainter.Mode.LOCK;
        else if (os.currentApp() != null) mode = ScreenPainter.Mode.APP;
        else mode = ScreenPainter.Mode.HOME;
        List<ScreenPainter.Icon> icons = new ArrayList<>(), dock = new ArrayList<>();
        for (String id : s.dock) { AppInfo a = AppRegistry.byId(id); if (a != null) dock.add(new ScreenPainter.Icon(a.glyph(), a.color())); }
        for (AppInfo a : AppRegistry.all()) if (!s.dock.contains(a.id()) && icons.size() < 16) icons.add(new ScreenPainter.Icon(a.glyph(), a.color()));
        AppInfo app = AppRegistry.byId(os.currentId());
        String callName = "", callStatus = "";
        boolean ringing = false;
        if (mode == ScreenPainter.Mode.CALL) {
            callName = CallScreen.title(calls.call());
            ringing = calls.state() == CallManager.State.INCOMING;
            callStatus = switch (calls.state()) {
                case INCOMING -> "Incoming call";
                case OUTGOING -> "Calling...";
                default -> { long sec = Math.max(0, (System.currentTimeMillis() - calls.joinedAt()) / 1000); yield String.format("%d:%02d", sec / 60, sec % 60); }
            };
        }
        LocalDateTime now = LocalDateTime.now();
        float pulse = (float) (0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 180.0));
        return new ScreenPainter.Snapshot(mode, now.format(TIME), now.format(DATE), t.wallpaperTop(), t.wallpaperBottom(), t.accent(),
                Ui.contrastOn(t.wallpaperTop()), icons, dock, app == null ? "" : app.name(), app == null ? "" : app.glyph(),
                app == null ? t.accent() : app.color(), callName, callStatus, ringing, os.notifications().unreadCount(),
                aod ? 1 : wake, unlock, pulse, glow, Math.max(0.2f, Math.min(1, s.screenBrightness / 100f)));
    }

    // ---- telling others ----
    private void reportCompanion() {
        boolean held = hold.visible(), screen = (wake > 0.5f || (settings().alwaysOnDisplay && held))
                && !settings().thirdPersonScreen.equals("blank"); // others see what your third-person privacy setting allows
        String key = held + "/" + screen;
        if (key.equals(sentCompanion) || !companionPresent()) return;
        sentCompanion = key;
        ClientPlayNetworking.send(new HeldC2S(held, screen));
    }

    private void reportActivity(MinecraftClient client, boolean inGame) {
        var backend = PhoneOS.get().backend();
        if (!backend.signedIn()) return;
        String server = null;
        if (inGame && settings().shareServerAddress) {
            ServerInfo info = client.getCurrentServerEntry();
            server = client.isInSingleplayer() ? "Singleplayer" : info == null ? null : info.isRealm() ? "Realms" : info.address;
        }
        JsonObject ev = new JsonObject();
        ev.addProperty("type", "activity");
        ev.addProperty("inMinecraft", inGame);
        ev.addProperty("phoneOpen", inGame && hold.state() == PhoneHold.State.OPEN);
        if (server != null) ev.addProperty("server", server);
        ev.addProperty("holdingPhone", inGame && hold.visible());
        String key = ev.toString();
        long now = System.currentTimeMillis();
        if (key.equals(sentActivity) && now - lastActivityAt < 30_000) return; // resend now and then: covers reconnects
        sentActivity = key;
        lastActivityAt = now;
        backend.sendEvent(ev);
    }

    /** Linked accounts on servers without the companion: ask the backend which players we both see hold a phone. */
    private void pollNearby(MinecraftClient client) {
        var backend = PhoneOS.get().backend();
        long now = System.currentTimeMillis();
        if (now - lastNearbyAt < 4000 || client.getNetworkHandler() == null || !backend.signedIn() || companionPresent()) return;
        JsonObject me = backend.me();
        if (me == null || !me.has("minecraftVerified") || !me.get("minecraftVerified").getAsBoolean()) return;
        lastNearbyAt = now;
        JsonArray players = new JsonArray();
        for (UUID id : client.getNetworkHandler().getPlayerUuids()) if (!id.equals(client.player.getUuid()) && players.size() < 200) players.add(id.toString());
        if (players.isEmpty()) return;
        JsonObject body = new JsonObject();
        body.add("players", players);
        backend.post("/api/v1/minecraft/nearby", body).thenAccept((JsonElement r) -> {
            Map<UUID, Boolean> holding = new HashMap<>();
            r.getAsJsonObject().getAsJsonObject("players").entrySet().forEach(e -> holding.put(UUID.fromString(e.getKey()), e.getValue().getAsBoolean()));
            HeldPhones.replaceFromBackend(holding);
        }).exceptionally(e -> null);
    }
}
