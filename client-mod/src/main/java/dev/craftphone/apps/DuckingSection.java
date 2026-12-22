package dev.craftphone.apps;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import dev.craftphone.voice.DuckRamp;

import java.util.Map;

/** Settings > Calls & audio: lowering Minecraft's sounds during calls. */
final class DuckingSection {
    private DuckingSection() {}

    private static final int[] SPEEDS = {150, 400, 1000};
    private static final String[] SPEED_NAMES = {"Fast", "Normal", "Slow"};
    private static final String[][] CATEGORIES = {{"music", "Music"}, {"record", "Jukebox"}, {"weather", "Weather"}, {"ambient", "Ambient"},
            {"block", "Blocks"}, {"hostile", "Hostile mobs"}, {"neutral", "Friendly mobs"}, {"player", "Players"}, {"voice", "Voice"}};

    static int render(Ui ui, Rect c, int y) {
        PhoneOS os = PhoneOS.get();
        Settings s = os.settings();
        ui.muted("Game sounds during calls", c.x() + 2, y); y += 11;
        ui.toggle(new Rect(c.x(), y, c.w(), 18), "Lower game sounds", s.duckGameAudio, () -> { s.duckGameAudio = !s.duckGameAudio; os.saveSettings(); });
        y += 21;
        if (!s.duckGameAudio) return y;
        y = stepper(ui, c, y, "Intensity " + s.duckIntensity + "%", () -> s.duckIntensity = Math.max(0, s.duckIntensity - 10), () -> s.duckIntensity = Math.min(100, s.duckIntensity + 10));
        int si = 1;
        for (int i = 0; i < SPEEDS.length; i++) if (SPEEDS[i] == s.duckSpeedMs) si = i;
        int next = SPEEDS[(si + 1) % SPEEDS.length];
        ui.button(new Rect(c.x(), y, c.w(), 15), "Fade: " + SPEED_NAMES[si] + " (" + s.duckSpeedMs + " ms)", () -> { s.duckSpeedMs = next; os.saveSettings(); });
        y += 18;
        if (s.duckLevels == null) s.duckLevels = DuckRamp.defaultLevels();
        Map<String, Integer> lv = s.duckLevels;
        for (String[] cat : CATEGORIES) {
            int v = lv.getOrDefault(cat[0], 0);
            y = stepper(ui, c, y, cat[1] + " -" + v + "%", () -> lv.put(cat[0], Math.max(0, v - 10)), () -> lv.put(cat[0], Math.min(100, v + 10)));
        }
        ui.button(new Rect(c.x(), y, c.w(), 15), "Reset levels", () -> { s.duckLevels = DuckRamp.defaultLevels(); s.duckIntensity = 100; s.duckSpeedMs = 400; os.saveSettings(); });
        y += 18;
        y += ui.wrapped("Your game volume settings are never changed; sounds come back as soon as the call ends.", c.x(), y, c.w(), ui.theme.muted()) + 4;
        return y;
    }

    private static int stepper(Ui ui, Rect c, int y, String label, Runnable minus, Runnable plus) {
        int bw = 22;
        PhoneOS os = PhoneOS.get();
        ui.button(new Rect(c.x(), y, bw, 15), "-", () -> { minus.run(); os.saveSettings(); });
        ui.centered(label, c.x() + c.w() / 2, y + 4, ui.theme.text());
        ui.button(new Rect(c.right() - bw, y, bw, 15), "+", () -> { plus.run(); os.saveSettings(); });
        return y + 18;
    }
}
