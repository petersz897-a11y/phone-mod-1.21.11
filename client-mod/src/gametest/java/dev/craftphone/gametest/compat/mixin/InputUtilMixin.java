//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import dev.craftphone.gametest.compat.GameTestTool;
import dev.craftphone.gametest.compat.TestInput;
import net.minecraft.client.util.InputUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The test's keys instead of the real ones, and the real cursor stays free. */
@Mixin(InputUtil.class)
abstract class InputUtilMixin {
    @Inject(method = "isKeyPressed", at = @At("HEAD"), cancellable = true)
    private static void craftphone$testKeys(long window, int key, CallbackInfoReturnable<Boolean> cir) { if (GameTestTool.enabled()) cir.setReturnValue(TestInput.isKeyDown(key)); }

    @Inject(method = {"setKeyboardCallbacks", "setMouseCallbacks", "setCursorParameters"}, at = @At("HEAD"), cancellable = true)
    private static void craftphone$notReal(CallbackInfo ci) { if (GameTestTool.enabled()) ci.cancel(); }
}
