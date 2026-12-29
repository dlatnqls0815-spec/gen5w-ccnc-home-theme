package io.github.k8home.bridge.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/** Session authentication token (Wi-Fi TCP upgrade) and short art-hash helper. */
public final class SessionToken {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final SecureRandom RNG = new SecureRandom();

    private SessionToken() {}

    /** Returns a 64-character lowercase hex token (256 bits of entropy). */
    public static String generateHex() {
        byte[] raw = new byte[32];
        RNG.nextBytes(raw);
        return toHex(raw, raw.length);
    }

    /** Constant-time string comparison for token verification. */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length() || a.length() == 0) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    /** First 16 hex chars of SHA-256 for compact artwork cache keys. */
    public static String sha256ShortHex(byte[] data) {
        if (data == null || data.length == 0) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            return toHex(digest, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String toHex(byte[] raw, int count) {
        char[] out = new char[count * 2];
        for (int i = 0; i < count; i++) {
            int v = raw[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }
}
