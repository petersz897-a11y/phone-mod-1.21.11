//? file =1.21.5
package dev.craftphone.mixin.old;

import net.minecraft.client.gl.GlGpuBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 1.21.5 unmaps whichever buffer is bound, not the one that is closed; the recorder has several mapped at once. */
@Mixin(GlGpuBuffer.class)
public interface GlGpuBufferAccessor {
    @Accessor("id") int craftphone$id();
}
