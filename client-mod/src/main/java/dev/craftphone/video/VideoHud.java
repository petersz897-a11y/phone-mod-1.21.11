package dev.craftphone.video;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.voice.AudioEngine;
import dev.craftphone.voice.CallManager;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;

/**
 * Small overlay while a video call runs with the phone put away: the main remote video (or a placeholder), who it
 * is, whether they speak, mic and camera state, and connection quality. Sits in a corner chosen in settings, away
 * from the crosshair and hotbar, about a sixth of the screen wide; can be turned off.
 */
public final class VideoHud implements HudElement {
    @Override
    public void render(DrawContext ctx, RenderTickCounter tick) {
        PhoneOS os = PhoneOS.get();
        if (os == null || !VideoCalls.get().showsVideo()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen instanceof PhoneScreen || mc.currentScreen instanceof FullScreenVideo || mc.options.hudHidden) return;
        Settings s = os.settings();
        // The held phone's live screen already shows the call (video included) when the phone is in hand.
        boolean onHeldPhone = s.liveScreen && dev.craftphone.hold.HeldPhoneController.get().hold().visible();
        float hang = VideoKeys.hangUpProgress();
        CallManager cm = os.calls();
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();
        if (hang > 0) {
            String t = "Hold to hang up";
            int w = dev.craftphone.ui.PhoneFont.get().getWidth(t) + 12, x = (sw - w) / 2, y = sh / 2 + 20;
            Gfx.round(ctx, x, y, w, 14, 5, 0xD0101418);
            ctx.fill(x + 2, y + 11, x + 2 + Math.round((w - 4) * hang), y + 13, 0xFFFF453A);
            ctx.drawText(dev.craftphone.ui.PhoneFont.get(), t, x + 6, y + 2, 0xFFFFFFFF, false);
        }
        if (!s.videoHud || onHeldPhone) return;
        VideoCall v = VideoCalls.get().current();
        long me = os.backend().myId();
        long mainId = -1;
        String name = "Video call";
        boolean muted = false;
        JsonObject call = cm.call();
        if (call != null) for (JsonElement pe : call.getAsJsonArray("participants")) {
            JsonObject p = pe.getAsJsonObject(), u = p.getAsJsonObject("user");
            if (u.get("id").getAsLong() != me) { mainId = u.get("id").getAsLong(); name = u.get("displayName").getAsString(); muted = p.get("muted").getAsBoolean(); break; }
        }
        int w = Math.max(80, Math.min(160, sw / 6)), h = w * 9 / 16, pad = 6;
        int corner = s.videoHudCorner;
        int x = corner % 2 == 0 ? pad : sw - w - pad, y = corner < 2 ? pad + (corner == 0 ? 18 : 0) : sh - h - 14 - pad - 40;
        Rect r = new Rect(x, y, w, h);
        ctx.fill(r.x() - 1, r.y() - 1, r.right() + 1, r.bottom() + 12, 0xC0000000);
        VideoFeed f = v == null || mainId < 0 ? null : v.feeds().get(mainId);
        boolean cam = v != null && mainId >= 0 && v.remoteCamera(mainId);
        if (f != null && cam && f.frames() > 0) {
            f.requestSize((int) (w * mc.getWindow().getScaleFactor()), (int) (h * mc.getWindow().getScaleFactor()));
            VideoTexture t = VideoTexture.of(f);
            if (t.update(f)) t.draw(ctx, r, false);
            if (f.stalled()) { ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0xB0000000); ctx.drawText(dev.craftphone.ui.PhoneFont.get(), "Video paused", r.x() + 4, r.cy() - 4, 0xFFFFD60A, false); }
        } else {
            ctx.fill(r.x(), r.y(), r.right(), r.bottom(), 0xFF15191F);
            ctx.drawText(dev.craftphone.ui.PhoneFont.get(), mainId < 0 ? "Calling..." : cam ? "Connecting..." : "Camera off", r.x() + 4, r.cy() - 4, 0xFFB0B8C4, false);
        }
        AudioEngine e = cm.engine();
        boolean speaking = e != null && mainId >= 0 && e.speakerLevel(mainId) > 0.05f;
        if (speaking) { ctx.fill(r.x() - 1, r.y() - 1, r.right() + 1, r.y(), 0xFF30D158); ctx.fill(r.x() - 1, r.bottom(), r.right() + 1, r.bottom() + 1, 0xFF30D158); }
        VideoTransport.LinkStats st = v == null || mainId < 0 ? null : v.stats().get(mainId);
        int dot = st == null ? 0xFF8E8E93 : VideoCallView.score(st) >= 2 ? 0xFF30D158 : VideoCallView.score(st) == 1 ? 0xFFFFD60A : 0xFFFF453A;
        Gfx.circle(ctx, r.x() + 4, r.bottom() + 6, 2, dot);
        String mine = (cm.muted() ? "MIC OFF" : "MIC") + " " + (v != null && v.cameraOn() ? "CAM" : "CAM OFF");
        String line = dev.craftphone.ui.PhoneFont.get().trimToWidth(name + (muted ? " (muted)" : ""), w - 14 - dev.craftphone.ui.PhoneFont.get().getWidth(mine));
        ctx.drawText(dev.craftphone.ui.PhoneFont.get(), line, r.x() + 9, r.bottom() + 2, muted ? 0xFFFF8A80 : 0xFFFFFFFF, false);
        ctx.drawText(dev.craftphone.ui.PhoneFont.get(), mine, r.right() - dev.craftphone.ui.PhoneFont.get().getWidth(mine) - 2, r.bottom() + 2, cm.muted() ? 0xFFFF8A80 : 0xFFB0B8C4, false);
    }
}
