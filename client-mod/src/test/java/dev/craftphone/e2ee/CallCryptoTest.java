package dev.craftphone.e2ee;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CallCryptoTest {
    private static final byte[] OPUS = {10, 20, 30, 40, 50, 60, 70, 80};
    private final MlsKeys.Device alice = MlsKeys.newDevice(1, "a"), bob = MlsKeys.newDevice(2, "b"), carol = MlsKeys.newDevice(3, "c");
    private MlsGroup a, b;
    private long now = 1000;

    @BeforeEach void group() {
        MlsKeys.Package p = MlsKeys.newPackage(bob);
        MlsGroup.Commit c = MlsGroup.create(new byte[]{1}, alice).commit(List.of(p.publicBytes()), List.of());
        a = c.next();
        b = MlsGroup.join(c.welcome(), bob, p);
    }

    private CallCrypto call(MlsGroup g, String id) { CallCrypto c = new CallCrypto(() -> now); c.update(new CallKeys(g, 1, id)); return c; }

    @Test void theOtherSideHearsItAndTheRelayDoesNot() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[] f = ca.seal(7, OPUS);
        assertArrayEquals(OPUS, cb.open(1, 7, f));
        assertFalse(java.util.HexFormat.of().formatHex(f).contains(java.util.HexFormat.of().formatHex(OPUS)));
        assertNull(call(b, "43").open(1, 7, f), "keys of another call");
        assertNull(call(b, "42").open(3, 7, f), "claimed to be from someone else");
        assertNull(call(b, "42").open(1, 8, f), "relay changed the position");
    }

    @Test void tamperedReplayedAndTruncatedFramesAreDropped() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[] f = ca.seal(0, OPUS);
        for (int i = 0; i < f.length; i++) { byte[] bad = f.clone(); bad[i] ^= 1; assertNull(cb.open(1, 0, bad), "byte " + i); }
        for (int n = 0; n < f.length; n++) assertNull(cb.open(1, 0, java.util.Arrays.copyOf(f, n)));
        assertArrayEquals(OPUS, cb.open(1, 0, f));
        assertNull(cb.open(1, 0, f), "replay");
    }

    @Test void lossAndReorderingAreFineButOldFramesAreNot() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[][] f = new byte[200][];
        for (int i = 0; i < f.length; i++) f[i] = ca.seal(i, OPUS);
        assertNotNull(cb.open(1, 5, f[5]));
        assertNotNull(cb.open(1, 3, f[3]), "late but inside the window");
        assertNull(cb.open(1, 3, f[3]));
        assertNotNull(cb.open(1, 199, f[199]), "a long gap");
        assertNotNull(cb.open(1, 150, f[150]));
        assertNull(cb.open(1, 100, f[100]), "older than the window");
    }

    @Test void anotherGroupWithTheSameNumbersReplacesTheKeys() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        MlsKeys.Device alice = MlsKeys.newDevice(1, "a2"), bob = MlsKeys.newDevice(2, "b2");
        MlsKeys.Package p = MlsKeys.newPackage(bob);
        MlsGroup.Commit c = MlsGroup.create(new byte[]{9}, alice).commit(List.of(p.publicBytes()), List.of());
        assertEquals(a.epoch(), c.next().epoch());
        ca.update(new CallKeys(c.next(), 1, "42")); // the server was restored and counts from the start again
        assertNull(cb.open(1, 0, ca.seal(0, OPUS)), "no longer the old keys");
    }

    @Test void afterClearNothingIsSentOrHeardUntilThereAreKeysAgain() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[] f = ca.seal(0, OPUS);
        ca.clear();
        cb.clear();
        assertFalse(ca.ready());
        assertNull(ca.seal(1, OPUS));
        assertNull(cb.open(1, 0, f));
        ca.update(new CallKeys(a, 1, "42"));
        cb.update(new CallKeys(b, 1, "42"));
        assertArrayEquals(OPUS, cb.open(1, 1, ca.seal(1, OPUS)));
    }

    @Test void aNonceIsNeverUsedTwice() {
        Set<String> used = new HashSet<>();
        for (int restart = 0; restart < 20; restart++) { // each start counts from zero again
            CallCrypto ca = call(a, "42");
            for (int i = 0; i < 500; i++) {
                SFrame.Header h = SFrame.header(ca.seal(i & 0xFFFF, OPUS));
                assertTrue(used.add(h.kid() + ":" + h.ctr()), "key id and counter repeated");
            }
        }
    }

    @Test void aReconnectTakesANewKeyIdAndTheCallGoesOn() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[] before = ca.seal(1, OPUS), last = ca.seal(2, OPUS);
        assertArrayEquals(OPUS, cb.open(1, 1, before));
        ca.renew();
        byte[] after = ca.seal(3, OPUS);
        assertNotEquals(SFrame.header(before).kid(), SFrame.header(after).kid());
        assertEquals(SFrame.header(after).kid(), ca.keyId());
        assertEquals(2, SFrame.header(after).ctr(), "the counter does not start over");
        assertArrayEquals(OPUS, cb.open(1, 3, after));
        assertArrayEquals(OPUS, cb.open(1, 2, last), "still on its way");
        assertNull(cb.open(1, 1, before), "a replay from before the reconnect");
        CallCrypto none = new CallCrypto();
        none.renew();
        assertNull(none.seal(0, OPUS), "a reconnect without keys sends nothing");
    }

    @Test void removedMembersAreCutOffAndOthersKeepTalkingThroughTheChange() {
        CallCrypto ca = call(a, "42"), cb = call(b, "42");
        byte[] before = ca.seal(1, OPUS);
        MlsKeys.Package p = MlsKeys.newPackage(carol);
        MlsGroup.Commit add = a.commit(List.of(p.publicBytes()), List.of());
        CallCrypto cc = call(MlsGroup.join(add.welcome(), carol, p), "42");
        ca.update(new CallKeys(add.next(), 1, "42"));
        cb.update(new CallKeys(b.apply(add.message()), 1, "42"));
        assertNull(cc.open(1, 1, before), "a new member cannot hear what was said before");
        assertArrayEquals(OPUS, cb.open(1, 1, before), "a frame that was on its way still plays");
        assertArrayEquals(OPUS, cc.open(1, 2, ca.seal(2, OPUS)));
        byte[] late = cb.seal(9, OPUS);
        MlsGroup.Commit rem = add.next().commit(List.of(), List.of(1)); // removes Bob
        ca.update(new CallKeys(rem.next(), 1, "42"));
        assertNull(cb.open(1, 3, ca.seal(3, OPUS)), "a removed member hears nothing more");
        assertNull(ca.open(2, 9, late), "and is not heard either");
        byte[] c2 = cc.seal(4, OPUS);
        now += CallCrypto.KEEP_PREVIOUS_MS + 1;
        assertNull(ca.open(3, 4, c2), "old keys are forgotten");
    }

    @Test void videoSignalsAreSignedAndBoundToTheCall() {
        CallKeys ka = new CallKeys(a, 1, "42"), kb = new CallKeys(b, 1, "42");
        String sealed = ka.sealSignal(alice, 2, "offer", "a=fingerprint:sha-256 AB:CD");
        assertFalse(sealed.contains("fingerprint"));
        assertEquals("a=fingerprint:sha-256 AB:CD", kb.openSignal(1, 2, "offer", sealed));
        assertThrows(E2eeException.class, () -> kb.openSignal(1, 2, "answer", sealed));
        assertThrows(E2eeException.class, () -> kb.openSignal(3, 2, "offer", sealed));
        assertThrows(E2eeException.class, () -> new CallKeys(b, 1, "43").openSignal(1, 2, "offer", sealed));
        // Another member of the group cannot speak for Alice, although they share the encryption key.
        String forged = kb.sealSignal(new MlsKeys.Device(1, "a", bob.signaturePrivate(), bob.signaturePublic()), 1, 0, 2, "offer", "a=fingerprint:sha-256 EE:EE");
        assertThrows(E2eeException.class, () -> kb.openSignal(1, 2, "offer", forged));
        assertThrows(E2eeException.class, () -> kb.openSignal(1, 2, "offer", "{\"plain\":true}"));
    }
}
