//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import dev.craftphone.gametest.compat.GameTestTool;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What the person at the computer does with the window has no part in the test. */
@Mixin(Window.class)
abstract class WindowMixin {
    @Inject(method = {"onWindowFocusChanged", "onCursorEnterChanged", "onMinimizeChanged", "onWindowSizeChanged", "onFramebufferSizeChanged"}, at = @At("HEAD"), cancellable = true)
    private void craftphone$ignore(CallbackInfo ci) { if (GameTestTool.enabled()) ci.cancel(); }
}
