package dev.craftphone.e2ee;

import org.bouncycastle.mls.GroupKeySet;
import org.bouncycastle.mls.KeyGeneration;
import org.bouncycastle.mls.KeyScheduleEpoch;
import org.bouncycastle.mls.TranscriptHash;
import org.bouncycastle.mls.TreeKEM.LeafIndex;
import org.bouncycastle.mls.TreeKEM.NodeIndex;
import org.bouncycastle.mls.TreeKEM.TreeKEMPrivateKey;
import org.bouncycastle.mls.TreeKEM.TreeKEMPublicKey;
import org.bouncycastle.mls.codec.AuthenticatedContent;
import org.bouncycastle.mls.codec.MLSInputStream;
import org.bouncycastle.mls.codec.MLSMessage;
import org.bouncycastle.mls.codec.MLSOutputStream;
import org.bouncycastle.mls.crypto.Secret;
import org.bouncycastle.mls.protocol.Group;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Saves and restores a Bouncy Castle MLS group. The library (1.87) has no way to do this, so this reads and sets its
 * private fields; no cryptography happens here. The version is pinned in build.gradle, and MlsGroupTest restores
 * after every step, so a library change that breaks this fails the build. Secrets no longer needed (used message
 * keys, the epoch's root secret, our own sending keys) are left out on purpose.
 */
final class MlsState {
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 8 << 20;
    // shortcut: at most this many keys of skipped messages per sender; older skipped messages stay unreadable.
    private static final int MAX_SKIPPED = 64;
    private static final String[] SECRETS = {"initSecret", "senderDataSecret", "exporterSecret", "confirmationKey", "membershipKey", "resumptionPSK", "epochAuthenticator", "externalSecret"};
    private static final String[] RATCHETS = {"handshakeRatchets", "applicationRatchets"};

    private MlsState() {}

    static Group copy(Group g) throws Exception { return restore(save(g)); }

    // ---- save ----

    static byte[] save(Group g) throws Exception {
        if (!g.getExtensions().isEmpty() || !((List<?>) get(g, "pendingProposals")).isEmpty()) throw new E2eeException("This kind of group is not supported");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        out.writeLong(g.getEpoch());
        out.writeInt(g.getIndex().value());
        put(out, g.getGroupID());
        put(out, (byte[]) get(g, "identitySk"));
        TranscriptHash t = (TranscriptHash) get(g, "transcriptHash");
        put(out, t.getConfirmed());
        put(out, t.getInterim());
        put(out, MLSOutputStream.encode(g.getTree()));
        for (String s : SECRETS) put(out, ((Secret) get(g.getKeySchedule(), s)).value());
        saveTreeKeys(out, (TreeKEMPrivateKey) get(g, "treePriv"));
        saveMessageKeys(out, (GroupKeySet) get(g, "keys"), g.getIndex());
        return bytes.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static void saveTreeKeys(DataOutputStream out, TreeKEMPrivateKey priv) throws Exception {
        var paths = (Map<NodeIndex, Secret>) get(priv, "pathSecrets");
        out.writeInt(paths.size());
        for (var e : paths.entrySet()) { out.writeLong(e.getKey().value()); put(out, e.getValue().value()); }
        var keys = (Map<NodeIndex, org.bouncycastle.crypto.AsymmetricCipherKeyPair>) get(priv, "privateKeyCache");
        out.writeInt(keys.size());
        for (var e : keys.entrySet()) { out.writeLong(e.getKey().value()); put(out, MlsKeys.SUITE.getHPKE().serializePrivateKey(e.getValue().getPrivate())); }
    }

    @SuppressWarnings("unchecked")
    private static void saveMessageKeys(DataOutputStream out, GroupKeySet keys, LeafIndex me) throws Exception {
        // A leaf that already has ratchets is left out: its secret could derive message keys that were already used.
        var unused = new HashMap<>(keys.secretTree.secrets);
        for (LeafIndex used : ((Map<LeafIndex, ?>) get(keys, "applicationRatchets")).keySet()) unused.remove(new NodeIndex(used));
        out.writeInt(unused.size());
        for (var e : unused.entrySet()) { out.writeLong(e.getKey().value()); put(out, e.getValue().value()); }
        for (String kind : RATCHETS) {
            var ratchets = (Map<LeafIndex, GroupKeySet.HashRatchet>) get(keys, kind);
            out.writeInt(ratchets.size());
            for (var e : ratchets.entrySet()) {
                out.writeInt(e.getKey().value());
                out.writeInt((int) get(e.getValue(), "nextGeneration"));
                put(out, ((Secret) get(e.getValue(), "nextSecret")).value());
                var skipped = new TreeMap<>((Map<Integer, KeyGeneration>) get(e.getValue(), "cache"));
                if (e.getKey().equals(me)) skipped.clear();
                while (skipped.size() > MAX_SKIPPED) skipped.pollFirstEntry();
                out.writeInt(skipped.size());
                for (KeyGeneration k : skipped.values()) { out.writeInt(k.generation); put(out, k.key); put(out, k.nonce); }
            }
        }
    }

    // ---- restore ----

    static Group restore(byte[] saved) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(saved));
        if (in.readInt() != VERSION) throw new E2eeException("The saved encrypted group has an unknown format");
        long epoch = in.readLong();
        LeafIndex index = new LeafIndex(in.readInt());
        Group g = new Group();
        set(g, "epoch", epoch);
        set(g, "index", index);
        set(g, "suite", MlsKeys.SUITE);
        set(g, "groupID", take(in));
        set(g, "identitySk", take(in));
        set(g, "transcriptHash", new TranscriptHash(MlsKeys.SUITE, take(in), take(in)));
        TreeKEMPublicKey tree = (TreeKEMPublicKey) MLSInputStream.decode(take(in), TreeKEMPublicKey.class);
        tree.setSuite(MlsKeys.SUITE);
        tree.setHashAll();
        set(g, "tree", tree);
        Secret[] s = new Secret[SECRETS.length];
        for (int i = 0; i < s.length; i++) s[i] = new Secret(take(in));
        Secret none = new Secret(new byte[0]);
        set(g, "keySchedule", new KeyScheduleEpoch(MlsKeys.SUITE, s[0], s[1], s[2], s[3], s[4], s[5], s[6], none, s[7],
                MlsKeys.SUITE.getHPKE().deriveKeyPair(s[7].value()), null, none));
        set(g, "treePriv", takeTreeKeys(in, index));
        set(g, "keys", takeMessageKeys(in, tree));
        set(g, "extensions", new ArrayList<>());
        set(g, "pendingProposals", new ArrayList<>());
        set(g, "externalPSKs", new HashMap<>());
        set(g, "resumptionPSKs", new HashMap<>());
        if (in.read() != -1) throw new IOException("trailing data");
        return g;
    }

    private static TreeKEMPrivateKey takeTreeKeys(DataInputStream in, LeafIndex index) throws Exception {
        TreeKEMPrivateKey priv = new TreeKEMPrivateKey(MlsKeys.SUITE, index);
        for (int n = in.readInt(); n > 0; n--) priv.insertPathSecret(new NodeIndex(in.readLong()), new Secret(take(in)));
        for (int n = in.readInt(); n > 0; n--) priv.insertPrivateKey(new NodeIndex(in.readLong()), MlsKeys.SUITE.getHPKE().deserializePrivateKey(take(in), null));
        return priv;
    }

    @SuppressWarnings("unchecked")
    private static GroupKeySet takeMessageKeys(DataInputStream in, TreeKEMPublicKey tree) throws Exception {
        GroupKeySet keys = new GroupKeySet(MlsKeys.SUITE, tree.getSize(), Secret.zero(MlsKeys.SUITE));
        keys.secretTree.secrets.clear(); // drops the placeholder root
        for (int n = in.readInt(); n > 0; n--) keys.secretTree.secrets.put(new NodeIndex(in.readLong()), new Secret(take(in)));
        Constructor<GroupKeySet.HashRatchet> make = GroupKeySet.HashRatchet.class.getDeclaredConstructor(GroupKeySet.class, Secret.class);
        make.setAccessible(true);
        for (String kind : RATCHETS) {
            var ratchets = (Map<LeafIndex, GroupKeySet.HashRatchet>) get(keys, kind);
            for (int n = in.readInt(); n > 0; n--) {
                LeafIndex leaf = new LeafIndex(in.readInt());
                int next = in.readInt();
                GroupKeySet.HashRatchet r = make.newInstance(keys, new Secret(take(in)));
                set(r, "nextGeneration", next);
                var cache = (Map<Integer, KeyGeneration>) get(r, "cache");
                for (int k = in.readInt(); k > 0; k--) { int gen = in.readInt(); cache.put(gen, new KeyGeneration(gen, new Secret(take(in)), new Secret(take(in)))); }
                ratchets.put(leaf, r);
            }
        }
        return keys;
    }

    // ---- the library's own checks, which it only offers without telling who sent the message ----

    static AuthenticatedContent unprotect(Group g, MLSMessage m) throws Exception {
        AuthenticatedContent auth = (AuthenticatedContent) call(g, "unprotectToContentAuth", MLSMessage.class, m);
        if (!(boolean) call(g, "verifyAuth", AuthenticatedContent.class, auth)) throw new E2eeException("The sender's signature is not valid");
        return auth;
    }

    private static Object call(Group g, String name, Class<?> type, Object arg) throws Exception {
        Method m = Group.class.getDeclaredMethod(name, type);
        m.setAccessible(true);
        try { return m.invoke(g, arg); }
        catch (InvocationTargetException e) { throw e.getCause() instanceof Exception x ? x : e; }
    }

    private static Field field(Object o, String name) throws NoSuchFieldException {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object get(Object o, String name) throws ReflectiveOperationException { return field(o, name).get(o); }
    private static void set(Object o, String name, Object value) throws ReflectiveOperationException { field(o, name).set(o, value); }

    private static void put(DataOutputStream out, byte[] b) throws IOException { out.writeInt(b.length); out.write(b); }

    private static byte[] take(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_BYTES || n > in.available()) throw new IOException("bad length");
        return in.readNBytes(n);
    }
}
