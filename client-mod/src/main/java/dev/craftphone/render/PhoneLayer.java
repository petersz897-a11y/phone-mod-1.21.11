package dev.craftphone.render;

//? if >=1.21.6
import com.mojang.blaze3d.buffers.GpuBufferSlice;
//? end
import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.craftphone.CraftPhoneClient;
import dev.craftphone.hold.PhoneCosmetics;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.screen.ChatScreen;
//? if >=1.21.6
import net.minecraft.client.render.RawProjectionMatrix;
//? end
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
//? if >=1.21.9
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import net.minecraft.client.render.command.RenderDispatcher;
//? end
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.Window;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Smooth edges for the first-person phone. Minecraft has no anti-aliasing, so the phone is drawn at four times the window's
 * resolution into its own transparent texture (just the part of the window it covers) and then laid over the game,
 * sixteen samples per pixel, before the rest of the HUD. Twice the resolution and four samples when that would be too much. The world around and behind it is untouched. Off, or if it ever
 * fails, the phone is drawn straight into the hand pass as before.
 *
 * <p>Also knows where the phone is in the window, so chat makes room for it.
 */
public final class PhoneLayer {
    private PhoneLayer() {}

    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final Identifier TEXTURE = Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/phone_layer");
    private static final int STEP = 64;                // region sizes are rounded up to this
    private static final int PICTURE = 2;              // samples per pixel and axis when it is laid over the game
    private static final long FINE_PIXELS = 48_000_000; // four hundred megabytes; the raised phone in a 4K window needs 40
    private static final float DIAGONAL = 1.13f;       // a phone half as wide as long is this much wider than its length at some moment of the turn
    private static final double FINE_FRAME_MS = 20, TOO_SLOW_MS = 30; // slower games keep to four samples, or go back to them until the phone is put away
    private static final int RELEASE_AFTER_TICKS = 40;
    private static final float RAISED_MAX = 0.92f;     // the raised phone (86% at most) with its buttons, seen from close by
    private static final float HAND_FOV = 70f;         // GameRenderer draws the hand with a fixed 70 degree projection

    private static final Class<?> IRIS = iris();

    private static SimpleFramebuffer target, picture;  // what is drawn, and what is laid over the game: the same, or half its size
    private static int samples;                        // of the target, per pixel and axis
    //? if <26.2
    private static VertexConsumerProvider.Immediate immediate;
    private static BufferAllocator allocator;
    //? end
    //? if >=26.2
    //- private static SubmitNodeStorage queue;
    //? elif >=1.21.9
    private static OrderedRenderCommandQueueImpl queue;
    private static RenderDispatcher dispatcher;
    //? else
    //- private static OrderedRenderCommandQueue queue;
    //? end
    //? if >=1.21.6
    private static RawProjectionMatrix projection;
    //? end
    private static int regionX, regionY, regionW, regionH;
    private static boolean pending, failed;
    /** The window's size in pixels at the start of the frame: while the world is drawn, mods that scale its resolution let the window look smaller. */
    static int windowW, windowH;
    static float windowScale; // and its pixels per GUI unit
    private static int idleTicks;

    // the phone's bounding box in window pixels, and its pose, in the frame it was last drawn
    private static float left, top, right, bottom, raise, open;
    private static boolean leftHand;
    private static long boundsFrame = -100;

