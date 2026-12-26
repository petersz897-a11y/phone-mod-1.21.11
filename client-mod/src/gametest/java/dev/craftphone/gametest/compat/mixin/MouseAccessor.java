//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Mouse.class)
public interface MouseAccessor {
    @Invoker("onMouseButton") void craftphone$button(long window, int button, int action, int modifiers);
    @Invoker("onMouseScroll") void craftphone$scroll(long window, double horizontal, double vertical);
    @Invoker("onCursorPos") void craftphone$move(long window, double x, double y);
}
