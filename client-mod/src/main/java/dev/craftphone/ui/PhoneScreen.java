package dev.craftphone.ui;

import dev.craftphone.render.LiveScreen;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;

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
    private final long openedAt = System.currentTimeMillis();
    private Rect phone, screen;

    public PhoneScreen() {
        super(Text.literal("CraftPhone"));
        display.reset();
    }

    @Override public boolean shouldPause() { return os.settings().pauseInSingleplayer; }

    @Override protected void init() {
        int[] heights = {250, 300, 350};
        int h = Math.min(height - 16, heights[Math.max(0, Math.min(2, os.settings().phoneSize))]);
        int w = Math.round(h * 0.52f);
        phone = new Rect((width - w) / 2, (height - h) / 2, w, h);
        screen = phone.inset(5);
    }

    @Override public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (LiveScreen.physical()) return; // the world and the raised phone stay fully visible
        ctx.fill(0, 0, width, height, 0x28000000); // barely dimmed: the game stays clearly visible around the phone
    }

    @Override public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        if (LiveScreen.physical()) return; // drawn on the 3D phone by the live screen
        Theme t = os.theme();
        float anim = os.settings().reducedMotion ? 1f : Math.min(1f, (System.currentTimeMillis() - openedAt) / 180f);
        int slide = Math.round((1f - easeOut(anim)) * (height - phone.y()));
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(0, slide);
        Gfx.shadow(ctx, phone, 20, 0x60);
        Gfx.round(ctx, phone, 20, t.body());
        Gfx.round(ctx, phone.inset(1), 19, Theme.mix(t.body(), 0xFF3A3F4A, 0.35f));
        Gfx.round(ctx, phone.inset(2), 18, t.body());
        display.render(ctx, screen, mouseX, mouseY - slide, PhoneDisplay.View.LIVE);
        Gfx.roundOff(ctx, screen, 14, t.body());
        dev.craftphone.record.RecordingRegions.phone2d(slide == 0 ? screen : null); // "phone window only" recordings crop this
        m.popMatrix();
    }

    private static float easeOut(float t) { return 1f - (1f - t) * (1f - t) * (1f - t); }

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
        return r == null || !LiveScreen.physical() ? r : LiveScreen.toWindow(r);
    }

    /** Mouse position in display coordinates, or null when it is not over the phone's screen. */
    private double[] toDisplay(double x, double y) {
        if (LiveScreen.physical()) return LiveScreen.toDisplay(x, y);
        return phone.contains(x, y) ? new double[]{x, y} : null;
    }

    // ---- input: forwarded to the one display ----
    @Override public boolean mouseClicked(Click click, boolean doubled) {
        double[] p = toDisplay(click.x(), click.y());
        if (p == null) return false;
        display.click(p[0], p[1], click.button(), doubled, this::close);
        LiveScreen.markDirty();
        return true;
    }

    @Override public boolean mouseDragged(Click click, double offsetX, double offsetY) {
        double[] p = toDisplay(click.x(), click.y());
        if (p == null || !display.drag(p[0], p[1])) return false;
        LiveScreen.markDirty();
        return true;
    }

    @Override public boolean mouseReleased(Click click) {
        double[] p = toDisplay(click.x(), click.y());
        display.release(p == null ? -1 : p[0], p == null ? -1 : p[1]); // always ends a press, even off the screen
        LiveScreen.markDirty();
        return super.mouseReleased(click);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double h, double v) {
        double[] p = toDisplay(mouseX, mouseY);
        if (p == null) p = new double[]{-1, -1};
        display.scroll(p[0], p[1], v);
        LiveScreen.markDirty();
        return true;
    }

    @Override public boolean keyPressed(KeyInput input) {
        boolean used = display.keyPressed(input, this::close);
        LiveScreen.markDirty();
        return used;
    }

    @Override public boolean charTyped(CharInput input) {
        boolean used = display.charTyped(input);
        LiveScreen.markDirty();
        return used;
    }

    @Override public void removed() { display.blur(); dev.craftphone.record.RecordingRegions.phone2d(null); }
}
