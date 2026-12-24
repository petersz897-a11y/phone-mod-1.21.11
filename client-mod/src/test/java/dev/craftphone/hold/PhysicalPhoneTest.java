package dev.craftphone.hold;

import dev.craftphone.render.ScreenPainter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.craftphone.hold.PhoneHold.State.*;
import static org.junit.jupiter.api.Assertions.*;

class PhysicalPhoneTest {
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
        assertTrue(h.progress(1) < 0.5f, "animation starts at the pocket");
        run(h, PhoneHold.TAKE_OUT_TICKS);
        assertEquals(HELD, h.state());
        assertTrue(h.open());
        assertEquals(OPENING, h.state());
        assertFalse(h.open(), "a second open while opening is ignored");
        assertFalse(h.toggleHeld(), "can't put it away mid-opening");
        assertEquals(PhoneHold.Event.SHOW_SCREEN, run(h, PhoneHold.OPEN_TICKS), "the screen is shown exactly when opening ends");
        assertEquals(OPEN, h.state());
        assertEquals("Unlocked and active", h.describe(false));
        assertEquals("Locked", h.describe(true));
        assertFalse(h.open(), "never two phone screens");
        assertTrue(h.screenClosed());
        assertEquals(CLOSING, h.state());
        run(h, PhoneHold.CLOSE_TICKS);
        assertEquals(HELD, h.state(), "closing returns the phone to the hand");
        assertTrue(h.toggleHeld());
        assertEquals(PUTTING_AWAY, h.state());
        run(h, PhoneHold.TAKE_OUT_TICKS);
        assertEquals(STORED, h.state());
    }

    @Test void openingFromThePocketPutsItBackAfterwards() {
        PhoneHold h = new PhoneHold();
        assertTrue(h.open());
        assertEquals(TAKING_OUT, h.state());
        assertEquals(PhoneHold.Event.SHOW_SCREEN, run(h, PhoneHold.TAKE_OUT_TICKS + PhoneHold.OPEN_TICKS));
        h.screenClosed();
        run(h, PhoneHold.CLOSE_TICKS + PhoneHold.TAKE_OUT_TICKS);
        assertEquals(STORED, h.state());
    }

    @Test void reversesMidwayAndRepeatedInputDoesNotStack() {
        PhoneHold h = new PhoneHold();
        h.toggleHeld();
        run(h, 2);
        float out = h.progress(1);
        assertTrue(h.toggleHeld(), "changing your mind reverses the animation");
        assertEquals(PUTTING_AWAY, h.state());
        assertEquals(1 - out, h.progress(1), 1e-6, "from where it was, no jump");
        h.toggleHeld();
        h.toggleHeld();
        h.toggleHeld();
        run(h, 20);
        assertTrue(h.state() == STORED || h.state() == HELD, "always settles");
    }

    @Test void forceStoreAndExternalScreenStayConsistent() {
        PhoneHold h = new PhoneHold();
        h.open();
        run(h, 3);
        h.forceStore(); // death or disconnect mid-animation
        assertEquals(STORED, h.state());
        assertEquals(PhoneHold.Event.NONE, run(h, 20), "nothing pops up later");
        h.screenShown(); // phone screen appeared some other way
        assertEquals(OPEN, h.state());
        assertTrue(h.screenClosed());
        h.setSpeed(0); // reduced motion: instant
        assertEquals(PhoneHold.Event.NONE, h.tick());
        assertEquals(HELD, h.state());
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

    @Test void animationsReachTheirEndBeforeTheStateChanges() {
        PhoneHold h = new PhoneHold();
        h.toggleHeld();
        float drawn = 0;
        while (h.state() == TAKING_OUT) { drawn = h.progress(1); h.tick(); }
        assertEquals(1, drawn, 1e-6, "no jump at the end");
        h.setSpeed(0);
        h.open();
        assertEquals(PhoneHold.Event.SHOW_SCREEN, h.tick(), "reduced motion opens at once");
    }
}
