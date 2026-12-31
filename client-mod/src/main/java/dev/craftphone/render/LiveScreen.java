package dev.craftphone.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import dev.craftphone.CraftPhoneClient;
import dev.craftphone.hold.HeldPhoneController;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.os.Settings;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.PhoneDisplay;
import dev.craftphone.ui.PhoneScreen;
import dev.craftphone.ui.Rect;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
//? if >=1.21.9
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
//? end
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
//? if >=1.21.6
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.render.fog.FogRenderer;
//? end
import net.minecraft.client.render.VertexConsumerProvider;
//? if >=1.21.9
import net.minecraft.client.render.command.OrderedRenderCommandQueueImpl;
import net.minecraft.client.render.command.RenderDispatcher;
//? end
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.Window;
import net.minecraft.resource.ResourceType;
import net.minecraft.resource.SynchronousResourceReloader;
import net.minecraft.util.Identifier;
import net.minecraft.world.GameMode;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * The 3D phone's live screen: the real {@link PhoneDisplay} rendered into an off-screen texture that the held phone's
 * screen quad samples.
 *
 * <p>How it fits the 1.21.11 pipeline: GUI drawing only records into a {@link GuiRenderState}; a {@link GuiRenderer}
 * later turns that into draws on the main framebuffer. We own a second pair. After the frame's own GUI pass
 * ({@code GameRenderer.render} TAIL) we draw the display into our state and execute it with our renderer, whose
 * output framebuffer, projection size and scissor scale are redirected to our {@link SimpleFramebuffer} by
 * {@code GuiRendererMixin} (only while {@link #rendering}, only for our instance). The texture is therefore written
 * strictly between frames: the main GUI pass is untouched, no pass reads the texture while it is written (no tearing),
 * and the next frame's hand pass samples a complete picture. Our pass never draws a phone, and the phone renderer
 * refuses the texture while {@link #isRendering()} (no recursion).
 *
 * <p>Interaction: the hand pass records where the screen quad lands in the window ({@link #recordQuad}); an open
 * {@link PhoneScreen} maps the mouse through that projective quad onto the same display instance.
 */
public final class LiveScreen {
    private LiveScreen() {}

    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    public static final Identifier TEXTURE = Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/live_screen");
    public static final int W = LiveScreenPolicy.W, H = LiveScreenPolicy.H;
    private static final int RELEASE_AFTER_TICKS = 40; // out of the world for 2 s: free the GPU memory
    private static final long BUSY_NANOS = 400_000_000L; // after input the interface animates: refresh every frame

    //? if >=1.21.6 <1.21.9
    //- public static boolean creating; // for SpecialGuiElementRegistryMixin
    //? end
    private static SimpleFramebuffer target;
    //? if >=1.21.6
    private static GuiRenderer renderer;
    private static GuiRenderState state;
    //? else
    //- private static VertexConsumerProvider.Immediate immediate;
    //? end
    private static BufferAllocator allocator;
    //? if >=1.21.9
    private static RenderDispatcher dispatcher;
    //? end
    private static int scale;
    private static boolean rendering, dirty = true, failed;
    private static PhoneDisplay.View shown; // what the texture holds now; null = nothing valid
    private static long lastRefresh, busyUntil;
    private static int idleTicks, warmFrames;
    private static final int WARM_FRAMES = 60;
    private static final PhoneDisplay presentation = new PhoneDisplay(false); // privacy views (third person); never interactive

    // where the screen quad was drawn, in window GUI coordinates
    private static ScreenQuad quad;
    private static long frame, quadFrame = -100;

    // measurements
    private static long frameStart, lastFrameEnd;
    private static final double LONGEST_USUAL_MS = 100; // one long hitch doesn't make a slow game
    private static double frameMsEma = 16;
    private static long statFrames, statRenderNanos, statRefreshes, statRefreshNanos;

    public static void register() {
        PhoneLayer.register();
        ClientTickEvents.END_CLIENT_TICK.register(LiveScreen::tick);
        // The raised phone is the interface: no crosshair over its screen.
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, old -> (ctx, counter) -> { if (!physical()) old.render(ctx, counter); });
        //? if >=1.21.9
        ResourceLoader.get(ResourceType.CLIENT_RESOURCES).registerReloader(Identifier.of(CraftPhoneClient.MOD_ID, "live_screen"),
                (SynchronousResourceReloader) manager -> { release(); PhoneLayer.release(); });
        //? else
        //- net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
        //- @Override public Identifier getFabricId() { return Identifier.of(CraftPhoneClient.MOD_ID, "live_screen"); }
        //- @Override public void reload(net.minecraft.resource.ResourceManager manager) { release(); PhoneLayer.release(); }
        //- });
        //? end
    }

    private static Settings settings() { return PhoneOS.get().settings(); }

    // ---- what to show ----
    /** Content for the own phone's screen quad this frame, or null when the live screen is off (old painter). */
    public static LiveScreenPolicy.Content content(boolean firstPerson) {
        if (!settings().liveScreen) return null;
        if (firstPerson) return LiveScreenPolicy.Content.LIVE;
        PhoneOS os = PhoneOS.get();
        return LiveScreenPolicy.thirdPerson(LiveScreenPolicy.Privacy.of(settings().thirdPersonScreen), os.locked(), os.currentId(), os.calls().active());
    }

    private static PhoneDisplay.View view(LiveScreenPolicy.Content c) {
        return c == null ? null : switch (c) {
            case LIVE -> PhoneDisplay.View.LIVE;
            case LOCK -> PhoneDisplay.View.LOCK;
            case HOME -> PhoneDisplay.View.HOME;
            default -> null;
        };
    }

    /** Whether the texture currently holds this content and may be drawn. */
    public static boolean holds(LiveScreenPolicy.Content c) {
        PhoneDisplay.View v = view(c);
        return v != null && v == shown && target != null && !rendering;
    }

    public static boolean isRendering() { return rendering; }

    /** The held phone is raised in front of the camera when open (instead of handing over to the flat 2D phone). */
    public static boolean raised() { return settings().liveScreen; }

    /** True when the open phone is used through the 3D phone: first person, hand visible, screen quad seen just now. */
    public static boolean physical() {
        return possible() && HeldPhoneController.get().hold().visible() && quad != null && frame - quadFrame <= 2;
    }

    /** Whether the 3D phone can be seen in this view at all (first person, hand drawn). */
    public static boolean possible() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (!settings().liveScreen || c.world == null || c.player == null || c.options.hudHidden || !c.options.getPerspective().isFirstPerson() || CameraFeed.hidesHands()) return false;
        return c.interactionManager == null || c.interactionManager.getCurrentGameMode() != GameMode.SPECTATOR;
    }

    /** Something was pressed, scrolled or typed: show it at once, and what it sets in motion smoothly. */
    public static void markDirty() { dirty = true; busyUntil = System.nanoTime() + BUSY_NANOS; }

    /** A new picture for something on the screen, such as a video's: one more drawing is enough. */
    public static void pictureArrived() { dirty = true; }

    private static float tilt; // how far the phone is through a movement, 0 to 1

    /** Where the phone is between two resting places. On its way light runs over the glass; at rest nothing covers the screen. */
    static void moving(float progress) {
        if (progress < 0.002f || progress > 0.998f) progress = 0; // as good as there
        if (progress == tilt) return;
        tilt = progress;
        dirty = true;
    }

    private static final int GLINT_ALPHA = 44, GLINT_SIZE = 46, GLINT_ANGLE = 24;

    private static void glint(DrawContext ctx) {
        int alpha = Math.round(GLINT_ALPHA * 4 * tilt * (1 - tilt));
        if (alpha <= 0) return;
        int light = alpha << 24 | 0xFFFFFF, clear = 0xFFFFFF;
        Gfx.push(ctx, W / 2f, tilt * (H + 4 * GLINT_SIZE) - 2 * GLINT_SIZE, 1);
        Gfx.rotate(ctx, -GLINT_ANGLE);
        Gfx.vGradient(ctx, new Rect(-H / 2, -GLINT_SIZE, H, GLINT_SIZE), clear, light);
        Gfx.vGradient(ctx, new Rect(-H / 2, 0, H, GLINT_SIZE / 3), light, clear);
        Gfx.vGradient(ctx, new Rect(-H / 2, GLINT_SIZE / 2, H, GLINT_SIZE / 6), light, clear);
        Gfx.pop(ctx);
    }

    static long frame() { return frame; }

    // ---- projection and mouse mapping ----
    /**
     * Called by the first-person phone renderer with the pose of the phone and the screen quad's corners (phone space,
     * y up), while the model-view set by GameRenderer.renderHand is active.
     */
    public static void recordQuad(Matrix4f pose, float x0, float y0, float x1, float y1, float z) {
        Window w = MinecraftClient.getInstance().getWindow();
        Matrix4f mvp = PhoneLayer.handProjection().mul(RenderSystem.getModelViewMatrix()).mul(pose);
        double[] p = new double[8];
        float[][] corners = {{x0, y1}, {x1, y1}, {x1, y0}, {x0, y0}}; // display TL, TR, BR, BL
        for (int i = 0; i < 4; i++) {
            Vector4f v = new Vector4f(corners[i][0], corners[i][1], z, 1).mul(mvp);
            if (v.w <= 1e-6f) return; // behind the camera
            p[i * 2] = (v.x / v.w * 0.5 + 0.5) * w.getScaledWidth();
            p[i * 2 + 1] = (0.5 - v.y / v.w * 0.5) * w.getScaledHeight();
        }
        quad = new ScreenQuad(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7]);
        quadFrame = frame;
    }

    /** Window GUI point to display coordinates, or null when it is not on the 3D screen. */
    public static double[] toDisplay(double x, double y) {
        if (quad == null) return null;
        double[] uv = quad.toUnit(x, y);
        if (uv == null || uv[0] < 0 || uv[0] > 1 || uv[1] < 0 || uv[1] > 1) return null;
        return new double[]{uv[0] * W, uv[1] * H};
    }

    /** Display rectangle to its bounding box in window GUI coordinates. */
    public static Rect toWindow(Rect r) {
        if (quad == null) return r;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] c : new double[][]{{r.x(), r.y()}, {r.right(), r.y()}, {r.right(), r.bottom()}, {r.x(), r.bottom()}}) {
            double[] p = quad.toWindow(c[0] / W, c[1] / H);
            minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
        }
        return new Rect((int) Math.round(minX), (int) Math.round(minY), (int) Math.round(maxX - minX), (int) Math.round(maxY - minY));
    }

    // ---- per frame (GameRendererMixin) ----
    public static void beginFrame() {
        long now = System.nanoTime();
        HeldPhoneController.get().hold().frame(frameStart == 0 ? 0 : (now - frameStart) / 1e6);
        frameStart = now;
        dev.craftphone.hold.Walking.glide();
        PhoneLayer.beginFrame();
    }

    //? if >=1.21.6
    public static void endFrame(FogRenderer fog) {
    //? else
    //- public static void endFrame() {
    //? end
        long now = System.nanoTime();
        statFrames++;
        statRenderNanos += now - frameStart;
        if (lastFrameEnd != 0) frameMsEma += (Math.min(LONGEST_USUAL_MS, (now - lastFrameEnd) / 1e6) - frameMsEma) * 0.1;
        lastFrameEnd = now;
        frame++;
        dev.craftphone.browser.PageView.receive();
        CameraFeed.prepare();
        PhoneDisplay.View v = wanted();
        if (v == null) v = warmUp();
        if (v == null) return;
        Settings s = settings();
        long interval = LiveScreenPolicy.intervalNanos(s.liveScreenFps, s.liveScreenAdaptive, frameMsEma,
                PhoneOS.get().calls().active() || now < busyUntil || PhoneDisplay.live().moving());
        if (!dirty && v == shown && now - lastRefresh < interval && wantedScale() == scale) return;
        //? if >=1.21.6
        refresh(v, fog);
        //? else
        //- refresh(v);
        //? end
        lastRefresh = now;
        statRefreshes++;
        statRefreshNanos += System.nanoTime() - now;
    }

    /**
     * Fonts, pictures and the 3D model are made when they are first needed, which took a tenth of a second in the middle of the
     * first take-out. So the home screen is drawn unseen just after entering a world, and again when its icons have been read;
     * also when the window's size asks for another texture.
     */
    private static PhoneDisplay.View warmUp() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (!settings().liveScreen || failed || c.world == null || c.player == null || HeldPhoneController.get().hold().visible()) return null;
        if (target == null || scale != wantedScale()) warmFrames = 0;
        else if (warmFrames >= WARM_FRAMES) return null;
        if (++warmFrames != 1 && warmFrames != WARM_FRAMES) return null;
        HeldPhoneRenderer.prepare();
        dirty = true;
        return PhoneDisplay.View.HOME;
    }

    /** The view the texture should hold for the next frame, or null when no refresh is needed. */
    private static PhoneDisplay.View wanted() {
        MinecraftClient c = MinecraftClient.getInstance();
        HeldPhoneController ctl = HeldPhoneController.get();
        if (!settings().liveScreen || c.world == null || c.player == null || !ctl.hold().visible() || failed) return null;
        if (ctl.wake(1) <= 0.01f) return null; // asleep: the painter shows black or the always-on clock
        PhoneDisplay.View v = view(content(c.options.getPerspective().isFirstPerson()));
        // The flat 2D phone is showing the live display: it owns its hit regions this frame.
        if (v == PhoneDisplay.View.LIVE && c.currentScreen instanceof PhoneScreen && !physical()) return null;
        return v;
    }

    //? if >=1.21.6
    private static void refresh(PhoneDisplay.View v, FogRenderer fog) {
    //? else
    //- private static void refresh(PhoneDisplay.View v) {
    //? end
        MinecraftClient c = MinecraftClient.getInstance();
        ensure(c);
        int mx = -1, my = -1;
        if (v == PhoneDisplay.View.LIVE && c.currentScreen instanceof PhoneScreen s && !s.lookingAround() && physical()) {
            double[] p = toDisplay(c.mouse.getScaledX(c.getWindow()), c.mouse.getScaledY(c.getWindow()));
            if (p != null) { mx = (int) p[0]; my = (int) p[1]; }
        }
        PhoneDisplay display = v == PhoneDisplay.View.LIVE ? PhoneDisplay.live() : presentation;
        rendering = true;
        //? if <1.21.6
        //- Matrix4f oldProjection = RenderSystem.getProjectionMatrix();
        //- var oldType = RenderSystem.getProjectionType();
        //- RenderSystem.getModelViewStack().pushMatrix();
        //? end
        try {
            //? if >=26.2
            //- state.reset();
            //- GuiGraphics ctx = new GuiGraphics(c, state, mx, my) { // it clips to this size: the phone's, not the window's
            //-     @Override public int guiWidth() { return W * scale; }
            //-     @Override public int guiHeight() { return H * scale; }
            //- };
            //? elif >=1.21.11
            state.clear();
            DrawContext ctx = new DrawContext(c, state, mx, my);
            //? elif >=1.21.6
            //- state.clear();
            //- DrawContext ctx = new DrawContext(c, state);
            //? else
            //- RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorAttachment(), 0xFF000000);
            //- RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, W * scale, H * scale, 0, 1000, 21000), com.mojang.blaze3d.systems.ProjectionType.ORTHOGRAPHIC); // as GameRenderer does for the window
            //- RenderSystem.getModelViewStack().translation(0, 0, -11000);
            //- dev.craftphone.compat.DrawTarget.set(target);
            //- DrawContext ctx = new DrawContext(c, immediate);
            //? end
            Gfx.push(ctx, 0, 0, scale);
            display.render(ctx, new Rect(0, 0, W, H), mx, my, v);
            if (v == PhoneDisplay.View.LIVE) glint(ctx);
            Gfx.pop(ctx);
            //? if >=26.1
            //- RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), 0xFF000000);
            //- var window = c.gameRenderer.getGameRenderState().windowRenderState; // where GuiRenderer reads its size and scale
            //- int width = window.width, height = window.height, guiScale = window.guiScale;
            //- try {
            //-     window.width = W * scale;
            //-     window.height = H * scale;
            //-     window.guiScale = 1;
            //-     renderer.render(fog.getBuffer(FogRenderer.FogMode.NONE));
            //- } finally {
            //-     window.width = width;
            //-     window.height = height;
            //-     window.guiScale = guiScale;
            //- }
            //- renderer.endFrame();
            //? elif >=1.21.6
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorAttachment(), 0xFF000000);
            renderer.render(fog.getFogBuffer(FogRenderer.FogType.NONE));
            renderer.incrementFrame();
            //? else
            //- ctx.draw();
            //? end
            shown = v;
            dirty = false;
        } catch (RuntimeException e) {
            // Never take the game down for the phone's screen: fall back to the simple painter.
            LOG.error("[PhoneOS] Live screen failed; using the simple screen until the phone is put away", e);
            failed = true;
            shown = null;
            //? if >=1.21.6
            state.clear();
            //? end
        } finally {
            rendering = false;
            //? if <1.21.6
            //- dev.craftphone.compat.DrawTarget.set(null);
            //- RenderSystem.disableScissor();
            //- RenderSystem.getModelViewStack().popMatrix();
            //- RenderSystem.setProjectionMatrix(oldProjection, oldType);
            //? end
        }
    }

    private static int wantedScale() { return LiveScreenPolicy.scale(settings().liveScreenQuality, MinecraftClient.getInstance().getWindow().getFramebufferHeight()); }

    /** Pixels per GUI unit that are of use where the interface is being drawn right now: on the phone's own screen or in the window. */
    public static double pixelsPerUnit() {
        Window w = MinecraftClient.getInstance().getWindow();
        return rendering ? Math.min(scale, LiveScreenPolicy.visibleScale(w.getFramebufferHeight())) : w.getScaleFactor();
    }

    /** The same along the screen of a phone lying on its side, which is seen from closer by. */
    public static double sidewaysPixelsPerUnit() {
        Window w = MinecraftClient.getInstance().getWindow();
        if (!rendering) return w.getScaleFactor();
        float fw = w.getFramebufferWidth(), fh = w.getFramebufferHeight();
        return Math.min(scale, LiveScreenPolicy.sidewaysFrame(HeldPhoneRenderer.HUD_UNITS * (float) w.getScaleFactor(), fw, fh, (float) W / H)[0] * fh / H);
    }

    /** The phone's own screen is drawn with a matrix of this scale onto real pixels, so that clipping is exact to the pixel, too. 1 elsewhere. */
    public static int drawnScale() { return rendering ? scale : 1; }

    private static void ensure(MinecraftClient c) {
        int k = wantedScale();
        if (target != null && k == scale) return;
        release();
        scale = k;
        target = new SimpleFramebuffer("PhoneOS live screen", W * k, H * k, false);
        //? if <26.2
        allocator = new BufferAllocator(1536);
        //? end
        //? if >=26.2
        //- state = new GuiRenderState();
        //- renderer = new GuiRenderer(state, c.gameRenderer.featureRenderDispatcher(), List.of());
        //? elif >=1.21.6
        state = new GuiRenderState();
        VertexConsumerProvider.Immediate immediate = VertexConsumerProvider.immediate(allocator);
        //? else
        //- immediate = VertexConsumerProvider.immediate(allocator);
        //? end
        //? if >=1.21.9 <26.2
        OrderedRenderCommandQueueImpl queue = new OrderedRenderCommandQueueImpl();
        dispatcher = new RenderDispatcher(queue, c.getBlockRenderManager(), immediate, c.getAtlasManager(),
                c.getBufferBuilders().getOutlineVertexConsumers(), c.getBufferBuilders().getEffectVertexConsumers(), c.textRenderer);
        renderer = new GuiRenderer(state, immediate, queue, dispatcher, List.of());
        //? elif >=1.21.6 <1.21.9
        //- creating = true;
        //- try { renderer = new GuiRenderer(state, immediate, List.of()); } finally { creating = false; }
        //? end
        c.getTextureManager().registerTexture(TEXTURE, new LiveTexture(target));
        shown = null;
    }

    /** Frees the texture and renderer (world left, live screen turned off, resource reload). Calls are unaffected. */
    public static void release() {
        if (target == null) return;
        MinecraftClient.getInstance().getTextureManager().destroyTexture(TEXTURE);
        //? if >=1.21.6
        renderer.close();
        //? end
        //? if >=1.21.9 <26.2
        dispatcher.close();
        dispatcher = null;
        //? end
        //? if <26.2
        allocator.close();
        allocator = null;
        //? end
        target.delete();
        target = null;
        //? if >=1.21.6
        renderer = null;
        state = null;
        //? else
        //- immediate = null;
        //? end
        shown = null;
        dirty = true;
    }

    private static void tick(MinecraftClient c) {
        boolean seen = c.world != null && HeldPhoneController.get().hold().visible();
        PhoneLayer.tick(c.world != null, seen);
        if (!seen) failed = false; // try again next time the phone is taken out
        if (settings().liveScreen && c.world != null) { idleTicks = 0; return; }
        if (target != null && ++idleTicks > RELEASE_AFTER_TICKS) release();
    }

    // ---- GuiRendererMixin: redirects only our renderer, only during our pass ----
    //? if >=1.21.6
    public static Framebuffer targetFor(Object guiRenderer) { return rendering && guiRenderer == renderer ? target : null; }
    //? end

    /** Texture pixels per GUI unit for our renderer during our pass, else 0 (leave vanilla alone). See {@link #drawnScale}. */
    //? if >=1.21.6
    public static int scaleFor(Object guiRenderer) { return rendering && guiRenderer == renderer ? scale : 0; }
    //? end

    // ---- test and diagnostics access ----
    public static Framebuffer target() { return target; }
    public static PhoneDisplay.View shown() { return shown; }
    public static double frameMsEma() { return frameMsEma; }

    /** Frames, average GameRenderer.render CPU ms (without the refresh), refreshes, average refresh ms. */
    public static double[] stats() {
        return new double[]{statFrames, statFrames == 0 ? 0 : statRenderNanos / 1e6 / statFrames,
                statRefreshes, statRefreshes == 0 ? 0 : statRefreshNanos / 1e6 / statRefreshes};
    }

    public static void resetStats() { statFrames = statRenderNanos = statRefreshes = statRefreshNanos = 0; }

    /** The framebuffer's colour texture under {@link #TEXTURE}, so render layers can sample it. Owned by the framebuffer. */
    static final class LiveTexture extends AbstractTexture {
        LiveTexture(SimpleFramebuffer fb) {
            glTexture = fb.getColorAttachment();
            //? if >=1.21.6
            glTextureView = fb.getColorAttachmentView();
            //? end
            //? if >=1.21.11
            sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
            //? else
            //- setFilter(true, false);
            //? end
        }

        //? if >=1.21.6
        @Override public void close() { glTexture = null; glTextureView = null; } // the framebuffer frees them
        //? else
        //- @Override public void close() { glTexture = null; } // the framebuffer frees it
        //- @Override public void setFilter(net.minecraft.util.TriState blur, boolean mipmap) { } // render layers would switch it to hard pixels
        //? end
    }
}
