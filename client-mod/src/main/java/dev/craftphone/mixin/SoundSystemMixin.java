package dev.craftphone.mixin;

import dev.craftphone.voice.GameAudioDucker;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.sound.SoundCategory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Call ducking: scales the volume vanilla computes (sound x options x fades) by a runtime multiplier; options are never changed. */
@Mixin(SoundSystem.class)
public abstract class SoundSystemMixin {
    @Inject(method = "getAdjustedVolume(FLnet/minecraft/sound/SoundCategory;)F", at = @At("RETURN"), cancellable = true)
    private void craftphone$duck(float volume, SoundCategory category, CallbackInfoReturnable<Float> cir) {
        float m = GameAudioDucker.multiplier(category);
        if (m < 1f) cir.setReturnValue(cir.getReturnValueF() * m);
    }
}
