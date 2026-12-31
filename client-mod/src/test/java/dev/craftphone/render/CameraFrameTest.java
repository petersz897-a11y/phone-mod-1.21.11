package dev.craftphone.render;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class CameraFrameTest {
    @ParameterizedTest
    @CsvSource({"1920,1080", "3840,2160", "854,480", "2560,1080", "1000,1400", "1,1"})
    void staysInsideTheWindowAndHasEvenSizes(int w, int h) {
        for (boolean wide : new boolean[]{false, true}) for (double zoom : new double[]{0, 1, 2.3, 8, 99}) for (int side : new int[]{0, 1080}) {
            CameraFrame f = CameraFrame.of(w, h, wide, zoom, side);
            String what = f.toString();
            assertTrue(f.x() >= 0 && f.y() >= 0 && f.w() > 0 && f.h() > 0 && f.x() + f.w() <= w && f.y() + f.h() <= h, what);
            assertTrue(f.outW() % 2 == 0 && f.outH() % 2 == 0 && f.outW() > 0 && f.outH() > 0, what);
        }
    }

    @Test void uprightIsNineBySixteenAndWideFillsAWideWindow() {
        assertEquals(new CameraFrame(656, 0, 608, 1080, 608, 1080), CameraFrame.of(1920, 1080, false, 1, 0));
        assertEquals(new CameraFrame(0, 0, 1920, 1080, 1920, 1080), CameraFrame.of(1920, 1080, true, 1, 0));
    }

    @Test void zoomTakesASmallerPartOfTheSamePictureSize() {
        CameraFrame f = CameraFrame.of(1920, 1080, true, 2, 0);
        assertEquals(new CameraFrame(480, 270, 960, 540, 1920, 1080), f);
    }

    @Test void videosHaveAtMostTheAskedShortSide() {
        CameraFrame f = CameraFrame.of(3840, 2160, true, 1, 1080);
        assertEquals(1920, f.outW());
        assertEquals(1080, f.outH());
        assertEquals(CameraFrame.of(1920, 1080, false, 1, 0), CameraFrame.of(1920, 1080, false, 1, 1080), "a small window is not enlarged");
    }
}
