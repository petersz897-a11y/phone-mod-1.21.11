package dev.craftphone.voice;

import java.util.Map;

/**
 * How far game sounds are lowered for a call: a level that ramps between 0 (normal) and 1 (fully ducked) at a set
 * speed, and the per-category multiplier it gives. Pure, so it is unit-tested; {@link GameAudioDucker} drives it.
 */
public final class DuckRamp {
    private float level;

    public float level() { return level; }

    /** Moves towards ducked (or back) by the time elapsed; rampMs is the time for a full 0 to 1 change (0 = instant). */
    public float step(boolean duck, long dtMs, int rampMs) {
        float d = rampMs <= 0 ? 1f : Math.max(0, dtMs) / (float) rampMs;
        level = duck ? Math.min(1f, level + d) : Math.max(0f, level - d);
        return level;
    }

    public void reset() { level = 0; }

    /**
     * Volume multiplier for one category: 1 - eased(level) x intensity x category level, both in percent.
     * The ease (smoothstep) avoids audible steps at the start and end of the ramp.
     */
    public static float multiplier(float level, int intensityPct, int categoryPct) {
        float l = Math.max(0, Math.min(1, level));
        float eased = l * l * (3 - 2 * l);
        float cut = eased * clampPct(intensityPct) / 100f * clampPct(categoryPct) / 100f;
        return 1f - cut;
    }

    private static int clampPct(int p) { return Math.max(0, Math.min(100, p)); }

    /** How much each category is lowered by default (percent). The phone's own UI sounds and other voice chat stay. */
    public static Map<String, Integer> defaultLevels() {
        return new java.util.LinkedHashMap<>(Map.of("music", 80, "record", 80, "weather", 70, "ambient", 70, "block", 50,
                "hostile", 40, "neutral", 50, "player", 50, "voice", 0, "ui", 0));
    }
}
