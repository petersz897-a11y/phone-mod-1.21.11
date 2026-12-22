package dev.craftphone.video;

import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Settings > Camera & video: cameras and the modes they really report, quality (only genuine modes), a live
 * preview/test showing what actually arrives, codec, overlay, and the Windows camera permission note.
 * The camera is opened only while "Test camera" runs, and closed as soon as this page is left.
 */
public final class CameraSettingsSection {
    private static List<RtcSupport.Camera> cameras;
    private static volatile CameraPreview preview;
    private static volatile String status;
    private static volatile boolean opening;
    private static long lastRender;
    private static final String[] CODECS = {"auto", "VP8", "VP9", "H264", "AV1"};

    private CameraSettingsSection() {}

    /** Client tick: closes the preview once the page is no longer shown. */
    static void tick() {
        if (preview != null && System.currentTimeMillis() - lastRender > 1000) stopPreview();
    }

    public static int render(Ui ui, Rect col) {
        lastRender = System.currentTimeMillis();
        PhoneOS os = PhoneOS.get();
        Settings s = os.settings();
        int x = col.x(), w = col.w(), y = col.y();
        if (!RtcSupport.available()) return y + ui.wrapped(RtcSupport.error(), x, y, w, ui.theme.danger());
        if (cameras == null) cameras = RtcSupport.cameras();
        ui.muted("Cameras", x, y);
        ui.button(new Rect(col.right() - 44, y - 2, 44, 12), "Refresh", () -> cameras = RtcSupport.cameras());
        y += 13;
        RtcSupport.Camera selected = null;
        for (RtcSupport.Camera c : cameras) if (c.descriptor().equals(s.camera) || c.name().equals(s.camera)) selected = c;
        if (selected == null) for (RtcSupport.Camera c : cameras) if (!c.modes().isEmpty()) { selected = c; break; }
        if (cameras.isEmpty()) { y += ui.wrapped("No camera found. Connect one and press Refresh.", x, y, w, ui.theme.muted()); }
        for (RtcSupport.Camera c : cameras) {
            boolean sel = c == selected;
            String sub = c.modes().isEmpty() ? "reports no capture modes" : "up to " + c.best();
            Rect r = new Rect(x, y, w, 24);
            ui.row(r, (sel ? "> " : "") + c.name(), sub, null, c.modes().isEmpty() ? null : () -> {
                s.camera = c.descriptor(); os.saveSettings(); stopPreview();
                VideoCalls.get().selectCamera(c.descriptor()); // takes effect in a running call too (also after a disconnect)
            });
            y += 26;
        }
        if (selected != null) {
            List<VideoProfile.Choice> offered = VideoProfile.offered(selected.modes());
            VideoProfile.Choice pick = VideoProfile.pick(offered, s.videoQuality);
            ui.muted("Quality (only what this camera really captures)", x, y + 2);
            y += 13;
            for (VideoProfile.Choice c : offered) {
                boolean sel = pick != null && c.id().equals(pick.id());
                ui.button(new Rect(x, y, w, 14), c.label() + (sel ? "  - camera native " + c.capture() : ""), sel, () -> {
                    s.videoQuality = c.id(); os.saveSettings(); stopPreview(); VideoCalls.get().setQuality(c.id());
                });
                y += 16;
            }
            if (offered.stream().noneMatch(c -> c.profile() == VideoProfile.ULTRA_4K))
                y += ui.wrapped("Ultra 4K needs a camera that captures 3840x2160; this one does not, so it is not offered.", x, y, w, ui.theme.muted());
            ui.toggle(new Rect(x, y + 2, w, 16), "Adaptive quality (network, CPU, game FPS)", s.videoAutoQuality, () -> { s.videoAutoQuality = !s.videoAutoQuality; os.saveSettings(); });
            y += 21;
            // Preview / test.
            CameraPreview p = preview;
            Rect view = new Rect(x, y, w, w * 9 / 16);
            ui.ctx.fill(view.x(), view.y(), view.right(), view.bottom(), 0xFF101418);
            if (p != null) {
                VideoFeed f = p.feed();
                double scale = net.minecraft.client.MinecraftClient.getInstance().getWindow().getScaleFactor();
                f.requestSize((int) (view.w() * scale), (int) (view.h() * scale));
                VideoTexture t = VideoTexture.of(f);
                if (t.update(f)) t.draw(ui.ctx, view, s.mirrorSelfView);
                String problem = p.problem();
                String info = problem != null ? problem + " - pick a camera again" : f.frames() == 0 ? "Waiting for the camera..."
                        : "Camera native " + p.mode() + ", arriving " + f.sourceWidth() + "x" + f.sourceHeight() + " @ " + Math.round(f.fps()) + " fps";
                ui.ctx.fill(view.x(), view.bottom() - 10, view.right(), view.bottom(), 0xA0000000);
                ui.scaled(ui.trim(info, (int) ((w - 4) / 0.7f)), view.x() + 2, view.bottom() - 8, 0.7f, problem != null ? 0xFFFF8A80 : 0xFFFFFFFF);
            } else ui.centered(opening ? "Opening camera..." : "Preview off", view.cx(), view.cy() - 4, ui.theme.muted());
            y = view.bottom() + 3;
            final VideoProfile.Choice choice = pick;
            final RtcSupport.Camera cam = selected;
            ui.button(new Rect(x, y, w, 15), p != null ? "Stop test" : "Test camera", true, () -> { if (preview != null) stopPreview(); else startPreview(cam, choice); });
            y += 18;
            if (status != null) y += ui.wrapped(status, x, y, w, ui.theme.danger());
        }
        ui.button(new Rect(x, y, w, 15), "Video codec: " + s.videoCodec + (s.videoCodec.equals("auto") ? " (" + RtcSupport.preferredCodec("auto") + ")" : ""), () -> {
            int i = java.util.Arrays.asList(CODECS).indexOf(s.videoCodec);
            s.videoCodec = CODECS[(i + 1) % CODECS.length]; os.saveSettings();
        });
        y += 17;
        ui.muted(ui.trim("GPU encoders: " + (RtcSupport.hardwareEncoders().isEmpty() ? "none (software)" : String.join(", ", RtcSupport.hardwareEncoders())), w), x, y);
        y += 12;
        ui.toggle(new Rect(x, y, w, 16), "Video overlay while playing", s.videoHud, () -> { s.videoHud = !s.videoHud; os.saveSettings(); });
        y += 18;
        String[] corners = {"top left", "top right", "bottom left", "bottom right"};
        ui.button(new Rect(x, y, w, 15), "Overlay corner: " + corners[Math.floorMod(s.videoHudCorner, 4)], () -> { s.videoHudCorner = (s.videoHudCorner + 1) % 4; os.saveSettings(); });
        y += 17;
        ui.toggle(new Rect(x, y, w, 16), "Mirror my self view", s.mirrorSelfView, () -> { s.mirrorSelfView = !s.mirrorSelfView; os.saveSettings(); });
        y += 20;
        y += ui.wrapped("Windows: if no picture appears, open Settings > Privacy & security > Camera and allow camera access for desktop apps. "
                + "Video goes directly between players (encrypted with DTLS-SRTP), or through your server's TURN relay; audio stays on the CraftPhone voice line.", x, y, w, ui.theme.muted());
        Gfx.round(ui.ctx, new Rect(x, y + 2, w, 1), 0, ui.theme.card());
        return y + 6;
    }

    private static void startPreview(RtcSupport.Camera cam, VideoProfile.Choice choice) {
        if (cam == null || choice == null || opening) return;
        if (VideoCalls.get().current() != null) { status = "The camera is in use by your call."; return; }
        opening = true;
        status = null;
        CompletableFuture.runAsync(() -> {
            try { preview = new CameraPreview(cam.descriptor(), choice.capture()); }
            catch (RuntimeException e) { status = "Could not open " + cam.name() + ": " + e.getMessage() + ". Check the Windows camera privacy setting, or close other apps using it."; }
            finally { opening = false; }
        });
    }

    static void stopPreview() {
        CameraPreview p = preview;
        preview = null;
        if (p != null) CompletableFuture.runAsync(p::close);
    }
}
