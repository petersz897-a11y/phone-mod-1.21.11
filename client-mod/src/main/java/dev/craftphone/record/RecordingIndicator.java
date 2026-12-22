package dev.craftphone.record;

import dev.craftphone.ui.Gfx;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/**
 * Always shown while recording (there is no hidden mode): a red dot and the time at the top of the game window,
 * also on top of the phone. Shown to every participant while their call is being recorded by someone.
 */
public final class RecordingIndicator implements HudElement {
    /** Whether a red recording dot belongs in the phone's status bar. */
    public static boolean showing() { return Recorder.active() != null || CallConsent.callRecorded(); }

    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        Recorder r = Recorder.active();
        String text;
        if (r != null) {
            long s = r.clockNanos() / 1_000_000_000L;
            String time = String.format("%02d:%02d", s / 60, s % 60);
            text = switch (r.state()) {
                case PAUSED -> "REC paused " + time;
                case STOPPING -> "Saving recording...";
                default -> "REC " + time;
            };
        } else if (CallConsent.callRecorded()) {
            text = "This call is being recorded by " + CallConsent.name(CallConsent.state().requester());
        } else return;
        var font = MinecraftClient.getInstance().textRenderer;
        int w = font.getWidth(text) + 18, x = (ctx.getScaledWindowWidth() - w) / 2, y = 4;
        Gfx.round(ctx, x, y, w, 13, 6, 0xD0101418);
        boolean blink = r == null || r.state() != Recorder.State.PAUSED || (System.currentTimeMillis() / 500) % 2 == 0;
        if (blink) Gfx.circle(ctx, x + 7, y + 6, 3, 0xFFFF3B30);
        ctx.drawText(font, text, x + 13, y + 3, 0xFFFFFFFF, false);
    }
}
