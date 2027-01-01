package dev.craftphone.hold;

/**
 * Lifecycle of the physical phone: STORED -> TAKING_OUT -> HELD -> OPENING -> OPEN -> CLOSING -> HELD -> PUTTING_AWAY.
 * Pure logic driven by client ticks, frames and commands; {@link HeldPhoneController} turns it into screens and rendering.
 * Whether an OPEN phone is locked or unlocked is the OS's lock state ({@link #describe}).
 *
 * <p>Two springs carry the picture: {@link #raise} (pocket to hand) and {@link #open} (hand to in front of the camera).
 * They overlap and can turn around at any moment without a jump; the states only decide where they are heading.
 * They move with the frames ({@link #frame}), not with the clock: after a hitch the phone goes on from where it was seen last.
 *
 * <p>Rules: commands that don't fit the current state are ignored (no stacked animations, never two phone screens);
 * {@link #forceStore} always ends in STORED.
 */
public final class PhoneHold {
    public enum State { STORED, TAKING_OUT, HELD, OPENING, OPEN, CLOSING, PUTTING_AWAY }

    /** What the client must do after a tick. */
    public enum Event { NONE, SHOW_SCREEN }

    /** When a motion counts as done, and when the next one may already join in. */
    private static final double DONE = 0.03, GONE = 0.01, SHOW = 0.85, OVERLAP = 0.5, OVERLAP_BACK = 0.75;

    private static final double AT_REST = 0.0005;
    private final Spring raise = new Spring(0.38), open = new Spring(0.42), turn = new Spring(0.38), aside = new Spring(0.34);
    private State state = State.STORED;
    private float speed = 1;
    private boolean openWhenHeld, storeAfterClose, flat, sideways, moving;

    private static final double TICK_MS = 50, LONGEST_USUAL_MS = 100, HITCH = 2; // a frame this many times longer than usual is a hitch
    private static final int UNSEEN_TICKS = 5;
    private double usualMs = 16;
    private int unseenTicks = UNSEEN_TICKS;

    public State state() { return state; }

    /** 0 in the pocket, 1 in the hand (or further up). */
    public float raise() { return (float) raise.now(); }

    /** 0 in the hand, 1 in front of the camera. */
    public float opened() { return (float) open.now(); }

    /** 0 upright, 1 on its side for a video that fills the screen. */
    public float turn() { return (float) turn.now(); }

    /** 0 where {@link #opened} says, 1 back down at the place in the hand, still open. */
    public float aside() { return (float) aside.now(); }

    /** Whether the player walks or looks around with the open phone: then it is held out of the way. */
    public void setMoving(boolean m) { moving = m; }

    /** Whether the open phone is to lie on its side. */
    public void setSideways(boolean s) { sideways = s; }

    /** Whether the phone is visible in the player's hand at all. */
    public boolean visible() { return state != State.STORED; }

    /** Animation speed multiplier (0.25..4); 0 means instant (reduced motion). */
    public void setSpeed(float s) { speed = s <= 0 ? 0 : Math.max(0.25f, Math.min(4f, s)); }

    /** True while the open phone is the flat 2D one: the 3D phone then sinks out of view instead of staying in front. */
    public void setFlat(boolean f) { flat = f; }

    /** Takes the phone out, or puts it away. Reverses a take-out/put-away in progress. */
    public boolean toggleHeld() {
        switch (state) {
            case STORED, PUTTING_AWAY -> state = State.TAKING_OUT;
            case HELD, TAKING_OUT -> state = State.PUTTING_AWAY;
            default -> { return false; } // open or animating open/close: close it first
        }
        openWhenHeld = false;
        storeAfterClose = false;
        return true;
    }

    /** Opens the phone screen; from the pocket it is taken out first and put back after closing. */
    public boolean open() {
        switch (state) {
            case HELD, CLOSING -> state = State.OPENING;
            case STORED, PUTTING_AWAY -> { state = State.TAKING_OUT; openWhenHeld = true; storeAfterClose = true; }
            case TAKING_OUT -> openWhenHeld = true;
            default -> { return false; }
        }
        return true;
    }

    /** The phone screen went away (closed by the player, Escape, or replaced): animate back into the hand. */
    public boolean screenClosed() {
        if (state != State.OPEN && state != State.OPENING) return false;
        state = State.CLOSING;
        return true;
    }

    /** The phone screen appeared without going through {@link #open} (e.g. from a notification): just follow it. */
    public void screenShown() {
        state = State.OPEN;
        openWhenHeld = false;
    }

    /** Death, disconnect, world change: no animation, nothing left on screen. */
    public void forceStore() {
        state = State.STORED;
        raise.snap(0);
        open.snap(0);
        turn.snap(0);
        aside.snap(0);
        openWhenHeld = storeAfterClose = false;
    }

    /** The next picture is about to be drawn, this long after the last one: the phone moves on. */
    public void frame(double ms) {
        double step = Math.min(ms, HITCH * usualMs);
        usualMs += (Math.min(ms, LONGEST_USUAL_MS) - usualMs) * 0.1;
        unseenTicks = 0;
        move(step / TICK_MS);
    }

    private void move(double ticks) {
        double time = speed * ticks;
        if (speed > 0 && time <= 0) return;
        boolean up = state != State.STORED && state != State.PUTTING_AWAY && !(state == State.OPEN && flat);
        raise.tick(up ? 1 : 0, time);
        open.tick(state == State.OPENING || state == State.OPEN ? 1 : 0, time);
        if (open.now() < AT_REST) aside.snap(0);
        else if (state == State.OPEN || state == State.OPENING) aside.tick(state == State.OPEN && moving ? 1 : 0, time);
        // else it stays: closed down there, the phone is where it belongs already
        int side = state == State.OPEN && sideways ? 1 : 0;
        turn.tick(side, time);
        if (turn.settled(AT_REST)) turn.snap(side); // a spring alone comes ever closer without arriving
    }

    public Event tick() {
        if (++unseenTicks > UNSEEN_TICKS) move(1); // nothing is being drawn, as in a minimised window: go on all the same
        switch (state) {
            case TAKING_OUT -> {
                if (openWhenHeld && raise.now() > OVERLAP) { openWhenHeld = false; state = State.OPENING; }
                else if (!openWhenHeld && raise.now() > 1 - DONE) state = State.HELD;
            }
            case OPENING -> { if (open.now() > SHOW) { state = State.OPEN; return Event.SHOW_SCREEN; } }
            case CLOSING -> {
                if (storeAfterClose && open.now() < OVERLAP_BACK) { storeAfterClose = false; state = State.PUTTING_AWAY; }
                else if (open.now() < DONE) state = State.HELD;
            }
            case PUTTING_AWAY -> { if (raise.now() < GONE) state = State.STORED; } // long out of view; the springs run out softly
            default -> {}
        }
        return Event.NONE;
    }

    /** The eight user-facing states, with OPEN split by the OS lock. */
    public String describe(boolean locked) {
        return switch (state) {
            case STORED -> "Stored";
            case TAKING_OUT -> "Being taken out";
            case HELD -> "Held";
            case OPENING -> "Opening";
            case OPEN -> locked ? "Locked" : "Unlocked and active";
            case CLOSING -> "Closing";
            case PUTTING_AWAY -> "Being put away";
        };
    }
}
