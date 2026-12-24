package dev.craftphone.ui;

import dev.craftphone.os.PhoneOS;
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
        if (mc.currentScreen instanceof PhoneScreen || mc.currentScreen instanceof dev.craftphone.video.FullScreenVideo) return;
        var font = PhoneFont.get();
        boolean mic = cm.engine() != null || cm.audioRoute() == dev.craftphone.video.AudioRoute.SVC_GROUP;
        String text = switch (cm.state()) {
            case INCOMING -> "Incoming call - press " + dev.craftphone.CraftPhoneClient.toggleKey().getBoundKeyLocalizedText().getString();
            case OUTGOING -> "Calling...";
            default -> "Call " + CallScreen.duration(System.currentTimeMillis() - cm.joinedAt())
                    + (!mic ? "" : "  " + dev.craftphone.voice.PushToTalk.label(dev.craftphone.voice.PushToTalk.micState(cm)));
        };
        int w = font.getWidth(text) + 18, x = 6, y = 6;
        boolean blink = cm.state() == CallManager.State.INCOMING && (System.currentTimeMillis() / 500) % 2 == 0;
        Gfx.round(ctx, x, y, w, 13, 6, blink ? 0xE030D158 : 0xD0101418);
        int dot = cm.state() == CallManager.State.IN_CALL && mic ? dev.craftphone.voice.PushToTalk.color(dev.craftphone.voice.PushToTalk.micState(cm)) : 0xFF30D158;
        Gfx.circle(ctx, x + 7, y + 6, 3, dot); // microphone state: green talking, grey idle, red muted, orange no mic
        ctx.drawText(font, text, x + 13, y + 3, 0xFFFFFFFF, false);
    }
}
