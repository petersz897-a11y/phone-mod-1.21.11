package dev.craftphone.mixin;

import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Puts the pointer back to where it was before the mouse turned the player's view. */
@Mixin(Mouse.class)
public interface MouseAccessor {
    @Accessor("x") void craftphone$setX(double x);
    @Accessor("y") void craftphone$setY(double y);
}
