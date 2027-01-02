package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.app.Scroll;
import dev.craftphone.os.PinHasher;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.TextInput;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Themes;
import dev.craftphone.ui.Ui;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;

import java.util.ArrayList;

/** Personalisation, security, notifications, account server and general options. Saved immediately. */
public final class SettingsApp extends PhoneApp {
    private static final String[][] SECTIONS = {
            {"appearance", "Appearance", "Themes, accent, size, motion"},
            {"security", "Lock & privacy", "PIN, sleep, previews"},
            {"notifications", "Notifications", "Sound, toasts, do not disturb"},
            {"account", "Account server", "Where PhoneOS accounts live"},
            {"audio", "Calls & audio", "Microphone, volume, talk key"},
            {"camera", "Camera & video", "Cameras, quality, test, video overlay"},
            {"phone", "Physical phone", "Model, colour, case, position, opening"},
            {"privacy", "Privacy & status", "Who finds you, status, Minecraft link"},
            {"general", "General", "Pause, layout, reset"},
            {"about", "About", "Version and storage"}};
    private static final int[] SLEEP = {0, 15, 30, 60, 120, 300};

    private final Scroll scroll = new Scroll();
    private final TextInput pin1 = new TextInput(8, false).masked(true).placeholder("New PIN (4-8 digits)");
    private final TextInput pin2 = new TextInput(8, false).masked(true).placeholder("Repeat PIN");
    private final TextInput backend = new TextInput(200, false).placeholder("http://localhost:8080");
    private String section;
    private String message;
    private boolean confirmReset;

    @Override public void openTarget(String target) { open(target); }

    private void open(String s) {
        section = s;
        message = null;
        confirmReset = false;
        scroll.toTop();
        if ("account".equals(s)) backend.set(os.settings().backendUrl);
    }

    @Override public void render(Ui ui, Rect a) {
        if (section == null) { renderIndex(ui, a); return; }
        String title = "Settings";
        for (String[] s : SECTIONS) if (s[0].equals(section)) title = s[1];
        Rect body = AppHeader.draw(ui, a, title, () -> { section = null; scroll.toTop(); }, null, null);
        ui.scrollClip(body, scroll);
        int y = body.y() - scroll.offset();
        Rect col = new Rect(body.x() + 8, y, body.w() - 16, 0);
        int end = switch (section) {
            case "appearance" -> appearance(ui, col);
            case "security" -> security(ui, col);
            case "notifications" -> notifications(ui, col);
            case "account" -> account(ui, col);
            case "audio" -> audio(ui, col);
            case "camera" -> dev.craftphone.video.CameraSettingsSection.render(ui, col);
            case "phone" -> PhoneSettingsSection.render(ui, col);
            case "privacy" -> PrivacySection.render(ui, col, m -> message = m);
            case "general" -> general(ui, col);
            default -> about(ui, col);
        };
        if (message != null) { ui.wrapped(message, col.x(), end + 4, col.w(), ui.theme.accent()); end += 16; }
        scroll.measure(end - y + 8, body.h());
        ui.setClip(a);
    }

    private void renderIndex(Ui ui, Rect a) {
        Rect body = AppHeader.draw(ui, a, "Settings", null, null, null);
        ui.scrollClip(body, scroll);
        int y = body.y() - scroll.offset();
        for (String[] s : SECTIONS) {
            ui.row(new Rect(body.x() + 8, y, body.w() - 16, 28), s[1], s[2], ">", () -> open(s[0]));
            y += 31;
        }
        scroll.measure(SECTIONS.length * 31, body.h());
        ui.setClip(a);
    }

