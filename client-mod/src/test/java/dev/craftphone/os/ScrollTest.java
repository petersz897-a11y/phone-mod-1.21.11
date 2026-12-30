package dev.craftphone.os;

import dev.craftphone.app.Scroll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScrollTest {
    private static double at(Scroll s) { return s.offset() + s.rest(); }

    @Test void glidesForwardOnlyAndEndsExactlyOnTheTarget() throws InterruptedException {
        Scroll s = new Scroll();
        s.measure(500, 100);
        s.scroll(-1);
        s.scroll(-1);
        double last = 0;
        boolean between = false, moving = true;
        for (int i = 0; i < 200 && moving; i++) {
            Thread.sleep(4);
            moving = s.glide();
            assertTrue(at(s) >= last - 1e-6 && at(s) <= 48.001, "never back, never too far: " + at(s));
            between |= s.rest() > 0;
            last = at(s);
        }
        assertFalse(moving, "it comes to rest");
        assertEquals(48, at(s), 1e-6);
        assertTrue(between, "it moves by less than a unit at a time");
    }

    @Test void staysInsideTheListAndJumpsWithReducedMotion() {
        Scroll s = new Scroll();
        s.measure(130, 100);
        Scroll.smooth = false;
        try {
            s.scroll(-10);
            assertFalse(s.glide());
            assertEquals(30, s.offset());
            assertTrue(s.atBottom());
        } finally { Scroll.smooth = true; }
    }
}
