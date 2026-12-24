package dev.craftphone.e2ee;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/** RFC 9605 Appendix C, cipher suite 4. The expected values only come out if header, HKDF, nonce and AEAD are all right. */
class SFrameTest {
    private static final HexFormat HEX = HexFormat.of();

    @Test void matchesTheRfcTestVector() {
        SFrame k = new SFrame(HEX.parseHex("000102030405060708090a0b0c0d0e0f"), 0x123);
        byte[] meta = "IETF SFrame WG".getBytes(StandardCharsets.UTF_8), pt = "draft-ietf-sframe-enc".getBytes(StandardCharsets.UTF_8);
        byte[] ct = k.seal(0x4567, meta, pt);
        assertEquals("9901234567b7412c2513a1b66dbb48841bbaf17f598751176ad847681a69c6d0b091c07018ce4adb34eb", HEX.formatHex(ct));
        assertArrayEquals(pt, k.open(SFrame.header(ct), meta, ct));
    }

    @Test void headersMatchTheRfc() {
        String[][] v = {{"0", "0", "00"}, {"0", "255", "08ff"}, {"0", "256", "090100"}, {"7", "0", "70"}, {"8", "0", "8008"}, {"255", "255", "88ffff"},
                {"-1", "0", "f0ffffffffffffffff"}, {"-1", "-1", "ffffffffffffffffffffffffffffffffff"}};
        for (String[] x : v) {
            byte[] h = SFrame.encode(Long.parseLong(x[0]), Long.parseLong(x[1]));
            assertEquals(x[2], HEX.formatHex(h));
            assertEquals(new SFrame.Header(Long.parseLong(x[0]), Long.parseLong(x[1]), h.length), SFrame.header(h));
        }
        assertThrows(E2eeException.class, () -> SFrame.header(new byte[0]));
        assertThrows(E2eeException.class, () -> SFrame.header(HEX.parseHex("ff01")));
    }
}
