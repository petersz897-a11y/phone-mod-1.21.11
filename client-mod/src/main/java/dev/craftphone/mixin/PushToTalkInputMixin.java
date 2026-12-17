package dev.craftphone.mixin;

import dev.craftphone.voice.PushToTalk;
import net.minecraft.client.Keyboard;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Push-to-talk presses shorter than a client tick still count (toggle mode taps); the state itself is polled per tick. */
@Mixin(Keyboard.class)
public abstract class PushToTalkInputMixin {
    @Inject(method = "onKey", at = @At("HEAD"))
    private void craftphone$pttKey(long window, int action, KeyInput input, CallbackInfo ci) {
        if (action == GLFW.GLFW_PRESS && PushToTalk.key() != null && PushToTalk.key().matchesKey(input)) PushToTalk.notePress();
    }
}
