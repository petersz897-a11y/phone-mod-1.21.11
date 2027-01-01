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
        assertEquals(2, LiveScreenPolicy.scale(0, 2160));
        assertEquals(3, LiveScreenPolicy.scale(1, 2160));
        assertEquals(7, LiveScreenPolicy.scale(2, 1080), "High on a Full HD window");
        assertEquals(10, LiveScreenPolicy.scale(2, 2160), "High on a 4K window");
        assertEquals(4, LiveScreenPolicy.visibleScale(1080), "web pages: no more than can be seen");
        assertEquals(7, LiveScreenPolicy.visibleScale(2160));
        assertEquals(4, LiveScreenPolicy.scale(2, 480), "never under 4");
        assertEquals(10, LiveScreenPolicy.scale(9, 9000), "clamped");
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

    @Test void raisedPhoneStaysBetweenHotbarAndTopEdge() {
        for (float[] win : new float[][]{{2, 480}, {4, 1080}, {3, 1080}, {2, 1080}, {6, 2160}, {1, 480}}) { // GUI scale, height
            float hud = 50 * win[0];
            float[] f = LiveScreenPolicy.raisedFrame(hud, win[1]);
            assertTrue((f[1] - f[0] / 2) * win[1] >= hud, "above the hotbar at " + win[1]);
            assertTrue(f[1] + f[0] / 2 <= 1, "top edge in view at " + win[1]);
            assertTrue(f[0] > 0.7f, "still large at " + win[1]);
        }
    }

    @Test void sidewaysPhoneLeavesTheWorldAndTheHotbarVisible() {
        for (float[] win : new float[][]{{4, 1920, 1080}, {2, 1920, 1080}, {5, 2560, 1440}, {8, 3840, 2160}, {4, 3440, 1440}, {2, 854, 480}, {2, 700, 900}}) { // GUI scale, width, height
            float hud = 50 * win[0], slim = 0.5f;
            float[] f = LiveScreenPolicy.sidewaysFrame(hud, win[1], win[2], slim), upright = LiveScreenPolicy.raisedFrame(hud, win[2]);
            assertTrue((f[1] - f[0] * slim / 2) * win[2] >= hud - 1 || hud > 0.3f * win[2], "above the hotbar at " + win[1]);
            assertTrue(f[1] + f[0] * slim / 2 <= 1, "top edge in view at " + win[1]);
            assertTrue(f[0] * win[2] <= 0.77f * win[1], "the world is visible on both sides at " + win[1]);
            if (win[1] / win[2] > 1.7f) assertTrue(f[0] > upright[0] * 1.3f, "clearly bigger than upright at " + win[1]);
            float[] c = LiveScreenPolicy.cornerFrame(hud, win[1], win[2], slim);
            assertTrue(c[2] > c[0] / 2 && (c[2] + c[0] / 2) * win[2] < 0.5f * win[1], "in the corner and in its own half at " + win[1]);
            assertTrue(c[1] - c[0] * slim / 2 >= Math.min(0.3f, hud / win[2]) && c[0] < f[0], "above the hotbar, and smaller, at " + win[1]);
        }
    }

    @Test void chatMakesRoomForThePhone() {
        float[] stored = LiveScreenPolicy.chatBeside(10, 90, 480, 332, true, 0, 0);
        assertArrayEquals(new float[]{0, 1}, stored, "untouched while the phone is away");
        float[] held = LiveScreenPolicy.chatBeside(10, 90, 480, 332, true, 1, 0);
        assertTrue(held[0] >= 90 && held[0] + 332 * held[1] <= 480, "right of a phone in the left hand, inside the window");
        float[] right = LiveScreenPolicy.chatBeside(390, 470, 480, 332, false, 1, 0);
        assertArrayEquals(new float[]{0, 1}, right, "a phone in the right hand is not in the way");
        float[] open = LiveScreenPolicy.chatBeside(180, 300, 480, 332, true, 1, 1);
        assertTrue(open[0] == 0 && 332 * open[1] <= 180, "left of the raised phone");
    }

    @Test void privacyMaskFollowsAnAnimatedView() {
        var m = new org.joml.Matrix3x2f().translate(10, 20).scale(0.5f);
        assertEquals(new dev.craftphone.ui.Rect(10, 21, 6, 5), new dev.craftphone.ui.Rect(1, 3, 10, 8).transformed(m));
        var side = new org.joml.Matrix3x2f().translate(144, 0).rotate((float) Math.PI / 2); // the phone on its side: top left becomes top right
        var r = new dev.craftphone.ui.Rect(20, 10, 40, 5).transformed(side);
        assertTrue(Math.abs(r.x() - 129) <= 1 && Math.abs(r.y() - 20) <= 1 && Math.abs(r.w() - 5) <= 2 && Math.abs(r.h() - 40) <= 2, r.toString());
    }
}
