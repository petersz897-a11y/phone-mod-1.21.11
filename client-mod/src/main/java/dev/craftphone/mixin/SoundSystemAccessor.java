package dev.craftphone.mixin;

import net.minecraft.client.sound.SoundSystem;
import net.minecraft.sound.SoundCategory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The sound system's real volume calculation (with call ducking applied), for tests. */
@Mixin(SoundSystem.class)
public interface SoundSystemAccessor {
    @Invoker("getAdjustedVolume")
    float craftphone$adjustedVolume(float volume, SoundCategory category);
}
