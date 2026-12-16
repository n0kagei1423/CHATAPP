package com.chatapp.client.net;

import com.chatapp.common.crypto.CryptoUtils;

import javax.crypto.SecretKey;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages local RSA-2048 identity keypair, peer RSA public keys,
 * 1-1 AES-256 session keys, and Group Chat AES-256 room keys.
 */
public class E2EEManager {

    private final String username;
    private final KeyPair keyPair;
    private final ConcurrentHashMap<String, PublicKey> peerPublicKeys = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SecretKey> peerSessionKeys = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SecretKey> groupRoomKeys = new ConcurrentHashMap<>();

    public E2EEManager(String username, File keyStorageDir) throws GeneralSecurityException, IOException {
        this.username = username;
        this.keyPair = loadOrCreateKeyPair(username, keyStorageDir);
    }

    private KeyPair loadOrCreateKeyPair(String user, File dir) throws GeneralSecurityException, IOException {
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String safeName = user.replaceAll("[^a-zA-Z0-9._-]", "_");
        File pubFile = new File(dir, safeName + ".pub");
        File privFile = new File(dir, safeName + ".priv");
        if (pubFile.exists() && privFile.exists()) {
            PublicKey pub = CryptoUtils.decodePublicKey(Files.readAllBytes(pubFile.toPath()));
            PrivateKey priv = CryptoUtils.decodePrivateKey(Files.readAllBytes(privFile.toPath()));
            return new KeyPair(pub, priv);
        }
        KeyPair kp = CryptoUtils.generateRsaKeyPair();
        Files.write(pubFile.toPath(), kp.getPublic().getEncoded());
        Files.write(privFile.toPath(), kp.getPrivate().getEncoded());
        return kp;
    }

    public String getUsername() {
        return username;
    }

    public PublicKey getPublicKey() {
        return keyPair.getPublic();
    }

    public PrivateKey getPrivateKey() {
        return keyPair.getPrivate();
    }

    public byte[] getPublicKeyEncoded() {
        return keyPair.getPublic().getEncoded();
    }

    public String getOwnFingerprint() {
        return CryptoUtils.publicKeyFingerprint(getPublicKeyEncoded());
    }

    public void putPeerPublicKey(String peer, PublicKey pubKey) {
        if (pubKey != null) {
            peerPublicKeys.put(peer, pubKey);
        }
    }

    public PublicKey getPeerPublicKey(String peer) {
        return peerPublicKeys.get(peer);
    }

    public SecretKey getPeerSessionKey(String peer) {
        return peerSessionKeys.get(peer);
    }

    public void putPeerSessionKey(String peer, SecretKey key) {
        peerSessionKeys.put(peer, key);
    }

    public boolean hasPeerSessionKey(String peer) {
        return peerSessionKeys.containsKey(peer);
    }

    public void removePeerSessionKey(String peer) {
        peerSessionKeys.remove(peer);
    }

    /**
     * Generates a fresh 256-bit AES session key for `peer`, stores it, and returns
     * the RSA-OAEP encrypted key bytes ready to send in SESSION_KEY_EXCHANGE.
     */
    public byte[] createAndEncryptSessionKey(String peer, PublicKey peerPubKey) throws GeneralSecurityException {
        SecretKey aesKey = CryptoUtils.generateAesKey();
        peerSessionKeys.put(peer, aesKey);
        peerPublicKeys.put(peer, peerPubKey);
        return CryptoUtils.rsaEncrypt(aesKey.getEncoded(), peerPubKey);
    }

    /**
     * Decrypts an incoming RSA-OAEP encrypted AES session key from `peer` and stores it.
     */
    public SecretKey acceptEncryptedSessionKey(String peer, byte[] encryptedAesKey) throws GeneralSecurityException {
        byte[] raw = CryptoUtils.rsaDecrypt(encryptedAesKey, keyPair.getPrivate());
        SecretKey key = CryptoUtils.aesKeyFromBytes(raw);
        peerSessionKeys.put(peer, key);
        return key;
    }

    public SecretKey getOrCreateGroupRoomKey(String groupId) throws GeneralSecurityException {
        SecretKey existing = groupRoomKeys.get(groupId);
        if (existing != null) {
            return existing;
        }
        SecretKey roomKey = CryptoUtils.generateAesKey();
        groupRoomKeys.put(groupId, roomKey);
        return roomKey;
    }

    public SecretKey getGroupRoomKey(String groupId) {
        return groupRoomKeys.get(groupId);
    }

    public byte[] encryptGroupRoomKeyForMember(String groupId, PublicKey memberPubKey) throws GeneralSecurityException {
        SecretKey roomKey = getOrCreateGroupRoomKey(groupId);
        return CryptoUtils.rsaEncrypt(roomKey.getEncoded(), memberPubKey);
    }

    public SecretKey acceptEncryptedGroupRoomKey(String groupId, byte[] encryptedRoomKey)
            throws GeneralSecurityException {
        byte[] raw = CryptoUtils.rsaDecrypt(encryptedRoomKey, keyPair.getPrivate());
        SecretKey key = CryptoUtils.aesKeyFromBytes(raw);
        groupRoomKeys.put(groupId, key);
        return key;
    }

    public byte[] encryptKeyWithPeerPublicKey(SecretKey key, PublicKey peerPubKey) throws GeneralSecurityException {
        return CryptoUtils.rsaEncrypt(key.getEncoded(), peerPubKey);
    }

    public SecretKey decryptKeyWithOwnPrivateKey(byte[] encryptedKey) throws GeneralSecurityException {
        byte[] raw = CryptoUtils.rsaDecrypt(encryptedKey, keyPair.getPrivate());
        return CryptoUtils.aesKeyFromBytes(raw);
    }
}
