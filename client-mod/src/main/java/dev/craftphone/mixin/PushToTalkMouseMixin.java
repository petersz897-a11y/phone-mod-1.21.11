package dev.craftphone.mixin;

import dev.craftphone.voice.PushToTalk;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.Mouse;
import net.minecraft.client.input.MouseInput;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Same as {@link PushToTalkInputMixin}, for push-to-talk bound to a mouse button. */
@Mixin(Mouse.class)
public abstract class PushToTalkMouseMixin {
    @Inject(method = "onMouseButton", at = @At("HEAD"))
    private void craftphone$pttMouse(long window, MouseInput input, int action, CallbackInfo ci) {
        if (action != GLFW.GLFW_PRESS || PushToTalk.key() == null) return;
        InputUtil.Key k = KeyBindingHelper.getBoundKeyOf(PushToTalk.key());
        if (k.getCategory() == InputUtil.Type.MOUSE && k.getCode() == input.button()) PushToTalk.notePress();
    }
}
