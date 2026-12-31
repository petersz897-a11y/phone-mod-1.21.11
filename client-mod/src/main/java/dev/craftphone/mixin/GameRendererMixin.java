package dev.craftphone.mixin;

import dev.craftphone.render.CameraFeed;
import dev.craftphone.render.LiveScreen;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
//? if >=1.21.6
import net.minecraft.client.render.fog.FogRenderer;
//? end
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Frame hooks for the live screen: timing at the start, the off-screen refresh after the frame's own GUI pass. */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    //? if >=1.21.6
    @Shadow @Final private FogRenderer fogRenderer;
    //? end

    @Inject(method = "render(Lnet/minecraft/client/render/RenderTickCounter;Z)V", at = @At("HEAD"))
    private void craftphone$frameStart(RenderTickCounter counter, boolean tick, CallbackInfo ci) { LiveScreen.beginFrame(); }

    /** The world is drawn, the hand not yet: what the phone's camera sees. */
    @Inject(method = "renderHand", at = @At("HEAD"))
    private void craftphone$worldDrawn(CallbackInfo ci) { CameraFeed.worldDrawn(); }

    @Inject(method = "render(Lnet/minecraft/client/render/RenderTickCounter;Z)V", at = @At("TAIL"))
    private void craftphone$frameEnd(RenderTickCounter counter, boolean tick, CallbackInfo ci) {
        //? if >=1.21.6
        LiveScreen.endFrame(fogRenderer);
        //? else
        //- LiveScreen.endFrame();
        //? end
    }
}
