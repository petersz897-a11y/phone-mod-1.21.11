package dev.craftphone.os;

/** The growing wait after wrong PINs. It belongs to the phone, not to the lock screen: opening the phone again must not end it. */
public final class PinGuard {
    private static final int FREE_TRIES = 5;
    private static final long WAIT_MILLIS = 30_000;
    private int failures;
    private long until;

    public boolean waiting(long now) { return now < until; }
    public long secondsLeft(long now) { return Math.max(0, (until - now + 999) / 1000); }

    public void wrong(long now) {
        failures++;
        if (failures >= FREE_TRIES) until = now + WAIT_MILLIS * (failures - FREE_TRIES + 1);
    }

    public void right() { failures = 0; until = 0; }
}
