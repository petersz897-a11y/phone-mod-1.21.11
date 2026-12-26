//? file <1.21.6
package dev.craftphone.mixin.old;

import dev.craftphone.compat.DrawTarget;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Render layers ask here where to draw: into the phone's own textures while one of those is being drawn. */
@Mixin(MinecraftClient.class)
abstract class DrawTargetMixin {
    @Inject(method = "getFramebuffer", at = @At("HEAD"), cancellable = true)
    private void craftphone$target(CallbackInfoReturnable<Framebuffer> cir) {
        if (DrawTarget.current != null) cir.setReturnValue(DrawTarget.current);
    }
}
