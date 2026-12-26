//? file <1.21.6
package dev.craftphone.mixin.old;

import dev.craftphone.ui.PhoneFont;
import net.minecraft.client.texture.AbstractTexture;
//? if >=1.21.4
import net.minecraft.util.TriState;
//? end
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Text layers switch every font to hard pixels before drawing; the phone's smooth fonts stay smooth. */
@Mixin(AbstractTexture.class)
abstract class AbstractTextureMixin {
    //? if <1.21.4
    //- @org.spongepowered.asm.mixin.injection.ModifyVariable(method = "setFilter(ZZ)V", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    //- private boolean craftphone$keepSmooth(boolean blur) { return blur || PhoneFont.SMOOTH_ATLASES.contains(this); }
    //? else
    @Inject(method = "setFilter(Lnet/minecraft/util/TriState;Z)V", at = @At("HEAD"), cancellable = true)
    private void craftphone$keepSmooth(TriState blur, boolean mipmap, CallbackInfo ci) {
        if (PhoneFont.SMOOTH_ATLASES.contains(this)) ci.cancel();
    }
    //? end
}
