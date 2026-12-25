package dev.craftphone.apps;

import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.render.LiveScreenPolicy;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

/** Settings > Physical phone: how the phone in your hand looks and behaves. */
final class PhoneSettingsSection {
    private PhoneSettingsSection() {}

    private static final float[] SPEEDS = {0.5f, 1f, 1.5f, 2f};
    private static final String[][] METHODS = {{"both", "Keys and mouse"}, {"keyboard", "Keys only"}, {"mouse", "Mouse only"}};

    static int render(Ui ui, Rect col) {
        PhoneOS os = PhoneOS.get();
        Settings s = os.settings();
        int x = col.x(), w = col.w(), y = col.y();
        int half = (w - 4) / 2;
        ui.muted("Look", x, y); y += 11;
        ui.button(new Rect(x, y, w, 16), "Model: " + PhoneCosmetics.model(s.phoneModel).name(),
                () -> { s.phoneModel = PhoneCosmetics.next(PhoneCosmetics.MODELS, PhoneCosmetics.Model::id, s.phoneModel); os.saveSettings(); });
        y += 19;
        PhoneCosmetics.Colour colour = PhoneCosmetics.colour(s.phoneColour);
        ui.button(new Rect(x, y, w, 16), "   Colour: " + colour.name(), () -> { s.phoneColour = (s.phoneColour + 1) % PhoneCosmetics.COLOURS.size(); os.saveSettings(); });
        Gfx.circle(ui.ctx, x + 9, y + 8, 4, colour.argb());
        y += 19;
        ui.button(new Rect(x, y, w, 16), "Case: " + PhoneCosmetics.phoneCase(s.phoneCase).name(),
                () -> { s.phoneCase = PhoneCosmetics.next(PhoneCosmetics.CASES, PhoneCosmetics.Case::id, s.phoneCase); os.saveSettings(); });
        y += 19;
        ui.button(new Rect(x, y, w, 16), "Wallpaper: " + PhoneCosmetics.wallpaper(s.wallpaper).name(),
                () -> { s.wallpaper = PhoneCosmetics.next(PhoneCosmetics.WALLPAPERS, PhoneCosmetics.Wallpaper::id, s.wallpaper); os.saveSettings(); });
        y += 19;
        y = stepper(ui, x, y, w, "Brightness " + s.screenBrightness + "%", () -> s.screenBrightness = Math.max(20, s.screenBrightness - 10),
                () -> s.screenBrightness = Math.min(100, s.screenBrightness + 10));
        ui.toggle(new Rect(x, y, w, 18), "Always-on display", s.alwaysOnDisplay, () -> { s.alwaysOnDisplay = !s.alwaysOnDisplay; os.saveSettings(); });
        y += 23;

        y = liveScreen(ui, x, y, w, s, os);

        ui.muted("In your hand", x, y); y += 11;
        ui.button(new Rect(x, y, half, 15), "Main hand", s.phoneInMainHand, () -> { s.phoneInMainHand = true; os.saveSettings(); });
        ui.button(new Rect(x + half + 4, y, half, 15), "Off hand", !s.phoneInMainHand, () -> { s.phoneInMainHand = false; os.saveSettings(); });
        y += 19;
        y += ui.wrapped(s.phoneInMainHand ? "Covers the selected hotbar item while out." : "Your hotbar item stays in your main hand and works as usual.", x, y, w, ui.theme.muted()) + 3;
        y = stepper(ui, x, y, w, String.format("Size %.0f%%", s.heldScale * 100), () -> s.heldScale = Math.max(0.5f, s.heldScale - 0.05f),
                () -> s.heldScale = Math.min(1.5f, s.heldScale + 0.05f));
        y = stepper(ui, x, y, w, "Left / right " + fmt(s.heldX), () -> s.heldX = Math.max(-0.3f, s.heldX - 0.02f), () -> s.heldX = Math.min(0.3f, s.heldX + 0.02f));
        y = stepper(ui, x, y, w, "Down / up " + fmt(s.heldY), () -> s.heldY = Math.max(-0.3f, s.heldY - 0.02f), () -> s.heldY = Math.min(0.3f, s.heldY + 0.02f));
        y = stepper(ui, x, y, w, "Near / far " + fmt(-s.heldZ), () -> s.heldZ = Math.min(0.3f, s.heldZ + 0.02f), () -> s.heldZ = Math.max(-0.3f, s.heldZ - 0.02f));
        y = stepper(ui, x, y, w, "Tilt " + Math.round(s.heldTilt) + "°", () -> s.heldTilt = Math.max(-40, s.heldTilt - 5), () -> s.heldTilt = Math.min(40, s.heldTilt + 5));
        ui.button(new Rect(x, y, w, 15), "Reset position", () -> { s.heldX = s.heldY = s.heldZ = s.heldTilt = 0; s.heldScale = 1; os.saveSettings(); });
        y += 23;

        ui.muted("Using it", x, y); y += 11;
        String method = METHODS[0][1];
        for (String[] m : METHODS) if (m[0].equals(s.openMethod)) method = m[1];
        ui.button(new Rect(x, y, w, 16), "Open held phone with: " + method, () -> {
            for (int i = 0; i < METHODS.length; i++) if (METHODS[i][0].equals(s.openMethod)) { s.openMethod = METHODS[(i + 1) % METHODS.length][0]; break; }
            os.saveSettings();
        });
        y += 19;
        ui.toggle(new Rect(x, y, w, 18), "Show the open prompt", s.showOpenPrompt, () -> { s.showOpenPrompt = !s.showOpenPrompt; os.saveSettings(); }); y += 21;
        ui.toggle(new Rect(x, y, w, 18), "Left-click also opens", s.leftClickOpens, () -> { s.leftClickOpens = !s.leftClickOpens; os.saveSettings(); }); y += 21;
        ui.toggle(new Rect(x, y, w, 18), "Put away automatically", s.autoPutAway, () -> { s.autoPutAway = !s.autoPutAway; os.saveSettings(); }); y += 21;
        y += ui.wrapped("Underwater, gliding, sleeping and when changing dimension.", x, y, w, ui.theme.muted()) + 3;
        ui.toggle(new Rect(x, y, w, 18), "Phone sounds", s.phoneSounds, () -> { s.phoneSounds = !s.phoneSounds; os.saveSettings(); }); y += 21;
        float speed = s.animationSpeed;
        ui.button(new Rect(x, y, w, 16), "Animation speed: " + (speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "x", () -> {
            int i = 0;
            while (i < SPEEDS.length && SPEEDS[i] != s.animationSpeed) i++;
            s.animationSpeed = SPEEDS[(i + 1) % SPEEDS.length];
            os.saveSettings();
        });
        y += 21;
        String companion = HeldPhoneController.get().companionPresent()
                ? "This server runs the CraftPhone companion: the phone item works and other players see your phone."
                : "No CraftPhone companion on this server: your phone is client-side. Players with CraftPhone and a linked Minecraft account still see it in your hand.";
        y += ui.wrapped(companion, x, y, w, ui.theme.muted()) + 4;
        return y;
    }

    /** Live screen: the real interface on the 3D phone, its cost, and what third person shows. */
    private static int liveScreen(Ui ui, int x, int y, int w, Settings s, PhoneOS os) {
        ui.toggle(new Rect(x, y, w, 18), "Smooth edges", s.smoothEdges, () -> { s.smoothEdges = !s.smoothEdges; os.saveSettings(); });
        y += 24;
        ui.muted("Live screen", x, y); y += 11;
        ui.toggle(new Rect(x, y, w, 18), "Real interface on the 3D phone", s.liveScreen, () -> { s.liveScreen = !s.liveScreen; os.saveSettings(); });
        y += 21;
        if (s.liveScreen) {
            int k = LiveScreenPolicy.scale(s.liveScreenQuality, net.minecraft.client.MinecraftClient.getInstance().getWindow().getFramebufferHeight());
            ui.button(new Rect(x, y, w, 16), "Resolution: " + LiveScreenPolicy.QUALITIES.get(Math.max(0, Math.min(2, s.liveScreenQuality)))
                    + " (" + LiveScreenPolicy.W * k + "x" + LiveScreenPolicy.H * k + ")", () -> { s.liveScreenQuality = (s.liveScreenQuality + 1) % 3; os.saveSettings(); });
            y += 19;
            ui.button(new Rect(x, y, w, 16), "Refresh rate: " + s.liveScreenFps + " per second", () -> {
                int i = LiveScreenPolicy.RATES.indexOf(s.liveScreenFps);
                s.liveScreenFps = LiveScreenPolicy.RATES.get((i + 1) % LiveScreenPolicy.RATES.size());
                os.saveSettings();
            });
            y += 19;
            ui.toggle(new Rect(x, y, w, 18), "Performance mode", s.liveScreenAdaptive, () -> { s.liveScreenAdaptive = !s.liveScreenAdaptive; os.saveSettings(); });
            y += 21;
            y += ui.wrapped("Lowers the refresh rate while the game runs slowly. Calls always refresh every frame.", x, y, w, ui.theme.muted()) + 3;
        }
        LiveScreenPolicy.Privacy privacy = LiveScreenPolicy.Privacy.of(s.thirdPersonScreen);
        ui.button(new Rect(x, y, w, 16), "Third person shows: " + privacy.label, () -> { s.thirdPersonScreen = privacy.next().id; os.saveSettings(); });
        y += 19;
        y += ui.wrapped("Your F5 view and what other players are told about your screen. They never receive its picture.", x, y, w, ui.theme.muted()) + 4;
        return y;
    }

    private static int stepper(Ui ui, int x, int y, int w, String label, Runnable minus, Runnable plus) {
        int bw = 22;
        PhoneOS os = PhoneOS.get();
        ui.button(new Rect(x, y, bw, 15), "-", () -> { minus.run(); os.saveSettings(); });
        ui.centered(label, x + w / 2, y + 4, ui.theme.text());
        ui.button(new Rect(x + w - bw, y, bw, 15), "+", () -> { plus.run(); os.saveSettings(); });
        return y + 18;
    }

    private static String fmt(float v) { return String.format("%+.2f", v); }
}
