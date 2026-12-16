package dev.craftphone.ui;

import dev.craftphone.hold.HeldPhoneController;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/** "Right-click or [G] open phone   [H] put away" above the hotbar while the phone is in hand (can be turned off). */
public final class HoldPrompt implements HudElement {
    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen != null || mc.options.hudHidden) return;
        String text = HeldPhoneController.get().prompt();
        if (text == null) return;
        // Left of centre, so the phone in the right hand doesn't cover it (mirrored for the left hand).
        int w = mc.textRenderer.getWidth(text) + 12, cx = ctx.getScaledWindowWidth() / 2, y = ctx.getScaledWindowHeight() - 62;
        boolean leftHand = mc.player != null && (mc.player.getMainArm() == net.minecraft.util.Arm.LEFT) != HeldPhoneController.get().inOffHand(mc.player);
        int x = leftHand ? cx - 30 : cx + 30 - w;
        Gfx.round(ctx, x, y, w, 14, 6, 0xB0101418);
        ctx.drawText(mc.textRenderer, text, x + 6, y + 3, 0xFFFFFFFF, false);
    }
}
