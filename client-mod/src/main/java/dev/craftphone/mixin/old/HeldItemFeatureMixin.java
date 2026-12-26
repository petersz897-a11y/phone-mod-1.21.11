//? file <1.21.4
package dev.craftphone.mixin.old;

import dev.craftphone.render.PhoneFeatureRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.PlayerHeldItemFeatureRenderer;
//? if >=1.21.2
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
//? end
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
//? if >=1.21.2
import net.minecraft.item.ModelTransformationMode;
//? else
//- import net.minecraft.client.render.model.json.ModelTransformationMode;
//? end
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Third person: the hand holding your phone doesn't show its item too; see ArmedEntityRenderStateMixin for newer versions. */
@Mixin(PlayerHeldItemFeatureRenderer.class)
abstract class HeldItemFeatureMixin {
    //? if >=1.21.2
    @Inject(method = "renderItem(Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;Lnet/minecraft/client/render/model/BakedModel;Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ModelTransformationMode;Lnet/minecraft/util/Arm;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V", at = @At("HEAD"), cancellable = true)
    private void craftphone$hidePhoneHandItem(PlayerEntityRenderState state, BakedModel model, ItemStack stack, ModelTransformationMode mode, Arm arm, MatrixStack matrices, VertexConsumerProvider buffers, int light, CallbackInfo ci) {
    //? else
    //- @Inject(method = "renderItem(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/render/model/json/ModelTransformationMode;Lnet/minecraft/util/Arm;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V", at = @At("HEAD"), cancellable = true)
    //- private void craftphone$hidePhoneHandItem(net.minecraft.entity.LivingEntity state, ItemStack stack, ModelTransformationMode mode, Arm arm, MatrixStack matrices, VertexConsumerProvider buffers, int light, CallbackInfo ci) {
    //? end
        PhoneFeatureRenderer.Holding h = PhoneFeatureRenderer.holding(state);
        if (h != null && h.local() && h.arm() == arm) ci.cancel();
    }
}
