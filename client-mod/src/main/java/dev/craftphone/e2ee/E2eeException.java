package dev.craftphone.e2ee;

/** An encryption step that failed. Messages never contain keys or plaintext, so they can be logged and shown. */
public final class E2eeException extends RuntimeException {
    public E2eeException(String message) { super(message); }
    public E2eeException(String message, Throwable cause) { super(message + " (" + cause.getClass().getSimpleName() + ")"); }
}
