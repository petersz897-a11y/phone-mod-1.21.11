package dev.craftphone.ui;

import dev.craftphone.os.PhoneOS;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Immediate-mode drawing and hit-testing. Apps draw buttons during render; each one records its
 * rectangle and action, and the next click is tested against what was drawn last frame. This keeps
 * layout code in one place (render) instead of duplicated between render and click handlers.
 */
public final class Ui {
    public record Hit(Rect rect, Runnable action, Consumer<double[]> dragAction, Pointer pointer) {
        Hit(Rect rect, Runnable action, Consumer<double[]> dragAction) { this(rect, action, dragAction, null); }
    }

    /** Something that keeps the mouse from press to release (text selection, dragging icons). Coordinates are GUI pixels. */
    public interface Pointer {
        void press(double x, double y);
        default void drag(double x, double y) {}
        default void release(double x, double y) {}
    }

    /** Anything that takes keyboard focus: single-line {@link TextInput}s and multi-line {@link TextArea}s. */
    public interface Focusable {
        boolean keyPressed(net.minecraft.client.input.KeyInput input, java.util.function.Supplier<String> clipboardGet, Consumer<String> clipboardSet);
        boolean charTyped(net.minecraft.client.input.CharInput input);
    }

    private final List<Hit> hits = new ArrayList<>();
    private final List<Hit> pending = new ArrayList<>();
    private Rect clip;
    public DrawContext ctx;
    public Theme theme;
    public TextRenderer font;
    public int mouseX, mouseY;
    public long now;
    private Focusable focused;
    private Pointer captured;
    /** True while a right-click is being dispatched, so actions can offer context options. */
    public boolean rightClick;
    /** Modifiers of the click being dispatched. */
    public boolean shift, doubleClick;
    private final boolean publish;

    public Ui() { this(true); }

    private Rect whole; // the screen, which is already cut to its shape
    private boolean cut;

    /** @param publish whether this Ui's button positions are published for game tests ({@link #lastButton}) */
    public Ui(boolean publish) { this.publish = publish; }

    public void begin(DrawContext ctx, Theme theme, int mouseX, int mouseY, Rect clip) {
        this.ctx = ctx;
        this.theme = theme;
        this.font = PhoneFont.get();
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        this.clip = whole = clip;
        cut = false;
        long t = System.currentTimeMillis();
        blend = PhoneOS.get().settings().reducedMotion ? 1 : (float) (1 - Math.exp(-Math.min(100, t - now) / EASE_MS));
        this.now = t;
        moving = false;
        pending.clear();
        if (publish) {
            lastButtons = drawnButtons;
            drawnButtons = new java.util.HashMap<>();
        }
    }

    // Where each button label was drawn in the previous frame (GUI coordinates), for client game tests to click.
    private static java.util.Map<String, Rect> lastButtons = java.util.Map.of(), drawnButtons = new java.util.HashMap<>();

    public static Rect lastButton(String label) { return lastButtons.get(label); }

    /** Publishes a clickable area that is not a labelled button (e.g. an app icon) under a name, for game tests. */
    public void mark(String name, Rect r) { if (publish) drawnButtons.put(name, r); }

    /** Publishes this frame's hit regions for the next click. */
    public void end() {
        hits.clear();
        hits.addAll(pending);
    }

    /** Limits clicks and drawing to an area, so that a scrolled list doesn't run over the title above it. Apps end with their whole area. */
    public void setClip(Rect r) {
        if (cut) ctx.disableScissor();
        cut = r.w() > 0 && !r.equals(whole); // an empty area only takes no clicks
        if (cut) ctx.enableScissor(r.x(), r.y(), r.right(), r.bottom());
        clip = r;
    }

    public boolean hovered(Rect r) { return r.contains(mouseX, mouseY) && (clip == null || clip.contains(mouseX, mouseY)); }

    public void onClick(Rect r, Runnable action) {
        Rect visible = clip == null ? r : intersect(r, clip);
        if (visible != null) pending.add(new Hit(visible, action, null));
    }

    /** Mouse press inside r captures the pointer: drags and the release go to it even outside r. */
    public void onPointer(Rect r, Pointer p) {
        Rect visible = clip == null ? r : intersect(r, clip);
        if (visible != null) pending.add(new Hit(visible, null, null, p));
    }

