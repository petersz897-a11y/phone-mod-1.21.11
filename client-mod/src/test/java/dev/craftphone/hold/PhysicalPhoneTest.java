package dev.craftphone.hold;

import dev.craftphone.render.ScreenPainter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.craftphone.hold.PhoneHold.State.*;
import static org.junit.jupiter.api.Assertions.*;

class PhysicalPhoneTest {
    private static final int SETTLE = 40; // ticks: every motion is long over

    /** Ticks until the state is reached (at most SETTLE); returns the last event. */
    private static PhoneHold.Event until(PhoneHold h, PhoneHold.State want) {
        PhoneHold.Event last = PhoneHold.Event.NONE;
        for (int i = 0; i < SETTLE && h.state() != want; i++) { PhoneHold.Event e = h.tick(); if (e != PhoneHold.Event.NONE) last = e; }
        assertEquals(want, h.state());
        return last;
    }

    private static PhoneHold.Event run(PhoneHold h, int ticks) {
        PhoneHold.Event last = PhoneHold.Event.NONE;
        for (int i = 0; i < ticks; i++) { PhoneHold.Event e = h.tick(); if (e != PhoneHold.Event.NONE) last = e; }
        return last;
    }

    @Test void takeOutOpenCloseAndPutAway() {
        PhoneHold h = new PhoneHold();
        assertFalse(h.visible());
        assertTrue(h.toggleHeld());
        assertEquals(TAKING_OUT, h.state());
        assertTrue(h.raise() < 0.5f, "animation starts at the pocket");
        until(h, HELD);
        assertTrue(h.open());
        assertEquals(OPENING, h.state());
        assertFalse(h.open(), "a second open while opening is ignored");
        assertFalse(h.toggleHeld(), "can't put it away mid-opening");
        assertEquals(PhoneHold.Event.SHOW_SCREEN, until(h, OPEN), "the screen is shown when it is up");
        assertEquals("Unlocked and active", h.describe(false));
        assertEquals("Locked", h.describe(true));
        assertFalse(h.open(), "never two phone screens");
        assertTrue(h.screenClosed());
        assertEquals(CLOSING, h.state());
        assertTrue(h.open(), "opening again while it goes back is not swallowed");
        assertEquals(PhoneHold.Event.SHOW_SCREEN, until(h, OPEN));
        h.screenClosed();
        until(h, HELD);
        assertTrue(h.toggleHeld());
        assertEquals(PUTTING_AWAY, h.state());
        until(h, STORED);
    }

    @Test void openingFromThePocketPutsItBackAfterwards() {
        PhoneHold h = new PhoneHold();
        assertTrue(h.open());
        assertEquals(TAKING_OUT, h.state());
        assertEquals(PhoneHold.Event.SHOW_SCREEN, until(h, OPEN));
        h.screenClosed();
        until(h, STORED);
    }

    @Test void reversesMidwayAndRepeatedInputDoesNotStack() {
        PhoneHold h = new PhoneHold();
        h.toggleHeld();
        run(h, 3);
        float out = h.raise();
        assertTrue(h.toggleHeld(), "changing your mind reverses the animation");
        assertEquals(PUTTING_AWAY, h.state());
        assertEquals(out, h.raise(), 1e-6, "from where it was, no jump");
        h.toggleHeld();
        h.toggleHeld();
        h.toggleHeld();
        run(h, SETTLE);
        assertTrue(h.state() == STORED || h.state() == HELD, "always settles");
    }

    @Test void forceStoreAndExternalScreenStayConsistent() {
        PhoneHold h = new PhoneHold();
        h.open();
        run(h, 3);
        h.forceStore(); // death or disconnect mid-animation
        assertEquals(STORED, h.state());
        assertEquals(0, h.raise(), "nothing left in view");
        assertEquals(PhoneHold.Event.NONE, run(h, SETTLE), "nothing pops up later");
        h.screenShown(); // phone screen appeared some other way
        assertEquals(OPEN, h.state());
        assertTrue(h.screenClosed());
        h.setSpeed(0); // reduced motion: instant
        assertEquals(PhoneHold.Event.NONE, h.tick());
        assertEquals(HELD, h.state());
        h.open();
        assertEquals(PhoneHold.Event.SHOW_SCREEN, h.tick(), "reduced motion opens at once");
    }

