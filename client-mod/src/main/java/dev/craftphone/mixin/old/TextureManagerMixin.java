//? file <1.21.5
package dev.craftphone.mixin.old;

import dev.craftphone.compat.GlDevice;
import dev.craftphone.ui.PhoneFont;
import net.minecraft.client.font.GlyphAtlasTexture;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Remembers which glyph atlases belong to the phone's smooth fonts; only here do these versions tell whose they are.
 * Before 1.20 it also destroys the phone's textures completely.
 */
@Mixin(TextureManager.class)
abstract class TextureManagerMixin {
    @Inject(method = "registerTexture(Lnet/minecraft/util/Identifier;Lnet/minecraft/client/texture/AbstractTexture;)V", at = @At("TAIL"))
    private void craftphone$smooth(Identifier id, AbstractTexture texture, CallbackInfo ci) {
        if (!(texture instanceof GlyphAtlasTexture) || !id.getNamespace().equals("craftphone")) return;
        GlDevice.smooth(texture, false); // leaves it bound
        try (NativeImage empty = new NativeImage(NativeImage.Format.LUMINANCE, 256, 256, true)) { empty.upload(0, 0, 0, false); } // or leftovers in the gaps between the glyphs show beside the letters
        PhoneFont.SMOOTH_ATLASES.add(texture);
    }
    //? if <1.20

    //- @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final private java.util.Map<Identifier, AbstractTexture> textures;
    //- @org.spongepowered.asm.mixin.Shadow private void closeTexture(Identifier id, AbstractTexture texture) { }

    //- /** As from 1.20 on. These versions keep the texture under its name with its number given back: the next one of that name gets the same number, and is then deleted as the old one. */
    //- @Inject(method = "destroyTexture", at = @At("HEAD"), cancellable = true)
    //- private void craftphone$destroy(Identifier id, CallbackInfo ci) {
    //-     if (!id.getNamespace().equals("craftphone")) return;
    //-     AbstractTexture texture = textures.remove(id);
    //-     if (texture != null) closeTexture(id, texture);
    //-     ci.cancel();
    //- }
    //? end
}
