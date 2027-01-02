package dev.craftphone.apps;

import dev.craftphone.app.PhoneApp;
import dev.craftphone.ui.Gfx;
import dev.craftphone.ui.Rect;
import dev.craftphone.ui.Theme;
import dev.craftphone.ui.Ui;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Deque;

public final class CalculatorApp extends PhoneApp {
    private static final String[] KEYS = {"C", "(", ")", "÷", "7", "8", "9", "×", "4", "5", "6", "-", "1", "2", "3", "+", "%", "0", ".", "="};
    private String expr = "";
    private String result = "";
    private boolean error;
    private final Deque<String> history = new ArrayDeque<>();

    @Override public void render(Ui ui, Rect a) {
        Theme t = ui.theme;
        Rect display = new Rect(a.x() + 8, a.y() + 6, a.w() - 16, 54);
        Gfx.round(ui.ctx, display, 8, t.card());
        int hy = display.y() + 4;
        for (String h : history) { ui.right(ui.trim(h, display.w() - 10), display.right() - 6, hy, Theme.alpha(t.muted(), 0x90)); hy += 9; if (hy > display.y() + 14) break; }
        if (result.isEmpty()) { // what is being typed, as large as it fits
            String typed = expr.isEmpty() ? "0" : expr;
            float k = Math.max(1, Math.min(2.4f, (display.w() - 14f) / ui.font.getWidth(typed)));
            typed = ui.trim(typed, (int) ((display.w() - 10) / k));
            ui.scaled(typed, display.right() - 7 - Math.round(ui.font.getWidth(typed) * k), display.bottom() - 6 - Math.round(8 * k), k, t.text());
        } else ui.right(ui.trim(expr, display.w() - 10), display.right() - 7, display.y() + 22, t.muted());
        String shown = result.isEmpty() ? "" : (error ? result : "= " + result);
        float scale = Math.max(1, Math.min(2f, (display.w() - 14f) / Math.max(1, ui.font.getWidth(shown))));
        ui.scaled(shown, display.right() - 7 - Math.round(ui.font.getWidth(shown) * scale), display.bottom() - 5 - Math.round(8 * scale), scale, error ? t.danger() : t.text());

        int cols = 4, rows = 5, gap = 4;
        int top = display.bottom() + 8;
        int kw = (a.w() - 16 - gap * (cols - 1)) / cols;
        int kh = Math.min(kw, (a.bottom() - top - 6 - gap * (rows - 1)) / rows);
        for (int i = 0; i < KEYS.length; i++) {
            String k = KEYS[i];
            Rect r = new Rect(a.x() + 8 + (i % cols) * (kw + gap), top + (i / cols) * (kh + gap), kw, kh);
            boolean op = "÷×-+=".contains(k);
            int bg = op ? t.accent() : k.equals("C") ? Theme.mix(t.card(), t.danger(), 0.35f) : t.card();
            ui.sink(r);
            Gfx.round(ui.ctx, r, Math.min(kw, kh) / 2, ui.lit(r, bg, Theme.mix(bg, 0xFFFFFFFF, 0.12f)));
            ui.scaledCentered(k, r.cx(), r.cy() - 5, 1.25f, op ? Ui.contrastOn(t.accent()) : t.text());
            Gfx.pop(ui.ctx);
            ui.onClick(r, () -> press(k));
        }
    }

    /** Current result line, for tests. */
    public String result() { return result; }

    void press(String k) {
        switch (k) {
            case "C" -> { expr = ""; result = ""; error = false; }
            case "=" -> evaluate();
            default -> {
                if (!result.isEmpty() && !error && "÷×-+%".contains(k) && expr.isEmpty()) expr = result;
                expr += k;
                error = false;
                preview();
            }
        }
    }

    private void preview() {
        try { result = Calc.format(Calc.eval(expr)); error = false; } catch (RuntimeException e) { result = ""; }
    }

    private void evaluate() {
        if (expr.isEmpty()) return;
        try {
            String r = Calc.format(Calc.eval(expr));
            history.addFirst(expr + " = " + r);
            while (history.size() > 2) history.removeLast();
            result = r;
            expr = "";
            error = false;
        } catch (RuntimeException e) {
            result = e.getMessage();
            error = true;
        }
    }

    @Override public boolean keyPressed(KeyInput in) {
        int key = in.key();
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_KP_EQUAL) { evaluate(); return true; }
        if (key == GLFW.GLFW_KEY_BACKSPACE) { if (!expr.isEmpty()) { expr = expr.substring(0, expr.length() - 1); preview(); } return true; }
        if (key == GLFW.GLFW_KEY_DELETE) { press("C"); return true; }
        return false;
    }

    @Override public boolean charTyped(char c) {
        if ("0123456789.()+-%".indexOf(c) >= 0) { press(String.valueOf(c)); return true; }
        if (c == '*' || c == 'x') { press("×"); return true; }
        if (c == '/') { press("÷"); return true; }
        if (c == '=') { evaluate(); return true; }
        return false;
    }
}
