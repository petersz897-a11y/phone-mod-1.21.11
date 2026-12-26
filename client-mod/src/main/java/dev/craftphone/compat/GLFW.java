//? file >=26.3
package dev.craftphone.compat;

/**
 * LWJGL's class of this name, with what the phone uses of it: from 26.3 on Minecraft reads the keyboard and mouse through
 * SDL, which numbers keys (still by their place on the keyboard), buttons and modifiers differently.
 */
public final class GLFW {
    private GLFW() {}

    public static final int GLFW_KEY_UNKNOWN = 0, GLFW_KEY_SPACE = 44, GLFW_KEY_ESCAPE = 41, GLFW_KEY_ENTER = 40, GLFW_KEY_TAB = 43, GLFW_KEY_BACKSPACE = 42, GLFW_KEY_DELETE = 76, GLFW_KEY_RIGHT = 79;
    public static final int GLFW_KEY_LEFT = 80, GLFW_KEY_DOWN = 81, GLFW_KEY_UP = 82, GLFW_KEY_PAGE_UP = 75, GLFW_KEY_PAGE_DOWN = 78, GLFW_KEY_HOME = 74, GLFW_KEY_END = 77, GLFW_KEY_F9 = 66;
    public static final int GLFW_KEY_KP_ENTER = 88, GLFW_KEY_KP_EQUAL = 103, GLFW_KEY_LEFT_SHIFT = 225, GLFW_KEY_LEFT_CONTROL = 224, GLFW_KEY_LEFT_ALT = 226, GLFW_KEY_LEFT_SUPER = 227, GLFW_KEY_RIGHT_SHIFT = 229, GLFW_KEY_RIGHT_CONTROL = 228;
    public static final int GLFW_KEY_RIGHT_SUPER = 231, GLFW_KEY_2 = 31, GLFW_KEY_A = 4, GLFW_KEY_B = 5, GLFW_KEY_C = 6, GLFW_KEY_D = 7, GLFW_KEY_E = 8, GLFW_KEY_F = 9;
    public static final int GLFW_KEY_G = 10, GLFW_KEY_H = 11, GLFW_KEY_I = 12, GLFW_KEY_J = 13, GLFW_KEY_K = 14, GLFW_KEY_L = 15, GLFW_KEY_M = 16, GLFW_KEY_N = 17;
    public static final int GLFW_KEY_O = 18, GLFW_KEY_P = 19, GLFW_KEY_Q = 20, GLFW_KEY_R = 21, GLFW_KEY_S = 22, GLFW_KEY_T = 23, GLFW_KEY_U = 24, GLFW_KEY_V = 25;
    public static final int GLFW_KEY_W = 26, GLFW_KEY_X = 27, GLFW_KEY_Y = 28, GLFW_KEY_Z = 29;
    public static final int GLFW_MOUSE_BUTTON_LEFT = 1, GLFW_MOUSE_BUTTON_RIGHT = 3, GLFW_PRESS = 1, GLFW_RELEASE = 0;
    public static final int GLFW_MOD_SHIFT = 3, GLFW_MOD_CONTROL = 192, GLFW_MOD_ALT = 768, GLFW_MOD_SUPER = 3072; // left and right

    public static int glfwGetMouseButton(long window, int button) {
        return (org.lwjgl.sdl.SDLMouse.SDL_GetMouseState((java.nio.FloatBuffer) null, null) >> button - 1) & 1;
    }

    /** The browser still speaks GLFW's numbers: these are SDL's keys 4 to 100 in them, from A to the numpad's full stop. */
    private static final int[] KEYS = new int[101];
    static {
        for (int i = 0; i < 26; i++) KEYS[4 + i] = 'A' + i;
        for (int i = 0; i < 9; i++) { KEYS[30 + i] = '1' + i; KEYS[89 + i] = 321 + i; }
        KEYS[39] = '0';
        KEYS[98] = 320;
        for (int i = 0; i < 12; i++) KEYS[58 + i] = 290 + i; // F1 to F12
        int[] rest = {40, 257, 41, 256, 42, 259, 43, 258, 44, 32, 45, 45, 46, 61, 47, 91, 48, 93, 49, 92, 51, 59, 52, 39, 53, 96, 54, 44, 55, 46, 56, 47,
                73, 260, 74, 268, 75, 266, 76, 261, 77, 269, 78, 267, 79, 262, 80, 263, 81, 264, 82, 265, 84, 331, 85, 332, 86, 333, 87, 334, 88, 335, 99, 330};
        for (int i = 0; i < rest.length; i += 2) KEYS[rest[i]] = rest[i + 1];
    }

    public static int toGlfwKey(int key) {
        return switch (key) {
            case 224 -> 341; case 225 -> 340; case 226 -> 342; case 228 -> 345; case 229 -> 344; case 230 -> 346;
            default -> key > 0 && key < KEYS.length && KEYS[key] != 0 ? KEYS[key] : -1;
        };
    }

    public static int toGlfwMods(int m) {
        return ((m & GLFW_MOD_SHIFT) != 0 ? 1 : 0) | ((m & GLFW_MOD_CONTROL) != 0 ? 2 : 0) | ((m & GLFW_MOD_ALT) != 0 ? 4 : 0) | ((m & GLFW_MOD_SUPER) != 0 ? 8 : 0);
    }

    public static int toGlfwButton(int button) { return button == 3 ? 1 : button == 2 ? 2 : button - 1; }
}
