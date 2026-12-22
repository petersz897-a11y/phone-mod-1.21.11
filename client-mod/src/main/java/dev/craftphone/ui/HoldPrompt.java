package dev.craftphone.ui;

import dev.craftphone.hold.HeldPhoneController;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/** "Right-click or [G] open phone   [H] put away" above the phone while the phone is in hand (can be turned off). */
public final class HoldPrompt implements HudElement {
    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null || mc.options.hudHidden) return;
        String text = HeldPhoneController.get().prompt();
        if (text == null) return;
        // Left of centre, so the phone in the right hand doesn't cover it (mirrored for the left hand).
        int w = PhoneFont.get().getWidth(text) + 12, cx = ctx.getScaledWindowWidth() / 2, y = ctx.getScaledWindowHeight() - 62;
        boolean leftHand = mc.player != null && (mc.player.getMainArm() == net.minecraft.util.Arm.LEFT) != HeldPhoneController.get().inOffHand(mc.player);
        int x = leftHand ? cx - 30 : cx + 30 - w;
        float[] phone = dev.craftphone.render.PhoneLayer.bounds();
        if (phone != null) { // right above the phone, clear of chat and hotbar
            x = Math.max(4, Math.min(ctx.getScaledWindowWidth() - w - 4, Math.round((phone[0] + phone[2]) / 2) - w / 2));
            y = Math.max(4, Math.round(phone[1]) - 18);
        }
        Gfx.round(ctx, x, y, w, 14, 6, 0xB0101418);
        ctx.drawText(PhoneFont.get(), text, x + 6, y + 3, 0xFFFFFFFF, false);
    }
}
