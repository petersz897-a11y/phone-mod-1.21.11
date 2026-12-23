package dev.craftphone.e2ee;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MlsGroupTest {
    private static final byte[] GID = "cp1:7:test".getBytes(StandardCharsets.UTF_8);
    private static final byte[] AAD = {1, 2, 3};

    /** A device with one key package, as another device would get it from the server. */
    private record Dev(MlsKeys.Device keys, MlsKeys.Package pkg) {
        static Dev of(long user, String device) {
            MlsKeys.Device d = MlsKeys.newDevice(user, device);
            return new Dev(d, MlsKeys.newPackage(d));
        }
        MlsGroup join(byte[] welcome) { return MlsGroup.join(welcome, keys, pkg); }
    }

    private static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String open(MlsGroup g, byte[] ct) { return new String(g.decrypt(ct, AAD).data(), StandardCharsets.UTF_8); }

    private final Dev alice = Dev.of(1, "a1"), bob = Dev.of(2, "b1"), carol = Dev.of(3, "c1");

    @Test void twoPartiesReadEachOtherAndSeeWhoSentIt() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c.next(), b = bob.join(c.welcome());

        byte[] ct = a.encrypt(b("hello bob"), AAD);
        MlsGroup.Opened got = b.decrypt(ct, AAD);
        assertEquals("hello bob", new String(got.data(), StandardCharsets.UTF_8));
        assertEquals(1, got.sender().userId());
        assertEquals("a1", got.sender().deviceId());
        assertEquals("hi alice", open(a, b.encrypt(b("hi alice"), AAD)));
        assertFalse(new String(ct, StandardCharsets.ISO_8859_1).contains("hello bob"));
        assertArrayEquals(a.export("x", b("ctx"), 32), b.export("x", b("ctx"), 32));
    }

    @Test void addingAndRemovingRotatesTheKeys() {
        MlsGroup.Commit c1 = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c1.next(), b = bob.join(c1.welcome());
        byte[] beforeCarol = a.encrypt(b("before carol"), AAD);
        byte[] epoch1 = a.export("x", new byte[0], 32);
        assertEquals("before carol", open(b, beforeCarol));

        MlsGroup.Commit c2 = b.commit(List.of(carol.pkg.publicBytes()), List.of());
        a = a.apply(c2.message());
        b = c2.next();
        MlsGroup c = carol.join(c2.welcome());
        assertFalse(java.util.Arrays.equals(epoch1, a.export("x", new byte[0], 32)));
        assertThrows(E2eeException.class, () -> c.decrypt(beforeCarol, AAD), "a new member must not read earlier messages");
        assertEquals("all three", open(c, a.encrypt(b("all three"), AAD)));

        // Bob is removed by Alice: he cannot follow the commit or read anything after it.
        int bobLeaf = a.members().stream().filter(m -> m.userId() == 2).findFirst().orElseThrow().leaf();
        MlsGroup.Commit c3 = a.commit(List.of(), List.of(bobLeaf));
        MlsGroup carol2 = c.apply(c3.message());
        byte[] after = c3.next().encrypt(b("without bob"), AAD);
        assertEquals("without bob", open(carol2, after));
        MlsGroup bobOld = b;
        assertThrows(E2eeException.class, () -> bobOld.apply(c3.message()));
        assertThrows(E2eeException.class, () -> bobOld.decrypt(after, AAD));
        assertEquals(List.of(1L, 3L), carol2.members().stream().map(MlsGroup.Member::userId).toList());
    }

    @Test void tamperedReplayedAndMisboundMessagesAreRejectedAndDoNotBreakTheGroup() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c.next(), b = bob.join(c.welcome());
        byte[] ct = a.encrypt(b("pay 5 emeralds"), AAD);
        for (int i = 0; i < ct.length; i += 7) {
            byte[] bad = ct.clone();
            bad[i] ^= 1;
            assertThrows(E2eeException.class, () -> b.decrypt(bad, AAD), "flipped byte " + i);
        }
        assertThrows(E2eeException.class, () -> b.decrypt(ct, new byte[]{9}), "other context");
        assertEquals("pay 5 emeralds", open(b, ct), "the genuine message still opens after failed forgeries");
        assertThrows(E2eeException.class, () -> b.decrypt(ct, AAD), "replay");
    }

    @Test void reorderedAndMissingMessagesStillOpen() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c.next(), b = bob.join(c.welcome());
        byte[] m1 = a.encrypt(b("1"), AAD), m2 = a.encrypt(b("2"), AAD), lost = a.encrypt(b("3"), AAD), m4 = a.encrypt(b("4"), AAD);
        assertNotNull(lost);
        assertEquals("4", open(b, m4));
        assertEquals("1", open(b, m1));
        MlsGroup restarted = MlsGroup.restore(b.save()); // skipped keys survive a restart
        assertEquals("2", open(restarted, m2));
        assertThrows(E2eeException.class, () -> restarted.decrypt(m4, AAD));
    }

    @Test void stateSurvivesRestartAtEveryStepAndNeverReusesAKey() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = MlsGroup.restore(c.next().save()), b = MlsGroup.restore(bob.join(c.welcome()).save());
        for (int i = 0; i < 5; i++) {
            byte[] ct = a.encrypt(b("from a " + i), AAD);
            a = MlsGroup.restore(a.save());
            assertEquals("from a " + i, open(b, ct)); // a reused generation would be refused as a replay
            b = MlsGroup.restore(b.save());
            byte[] back = b.encrypt(b("from b " + i), AAD);
            b = MlsGroup.restore(b.save());
            assertEquals("from b " + i, open(a, back));
        }
        // Commits in both directions, a joiner and a removal, each on restored state.
        MlsGroup.Commit add = b.commit(List.of(carol.pkg.publicBytes()), List.of());
        a = MlsGroup.restore(MlsGroup.restore(a.save()).apply(add.message()).save());
        b = MlsGroup.restore(add.next().save());
        MlsGroup cc = MlsGroup.restore(carol.join(add.welcome()).save());
        assertEquals("x", open(cc, a.encrypt(b("x"), AAD)));
        MlsGroup.Commit upd = cc.commit(List.of(), List.of());
        a = MlsGroup.restore(a.apply(upd.message()).save());
        b = MlsGroup.restore(b.apply(upd.message()).save());
        MlsGroup.Commit rem = a.commit(List.of(), List.of(b.myLeaf()));
        cc = MlsGroup.restore(MlsGroup.restore(upd.next().save()).apply(rem.message()).save());
        assertEquals("y", open(cc, MlsGroup.restore(rem.next().save()).encrypt(b("y"), AAD)));
        assertArrayEquals(rem.next().export("l", new byte[0], 32), cc.export("l", new byte[0], 32));
    }

    @Test void savedStateCannotOpenMessagesThatWereAlreadyRead() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c.next(), b = bob.join(c.welcome());
        byte[] ct = a.encrypt(b("already read"), AAD);
        open(b, ct);
        assertThrows(E2eeException.class, () -> MlsGroup.restore(b.save()).decrypt(ct, AAD), "the receiver's file");
        assertThrows(E2eeException.class, () -> MlsGroup.restore(a.save()).decrypt(ct, AAD), "the sender's file");
        int size = a.save().length; // the library keeps every key we sent with; the file must not
        for (int i = 0; i < 5; i++) a.encrypt(b("more"), AAD);
        assertEquals(size, a.save().length);
    }

    @Test void aMemberCannotPretendThatSomeoneElsesDeviceIsInTheGroup() throws Exception {
        // Mallory puts a device they control in the group and relabels it with Carol's name and public key.
        Dev mallory = Dev.of(9, "m1"), puppet = Dev.of(9, "m2");
        MlsGroup evil = MlsGroup.create(GID, mallory.keys).commit(List.of(puppet.pkg.publicBytes()), List.of()).next();
        var raw = MlsGroup.class.getDeclaredField("g");
        raw.setAccessible(true);
        var forged = ((org.bouncycastle.mls.protocol.Group) raw.get(evil)).getTree().getLeafNode(new org.bouncycastle.mls.TreeKEM.LeafIndex(1));
        var real = MlsKeys.decode(carol.pkg.publicBytes()).getLeafNode();
        for (String f : List.of("signature_key", "credential")) {
            var field = forged.getClass().getDeclaredField(f);
            field.setAccessible(true);
            field.set(forged, field.get(real));
        }
        MlsGroup.Commit c = evil.commit(List.of(bob.pkg.publicBytes()), List.of());
        assertEquals(3, c.next().members().get(1).userId(), "the forgery itself worked");
        E2eeException e = assertThrows(E2eeException.class, () -> bob.join(c.welcome()));
        assertTrue(e.getMessage().contains("forged"), e.getMessage());
    }

    @Test void aGroupOfFiftyDevicesStaysQuick() {
        List<Dev> devs = java.util.stream.LongStream.rangeClosed(10, 58).mapToObj(i -> Dev.of(i, "d")).toList();
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(devs.stream().map(d -> d.pkg.publicBytes()).toList(), List.of());
        MlsGroup a = c.next(), last = devs.getLast().join(c.welcome());
        long t = System.nanoTime();
        for (int i = 0; i < 20; i++) assertEquals("m" + i, open(last, a.encrypt(b("m" + i), AAD)));
        long ms = (System.nanoTime() - t) / 1_000_000;
        System.out.println("50 devices: 20 messages in " + ms + " ms, state " + last.save().length + " bytes, welcome " + c.welcome().length + " bytes");
        MlsGroup.Commit out = a.commit(List.of(), List.of(3));
        assertEquals("ok", open(last.apply(out.message()), out.next().encrypt(b("ok"), AAD)));
        assertTrue(ms < 5000, ms + " ms");
    }

    @Test void concurrentCommitsTheLoserFollowsTheWinner() {
        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        MlsGroup a = c.next(), b = bob.join(c.welcome());
        MlsGroup.Commit fromA = a.commit(List.of(carol.pkg.publicBytes()), List.of());
        MlsGroup.Commit fromB = b.commit(List.of(), List.of());
        // The server accepts Bob's commit first. Alice drops hers, follows, and commits again on the new epoch.
        assertThrows(E2eeException.class, () -> fromA.next().apply(fromB.message()), "a fork cannot take the other side's commit");
        MlsGroup a2 = a.apply(fromB.message());
        MlsGroup.Commit retry = a2.commit(List.of(carol.pkg.publicBytes()), List.of());
        MlsGroup b2 = fromB.next().apply(retry.message());
        assertEquals("joined", open(b2, retry.next().encrypt(b("joined"), AAD)));
        assertEquals("joined", open(carol.join(retry.welcome()), retry.next().encrypt(b("joined"), AAD)));
        assertThrows(E2eeException.class, () -> b2.apply(fromA.message()), "an old epoch's commit is refused");
    }

    @Test void forgedKeyPackagesAndWelcomesAreRejected() {
        byte[] kp = bob.pkg.publicBytes().clone();
        kp[kp.length - 1] ^= 1; // signature
        assertThrows(E2eeException.class, () -> MlsKeys.parse(kp));
        assertThrows(E2eeException.class, () -> MlsGroup.create(GID, alice.keys).commit(List.of(kp), List.of()));
        assertThrows(E2eeException.class, () -> MlsKeys.parse(new byte[]{1, 2, 3}));

        MlsGroup.Commit c = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of());
        assertThrows(E2eeException.class, () -> carol.join(c.welcome()), "a welcome for somebody else");
        for (int i = 5; i < c.welcome().length; i += 97) {
            byte[] bad = c.welcome().clone();
            bad[i] ^= 1;
            assertThrows(E2eeException.class, () -> bob.join(bad));
        }
        assertEquals(2, MlsKeys.parse(bob.pkg.publicBytes()).userId());
    }

    @Test void damagedStateIsRefusedWithoutLeakingIt() {
        byte[] saved = MlsGroup.create(GID, alice.keys).commit(List.of(bob.pkg.publicBytes()), List.of()).next().save();
        E2eeException e = assertThrows(E2eeException.class, () -> MlsGroup.restore(java.util.Arrays.copyOf(saved, saved.length / 2)));
        assertFalse(e.getMessage().contains(java.util.HexFormat.of().formatHex(saved, 40, 60)));
    }
}