    private int appearance(Ui ui, Rect c) {
        Settings s = os.settings();
        int y = c.y();
        ui.muted("Theme", c.x() + 2, y); y += 11;
        int cols = c.w() < 130 ? 1 : 2, w = (c.w() - 4 * (cols - 1)) / cols; // the names need their room
        for (int i = 0; i < Themes.ALL.size(); i++) {
            Theme t = Themes.ALL.get(i);
            Rect r = new Rect(c.x() + (i % cols) * (w + 4), y + (i / cols) * 30, w, 27);
            boolean sel = t.id().equals(s.themeId);
            Gfx.round(ui.ctx, r, 6, sel ? ui.theme.accent() : ui.theme.card());
            Rect sw = new Rect(r.x() + 4, r.y() + 5, 17, 17);
            Gfx.round(ui.ctx, sw.x(), sw.y(), sw.w(), sw.h(), 5, t.wallpaperTop());
            Gfx.round(ui.ctx, sw.x() + 4, sw.y() + 4, 9, 9, 4, t.accent());
            ui.fit(t.name(), r.x() + 24, r.cy() - 4, r.w() - 27, sel ? Ui.contrastOn(ui.theme.accent()) : ui.theme.text());
            ui.onClick(r, () -> { s.themeId = t.id(); os.saveSettings(); });
        }
        y += (Themes.ALL.size() + cols - 1) / cols * 30 + 4;
        ui.muted("Accent colour", c.x() + 2, y); y += 11;
        int sz = Math.min(14, (c.w() - 20) / (Themes.ACCENTS.length + 1));
        Rect none = new Rect(c.x(), y, sz, sz);
        Gfx.round(ui.ctx, none, sz / 2, ui.theme.card());
        ui.centered("-", none.cx(), none.cy() - 4, ui.theme.text());
        ui.onClick(none, () -> { s.accentOverride = 0; os.saveSettings(); });
        for (int i = 0; i < Themes.ACCENTS.length; i++) {
            int col = Themes.ACCENTS[i];
            Rect r = new Rect(c.x() + (i + 1) * (sz + 2), y, sz, sz);
            Gfx.round(ui.ctx, r, sz / 2, col);
            if (s.accentOverride == col) Gfx.circle(ui.ctx, r.cx(), r.cy(), 2, Ui.contrastOn(col));
            ui.onClick(r, () -> { s.accentOverride = col; os.saveSettings(); });
        }
        y += sz + 8;
        String[] sizes = {"Small", "Medium", "Large"};
        ui.button(new Rect(c.x(), y, c.w(), 18), "Size: " + sizes[s.phoneSize] + " (reopen)", () -> { s.phoneSize = (s.phoneSize + 1) % 3; os.saveSettings(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Reduced motion", s.reducedMotion, () -> { s.reducedMotion = !s.reducedMotion; os.saveSettings(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "12-hour clock", s.clock12h, () -> { s.clock12h = !s.clock12h; os.saveSettings(); });
        return y + 22;
    }

    private int security(Ui ui, Rect c) {
        Settings s = os.settings();
        int y = c.y();
        ui.text(os.hasPin() ? "PIN lock is on" : "PIN lock is off", c.x() + 2, y, ui.theme.text()); y += 12;
        ui.input(new Rect(c.x(), y, c.w(), 15), pin1); y += 18;
        ui.input(new Rect(c.x(), y, c.w(), 15), pin2); y += 18;
        int half = (c.w() - 4) / 2;
        ui.button(new Rect(c.x(), y, os.hasPin() ? half : c.w(), 16), os.hasPin() ? "Change PIN" : "Set PIN", true, () -> {
            if (!PinHasher.validPin(pin1.get())) message = "A PIN must be 4 to 8 digits.";
            else if (!pin1.get().equals(pin2.get())) message = "The two PINs do not match.";
            else { os.setPin(pin1.get()); message = "PIN saved. It is stored only as a salted hash on this computer."; pin1.clear(); pin2.clear(); }
        });
        if (os.hasPin()) ui.button(new Rect(c.x() + half + 4, y, half, 16), "Remove PIN", () -> { os.setPin(null); message = "PIN removed."; });
        y += 22;
        int idx = 0;
        for (int i = 0; i < SLEEP.length; i++) if (SLEEP[i] == s.sleepTimeoutSec) idx = i;
        int next = SLEEP[(idx + 1) % SLEEP.length];
        ui.button(new Rect(c.x(), y, c.w(), 18), "Sleep after: " + (s.sleepTimeoutSec == 0 ? "Never" : s.sleepTimeoutSec + "s"), () -> { s.sleepTimeoutSec = next; os.saveSettings(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Hide message previews", s.privatePreviews, () -> { s.privatePreviews = !s.privatePreviews; os.saveSettings(); });
        y += 21;
        ui.button(new Rect(c.x(), y, c.w(), 18), "Lock now", () -> os.lock());
        return y + 22;
    }

    private int notifications(Ui ui, Rect c) {
        Settings s = os.settings();
        int y = c.y();
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Do not disturb", s.doNotDisturb, () -> { s.doNotDisturb = !s.doNotDisturb; os.saveSettings(); }); y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Notification sound", s.notificationSound, () -> { s.notificationSound = !s.notificationSound; os.saveSettings(); }); y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Show in-game toasts", s.hudToasts, () -> { s.hudToasts = !s.hudToasts; os.saveSettings(); }); y += 21;
        ui.button(new Rect(c.x(), y, c.w(), 18), "Mute individual apps", () -> os.open("notifications")); y += 21;
        return y;
    }

    private int account(Ui ui, Rect c) {
        int y = c.y();
        y += ui.wrapped("PhoneOS accounts, friends and messages live on a PhoneOS server. Enter its address (https recommended).", c.x(), y, c.w(), ui.theme.muted()) + 4;
        ui.input(new Rect(c.x(), y, c.w(), 16), backend); y += 20;
        ui.button(new Rect(c.x(), y, c.w(), 16), "Save address", true, () -> {
            String typed = backend.get().strip(), v = Settings.serverAddress(typed);
            if (!v.matches("(?i)^https?://[^\\s/]+(:\\d+)?/?$")) { message = "Use the form https://host or http://host:port"; return; }
            if (os.backend().signedIn() && !v.equals(os.settings().backendUrl)) os.backend().logout();
            os.settings().backendUrl = v;
            os.saveSettings();
            backend.set(v);
            message = !v.equals(typed) ? "Saved as " + v + ". The server on your own computer uses http, not https."
                    : v.startsWith("http://") && !v.contains("localhost") && !v.contains("127.0.0.1")
                    ? "Saved. Warning: http is not encrypted; use https for anything but local testing." : "Saved.";
        });
        y += 20;
        ui.button(new Rect(c.x(), y, c.w(), 16), "Open Account", () -> os.open("profile")); y += 20;
        if (Settings.onThisComputer(os.settings().backendUrl) && dev.craftphone.net.LocalServer.installed())
            y += ui.wrapped("The server on this computer starts by itself when the phone needs it, and stops with the game.", c.x(), y, c.w(), ui.theme.muted()) + 4;
        return y;
    }

    private dev.craftphone.voice.AudioEngine micTest;
    private java.util.List<String> mics, speakers;

    private int audio(Ui ui, Rect c) {
        Settings s = os.settings();
        if (mics == null) { mics = dev.craftphone.voice.AudioEngine.captureDevices(); speakers = dev.craftphone.voice.AudioEngine.playbackDevices(); }
        int y = c.y();
        ui.button(new Rect(c.x(), y, c.w(), 16), "Mic: " + (s.micDevice.isEmpty() ? "System default" : s.micDevice), () -> { s.micDevice = next(mics, s.micDevice); audioChanged(); });
        y += 19;
        ui.button(new Rect(c.x(), y, c.w(), 16), "Speaker: " + (s.speakerDevice.isEmpty() ? "System default" : s.speakerDevice), () -> { s.speakerDevice = next(speakers, s.speakerDevice); audioChanged(); });
        y += 19;
        int third = (c.w() - 8) / 3;
        ui.button(new Rect(c.x(), y, third, 16), "-", () -> { s.callVolume = Math.max(0, s.callVolume - 10); audioChanged(); });
        ui.centered("Call volume " + s.callVolume + "%", c.x() + c.w() / 2, y + 4, ui.theme.text());
        ui.button(new Rect(c.right() - third, y, third, 16), "+", () -> { s.callVolume = Math.min(200, s.callVolume + 10); audioChanged(); });
        y += 19;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Noise gate", s.noiseGate, () -> { s.noiseGate = !s.noiseGate; audioChanged(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Echo cancellation", s.echoCancellation, () -> { s.echoCancellation = !s.echoCancellation; audioChanged(); });
        y += 21;
        dev.craftphone.voice.AudioEngine live = os.calls().engine();
        String echo = live == null ? null : live.echoStatus();
        if (echo != null) y += ui.wrapped("In use: " + echo, c.x(), y, c.w(), ui.theme.muted()) + 4;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Noise suppression", s.noiseSuppression, () -> { s.noiseSuppression = !s.noiseSuppression; audioChanged(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Automatic volume", s.autoGain, () -> { s.autoGain = !s.autoGain; audioChanged(); });
        y += 21;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Push-to-talk", s.pushToTalk, () -> { s.pushToTalk = !s.pushToTalk; audioChanged(); });
        y += 21;
        if (s.pushToTalk) {
            int half = (c.w() - 4) / 2;
            ui.button(new Rect(c.x(), y, half, 15), "Hold to talk", !"toggle".equals(s.pushToTalkMode), () -> { s.pushToTalkMode = "hold"; os.saveSettings(); });
            ui.button(new Rect(c.x() + half + 4, y, half, 15), "Toggle", "toggle".equals(s.pushToTalkMode), () -> { s.pushToTalkMode = "toggle"; os.saveSettings(); });
            y += 18;
            ui.toggle(new Rect(c.x(), y, c.w(), 18), "Also in other menus", s.pushToTalkInOtherScreens, () -> { s.pushToTalkInOtherScreens = !s.pushToTalkInOtherScreens; os.saveSettings(); });
            y += 21;
            var k = dev.craftphone.voice.PushToTalk.key();
            String keyName = k == null || k.isUnbound() ? "not bound yet" : k.getBoundKeyLocalizedText().getString();
            y += ui.wrapped("Key: " + keyName + " (Options > Controls > PhoneOS; mouse buttons work too). Works with the phone open; ignored while you type.", c.x(), y, c.w(), ui.theme.muted()) + 4;
            dev.craftphone.voice.PushToTalk.recheckConflict();
            String conflict = dev.craftphone.voice.PushToTalk.conflict();
            if (conflict != null) y += ui.wrapped(conflict, c.x(), y, c.w(), ui.theme.danger()) + 4;
        }
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Direct connection", s.directVoice, () -> { s.directVoice = !s.directVoice; os.saveSettings(); });
        y += 21;
        y += ui.wrapped(s.directVoice ? "Sound goes straight to the other players when their network allows it: less delay. They could see your IP address." : "Sound always goes through the server: a little more delay, and voice calls don't show your IP address to the others.", c.x(), y, c.w(), ui.theme.muted()) + 4;
        y = DuckingSection.render(ui, c, y);
        boolean testing = micTest != null && micTest.running();
        ui.button(new Rect(c.x(), y, c.w(), 16), testing ? "Stop microphone test" : "Test microphone (hear yourself)", testing ? false : true, () -> {
            if (micTest != null && micTest.running()) { micTest.stopLater(); micTest = null; return; }
            if (os.calls().active()) { message = "Finish your call first."; return; }
            dev.craftphone.voice.AudioEngine[] self = new dev.craftphone.voice.AudioEngine[1];
            // Loopback: your encoded voice is decoded and played back locally. Nothing leaves this computer.
            self[0] = new dev.craftphone.voice.AudioEngine(new dev.craftphone.voice.AudioEngine.Options(s.micDevice, s.speakerDevice, s.callVolume / 100f, false, false, false, s.noiseSuppression, s.autoGain),
                    (seq, opus, len) -> self[0].receive(-1, seq, java.util.Arrays.copyOf(opus, len)), null);
            micTest = self[0];
            micTest.startLater();
        });
        y += 19;
        if (testing) {
            Rect bar = new Rect(c.x(), y, c.w(), 6);
            Gfx.round(ui.ctx, bar, 3, ui.theme.card());
            Gfx.round(ui.ctx, bar.x(), bar.y(), Math.max(6, Math.round(bar.w() * Math.min(1f, micTest.micLevel() * 3))), 6, 3, ui.theme.success());
            y += 10;
            if (micTest.error() != null) y += ui.wrapped(micTest.error(), c.x(), y, c.w(), ui.theme.danger()) + 2;
        }
        y = dev.craftphone.svc.SvcDiagnostics.render(ui, c, y + 4);
        y += ui.wrapped("Calls are end-to-end encrypted, whichever way the sound goes. A changed connection setting counts from the next call. Echo cancellation removes what your speakers play (the call, Minecraft, other apps) from your mic. Headphones are still best.", c.x(), y + 2, c.w(), ui.theme.muted());
        return y + 6;
    }

    private static String next(java.util.List<String> options, String current) {
        if (options.isEmpty()) return "";
        int i = options.indexOf(current);
        return i + 1 >= options.size() ? "" : options.get(i + 1); // "" = system default, then each device in turn
    }

    private void audioChanged() { os.saveSettings(); os.calls().settingsChanged(); if (micTest != null) { micTest.stopLater(); micTest = null; } }

    @Override public void onClose() { if (micTest != null) { micTest.stopLater(); micTest = null; } }

    private int general(Ui ui, Rect c) {
        Settings s = os.settings();
        int y = c.y();
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Pause singleplayer while open", s.pauseInSingleplayer, () -> { s.pauseInSingleplayer = !s.pauseInSingleplayer; os.saveSettings(); });
        y += 21;
        y += ui.wrapped("Multiplayer never pauses; the phone is drawn over the live game.", c.x(), y, c.w(), ui.theme.muted()) + 4;
        ui.button(new Rect(c.x(), y, c.w(), 18), "Reset home screen layout", () -> {
            s.appOrder = new ArrayList<>();
            s.homeItems = new ArrayList<>();
            s.folders = new java.util.LinkedHashMap<>();
            s.folderNames = new java.util.LinkedHashMap<>();
            s.dock = new ArrayList<>(java.util.List.of("messages", "browser", "notes", "settings"));
            os.saveSettings();
            message = "Home screen reset.";
        });
        y += 21;
        ui.button(new Rect(c.x(), y, c.w(), 18), confirmReset ? "Click again to confirm" : "Restore default settings", !confirmReset ? false : true, () -> {
            if (!confirmReset) { confirmReset = true; return; }
            String url = s.backendUrl;
            Settings d = new Settings();
            d.backendUrl = url; // keep the account server so the user stays signed in
            d.pinHash = s.pinHash; d.pinSalt = s.pinSalt; // never silently drop the lock
            copy(d, s);
            os.saveSettings();
            confirmReset = false;
            message = "Defaults restored (PIN and server kept).";
        });
        return y + 22;
    }

    private static void copy(Settings from, Settings to) {
        to.themeId = from.themeId; to.accentOverride = from.accentOverride; to.sleepTimeoutSec = from.sleepTimeoutSec;
        to.pauseInSingleplayer = from.pauseInSingleplayer; to.reducedMotion = from.reducedMotion; to.clock12h = from.clock12h; to.hudToasts = from.hudToasts;
        to.doNotDisturb = from.doNotDisturb; to.notificationSound = from.notificationSound; to.privatePreviews = from.privatePreviews;
        to.phoneSize = from.phoneSize; to.appOrder = from.appOrder; to.dock = from.dock;
        to.homeItems = from.homeItems; to.folders = from.folders; to.folderNames = from.folderNames; to.homeLayout = from.homeLayout;
    }

    private int about(Ui ui, Rect c) {
        int y = c.y();
        String ver = FabricLoader.getInstance().getModContainer("craftphone").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
        String[][] rows = {{"PhoneOS", ver}, {"Minecraft", SharedConstants.getGameVersion().name()}, {"Java", System.getProperty("java.version")}};
        for (String[] r : rows) { ui.row(new Rect(c.x(), y, c.w(), 16), r[0], null, r[1], null); y += 19; }
        y += ui.wrapped("Data is stored in " + os.dir() + ". Notes, waypoints, bookmarks and settings never leave this computer. "
                + "Nothing is collected automatically; there is no telemetry.", c.x(), y + 2, c.w(), ui.theme.muted());
        return y + 6;
    }

    @Override public boolean back() {
        if (micTest != null) { micTest.stopLater(); micTest = null; }
        if (section != null) { section = null; scroll.toTop(); return true; }
        return false;
    }
    @Override public boolean mouseScrolled(double x, double y, double amount) { scroll.scroll(amount); return true; }
}
