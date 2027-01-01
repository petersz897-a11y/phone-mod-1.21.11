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

    //? if >=1.21.11
    @Shadow @Final private net.minecraft.client.gl.GlobalSettings globalSettings;
    @Shadow @Final private net.minecraft.client.render.Camera camera;
    @Shadow public abstract void updateCamera(RenderTickCounter counter);

    /** This version places the camera before the world is drawn, and its shaders know where it is. */
    private void craftphone$placeCamera(RenderTickCounter counter) {
        net.minecraft.client.MinecraftClient c = net.minecraft.client.MinecraftClient.getInstance();
        updateCamera(counter);
        globalSettings.set(c.getWindow().getFramebufferWidth(), c.getWindow().getFramebufferHeight(), c.options.getGlintStrength().getValue(), c.world.getTime(), counter,
                c.options.getMenuBackgroundBlurrinessValue(), camera, c.options.getTextureFiltering().getValue() == net.minecraft.client.option.TextureFilteringMode.RGSS);
    }
    //? end

    /** The phone's front camera: the world once more, as vanilla does for its panorama, and before the player's own view, which then covers it. */
    //? if >=1.21
    @Shadow public abstract void renderWorld(RenderTickCounter counter);

    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void craftphone$selfie(RenderTickCounter counter, CallbackInfo ci) {
    //? elif >=1.20.5
    //- @Shadow public abstract void renderWorld(float tickDelta, long limitTime);
    //-
    //- @Inject(method = "renderWorld", at = @At("HEAD"))
    //- private void craftphone$selfie(float tickDelta, long limitTime, CallbackInfo ci) {
    //? else
    //- @Shadow public abstract void renderWorld(float tickDelta, long limitTime, net.minecraft.client.util.math.MatrixStack matrices);
    //-
    //- @Inject(method = "renderWorld", at = @At("HEAD"))
    //- private void craftphone$selfie(float tickDelta, long limitTime, net.minecraft.client.util.math.MatrixStack matrices, CallbackInfo ci) {
    //? end
        if (!CameraFeed.beginSelfie()) return;
        try {
            //? if >=1.21.11
            craftphone$placeCamera(counter);
            //? end
            //? if >=1.21
            renderWorld(counter);
            //? elif >=1.20.5
            //- renderWorld(tickDelta, limitTime);
            //? else
            //- renderWorld(tickDelta, limitTime, new net.minecraft.client.util.math.MatrixStack());
            //? end
        } finally { CameraFeed.endSelfie(); }
        //? if >=1.21.11
        craftphone$placeCamera(counter);
        //? end
    }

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
