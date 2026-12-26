//? file <1.19.3
package dev.craftphone.mixin.old;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftClient.class)
public interface FpsAccessor {
    @Accessor("currentFps") static int craftphone$fps() { throw new AssertionError(); }
}
