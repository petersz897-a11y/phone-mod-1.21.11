//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.craftphone.gametest.compat.GameTestTool;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** One tick per picture at most, and the test's turn before each. */
@Mixin(MinecraftClient.class)
abstract class MinecraftClientMixin {
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/RenderTickCounter$Dynamic;beginRenderTick(JZ)I"))
    private int craftphone$testTurn(int ticks, boolean tick) {
        if (!tick || ticks == 0 || !GameTestTool.enabled()) return ticks;
        GameTestTool.beforeTick((MinecraftClient) (Object) this);
        return 1;
    }
}
