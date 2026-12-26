package dev.craftphone.browser;

/**
 * Tells a page that plays something from one that stands still, by how often its picture changes. A blinking cursor is
 * about two pictures a second; a video, even on a slow computer that redraws the phone rarely, is more.
 */
final class Motion {
    private static final int PICTURES = 4;
    private static final long WINDOW_MS = 1000;

    private long since;
    private int count;

    /** Call for every new picture; true while the page is moving. */
    boolean picture(long now) {
        if (now - since > WINDOW_MS) { since = now; count = 0; }
        return ++count >= PICTURES;
    }
}
