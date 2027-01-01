package dev.craftphone.render;

import dev.craftphone.companion.CraftPhoneCommon;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.hold.HeldPhones;
import dev.craftphone.hold.PhoneHold;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
//? if >=1.21.2
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
//? else
//- import net.minecraft.client.network.AbstractClientPlayerEntity;
//? end
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Arm;
import net.minecraft.util.math.RotationAxis;
import org.joml.Matrix4f;

/** Third person: the phone in a player's hand (yours in F5, and others who hold one, via the companion or the backend). */
//? if >=1.21.2
public final class PhoneFeatureRenderer extends FeatureRenderer<PlayerEntityRenderState, PlayerEntityModel> {
//? else
//- public final class PhoneFeatureRenderer extends FeatureRenderer<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> {
//? end
    public record Holding(Arm arm, boolean local, boolean screenOn, boolean open) {}

    private static final float THIRD_PERSON_SCALE = 0.7f;
    /** Pose of the last phone drawn in third person (world-aligned, camera-relative); read by the game tests. */
    public static Matrix4f lastPose = new Matrix4f();

    //? if >=1.21.2
    public PhoneFeatureRenderer(FeatureRendererContext<PlayerEntityRenderState, PlayerEntityModel> context) { super(context); }

    public static Holding holding(PlayerEntityRenderState state) {
        MinecraftClient c = MinecraftClient.getInstance();
        return c.world == null ? null : holding(c.world.getEntityById(state.id));
    }
    //? else
    //- public PhoneFeatureRenderer(FeatureRendererContext<AbstractClientPlayerEntity, PlayerEntityModel<AbstractClientPlayerEntity>> context) { super(context); }
    //? end

    /** Whether this is a player who holds a phone, and in which hand; null if not. */
    public static Holding holding(Entity e) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (!(e instanceof PlayerEntity p)) return null;
        if (p == c.player) {
            HeldPhoneController ctl = HeldPhoneController.get();
            if (!ctl.hold().visible()) return null;
            Arm arm = ctl.inOffHand(p) ? p.getMainArm().getOpposite() : p.getMainArm();
            return new Holding(arm, true, ctl.wake(1) > 0.5f, ctl.hold().state() == PhoneHold.State.OPEN);
        }
        if (p.getMainHandStack().isOf(CraftPhoneCommon.PHONE)) return new Holding(p.getMainArm(), false, true, false);
        if (p.getOffHandStack().isOf(CraftPhoneCommon.PHONE)) return new Holding(p.getMainArm().getOpposite(), false, true, false);
        HeldPhones.Remote r = HeldPhones.get(p.getUuid());
        // shortcut: the companion/backend only report "holding", not which hand; drawn in the default (off) hand. Add the hand to the payload if needed.
        return r == null ? null : new Holding(p.getMainArm().getOpposite(), false, r.screenOn(), false);
    }

    @Override
    //? if >=1.21.9
    public void render(MatrixStack m, OrderedRenderCommandQueue q, int light, PlayerEntityRenderState state, float limbAngle, float limbDistance) {
    //? elif <1.21.2
    //- public void render(MatrixStack m, net.minecraft.client.render.VertexConsumerProvider buffers, int light, AbstractClientPlayerEntity state, float limbAngle, float limbDistance, float tickDelta, float age, float headYaw, float headPitch) {
    //- OrderedRenderCommandQueue q = new OrderedRenderCommandQueue(buffers);
    //? else
    //- public void render(MatrixStack m, net.minecraft.client.render.VertexConsumerProvider buffers, int light, PlayerEntityRenderState state, float limbAngle, float limbDistance) {
    //- OrderedRenderCommandQueue q = new OrderedRenderCommandQueue(buffers);
    //? end
        if (state.invisible) return;
        Holding h = holding(state);
        if (h == null || h.local() && CameraFeed.selfie()) return; // a camera doesn't see itself
        m.push();
        getContextModel().setArmAngle(state, h.arm(), m);
        boolean left = h.arm() == Arm.LEFT;
        // Arm space (+Y runs down the arm to the hand): the fist is where vanilla puts a held item.
        m.translate((left ? 1 : -1) / 16f, 0.625f, -0.125f);
        // Stand the phone up out of the fist (the arm is raised forward) with the screen facing back along the arm,
        // towards the player's face; others see its back and camera module.
        m.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-90));
        m.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180));
        m.translate(0, 0.07f, 0);
        m.scale(THIRD_PERSON_SCALE, THIRD_PERSON_SCALE, THIRD_PERSON_SCALE);
        lastPose = new Matrix4f(m.peek().getPositionMatrix());
        if (h.local()) HeldPhoneRenderer.drawOwnPhone(m, q, light, false, 1);
        else HeldPhoneRenderer.drawOtherPhone(m, q, light, h.screenOn());
        m.pop();
    }
}
