package dev.craftphone.render;

import dev.craftphone.CraftPhoneClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.record.Recorder;
import dev.craftphone.record.RecordingStudio;
import dev.craftphone.ui.PhoneScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.Identifier;

/**
 * What the phone's camera sees: a copy of the middle of the game's picture, taken when the world is drawn and the hand, the phone
 * and the HUD are not yet. The viewfinder, photos and videos of the Camera app all show this copy, so the world is not
 * drawn a second time. Only the front camera needs that: the player seen from the front, drawn just before the player's own
 * view and then painted over by it. It costs nothing while nobody asks for it. Render thread only.
 */
public final class CameraFeed {
    private CameraFeed() {}

    private static final Identifier TEXTURE = Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/camera");
    private static final long ASKED_NANOS = 500_000_000L, RELEASE_NANOS = 5_000_000_000L;
    private static final long NEXT_PICTURE_NANOS = 12_000_000L; // more than 60 a second would only cost time

    private static SimpleFramebuffer picture;
    /** How far the front camera is from the face, compared with the game's own view from the front: as far as an arm reaches. */
    public static final float ARM = 0.34f;

    private static boolean wide, filled, front;
    private static Perspective own; // the player's own view while the front camera's picture is drawn, else null
    private static int shortSide;
    private static double zoom = 1;
    private static long askedAt = System.nanoTime() - RELEASE_NANOS, copiedAt;

    /** To be called for as long as pictures are wanted, with what {@link CameraFrame#of} needs. */
    public static void ask(boolean onItsSide, boolean selfie, double zoomed, int atMost) {
        wide = onItsSide;
        front = selfie;
        zoom = zoomed;
        shortSide = atMost;
        askedAt = System.nanoTime();
    }

    /** While a video is recorded: the pictures go on although the phone's screen is not drawn, as in third person. */
    public static void keepOn() { askedAt = System.nanoTime(); }

    /**
     * With a shader pack, Iris draws the hands into the world, so the camera would film the phone itself. While the Camera
     * is used they are left out, and the phone is the flat one, as in third person.
     */
    public static boolean hidesHands() {
        if (!PhoneLayer.shaderPack()) return false;
        Recorder r = Recorder.active();
        return r != null && RecordingStudio.CAMERA.equals(r.session().mode())
                || MinecraftClient.getInstance().currentScreen instanceof PhoneScreen && "camera".equals(PhoneOS.get().currentId());
    }

    /** Whether the world is being drawn for the front camera right now. */
    public static boolean selfie() { return own != null; }

    /** Before the world is drawn: whether to draw it for the front camera first. Then {@link #endSelfie} must follow. */
    public static boolean beginSelfie() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (!front || own != null || c.player == null || !due()) return false;
        own = c.options.getPerspective();
        c.options.setPerspective(Perspective.THIRD_PERSON_FRONT);
        return true;
    }

    public static void endSelfie() {
        MinecraftClient.getInstance().options.setPerspective(own);
        own = null;
    }

    private static boolean due() {
        long now = System.nanoTime();
        return picture != null && now - askedAt <= ASKED_NANOS && now - copiedAt >= NEXT_PICTURE_NANOS;
    }

    /** The newest picture, or null when there is none of the wanted shape yet. */
    public static Framebuffer picture() { return filled && picture.textureWidth > picture.textureHeight == wide ? picture : null; }

    /** At the end of a frame, where a new framebuffer disturbs nothing that is being drawn. */
    static void prepare() {
        MinecraftClient c = MinecraftClient.getInstance();
        long idle = System.nanoTime() - askedAt;
        if (idle > RELEASE_NANOS || c.world == null) { release(); return; }
        if (idle > ASKED_NANOS) return;
        CameraFrame frame = CameraFrame.of(c.getFramebuffer().textureWidth, c.getFramebuffer().textureHeight, wide, zoom, shortSide);
        if (picture != null && picture.textureWidth == frame.outW() && picture.textureHeight == frame.outH()) return;
        release();
        picture = new SimpleFramebuffer("PhoneOS camera", frame.outW(), frame.outH(), false);
        c.getTextureManager().registerTexture(TEXTURE, new LiveScreen.LiveTexture(picture));
    }

    /** The world is complete; the hand comes next. */
    public static void worldDrawn() {
        if (front != selfie() || !due()) return;
        Framebuffer from = MinecraftClient.getInstance().getFramebuffer();
        // Measured now: mods that scale the world's resolution draw it into a picture of another size than the window.
        CameraFrame frame = CameraFrame.of(from.textureWidth, from.textureHeight, picture.textureWidth > picture.textureHeight, zoom, 0);
        copiedAt = System.nanoTime();
        Halve.part(from, frame.x(), frame.y(), frame.w(), frame.h(), picture);
        filled = true;
        LiveScreen.pictureArrived();
    }

    /** Draws the newest picture. */
    public static void draw(DrawContext ctx, int x, int y, int w, int h) {
        int tw = picture.textureWidth, th = picture.textureHeight;
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, 0, th, w, h, tw, -th, tw, th); // framebuffers are upside down
    }

    static void release() {
        if (picture == null) return;
        MinecraftClient.getInstance().getTextureManager().destroyTexture(TEXTURE);
        picture.delete();
        picture = null;
        filled = false;
    }
}
