package com.passatb7.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Shared E2E AES-256-GCM + PBKDF2-HMAC-SHA256 crypto and auth token helper
 * for Passat B7 Headunit and Phone Companion.
 */
public final class SharedCrypto {
    private static final SecureRandom RNG = new SecureRandom();
    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int PBKDF2_ITERS = 15000;
    private static final int KEY_BITS = 256;

    // Small bounded LRU cache so PBKDF2 runs once per secret/purpose instead of every packet.
    private static final Map<String, byte[]> KDF_CACHE = new LinkedHashMap<String, byte[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > 16;
        }
    };

    private SharedCrypto() {}

    /** Generates a 130-bit entropy pairing key (26 Crockford-like base32 chars). */
    public static String generatePairingKey() {
        StringBuilder sb = new StringBuilder("PB7-");
        for (int i = 0; i < 24; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(CHARS.charAt(RNG.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    public static String randomHex(int byteLen) {
        byte[] b = new byte[Math.max(1, byteLen)];
        RNG.nextBytes(b);
        return toHex(b, b.length);
    }

    public static String topicPrefix(String secret) {
        String s = secret == null ? "" : secret.trim();
        byte[] derived = pbkdf2Cached(s, "pb7_topic_v2_salt");
        return "pb7/v2/" + toHex(derived, 12);
    }

    public static String httpAuthToken(String secret) {
        String s = secret == null ? "" : secret.trim();
        if (s.isEmpty()) return "";
        try {
            byte[] k = pbkdf2Cached(s, "pb7_http_auth_v2");
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(k, "HmacSHA256"));
            byte[] out = mac.doFinal("passatb7-local-api-v2".getBytes(StandardCharsets.UTF_8));
            return toHex(out, out.length);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] ba = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(ba, bb);
    }

    private static SecretKeySpec deriveKey(String secret, String purpose) {
        String s = secret == null ? "" : secret.trim();
        String p = (purpose == null || purpose.isEmpty()) ? "default" : purpose;
        return new SecretKeySpec(pbkdf2Cached(s, "pb7_aes_v2:" + p), "AES");
    }

    public static byte[] encrypt(String secret, byte[] plain) throws Exception {
        return encrypt(secret, "default", plain);
    }

    public static byte[] encrypt(String secret, String aad, byte[] plain) throws Exception {
        String tag = (aad == null || aad.isEmpty()) ? "default" : aad;
        byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, deriveKey(secret, tag), new GCMParameterSpec(128, iv));
        c.updateAAD(tag.getBytes(StandardCharsets.UTF_8));
        byte[] enc = c.doFinal(plain);
        byte[] out = new byte[12 + enc.length];
        System.arraycopy(iv, 0, out, 0, 12);
        System.arraycopy(enc, 0, out, 12, enc.length);
        return out;
    }

    public static byte[] decrypt(String secret, byte[] blob) throws Exception {
        return decrypt(secret, "default", blob);
    }

    public static byte[] decrypt(String secret, String aad, byte[] blob) throws Exception {
        if (blob == null || blob.length < 28) return null;
        String tag = (aad == null || aad.isEmpty()) ? "default" : aad;
        byte[] iv = new byte[12];
        System.arraycopy(blob, 0, iv, 0, 12);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, deriveKey(secret, tag), new GCMParameterSpec(128, iv));
        c.updateAAD(tag.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(blob, 12, blob.length - 12);
    }

    private static byte[] pbkdf2Cached(String secret, String saltStr) {
        String cacheKey = saltStr + "\u0000" + secret;
        synchronized (KDF_CACHE) {
            byte[] hit = KDF_CACHE.get(cacheKey);
            if (hit != null) return hit;
        }
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    secret.toCharArray(),
                    saltStr.getBytes(StandardCharsets.UTF_8),
                    PBKDF2_ITERS,
                    KEY_BITS);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] key = skf.generateSecret(spec).getEncoded();
            spec.clearPassword();
            synchronized (KDF_CACHE) {
                KDF_CACHE.put(cacheKey, key);
            }
            return key;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    private static String toHex(byte[] data, int maxBytes) {
        int n = Math.min(data.length, maxBytes);
        StringBuilder sb = new StringBuilder(n * 2);
        for (int i = 0; i < n; i++) {
            int v = data[i] & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
