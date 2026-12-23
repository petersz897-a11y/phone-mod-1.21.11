package dev.craftphone.e2ee;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SafetyNumberTest {
    private final byte[] a = MlsKeys.newDevice(1, "a").signaturePublic(), a2 = MlsKeys.newDevice(1, "a2").signaturePublic(), b = MlsKeys.newDevice(2, "b").signaturePublic();

    @Test void bothSidesSeeTheSameNumberInAnyOrder() {
        String n = SafetyNumber.of(1, List.of(a, a2), 2, List.of(b));
        assertEquals(n, SafetyNumber.of(2, List.of(b), 1, List.of(a2, a)));
        assertTrue(n.matches("(\\d{5} ){11}\\d{5}"), n);
    }

    @Test void anyOtherKeyChangesIt() {
        String n = SafetyNumber.of(1, List.of(a), 2, List.of(b));
        assertNotEquals(n, SafetyNumber.of(1, List.of(a2), 2, List.of(b)));
        assertNotEquals(n, SafetyNumber.of(1, List.of(a, a2), 2, List.of(b)));
        assertNotEquals(n, SafetyNumber.of(1, List.of(a), 3, List.of(b)));
    }
}
