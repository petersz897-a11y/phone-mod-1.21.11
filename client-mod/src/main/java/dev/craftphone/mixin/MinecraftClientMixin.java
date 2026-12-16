package dev.craftphone.mixin;

import dev.craftphone.hold.HeldPhoneController;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Right-click (and optionally left-click) with the phone in hand opens it instead of using/attacking with an item. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void craftphone$use(CallbackInfo ci) {
        if (HeldPhoneController.get().onUse((MinecraftClient) (Object) this)) ci.cancel();
    }

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void craftphone$attack(CallbackInfoReturnable<Boolean> cir) {
        if (HeldPhoneController.get().onAttack()) cir.setReturnValue(false);
    }
}
