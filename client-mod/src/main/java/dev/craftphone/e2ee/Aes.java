package dev.craftphone.e2ee;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;

/** AES-GCM with a 128-bit tag from the JDK. Callers must never use a nonce twice with one key. */
final class Aes {
    static final int NONCE = 12, TAG = 16;

    private Aes() {}

    static byte[] seal(byte[] key, byte[] nonce, byte[] aad, byte[] plain) { return run(Cipher.ENCRYPT_MODE, key, nonce, aad, plain, 0); }

    static byte[] open(byte[] key, byte[] nonce, byte[] aad, byte[] in, int offset) { return run(Cipher.DECRYPT_MODE, key, nonce, aad, in, offset); }

    private static byte[] run(int mode, byte[] key, byte[] nonce, byte[] aad, byte[] in, int offset) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG * 8, nonce));
            c.updateAAD(aad);
            return c.doFinal(in, offset, in.length - offset);
        } catch (AEADBadTagException e) {
            throw new E2eeException("The data was changed or the key is wrong");
        } catch (GeneralSecurityException e) {
            throw new E2eeException("Encryption failed", e);
        }
    }
}
