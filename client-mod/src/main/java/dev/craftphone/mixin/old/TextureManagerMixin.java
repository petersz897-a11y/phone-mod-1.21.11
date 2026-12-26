//? file <1.21.5
package dev.craftphone.mixin.old;

import dev.craftphone.compat.GlDevice;
import dev.craftphone.ui.PhoneFont;
import net.minecraft.client.font.GlyphAtlasTexture;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers which glyph atlases belong to the phone's smooth fonts; only here do these versions tell whose they are. */
@Mixin(TextureManager.class)
abstract class TextureManagerMixin {
    @Inject(method = "registerTexture(Lnet/minecraft/util/Identifier;Lnet/minecraft/client/texture/AbstractTexture;)V", at = @At("TAIL"))
    private void craftphone$smooth(Identifier id, AbstractTexture texture, CallbackInfo ci) {
        if (!(texture instanceof GlyphAtlasTexture) || !id.getNamespace().equals("craftphone")) return;
        GlDevice.smooth(texture, false);
        PhoneFont.SMOOTH_ATLASES.add(texture);
    }
}
