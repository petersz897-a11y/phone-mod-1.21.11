//? file >=1.21.6 <1.21.9
package dev.craftphone.mixin.old;

import dev.craftphone.render.LiveScreen;
import net.fabricmc.fabric.impl.client.rendering.SpecialGuiElementRegistryImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fabric API before 0.131 (the last one for 1.21.6 and 1.21.7) throws when a second GuiRenderer is made; the live screen's needs no elements of other mods. */
@Mixin(value = SpecialGuiElementRegistryImpl.class, remap = false)
abstract class SpecialGuiElementRegistryMixin {
    @Inject(method = "onReady", at = @At("HEAD"), cancellable = true)
    private static void craftphone$onlyTheGames(CallbackInfo ci) {
        if (LiveScreen.creating) ci.cancel();
    }
}
