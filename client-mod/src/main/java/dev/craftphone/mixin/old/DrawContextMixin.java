//? file >=1.20 <1.21.6
package dev.craftphone.mixin.old;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.craftphone.render.LiveScreen;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Clipping on the live screen: measured on its own texture instead of the window. */
@Mixin(DrawContext.class)
abstract class DrawContextMixin {
    @WrapOperation(method = "setScissor", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getFramebufferHeight()I"))
    private int craftphone$height(Window window, Operation<Integer> original) {
        return LiveScreen.isRendering() ? (int) (LiveScreen.H * LiveScreen.pixelsPerUnit()) : original.call(window);
    }

    @WrapOperation(method = "setScissor", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getScaleFactor()D"))
    private double craftphone$scale(Window window, Operation<Double> original) {
        return LiveScreen.isRendering() ? LiveScreen.pixelsPerUnit() : original.call(window);
    }
}
