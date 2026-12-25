package dev.craftphone.voice;

import java.nio.ByteBuffer;

/** Puts together a WebSocket message that arrives in pieces, as happens on a shaky connection. One per socket. */
public final class MessageParts {
    /** Far above any sound packet; a server can't fill the memory with a message that never ends. */
    static final int MAX = 64 * 1024;

    private ByteBuffer parts;
    private boolean tooLong;

    /** The whole message, or null while more is to come (and for a message that is too long). */
    public ByteBuffer add(ByteBuffer data, boolean last) {
        if (parts == null && last && !tooLong) return data; // nearly always
        int before = parts == null ? 0 : parts.remaining();
        tooLong |= before + data.remaining() > MAX;
        ByteBuffer joined = tooLong ? null : ByteBuffer.allocate(before + data.remaining());
        if (joined != null) {
            if (parts != null) joined.put(parts);
            joined.put(data).flip();
        }
        parts = last ? null : joined;
        tooLong &= !last;
        return last ? joined : null;
    }
}
