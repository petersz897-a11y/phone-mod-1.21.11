//? file >=1.21.4
package dev.craftphone.mixin;

import dev.craftphone.hold.HeldPhoneController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.item.ItemModelManager;
import net.minecraft.client.render.entity.state.ArmedEntityRenderState;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Third person, like first person: the hand holding your phone shows the phone, not the item that hand would hold.
 * The other hand keeps its item (by default the selected hotbar item stays visible in the main hand).
 */
@Mixin(ArmedEntityRenderState.class)
public abstract class ArmedEntityRenderStateMixin {
    @Inject(method = "updateRenderState", at = @At("TAIL"))
    //? if >=1.21.11
    private static void craftphone$hidePhoneHandItem(LivingEntity entity, ArmedEntityRenderState state, ItemModelManager models, float tickProgress, CallbackInfo ci) {
    //? else
    //- private static void craftphone$hidePhoneHandItem(LivingEntity entity, ArmedEntityRenderState state, ItemModelManager models, CallbackInfo ci) {
    //? end
        HeldPhoneController ctl = HeldPhoneController.get();
        if (entity != MinecraftClient.getInstance().player || !ctl.hold().visible()) return;
        Arm phoneArm = ctl.inOffHand((net.minecraft.entity.player.PlayerEntity) entity) ? entity.getMainArm().getOpposite() : entity.getMainArm();
        //? if >=1.21.11
        if (phoneArm == Arm.RIGHT) { state.rightHandItemState.clear(); state.rightHandItem = ItemStack.EMPTY; }
        else { state.leftHandItemState.clear(); state.leftHandItem = ItemStack.EMPTY; }
        //? else
        //- (phoneArm == Arm.RIGHT ? state.rightHandItemState : state.leftHandItemState).clear();
        //? end
    }
}
