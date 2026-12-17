package dev.craftphone.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Multi-line text editor widget over {@link TextEditor}: draws visible lines only, selection highlight, a blinking caret,
 * a scrollbar; mouse placement, drag and double-click selection; the full keyboard set (see {@link #keyPressed}).
 */
public final class TextArea implements Ui.Focusable {
    private static final int PAD = 5, LINE_H = 10, BAR_W = 3;

    private final TextEditor editor;
    private final TextEditor.Measure measure = s -> MinecraftClient.getInstance().textRenderer.getWidth(s);
    private String placeholder = "";
    private Runnable onSave;
    private int scrollLine;
    private int lastCaret = -1, lastVersion = -1;
    private long caretMovedAt;
    private Rect area = new Rect(0, 0, 0, 0);
    private int visibleLines = 1;

    public TextArea(int maxLength) { editor = new TextEditor(maxLength); }

    public TextArea placeholder(String p) { placeholder = p; return this; }
    public TextArea onChange(Runnable r) { editor.onChange(r); return this; }
    /** Ctrl+S. */
    public TextArea onSave(Runnable r) { onSave = r; return this; }

    public TextEditor editor() { return editor; }
    public String get() { return editor.text(); }
    public void set(String s) { editor.set(s); scrollLine = 0; lastCaret = -1; }
    public boolean isEmpty() { return editor.length() == 0; }
    public int scrollLine() { return scrollLine; }
    /** Where the last frame drew the editor (GUI pixels), for tests. */
    public Rect area() { return area; }

    /** Screen position of the caret's line and x (GUI pixels), for tests and IME-like placement. */
    public int[] caretPoint() {
        int line = editor.lineOf(editor.caret());
        return new int[]{area.x() + PAD + editor.xOf(editor.caret()), area.y() + PAD + (line - scrollLine) * LINE_H};
    }

    /** Text offset under a GUI point (clamped into the editor). */
    public int offsetAt(double x, double y) {
        int line = scrollLine + (int) Math.floor((y - area.y() - PAD) / LINE_H);
        line = Math.max(0, Math.min(editor.lines().size() - 1, line));
        return editor.offsetAt(line, (int) Math.round(x - area.x() - PAD));
    }

    public void scroll(double amount) {
        scrollLine = clampScroll(scrollLine - (int) Math.signum(amount) * 3);
    }

    private int clampScroll(int s) { return Math.max(0, Math.min(s, Math.max(0, editor.lines().size() - visibleLines))); }

    private void ensureCaretVisible() {
        int line = editor.lineOf(editor.caret());
        if (line < scrollLine) scrollLine = line;
        else if (line >= scrollLine + visibleLines) scrollLine = line - visibleLines + 1;
        scrollLine = clampScroll(scrollLine);
    }

    public void render(Ui ui, Rect r) {
        area = r;
        boolean focus = ui.focused() == this;
        Theme t = ui.theme;
        Gfx.round(ui.ctx, r, 5, focus ? Theme.mix(t.card(), t.accent(), 0.08f) : t.card());
        int textW = r.w() - 2 * PAD - BAR_W - 2;
        editor.layout(textW, measure);
        visibleLines = Math.max(1, (r.h() - 2 * PAD) / LINE_H);
        if (editor.caret() != lastCaret || editor.version() != lastVersion) { // caret moved or text changed: follow it
            lastCaret = editor.caret();
            lastVersion = editor.version();
            caretMovedAt = ui.now;
            ensureCaretVisible();
        }
        scrollLine = clampScroll(scrollLine);
        List<TextEditor.Line> lines = editor.lines();
        String text = editor.text();
        int x0 = r.x() + PAD, y0 = r.y() + PAD;
        ui.ctx.enableScissor(r.x() + 1, r.y() + 1, r.right() - 1, r.bottom() - 1);
        if (text.isEmpty() && !placeholder.isEmpty()) ui.muted(placeholder, x0 + 1, y0);
        int selS = editor.selectionStart(), selE = editor.selectionEnd();
        int selColor = Theme.alpha(t.accent(), focus ? 0x70 : 0x38);
        for (int i = scrollLine; i < Math.min(lines.size(), scrollLine + visibleLines + 1); i++) {
            TextEditor.Line l = lines.get(i);
            int y = y0 + (i - scrollLine) * LINE_H;
            if (selS != selE && selS <= l.end() && selE >= l.start()) {
                int a = Math.max(selS, l.start()), b = Math.min(selE, l.end());
                int xa = x0 + measure.width(text.substring(l.start(), a)), xb = x0 + measure.width(text.substring(l.start(), b));
                boolean softWrap = i + 1 < lines.size() && lines.get(i + 1).start() == l.end();
                if (selE > l.end() && b == l.end() && !softWrap) xb += 3; // the line break is selected too
                if (xb > xa) ui.ctx.fill(xa, y - 1, xb, y + LINE_H - 1, selColor);
            }
            ui.ctx.drawText(ui.font, text.substring(l.start(), l.end()), x0, y, t.text(), false);
        }
        if (focus && ((ui.now - caretMovedAt) / 530) % 2 == 0) { // solid while moving, then blinks
            int line = editor.lineOf(editor.caret());
            if (line >= scrollLine && line < scrollLine + visibleLines) {
                int cx = x0 + editor.xOf(editor.caret()), cy = y0 + (line - scrollLine) * LINE_H;
                ui.ctx.fill(cx, cy - 1, cx + 1, cy + 9, t.accent());
            }
        }
        ui.ctx.disableScissor();
        if (lines.size() > visibleLines) { // scrollbar
            int trackH = r.h() - 4, thumbH = Math.max(8, trackH * visibleLines / lines.size());
            int thumbY = r.y() + 2 + (trackH - thumbH) * scrollLine / Math.max(1, lines.size() - visibleLines);
            Gfx.round(ui.ctx, r.right() - BAR_W - 2, thumbY, BAR_W, thumbH, 1, Theme.alpha(t.muted(), 0x90));
        }
        ui.onPointer(r, new Ui.Pointer() {
            @Override public void press(double x, double y) {
                ui.focus(TextArea.this);
                int off = offsetAt(x, y);
                if (ui.doubleClick) editor.selectWord(off);
                else editor.setCaret(off, ui.shift);
            }
            @Override public void drag(double x, double y) {
                if (y < area.y()) scrollLine = clampScroll(scrollLine - 1); // auto-scroll while selecting past the edge
                else if (y > area.bottom()) scrollLine = clampScroll(scrollLine + 1);
                editor.setCaret(offsetAt(x, y), true);
                lastCaret = editor.caret(); // don't snap the view back while the mouse drives it
            }
        });
    }

    @Override public boolean charTyped(CharInput input) {
        if (!input.isValidChar()) return false;
        editor.insert(input.asString());
        return true;
    }

    /**
     * Arrows (Ctrl: by word), Home/End (Ctrl: document), Page Up/Down, Shift extends the selection, Backspace/Delete
     * (Ctrl: word), Enter, Ctrl+A/C/X/V, Ctrl+Z undo, Ctrl+Y or Ctrl+Shift+Z redo, Ctrl+S save.
     */
    @Override public boolean keyPressed(KeyInput in, Supplier<String> clipboardGet, Consumer<String> clipboardSet) {
        boolean ctrl = in.hasCtrlOrCmd() || Ui.ctrlDown(), shift = in.hasShift() || Ui.shiftDown();
        if (ctrl && !shift && in.key() == GLFW.GLFW_KEY_A) { editor.selectAll(); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_C) { if (editor.hasSelection()) clipboardSet.accept(editor.selectedText()); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_X) { if (editor.hasSelection()) clipboardSet.accept(editor.cut()); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_V) { String c = clipboardGet.get(); if (c != null) editor.insert(c); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_Z) { if (shift) editor.redo(); else editor.undo(); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_Y) { editor.redo(); return true; }
        if (ctrl && in.key() == GLFW.GLFW_KEY_S) { if (onSave != null) onSave.run(); return true; }
        switch (in.key()) {
            case GLFW.GLFW_KEY_LEFT -> editor.left(shift, ctrl);
            case GLFW.GLFW_KEY_RIGHT -> editor.right(shift, ctrl);
            case GLFW.GLFW_KEY_UP -> editor.up(shift);
            case GLFW.GLFW_KEY_DOWN -> editor.down(shift);
            case GLFW.GLFW_KEY_PAGE_UP -> editor.pageUp(visibleLines - 1, shift);
            case GLFW.GLFW_KEY_PAGE_DOWN -> editor.pageDown(visibleLines - 1, shift);
            case GLFW.GLFW_KEY_HOME -> { if (ctrl) editor.docStart(shift); else editor.home(shift); }
            case GLFW.GLFW_KEY_END -> { if (ctrl) editor.docEnd(shift); else editor.end(shift); }
            case GLFW.GLFW_KEY_BACKSPACE -> editor.deleteBackward(ctrl);
            case GLFW.GLFW_KEY_DELETE -> editor.deleteForward(ctrl);
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> editor.insert("\n");
            default -> { return false; }
        }
        return true;
    }
}
