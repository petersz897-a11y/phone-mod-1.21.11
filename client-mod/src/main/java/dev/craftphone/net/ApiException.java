package dev.craftphone.net;

/** Error returned by the server or by the network, in the shape of the API's error envelope. Status 0: no answer. */
public final class ApiException extends RuntimeException {
    public final int status;
    public final String code;

    /** No answer, or one that a later try may change: the same request can be sent again. */
    public boolean temporary() { return status == 0 || status == 408 || status == 429 || status >= 500; }

    public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
}
