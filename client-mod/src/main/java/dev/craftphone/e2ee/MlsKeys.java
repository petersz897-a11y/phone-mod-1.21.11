package dev.craftphone.e2ee;

import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.mls.TreeKEM.LeafNode;
import org.bouncycastle.mls.TreeKEM.LifeTime;
import org.bouncycastle.mls.codec.Capabilities;
import org.bouncycastle.mls.codec.Credential;
import org.bouncycastle.mls.codec.CredentialType;
import org.bouncycastle.mls.codec.KeyPackage;
import org.bouncycastle.mls.codec.MLSInputStream;
import org.bouncycastle.mls.codec.MLSOutputStream;
import org.bouncycastle.mls.crypto.MlsCipherSuite;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** A device's long-term signature key and its key packages (RFC 9420), created with Bouncy Castle. */
final class MlsKeys {
    /** X25519, AES-128-GCM, SHA-256, Ed25519: the suite every MLS implementation must support. */
    static final MlsCipherSuite SUITE = MlsCipherSuite.BCMLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;

    /** This device: who it belongs to and its private signature key. */
    record Device(long userId, String deviceId, byte[] signaturePrivate, byte[] signaturePublic) {
        @Override public String toString() { return "Device[" + userId + ":" + deviceId + "]"; } // never the key
    }
    /** A key package and the private keys that open a welcome made with it. */
    record Package(byte[] publicBytes, byte[] initPrivate, byte[] leafPrivate) {
        @Override public String toString() { return "Package"; } // never the keys
    }
    /** What a verified key package or group leaf says about its device. */
    record Claim(long userId, String deviceId, byte[] signatureKey) {}

    private MlsKeys() {}

    static Device newDevice(long userId, String deviceId) {
        synchronized (MlsGroup.LOCK) {
            AsymmetricCipherKeyPair k = SUITE.generateSignatureKeyPair();
            return new Device(userId, deviceId, SUITE.serializeSignaturePrivateKey(k.getPrivate()), SUITE.serializeSignaturePublicKey(k.getPublic()));
        }
    }

    static Package newPackage(Device d) {
        synchronized (MlsGroup.LOCK) {
            try {
                AsymmetricCipherKeyPair init = SUITE.getHPKE().generatePrivateKey(), leaf = SUITE.getHPKE().generatePrivateKey();
                KeyPackage kp = new KeyPackage(SUITE, SUITE.getHPKE().serializePublicKey(init.getPublic()), leaf(d, leaf), List.of(), d.signaturePrivate());
                return new Package(MLSOutputStream.encode(kp), SUITE.getHPKE().serializePrivateKey(init.getPrivate()), SUITE.getHPKE().serializePrivateKey(leaf.getPrivate()));
            } catch (Exception e) {
                throw new E2eeException("Could not create a key package", e);
            }
        }
    }

    static LeafNode leaf(Device d, AsymmetricCipherKeyPair leaf) throws Exception {
        byte[] identity = (d.userId() + ":" + d.deviceId()).getBytes(StandardCharsets.UTF_8);
        return new LeafNode(SUITE, SUITE.getHPKE().serializePublicKey(leaf.getPublic()), d.signaturePublic(), Credential.forBasic(identity),
                new Capabilities(), new LifeTime(), List.of(), d.signaturePrivate());
    }

    /** Checks a key package from the server (suite, signatures, credential) and returns whose it is. */
    static Claim parse(byte[] publicBytes) {
        synchronized (MlsGroup.LOCK) { return claim(decode(publicBytes).getLeafNode()); }
    }

    static KeyPackage decode(byte[] publicBytes) {
        try {
            KeyPackage kp = (KeyPackage) MLSInputStream.decode(publicBytes, KeyPackage.class);
            if (kp.getSuite().getSuiteID() != SUITE.getSuiteID() || !kp.verify()) throw new E2eeException("A key package has an invalid signature");
            return kp;
        } catch (E2eeException e) {
            throw e;
        } catch (Exception e) {
            throw new E2eeException("A key package could not be read", e);
        }
    }

    static Claim claim(LeafNode leaf) {
        if (leaf.getCredential().getCredentialType() != CredentialType.basic) throw new E2eeException("Unknown kind of identity");
        String[] id = new String(leaf.getCredential().getIdentity(), StandardCharsets.UTF_8).split(":", 2);
        try { return new Claim(Long.parseLong(id[0]), id[1], leaf.getSignatureKey().clone()); }
        catch (RuntimeException e) { throw new E2eeException("Unknown kind of identity"); }
    }
}
