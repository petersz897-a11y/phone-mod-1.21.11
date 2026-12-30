package dev.craftphone.os;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp;
import dev.craftphone.net.BackendClient;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Themes;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** The phone's state: settings, running apps, lock state and notifications. Render-thread owned unless noted. */
public final class PhoneOS {
    private static PhoneOS instance;

    private final Path dir;
    private final JsonStore<Settings> settings;
    private final NotificationCenter notifications = new NotificationCenter();
    private final Map<String, PhoneApp> running = new LinkedHashMap<>(); // insertion order = recents order
    private final BackendClient backend;
    private final dev.craftphone.voice.CallManager calls;
    private String current; // null = home screen
    private boolean locked = true;
    private long lastInput = System.currentTimeMillis();

    private PhoneOS(Path dir) {
        this.dir = dir;
        this.settings = new JsonStore<>(dir.resolve("settings.json"), Settings.class, Settings::new);
        settings().backendUrl = Settings.serverAddress(settings().backendUrl); // saved by an older version
        this.backend = new BackendClient(this);
        this.calls = new dev.craftphone.voice.CallManager(this);
    }

    public static void init() {
        if (instance == null) instance = new PhoneOS(FabricLoader.getInstance().getConfigDir().resolve("craftphone"));
    }

    private final PinGuard pinGuard = new PinGuard();

    /** For unit tests that need an OS without Minecraft. */
    public static void initForTest(Path dir) { instance = new PhoneOS(dir); }

    public static PhoneOS get() { return instance; }

    public Path dir() { return dir; }
    public Settings settings() { return settings.get(); }
    public void saveSettings() { settings.save(); }
    public NotificationCenter notifications() { return notifications; }
    public BackendClient backend() { return backend; }
    public dev.craftphone.voice.CallManager calls() { return calls; }

    public <T> JsonStore<T> store(String name, Class<T> type, Supplier<T> defaults) {
        return new JsonStore<>(dir.resolve("data").resolve(name + ".json"), type, defaults);
    }

    public Theme theme() {
        Theme t = Themes.byId(settings().themeId);
        if (settings().accentOverride != 0) t = t.withAccent(settings().accentOverride);
        var wp = dev.craftphone.hold.PhoneCosmetics.wallpaper(settings().wallpaper);
        return wp.id().equals("theme") ? t : t.withWallpaper(wp.top(), wp.bottom());
    }

    // ---- lock ----
    public boolean locked() { return locked; }
    public PinGuard pinGuard() { return pinGuard; }
    public boolean hasPin() { return settings().pinHash != null; }
    public void lock() { locked = true; }

    public boolean unlock(String pin) {
        if (hasPin() && !PinHasher.matches(pin == null ? "" : pin, settings().pinSalt, settings().pinHash)) return false;
        locked = false;
        touch();
        return true;
    }

    public void setPin(String pin) {
        pinGuard.right();
        if (pin == null) { settings().pinHash = null; settings().pinSalt = null; }
        else { String salt = PinHasher.newSalt(); settings().pinSalt = salt; settings().pinHash = PinHasher.hash(pin, salt); }
        saveSettings();
    }

    public void touch() { lastInput = System.currentTimeMillis(); }
    public long idleMillis() { return System.currentTimeMillis() - lastInput; }

    // ---- apps ----
    public String currentId() { return current; }
    /** An app that is open, on the screen or behind it; else null. */
    public PhoneApp app(String id) { return running.get(id); }
    public PhoneApp currentApp() { return current == null ? null : running.get(current); }

    public void open(String appId) { open(appId, null); }

    public void open(String appId, String target) {
        AppInfo info = AppRegistry.byId(appId);
        if (info == null) return;
        PhoneApp app = running.remove(appId);
        if (app == null) app = info.factory().get();
        running.put(appId, app); // move to most-recent
        current = appId;
        app.onOpen();
        if (target != null) app.openTarget(target);
        notifications.markAppRead(appId);
    }

    public void goHome() { current = null; }

    public void closeApp(String appId) {
        PhoneApp app = running.remove(appId);
        if (app != null) app.onClose();
        if (appId.equals(current)) current = null;
    }

    /** Nothing of the account that signed out may stay on the screen or in an app. */
    public void signedOut() {
        String shown = current;
        for (String id : new ArrayList<>(running.keySet())) if ("Account".equals(AppRegistry.byId(id).requirement())) closeApp(id);
        dev.craftphone.apps.FriendsApp.forget();
        if (shown != null && current == null) open(shown); // starts again, now asking to sign in
    }

    public void closeAll() { for (String id : new ArrayList<>(running.keySet())) closeApp(id); }

    /** Most recent first. */
    public List<String> recents() {
        List<String> ids = new ArrayList<>(running.keySet());
        java.util.Collections.reverse(ids);
        return ids;
    }

    // ---- notifications ----
    /** Safe from any thread. Sound is played on the client thread. */
    public void notify(String appId, String title, String body, String target) {
        Notification n = notifications.post(appId, title, body, target);
        if (n == null || settings().doNotDisturb || !settings().notificationSound) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) mc.execute(() -> mc.getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_PLING, 1.6f)));
    }
}
