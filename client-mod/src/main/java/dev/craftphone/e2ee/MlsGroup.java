package dev.craftphone.e2ee;

import org.bouncycastle.mls.TreeKEM.LeafIndex;
import org.bouncycastle.mls.TreeKEM.LeafNode;
import org.bouncycastle.mls.TreeKEM.LeafNodeSource;
import org.bouncycastle.mls.codec.AuthenticatedContent;
import org.bouncycastle.mls.codec.ContentType;
import org.bouncycastle.mls.codec.MLSInputStream;
import org.bouncycastle.mls.codec.MLSMessage;
import org.bouncycastle.mls.codec.MLSOutputStream;
import org.bouncycastle.mls.codec.Proposal;
import org.bouncycastle.mls.codec.WireFormat;
import org.bouncycastle.mls.crypto.Secret;
import org.bouncycastle.mls.protocol.Group;
import org.bouncycastle.util.Arrays;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One MLS group (RFC 9420) as seen by this device, on top of Bouncy Castle's {@link Group}. It adds what the library
 * leaves to the application: the sender of a message, signature checks on every leaf when joining, saving and
 * restoring, and that a failed operation leaves the group as it was.
 */
final class MlsGroup {
    /** Bouncy Castle's cipher suites are shared objects that keep state between calls, so all MLS work takes one lock. */
    static final Object LOCK = new Object();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int PAD_TO = 128; // hides the exact length of short messages

    record Member(int leaf, long userId, String deviceId, byte[] signatureKey) {}
    record Opened(Member sender, byte[] data) {}
    /** A commit to send. {@code next} becomes the group only once the server has accepted {@code message}. */
    record Commit(byte[] message, byte[] welcome, MlsGroup next) {}

    private interface Step<T> { T run() throws Exception; }

    private Group g;

    private MlsGroup(Group g) { this.g = g; }

    private static <T> T guard(String what, Step<T> step) {
        synchronized (LOCK) {
            try { return step.run(); }
            catch (E2eeException e) { throw e; }
            catch (Exception e) { throw new E2eeException(what, e); } // the library also reports bad input as unchecked exceptions
        }
    }

    static MlsGroup create(byte[] groupId, MlsKeys.Device me) {
        return guard("Could not create the encrypted group", () -> {
            var leaf = MlsKeys.SUITE.getHPKE().generatePrivateKey();
            return new MlsGroup(new Group(groupId, MlsKeys.SUITE, leaf, me.signaturePrivate(), MlsKeys.leaf(me, leaf), List.of()));
        });
    }

    private static MLSMessage welcome(byte[] welcome) throws Exception {
        MLSMessage m = (MLSMessage) MLSInputStream.decode(welcome, MLSMessage.class);
        if (m.wireFormat != WireFormat.mls_welcome) throw new E2eeException("Not an invitation");
        return m;
    }

    /** Which of our key packages a welcome was made for, or null when it is not for this device. */
    static MlsKeys.Package packageFor(byte[] welcome, List<MlsKeys.Package> packages) {
        return guard("The invitation to the encrypted group is not valid", () -> {
            MLSMessage m = welcome(welcome);
            for (MlsKeys.Package p : packages) if (m.welcome.find(MlsKeys.decode(p.publicBytes())) >= 0) return p;
            return null;
        });
    }

    static MlsGroup join(byte[] welcome, MlsKeys.Device me, MlsKeys.Package p) {
        return guard("The invitation to the encrypted group is not valid", () -> {
            Group g = new Group(p.initPrivate(), MlsKeys.SUITE.getHPKE().deserializePrivateKey(p.leafPrivate(), null), me.signaturePrivate(),
                    MlsKeys.decode(p.publicBytes()), welcome(welcome).welcome, null, Map.of(), Map.of());
            verifyLeaves(g);
            return new MlsGroup(g);
        });
    }

    /** Bouncy Castle checks the tree hashes of a welcome but not each leaf's signature, which RFC 9420 12.4.3.1 requires. */
    private static void verifyLeaves(Group g) throws Exception {
        for (int i = 0; i < g.getTree().getSize().leafCount(); i++) {
            LeafNode leaf = g.getTree().getLeafNode(new LeafIndex(i));
            if (leaf == null) continue;
            boolean fromPackage = leaf.getSource() == LeafNodeSource.KEY_PACKAGE;
            if (!leaf.verify(MlsKeys.SUITE, leaf.toBeSigned(fromPackage ? null : g.getGroupID(), fromPackage ? -1 : i)))
                throw new E2eeException("The encrypted group contains a forged member");
        }
    }

