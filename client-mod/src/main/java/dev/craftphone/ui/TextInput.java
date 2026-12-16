package dev.craftphone.ui;

import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;

/** Editable text buffer owned by an app. The phone routes keys to whichever input has focus. */
public final class TextInput implements Ui.Focusable {
    private final StringBuilder text = new StringBuilder();
    private int cursor;
    private final int maxLength;
    private final boolean multiline;
    private boolean masked;
    private String placeholder = "";
    private Consumer<String> onSubmit;
    private Runnable onChange;

    public TextInput(int maxLength, boolean multiline) {
        this.maxLength = maxLength;
        this.multiline = multiline;
    }

    public TextInput placeholder(String p) { this.placeholder = p; return this; }
    public TextInput masked(boolean m) { this.masked = m; return this; }
    public TextInput onSubmit(Consumer<String> c) { this.onSubmit = c; return this; }
    public TextInput onChange(Runnable r) { this.onChange = r; return this; }

    public String get() { return text.toString(); }
    public String placeholder() { return placeholder; }
    public boolean multiline() { return multiline; }
    public int cursor() { return cursor; }
    public boolean isEmpty() { return text.isEmpty(); }

    public void set(String s) {
        text.setLength(0);
        text.append(s == null ? "" : s.length() > maxLength ? s.substring(0, maxLength) : s);
        cursor = text.length();
    }

    public void clear() { set(""); }

    /** Test helper. */
    public String insertAndGetDisplay(String s) { insert(s); return display(); }

    /** What is drawn: masked inputs show bullets. */
    public String display() { return masked ? "*".repeat(text.length()) : text.toString(); }

    public void insert(String s) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' && multiline) clean.append(c);
            else if (c >= 32 && c != 127) clean.append(c);
        }
        int room = maxLength - text.length();
        if (room <= 0 || clean.isEmpty()) return;
        String add = clean.length() > room ? clean.substring(0, room) : clean.toString();
        text.insert(cursor, add);
        cursor += add.length();
        changed();
    }

    @Override public boolean charTyped(CharInput input) {
        if (!input.isValidChar()) return false;
        insert(input.asString());
        return true;
    }

    /** Returns true when the key was consumed. Clipboard access is passed in so this class stays testable. */
    @Override public boolean keyPressed(KeyInput input, java.util.function.Supplier<String> clipboardGet, Consumer<String> clipboardSet) {
        int key = input.key();
        if (input.isPaste()) { insert(clipboardGet.get()); return true; }
        if (input.isCopy()) { if (!masked) clipboardSet.accept(get()); return true; }
        if (input.isSelectAll()) { cursor = text.length(); return true; }
        switch (key) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (cursor > 0) {
                    int from = input.hasCtrlOrCmd() ? wordStart(cursor) : cursor - 1;
                    text.delete(from, cursor);
                    cursor = from;
                    changed();
                }
                return true;
            }
            case GLFW.GLFW_KEY_DELETE -> { if (cursor < text.length()) { text.deleteCharAt(cursor); changed(); } return true; }
            case GLFW.GLFW_KEY_LEFT -> { cursor = Math.max(0, cursor - 1); return true; }
            case GLFW.GLFW_KEY_RIGHT -> { cursor = Math.min(text.length(), cursor + 1); return true; }
            case GLFW.GLFW_KEY_HOME -> { cursor = 0; return true; }
            case GLFW.GLFW_KEY_END -> { cursor = text.length(); return true; }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (multiline && !input.hasCtrlOrCmd()) { insert("\n"); return true; }
                if (onSubmit != null) onSubmit.accept(get());
                return true;
            }
            default -> { return false; }
        }
    }

    private int wordStart(int from) {
        int i = from;
        while (i > 0 && text.charAt(i - 1) == ' ') i--;
        while (i > 0 && text.charAt(i - 1) != ' ' && text.charAt(i - 1) != '\n') i--;
        return i;
    }

    private void changed() { if (onChange != null) onChange.run(); }
}
