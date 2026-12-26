//? file <1.21.6
package dev.craftphone.mixin.old;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.craftphone.compat.HudElementRegistry;
import dev.craftphone.compat.VanillaHudElements;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;

/** The phone's parts of the HUD, for versions whose Fabric API can't attach them. */
@Mixin(InGameHud.class)
abstract class InGameHudMixin {
    @WrapMethod(method = "renderMiscOverlays")
    private void craftphone$overlays(DrawContext ctx, RenderTickCounter counter, Operation<Void> original) {
        HudElementRegistry.render(VanillaHudElements.MISC_OVERLAYS, original::call, ctx, counter);
    }

    @WrapMethod(method = "renderCrosshair")
    private void craftphone$crosshair(DrawContext ctx, RenderTickCounter counter, Operation<Void> original) {
        HudElementRegistry.render(VanillaHudElements.CROSSHAIR, original::call, ctx, counter);
    }

    @WrapMethod(method = "renderChat")
    private void craftphone$chat(DrawContext ctx, RenderTickCounter counter, Operation<Void> original) {
        HudElementRegistry.render(VanillaHudElements.CHAT, original::call, ctx, counter);
    }
}
