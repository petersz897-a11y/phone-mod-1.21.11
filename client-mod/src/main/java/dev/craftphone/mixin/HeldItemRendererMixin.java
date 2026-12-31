package dev.craftphone.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.render.CameraFeed;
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

/** First person: draws the 3D phone (and the hand holding it) instead of whatever is in that hand, and the other hand only when it is needed. */
@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Shadow
    //? if >=26.3
    //- private void renderPlayerArm(PoseStack matrices, SubmitNodeCollector queue, int light, float equipProgress, float swingProgress, HumanoidArm arm, net.minecraft.client.renderer.state.level.PlayerRenderState state) {}
    //? elif >=1.21.9
    private void renderArmHoldingItem(MatrixStack matrices, OrderedRenderCommandQueue queue, int light, float equipProgress, float swingProgress, Arm arm) {}
    //? else
    //- private void renderArmHoldingItem(MatrixStack matrices, net.minecraft.client.render.VertexConsumerProvider buffers, int light, float equipProgress, float swingProgress, Arm arm) {}
    //? end

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    //? if >=26.3
    //- private void craftphone$renderPhone(net.minecraft.client.renderer.state.level.PlayerRenderState state, net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState hands,
    //-                                     float tickProgress, float pitch, InteractionHand hand, float swingProgress, ItemStack item, float equipProgress, PoseStack matrices, SubmitNodeCollector queue, int light, CallbackInfo ci) {
    //- AbstractClientPlayer player = Minecraft.getInstance().player; // the one whose hands these are
    //? elif >=1.21.9
    private void craftphone$renderPhone(AbstractClientPlayerEntity player, float tickProgress, float pitch, Hand hand, float swingProgress, ItemStack item,
                                        float equipProgress, MatrixStack matrices, OrderedRenderCommandQueue queue, int light, CallbackInfo ci) {
    //? else
    //- private void craftphone$renderPhone(AbstractClientPlayerEntity player, float tickProgress, float pitch, Hand hand, float swingProgress, ItemStack item, float equipProgress, MatrixStack matrices, net.minecraft.client.render.VertexConsumerProvider buffers, int light, CallbackInfo ci) {
    //? end
        HeldPhoneController ctl = HeldPhoneController.get();
        if (player != MinecraftClient.getInstance().player) return;
        if (CameraFeed.hidesHands()) { ci.cancel(); return; }
        if (!ctl.hold().visible()) return;
        Hand phoneHand = ctl.inOffHand(player) ? Hand.OFF_HAND : Hand.MAIN_HAND;
        if (hand != phoneHand) {
            float away = HeldPhoneRenderer.otherHandAway(item.isEmpty());
            if (away > 0.97f) ci.cancel();
            else if (away > 0) matrices.translate(0, -0.8f * away, 0); // nothing but the phone's hand, with its own pose, can come after it
            return;
        }
        Arm arm = hand == Hand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        // Without the sway of turning, walking and being hurt, which vanilla has already put into the pose: the phone is there to be read.
        matrices.push();
        matrices.peek().loadIdentity();
        matrices.multiplyPositionMatrix(new Matrix4f(RenderSystem.getModelViewMatrix()).invert()); // straight in front of the camera
        //? if >=26.3
        //- HeldPhoneRenderer.firstPerson(matrices, queue, light, arm, tickProgress, swingProgress, !player.isInvisible(), (m, q, l, equip, swing, a) -> renderPlayerArm(m, q, l, equip, swing, a, state));
        //? elif >=1.21.9
        HeldPhoneRenderer.firstPerson(matrices, queue, light, arm, tickProgress, swingProgress, !player.isInvisible(), this::renderArmHoldingItem);
        //? else
        //- HeldPhoneRenderer.firstPerson(matrices, new OrderedRenderCommandQueue(buffers), light, arm, tickProgress, swingProgress, !player.isInvisible(),
        //- (m, q, l, equip, swing, a) -> renderArmHoldingItem(m, q.buffers(), l, equip, swing, a));
        //? end
        matrices.pop();
        ci.cancel();
    }
}
