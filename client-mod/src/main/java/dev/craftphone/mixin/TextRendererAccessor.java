package dev.craftphone.mixin;

import net.minecraft.client.font.TextRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TextRenderer.class)
public interface TextRendererAccessor {
    //? if >=1.21.9
    @Accessor("fonts") TextRenderer.GlyphsProvider craftphone$fonts();
    //? else
    //- @Accessor("fontStorageAccessor") java.util.function.Function<net.minecraft.util.Identifier, net.minecraft.client.font.FontStorage> craftphone$fonts();
    //? end
}
