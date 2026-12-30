//? file >=1.21.6
package dev.craftphone.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.craftphone.render.LiveScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Points the live screen's own GuiRenderer at its off-screen framebuffer: output target, projection size and scissor
 * scale. GuiRenderer reads all three from the main window; for every other instance (vanilla's) nothing changes.
 * From 26.1 on it reads the size and scale from a state object, which LiveScreen lends its own values.
 */
@Mixin(GuiRenderer.class)
abstract class GuiRendererMixin {
    @WrapOperation(method = "renderPreparedDraws", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MinecraftClient;getFramebuffer()Lnet/minecraft/client/gl/Framebuffer;"))
    private Framebuffer craftphone$target(MinecraftClient client, Operation<Framebuffer> original) {
        Framebuffer fb = LiveScreen.targetFor(this);
        return fb != null ? fb : original.call(client);
    }

    //? if <26.1
    @WrapOperation(method = "renderPreparedDraws", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getFramebufferWidth()I"))
    private int craftphone$width(Window window, Operation<Integer> original) {
        int k = LiveScreen.scaleFor(this);
        return k > 0 ? LiveScreen.W * k : original.call(window);
    }

    @WrapOperation(method = {"renderPreparedDraws", "enableScissor"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getFramebufferHeight()I"))
    private int craftphone$height(Window window, Operation<Integer> original) {
        int k = LiveScreen.scaleFor(this);
        return k > 0 ? LiveScreen.H * k : original.call(window);
    }

    /** The live screen is drawn in real pixels already. */
    @WrapOperation(method = {"renderPreparedDraws", "enableScissor"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getScaleFactor()I"))
    private int craftphone$pixels(Window window, Operation<Integer> original) {
        return LiveScreen.scaleFor(this) > 0 ? 1 : original.call(window);
    }

    /** How finely items are drawn before they are placed. */
    @WrapOperation(method = {"getWindowScaleFactor", "prepareSpecialElements"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/Window;getScaleFactor()I"))
    private int craftphone$scale(Window window, Operation<Integer> original) {
        int k = LiveScreen.scaleFor(this);
        return k > 0 ? k : original.call(window);
    }
    //? end
}
