package dev.craftphone.e2ee;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;

/** Sixty digits two people compare to be sure nobody sits in between. Built like Signal's numeric fingerprint, over all devices of both. */
final class SafetyNumber {
    private static final int ITERATIONS = 5200, GROUPS = 6;

    private SafetyNumber() {}

    static String of(long userA, List<byte[]> keysA, long userB, List<byte[]> keysB) {
        String a = half(userA, keysA), b = half(userB, keysB);
        return userA < userB ? a + " " + b : b + " " + a;
    }

    private static String half(long user, List<byte[]> keys) {
        try {
            List<byte[]> sorted = keys.stream().sorted(Arrays::compareUnsigned).toList();
            ByteBuffer all = ByteBuffer.allocate(sorted.stream().mapToInt(k -> k.length).sum());
            sorted.forEach(all::put);
            MessageDigest sha = MessageDigest.getInstance("SHA-512");
            sha.update(new byte[]{0, 0}); // format version
            sha.update(all.array());
            byte[] h = sha.digest(ByteBuffer.allocate(8).putLong(user).array());
            for (int i = 1; i < ITERATIONS; i++) { sha.update(h); h = sha.digest(all.array()); }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < GROUPS; i++) {
                int n = new BigInteger(1, Arrays.copyOfRange(h, i * 5, i * 5 + 5)).mod(BigInteger.valueOf(100_000)).intValue();
                out.append(i == 0 ? "" : " ").append(String.format("%05d", n));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
