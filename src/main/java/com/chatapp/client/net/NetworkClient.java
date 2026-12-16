package com.chatapp.client.net;

import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.protocol.Packet;
import com.chatapp.common.protocol.PacketCodec;
import com.chatapp.common.protocol.PacketCodec.PayloadReader;
import com.chatapp.common.protocol.PacketCodec.PayloadWriter;
import com.chatapp.common.protocol.PacketType;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.security.PublicKey;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * TCP binary protocol client with background reader, heartbeat, and PublicKey lookup futures.
 */
public class NetworkClient {

    public interface PacketListener {
        void onPacket(Packet packet);
        void onDisconnected(String reason);
    }

    private final String host;
    private final int tcpPort;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private final Object sendLock = new Object();

    private volatile boolean connected = false;
    private volatile PacketListener listener;
    private volatile int serverUdpPort = 9001;

    private final ConcurrentHashMap<String, CompletableFuture<PublicKey>> pendingPubKeys = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatExec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "TCP-Heartbeat");
        t.setDaemon(true);
        return t;
    });

    public NetworkClient(String host, int tcpPort) {
        this.host = host;
        this.tcpPort = tcpPort;
    }

    public String getHost() {
        return host;
    }

    public int getServerUdpPort() {
        return serverUdpPort;
    }

    public void setServerUdpPort(int port) {
        this.serverUdpPort = port;
    }

    public void setPacketListener(PacketListener listener) {
        this.listener = listener;
    }

    public void connect() throws IOException {
        socket = new Socket(host, tcpPort);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 65_536));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 65_536));
        connected = true;

        Thread reader = new Thread(this::readLoop, "TCP-Reader-" + host + ":" + tcpPort);
        reader.setDaemon(true);
        reader.start();

        heartbeatExec.scheduleAtFixedRate(() -> {
            if (connected) {
                try {
                    sendPacket(new Packet(PacketType.HEARTBEAT, new byte[0]));
                } catch (IOException ignored) {}
            }
        }, 25, 25, TimeUnit.SECONDS);
    }

    private void readLoop() {
        try {
            while (connected) {
                Packet packet = PacketCodec.readPacket(in);
                if (packet.getType() == PacketType.PUBKEY_RES) {
                    resolvePubKeyFuture(packet);
                }
                PacketListener l = this.listener;
                if (l != null) {
                    l.onPacket(packet);
                }
            }
        } catch (EOFException e) {
            handleDisconnect("Server closed the connection.");
        } catch (IOException e) {
            if (connected) {
                handleDisconnect("Connection lost: " + e.getMessage());
            }
        }
    }

    private void resolvePubKeyFuture(Packet packet) {
        try {
            PayloadReader r = new PayloadReader(packet.getPayload());
            String target = r.readString();
            byte[] keyBytes = r.readBytes();
            CompletableFuture<PublicKey> fut = pendingPubKeys.remove(target);
            if (fut != null) {
                if (keyBytes.length == 0) {
                    fut.complete(null);
                } else {
                    fut.complete(CryptoUtils.decodePublicKey(keyBytes));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void handleDisconnect(String reason) {
        connected = false;
        for (CompletableFuture<PublicKey> f : pendingPubKeys.values()) {
            f.completeExceptionally(new IOException(reason));
        }
        pendingPubKeys.clear();
        PacketListener l = this.listener;
        if (l != null) {
            l.onDisconnected(reason);
        }
    }

    public boolean isConnected() {
        return connected;
    }

    public void sendPacket(Packet packet) throws IOException {
        if (!connected) {
            throw new IOException("Not connected to server");
        }
        synchronized (sendLock) {
            PacketCodec.writePacket(out, packet);
        }
    }

    public void sendRegister(String username, String password) throws IOException {
        byte[] payload = new PayloadWriter().writeString(username).writeString(password).toByteArray();
        sendPacket(new Packet(PacketType.REGISTER, payload));
    }

    public void sendLogin(String username, String password) throws IOException {
        byte[] payload = new PayloadWriter().writeString(username).writeString(password).toByteArray();
        sendPacket(new Packet(PacketType.LOGIN, payload));
    }

    public void sendPublicKeyRegister(byte[] pubKeyBytes) throws IOException {
        byte[] payload = new PayloadWriter().writeBytes(pubKeyBytes).toByteArray();
        sendPacket(new Packet(PacketType.PUBKEY_REGISTER, payload));
    }

    public CompletableFuture<PublicKey> fetchPublicKey(String targetUsername) throws IOException {
        CompletableFuture<PublicKey> fut = new CompletableFuture<>();
        pendingPubKeys.put(targetUsername, fut);
        byte[] payload = new PayloadWriter().writeString(targetUsername).toByteArray();
        sendPacket(new Packet(PacketType.PUBKEY_REQ, payload));
        return fut;
    }

    public void sendSessionKeyExchange(String target, byte[] encryptedAesKey) throws IOException {
        byte[] payload = new PayloadWriter().writeString(target).writeBytes(encryptedAesKey).toByteArray();
        sendPacket(new Packet(PacketType.SESSION_KEY_EXCHANGE, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendSessionKeyAck(String target) throws IOException {
        byte[] payload = new PayloadWriter().writeString(target).toByteArray();
        sendPacket(new Packet(PacketType.SESSION_KEY_ACK, payload));
    }

    public void sendChatMessage(String target, String msgId, long timestamp, byte[] iv, byte[] ciphertext)
            throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeString(msgId)
                .writeLong(timestamp)
                .writeBytes(iv)
                .writeBytes(ciphertext)
                .toByteArray();
        sendPacket(new Packet(PacketType.CHAT_MSG, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendGroupCreate(String groupName, List<String> members) throws IOException {
        PayloadWriter pw = new PayloadWriter().writeString(groupName).writeInt(members.size());
        for (String m : members) {
            pw.writeString(m);
        }
        sendPacket(new Packet(PacketType.GROUP_CREATE, pw.toByteArray()));
    }

    public void sendGroupKeyDist(String groupId, String targetMember, byte[] encryptedRoomKey) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(groupId)
                .writeString(targetMember)
                .writeBytes(encryptedRoomKey)
                .toByteArray();
        sendPacket(new Packet(PacketType.GROUP_KEY_DIST, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendGroupMessage(String groupId, String msgId, long timestamp, byte[] iv, byte[] ciphertext)
            throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(groupId)
                .writeString(msgId)
                .writeLong(timestamp)
                .writeBytes(iv)
                .writeBytes(ciphertext)
                .toByteArray();
        sendPacket(new Packet(PacketType.GROUP_MSG, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendFileOffer(String target, boolean isGroup, String transferId, String fileName,
                              long fileSize, int totalChunks, String sha256) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .writeString(fileName)
                .writeLong(fileSize)
                .writeInt(totalChunks)
                .writeString(sha256)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_OFFER, payload));
    }

    public void sendFileAccept(String target, String transferId) throws IOException {
        byte[] payload = new PayloadWriter().writeString(target).writeString(transferId).toByteArray();
        sendPacket(new Packet(PacketType.FILE_ACCEPT, payload));
    }

    public void sendFileReject(String target, String transferId, String reason) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeString(transferId)
                .writeString(reason)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_REJECT, payload));
    }

    public void sendFileChunk(String target, boolean isGroup, String transferId, int chunkIndex,
                              byte[] iv, byte[] encryptedChunk) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .writeInt(chunkIndex)
                .writeBytes(iv)
                .writeBytes(encryptedChunk)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_CHUNK, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendFileChunkAck(String target, String transferId, int chunkIndex) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeString(transferId)
                .writeInt(chunkIndex)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_CHUNK_ACK, payload));
    }

    public void sendFilePause(String target, boolean isGroup, String transferId) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_PAUSE, payload));
    }

    public void sendFileResume(String target, boolean isGroup, String transferId, int resumeFromChunk)
            throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .writeInt(resumeFromChunk)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_RESUME, payload));
    }

    public void sendFileCancel(String target, boolean isGroup, String transferId) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_CANCEL, payload));
    }

    public void sendFileComplete(String target, boolean isGroup, String transferId) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .toByteArray();
        sendPacket(new Packet(PacketType.FILE_COMPLETE, payload));
    }

    public void sendCallInvite(String target, int callId, byte[] encryptedCallKey) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeInt(callId)
                .writeBytes(encryptedCallKey)
                .toByteArray();
        sendPacket(new Packet(PacketType.CALL_INVITE, Packet.FLAG_ENCRYPTED, payload));
    }

    public void sendCallAccept(String target, int callId) throws IOException {
        byte[] payload = new PayloadWriter().writeString(target).writeInt(callId).toByteArray();
        sendPacket(new Packet(PacketType.CALL_ACCEPT, payload));
    }

    public void sendCallReject(String target, int callId, String reason) throws IOException {
        byte[] payload = new PayloadWriter()
                .writeString(target)
                .writeInt(callId)
                .writeString(reason)
                .toByteArray();
        sendPacket(new Packet(PacketType.CALL_REJECT, payload));
    }

    public void sendCallEnd(String target, int callId) throws IOException {
        byte[] payload = new PayloadWriter().writeString(target).writeInt(callId).toByteArray();
        sendPacket(new Packet(PacketType.CALL_END, payload));
    }

    public void disconnect() {
        connected = false;
        heartbeatExec.shutdownNow();
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {}
    }
}
