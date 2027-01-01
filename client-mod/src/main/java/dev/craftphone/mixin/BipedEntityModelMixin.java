package dev.craftphone.mixin;

import dev.craftphone.render.CameraFeed;
import dev.craftphone.render.PhoneFeatureRenderer;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.BipedEntityModel;
//? if >=1.21.2
import net.minecraft.client.render.entity.state.BipedEntityRenderState;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
//? end
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Third person: the arm holding a phone is raised in front of the chest, a bit higher while the phone is open. */
@Mixin(BipedEntityModel.class)
public abstract class BipedEntityModelMixin {
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;
    @Shadow @Final public ModelPart head;

    //? if >=1.21.2
    @Inject(method = "setAngles(Lnet/minecraft/client/render/entity/state/BipedEntityRenderState;)V", at = @At("TAIL"))
    private void craftphone$holdPhone(BipedEntityRenderState state, CallbackInfo ci) {
        if (!(state instanceof PlayerEntityRenderState p) || state.isGliding || state.isSwimming) return;
        PhoneFeatureRenderer.Holding h = PhoneFeatureRenderer.holding(p);
    //? else
    //- @Inject(method = "setAngles(Lnet/minecraft/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    //- private void craftphone$holdPhone(net.minecraft.entity.LivingEntity p, float limbAngle, float limbDistance, float age, float headYaw, float headPitch, CallbackInfo ci) {
    //- if (p.isFallFlying() || p.isInSwimmingPose()) return;
    //- PhoneFeatureRenderer.Holding h = PhoneFeatureRenderer.holding(p);
    //? end
        if (h == null) return;
        boolean right = h.arm() == Arm.RIGHT;
        ModelPart arm = right ? rightArm : leftArm;
        arm.pitch = (h.open() ? -1.25f : -1.0f) + Math.max(-0.4f, Math.min(0.4f, head.pitch * 0.5f));
        arm.yaw = (right ? -0.35f : 0.35f) + head.yaw * 0.3f;
        arm.roll = 0;
        if (h.local() && CameraFeed.selfie()) { // stretched out towards the camera, which is the phone
            arm.pitch = -1.45f + head.pitch;
            arm.yaw = head.yaw + (right ? -0.1f : 0.1f);
        }
    }
}
