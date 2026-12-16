package com.chatapp;

import com.chatapp.client.net.E2EEManager;
import com.chatapp.client.net.FileTransferManager;
import com.chatapp.client.net.NetworkClient;
import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.model.FileTransferMeta;
import com.chatapp.common.protocol.Packet;
import com.chatapp.common.protocol.PacketCodec.PayloadReader;
import com.chatapp.common.protocol.PacketType;
import com.chatapp.common.protocol.UdpMediaPacket;
import com.chatapp.server.ChatServer;

import javax.crypto.AEADBadTagException;
import javax.crypto.SecretKey;
import java.io.File;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.PublicKey;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Automated end-to-end verification suite for SecureChat E2EE:
 * 1. RSA-2048 OAEP + AES-256-GCM + AEAD Tamper Detection + PBKDF2
 * 2. Full Server-Client Auth, Key Exchange & 1-1 E2EE Chat
 * 3. 2.5 MB Chunked Large File Transfer (40 x 64KB chunks) + SHA-256 Verification
 * 4. Group Chat AES-256 Room Key Distribution & Encrypted Group Message
 * 5. Encrypted UDP Media Relay Round-Trip
 */
public class IntegrationTest {

    public static void main(String[] args) throws Exception {
        System.out.println("=== Running SecureChat E2EE Automated Verification ===");

        testCryptoAndTamperDetection();
        testEndToEndServerClientFlows();

        System.out.println("=== ALL TESTS PASSED SUCCESSFULLY ===");
    }

    private static void testCryptoAndTamperDetection() throws Exception {
        var kp = CryptoUtils.generateRsaKeyPair();
        SecretKey aes = CryptoUtils.generateAesKey();
        byte[] encKey = CryptoUtils.rsaEncrypt(aes.getEncoded(), kp.getPublic());
        byte[] decKey = CryptoUtils.rsaDecrypt(encKey, kp.getPrivate());
        assertTrue(java.util.Arrays.equals(aes.getEncoded(), decKey), "RSA OAEP round-trip failed");

        byte[] msg = "Hello E2EE SecureChat!".getBytes(StandardCharsets.UTF_8);
        CryptoUtils.EncryptedData ed = CryptoUtils.aesGcmEncrypt(msg, aes);
        byte[] plain = CryptoUtils.aesGcmDecrypt(ed.iv(), ed.ciphertext(), aes);
        assertTrue(java.util.Arrays.equals(msg, plain), "AES-GCM round-trip failed");

        // Tamper 1 bit of ciphertext -> must throw AEADBadTagException
        byte[] tampered = ed.ciphertext().clone();
        tampered[0] ^= 0x01;
        boolean tamperDetected = false;
        try {
            CryptoUtils.aesGcmDecrypt(ed.iv(), tampered, aes);
        } catch (AEADBadTagException expected) {
            tamperDetected = true;
        }
        assertTrue(tamperDetected, "AES-GCM failed to detect ciphertext tampering!");

        String hash = CryptoUtils.hashPassword("secret123");
        assertTrue(CryptoUtils.verifyPassword("secret123", hash), "PBKDF2 verify failed");
        assertTrue(!CryptoUtils.verifyPassword("wrong", hash), "PBKDF2 accepted wrong password");
        System.out.println("[PASS] 1. Crypto (RSA-2048 OAEP, AES-256-GCM AEAD tamper check, PBKDF2)");
    }

