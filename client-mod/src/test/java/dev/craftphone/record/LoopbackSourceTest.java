package dev.craftphone.record;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class LoopbackSourceTest {
    private static final long T0 = 7_000_000_000L, MS = 1_000_000L;

    /** 10 ms of loud stereo that ends at {@code ms}. */
    private static void play(LoopbackSource s, long ms) {
        short[] p = new short[960];
        for (int i = 0; i < 480; i++) { p[2 * i] = 8000; p[2 * i + 1] = -4000; }
        s.write(p, 480, T0 + (ms - 10) * MS);
    }

    private static int loudest(short[] b, int channel) {
        int m = 0;
        for (int i = channel; i < b.length; i += 2) m = Math.max(m, Math.abs(b[i]));
        return m;
    }

    @Test void notASampleOfACallWithoutConsent() {
        AtomicBoolean may = new AtomicBoolean(true);
        LoopbackSource s = new LoopbackSource(may::get);
        short[] out = new short[960];
        for (int ms = 10; ms <= 3000; ms += 10) {
            play(s, ms);
            if (ms == 1000) may.set(false);
            if (ms == 2000) may.set(true);
            assertEquals(480, s.read(out, 480, T0 + ms * MS));
            if (ms > 100 && ms < 1000 || ms > 2600) {
                assertEquals(8000, loudest(out, 0), 3, "left at " + ms);
                assertEquals(4000, loudest(out, 1), 3, "right at " + ms);
            }
            if (ms >= 1000 && ms <= 2480) assertEquals(0, loudest(out, 0) + loudest(out, 1), "silent at " + ms + " (and half a second longer)");
        }
    }

    /** The recorder hangs through the end of a call and catches up afterwards: what was said must not come with it. */
    @Test void notASampleOfACallEvenWhenTheRecorderWasStuck() {
        AtomicBoolean may = new AtomicBoolean(true);
        LoopbackSource s = new LoopbackSource(may::get);
        short[] out = new short[960];
        for (int ms = 10; ms <= 2700; ms += 10) {
            if (ms == 1000) may.set(false);
            if (ms == 2000) may.set(true);
            play(s, ms);
            if (ms <= 1200) s.read(out, 480, T0 + ms * MS);
        }
        for (int ms = 1210; ms <= 2700; ms += 10) {
            s.read(out, 480, T0 + 2700 * MS);
            if (ms <= 2490) assertEquals(0, loudest(out, 0) + loudest(out, 1), "silent at " + ms);
            if (ms > 2560) assertEquals(8000, loudest(out, 0), 3, "recording again at " + ms);
        }
    }

    /** The recorder asks for sound by its own clock; when the PC is busy it only gets around to it later, in larger pieces. */
    @Test void aBusyComputerDoesNotShiftTheSound() {
        LoopbackSource s = new LoopbackSource(() -> true);
        short[] p = new short[960], out = new short[9600];
        for (int ms = 10, due = 0; ms <= 4000; ms += 10) {
            for (int i = 0; i < 480; i++) p[2 * i] = p[2 * i + 1] = (short) (ms * 48 + i - 480); // each sample tells when it was played
            s.write(p, 480, T0 + (ms - 10) * MS);
            if (ms > 1000 && ms < 3000 && ms % 200 != 0) continue; // reads come 200 ms late
            for (; due < ms * 48; due += 4800) {
                int n = Math.min(4800, ms * 48 - due);
                s.read(out, n, T0 + ms * MS);
                if (ms > 200) assertEquals(0, (short) (out[n] - (due + n / 2 - 15 * 48)), 2, "samples off at " + ms + " ms");
                if (n < 4800) { due += n; break; }
            }
        }
    }

    @Test void aLateFirstReadDoesNotDelayTheWholeRecording() {
        LoopbackSource s = new LoopbackSource(() -> true);
        short[] p = new short[960], out = new short[960];
        for (int ms = 10; ms <= 1000; ms += 10) {
            for (int i = 0; i < 480; i++) p[2 * i] = p[2 * i + 1] = (short) (ms * 48 + i - 480);
            s.write(p, 480, T0 + (ms - 10) * MS);
            s.read(out, 480, T0 + ms * MS + (ms < 50 ? 8 * MS : 0)); // the first four reads come 8 ms late
            if (ms > 100 && ms < 600) assertEquals(0, (short) (out[480] - (ms * 48 - 240 - 15 * 48)), 2, "samples off at " + ms + " ms");
        }
    }

    @Test void nothingFromAPauseLeaksIn() {
        LoopbackSource s = new LoopbackSource(() -> true);
        short[] out = new short[960], quiet = new short[960];
        for (int ms = 10; ms <= 500; ms += 10) { play(s, ms); s.read(out, 480, T0 + ms * MS); }
        for (int ms = 510; ms <= 1000; ms += 10) play(s, ms);              // paused: loud, but nobody reads
        for (int ms = 1010; ms <= 1100; ms += 10) s.write(quiet, 480, T0 + (ms - 10) * MS);
        s.flush();
        s.read(out, 480, T0 + 1100 * MS);
        assertEquals(0, loudest(out, 0));
    }
}
