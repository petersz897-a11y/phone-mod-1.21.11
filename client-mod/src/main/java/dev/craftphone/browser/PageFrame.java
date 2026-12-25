package dev.craftphone.browser;

import java.nio.ByteBuffer;

/** One finished picture of a page, RGBA. Whoever takes it must call {@link #close}, which also lets the next one come. */
record PageFrame(int tab, int seq, int w, int h, ByteBuffer pixels, Runnable done) implements AutoCloseable {
    @Override public void close() { done.run(); }
}