    public boolean dragging() { return captured != null; }

    public void release(double x, double y) {
        Pointer p = captured;
        captured = null;
        if (p != null) p.release(x, y);
    }

    public void onDrag(Rect r, Consumer<double[]> action) {
        Rect visible = clip == null ? r : intersect(r, clip);
        if (visible != null) pending.add(new Hit(visible, null, action));
    }

    /** Runs the top-most action under the cursor. Returns true when something was hit. */
    public boolean click(double x, double y) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.rect.contains(x, y)) {
                if (h.pointer != null) { if (!rightClick) { captured = h.pointer; h.pointer.press(x, y); } else continue; }
                else if (h.action != null) h.action.run();
                else if (h.dragAction != null) h.dragAction.accept(new double[]{x, y});
                return true;
            }
        }
        return false;
    }

    public boolean drag(double x, double y) {
        if (captured != null) { captured.drag(x, y); return true; }
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.dragAction != null && h.rect.contains(x, y)) { h.dragAction.accept(new double[]{x, y}); return true; }
        }
        return false;
    }

    private static Rect intersect(Rect a, Rect b) {
        int x1 = Math.max(a.x(), b.x()), y1 = Math.max(a.y(), b.y());
        int x2 = Math.min(a.right(), b.right()), y2 = Math.min(a.bottom(), b.bottom());
        return x2 > x1 && y2 > y1 ? new Rect(x1, y1, x2 - x1, y2 - y1) : null;
    }

    // ---- motion ----
    private static final double EASE_MS = 55; // time constant: about 95% of the way after 165 ms
    private final Map<String, float[]> eased = new HashMap<>();
    private float blend = 1;
    private boolean moving;

    /** A value that glides to its target at the same speed at any frame rate (at once with reduced motion). */
    public float ease(String key, float target) {
        float[] v = eased.computeIfAbsent(key, k -> new float[]{target});
        v[0] = glide(v[0], target, 0.004f);
        return v[0];
    }

    /** One frame of the same movement for a value kept elsewhere; snaps when closer than eps. */
    public float glide(float value, float target, float eps) {
        float next = value + (target - value) * blend;
        if (Math.abs(target - next) < eps) return target;
        moving = true;
        return next;
    }

    /** Whether anything eased is still on its way (the live screen then refreshes every frame). */
    public boolean moving() { return moving; }

    // ---- focus ----
    public Focusable focused() { return focused; }
    public void focus(Focusable t) { focused = t; }

    // ---- primitives ----
    public void text(String s, int x, int y, int color) { ctx.drawText(font, s, x, y, color, false); }
    public void text(String s, int x, int y) { text(s, x, y, theme.text()); }
    public void muted(String s, int x, int y) { text(s, x, y, theme.muted()); }
    public void centered(String s, int cx, int y, int color) { text(s, cx - font.getWidth(s) / 2, y, color); }
    public void right(String s, int rx, int y, int color) { text(s, rx - font.getWidth(s), y, color); }
    /** Shortened with "..." when too wide; left alone when the dots would be no shorter (a small "x" button). */
    public String trim(String s, int w) { return trim(font, s, w); }

    static String trim(net.minecraft.client.font.TextRenderer font, String s, int w) { return font.getWidth(s) <= Math.max(w, font.getWidth("...")) ? s : font.trimToWidth(s, Math.max(0, w - font.getWidth("..."))) + "..."; }

    /** A label centred in a tab or button: a little smaller when it would not fit, and only then shortened. */
    public void fit(String s, Rect r, int color) { fit(s, r.cx(), r.cy() - 4, r.w() - 4, true, color); }

    /** The same for a text that starts at x and may be w wide. */
    public void fit(String s, int x, int y, int w, int color) { fit(s, x, y, w, false, color); }

    private void fit(String s, int x, int y, int w, boolean centre, int color) {
        float k = Math.max(0.65f, Math.min(1f, (float) w / Math.max(1, font.getWidth(s))));
        String shown = trim(s, (int) Math.ceil(w / k));
        scaled(shown, centre ? x - Math.round(font.getWidth(shown) * k / 2) : x, y + Math.round(4 * (1 - k)), k, color);
    }

    public void scaled(String s, int x, int y, float scale, int color) {
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(x, y);
        m.scale(scale, scale);
        ctx.drawText(scale > 1.1f ? PhoneFont.big() : font, s, 0, 0, color, false);
        m.popMatrix();
    }

    public void scaledCentered(String s, int cx, int y, float scale, int color) {
        scaled(s, cx - Math.round(font.getWidth(s) * scale / 2f), y, scale, color);
    }

    /** Draws word-wrapped text and returns the height used. */
    public int wrapped(String s, int x, int y, int width, int color) {
        List<OrderedText> lines = font.wrapLines(Text.literal(s), Math.max(10, width));
        for (int i = 0; i < lines.size(); i++) ctx.drawText(font, lines.get(i), x, y + i * 10, color, false);
        return lines.size() * 10;
    }

    /** The same with every line centred. */
    public int wrappedCentered(String s, int cx, int y, int width, int color) {
        List<OrderedText> lines = font.wrapLines(Text.literal(s), Math.max(10, width));
        for (int i = 0; i < lines.size(); i++) ctx.drawText(font, lines.get(i), cx - font.getWidth(lines.get(i)) / 2, y + i * 10, color, false);
        return lines.size() * 10;
    }

    public int wrappedHeight(String s, int width) { return font.wrapLines(Text.literal(s), Math.max(10, width)).size() * 10; }

    public void card(Rect r) { Gfx.round(ctx, r, 6, theme.card()); }

    // ---- widgets ----
    public boolean button(Rect r, String label, Runnable action) { return button(r, label, false, action); }

    public boolean button(Rect r, String label, boolean primary, Runnable action) {
        boolean hot = hovered(r);
        int bg = primary ? (hot ? Theme.mix(theme.accent(), 0xFFFFFFFF, 0.15f) : theme.accent()) : hot ? theme.surfaceHover() : theme.card();
        Gfx.round(ctx, r, Math.min(6, r.h() / 2), bg);
        int fg = primary ? contrastOn(theme.accent()) : theme.text();
        if (!Gfx.symbol(ctx, label, r.cx(), r.cy(), Math.min(10, r.h() - 2), fg)) fit(label, r, fg);
        if (action != null) { onClick(r, action); mark(label, r); }
        return hot;
    }

    /** A row of tabs in one text size, each as wide as its text needs; the marker glides to the chosen one. */
    public void tabs(String key, Rect r, String[] labels, int selected, java.util.function.IntConsumer choose) {
        int text = 0;
        for (String l : labels) text += font.getWidth(l);
        float k = Math.min(1f, (r.w() - 8f * labels.length) / text), spare = (r.w() - text * k) / labels.length, x = r.x();
        Gfx.round(ctx, r, r.h() / 2, theme.card());
        Rect[] places = new Rect[labels.length];
        for (int i = 0; i < labels.length; i++) {
            float next = x + font.getWidth(labels[i]) * k + spare;
            places[i] = new Rect(Math.round(x), r.y(), Math.round(next) - Math.round(x), r.h());
            x = next;
        }
        int left = Math.round(ease(key + ":x", places[selected].x() - r.x())) + r.x(), width = Math.round(ease(key + ":w", places[selected].w()));
        Gfx.round(ctx, left, r.y(), width, r.h(), r.h() / 2, theme.accent());
        for (int i = 0; i < labels.length; i++) {
            int tab = i;
            scaledCentered(labels[i], places[i].cx(), r.cy() - Math.round(4 * k), k, i == selected ? contrastOn(theme.accent()) : hovered(places[i]) ? theme.text() : theme.muted());
            mark("tab:" + labels[i], places[i]);
            onClick(places[i], () -> choose.accept(tab));
        }
    }

    /** A full-width list row with a title, optional subtitle and optional right-hand text. */
    public void row(Rect r, String title, String subtitle, String rightText, Runnable action) {
        boolean hot = action != null && hovered(r);
        Gfx.round(ctx, r, 5, hot ? theme.surfaceHover() : theme.card());
        int rw = rightText == null ? 0 : font.getWidth(rightText) + 8;
        if (subtitle == null) {
            fit(title, r.x() + 7, r.cy() - 4, r.w() - 12 - rw, theme.text());
        } else {
            fit(title, r.x() + 7, r.y() + 5, r.w() - 12 - rw, theme.text());
            fit(subtitle, r.x() + 7, r.y() + 16, r.w() - 12, theme.muted());
        }
        if (rightText != null) right(rightText, r.right() - 7, r.y() + 5, theme.muted());
        if (action != null) onClick(r, action);
    }

    public void toggle(Rect r, String label, boolean on, Runnable flip) {
        boolean hot = hovered(r);
        Gfx.round(ctx, r, 5, hot ? theme.surfaceHover() : theme.card());
        fit(label, r.x() + 7, r.cy() - 4, r.w() - 40, theme.text());
        int pw = 22, ph = 12, px = r.right() - pw - 7, py = r.cy() - ph / 2;
        float p = ease("toggle:" + label, on ? 1 : 0);
        Gfx.round(ctx, px, py, pw, ph, 6, Theme.mix(Theme.mix(theme.card(), theme.muted(), 0.4f), theme.accent(), p));
        var m = ctx.getMatrices();
        m.pushMatrix();
        m.translate(p * (pw - 12), 0);
        Gfx.circle(ctx, px + 6, py + 6, 5, 0xFFFFFFFF);
        m.popMatrix();
        mark(label, r);
        onClick(r, flip);
    }

    public void input(Rect r, TextInput in) {
        boolean focus = focused == in;
        Gfx.round(ctx, r, 5, focus ? Theme.mix(theme.card(), theme.accent(), 0.12f) : theme.card());
        if (focus) ctx.fill(r.x() + 4, r.bottom() - 1, r.right() - 4, r.bottom(), theme.accent());
        int pad = 6;
        String shown = in.display();
        if (in.multiline()) {
            if (shown.isEmpty()) muted(in.placeholder(), r.x() + pad, r.y() + pad);
            else {
                ctx.enableScissor(r.x(), r.y(), r.right(), r.bottom());
                List<OrderedText> lines = font.wrapLines(Text.literal(shown), r.w() - 2 * pad);
                int maxLines = Math.max(1, (r.h() - 2 * pad) / 10);
                int start = Math.max(0, lines.size() - maxLines);
                for (int i = start; i < lines.size(); i++) ctx.drawText(font, lines.get(i), r.x() + pad, r.y() + pad + (i - start) * 10, theme.text(), false);
                ctx.disableScissor();
            }
            if (focus && (now / 500) % 2 == 0) muted("_", r.right() - pad - 6, r.bottom() - 12);
        } else {
            int avail = r.w() - 2 * pad;
            int ty = r.cy() - 4;
            if (shown.isEmpty() && !focus) { fit(in.placeholder(), r.x() + pad, ty, avail, theme.muted()); }
            else {
                String before = shown.substring(0, Math.min(in.cursor(), shown.length()));
                // Scroll horizontally so the caret stays visible.
                int caretPx = font.getWidth(before);
                int shift = Math.max(0, caretPx - avail + 4);
                ctx.enableScissor(r.x() + pad, r.y(), r.right() - pad, r.bottom());
                text(shown, r.x() + pad - shift, ty, theme.text());
                if (focus && (now / 500) % 2 == 0) ctx.fill(r.x() + pad - shift + caretPx, ty - 1, r.x() + pad - shift + caretPx + 1, ty + 9, theme.accent());
                ctx.disableScissor();
                if (shown.isEmpty()) muted(trim(in.placeholder(), avail), r.x() + pad + 3, ty);
            }
        }
        mark("input:" + in.placeholder(), r);
        onClick(r, () -> focus(in));
    }

    /** Physical modifier state: also correct when an input event carries no modifier bits (synthetic events). */
    public static boolean ctrlDown() {
        return keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_CONTROL) || keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_CONTROL)
                || net.minecraft.util.Util.getOperatingSystem() == net.minecraft.util.Util.OperatingSystem.OSX
                && (keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SUPER) || keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SUPER));
    }

    public static boolean shiftDown() { return keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT) || keyDown(org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT); }

    private static boolean keyDown(int key) { return net.minecraft.client.util.InputUtil.isKeyPressed(MinecraftClient.getInstance().getWindow(), key); }

    public static int contrastOn(int bg) {
        int r = (bg >> 16) & 0xFF, g = (bg >> 8) & 0xFF, b = bg & 0xFF;
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160 ? 0xFF101014 : 0xFFFFFFFF;
    }
}
