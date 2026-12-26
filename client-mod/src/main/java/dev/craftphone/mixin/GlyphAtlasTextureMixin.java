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
    //? if >=26.4
    //- @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final private net.minecraft.client.renderer.texture.TextureResources texture;
    //- @Inject(method = "<init>", at = @At("TAIL"))
    //- private void craftphone$smooth(net.minecraft.client.renderer.texture.TextureManager textures, net.minecraft.resources.Identifier id, net.minecraft.client.gui.font.GlyphRenderTypes layers, boolean hasColor, CallbackInfo ci) {
    //? else
    @Inject(method = "<init>", at = @At("TAIL"))
    private void craftphone$smooth(Supplier<String> name, TextRenderLayerSet layers, boolean hasColor, CallbackInfo ci) {
    //? end
        //? if >=26.4
        //- if (id.getNamespace().equals("craftphone")) PhoneFont.SMOOTH_ATLASES.add(texture.textureView());
        //? elif >=1.21.11
        if (name.get().startsWith("craftphone:")) PhoneFont.SMOOTH_ATLASES.add(((AbstractTexture) (Object) this).getGlTextureView());
        //? elif >=1.21.6
        //- if (name.get().startsWith("craftphone:")) ((AbstractTexture) (Object) this).setFilter(true, false);
        //? else
        //- if (name.get().startsWith("craftphone:")) { ((AbstractTexture) (Object) this).setFilter(true, false); PhoneFont.SMOOTH_ATLASES.add(this); }
        //? end
    }
}
