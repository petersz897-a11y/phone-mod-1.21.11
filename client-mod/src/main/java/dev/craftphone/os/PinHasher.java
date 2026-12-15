package dev.craftphone.os;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/** PBKDF2 for the local lock-screen PIN. The PIN never leaves the computer. */
public final class PinHasher {
    private static final int ITERATIONS = 120_000;
    private PinHasher() {}

    public static String newSalt() {
        byte[] s = new byte[16];
        new SecureRandom().nextBytes(s);
        return Base64.getEncoder().encodeToString(s);
    }

    public static String hash(String pin, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), Base64.getDecoder().decode(salt), ITERATIONS, 256);
            byte[] out = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 unavailable", e);
        }
    }

    public static boolean matches(String pin, String salt, String expected) {
        if (salt == null || expected == null) return false;
        return MessageDigest.isEqual(hash(pin, salt).getBytes(), expected.getBytes());
    }

    public static boolean validPin(String pin) { return pin != null && pin.matches("\\d{4,8}"); }
}
