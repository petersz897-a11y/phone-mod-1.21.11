package dev.craftphone.browser;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.craftphone.CraftPhoneClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Ui;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Draws the visible tab's page into a rectangle through the normal GUI path (so it also appears on the held 3D phone)
 * and turns mouse and keyboard input on that rectangle into page events. Takes the phone's keyboard focus when the
 * page is clicked, so typing into a web page counts as typing (push-to-talk stays quiet).
 */
public final class PageView implements Ui.Pointer, Ui.Focusable {
    private static final Identifier TEXTURE = Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/browser_page");
    private static PageTexture texture;
    private static int uploadedSeq = -1;
    private static final Motion MOTION = new Motion();

    private final BrowserEngine engine = BrowserEngine.get();
    private Rect rect = new Rect(0, 0, 1, 1);
    private Ui ui;
    private boolean fullScreen, focused;
    private int lastMoveX = -1, lastMoveY = -1, pressedButton = -1;

    public PageView(boolean fullScreen) { this.fullScreen = fullScreen; }

    public Rect rect() { return rect; }
    public boolean hasFocus() { return focused; }

    /** Draws the visible tab into r. Returns false when there is no frame to show yet (the caller draws a placeholder). */
    public boolean draw(DrawContext ctx, Ui ui, Rect r) {
        this.ui = ui;
        this.rect = r;
        WebTab t = engine.visible();
        if (t == null) return false;
        double scale = LiveScreen.pixelsPerUnit();
        int[] view = engine.viewSize(r.w(), r.h(), fullScreen, scale);
        engine.ensure(t, view[0], view[1], !fullScreen);
        if (ui != null) {
            ui.onPointer(r, this);
            if (focused && ui.focused() != this) { focused = false; engine.focus(t, false); }
            hover(ui.mouseX, ui.mouseY);
        }
        if (!t.live || !upload(t)) return false;
        int[] part = WebPolicy.shownPart(texture.w, texture.h, r.w(), r.h(), fullScreen, scale);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEXTURE, r.x(), r.y(), 0, 0, r.w(), r.h(),
                part[0], part[1], texture.w, texture.h);
        return true;
    }

    /** Copies a new picture into the GPU texture. True when the texture holds this tab's page. */
    private boolean upload(WebTab t) {
        PageFrame f = engine.frameSeq() == uploadedSeq ? null : engine.takeFrame();
        if (f != null) try (f) {
            uploadedSeq = f.seq();
            int w = f.w(), h = f.h();
            if (f.tab() == t.id && w > 0 && h > 0) {
                if (texture == null) { texture = new PageTexture(); MinecraftClient.getInstance().getTextureManager().registerTexture(TEXTURE, texture); }
                if (texture.w != w || texture.h != h) texture.resize(w, h);
                //? if >=1.21.9
                var pixels = f.pixels();
                //? else
                //- var pixels = f.pixels().asIntBuffer();
                //? end
                //? if >=1.21.6
                RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture.gpu(), pixels, NativeImage.Format.RGBA, 0, 0, 0, 0, w, h);
                //? else
                //- RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture.gpu(), pixels, NativeImage.Format.RGBA, 0, 0, 0, w, h);
                //? end
                texture.tab = t.id;
                if (MOTION.picture(System.currentTimeMillis())) PhoneOS.get().touch(); // watching counts as use: the phone must not lock during a video
                LiveScreen.markDirty();
            }
        }
        return texture != null && texture.tab == t.id;
    }

    /** Whether the visible tab's picture is there (else the phone says "Loading"). */
    public boolean drawn() { WebTab t = engine.visible(); return t != null && texture != null && texture.tab == t.id; }

    static void resetUpload() { uploadedSeq = -1; }

    /** Whether a newer frame than the one on screen is waiting (used to refresh the held phone's screen). */
    public static boolean frameWaiting() { return BrowserEngine.get().frameSeq() != uploadedSeq && BrowserEngine.get().onScreen(); }

    private int[] page(double x, double y) {
        WebTab t = engine.visible();
        return WebPolicy.toPage(x, y, rect.x(), rect.y(), rect.w(), rect.h(), Math.max(1, t.viewW), Math.max(1, t.viewH));
    }

    // ---- mouse ----
    public void press(double x, double y, int button, boolean doubled) {
        WebTab t = engine.visible();
        if (t == null) return;
        if (ui != null) ui.focus(this);
        if (!focused) { focused = true; engine.focus(t, true); }
        int[] p = page(x, y);
        pressedButton = button;
        engine.mouse(t, "press", p[0], p[1], button, doubled ? 2 : 1, mods(), 0);
    }

    @Override public void press(double x, double y) { press(x, y, 0, ui != null && ui.doubleClick); }

    @Override public void drag(double x, double y) {
        WebTab t = engine.visible();
        if (t == null || pressedButton < 0) return;
        int[] p = page(x, y);
        engine.mouse(t, "drag", p[0], p[1], pressedButton, 0, mods(), 0);
    }

    @Override public void release(double x, double y) {
        WebTab t = engine.visible();
        if (t == null || pressedButton < 0) return;
        int[] p = page(x, y);
        engine.mouse(t, "release", p[0], p[1], pressedButton, 1, mods(), 0);
        pressedButton = -1;
    }

    public void hover(double x, double y) {
        WebTab t = engine.visible();
        if (t == null || pressedButton >= 0 || !rect.contains(x, y)) return;
        int[] p = page(x, y);
        if (p[0] == lastMoveX && p[1] == lastMoveY) return;
        lastMoveX = p[0];
        lastMoveY = p[1];
        engine.mouse(t, "move", p[0], p[1], 0, 0, 0, 0);
    }

    /** Mouse wheel; amount is Minecraft's (positive = up). */
    public boolean scroll(double x, double y, double amount) {
        WebTab t = engine.visible();
        if (t == null || !rect.contains(x, y)) return false;
        int[] p = page(x, y);
        engine.mouse(t, "wheel", p[0], p[1], 0, 0, mods(), amount); // same sign convention as Chromium: positive = up
        return true;
    }

    // ---- keyboard ----
    @Override public boolean keyPressed(KeyInput input, Supplier<String> clipboardGet, Consumer<String> clipboardSet) {
        WebTab t = engine.visible();
        if (t != null && !(engine.ownClipboard() && clipboard(t, input))) engine.key(t, input.key(), input.scancode(), input.modifiers());
        return true; // everything goes to the page while it has focus
    }

    /** Copy, cut and paste: the invisible browser has a clipboard of its own, so the game hands texts over. */
    private boolean clipboard(WebTab t, KeyInput input) {
        if ((input.modifiers() & GLFW.GLFW_MOD_CONTROL) == 0 || (input.modifiers() & GLFW.GLFW_MOD_ALT) != 0) return false;
        var keyboard = MinecraftClient.getInstance().keyboard;
        if (input.key() == GLFW.GLFW_KEY_V) { engine.text(t, keyboard.getClipboard()); return true; }
        if (input.key() != GLFW.GLFW_KEY_C && input.key() != GLFW.GLFW_KEY_X) return false;
        engine.eval(t, "getSelection().toString()", r -> {
            var ok = com.google.gson.JsonParser.parseString(r).getAsJsonObject().get("ok");
            if (ok == null || ok.getAsString().isEmpty()) return;
            keyboard.setClipboard(ok.getAsString());
            if (input.key() == GLFW.GLFW_KEY_X) engine.key(t, GLFW.GLFW_KEY_DELETE, 0, 0);
        });
        return true;
    }

    @Override public boolean charTyped(CharInput input) {
        WebTab t = engine.visible();
        if (t != null) engine.chr(t, input.codepoint(), input.modifiers());
        return true;
    }

    public void blur() {
        WebTab t = engine.visible();
        if (focused && t != null) engine.focus(t, false);
        focused = false;
        if (ui != null && ui.focused() == this) ui.focus(null);
    }

    private static int mods() { return (Ui.shiftDown() ? 1 : 0) | (Ui.ctrlDown() ? 2 : 0); }

    /** The page bitmap on the GPU; one texture serves whichever tab is visible. */
    private static final class PageTexture extends AbstractTexture {
        int w, h, tab = -1;

        //? if >=1.21.11
        PageTexture() { sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR); }
        //? end

        void resize(int w, int h) {
            close();
            this.w = w;
            this.h = h;
            //? if >=1.21.6
            glTexture = RenderSystem.getDevice().createTexture("CraftPhone browser", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    TextureFormat.RGBA8, w, h, 1, 1);
            glTextureView = RenderSystem.getDevice().createTextureView(glTexture);
            //? else
            //- glTexture = RenderSystem.getDevice().createTexture("CraftPhone browser", TextureFormat.RGBA8, w, h, 1);
            //? end
            //? if <1.21.11
            //- setFilter(true, false);
            //? end
        }

        GpuTexture gpu() { return glTexture; }
        //? if <1.21.6
        //- @Override public void setFilter(net.minecraft.util.TriState blur, boolean mipmap) { } // render layers would switch it to hard pixels
        //? end
    }
}
