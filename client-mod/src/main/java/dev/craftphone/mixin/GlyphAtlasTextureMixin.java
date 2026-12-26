//? file >=1.21.5
package dev.craftphone.mixin;

import dev.craftphone.ui.PhoneFont;
import java.util.function.Supplier;
import net.minecraft.client.font.GlyphAtlasTexture;
import net.minecraft.client.font.TextRenderLayerSet;
import net.minecraft.client.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which glyph atlases belong to the phone's smooth fonts. */
@Mixin(GlyphAtlasTexture.class)
abstract class GlyphAtlasTextureMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void craftphone$smooth(Supplier<String> name, TextRenderLayerSet layers, boolean hasColor, CallbackInfo ci) {
        //? if >=1.21.11
        if (name.get().startsWith("craftphone:")) PhoneFont.SMOOTH_ATLASES.add(((AbstractTexture) (Object) this).getGlTextureView());
        //? elif >=1.21.6
        //- if (name.get().startsWith("craftphone:")) ((AbstractTexture) (Object) this).setFilter(true, false);
        //? else
        //- if (name.get().startsWith("craftphone:")) { ((AbstractTexture) (Object) this).setFilter(true, false); PhoneFont.SMOOTH_ATLASES.add(this); }
        //? end
    }
}
