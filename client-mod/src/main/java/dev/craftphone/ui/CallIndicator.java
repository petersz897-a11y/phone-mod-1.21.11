package dev.craftphone.ui;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/** Always-visible call and microphone indicator while a call is ringing or live and the phone is closed. */
public final class CallIndicator implements HudElement {
    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        PhoneOS os = PhoneOS.get();
        if (os == null) return;
        CallManager cm = os.calls();
        if (!cm.active()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen instanceof PhoneScreen) return;
        var font = mc.textRenderer;
        AudioEngine e = cm.engine();
        String text = switch (cm.state()) {
            case INCOMING -> "Incoming call - press " + dev.craftphone.CraftPhoneClient.toggleKey().getBoundKeyLocalizedText().getString();
            case OUTGOING -> "Calling...";
            default -> "Call " + CallScreen.duration(System.currentTimeMillis() - cm.joinedAt())
                    + (e == null ? "" : cm.muted() ? "  MIC MUTED" : os.settings().pushToTalk ? (e.transmitting() ? "  TALKING" : "  PTT") : "  MIC ON");
        };
        int w = font.getWidth(text) + 18, x = 6, y = 6;
        boolean blink = cm.state() == CallManager.State.INCOMING && (System.currentTimeMillis() / 500) % 2 == 0;
        Gfx.round(ctx, x, y, w, 13, 6, blink ? 0xE030D158 : 0xD0101418);
        boolean live = cm.state() == CallManager.State.IN_CALL && !cm.muted();
        Gfx.circle(ctx, x + 7, y + 6, 3, live ? 0xFFFF3B30 : 0xFF30D158); // red dot = microphone live
        ctx.drawText(font, text, x + 13, y + 3, 0xFFFFFFFF, false);
    }
}
