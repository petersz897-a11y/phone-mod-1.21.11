//? file >=1.21.5 <1.21.6
package dev.craftphone.mixin.old;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.craftphone.compat.DrawTarget;
import net.minecraft.client.gl.Framebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Text and surfaces of the flat phone have the same depth, and rounding put text in front of what is drawn over it: so it is drawn without depth, in order. */
@Mixin(targets = "net.minecraft.client.render.RenderLayer$MultiPhase")
abstract class RenderLayerMixin {
    @WrapOperation(method = "draw(Lnet/minecraft/client/render/BuiltBuffer;)V", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gl/Framebuffer;useDepthAttachment:Z"))
    private boolean craftphone$inOrder(Framebuffer framebuffer, Operation<Boolean> original) {
        return !DrawTarget.withoutDepth && original.call(framebuffer);
    }
}
