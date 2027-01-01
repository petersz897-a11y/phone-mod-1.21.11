package dev.craftphone.ui;

import dev.craftphone.hold.Spring;
import dev.craftphone.hold.Walking;
import dev.craftphone.render.LiveScreen;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * The open phone. Two ways to show the same {@link PhoneDisplay}:
 * <ul>
 *   <li>physical: the 3D phone is raised in front of the camera and shows the display through the live screen
 *       texture; this screen draws nothing and maps the mouse onto the projected 3D screen;</li>
 *   <li>2D: a flat phone frame drawn here (live screen off, third person, F1, spectator, title screen).</li>
 * </ul>
 */
public final class PhoneScreen extends Screen {
    private final PhoneOS os = PhoneOS.get();
    private final PhoneDisplay display = PhoneDisplay.live();
    /** Slide of the flat phone, and how long to wait for the 3D phone to come into view before showing the flat one. */
    private static final float SLIDE_IN_MS = 420, SLIDE_OUT_MS = 260, WAIT_FOR_3D_MS = 250;
    private final long openedAt = System.nanoTime();
    private long slideStart, closingAt; // 0 = not yet
    private float shown, closingFrom;   // how far the flat phone has slid in, 0..1
    private Rect upright, wide; // the flat phone's places: as it is held, and on its side for a video
    private Rect phone, screen;
    private float movedX, movedY, size = 1; // how the flat phone is drawn elsewhere, down in the corner while the player moves
    private static final double TURN_MS = 75;
    private static final int EDGE = 8, HOTBAR = 52;
    private static final float CORNER_WIDTH = 0.4f; // of the window, on its side
    private final Spring turn = new Spring(1 / TURN_MS);
    private long drawnAt = System.nanoTime();
    private boolean looking; // the mouse went down beside the phone: dragging turns the camera
    private boolean free;    // the mouse turns the camera without a button, and there is no pointer
    private double seenX, seenY, pointerX, pointerY; // where the mouse was last, in GUI units; where the pointer comes back, in window units

    public PhoneScreen() {
        super(Text.literal("PhoneOS"));
        display.reset();
    }

    @Override public boolean shouldPause() { return os.settings().pauseInSingleplayer; }

    @Override protected void init() {
        super.init();
        int[] heights = {250, 300, 350};
        int h = Math.min(height - 16, heights[Math.max(0, Math.min(2, os.settings().phoneSize))]);
        int w = Math.round(h * 0.52f);
        phone = upright = new Rect((width - w) / 2, (height - h) / 2, w, h);
        int length = Math.min(width - 16, Math.min(Math.round(width * 0.86f), Math.round((height - 16) / 0.52f))), across = Math.round(length * 0.52f);
        wide = new Rect((width - length) / 2, (height - across) / 2, length, across);
        screen = phone.inset(5);
    }

