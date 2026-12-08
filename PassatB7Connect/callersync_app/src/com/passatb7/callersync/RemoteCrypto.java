package com.passatb7.callersync;

import com.passatb7.shared.SharedCrypto;

public final class RemoteCrypto {
    private RemoteCrypto() {}

    public static String generatePairingKey() { return SharedCrypto.generatePairingKey(); }
    public static String randomHex(int byteLen) { return SharedCrypto.randomHex(byteLen); }
    public static String topicPrefix(String secret) { return SharedCrypto.topicPrefix(secret); }
    public static String httpAuthToken(String secret) { return SharedCrypto.httpAuthToken(secret); }
    public static boolean constantTimeEquals(String a, String b) { return SharedCrypto.constantTimeEquals(a, b); }
    public static byte[] encrypt(String secret, byte[] plain) throws Exception { return SharedCrypto.encrypt(secret, plain); }
    public static byte[] encrypt(String secret, String aad, byte[] plain) throws Exception { return SharedCrypto.encrypt(secret, aad, plain); }
    public static byte[] decrypt(String secret, byte[] blob) throws Exception { return SharedCrypto.decrypt(secret, blob); }
    public static byte[] decrypt(String secret, String aad, byte[] blob) throws Exception { return SharedCrypto.decrypt(secret, aad, blob); }
}
