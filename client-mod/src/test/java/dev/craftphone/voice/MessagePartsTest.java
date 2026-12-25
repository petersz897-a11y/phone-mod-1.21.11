package dev.craftphone.voice;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MessagePartsTest {
    private final MessageParts parts = new MessageParts();

    private static ByteBuffer bytes(int... v) {
        ByteBuffer b = ByteBuffer.allocate(v.length);
        for (int i : v) b.put((byte) i);
        return b.flip();
    }

    private static byte[] read(ByteBuffer b) {
        byte[] all = new byte[b.remaining()];
        b.get(all);
        return all;
    }

    @Test void aWholeMessagePassesThrough() {
        assertArrayEquals(new byte[]{1, 2}, read(parts.add(bytes(1, 2), true)));
    }

    @Test void piecesBecomeOneMessageAndTheNextStartsAfresh() {
        assertNull(parts.add(bytes(1), false));
        assertNull(parts.add(bytes(), false));
        assertNull(parts.add(bytes(2, 3), false));
        assertArrayEquals(new byte[]{1, 2, 3, 4}, read(parts.add(bytes(4), true)));
        assertArrayEquals(new byte[]{9}, read(parts.add(bytes(9), true)));
    }

    @Test void anEndlessMessageIsDroppedAndTheNextOneArrives() {
        for (int i = 0; i < 5; i++) assertNull(parts.add(ByteBuffer.allocate(MessageParts.MAX / 2), false));
        assertNull(parts.add(bytes(1), true));
        assertArrayEquals(new byte[]{7}, read(parts.add(bytes(7), true)));
    }
}
