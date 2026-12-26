//? file <26.3
package dev.craftphone.browser;

import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import static org.junit.jupiter.api.Assertions.*;

class CdpKeysTest {
    @Test void keysHaveTheNamesPagesExpect() {
        assertEquals(new CdpKeys(65, "KeyA", "a"), CdpKeys.of(GLFW.GLFW_KEY_A));
        assertEquals(new CdpKeys(13, "Enter", "Enter"), CdpKeys.of(GLFW.GLFW_KEY_ENTER));
        assertEquals(new CdpKeys(8, "Backspace", "Backspace"), CdpKeys.of(GLFW.GLFW_KEY_BACKSPACE));
        assertEquals(new CdpKeys(37, "ArrowLeft", "ArrowLeft"), CdpKeys.of(GLFW.GLFW_KEY_LEFT));
        assertEquals(new CdpKeys(123, "F12", "F12"), CdpKeys.of(GLFW.GLFW_KEY_F12));
        assertEquals(new CdpKeys(105, "Numpad9", "9"), CdpKeys.of(GLFW.GLFW_KEY_KP_9));
        assertNull(CdpKeys.of(GLFW.GLFW_KEY_UNKNOWN));
    }

    @Test void modifiersAreTranslated() {
        assertEquals(8, CdpKeys.mods(GLFW.GLFW_MOD_SHIFT));
        assertEquals(2, CdpKeys.mods(GLFW.GLFW_MOD_CONTROL));
        assertEquals(1, CdpKeys.mods(GLFW.GLFW_MOD_ALT));
        assertEquals(11, CdpKeys.mods(GLFW.GLFW_MOD_SHIFT | GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT));
    }
}