    /** The whole way out of the pocket, up, back and away, at 240 frames a second: no jump, no stop, no jerk. */
    @Test void motionIsContinuousInPositionAndSpeed() {
        PhoneHold h = new PhoneHold();
        float[] p = new float[2], v = new float[2];
        int slowest = 0;
        for (int tick = 0; tick < 3 * SETTLE; tick++) {
            if (tick == 1) h.open();
            if (tick == 6) h.screenClosed();             // mid-air: turns around
            if (tick == 9) h.open();
            if (tick == SETTLE) h.screenClosed();
            h.tick();
            for (int f = 1; f <= 12; f++) {
                h.frame(50 / 12.0);
                float[] now = {h.raise(), h.opened()};
                for (int c = 0; c < 2; c++) {
                    float speed = now[c] - p[c];
                    assertTrue(Math.abs(speed) < 0.03f, "at most 3% of the way per frame, was " + speed + " at tick " + tick);
                    assertTrue(Math.abs(speed - v[c]) < 0.006f, "no jerk, speed changed by " + (speed - v[c]) + " at tick " + tick);
                    assertTrue(now[c] > -0.001f && now[c] < 1.001f, "no overshoot");
                    p[c] = now[c]; v[c] = speed;
                }
            }
            if (h.state() == OPENING && h.raise() < 0.97f) slowest++; // both at once: one movement, not two
        }
        assertTrue(slowest > 0, "opening joins in before the phone is fully out");
        assertEquals(STORED, h.state());
    }

    @Test void aHitchDoesNotMakeThePhoneJump() {
        PhoneHold h = new PhoneHold();
        for (int f = 0; f < 200; f++) h.frame(5); // a game with 200 pictures a second
        h.toggleHeld();
        for (int f = 0; f < 30; f++) h.frame(5);
        float before = h.raise();
        h.frame(300);
        assertTrue(h.raise() - before < 0.06f, "goes on from where it was seen last, moved by " + (h.raise() - before));
        PhoneHold slow = new PhoneHold();
        for (int f = 0; f < 100; f++) slow.frame(100); // ten pictures a second are no hitches: just as fast as elsewhere
        slow.toggleHeld();
        for (int f = 0; f < 6; f++) slow.frame(100);
        assertTrue(slow.raise() > 0.9f, "in 0.6 s, was " + slow.raise());
    }

    @Test void goesDownToTheHandWhileThePlayerMovesAndClosesFromThere() {
        PhoneHold h = new PhoneHold();
        h.setMoving(true);
        h.open();
        until(h, OPEN);
        assertEquals(0, h.aside(), "not before it is open");
        run(h, SETTLE);
        assertEquals(1, h.aside(), 0.001);
        h.setMoving(false);
        run(h, SETTLE);
        assertEquals(0, h.aside(), 0.001, "back in front when the player stands still");
        h.setMoving(true);
        run(h, SETTLE);
        h.screenClosed();
        h.setMoving(false);
        for (int i = 0; i < SETTLE; i++) {
            h.tick();
            assertTrue(h.opened() * (1 - h.aside()) < 0.01f, "closing doesn't lift it up first");
        }
        assertEquals(STORED, h.state());
        h.open();
        until(h, OPEN);
        assertEquals(0, h.aside(), "the next time it opens in front again");
    }

    @Test void turnsOnItsSideForAVideoAndBack() {
        PhoneHold h = new PhoneHold();
        h.open();
        until(h, OPEN);
        assertEquals(0, h.turn());
        h.setSideways(true);
        float last = 0;
        int ticks = 0;
        for (; ticks < SETTLE && h.turn() < 0.99f; ticks++) {
            h.tick();
            assertTrue(h.turn() >= last - 1e-4f && h.turn() - last < 0.4f, "one smooth movement");
            last = h.turn();
        }
        assertTrue(ticks > 4 && ticks < 25, "quick, but to be seen (" + ticks + " ticks)");
        run(h, SETTLE);
        assertEquals(1, h.turn(), "and then at rest");
        h.screenClosed();
        until(h, STORED);
        run(h, SETTLE);
        assertEquals(0, h.turn(), "upright the next time, also when it was put away on its side");
    }

