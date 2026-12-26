//? file >=1.21.11
package dev.craftphone.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import dev.craftphone.ui.PhoneFont;
import net.minecraft.client.font.TextDrawable;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.gui.render.state.GlyphGuiElementRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Samples the phone's smooth fonts with linear filtering; Minecraft's own text keeps its crisp pixels. */
@Mixin(GlyphGuiElementRenderState.class)
abstract class GlyphGuiElementRenderStateMixin {
    @Shadow @Final private TextDrawable renderable;

    @ModifyExpressionValue(method = "textureSetup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gl/SamplerCache;get(Lcom/mojang/blaze3d/textures/FilterMode;)Lnet/minecraft/client/gl/GpuSampler;"))
    private GpuSampler craftphone$linear(GpuSampler original) {
        return PhoneFont.SMOOTH_ATLASES.contains(renderable.textureView()) ? RenderSystem.getSamplerCache().get(FilterMode.LINEAR) : original;
    }
}
