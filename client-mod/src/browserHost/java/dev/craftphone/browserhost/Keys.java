package dev.craftphone.browserhost;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.Map;

/** GLFW key codes and modifier bits (what Minecraft delivers) to the AWT codes JCEF's native side reads. */
final class Keys {
    private Keys() {}

    private static final Map<Integer, Integer> SPECIAL = Map.ofEntries(
            Map.entry(256, KeyEvent.VK_ESCAPE), Map.entry(257, KeyEvent.VK_ENTER), Map.entry(258, KeyEvent.VK_TAB),
            Map.entry(259, KeyEvent.VK_BACK_SPACE), Map.entry(260, KeyEvent.VK_INSERT), Map.entry(261, KeyEvent.VK_DELETE),
            Map.entry(262, KeyEvent.VK_RIGHT), Map.entry(263, KeyEvent.VK_LEFT), Map.entry(264, KeyEvent.VK_DOWN),
            Map.entry(265, KeyEvent.VK_UP), Map.entry(266, KeyEvent.VK_PAGE_UP), Map.entry(267, KeyEvent.VK_PAGE_DOWN),
            Map.entry(268, KeyEvent.VK_HOME), Map.entry(269, KeyEvent.VK_END), Map.entry(335, KeyEvent.VK_ENTER),
            Map.entry(340, KeyEvent.VK_SHIFT), Map.entry(344, KeyEvent.VK_SHIFT), Map.entry(341, KeyEvent.VK_CONTROL),
            Map.entry(345, KeyEvent.VK_CONTROL), Map.entry(342, KeyEvent.VK_ALT), Map.entry(346, KeyEvent.VK_ALT),
            Map.entry(39, KeyEvent.VK_QUOTE), Map.entry(44, KeyEvent.VK_COMMA), Map.entry(45, KeyEvent.VK_MINUS),
            Map.entry(46, KeyEvent.VK_PERIOD), Map.entry(47, KeyEvent.VK_SLASH), Map.entry(59, KeyEvent.VK_SEMICOLON),
            Map.entry(61, KeyEvent.VK_EQUALS), Map.entry(91, KeyEvent.VK_OPEN_BRACKET), Map.entry(92, KeyEvent.VK_BACK_SLASH),
            Map.entry(93, KeyEvent.VK_CLOSE_BRACKET), Map.entry(96, KeyEvent.VK_BACK_QUOTE));

    static int awtKey(int glfw) {
        if (glfw == 32 || glfw >= 48 && glfw <= 57 || glfw >= 65 && glfw <= 90) return glfw; // space, digits, letters share codes
        if (glfw >= 290 && glfw <= 301) return KeyEvent.VK_F1 + (glfw - 290);
        if (glfw >= 320 && glfw <= 329) return KeyEvent.VK_NUMPAD0 + (glfw - 320);
        return SPECIAL.getOrDefault(glfw, KeyEvent.VK_UNDEFINED);
    }

    static int awtMods(int glfwMods) {
        int m = 0;
        if ((glfwMods & 1) != 0) m |= InputEvent.SHIFT_DOWN_MASK;
        if ((glfwMods & 2) != 0) m |= InputEvent.CTRL_DOWN_MASK;
        if ((glfwMods & 4) != 0) m |= InputEvent.ALT_DOWN_MASK;
        if ((glfwMods & 8) != 0) m |= InputEvent.META_DOWN_MASK;
        return m;
    }

    static int awtButton(int glfwButton) {
        return switch (glfwButton) { case 1 -> MouseEvent.BUTTON3; case 2 -> MouseEvent.BUTTON2; default -> MouseEvent.BUTTON1; };
    }

    static int buttonMask(int awtButton) {
        return switch (awtButton) {
            case MouseEvent.BUTTON3 -> InputEvent.BUTTON3_DOWN_MASK;
            case MouseEvent.BUTTON2 -> InputEvent.BUTTON2_DOWN_MASK;
            case MouseEvent.BUTTON1 -> InputEvent.BUTTON1_DOWN_MASK;
            default -> 0;
        };
    }
}
