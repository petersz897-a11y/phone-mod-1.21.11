package dev.craftphone.voice;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DuckRampTest {
    @Test void rampsDownAndBackAtTheSetSpeed() {
        DuckRamp r = new DuckRamp();
        assertEquals(0.25f, r.step(true, 100, 400), 1e-6);
        assertEquals(0.5f, r.step(true, 100, 400), 1e-6);
        assertEquals(1f, r.step(true, 1000, 400), 1e-6, "clamped at fully ducked");
        assertEquals(0.75f, r.step(false, 100, 400), 1e-6, "call ended: back up at the same rate");
        assertEquals(0f, r.step(false, 5000, 400), 1e-6);
        assertEquals(1f, r.step(true, 1, 0), 1e-6, "speed 0 is instant");
        r.reset();
        assertEquals(0f, r.level());
    }

    @Test void multiplierFromIntensityAndCategoryLevel() {
        assertEquals(1f, DuckRamp.multiplier(0, 100, 80), 1e-6, "not ducked: untouched");
        assertEquals(0.2f, DuckRamp.multiplier(1, 100, 80), 1e-6, "music -80%");
        assertEquals(0.6f, DuckRamp.multiplier(1, 50, 80), 1e-6, "half intensity");
        assertEquals(1f, DuckRamp.multiplier(1, 100, 0), 1e-6, "category not ducked (UI, voice)");
        assertEquals(0f, DuckRamp.multiplier(1, 150, 120), 1e-6, "percentages clamped");
        assertEquals(1f - 0.5f * 0.8f, DuckRamp.multiplier(0.5f, 100, 80), 1e-6, "smoothstep is 0.5 at the midpoint");
    }

    @Test void easedRampIsMonotonicAndSmoothAtTheEnds() {
        float prev = 1f;
        for (int i = 0; i <= 100; i++) {
            float m = DuckRamp.multiplier(i / 100f, 100, 100);
            assertTrue(m <= prev + 1e-6, "monotonic");
            prev = m;
        }
        assertTrue(1f - DuckRamp.multiplier(0.05f, 100, 100) < 0.01f, "gentle start");
    }
}
