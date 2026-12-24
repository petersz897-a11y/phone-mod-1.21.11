package dev.craftphone.hold;

/**
 * Lifecycle of the physical phone: STORED -> TAKING_OUT -> HELD -> OPENING -> OPEN -> CLOSING -> HELD -> PUTTING_AWAY.
 * Pure logic driven by client ticks and commands; {@link HeldPhoneController} turns it into screens and rendering.
 * Whether an OPEN phone is locked or unlocked is the OS's lock state ({@link #describe}).
 *
 * <p>Rules: commands that don't fit the current state are ignored (no stacked animations, never two phone screens);
 * taking out / putting away can be reversed mid-way; {@link #forceStore} always ends in STORED.
 */
public final class PhoneHold {
    public enum State { STORED, TAKING_OUT, HELD, OPENING, OPEN, CLOSING, PUTTING_AWAY }

    /** What the client must do after a tick. */
    public enum Event { NONE, SHOW_SCREEN }

    /** Length of each animation, including a last tick at full progress so its final stretch is drawn rather than skipped. */
    static final int TAKE_OUT_TICKS = 7, OPEN_TICKS = 6, CLOSE_TICKS = 6;

    private State state = State.STORED;
    private float progress = 1, lastProgress = 1;
    private float speed = 1;
    private boolean openWhenHeld, storeAfterClose;

    public State state() { return state; }

    /** Progress 0..1 through the current state, interpolated for rendering. */
    public float progress(float tickDelta) { return lastProgress + (progress - lastProgress) * tickDelta; }

    /** Whether the phone is visible in the player's hand at all. */
    public boolean visible() { return state != State.STORED; }

    /** Animation speed multiplier (0.25..4); 0 means instant (reduced motion). */
    public void setSpeed(float s) { speed = s <= 0 ? 0 : Math.max(0.25f, Math.min(4f, s)); }

    /** Takes the phone out, or puts it away. Reverses a take-out/put-away in progress. */
    public boolean toggleHeld() {
        switch (state) {
            case STORED -> begin(State.TAKING_OUT);
            case HELD -> begin(State.PUTTING_AWAY);
            case TAKING_OUT -> reverse(State.PUTTING_AWAY);
            case PUTTING_AWAY -> reverse(State.TAKING_OUT);
            default -> { return false; } // open or animating open/close: close it first
        }
        openWhenHeld = false;
        storeAfterClose = false;
        return true;
    }

    /** Opens the phone screen; from the pocket it is taken out first and put back after closing. */
    public boolean open() {
        switch (state) {
            case HELD -> begin(State.OPENING);
            case STORED -> { begin(State.TAKING_OUT); openWhenHeld = true; storeAfterClose = true; }
            case TAKING_OUT -> openWhenHeld = true;
            case PUTTING_AWAY -> { reverse(State.TAKING_OUT); openWhenHeld = true; storeAfterClose = true; }
            default -> { return false; }
        }
        return true;
    }

    /** The phone screen went away (closed by the player, Escape, or replaced): animate back into the hand. */
    public boolean screenClosed() {
        if (state != State.OPEN && state != State.OPENING) return false;
        begin(State.CLOSING);
        return true;
    }

    /** The phone screen appeared without going through {@link #open} (e.g. from a notification): just follow it. */
    public void screenShown() {
        state = State.OPEN;
        progress = lastProgress = 1;
        openWhenHeld = false;
    }

    /** Death, disconnect, world change: no animation, nothing left on screen. */
    public void forceStore() {
        state = State.STORED;
        progress = lastProgress = 1;
        openWhenHeld = storeAfterClose = false;
    }

    public Event tick() {
        lastProgress = progress;
        int ticks = switch (state) {
            case TAKING_OUT, PUTTING_AWAY -> TAKE_OUT_TICKS;
            case OPENING -> OPEN_TICKS;
            case CLOSING -> CLOSE_TICKS;
            default -> 0;
        };
        if (ticks == 0) return Event.NONE;
        if (progress < 1 && speed > 0) {
            progress = Math.min(1, progress + speed / (ticks - 1));
            return Event.NONE;
        }
        return switch (state) {
            case TAKING_OUT -> {
                settle(State.HELD);
                if (openWhenHeld) { openWhenHeld = false; begin(State.OPENING); }
                yield Event.NONE;
            }
            case OPENING -> { settle(State.OPEN); yield Event.SHOW_SCREEN; }
            case CLOSING -> {
                settle(State.HELD);
                if (storeAfterClose) { storeAfterClose = false; begin(State.PUTTING_AWAY); }
                yield Event.NONE;
            }
            case PUTTING_AWAY -> { settle(State.STORED); yield Event.NONE; }
            default -> Event.NONE;
        };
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

    private void begin(State s) { state = s; progress = lastProgress = 0; }
    private void settle(State s) { state = s; progress = lastProgress = 1; }
    private void reverse(State s) { state = s; progress = lastProgress = 1 - progress; }
}
