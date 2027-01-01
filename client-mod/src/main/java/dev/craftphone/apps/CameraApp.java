package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.record.Photos;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingLibrary;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.render.CameraFeed;
import dev.craftphone.render.CameraFrame;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * Camera: the phone's screen is the viewfinder, the player's own view stays as it is. Photos go to the Gallery, videos are made by
 * the Recording Studio's recorder and go to its library. Neither shows the HUD, the hand or the phone.
 */
public final class CameraApp extends PhoneApp {
    private static final int VIDEO_SHORT_SIDE = 1080; // as phones film, and no trouble for any encoder; photos have every pixel there is
    private static final String FLIP = "\u21BB";
    private static final double[] ZOOMS = {1, 2, 4};
    private static final long FLASH_MS = 160, NOTE_MS = 6000;
    private static final int WHITE = 0xFFFFFFFF, RED = 0xFFFF3B30, SHADE = 0x90000000;

    private boolean video, front, wide, filmedWide, saving, reviewing, lastIsVideo;
    private double zoom = 1;
    private long flashAt, noteAt;
    private String note;
    private Recorder filming; // until its file is there
    private Identifier last;  // picture of the last photo or video
    private int lastW, lastH, lastNo;

    // ---- state ----
    private static Recorder recording() {
        Recorder r = Recorder.active();
        return r != null && r.session().mode().equals(RecordingStudio.CAMERA) ? r : null;
    }

    public Identifier lastPicture() { return last; }
    public String note() { return note; }
    public boolean saving() { return saving; }
    public boolean front() { return front; }

    @Override public void onOpen() {
        reviewing = false;
        if (MinecraftClient.getInstance().player != null) PhoneDisplay.live().hint("Right-click: look around");
        if (RecordingStudio.verified().isEmpty() && !RecordingStudio.checking()) RecordingStudio.checkEncoders();
    }

    @Override public void onClose() { forgetLast(); }

    @Override public boolean sideways() { return wide && !reviewing; }
    @Override public boolean looksAround() { return !reviewing; }

    @Override public boolean back() {
        if (reviewing) { reviewing = false; return true; }
        if (wide) { wide = false; return true; }
        return false;
    }

    // ---- taking pictures ----
    @Override public boolean clickedLookingAround() { shutter(); return true; }

    @Override public boolean keyPressed(KeyInput input) {
        if (reviewing) return false;
        switch (input.key()) {
            case GLFW.GLFW_KEY_ENTER -> shutter();
            case GLFW.GLFW_KEY_F -> flip(); // also while the mouse turns the view and there is no pointer
            default -> { return false; }
        }
        return true;
    }

    private void flip() { front = !front; }

    private void shutter() {
        if (video) film(); else photo();
    }

