package dev.craftphone.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.craftphone.record.RecordingStudio;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Recording Studio: leaves the encoder its share of the graphics card. */
//? if >=1.21.2
@Mixin(net.minecraft.client.option.InactivityFpsLimiter.class)
//? else
//- @Mixin(net.minecraft.client.MinecraftClient.class)
//? end
abstract class RecordingFrameLimitMixin {
    //? if >=1.21.2
    @ModifyReturnValue(method = "update", at = @At("RETURN"))
    //? else
    //- @ModifyReturnValue(method = "getFramerateLimit", at = @At("RETURN"))
    //? end
    private int craftphone$recordingLimit(int limit) { return RecordingStudio.frameLimit(limit); }
}
