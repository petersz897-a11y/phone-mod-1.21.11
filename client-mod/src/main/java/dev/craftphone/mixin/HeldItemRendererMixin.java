package dev.craftphone.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.render.HeldPhoneRenderer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** First person: draws the 3D phone (and the hand holding it) instead of whatever is in that hand. */
@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Shadow
    private void renderArmHoldingItem(MatrixStack matrices, OrderedRenderCommandQueue queue, int light, float equipProgress, float swingProgress, Arm arm) {}

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void craftphone$renderPhone(AbstractClientPlayerEntity player, float tickProgress, float pitch, Hand hand, float swingProgress, ItemStack item,
                                        float equipProgress, MatrixStack matrices, OrderedRenderCommandQueue queue, int light, CallbackInfo ci) {
        HeldPhoneController ctl = HeldPhoneController.get();
        if (!ctl.hold().visible() || player != MinecraftClient.getInstance().player) return;
        Hand phoneHand = ctl.inOffHand(player) ? Hand.OFF_HAND : Hand.MAIN_HAND;
        if (hand != phoneHand) return;
        Arm arm = hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        // Without the sway of turning, walking and being hurt, which vanilla has already put into the pose: the phone is there to be read.
        matrices.push();
        matrices.peek().loadIdentity();
        matrices.multiplyPositionMatrix(new Matrix4f(RenderSystem.getModelViewMatrix()).invert()); // straight in front of the camera
        HeldPhoneRenderer.firstPerson(matrices, queue, light, arm, tickProgress, swingProgress, !player.isInvisible(), this::renderArmHoldingItem);
        matrices.pop();
        ci.cancel();
    }
}
