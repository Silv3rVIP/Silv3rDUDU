package com.passatb7.headunit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end AES-256-GCM encryption + SHA-256 anonymous topic derivation
 * for Mobile 4G/5G Cloud Relay (zero plaintext telemetry or camera frames on broker).
 */
public final class RemoteCrypto {
    private static final SecureRandom RNG = new SecureRandom();
    private static final String CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private RemoteCrypto() {}

    public static String generatePairingKey() {
        StringBuilder sb = new StringBuilder("PB7-");
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(CHARS.charAt(RNG.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    public static String topicPrefix(String secret) {
        String s = secret == null ? "" : secret.trim();
        byte[] hash = sha256(("pb7_topic_v1:" + s).getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder("pb7/v1/");
        for (int i = 0; i < 12; i++) {
            hex.append(String.format("%02x", hash[i] & 0xFF));
        }
        return hex.toString();
    }

    private static SecretKeySpec deriveKey(String secret) {
        String s = secret == null ? "" : secret.trim();
        byte[] keyBytes = sha256(("pb7_aes_v1:" + s).getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(keyBytes, "AES");
    }

    public static byte[] encrypt(String secret, byte[] plain) throws Exception {
        byte[] iv = new byte[12];
        RNG.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, deriveKey(secret), new GCMParameterSpec(128, iv));
        byte[] enc = c.doFinal(plain);
        byte[] out = new byte[12 + enc.length];
        System.arraycopy(iv, 0, out, 0, 12);
        System.arraycopy(enc, 0, out, 12, enc.length);
        return out;
    }

    public static byte[] decrypt(String secret, byte[] blob) throws Exception {
        if (blob == null || blob.length < 28) return null;
        byte[] iv = new byte[12];
        System.arraycopy(blob, 0, iv, 0, 12);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, deriveKey(secret), new GCMParameterSpec(128, iv));
        return c.doFinal(blob, 12, blob.length - 12);
    }

    private static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }
}
