//? file <1.21.6
package dev.craftphone.mixin.old;

import dev.craftphone.ui.PhoneFont;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.util.TriState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Text layers switch every font to hard pixels before drawing; the phone's smooth fonts stay smooth. */
@Mixin(AbstractTexture.class)
abstract class AbstractTextureMixin {
    @Inject(method = "setFilter(Lnet/minecraft/util/TriState;Z)V", at = @At("HEAD"), cancellable = true)
    private void craftphone$keepSmooth(TriState blur, boolean mipmap, CallbackInfo ci) {
        if (PhoneFont.SMOOTH_ATLASES.contains(this)) ci.cancel();
    }
}
