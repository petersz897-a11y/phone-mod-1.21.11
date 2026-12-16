package dev.craftphone.render;

import org.junit.jupiter.api.Test;

import dev.craftphone.render.LiveScreenPolicy.Content;
import dev.craftphone.render.LiveScreenPolicy.Privacy;

import static org.junit.jupiter.api.Assertions.*;

class LiveScreenTest {
    private static void near(double expected, double actual) { assertEquals(expected, actual, 1e-6); }

    @Test void axisAlignedQuadMapsBothWays() {
        ScreenQuad q = new ScreenQuad(100, 50, 200, 50, 200, 250, 100, 250);
        double[] w = q.toWindow(0.5, 0.25);
        near(150, w[0]);
        near(100, w[1]);
        double[] uv = q.toUnit(150, 100);
        near(0.5, uv[0]);
        near(0.25, uv[1]);
        double[] outside = q.toUnit(90, 100);
        assertTrue(outside[0] < 0, "left of the screen is outside");
    }

    @Test void perspectiveQuadIsProjectiveNotBilinear() {
        // A screen leaning away at the top: the top edge is shorter. Corners map exactly and the round trip holds.
        ScreenQuad q = new ScreenQuad(120, 40, 180, 40, 210, 260, 90, 260);
        near(120, q.toWindow(0, 0)[0]);
        near(260, q.toWindow(1, 1)[1]);
        for (double u = 0; u <= 1; u += 0.25) {
            for (double v = 0; v <= 1; v += 0.25) {
                double[] p = q.toWindow(u, v), back = q.toUnit(p[0], p[1]);
                near(u, back[0]);
                near(v, back[1]);
            }
        }
        // Foreshortening: the far (top) half looks shorter, so the centre of the screen appears above the midpoint.
        assertTrue(q.toWindow(0.5, 0.5)[1] < 150, "perspective moves the centre towards the far edge");
    }

    @Test void degenerateQuadMapsNothing() {
        ScreenQuad q = new ScreenQuad(10, 10, 10, 10, 10, 10, 10, 10);
        assertNull(q.toUnit(10, 10));
    }

    @Test void refreshRateAdaptsAndCallsRunAtFullRate() {
        double thirty = LiveScreenPolicy.intervalNanos(30, true, 16, false);
        assertEquals(1e9 / 30, thirty, 1);
        assertEquals(thirty * 2, LiveScreenPolicy.intervalNanos(30, true, 30, false), 8, "below 40 FPS: half rate");
        assertEquals(thirty * 4, LiveScreenPolicy.intervalNanos(30, true, 60, false), 8, "below 25 FPS: quarter rate");
        assertEquals(thirty, LiveScreenPolicy.intervalNanos(30, false, 60, false), 1, "performance mode off: fixed rate");
        assertEquals(1e9 / 5, LiveScreenPolicy.intervalNanos(10, true, 100, false), 1, "never under 5 Hz");
        assertEquals(0, LiveScreenPolicy.intervalNanos(30, true, 100, true), "calls refresh every frame");
    }

    @Test void qualityPresetsScaleTheTexture() {
        assertEquals(1, LiveScreenPolicy.scale(0));
        assertEquals(2, LiveScreenPolicy.scale(1));
        assertEquals(3, LiveScreenPolicy.scale(2));
        assertEquals(3, LiveScreenPolicy.scale(9), "clamped");
    }

    @Test void thirdPersonShowsOnlyWhatPrivacyAllows() {
        assertEquals(Content.OFF, LiveScreenPolicy.thirdPerson(Privacy.BLANK, false, "notes", false));
        assertEquals(Content.PREVIEW, LiveScreenPolicy.thirdPerson(Privacy.PREVIEW, false, "messages", false));
        assertEquals(Content.LOCK, LiveScreenPolicy.thirdPerson(Privacy.LOCK, false, "messages", false));
        assertEquals(Content.HOME, LiveScreenPolicy.thirdPerson(Privacy.HOME, false, "messages", false));
        assertEquals(Content.LIVE, LiveScreenPolicy.thirdPerson(Privacy.PUBLIC, false, "weather", false), "public app: shown as is");
        assertEquals(Content.PREVIEW, LiveScreenPolicy.thirdPerson(Privacy.PUBLIC, false, "messages", false), "private app: preview only");
        assertEquals(Content.HOME, LiveScreenPolicy.thirdPerson(Privacy.PUBLIC, false, null, false));
        assertEquals(Content.LOCK, LiveScreenPolicy.thirdPerson(Privacy.PUBLIC, true, "weather", false));
        assertEquals(Content.PREVIEW, LiveScreenPolicy.thirdPerson(Privacy.PUBLIC, false, "weather", true), "calls are never public");
        assertEquals(Privacy.PREVIEW, Privacy.of("unknown"), "default is the privacy-safe preview");
        assertEquals(Privacy.BLANK, Privacy.PREVIEW.next(), "cycles through every option");
    }
}
