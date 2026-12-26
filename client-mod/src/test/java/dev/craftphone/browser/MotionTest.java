package dev.craftphone.browser;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotionTest {
    @Test void aVideoIsMotionEverySecond() {
        Motion m = new Motion();
        for (int second = 1; second <= 5; second++) {
            boolean moving = false;
            for (int i = 0; i < 6; i++) moving |= m.picture(second * 1001L + i * 166);
            assertTrue(moving, "second " + second);
        }
    }

    @Test void aBlinkingCursorIsNot() {
        Motion m = new Motion();
        for (int i = 1; i < 40; i++) assertFalse(m.picture(1000 + i * 500L), "picture " + i);
    }
}