    public static void register() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS, Identifier.of(CraftPhoneClient.MOD_ID, "phone_layer"), (ctx, counter) -> composite(ctx));
        HudElementRegistry.replaceElement(VanillaHudElements.CHAT, old -> (ctx, counter) -> chat(old, ctx, counter));
    }

    static Matrix4f handProjection() {
        return new Matrix4f().perspective((float) Math.toRadians(HAND_FOV), (float) windowW / windowH, 0.05f, 100f);
    }

    /** Draws the own phone in first person: smooth when possible, else into the hand pass's queue. */
    static void draw(MatrixStack m, OrderedRenderCommandQueue fallback, int light, float raise, float open, float turn, boolean leftHand, float tickDelta) {
        boolean inView = locate(m.peek().getPositionMatrix());
        PhoneLayer.raise = raise;
        PhoneLayer.open = open;
        PhoneLayer.leftHand = leftHand;
        if (!inView || failed || !PhoneOS.get().settings().smoothEdges || shaderPack()) {
            HeldPhoneRenderer.drawOwnPhone(m, fallback, light, true, tickDelta);
            return;
        }
        //? if >=1.21.6
        GpuBufferSlice oldProjection = RenderSystem.getProjectionMatrixBuffer();
        //? else
        //- Matrix4f oldProjection = RenderSystem.getProjectionMatrix();
        //? end
        ProjectionType oldType = RenderSystem.getProjectionType();
        try {
            int w = (int) Math.ceil(right - left) + 2, h = (int) Math.ceil(bottom - top) + 2;
            ensure(w, h, turn <= 0 ? 0 : turn < 1 ? 1 : 2, false);
            int rw = regionW = Math.max(w, target.textureWidth / samples), rh = regionH = Math.max(h, target.textureHeight / samples);
            regionX = Math.round((left + right - rw) / 2);
            regionY = Math.round((top + bottom - rh) / 2);
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(target.getColorAttachment(), 0, target.getDepthAttachment(), 1);
            //? if >=1.21.6
            RenderSystem.setProjectionMatrix(projection.set(crop(regionX, regionY, rw, rh).mul(handProjection())), ProjectionType.PERSPECTIVE);
            RenderSystem.outputColorTextureOverride = target.getColorAttachmentView();
            RenderSystem.outputDepthTextureOverride = target.getDepthAttachmentView();
            //? else
            //- RenderSystem.setProjectionMatrix(crop(regionX, regionY, rw, rh).mul(handProjection()), ProjectionType.PERSPECTIVE);
            //- dev.craftphone.compat.DrawTarget.set(target);
            //? end
            HeldPhoneRenderer.drawOwnPhone(m, queue, light, true, tickDelta);
            //? if >=26.3
            //- try (var frame = Minecraft.getInstance().gameRenderer.featureRenderDispatcher().prepareFrame(queue);
            //-      var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "PhoneOS phone layer", target.getColorTextureView(), java.util.Optional.empty(), target.getDepthTextureView(), java.util.OptionalDouble.empty())) {
            //-     RenderSystem.bindDefaultUniforms(pass);
            //-     FeatureRenderDispatcher.renderAllFeatures(pass, frame);
            //- }
            //? elif >=26.2
            //- Minecraft.getInstance().gameRenderer.featureRenderDispatcher().renderAllFeatures(queue);
            //? elif >=1.21.9
            dispatcher.render();
            immediate.draw();
            //? else
            //- immediate.draw();
            //? end
            if (picture != target) Halve.copy(target, picture);
            pending = true;
        } catch (RuntimeException e) {
            LOG.error("[PhoneOS] Smooth phone edges failed; drawing the phone without them until it is put away", e);
            failed = true;
        } finally {
            //? if >=1.21.6
            RenderSystem.outputColorTextureOverride = null;
            RenderSystem.outputDepthTextureOverride = null;
            //? else
            //- dev.craftphone.compat.DrawTarget.set(null);
            //? end
            RenderSystem.setProjectionMatrix(oldProjection, oldType);
        }
    }

    /** With a shader pack, Iris draws everything of the hand pass into its own buffers: our texture would stay empty and the cropped phone land in the game's picture. */
    static boolean shaderPack() {
        if (IRIS == null) return false;
        try { return (boolean) IRIS.getMethod("isShaderPackInUse").invoke(IRIS.getMethod("getInstance").invoke(null)); }
        catch (ReflectiveOperationException e) { return false; }
    }

    private static Class<?> iris() {
        try { return FabricLoader.getInstance().isModLoaded("iris") ? Class.forName("net.irisshaders.iris.api.v0.IrisApi") : null; }
        catch (ClassNotFoundException e) { LOG.warn("[PhoneOS] This Iris version is unknown; with shaders the phone may be drawn in the wrong place"); return null; }
    }

    /** Clip-space transform that makes the given window rectangle (pixels, y down) fill the whole target. */
    private static Matrix4f crop(int x, int y, int w, int h) {
        float fw = windowW, fh = windowH;
        return new Matrix4f().scale(fw / w, fh / h, 1).translate(1 - (2 * x + w) / fw, (2 * y + h) / fh - 1, 0);
    }

    /** Finds the phone's bounding box in the window, clipped to it. False when it is not in view. */
    private static boolean locate(Matrix4f pose) {
        PhoneCosmetics.Model model = PhoneCosmetics.model(PhoneOS.get().settings().phoneModel);
        float fw = windowW, fh = windowH;
        Matrix4f mvp = handProjection().mul(RenderSystem.getModelViewMatrix()).mul(pose);
        float hw = model.width() / 2 + 0.008f, hh = model.height() / 2 + 0.008f, hd = model.depth() / 2 + 0.012f; // buttons, camera module
        PhonePet pet = pet(model);
        float beside = pet == null || !inHand() ? 0 : pet.left;
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (int i = 0; i < (beside > 0 ? 16 : 8); i++) { // the phone, and what hangs beside it
            Vector4f v = (i < 8 ? new Vector4f((i & 1) == 0 ? -hw : hw, (i & 2) == 0 ? -hh : hh, (i & 4) == 0 ? -hd : hd, 1)
                    : new Vector4f(-hw - ((i & 1) == 0 ? beside : 0), (i & 2) == 0 ? pet.bottom() : pet.top(), (i & 4) == 0 ? -pet.deep : pet.deep, 1)).mul(mvp);
            if (v.w <= 0.01f) return false;
            float x = (v.x / v.w * 0.5f + 0.5f) * fw, y = (0.5f - v.y / v.w * 0.5f) * fh;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        left = Math.max(0, x0); top = Math.max(0, y0); right = Math.min(fw, x1); bottom = Math.min(fh, y1);
        if (right - left < 1 || bottom - top < 1) return false;
        boundsFrame = LiveScreen.frame();
        return true;
    }

    /** What hangs on the phone's case, or null. */
    private static PhonePet pet(PhoneCosmetics.Model model) { return PhonePet.of(PhoneCosmetics.phoneCase(PhoneOS.get().settings().phoneCase), model, false); }

    /** On its side the phone has nothing hanging on it. */
    private static boolean inHand() { return HeldPhoneRenderer.petSize() > 0; }

    private static int lying; // 0 upright, 1 turning, 2 on its side: each has its own size

    /** @param unseen the phone is in the pocket: the moment to fit the size and the samples anew, which costs a hitch */
    private static void ensure(int w, int h, int lies, boolean unseen) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (queue == null) {
            //? if <26.2
            allocator = new BufferAllocator(1 << 18);
            immediate = VertexConsumerProvider.immediate(allocator);
            //? end
            //? if >=26.2
            //- queue = new SubmitNodeStorage();
            //? elif >=1.21.9
            queue = new OrderedRenderCommandQueueImpl();
            dispatcher = new RenderDispatcher(queue, c.getBlockRenderManager(), immediate, c.getAtlasManager(),
                    c.getBufferBuilders().getOutlineVertexConsumers(), c.getBufferBuilders().getEffectVertexConsumers(), c.textRenderer);
            //? else
            //- queue = new OrderedRenderCommandQueue(immediate);
            //? end
            //? if >=1.21.6
            projection = new RawProjectionMatrix("PhoneOS phone layer");
            //? end
        }
        int tw = target == null ? 0 : target.textureWidth, th = target == null ? 0 : target.textureHeight;
        // Big enough for the raised phone from the start: growing while it comes up would cost a hitch every few frames.
        PhoneCosmetics.Model model = PhoneCosmetics.model(PhoneOS.get().settings().phoneModel);
        if (lies == 0) {
            h = Math.max(h, Math.min(windowH, (int) (windowH * RAISED_MAX)));
            PhonePet pet = pet(model);
            w = Math.max(w, Math.min(windowW, (int) (h * ((model.width() + (pet == null ? 0 : pet.left)) / model.height() + 0.1f))));
        } else if (lies == 1) { // the whole way round at once, for the same reason
            w = Math.max(w, Math.min(windowW, (int) (windowW * LiveScreenPolicy.SIDEWAYS_WIDTH * DIAGONAL)));
            h = windowH;
        }
        int rw = (w + STEP - 1) / STEP * STEP, rh = (h + STEP - 1) / STEP * STEP;
        // On its side the phone is twice as large, its edges are straight, and a video plays: four samples, for the game's speed.
        boolean refit = lies != lying || unseen;
        lying = lies;
        if (target != null && !refit) { rw = Math.max(rw, tw / samples); rh = Math.max(rh, th / samples); }
        // Swinging out of the pocket it is wider for a moment than at rest: that is fitted into the same texture, a little less fine.
        if (target != null && !refit && lies == 0) { rw = tw / samples; rh = th / samples; }
        boolean tooSlow = samples > PICTURE && LiveScreen.frameMsEma() > TOO_SLOW_MS;
        if (rw * samples == tw && rh * samples == th && target != null && !tooSlow && !unseen) return;
        int k = lies == 0 && (target == null || refit || samples > PICTURE) && LiveScreen.frameMsEma() < (samples > PICTURE ? TOO_SLOW_MS : FINE_FRAME_MS) && 16L * rw * rh <= FINE_PIXELS ? 2 * PICTURE : PICTURE;
        if (target != null && rw * k == tw && rh * k == th && k == samples) return;
        free();
        samples = k;
        timesMade++;
        target = new SimpleFramebuffer("PhoneOS phone layer", rw * k, rh * k, true);
        picture = k == PICTURE ? target : new SimpleFramebuffer("PhoneOS phone layer", rw * PICTURE, rh * PICTURE, false);
        c.getTextureManager().registerTexture(TEXTURE, new LiveScreen.LiveTexture(picture));
        if (!unseen) return;
        // The graphics driver only gets the memory when it is first used: now, not when the phone comes into view.
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(target.getColorAttachment(), 0, target.getDepthAttachment(), 1);
        if (picture != target) Halve.copy(target, picture);
    }

    private static int timesMade; // for tests: making it costs a hitch
    public static int timesMade() { return timesMade; }

    /** Of the phone drawn last; 0 without the layer. */
    public static int samplesPerPixel() { return target == null ? 0 : samples * samples; }

    private static void free() {
        if (target == null) return;
        MinecraftClient.getInstance().getTextureManager().destroyTexture(TEXTURE);
        if (picture != target) picture.delete();
        target.delete();
        target = picture = null;
    }

    private static void composite(DrawContext ctx) {
        if (!pending) return;
        pending = false;
        int tw = picture.textureWidth, th = picture.textureHeight;
        float px = 1f / MinecraftClient.getInstance().getWindow().getScaleFactor();
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.scale(px, px); // window pixels, so every pixel averages exactly its own four samples
        //? if >=1.21.6
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, TEXTURE, regionX, regionY, 0, th, regionW, regionH, tw, -th, tw, th, -1);
        //? else
        //- ctx.draw(); // what was drawn before goes underneath
        //- dev.craftphone.compat.Premultiplied.draw(m.peek().getPositionMatrix(), picture.getColorAttachment(), regionX, regionY, regionW, regionH);
        //? end
        m.popMatrix();
    }

    static void beginFrame() {
        pending = false;
        Window win = MinecraftClient.getInstance().getWindow();
        windowW = win.getFramebufferWidth();
        windowH = win.getFramebufferHeight();
        windowScale = (float) win.getScaleFactor();
    }

    /**
     * The layer is made before the phone is first seen and kept as long as the player is in a world: in a 4K window making it
     * takes 20 ms, which made every take-out begin with a stop and a jump.
     */
    static void tick(boolean inWorld, boolean phoneVisible) {
        if (!phoneVisible) failed = false;
        if (inWorld && PhoneOS.get().settings().smoothEdges && !shaderPack()) {
            idleTicks = 0;
            if (!phoneVisible) ensure(0, 0, 0, true);
            return;
        }
        if (queue != null && ++idleTicks > RELEASE_AFTER_TICKS) release();
    }

    static void release() {
        pending = false;
        free();
        if (queue == null) return;
        //? if >=1.21.9 <26.2
        dispatcher.close();
        //? end
        //? if <26.2
        allocator.close();
        //? end
        //? if >=1.21.6
        projection.close();
        //? end
        queue = null;
    }

    // ---- making room ----
    /** The phone's box in window GUI units {left, top, right, bottom}, or null when it was not drawn in first person just now. */
    public static float[] bounds() {
        if (LiveScreen.frame() - boundsFrame > 1) return null;
        float k = 1f / MinecraftClient.getInstance().getWindow().getScaleFactor();
        return new float[]{left * k, top * k, right * k, bottom * k};
    }

    /** Chat sits where the phone is: move it beside the phone, and shrink it when it would not fit, so both stay readable. */
    private static void chat(HudElement chat, DrawContext ctx, RenderTickCounter counter) {
        MinecraftClient c = MinecraftClient.getInstance();
        float[] b = bounds();
        if (b == null || c.currentScreen instanceof ChatScreen) { chat.render(ctx, counter); return; }
        float w = ctx.getScaledWindowWidth(), chatW = ChatHud.getWidth(c.options.getChatWidth().getValue()) + 12;
        float[] at = LiveScreenPolicy.chatBeside(b[0], b[2], w, chatW, leftHand, raise, open);
        float baseline = ctx.getScaledWindowHeight() - 40; // vanilla's bottom line of chat
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(at[0], baseline);
        m.scale(at[1], at[1]);
        m.translate(0, -baseline);
        chat.render(ctx, counter);
        m.popMatrix();
    }
}
