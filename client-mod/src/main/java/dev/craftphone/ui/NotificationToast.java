package dev.craftphone.ui;

import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.os.Notification;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/** One small banner in the top-right corner for the newest notification. Nothing is drawn when idle. */
public final class NotificationToast implements HudElement {
    private static final long SHOW_MS = 4000;

    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        PhoneOS os = PhoneOS.get();
        if (os == null || !os.settings().hudToasts || os.settings().doNotDisturb) return;
        Notification n = os.notifications().latestToast();
        if (n == null) return;
        long age = System.currentTimeMillis() - os.notifications().latestToastAt();
        if (age > SHOW_MS) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen instanceof PhoneScreen || mc.options.hudHidden) return;
        Theme t = os.theme();
        var font = PhoneFont.get();
        int w = 150, h = 28;
        int x = ctx.getScaledWindowWidth() - w - 6;
        float in = Math.min(1f, age / 150f), out = Math.min(1f, (SHOW_MS - age) / 250f);
        int y = 6 - Math.round((1f - Math.min(in, out)) * (h + 8));
        Gfx.glass(ctx, new Rect(x, y, w, h), 9, Theme.alpha(t.surface(), 0xE8));
        AppInfo app = AppRegistry.byId(n.appId());
        String title = (app == null ? "" : app.name() + " - ") + n.title();
        dev.craftphone.record.RecordingRegions.mark(dev.craftphone.record.RecordingRegions.Kind.NOTIFICATION, new Rect(x, y, w, h));
        String body = os.settings().privatePreviews || os.hasPin() || dev.craftphone.record.RecordingRegions.hideMessages() ? "Open your phone to view" : n.body();
        ctx.drawText(font, Ui.trim(font, title, w - 12), x + 6, y + 5, t.text(), false);
        ctx.drawText(font, Ui.trim(font, body, w - 12), x + 6, y + 16, t.muted(), false);
        ctx.fill(x + 6, y + h - 2, x + 6 + Math.round((w - 12) * (1f - age / (float) SHOW_MS)), y + h - 1, t.accent());
    }
}
