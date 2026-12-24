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

    /** Tests only: a white full-window flash for the first 100 ms of every recording second (A/V sync check). */
    public static volatile boolean testFlash;

    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        Recorder r = Recorder.active();
        if (testFlash && r != null && (r.clockNanos() / 1_000_000) % 1000 < 100) ctx.fill(0, 0, ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight(), 0xFFFFFFFF);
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
        var font = dev.craftphone.ui.PhoneFont.get();
        boolean phoneRaised = MinecraftClient.getInstance().currentScreen instanceof dev.craftphone.ui.PhoneScreen; // it reaches the top centre
        int w = font.getWidth(text) + 18, x = phoneRaised ? 4 : (ctx.getScaledWindowWidth() - w) / 2, y = 4;
        Gfx.round(ctx, x, y, w, 13, 6, 0xD0101418);
        boolean blink = r == null || r.state() != Recorder.State.PAUSED || (System.currentTimeMillis() / 500) % 2 == 0;
        if (blink) Gfx.circle(ctx, x + 7, y + 6, 3, 0xFFFF3B30);
        ctx.drawText(font, text, x + 13, y + 3, 0xFFFFFFFF, false);
    }
}
