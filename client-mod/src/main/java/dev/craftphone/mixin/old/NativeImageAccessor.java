//? file <1.21.5
package dev.craftphone.mixin.old;

import net.minecraft.client.texture.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Where an image's pixels are; newer versions tell. */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {
    @Accessor("pointer") long craftphone$pointer();
}
