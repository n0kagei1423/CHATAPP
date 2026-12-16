package com.chatapp.common.crypto;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;

/**
 * Cryptographic utilities using standard Java JCA/JCE:
 * - RSA-2048 with OAEP-SHA256 for Session Key & Room Key exchange
 * - AES-256-GCM (AEAD) with 96-bit random IV and 128-bit authentication tag
 * - PBKDF2WithHmacSHA256 for salted password hashing
 * - Streaming SHA-256 for large file integrity verification
 */
public final class CryptoUtils {

    public static final int RSA_KEY_BITS = 2048;
    public static final int AES_KEY_BITS = 256;
    public static final int GCM_IV_BYTES = 12;
    public static final int GCM_TAG_BITS = 128;

    private static final String RSA_CIPHER = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String AES_GCM_CIPHER = "AES/GCM/NoPadding";
    private static final String PBKDF2_ALGO = "PBKDF2WithHmacSHA256";
    private static final int PBKDF2_ITERATIONS = 65_536;
    private static final int PBKDF2_KEY_BITS = 256;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private CryptoUtils() {}

    public record EncryptedData(byte[] iv, byte[] ciphertext) {}

    public static KeyPair generateRsaKeyPair() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(RSA_KEY_BITS, SECURE_RANDOM);
        return kpg.generateKeyPair();
    }

    public static PublicKey decodePublicKey(byte[] x509Bytes) throws GeneralSecurityException {
        KeyFactory kf = KeyFactory.getInstance("RSA");
        return kf.generatePublic(new X509EncodedKeySpec(x509Bytes));
    }

    public static PrivateKey decodePrivateKey(byte[] pkcs8Bytes) throws GeneralSecurityException {
        KeyFactory kf = KeyFactory.getInstance("RSA");
        return kf.generatePrivate(new PKCS8EncodedKeySpec(pkcs8Bytes));
    }

    public static byte[] rsaEncrypt(byte[] plaintext, PublicKey publicKey) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, SECURE_RANDOM);
        return cipher.doFinal(plaintext);
    }

    public static byte[] rsaDecrypt(byte[] ciphertext, PrivateKey privateKey) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(RSA_CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, privateKey);
        return cipher.doFinal(ciphertext);
    }

    public static SecretKey generateAesKey() throws GeneralSecurityException {
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(AES_KEY_BITS, SECURE_RANDOM);
        return kg.generateKey();
    }

    public static SecretKey aesKeyFromBytes(byte[] keyBytes) {
        return new SecretKeySpec(keyBytes, "AES");
    }

    public static EncryptedData aesGcmEncrypt(byte[] plaintext, SecretKey key) throws GeneralSecurityException {
        byte[] iv = new byte[GCM_IV_BYTES];
        SECURE_RANDOM.nextBytes(iv);
        Cipher cipher = Cipher.getInstance(AES_GCM_CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(plaintext);
        return new EncryptedData(iv, ciphertext);
    }

    public static byte[] aesGcmDecrypt(byte[] iv, byte[] ciphertext, SecretKey key) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(AES_GCM_CIPHER);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(ciphertext);
    }

    public static String hashPassword(String password) throws GeneralSecurityException {
        byte[] salt = new byte[16];
        SECURE_RANDOM.nextBytes(salt);
        byte[] hash = pbkdf2(password.toCharArray(), salt);
        return HEX.formatHex(salt) + ":" + HEX.formatHex(hash);
    }

    public static boolean verifyPassword(String password, String stored) throws GeneralSecurityException {
        if (stored == null || !stored.contains(":")) {
            return false;
        }
        String[] parts = stored.split(":", 2);
        byte[] salt = HEX.parseHex(parts[0]);
        byte[] expected = HEX.parseHex(parts[1]);
        byte[] actual = pbkdf2(password.toCharArray(), salt);
        return MessageDigest.isEqual(expected, actual);
    }

    private static byte[] pbkdf2(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
        SecretKeyFactory skf = SecretKeyFactory.getInstance(PBKDF2_ALGO);
        return skf.generateSecret(spec).getEncoded();
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Computes SHA-256 of a potentially huge file using a 64KB streaming buffer (constant memory).
     */
    public static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65_536];
            try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(file))) {
                int read;
                while ((read = bis.read(buffer)) != -1) {
                    md.update(buffer, 0, read);
                }
            }
            return HEX.formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String publicKeyFingerprint(byte[] x509PublicKey) {
        if (x509PublicKey == null || x509PublicKey.length == 0) {
            return "N/A";
        }
        String hex = sha256Hex(x509PublicKey).substring(0, 16).toUpperCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hex.length(); i += 2) {
            if (i > 0) sb.append(':');
            sb.append(hex, i, i + 2);
        }
        return sb.toString();
    }

    public static int randomCallId() {
        return SECURE_RANDOM.nextInt(Integer.MAX_VALUE - 1) + 1;
    }
}