    private static void testEndToEndServerClientFlows() throws Exception {
        File tempDir = Files.createTempDirectory("securechat-test-").toFile();
        File dbFile = new File(tempDir, "test-server.db");
        int tcpPort = 19100;
        int udpPort = 19101;

        ChatServer server = new ChatServer(tcpPort, udpPort, dbFile.getAbsolutePath());
        server.startAsync();
        Thread.sleep(200);

        NetworkClient aliceNet = new NetworkClient("127.0.0.1", tcpPort);
        NetworkClient bobNet = new NetworkClient("127.0.0.1", tcpPort);

        try {
            E2EEManager aliceE2ee = new E2EEManager("alice", new File(tempDir, "keys"));
            E2EEManager bobE2ee = new E2EEManager("bob", new File(tempDir, "keys"));

            CompletableFuture<Boolean> aliceAuth = new CompletableFuture<>();
            CompletableFuture<Boolean> bobAuth = new CompletableFuture<>();
            CompletableFuture<String> bobReceivedMsg = new CompletableFuture<>();
            CompletableFuture<Boolean> aliceSessionAck = new CompletableFuture<>();
            CompletableFuture<String> groupCreatedId = new CompletableFuture<>();
            CompletableFuture<String> bobReceivedGroupMsg = new CompletableFuture<>();
            CompletableFuture<File> bobFileCompleted = new CompletableFuture<>();

            File bobDownloadDir = new File(tempDir, "bob-downloads");

            FileTransferManager[] aliceFtRef = new FileTransferManager[1];
            FileTransferManager[] bobFtRef = new FileTransferManager[1];

            aliceFtRef[0] = new FileTransferManager(aliceNet, aliceE2ee, new FileTransferManager.TransferListener() {
                @Override public void onIncomingOffer(FileTransferMeta meta) {}
                @Override public void onTransferStarted(String id, FileTransferMeta meta, boolean out) {}
                @Override public void onTransferProgress(String id, long b, long t, double s, FileTransferManager.TransferState st) {}
                @Override public void onTransferFinished(String id, File f, boolean ok, String msg) {}
            });

            bobFtRef[0] = new FileTransferManager(bobNet, bobE2ee, new FileTransferManager.TransferListener() {
                @Override
                public void onIncomingOffer(FileTransferMeta meta) {
                    try {
                        bobFtRef[0].acceptIncomingOffer(meta.transferId(), bobDownloadDir);
                    } catch (Exception e) {
                        bobFileCompleted.completeExceptionally(e);
                    }
                }
                @Override public void onTransferStarted(String id, FileTransferMeta meta, boolean out) {}
                @Override public void onTransferProgress(String id, long b, long t, double s, FileTransferManager.TransferState st) {}
                @Override
                public void onTransferFinished(String id, File savedFile, boolean verified, String msg) {
                    if (verified && savedFile != null) {
                        bobFileCompleted.complete(savedFile);
                    } else {
                        bobFileCompleted.completeExceptionally(new RuntimeException(msg));
                    }
                }
            });

            aliceNet.setPacketListener(new NetworkClient.PacketListener() {
                @Override
                public void onPacket(Packet p) {
                    try {
                        PayloadReader r = new PayloadReader(p.getPayload());
                        switch (p.getType()) {
                            case AUTH_OK -> aliceAuth.complete(true);
                            case SESSION_KEY_ACK -> aliceSessionAck.complete(true);
                            case GROUP_LIST -> {
                                int n = r.readInt();
                                if (n > 0) {
                                    groupCreatedId.complete(r.readString());
                                }
                            }
                            case FILE_ACCEPT -> { r.readString(); aliceFtRef[0].handleFileAccept(r.readString()); }
                            case FILE_CHUNK_ACK -> { r.readString(); aliceFtRef[0].handleFileChunkAck(r.readString(), r.readInt()); }
                            default -> {}
                        }
                    } catch (Exception e) { e.printStackTrace(); }
                }
                @Override public void onDisconnected(String reason) {}
            });

            bobNet.setPacketListener(new NetworkClient.PacketListener() {
                @Override
                public void onPacket(Packet p) {
                    try {
                        PayloadReader r = new PayloadReader(p.getPayload());
                        switch (p.getType()) {
                            case AUTH_OK -> bobAuth.complete(true);
                            case SESSION_KEY_EXCHANGE -> {
                                String from = r.readString();
                                bobE2ee.acceptEncryptedSessionKey(from, r.readBytes());
                                bobNet.sendSessionKeyAck(from);
                            }
                            case CHAT_MSG -> {
                                String sender = r.readString();
                                r.readString(); r.readLong();
                                byte[] iv = r.readBytes();
                                byte[] ct = r.readBytes();
                                byte[] plain = CryptoUtils.aesGcmDecrypt(iv, ct, bobE2ee.getPeerSessionKey(sender));
                                bobReceivedMsg.complete(new String(plain, StandardCharsets.UTF_8));
                            }
                            case GROUP_KEY_DIST -> {
                                String gid = r.readString();
                                r.readString();
                                bobE2ee.acceptEncryptedGroupRoomKey(gid, r.readBytes());
                            }
                            case GROUP_MSG -> {
                                String gid = r.readString();
                                r.readString(); r.readString(); r.readLong();
                                byte[] iv = r.readBytes();
                                byte[] ct = r.readBytes();
                                byte[] plain = CryptoUtils.aesGcmDecrypt(iv, ct, bobE2ee.getGroupRoomKey(gid));
                                bobReceivedGroupMsg.complete(new String(plain, StandardCharsets.UTF_8));
                            }
                            case FILE_OFFER -> {
                                FileTransferMeta meta = new FileTransferMeta(
                                        null, null, null, false, null, 0, 0, null);
                                String s = r.readString();
                                String t = r.readString();
                                boolean ig = r.readBoolean();
                                String tid = r.readString();
                                String fn = r.readString();
                                long fs = r.readLong();
                                int tc = r.readInt();
                                String sha = r.readString();
                                bobFtRef[0].handleIncomingOffer(new FileTransferMeta(tid, s, t, ig, fn, fs, tc, sha));
                            }
                            case FILE_CHUNK -> {
                                String s = r.readString();
                                r.readString(); r.readBoolean();
                                String tid = r.readString();
                                int idx = r.readInt();
                                byte[] iv = r.readBytes();
                                byte[] enc = r.readBytes();
                                bobFtRef[0].handleIncomingChunk(s, tid, idx, iv, enc);
                            }
                            case FILE_COMPLETE -> {
                                r.readString();
                                bobFtRef[0].handleFileComplete(r.readString());
                            }
                            default -> {}
                        }
                    } catch (Exception e) { e.printStackTrace(); }
                }
                @Override public void onDisconnected(String reason) {}
            });

            aliceNet.connect();
            bobNet.connect();
            aliceNet.sendRegister("alice", "pass123");
            bobNet.sendRegister("bob", "pass123");
            assertTrue(aliceAuth.get(5, TimeUnit.SECONDS), "Alice auth failed");
            assertTrue(bobAuth.get(5, TimeUnit.SECONDS), "Bob auth failed");

            aliceNet.sendPublicKeyRegister(aliceE2ee.getPublicKeyEncoded());
            bobNet.sendPublicKeyRegister(bobE2ee.getPublicKeyEncoded());
            Thread.sleep(150);

            // 2. 1-1 E2EE Session Key Exchange + Encrypted Chat
            PublicKey bobPub = aliceNet.fetchPublicKey("bob").get(5, TimeUnit.SECONDS);
            assertTrue(bobPub != null, "Bob public key lookup failed");
            byte[] encSession = aliceE2ee.createAndEncryptSessionKey("bob", bobPub);
            aliceNet.sendSessionKeyExchange("bob", encSession);
            assertTrue(aliceSessionAck.get(5, TimeUnit.SECONDS), "Session key ACK not received");

            String secretText = "Xin chào Bob! Tin nhắn này mã hóa E2EE AES-256-GCM 🔐";
            CryptoUtils.EncryptedData chatEnc = CryptoUtils.aesGcmEncrypt(
                    secretText.getBytes(StandardCharsets.UTF_8), aliceE2ee.getPeerSessionKey("bob"));
            aliceNet.sendChatMessage("bob", "m1", System.currentTimeMillis(), chatEnc.iv(), chatEnc.ciphertext());
            assertTrue(secretText.equals(bobReceivedMsg.get(5, TimeUnit.SECONDS)), "Decrypted 1-1 chat mismatch");
            System.out.println("[PASS] 2. 1-1 E2EE Chat (SQLite Auth + RSA-2048 Key Exchange + AES-256-GCM)");

            // 3. Large Chunked File Transfer (2.5 MB = 40 x 64KB chunks) + SHA-256 Verification
            File bigFile = new File(tempDir, "large-sample.bin");
            byte[] randBuf = new byte[65_536];
            Random rng = new Random(42);
            try (FileOutputStream fos = new FileOutputStream(bigFile)) {
                for (int i = 0; i < 40; i++) {
                    rng.nextBytes(randBuf);
                    fos.write(randBuf);
                }
            }
            String expectedSha = CryptoUtils.sha256Hex(bigFile);
            aliceFtRef[0].startSendFile("bob", false, bigFile);
            File receivedFile = bobFileCompleted.get(15, TimeUnit.SECONDS);
            String actualSha = CryptoUtils.sha256Hex(receivedFile);
            assertTrue(expectedSha.equals(actualSha), "Chunked file SHA-256 mismatch!");
            System.out.println("[PASS] 3. Chunked File Transfer (2.5 MB / 40 chunks, AES-256-GCM, SHA-256 verified)");

            // 4. Group Chat Room Key Distribution + Encrypted Group Message
            aliceNet.sendGroupCreate("DevTeam", List.of("bob"));
            String gid = groupCreatedId.get(5, TimeUnit.SECONDS);
            byte[] encRoomKey = aliceE2ee.encryptGroupRoomKeyForMember(gid, bobPub);
            aliceNet.sendGroupKeyDist(gid, "bob", encRoomKey);
            Thread.sleep(150);

            String groupMsg = "Encrypted Group Message to DevTeam!";
            CryptoUtils.EncryptedData grpEnc = CryptoUtils.aesGcmEncrypt(
                    groupMsg.getBytes(StandardCharsets.UTF_8), aliceE2ee.getGroupRoomKey(gid));
            aliceNet.sendGroupMessage(gid, "gm1", System.currentTimeMillis(), grpEnc.iv(), grpEnc.ciphertext());
            assertTrue(groupMsg.equals(bobReceivedGroupMsg.get(5, TimeUnit.SECONDS)), "Group message mismatch");
            System.out.println("[PASS] 4. Group Chat (AES-256 Room Key via RSA-2048 + Encrypted Broadcast)");

            // 5. Encrypted UDP Media Relay Round-Trip
            int callId = 7777;
            SecretKey callKey = CryptoUtils.generateAesKey();
            try (DatagramSocket sockA = new DatagramSocket(); DatagramSocket sockB = new DatagramSocket()) {
                sockB.setSoTimeout(3000);
                InetAddress lo = InetAddress.getByName("127.0.0.1");
                byte[] reg = new UdpMediaPacket(UdpMediaPacket.MEDIA_REGISTER, callId, 0, 0, 1, null, null).encode();
                sockA.send(new DatagramPacket(reg, reg.length, lo, udpPort));
                sockB.send(new DatagramPacket(reg, reg.length, lo, udpPort));
                Thread.sleep(100);

                byte[] fakeFrame = "JPEG-VIDEO-FRAME-FRAGMENT".getBytes(StandardCharsets.UTF_8);
                CryptoUtils.EncryptedData mediaEnc = CryptoUtils.aesGcmEncrypt(fakeFrame, callKey);
                byte[] pktBytes = new UdpMediaPacket(
                        UdpMediaPacket.MEDIA_VIDEO, callId, 1, 0, 1, mediaEnc.iv(), mediaEnc.ciphertext()).encode();
                sockA.send(new DatagramPacket(pktBytes, pktBytes.length, lo, udpPort));

                byte[] rxBuf = new byte[2048];
                DatagramPacket rx = new DatagramPacket(rxBuf, rxBuf.length);
                sockB.receive(rx);
                UdpMediaPacket decoded = UdpMediaPacket.decode(rx.getData(), rx.getLength());
                assertTrue(decoded != null && decoded.getCallId() == callId, "UDP relay decode failed");
                byte[] decFrame = CryptoUtils.aesGcmDecrypt(decoded.getIv(), decoded.getData(), callKey);
                assertTrue(java.util.Arrays.equals(fakeFrame, decFrame), "UDP encrypted frame mismatch");
            }
            System.out.println("[PASS] 5. Encrypted UDP Video/Audio Relay (AES-256-GCM)");
        } finally {
            aliceNet.disconnect();
            bobNet.disconnect();
            server.stop();
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("ASSERTION FAILED: " + msg);
        }
    }
}
