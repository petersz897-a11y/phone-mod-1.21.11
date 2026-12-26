//? file <1.21.6
package dev.craftphone.mixin.old;

import dev.craftphone.compat.InputScreen;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Newer versions draw a screen's background before the screen itself; here only Minecraft's own screens do. */
@Mixin(Screen.class)
abstract class ScreenMixin {
    @Inject(method = "renderWithTooltip", at = @At("HEAD"))
    private void craftphone$background(DrawContext ctx, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if ((Object) this instanceof InputScreen screen) screen.renderBackground(ctx, mouseX, mouseY, delta);
    }
}