    private void photo() {
        if (saving) return;
        saving = Photos.take((file, preview) -> {
            NativeImage image = image(preview);
            MinecraftClient.getInstance().execute(() -> {
                saving = false;
                if (file == null) note("The photo could not be saved.");
                else show(image, false);
            });
        });
        if (!saving) { note("The camera is still starting."); return; }
        flashAt = System.currentTimeMillis();
        if (os.settings().phoneSounds) MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.ui(SoundEvents.ITEM_SPYGLASS_USE, 1.4f, 0.7f));
    }

    private void film() {
        Recorder r = recording();
        if (r != null) { r.stop(null); return; }
        if (filming != null) return; // still saving the last one
        String said = RecordingStudio.start(RecordingStudio.CAMERA);
        if (recording() == null || said.contains(RecordingStudio.NO_SOUND)) note(said);
    }

    /** Follows a video from its start, which may wait for a call's consent, to its file. */
    private void follow() {
        Recorder r = recording();
        if (r != null && filming == null) { filming = r; filmedWide = wide; }
        if (filming == null || filming.isActive()) return;
        Recorder done = filming;
        filming = null;
        if (done.error() != null || done.result() == null) { note("Problem: " + done.error()); return; }
        if (done.stopReason() != null) note(done.stopReason());
        Path ffmpeg = RecordingStudio.ffmpeg(), file = done.result();
        CompletableFuture.runAsync(() -> {
            NativeImage image;
            try {
                Path thumb = ffmpeg == null ? null : RecordingLibrary.ensureThumb(ffmpeg, file);
                image = image(thumb == null ? null : Files.readAllBytes(thumb));
            } catch (IOException e) { return; } // the video itself is in the library
            MinecraftClient.getInstance().execute(() -> show(image, true));
        });
    }

    private void note(String text) { note = text; noteAt = System.currentTimeMillis(); }

    private static NativeImage image(byte[] png) {
        if (png == null) return null;
        try { return NativeImage.read(new ByteArrayInputStream(png)); } catch (IOException e) { return null; }
    }

    private void show(NativeImage img, boolean ofVideo) {
        if (img == null) return;
        if (os.app("camera") != this) { img.close(); return; } // closed meanwhile
        forgetLast();
        lastW = img.getWidth();
        lastH = img.getHeight();
        lastIsVideo = ofVideo;
        Identifier tid = Identifier.of("craftphone", "camera_last/" + lastNo++);
        MinecraftClient.getInstance().getTextureManager().registerTexture(tid, new NativeImageBackedTexture(tid::toString, img));
        last = tid;
    }

    private void forgetLast() {
        if (last != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(last);
        last = null;
        reviewing = false;
    }

    private void openLast() {
        if (last != null && !lastIsVideo) reviewing = true;
        else if (last != null) os.open("recorder", "library");
        else os.open("screenshots");
    }

    // ---- drawing ----
    @Override public void render(Ui ui, Rect a) {
        ui.ctx.fill(a.x(), a.y(), a.right(), a.bottom(), 0xFF000000);
        if (reviewing) { review(ui, a); return; }
        follow();
        boolean side = a.w() > a.h();
        Recorder r = recording();
        CameraFeed.ask(filming != null ? filmedWide : wide, front, zoom, video ? VIDEO_SHORT_SIDE : 0); // a video keeps its shape when the phone is turned
        Rect view = side ? new Rect(a.x() + 13, a.y(), a.h() * 16 / 9, a.h()) : new Rect(a.x(), a.y(), a.w(), Math.min(a.h(), a.w() * 16 / 9));
        var picture = CameraFeed.picture();
        if (picture != null) {
            Rect p = fit(view, picture.textureWidth, picture.textureHeight);
            CameraFeed.draw(ui.ctx, p.x(), p.y(), p.w(), p.h());
        } else ui.wrappedCentered(MinecraftClient.getInstance().world == null ? "The camera works inside a world." : "Starting the camera...", a.cx(), a.cy() - 10, a.w() - 24, 0xFFB0B4BC);
        long now = System.currentTimeMillis(), flash = now - flashAt;
        if (flash < FLASH_MS) ui.ctx.fill(view.x(), view.y(), view.right(), view.bottom(), Theme.alpha(WHITE, (int) (220 * (FLASH_MS - flash) / FLASH_MS)));
        if (r != null) time(ui, view, r);
        if (note != null && now - noteAt < NOTE_MS) {
            int h = ui.wrappedHeight(note, view.w() - 20) + 6;
            Gfx.round(ui.ctx, new Rect(view.x() + 6, view.y() + 20, view.w() - 12, h), 5, 0xC0000000);
            ui.wrappedCentered(note, view.cx(), view.y() + 23, view.w() - 20, WHITE);
        }
        if (side) sideControls(ui, a, view, r); else controls(ui, a, r);
    }

    private static Rect fit(Rect in, int w, int h) {
        double k = Math.min(in.w() / (double) w, in.h() / (double) h);
        int pw = (int) Math.round(w * k), ph = (int) Math.round(h * k);
        return new Rect(in.x() + (in.w() - pw) / 2, in.y() + (in.h() - ph) / 2, pw, ph);
    }

    private static void time(Ui ui, Rect view, Recorder r) {
        String text = r.state() == Recorder.State.STOPPING ? "Saving" : RecordingStudioApp.time(r.clockNanos() / 1_000_000);
        int w = ui.font.getWidth(text) + 18;
        Gfx.round(ui.ctx, view.cx() - w / 2, view.y() + 4, w, 13, 6, 0xC0000000);
        Gfx.circle(ui.ctx, view.cx() - w / 2 + 7, view.y() + 10, 3, RED);
        ui.text(text, view.cx() - w / 2 + 13, view.y() + 7, WHITE);
    }

    private void controls(Ui ui, Rect a, Recorder r) {
        int cy = a.bottom() - 24;
        ui.ctx.fill(a.x(), a.bottom() - 62, a.right(), a.bottom(), SHADE);
        zoomButton(ui, new Rect(a.cx() - 13, a.bottom() - 78, 26, 13));
        if (r == null) ui.tabs("camera", new Rect(a.cx() - 38, a.bottom() - 58, 76, 13), new String[]{"Photo", "Video"}, video ? 1 : 0, this::mode);
        ui.button(new Rect(a.x() + 2, a.bottom() - 59, 18, 15), PhoneScreen.TURN, PhoneScreen::turnView);
        ui.button(new Rect(a.right() - 20, a.bottom() - 59, 18, 15), FLIP, this::flip);
        lastButton(ui, new Rect(a.x() + 12, cy - 12, 24, 24));
        shutterButton(ui, a.cx(), cy, r);
        if (r == null) ui.button(new Rect(a.right() - 34, cy - 10, 20, 20), "\u21F2", () -> wide = true);
    }

    private void sideControls(Ui ui, Rect a, Rect view, Recorder r) {
        int x = (view.right() + a.right()) / 2;
        zoomButton(ui, new Rect(view.right() - 32, a.bottom() - 18, 26, 13));
        if (r == null) ui.tabs("camera", new Rect(view.x() + 6, a.bottom() - 18, 76, 13), new String[]{"Photo", "Video"}, video ? 1 : 0, this::mode);
        ui.button(new Rect(view.x() + 6, a.y() + 6, 20, 16), PhoneScreen.TURN, PhoneScreen::turnView);
        ui.button(new Rect(view.right() - 26, a.y() + 6, 20, 16), FLIP, this::flip);
        lastButton(ui, new Rect(x - 12, a.y() + 14, 24, 24));
        shutterButton(ui, x, a.cy(), r);
        if (r == null) ui.button(new Rect(x - 10, a.bottom() - 36, 20, 20), "\u21F2", () -> wide = false);
    }

    private void mode(int i) { video = i == 1; }

    private void zoomButton(Ui ui, Rect r) {
        Gfx.round(ui.ctx, r, 6, SHADE);
        ui.centered(zoom == Math.rint(zoom) ? (int) zoom + "x" : String.format(java.util.Locale.ROOT, "%.1fx", zoom), r.cx(), r.cy() - 4, WHITE);
        ui.onClick(r, this::nextZoom);
        ui.mark("Zoom", r);
    }

    private void nextZoom() {
        for (double z : ZOOMS) if (z > zoom + 0.01) { zoom = z; return; }
        zoom = 1;
    }

    private void lastButton(Ui ui, Rect r) {
        if (last == null) Gfx.round(ui.ctx, r, 5, 0xFF3A3D44);
        else { // the middle of the picture, square
            int s = Math.min(lastW, lastH);
            ui.ctx.drawTexture(RenderPipelines.GUI_TEXTURED, last, r.x(), r.y(), (lastW - s) / 2f, (lastH - s) / 2f, r.w(), r.h(), s, s, lastW, lastH);
        }
        ui.onClick(r, this::openLast);
        ui.mark("Last picture", r);
    }

    private void shutterButton(Ui ui, int cx, int cy, Recorder r) {
        Rect b = new Rect(cx - 15, cy - 15, 30, 30);
        Gfx.circle(ui.ctx, cx, cy, 15, WHITE);
        Gfx.circle(ui.ctx, cx, cy, 13, 0xFF000000);
        ui.sink(b);
        if (r != null) Gfx.round(ui.ctx, new Rect(cx - 6, cy - 6, 12, 12), 3, RED);
        else Gfx.circle(ui.ctx, cx, cy, 11, video ? RED : saving ? 0xFFB0B4BC : WHITE);
        Gfx.pop(ui.ctx);
        ui.onClick(b, this::shutter);
        ui.mark("Shutter", b);
    }

    private void review(Ui ui, Rect a) {
        Rect p = fit(new Rect(a.x(), a.y(), a.w(), a.h() - 20), lastW, lastH);
        ui.ctx.drawTexture(RenderPipelines.GUI_TEXTURED, last, p.x(), p.y(), 0, 0, p.w(), p.h(), lastW, lastH, lastW, lastH);
        int w = (a.w() - 16) / 2;
        ui.button(new Rect(a.x() + 6, a.bottom() - 17, w, 15), "Camera", () -> reviewing = false);
        ui.button(new Rect(a.x() + 10 + w, a.bottom() - 17, w, 15), "Gallery", () -> os.open("screenshots"));
    }

    @Override public boolean mouseScrolled(double x, double y, double amount) {
        zoom = Math.max(1, Math.min(CameraFrame.MAX_ZOOM, zoom * Math.pow(1.15, amount)));
        if (zoom < 1.05) zoom = 1;
        return true;
    }
}
