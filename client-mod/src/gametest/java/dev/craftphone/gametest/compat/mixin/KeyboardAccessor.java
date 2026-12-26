//? file <1.21.4
package dev.craftphone.gametest.compat.mixin;

import net.minecraft.client.Keyboard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Keyboard.class)
public interface KeyboardAccessor {
    @Invoker("onChar") void craftphone$char(long window, int codePoint, int modifiers);
}
