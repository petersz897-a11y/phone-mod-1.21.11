//? file >=1.21.6 <1.21.7
package dev.craftphone.mixin.old;

import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * This version puts only a hundredth of a unit between the layers of the interface. The phone has so many that rounding
 * lets text shine through what is drawn over it. A whole unit, as Minecraft itself has it from 1.21.7 on.
 */
@Mixin(GuiRenderer.class)
abstract class GuiDepthMixin {
    @ModifyConstant(method = "prepareSimpleElement", constant = @Constant(floatValue = 0.01f))
    private float craftphone$apart(float hundredth) { return 1; }
}
