package dev.craftphone.voice;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;

/**
 * Lowers Minecraft's sounds while a call is live. Nothing is written to the game's options: a runtime multiplier is
 * applied inside the sound system's volume calculation (SoundSystemMixin), so the player's own volume settings, even
 * if changed mid-call, stay exactly as they are, and there is nothing to restore after a call ends, the connection
 * drops, the world or audio device changes, or the game closes.
 */
public final class GameAudioDucker {
    private static final SoundCategory[] CATEGORIES = SoundCategory.values();
    private static final DuckRamp ramp = new DuckRamp();
    private static volatile float[] multipliers = ones();
    private static long lastNanos;

    private GameAudioDucker() {}

    private static float[] ones() { float[] a = new float[CATEGORIES.length]; java.util.Arrays.fill(a, 1f); return a; }

    /** Read on the sound thread for every volume calculation. MASTER is never ducked itself (it scales everything). */
    public static float multiplier(SoundCategory category) { return multipliers[category.ordinal()]; }

    public static float level() { return ramp.level(); }

    /** Whether ducking should be on now: a call with live audio and the setting enabled. */
    static boolean wanted(Settings s, CallManager calls) { return s.duckGameAudio && calls.state() == CallManager.State.IN_CALL && calls.engine() != null; }

    public static void tick(MinecraftClient client) {
        long now = System.nanoTime();
        long dt = lastNanos == 0 ? 50 : (now - lastNanos) / 1_000_000;
        lastNanos = now;
        Settings s = PhoneOS.get().settings();
        float level = ramp.step(wanted(s, PhoneOS.get().calls()), dt, s.duckSpeedMs);
        float[] next = new float[CATEGORIES.length];
        boolean changed = false;
        for (SoundCategory c : CATEGORIES) {
            int pct = c == SoundCategory.MASTER ? 0 : s.duckLevels == null ? 0 : s.duckLevels.getOrDefault(c.getName(), 0);
            next[c.ordinal()] = DuckRamp.multiplier(level, s.duckIntensity, pct);
            changed |= next[c.ordinal()] != multipliers[c.ordinal()]; // exact: the last small step must land too
        }
        if (!changed) return;
        multipliers = next;
        //? if >=1.21.9
        if (client.getSoundManager() != null) client.getSoundManager().refreshSoundVolumes(SoundCategory.MASTER); // re-applies to playing sounds
        //? else
        //- if (client.getSoundManager() != null) client.getSoundManager().updateSoundVolume(SoundCategory.VOICE, 1); // re-applies to all playing sounds; MASTER would set the overall volume
        //? end
    }

    /** Game closing: back to normal at once. */
    public static void reset() { ramp.reset(); multipliers = ones(); lastNanos = 0; }
}
