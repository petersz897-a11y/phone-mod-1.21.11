package dev.craftphone.browser;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.craftphone.CraftPhoneClient;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.ui.PhoneDisplay;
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
 * page is clicked; it counts as typing (nobody walks, push-to-talk stays quiet) only while a text field of the page has it.
 */
public final class PageView implements Ui.Pointer, Ui.Focusable {
    private static final Identifier[] IDS = {Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/browser_page"), Identifier.of(CraftPhoneClient.MOD_ID, "dynamic/browser_page_2")};
    private static final PageTexture[] TEXTURES = new PageTexture[2]; // one is shown while the next picture is copied into the other
    private static PageFrame incoming;
    private static int front, rows, uploadedSeq = -1; // rows of the incoming picture already copied
    private static long takenAt;
    private static final Motion MOTION = new Motion();

    private final BrowserEngine engine = BrowserEngine.get();
    private Rect rect = new Rect(0, 0, 1, 1);
    private Ui ui;
    private boolean focused, typing, asked;
    private long askedAt;
    private static boolean told; // that a right click lets the player look around
    private int lastMoveX = -1, lastMoveY = -1, pressedButton = -1;

    public Rect rect() { return rect; }
    public boolean hasFocus() { return focused; }

    /**
     * Draws the visible tab into r. Returns false when there is no frame to show yet (the caller draws a placeholder).
     * @param sideways fills the screen of a phone on its side
     */
    public boolean draw(DrawContext ctx, Ui ui, Rect r, boolean sideways) {
        this.ui = ui;
        this.rect = r;
        WebTab t = engine.visible();
        if (t == null) return false;
        double scale = sideways ? LiveScreen.sidewaysPixelsPerUnit() : LiveScreen.pixelsPerUnit();
        int[] view = engine.viewSize(r.w(), r.h(), sideways, scale);
        engine.ensure(t, view[0], view[1], true);
        ui.onPointer(r, this);
        if (focused && ui.focused() != this) { focused = false; engine.focus(t, false); }
        if (focused) watchTyping(t); else typing = false;
        hover(ui.mouseX, ui.mouseY);
        PageTexture texture = shown(t);
        if (!t.live || texture == null || texture.w > texture.h != r.w() > r.h()) return false; // or still the picture from before the phone was turned
        int[] part = WebPolicy.shownPart(texture.w, texture.h, r.w(), r.h(), sideways, scale);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, IDS[front], r.x(), r.y(), 0, 0, r.w(), r.h(),
                part[0], part[1], texture.w, texture.h);
        return true;
    }

    /**
     * Takes the next picture from the browser and copies it to the graphics card. Called once a frame. A picture of a big page
     * takes the card's driver milliseconds, which would show as a jerk in a fast game: it is spread over a few frames, into
     * a second texture, and shown when it is complete. The browser waits meanwhile, so it makes no more pictures than are seen.
     */
    public static void receive() {
        BrowserEngine engine = BrowserEngine.get();
        long now = System.nanoTime();
        double frameMs = LiveScreen.frameMsEma();
        if (incoming == null) {
            if (engine.frameSeq() == uploadedSeq || !engine.onScreen() || now - takenAt < WebPolicy.pictureGapNanos(frameMs)) return;
            incoming = engine.takeFrame();
            if (incoming == null) return;
            uploadedSeq = incoming.seq();
            takenAt = now;
            rows = 0;
            if (incoming.w() <= 0 || incoming.h() <= 0) { drop(); return; }
        }
        PageFrame f = incoming;
        PageTexture to = TEXTURES[1 - front];
        if (to == null) { to = TEXTURES[1 - front] = new PageTexture(); MinecraftClient.getInstance().getTextureManager().registerTexture(IDS[1 - front], to); }
        if (to.w != f.w() || to.h != f.h()) to.resize(f.w(), f.h());
        int parts = engine.usesPcBrowser() ? WebPolicy.pictureParts(f.w() * f.h(), frameMs) : 1; // the other browser's memory changes under our hands
        int n = Math.min(f.h() - rows, (f.h() + parts - 1) / parts), stride = f.w() * 4;
        //? if >=1.21.9
        var pixels = f.pixels().slice(rows * stride, n * stride);
        //? else
        //- var pixels = f.pixels().slice(rows * stride, n * stride).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
        //? end
        //? if >=1.21.6
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(to.gpu(), pixels, NativeImage.Format.RGBA, 0, 0, 0, rows, f.w(), n);
        //? else
        //- RenderSystem.getDevice().createCommandEncoder().writeToTexture(to.gpu(), pixels, NativeImage.Format.RGBA, 0, 0, rows, f.w(), n);
        //? end
        rows += n;
        if (rows < f.h()) return;
        to.tab = f.tab();
        front = 1 - front;
        drop();
        if (MOTION.picture(System.currentTimeMillis())) {
            PhoneOS.get().touch(); // watching counts as use: the phone must not lock during a video
            if (!told && MinecraftClient.getInstance().player != null) { told = true; PhoneDisplay.live().hint("Right-click: look around"); }
        }
        LiveScreen.pictureArrived();
    }

    private static void drop() { if (incoming != null) incoming.close(); incoming = null; }

    private static PageTexture shown(WebTab t) { PageTexture p = TEXTURES[front]; return t != null && p != null && p.tab == t.id ? p : null; }

    /** Whether there is a picture of the visible tab, also when it is still the one from before the phone was turned. */
    public boolean drawn() { return shown(engine.visible()) != null; }

    static void resetUpload() { uploadedSeq = -1; drop(); }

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
        asked = false;
        askedAt = 0; // it may be a text field: see at once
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
    private static final long ASK_MS = 200, NO_ANSWER_MS = 2000;
    /** Whether a text field has the keyboard, also one inside a component or frame. A frame of another site can't be looked into: it may have one. */
    private static final String TEXT_FIELD = "(()=>{let e=document.activeElement;for(;;){let n=e&&e.shadowRoot&&e.shadowRoot.activeElement;try{n=n||e&&e.contentDocument&&e.contentDocument.activeElement}catch(x){}if(!n)break;e=n}"
            + "return !!e&&(e.isContentEditable||/^(TEXTAREA|IFRAME)$/.test(e.tagName)||e.tagName=='INPUT'&&!/^(button|checkbox|radio|range|submit|reset|color|file|image)$/.test(e.type))})()";

    /** Pages move the keyboard to a text field and away by themselves, so the page is asked again and again while it has the keys. */
    private void watchTyping(WebTab t) {
        long now = System.currentTimeMillis();
        if (now - askedAt < (asked ? NO_ANSWER_MS : ASK_MS)) return;
        asked = true;
        askedAt = now;
        engine.eval(t, TEXT_FIELD, r -> { asked = false; typing = r.replace(" ", "").contains("\"ok\":true"); });
    }

    @Override public boolean typing() { return typing; }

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

    /** The page bitmap on the GPU; whichever tab is visible. */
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
            glTexture = RenderSystem.getDevice().createTexture("PhoneOS browser", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    TextureFormat.RGBA8, w, h, 1, 1);
            glTextureView = RenderSystem.getDevice().createTextureView(glTexture);
            //? else
            //- glTexture = RenderSystem.getDevice().createTexture("PhoneOS browser", TextureFormat.RGBA8, w, h, 1);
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
