package dev.craftphone.mixin;

import dev.craftphone.record.FrameGrabber;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Recording Studio: the finished frame (world, HUD, screens, live phone screen) right before it is shown. */
@Mixin(MinecraftClient.class)
abstract class RecordingFrameMixin {
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gl/Framebuffer;blitToScreen()V"))
    private void craftphone$recordFrame(boolean tick, CallbackInfo ci) { FrameGrabber.onFrameRendered((MinecraftClient) (Object) this); }
}
