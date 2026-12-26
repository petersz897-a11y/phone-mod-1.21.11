//? file <1.19.3
package dev.craftphone.gametest.compat;

import net.minecraft.client.option.GameOptions;
import net.minecraft.sound.SoundCategory;

/** The volume sliders the way newer versions give them. */
public record SoundVolume(GameOptions options, SoundCategory category) {
    public Double getValue() { return (double) options.getSoundVolume(category); }
    public void setValue(double volume) { options.setSoundVolume(category, (float) volume); }
}
