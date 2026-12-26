//? file <1.21.6
package dev.craftphone.mixin.old;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.craftphone.compat.HudElementRegistry;
import dev.craftphone.compat.VanillaHudElements;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The phone's parts of the HUD, for versions whose Fabric API can't attach them. */
@Mixin(InGameHud.class)
abstract class InGameHudMixin {
    //? if >=1.20.5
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
    //? elif >=1.20
    //- /** The overlays are drawn, the hotbar is next. */
    //- @org.spongepowered.asm.mixin.injection.Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/network/ClientPlayerInteractionManager;getCurrentGameMode()Lnet/minecraft/world/GameMode;", ordinal = 0))
    //- private void craftphone$overlays(DrawContext ctx, float counter, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
    //-     HudElementRegistry.render(VanillaHudElements.MISC_OVERLAYS, (c, t) -> {}, ctx, counter);
    //- }
    //-
    //- @WrapMethod(method = "renderCrosshair")
    //- private void craftphone$crosshair(DrawContext ctx, Operation<Void> original) {
    //-     HudElementRegistry.render(VanillaHudElements.CROSSHAIR, (c, t) -> original.call(c), ctx, 1);
    //- }
    //-
    //- @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/hud/ChatHud;render(Lnet/minecraft/client/gui/DrawContext;III)V"))
    //- private void craftphone$chat(net.minecraft.client.gui.hud.ChatHud hud, DrawContext ctx, int tick, int mx, int my, Operation<Void> original, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) float counter) {
    //-     HudElementRegistry.render(VanillaHudElements.CHAT, (c, t) -> original.call(hud, c, tick, mx, my), ctx, counter);
    //- }
    //? else
    //- /** The overlays are drawn, the hotbar is next. */
    //- @org.spongepowered.asm.mixin.injection.Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/network/ClientPlayerInteractionManager;getCurrentGameMode()Lnet/minecraft/world/GameMode;", ordinal = 0))
    //- private void craftphone$overlays(net.minecraft.client.util.math.MatrixStack m, float counter, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
    //-     HudElementRegistry.render(VanillaHudElements.MISC_OVERLAYS, (c, t) -> {}, DrawContext.of(m), counter);
    //- }
    //-
    //- @WrapMethod(method = "renderCrosshair")
    //- private void craftphone$crosshair(net.minecraft.client.util.math.MatrixStack m, Operation<Void> original) {
    //-     HudElementRegistry.render(VanillaHudElements.CROSSHAIR, (c, t) -> original.call(c.getMatrices()), DrawContext.of(m), 1);
    //- }
    //-
    //- @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/hud/ChatHud;render(Lnet/minecraft/client/util/math/MatrixStack;III)V"))
    //- private void craftphone$chat(net.minecraft.client.gui.hud.ChatHud hud, net.minecraft.client.util.math.MatrixStack m, int tick, int mx, int my, Operation<Void> original, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) float counter) {
    //-     HudElementRegistry.render(VanillaHudElements.CHAT, (c, t) -> original.call(hud, c.getMatrices(), tick, mx, my), DrawContext.of(m), counter);
    //- }
    //? end
}
