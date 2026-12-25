package dev.craftphone.browser;

import java.util.HashMap;
import java.util.Map;

/** Minecraft's (GLFW) key numbers as the names and Windows codes web pages expect. Pure, unit-tested. */
record CdpKeys(int windowsCode, String code, String key) {
    private static final Map<Integer, CdpKeys> KEYS = new HashMap<>();

    private static void add(int glfw, int windowsCode, String code, String key) { KEYS.put(glfw, new CdpKeys(windowsCode, code, key)); }

    static {
        for (char c = 'A'; c <= 'Z'; c++) add(c, c, "Key" + c, String.valueOf(Character.toLowerCase(c)));
        for (char c = '0'; c <= '9'; c++) { add(c, c, "Digit" + c, String.valueOf(c)); add(320 + c - '0', 96 + c - '0', "Numpad" + c, String.valueOf(c)); }
        for (int f = 1; f <= 12; f++) add(289 + f, 111 + f, "F" + f, "F" + f);
        add(32, 32, "Space", " "); add(39, 222, "Quote", "'"); add(44, 188, "Comma", ","); add(45, 189, "Minus", "-"); add(46, 190, "Period", ".");
        add(47, 191, "Slash", "/"); add(59, 186, "Semicolon", ";"); add(61, 187, "Equal", "="); add(91, 219, "BracketLeft", "["); add(92, 220, "Backslash", "\\");
        add(93, 221, "BracketRight", "]"); add(96, 192, "Backquote", "`");
        add(256, 27, "Escape", "Escape"); add(257, 13, "Enter", "Enter"); add(335, 13, "NumpadEnter", "Enter"); add(258, 9, "Tab", "Tab");
        add(259, 8, "Backspace", "Backspace"); add(260, 45, "Insert", "Insert"); add(261, 46, "Delete", "Delete");
        add(262, 39, "ArrowRight", "ArrowRight"); add(263, 37, "ArrowLeft", "ArrowLeft"); add(264, 40, "ArrowDown", "ArrowDown"); add(265, 38, "ArrowUp", "ArrowUp");
        add(266, 33, "PageUp", "PageUp"); add(267, 34, "PageDown", "PageDown"); add(268, 36, "Home", "Home"); add(269, 35, "End", "End");
        add(330, 110, "NumpadDecimal", "."); add(331, 111, "NumpadDivide", "/"); add(332, 106, "NumpadMultiply", "*"); add(333, 109, "NumpadSubtract", "-"); add(334, 107, "NumpadAdd", "+");
        add(340, 16, "ShiftLeft", "Shift"); add(344, 16, "ShiftRight", "Shift"); add(341, 17, "ControlLeft", "Control"); add(345, 17, "ControlRight", "Control");
    }

    /** Null for keys web pages get nothing from. */
    static CdpKeys of(int glfw) { return KEYS.get(glfw); }

    /** GLFW modifier bits (shift 1, ctrl 2, alt 4) to DevTools' (alt 1, ctrl 2, shift 8). */
    static int mods(int glfw) { return ((glfw & 4) != 0 ? 1 : 0) | (glfw & 2) | ((glfw & 1) != 0 ? 8 : 0); }
}