    @Override public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (!flat()) return; // the world and the raised phone stay fully visible
        ctx.fill(0, 0, width, height, Math.round(0x28 * shown) << 24); // barely dimmed: the game stays clearly visible around the phone
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (!flat()) return; // drawn on the 3D phone by the live screen
        Theme t = os.theme();
        long now = System.nanoTime();
        if (slideStart == 0) slideStart = now;
        shown = closingAt != 0 ? closingFrom * (1 - easeIn(progress(now - closingAt, SLIDE_OUT_MS)))
                : os.settings().reducedMotion ? 1 : easeOut(progress(now - slideStart, SLIDE_IN_MS));
        turn.tick(display.sideways() ? 1 : 0, os.settings().reducedMotion ? 0 : Math.min(50, (now - drawnAt) / 1e6));
        if (turn.settled(0.002)) turn.snap(display.sideways() ? 1 : 0);
        drawnAt = now;
        float t1 = (float) turn.now();
        phone = new Rect(between(t1, upright.x(), wide.x()), between(t1, upright.y(), wide.y()), between(t1, upright.w(), wide.w()), between(t1, upright.h(), wide.h()));
        float aside = dev.craftphone.hold.HeldPhoneController.get().hold().aside();
        size = 1 + aside * t1 * (Math.min(1, CORNER_WIDTH * width / wide.w()) - 1);
        movedX = phone.x() + aside * (width - EDGE - phone.w() * size - phone.x()) - phone.x() * size;
        movedY = phone.y() + aside * (height - EDGE - t1 * (HOTBAR - EDGE) - phone.h() * size - phone.y()) - phone.y() * size;
        screen = phone.inset(5);
        movedY += (1 - shown) * (height - phone.y()); // not rounded: whole GUI pixels would make it judder
        //? if >=1.21.5 <1.21.6
        //- ctx.draw();
        //- dev.craftphone.compat.DrawTarget.withoutDepth = true;
        //? end
        Gfx.push(ctx, movedX, movedY, size);
        Gfx.shadow(ctx, phone, 20, 0x60);
        Gfx.round(ctx, phone, 20, t.body());
        Gfx.round(ctx, phone.inset(1), 19, Theme.mix(t.body(), 0xFF3A3F4A, 0.35f));
        Gfx.round(ctx, phone.inset(2), 18, t.body());
        if (t1 == 0 || t1 == 1) display.render(ctx, screen, free ? -1 : (int) Math.floor((mouseX - movedX) / size), free ? -1 : (int) Math.floor((mouseY - movedY) / size), PhoneDisplay.View.LIVE);
        else Gfx.round(ctx, screen, 14, 0xFF000000); // dark while it changes its shape
        Gfx.roundOff(ctx, screen, 14, t.body());
        dev.craftphone.record.RecordingRegions.phone2d(shown == 1 ? placed(screen) : null); // "phone window only" recordings crop this
        Gfx.pop(ctx);
        //? if >=1.21.5 <1.21.6
        //- ctx.draw();
        //- dev.craftphone.compat.DrawTarget.withoutDepth = false;
        //? end
    }

    /** Drawn here instead of on the 3D phone. A 3D phone still on its way up doesn't count: nothing flat flashes up first. */
    private boolean flat() {
        if (LiveScreen.physical()) return false;
        return closingAt != 0 || !LiveScreen.possible() || System.nanoTime() - openedAt > WAIT_FOR_3D_MS * 1e6;
    }

    @Override public void tick() {
        if (free && (display.typing() || os.calls().state() == dev.craftphone.voice.CallManager.State.INCOMING)) lookAround(false); // now the pointer is needed
        if (closingAt != 0 && System.nanoTime() - closingAt > SLIDE_OUT_MS * 1e6) super.close();
    }

    /** The flat phone slides out first; the 3D phone has its own way back into the hand. */
    @Override public void close() {
        if (!flat() || os.settings().reducedMotion || shown == 0) { super.close(); return; }
        if (closingAt == 0) { closingAt = System.nanoTime(); closingFrom = shown; }
    }

    /** Where something on the flat phone is in the window. */
    private Rect placed(Rect r) {
        return new Rect(Math.round(r.x() * size + movedX), Math.round(r.y() * size + movedY), Math.round(r.w() * size), Math.round(r.h() * size));
    }

    private static int between(float p, int from, int to) { return Math.round(from + (to - from) * p); }
    private static float progress(long nanos, float ms) { return Math.min(1, nanos / 1e6f / ms); }
    private static float easeIn(float t) { return t * t; }
    private static float easeOut(float t) { return 1f - (1f - t) * (1f - t) * (1f - t) * (1f - t); }

    public static String ago(long time) {
        long s = (System.currentTimeMillis() - time) / 1000;
        if (s < 60) return "now";
        if (s < 3600) return (s / 60) + "m";
        if (s < 86400) return (s / 3600) + "h";
        return (s / 86400) + "d";
    }

    /** Where a button (or {@link Ui#mark marked} area) of the live display was drawn, in window GUI coordinates; for game tests. */
    public static Rect buttonOnScreen(String label) {
        Rect r = Ui.lastButton(label);
        if (r == null) return null;
        if (LiveScreen.physical()) return LiveScreen.toWindow(onDisplay(r));
        return net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof PhoneScreen s ? s.placed(r) : r;
    }

    /** Where something an app drew is on the display of the 3D phone, which may lie on its side. */
    public static Rect onDisplay(Rect r) { return PhoneDisplay.live().placed(r); }

    /** Mouse position in display coordinates, or null when it is not over the phone's screen. */
    private double[] toDisplay(double x, double y) {
        if (LiveScreen.physical()) return LiveScreen.toDisplay(x, y);
        if (closingAt != 0) return null;
        double px = (x - movedX) / size, py = (y - movedY) / size;
        return phone.contains(px, py) ? new double[]{px, py} : null;
    }

    /** The mouse turns the player's view instead of moving a pointer over the phone. */
    public boolean lookingAround() { return free; }

    /** Label of the button that does the same as a right click: from now on the mouse turns the player's view. */
    public static final String TURN = "\u25CE";

    public static void turnView() {
        if (net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof PhoneScreen s) s.lookAround(true);
    }

    /** Switches between the two. The pointer comes back where it was. */
    public void lookAround(boolean on) {
        if (on == free || on && client.player == null) return;
        free = on;
        if (on) {
            display.blur(); // what is being written ends here
            pointerX = client.mouse.getX();
            pointerY = client.mouse.getY();
            seenX = pointerX * width / client.getWindow().getWidth();
            seenY = pointerY * height / client.getWindow().getHeight();
            display.hint("Right-click: pointer");
        } else {
            var mouse = (dev.craftphone.mixin.MouseAccessor) client.mouse;
            mouse.craftphone$setX(pointerX);
            mouse.craftphone$setY(pointerY);
            display.hint(null);
        }
        int cursor = on ? InputUtil.GLFW_CURSOR_DISABLED : InputUtil.GLFW_CURSOR_NORMAL;
        //? if >=1.21.9
        InputUtil.setCursorParameters(client.getWindow(), cursor, pointerX, pointerY);
        //? else
        //- InputUtil.setCursorParameters(client.getWindow().getHandle(), cursor, pointerX, pointerY);
        //? end
        LiveScreen.markDirty();
    }

    // ---- input: forwarded to the one display ----
    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (free) {
            if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !display.clickedLookingAround()) lookAround(false);
            LiveScreen.markDirty();
            return true;
        }
        double[] p = toDisplay(click.x(), click.y());
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && (p == null || display.looksAround())) { lookAround(true); return true; }
        looking = p == null;
        if (looking) return false;
        display.click(p[0], p[1], click.button(), doubled, this::close);
        LiveScreen.markDirty();
        return true;
    }

    /** What the mouse passes over lights up: the picture on the phone is needed at once. */
    @Override public void mouseMoved(double x, double y) {
        if (free) {
            Walking.look(x - seenX, y - seenY);
            seenX = x;
            seenY = y;
            os.touch();
        } else if (toDisplay(x, y) != null) LiveScreen.markDirty();
    }

    @Override public boolean mouseDragged(Click click, double offsetX, double offsetY) {
        if (free) return true;
        if (looking) { Walking.look(offsetX, offsetY); return true; }
        double[] p = toDisplay(click.x(), click.y());
        if (p == null || !display.drag(p[0], p[1])) return false;
        LiveScreen.markDirty();
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        looking = false;
        double[] p = free ? null : toDisplay(click.x(), click.y());
        display.release(p == null ? -1 : p[0], p == null ? -1 : p[1]); // always ends a press, even off the screen
        LiveScreen.markDirty();
        return super.mouseReleased(click);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double h, double v) {
        double[] p = free ? middle() : toDisplay(mouseX, mouseY);
        if (p == null) p = new double[]{-1, -1};
        display.scroll(p[0], p[1], v);
        LiveScreen.markDirty();
        return true;
    }

    /** Without a pointer the mouse wheel is for whatever fills the screen. */
    private double[] middle() { return LiveScreen.physical() ? new double[]{LiveScreen.W / 2.0, LiveScreen.H / 2.0} : new double[]{screen.cx(), screen.cy()}; }

    @Override public boolean keyPressed(KeyInput input) {
        if (closingAt != 0) return true;
        if (free && input.key() == GLFW.GLFW_KEY_ESCAPE && !display.sideways()) { lookAround(false); return true; }
        Walking.keyPressed(input);
        boolean used = display.keyPressed(input, this::close);
        LiveScreen.markDirty();
        return used;
    }

    @Override public boolean charTyped(CharInput input) {
        boolean used = display.charTyped(input);
        LiveScreen.markDirty();
        return used;
    }

    //? if >=26.3
    //- @Override public void added() { super.added(); net.minecraft.client.Minecraft.getInstance().onTextInputFocusChange(this, true); } // else no letters arrive
    //? end
    @Override public void removed() {
        super.removed();
        lookAround(false);
        display.leaveSideways();
        display.blur();
        dev.craftphone.record.RecordingRegions.phone2d(null);
        //? if >=26.3
        //- net.minecraft.client.Minecraft.getInstance().onTextInputFocusChange(this, false);
        //? end
    }
}
