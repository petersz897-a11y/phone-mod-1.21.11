//? file >=26.3
package dev.craftphone.compat;

import com.mojang.blaze3d.platform.InputConstants;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GLFWTest {
    @Test void theKeysAreMinecraftsOwn() {
        int[][] pairs = {{InputConstants.KEY_A, GLFW.GLFW_KEY_A}, {InputConstants.KEY_Z, GLFW.GLFW_KEY_Z}, {InputConstants.KEY_2, GLFW.GLFW_KEY_2},
                {InputConstants.KEY_RETURN, GLFW.GLFW_KEY_ENTER}, {InputConstants.KEY_ESCAPE, GLFW.GLFW_KEY_ESCAPE}, {InputConstants.KEY_BACKSPACE, GLFW.GLFW_KEY_BACKSPACE},
                {InputConstants.KEY_DELETE, GLFW.GLFW_KEY_DELETE}, {InputConstants.KEY_LEFT, GLFW.GLFW_KEY_LEFT}, {InputConstants.KEY_RIGHT, GLFW.GLFW_KEY_RIGHT},
                {InputConstants.KEY_UP, GLFW.GLFW_KEY_UP}, {InputConstants.KEY_DOWN, GLFW.GLFW_KEY_DOWN}, {InputConstants.KEY_HOME, GLFW.GLFW_KEY_HOME},
                {InputConstants.KEY_END, GLFW.GLFW_KEY_END}, {InputConstants.KEY_PAGEUP, GLFW.GLFW_KEY_PAGE_UP}, {InputConstants.KEY_F9, GLFW.GLFW_KEY_F9},
                {InputConstants.KEY_LSHIFT, GLFW.GLFW_KEY_LEFT_SHIFT}, {InputConstants.KEY_RCONTROL, GLFW.GLFW_KEY_RIGHT_CONTROL},
                {InputConstants.MOUSE_BUTTON_LEFT, GLFW.GLFW_MOUSE_BUTTON_LEFT}, {InputConstants.MOUSE_BUTTON_RIGHT, GLFW.GLFW_MOUSE_BUTTON_RIGHT}};
        for (int i = 0; i < pairs.length; i++) assertEquals(pairs[i][0], pairs[i][1], "pair " + i);
    }

    @Test void theBrowserGetsGlfwsNumbers() {
        assertEquals('A', GLFW.toGlfwKey(InputConstants.KEY_A));
        assertEquals('0', GLFW.toGlfwKey(InputConstants.KEY_0));
        assertEquals('9', GLFW.toGlfwKey(InputConstants.KEY_9));
        assertEquals(257, GLFW.toGlfwKey(InputConstants.KEY_RETURN));
        assertEquals(259, GLFW.toGlfwKey(InputConstants.KEY_BACKSPACE));
        assertEquals(261, GLFW.toGlfwKey(InputConstants.KEY_DELETE));
        assertEquals(263, GLFW.toGlfwKey(InputConstants.KEY_LEFT));
        assertEquals(294, GLFW.toGlfwKey(InputConstants.KEY_F5));
        assertEquals(329, GLFW.toGlfwKey(InputConstants.KEY_NUMPAD9));
        assertEquals(340, GLFW.toGlfwKey(InputConstants.KEY_LSHIFT));
        assertEquals(-1, GLFW.toGlfwKey(500));
        assertEquals(1 | 2, GLFW.toGlfwMods(1 | 64)); // the left keys alone
        assertEquals(1, GLFW.toGlfwButton(InputConstants.MOUSE_BUTTON_RIGHT));
        assertEquals(0, GLFW.toGlfwButton(InputConstants.MOUSE_BUTTON_LEFT));
    }
}