    @Test void flatPhoneTakesOverFromTheHeldOne() {
        PhoneHold h = new PhoneHold();
        h.setFlat(true);
        h.open();
        until(h, OPEN);
        run(h, SETTLE);
        assertEquals(0, h.raise(), 0.01, "the 3D phone sinks away behind the flat one");
        h.toggleHeld();
        h.screenClosed();
        until(h, STORED);
    }

    // ---- live screen ----
    record Op(String kind, String text, int color) {}

    static List<Op> paint(ScreenPainter.Snapshot s) {
        List<Op> ops = new ArrayList<>();
        ScreenPainter.paint(s, new ScreenPainter.Canvas() {
            public void rect(float x, float y, float w, float h, int c) { ops.add(new Op("rect", null, c)); }
            public void gradient(float x, float y, float w, float h, int t, int b) { ops.add(new Op("gradient", null, t)); }
            public void text(float x, float y, String t, int c, float scale) { ops.add(new Op("text", t, c)); }
            public float textWidth(String t) { return t.length() * 6; }
        });
        return ops;
    }

    static ScreenPainter.Snapshot snap(ScreenPainter.Mode mode, float wake, float brightness) {
        List<ScreenPainter.Icon> icons = List.of(new ScreenPainter.Icon("M", 0xFF34C759), new ScreenPainter.Icon("N", 0xFFFFCC00));
        return new ScreenPainter.Snapshot(mode, "12:34", "Wed 16 Dec", 0xFF1B2333, 0xFF0B0E14, 0xFF5B8CFF, 0xFFFFFFFF,
                icons, icons, "Messages", "M", 0xFF34C759, "Alex", "Incoming call", true, 3, wake, 1, 0.5f, 0, brightness);
    }

    static boolean hasText(List<Op> ops, String t) { return ops.stream().anyMatch(o -> t.equals(o.text())); }

    @Test void screenShowsThePhoneState() {
        assertTrue(hasText(paint(snap(ScreenPainter.Mode.LOCK, 1, 1)), "12:34"), "lock screen clock");
        List<Op> home = paint(snap(ScreenPainter.Mode.HOME, 1, 1));
        assertTrue(hasText(home, "M") && hasText(home, "N"), "home screen shows the app glyphs");
        assertTrue(hasText(home, "3"), "unread badge");
        assertTrue(hasText(paint(snap(ScreenPainter.Mode.APP, 1, 1)), "Messages"), "current app");
        List<Op> call = paint(snap(ScreenPainter.Mode.CALL, 1, 1));
        assertTrue(hasText(call, "Alex") && hasText(call, "Incoming call"), "call screen");
        assertTrue(hasText(paint(snap(ScreenPainter.Mode.ALWAYS_ON, 1, 1)), "12:34"), "always-on clock");
    }

    @Test void offDimAndScreenOffAnimation() {
        List<Op> off = paint(snap(ScreenPainter.Mode.HOME, 0, 1));
        assertEquals(1, off.size(), "screen off: just black glass");
        assertEquals(0xFF000000, off.get(0).color());
        assertEquals(2, paint(snap(ScreenPainter.Mode.HOME, 0.4f, 1)).size(), "switching off: the picture collapses to a line");
        int bright = paint(snap(ScreenPainter.Mode.LOCK, 1, 1)).stream().filter(o -> "12:34".equals(o.text())).findFirst().orElseThrow().color();
        int dim = paint(snap(ScreenPainter.Mode.LOCK, 1, 0.5f)).stream().filter(o -> "12:34".equals(o.text())).findFirst().orElseThrow().color();
        assertTrue((dim & 0xFF) < (bright & 0xFF), "brightness setting dims the screen");
    }

    @Test void cosmeticsFallBackSafely() {
        assertEquals("classic", PhoneCosmetics.model("nope").id());
        assertEquals("none", PhoneCosmetics.phoneCase("?").id());
        assertEquals(PhoneCosmetics.COLOURS.get(1), PhoneCosmetics.colour(PhoneCosmetics.COLOURS.size() + 1));
        assertEquals("slim", PhoneCosmetics.next(PhoneCosmetics.MODELS, PhoneCosmetics.Model::id, "classic"));
        assertEquals("classic", PhoneCosmetics.next(PhoneCosmetics.MODELS, PhoneCosmetics.Model::id, "rugged"), "wraps around");
    }
}
