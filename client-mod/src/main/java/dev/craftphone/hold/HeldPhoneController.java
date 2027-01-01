package dev.craftphone.hold;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.companion.CraftPhoneCommon;
import dev.craftphone.companion.HeldC2S;
import dev.craftphone.os.PhoneClock;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.render.ScreenPainter;
import dev.craftphone.ui.CallScreen;
import dev.craftphone.ui.PhoneDisplay;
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
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE d MMM");

    public static HeldPhoneController get() { return INSTANCE; }

    private final PhoneHold hold = new PhoneHold();
    private KeyBinding openKey, holdKey, closeKey, interactKey, mouseModeKey;
    private ClientWorld lastWorld;
    private RegistryKey<World> lastDimension;
    private boolean heldItemBefore;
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

    /** Which hand shows the phone: the companion item's hand, else the setting (off hand by default, so the hotbar stays free). */
    public boolean inOffHand(PlayerEntity p) {
        if (p.getMainHandStack().isOf(CraftPhoneCommon.PHONE)) return false;
        if (p.getOffHandStack().isOf(CraftPhoneCommon.PHONE)) return true;
        return !settings().phoneInMainHand;
    }

    /** True when the phone sits beside a real main-hand item: clicks then belong to that item, not the phone. */
    private boolean mainHandBusy(PlayerEntity p) {
        return inOffHand(p) && !p.getMainHandStack().isEmpty();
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

    /** In the hand or on its way back into it: opening it now is what the player means. */
    private boolean inHand() { return hold.state() == PhoneHold.State.HELD || hold.state() == PhoneHold.State.CLOSING; }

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
            case HELD, CLOSING -> {
                if (mainHandBusy(client.player)) return false; // the hotbar item works normally; G or M opens the phone
                if (allowsMouse()) open();
                return true;
            }
            default -> { return !mainHandBusy(client.player); } // animating: don't fire a hidden item, but a visible one still works
        }
    }

    /** Left-click: opens only if the player enabled it. */
    public boolean onAttack() {
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        if (!settings().leftClickOpens || hold.state() != PhoneHold.State.HELD || p == null || mainHandBusy(p)) return false;
        open();
        return true;
    }

    /** Text for the on-screen prompt while the phone is in hand, or null. */
    public String prompt() {
        if (hold.state() != PhoneHold.State.HELD || !settings().showOpenPrompt) return null;
        List<String> ways = new ArrayList<>();
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        if (allowsMouse() && (p == null || !mainHandBusy(p))) ways.add("Right-click");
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
            if (lastWorld != null) { lastWorld = null; HeldPhones.clear(); }
            reportActivity(client, false);
            return;
        }
        if (client.world != lastWorld) { // joined, left or switched worlds/servers
            hold.forceStore();
            HeldPhones.clear();
            lastWorld = client.world;
            lastDimension = client.world.getRegistryKey();
        } else if (!client.world.getRegistryKey().equals(lastDimension)) {
            lastDimension = client.world.getRegistryKey();
            if (s.autoPutAway) putAway();
        }
        if (p.isDead() || client.currentScreen instanceof DeathScreen) hold.forceStore();

        // The optional companion item is only a shortcut: picking it up/selecting it takes the phone out. The phone never
        // depends on a hotbar slot, so switching slots (scroll, number keys) or dropping the item leaves it where it is.
        boolean item = p.getMainHandStack().isOf(CraftPhoneCommon.PHONE) || p.getOffHandStack().isOf(CraftPhoneCommon.PHONE);
        if (item && !heldItemBefore && !hold.visible()) toggleHeld();
        heldItemBefore = item;
        if (s.autoPutAway && (p.isSubmergedInWater() || p.isGliding() || p.isSleeping())) putAway();

        if (client.currentScreen == null) { // keys never fire from chat, inventories or other screens
            while (holdKey.wasPressed()) toggleHeld();
            while (openKey.wasPressed()) open();
            while (interactKey.wasPressed()) if (allowsKeyboard() && inHand()) open();
            while (mouseModeKey.wasPressed()) if (inHand()) open();
        }

        hold.setFlat(!LiveScreen.raised());
        hold.setSideways(PhoneDisplay.live().sideways());
        hold.setMoving(Walking.onTheMove());
        if (hold.tick() == PhoneHold.Event.SHOW_SCREEN) {
            if (client.currentScreen == null) client.setScreen(new PhoneScreen());
            else hold.screenClosed(); // something else took the screen meanwhile: don't stack screens
        }
        boolean phoneScreen = client.currentScreen instanceof PhoneScreen;
        if (hold.state() == PhoneHold.State.OPEN && !phoneScreen) hold.screenClosed();
        else if (phoneScreen && hold.state() != PhoneHold.State.OPEN) hold.screenShown();

        Walking.tick(client);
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
        boolean instant = settings().reducedMotion;
        wake = screenOn() ? Math.min(1, wake + (instant ? 1 : 0.25f)) : Math.max(0, wake - (instant ? 1 : 0.15f));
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
        return new ScreenPainter.Snapshot(mode, PhoneClock.time(now), now.format(DATE), t.wallpaperTop(), t.wallpaperBottom(), t.accent(),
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
