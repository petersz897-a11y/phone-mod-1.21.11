package dev.craftphone.ui;

import dev.craftphone.app.Scroll;
import dev.craftphone.hold.Spring;
import dev.craftphone.os.PhoneOS;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Immediate-mode drawing and hit-testing. Apps draw buttons during render; each one records its
 * rectangle and action, and the next click is tested against what was drawn last frame. This keeps
 * layout code in one place (render) instead of duplicated between render and click handlers.
 */
public final class Ui {
    /** @param key what gives way under the mouse while this is pressed (see {@link #press}), or null */
    public record Hit(Rect rect, Runnable action, Consumer<double[]> dragAction, Pointer pointer, String key) {}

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
        /** Whether letters are being written into it. Else the movement keys walk. */
        default boolean typing() { return true; }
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
    private boolean cut, shifted;
    /** While drawing something that is only passing by (the page behind, an app on its way out): nothing in it can be hovered or clicked. */
    boolean inert;
    /** The app whose page is being drawn; on its way back into its icon it is no longer the open one. */
    public String app;

    /** @param publish whether this Ui's button positions are published for game tests ({@link #lastButton}) */
    public Ui(boolean publish) { this.publish = publish; }

    public void begin(DrawContext ctx, Theme theme, int mouseX, int mouseY, Rect clip) {
        this.ctx = ctx;
        this.theme = theme;
        this.font = PhoneFont.get();
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        this.clip = whole = clip;
        cut = shifted = inert = false;
        long t = System.nanoTime();
        // What starts to move does so with a short step, however long ago the last picture was drawn.
        frameMs = PhoneOS.get().settings().reducedMotion ? 0 : Math.max(0.1, Math.min((t - lastFrame) / 1e6, moving ? LONGEST_STEP_MS : FIRST_STEP_MS));
        lastFrame = t;
        now = System.currentTimeMillis();
        moving = false;
        used.clear();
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
    public void mark(String name, Rect r) { if (publish && !inert) drawnButtons.put(name, r); }

    /** Publishes this frame's hit regions for the next click. */
    public void end() {
        hits.clear();
        hits.addAll(pending);
        eased.keySet().retainAll(used);
    }

    /** Limits clicks and drawing to an area, so that a scrolled list doesn't run over the title above it. Apps end with their whole area. */
    public void setClip(Rect r) {
        if (shifted) Gfx.pop(ctx);
        shifted = false;
        if (scrolled != null) scrollBar(clip, scrolled);
        scrolled = null;
        if (cut) ctx.disableScissor();
        cut = r.w() > 0 && !r.equals(whole); // an empty area only takes no clicks
        if (cut) Gfx.clip(ctx, r);
        clip = r;
    }

    /** Ends the clip while the place it was set for is still the one drawn to. */
    void endClip() { setClip(whole); }

    /** The same as {@link #setClip} for a scrolled list, whose rows are drawn at {@link Scroll#offset}: moves them by the rest, until the next clip. */
    public void scrollClip(Rect r, Scroll scroll) {
        setClip(r);
        scrolled = scroll;
        scrolling = scroll.glide();
        moving |= scrolling;
        shifted = scroll.rest() > 0;
        if (shifted) Gfx.push(ctx, 0, -scroll.rest(), 1);
    }

    private Scroll scrolled; // the list being drawn
    private boolean scrolling;

    /** Shows where in the list one is, while it moves. */
    private void scrollBar(Rect view, Scroll scroll) {
        float shown = ease("bar@" + view.x() + "," + view.y(), scrolling ? 1 : 0);
        float[] bar = scroll.bar();
        if (bar == null || shown < 0.05f) return;
        float room = view.h() - 4, h = Math.max(10, room * bar[1]), y = Math.min(room - h, room * bar[0]);
        Gfx.round(ctx, view.right() - 3.5f, view.y() + 2 + y, 2, h, 1, Theme.alpha(theme.muted(), Math.round(0xB0 * shown)));
    }

    // ---- pages of an app ----
    private static final float PAGE_SHIFT = 0.22f; // of the page's width
    private final Spring paged = new Spring(1 / EASE_MS, 1);
    private Rect pageArea; // null where pages do not slide
    private boolean pageMoved, deeper;
    private String pageApp, pageTitle;

    void beginPage(Rect area) { pageArea = area; pageMoved = false; }

    /**
     * An app draws the page with this title from here on. One that is opened from another comes in from the right, and going back
     * brings the other one in from the left. @param inner whether it has a way back
     */
    public void page(String title, boolean inner) {
        if (pageArea == null || pageMoved) return;
        String was = pageTitle;
        boolean same = java.util.Objects.equals(app, pageApp);
        String now = inner ? title : "";
        pageApp = app;
        pageTitle = now;
        if (!same) paged.snap(1);
        else if (!now.equals(was)) { paged.snap(0); deeper = inner; }
        float in = glide(paged, 1, 0.004);
        if (in >= 1) return;
        pageMoved = true;
        Gfx.push(ctx, (deeper ? 1 : -1) * (1 - in) * PAGE_SHIFT * pageArea.w(), 0, 1);
    }

    /** Ends the page; while it comes in, it grows out of the background. */
    void endPage() {
        if (pageMoved) {
            Gfx.pop(ctx);
            float in = (float) paged.now();
            ctx.fill(pageArea.x(), pageArea.y(), pageArea.right(), pageArea.bottom(), Theme.alpha(theme.surface(), Math.round(255 * Math.max(0, 1 - in * 1.25f))));
        }
        pageArea = null;
        pageMoved = false;
    }

    public boolean hovered(Rect r) { return !inert && r.contains(mouseX, mouseY) && (clip == null || clip.contains(mouseX, mouseY)); }

    public void onClick(Rect r, Runnable action) { onClick(r, key("", r), action); }

    /** @param key gives way while pressed, see {@link #press} */
    public void onClick(Rect r, String key, Runnable action) { hit(r, action, null, null, key); }

    private void hit(Rect r, Runnable action, Consumer<double[]> dragAction, Pointer pointer, String key) {
        Rect visible = clip == null ? r : intersect(r, clip);
        if (visible != null && !inert) pending.add(new Hit(visible, action, dragAction, pointer, key));
    }

    /** Mouse press inside r captures the pointer: drags and the release go to it even outside r. */
    public void onPointer(Rect r, Pointer p) { onPointer(r, null, p); }

    public void onPointer(Rect r, String key, Pointer p) { hit(r, null, null, p, key); }

    public boolean dragging() { return captured != null; }

    public void release(double x, double y) {
        Pointer p = captured;
        captured = null;
        held = false;
        if (p != null) p.release(x, y);
    }

    public void onDrag(Rect r, Consumer<double[]> action) { hit(r, null, action, null, null); }

    /** Runs the top-most action under the cursor. Returns true when something was hit. */
    public boolean click(double x, double y) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.rect.contains(x, y)) {
                if (h.pointer != null && rightClick) continue;
                pressed = h.key;
                pressedAt = System.currentTimeMillis();
                pressedX = x;
                pressedY = y;
                held = true;
                if (h.pointer != null) { captured = h.pointer; h.pointer.press(x, y); }
                else if (h.action != null) h.action.run();
                else if (h.dragAction != null) h.dragAction.accept(new double[]{x, y});
                return true;
            }
        }
        return false;
    }

    public boolean drag(double x, double y) {
        if (Math.hypot(x - pressedX, y - pressedY) > MOVED) pressed = null;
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
    static final double EASE_MS = 48; // 1 / stiffness: 95% of the way after 230 ms
    private static final double LONGEST_STEP_MS = 100, FIRST_STEP_MS = 17, MOVED = 4;
    private static final long PRESS_MS = 90; // a quick tap is seen as well
    private final Map<String, Spring> eased = new HashMap<>();
    private final Set<String> used = new HashSet<>(); // what is no longer drawn starts afresh the next time
    private double frameMs;
    private long lastFrame, pressedAt;
    private boolean moving, held;
    private String pressed;
    private double pressedX, pressedY;

    /** A value that glides to its target at the same speed at any frame rate (at once with reduced motion). */
    public float ease(String key, float target) { return ease(key, target, target); }

    /** @param from where it starts when it was not there in the last frame */
    public float ease(String key, float from, float target) {
        used.add(key);
        return glide(eased.computeIfAbsent(key, k -> new Spring(1 / EASE_MS, from)), target, 0.004);
    }

    /** One frame of the same movement for a value kept elsewhere, with a stiffness per millisecond; ends when closer than eps. */
    public float glide(Spring value, double target, double eps) {
        value.tick(target, frameMs);
        if (value.settled(eps)) value.snap(target);
        else moving = true;
        return (float) value.now();
    }

    /** Something moves by the clock: the next frame is needed at once. */
    void stir() { moving = true; }

    /** 0 to 1 as the mouse comes over it. */
    public float hover(String key, Rect r) { return ease(key + "~hover", hovered(r) ? 1 : 0); }

    /** 0 to 1 while it is pressed; the key is the one given to {@link #onClick(Rect, String, Runnable)}. */
    public float press(String key) {
        boolean down = !inert && key.equals(pressed) && (held || System.currentTimeMillis() - pressedAt < PRESS_MS);
        if (down) moving = true; // or a quick tap would stay down
        return ease(key + "~press", down ? 1 : 0);
    }

    /** The colour of something clickable that is drawn by hand: it lights up under the mouse and when it is pressed. */
    public int lit(Rect r, int color, int over) { return Theme.mix(Theme.mix(color, over, hover(key("", r), r)), 0xFFFFFFFF, 0.12f * press(key("", r))); }

    public int lit(Rect r) { return lit(r, theme.card(), theme.surfaceHover()); }

    /** What is drawn from here to {@link Gfx#pop} gives way when it is pressed. */
    public void sink(Rect r) { Gfx.push(ctx, r, 1 - 0.1f * press(key("", r))); }

    private static String key(String label, Rect r) { return label + "@" + r.x() + "," + r.y(); }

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
        Gfx.push(ctx, x, y, scale);
        ctx.drawText(scale > 1.1f ? PhoneFont.big() : font, s, 0, 0, color, false);
        Gfx.pop(ctx);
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

    public void card(Rect r) { Gfx.round(ctx, r, 8, theme.card()); }

    // ---- widgets ----
    private static final int ROUND = 8;

    public boolean button(Rect r, String label, Runnable action) { return button(r, label, false, action); }

    public boolean button(Rect r, String label, boolean primary, Runnable action) {
        String key = key(label, r);
        float hot = hover(key, r);
        int bg = primary ? Theme.mix(theme.accent(), 0xFFFFFFFF, 0.15f * hot) : Theme.mix(theme.card(), theme.surfaceHover(), hot);
        Gfx.push(ctx, r, 1 - 0.07f * press(key));
        if (primary) Gfx.raised(ctx, r, Math.min(ROUND, r.h() / 2), bg);
        else Gfx.round(ctx, r, Math.min(ROUND, r.h() / 2), bg);
        int fg = primary ? contrastOn(theme.accent()) : theme.text();
        if (!Gfx.symbol(ctx, label, r.cx(), r.cy(), Math.min(10, r.h() - 2), fg)) fit(label, r, fg);
        Gfx.pop(ctx);
        if (action != null) { onClick(r, key, action); mark(label, r); }
        return hovered(r);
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
        Gfx.round(ctx, ease(key + ":x", places[selected].x() - r.x()) + r.x(), r.y(), ease(key + ":w", places[selected].w()), r.h(), r.h() / 2f, theme.accent());
        for (int i = 0; i < labels.length; i++) {
            int tab = i;
            scaledCentered(labels[i], places[i].cx(), r.cy() - Math.round(4 * k), k, i == selected ? contrastOn(theme.accent()) : hovered(places[i]) ? theme.text() : theme.muted());
            mark("tab:" + labels[i], places[i]);
            onClick(places[i], () -> choose.accept(tab));
        }
    }

    /** A full-width list row with a title, optional subtitle and optional right-hand text. */
    public void row(Rect r, String title, String subtitle, String rightText, Runnable action) {
        String key = key(title, r);
        Gfx.push(ctx, r, action == null ? 1 : 1 - 0.03f * press(key));
        Gfx.round(ctx, r, ROUND, action == null ? theme.card() : Theme.mix(theme.card(), theme.surfaceHover(), hover(key, r)));
        int rw = rightText == null ? 0 : font.getWidth(rightText) + 8;
        if (subtitle == null) {
            fit(title, r.x() + 7, r.cy() - 4, r.w() - 12 - rw, theme.text());
        } else {
            fit(title, r.x() + 7, r.y() + 5, r.w() - 12 - rw, theme.text());
            fit(subtitle, r.x() + 7, r.y() + 16, r.w() - 12, theme.muted());
        }
        if (rightText != null) right(rightText, r.right() - 7, r.y() + 5, theme.muted());
        Gfx.pop(ctx);
        if (action != null) onClick(r, key, action);
    }

    public void toggle(Rect r, String label, boolean on, Runnable flip) {
        String key = key(label, r);
        Gfx.push(ctx, r, 1 - 0.03f * press(key));
        Gfx.round(ctx, r, ROUND, Theme.mix(theme.card(), theme.surfaceHover(), hover(key, r)));
        fit(label, r.x() + 7, r.cy() - 4, r.w() - 40, theme.text());
        int pw = 22, ph = 12, px = r.right() - pw - 7, py = r.cy() - ph / 2;
        float p = ease("toggle:" + label, on ? 1 : 0);
        Gfx.round(ctx, px, py, pw, ph, 6, Theme.mix(Theme.mix(theme.card(), theme.muted(), 0.4f), theme.accent(), p));
        Gfx.push(ctx, p * (pw - 12), 0, 1);
        Gfx.circle(ctx, px + 6, py + 6, 5, 0xFFFFFFFF);
        Gfx.pop(ctx);
        Gfx.pop(ctx);
        mark(label, r);
        onClick(r, key, flip);
    }

    public void input(Rect r, TextInput in) {
        boolean focus = focused == in;
        Gfx.round(ctx, r, Math.min(ROUND, r.h() / 2), focus ? Theme.mix(theme.card(), theme.accent(), 0.12f) : theme.card());
        if (focus) ctx.fill(r.x() + 7, r.bottom() - 1, r.right() - 7, r.bottom(), theme.accent());
        int pad = 6;
        String shown = in.display();
        if (in.multiline()) {
            if (shown.isEmpty()) muted(in.placeholder(), r.x() + pad, r.y() + pad);
            else {
                Gfx.clip(ctx, r);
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
                Gfx.clip(ctx, r.inset(pad, 0));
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