    /** Adds and removes devices. Always mixes in fresh key material, so every commit rotates all group keys. */
    Commit commit(List<byte[]> addPackages, List<Integer> removeLeaves) {
        return guard("Could not change the encrypted group", () -> {
            List<Proposal> proposals = new ArrayList<>();
            for (int leaf : removeLeaves) proposals.add(Proposal.remove(new LeafIndex(leaf)));
            for (byte[] p : addPackages) proposals.add(Proposal.add(MlsKeys.decode(p)));
            byte[] leafSecret = new byte[MlsKeys.SUITE.getKDF().getHashLength()];
            RANDOM.nextBytes(leafSecret);
            // On a copy: deriving the next epoch's keys wipes secrets this epoch still needs if the commit loses the race.
            Group.GroupWithMessage r = MlsState.copy(g).commit(new Secret(leafSecret), new Group.CommitOptions(proposals, true, true, null),
                    new Group.MessageOptions(true, new byte[0], 0), new Group.CommitParameters(Group.NORMAL_COMMIT_PARAMS));
            byte[] welcome = null;
            if (!addPackages.isEmpty()) {
                MLSMessage w = new MLSMessage(WireFormat.mls_welcome);
                w.welcome = r.message.welcome;
                welcome = MLSOutputStream.encode(w);
            }
            return new Commit(MLSOutputStream.encode(r.message), welcome, new MlsGroup(r.group));
        });
    }

    /** Another member's commit: returns the group in its next epoch and leaves this one unchanged. */
    MlsGroup apply(byte[] commit) {
        return guard("A change to the encrypted group could not be verified", () -> {
            Group next = MlsState.copy(g).handle(commit, null);
            if (next == null) throw new E2eeException("Not a group change");
            return new MlsGroup(next);
        });
    }

    byte[] encrypt(byte[] plain, byte[] context) {
        return guard("Could not encrypt", () -> MLSOutputStream.encode(g.protect(context, plain, PAD_TO - plain.length % PAD_TO)));
    }

    /** Decrypts, checks the sender's signature and that the message was made for this context. Each message opens once. */
    Opened decrypt(byte[] message, byte[] context) {
        return guard("The message could not be decrypted", () -> {
            // On a copy: a forged message changes the stored key for the genuine one inside the library.
            Group work = MlsState.copy(g);
            MLSMessage m = (MLSMessage) MLSInputStream.decode(message, MLSMessage.class);
            if (m.wireFormat != WireFormat.mls_private_message || m.getEpoch() != g.getEpoch()) throw new E2eeException("The message is not for the current group keys");
            AuthenticatedContent auth = MlsState.unprotect(work, m);
            var content = auth.getContent();
            if (content.getContentType() != ContentType.APPLICATION || !Arrays.areEqual(content.getGroupID(), g.getGroupID())
                    || !Arrays.constantTimeAreEqual(content.getAuthenticated_data(), context)) throw new E2eeException("The message was made for something else");
            Member sender = member(content.getSender().getSender().value());
            g = work;
            return new Opened(sender, content.getContentBytes());
        });
    }

    private Member member(int leaf) {
        MlsKeys.Claim c = MlsKeys.claim(g.getTree().getLeafNode(new LeafIndex(leaf)));
        return new Member(leaf, c.userId(), c.deviceId(), c.signatureKey());
    }

    List<Member> members() {
        return guard("The encrypted group could not be read", () -> {
            List<Member> out = new ArrayList<>();
            for (int i = 0; i < g.getTree().getSize().leafCount(); i++) if (g.getTree().getLeafNode(new LeafIndex(i)) != null) out.add(member(i));
            return List.copyOf(out);
        });
    }

    int myLeaf() { return g.getIndex().value(); }
    long epoch() { return g.getEpoch(); }
    byte[] id() { return g.getGroupID().clone(); }

    /** A secret only the devices in this epoch can compute (RFC 9420 section 8.5). */
    byte[] export(String label, byte[] context, int length) {
        return guard("Could not derive keys", () -> g.getKeySchedule().MLSExporter(label, context, length));
    }

    /** All secrets of the group: only ever written through {@link SecretFile}. */
    byte[] save() { return guard("Could not save the encrypted group", () -> MlsState.save(g)); }

    static MlsGroup restore(byte[] saved) { return guard("The saved encrypted group is damaged", () -> new MlsGroup(MlsState.restore(saved))); }
}
