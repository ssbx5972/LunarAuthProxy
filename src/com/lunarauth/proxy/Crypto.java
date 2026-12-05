package com.lunarauth.proxy;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;

public final class Crypto {
    private Crypto() {
    }

    public static PublicKey parseRsaPublicKey(byte[] der) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }

    /** Minecraft 用的是 PKCS#1 v1.5。 */
    public static byte[] rsaEncrypt(PublicKey key, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        return cipher.doFinal(data);
    }

    /**
     * Mojang 的 server hash：SHA-1 之后按“有符号大整数”转十六进制。
     * 负数会带一个 '-' 前缀，且不补前导 0，这是协议的一部分。
     */
    public static String serverHash(String serverId, byte[] secret, byte[] publicKeyDer)
            throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        md.update(serverId.getBytes(StandardCharsets.ISO_8859_1));
        md.update(secret);
        md.update(publicKeyDer);
        return new BigInteger(md.digest()).toString(16);
    }

    /** AES/CFB8，key 同时作为 IV。 */
    public static Cipher newCfb8(boolean encrypt, byte[] key) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CFB8/NoPadding");
        SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, keySpec, new IvParameterSpec(key));
        return cipher;
    }

    public static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
