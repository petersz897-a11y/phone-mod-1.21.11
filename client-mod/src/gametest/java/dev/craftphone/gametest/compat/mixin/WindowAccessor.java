//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Window.class)
public interface WindowAccessor {
    @Accessor("width") void craftphone$width(int width);
    @Accessor("height") void craftphone$height(int height);
    @Accessor("framebufferWidth") void craftphone$framebufferWidth(int width);
    @Accessor("framebufferHeight") void craftphone$framebufferHeight(int height);
}
