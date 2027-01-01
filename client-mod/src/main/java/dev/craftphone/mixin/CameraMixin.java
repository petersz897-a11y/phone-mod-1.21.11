package dev.craftphone.mixin;

import dev.craftphone.render.CameraFeed;
import net.minecraft.client.render.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The phone's front camera is at the end of the player's arm, nearer than the game's own view from the front. Walls still stop it. */
@Mixin(Camera.class)
abstract class CameraMixin {
    @ModifyVariable(method = "clipToSpace", at = @At("HEAD"), argsOnly = true)
    //? if >=1.21
    private float craftphone$armsLength(float distance) { return CameraFeed.selfie() ? distance * CameraFeed.ARM : distance; }
    //? else
    //- private double craftphone$armsLength(double distance) { return CameraFeed.selfie() ? distance * CameraFeed.ARM : distance; }
    //? end
}
