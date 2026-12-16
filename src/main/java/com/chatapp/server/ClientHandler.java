package com.chatapp.server;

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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Handles a single client's TCP binary packet stream.
 * Acts strictly as a Zero-Knowledge router for E2EE messages, file chunks, and call signaling.
 */
public class ClientHandler implements Runnable {

    private final Socket socket;
    private final ChatServer server;
    private DataInputStream in;
    private DataOutputStream out;
    private final Object sendLock = new Object();

    private volatile String username;
    private volatile boolean connected = true;

    public ClientHandler(Socket socket, ChatServer server) {
        this.socket = socket;
        this.server = server;
    }

    public String getUsername() {
        return username;
    }

    public void sendPacket(Packet packet) {
        if (!connected) return;
        synchronized (sendLock) {
            try {
                PacketCodec.writePacket(out, packet);
            } catch (IOException e) {
                disconnect();
            }
        }
    }

    @Override
    public void run() {
        try {
            socket.setTcpNoDelay(true);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 65_536));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 65_536));

            while (connected) {
                Packet packet = PacketCodec.readPacket(in);
                handlePacket(packet);
            }
        } catch (EOFException ignored) {
            // Normal client disconnect
        } catch (IOException e) {
            if (connected) {
                System.out.println("[Server] Connection closed (" + (username != null ? username : socket.getRemoteSocketAddress()) + "): " + e.getMessage());
            }
        } finally {
            disconnect();
        }
    }

    private void handlePacket(Packet packet) {
        try {
            PayloadReader r = new PayloadReader(packet.getPayload());
            switch (packet.getType()) {
                case REGISTER -> handleRegister(r);
                case LOGIN -> handleLogin(r);
                case LOGOUT -> disconnect();
                case HEARTBEAT -> sendPacket(new Packet(PacketType.HEARTBEAT, new byte[0]));
                case PUBKEY_REGISTER -> handlePubKeyRegister(r);
                case PUBKEY_REQ -> handlePubKeyReq(r);
                case SESSION_KEY_EXCHANGE -> handleSessionKeyExchange(r);
                case SESSION_KEY_ACK -> handleSessionKeyAck(r);
                case CHAT_MSG -> handleChatMsg(r, packet.getFlags());
                case GROUP_CREATE -> handleGroupCreate(r);
                case GROUP_KEY_DIST -> handleGroupKeyDist(r);
                case GROUP_MSG -> handleGroupMsg(r, packet.getFlags());
                case FILE_OFFER -> handleFileOffer(r);
                case FILE_ACCEPT -> handleFileSimpleControl(r, PacketType.FILE_ACCEPT);
                case FILE_REJECT -> handleFileReject(r);
                case FILE_CHUNK -> handleFileChunk(r, packet.getFlags());
                case FILE_CHUNK_ACK -> handleFileChunkAck(r);
                case FILE_PAUSE -> handleFileTargetGroupControl(r, PacketType.FILE_PAUSE);
                case FILE_RESUME -> handleFileResume(r);
                case FILE_CANCEL -> handleFileTargetGroupControl(r, PacketType.FILE_CANCEL);
                case FILE_COMPLETE -> handleFileTargetGroupControl(r, PacketType.FILE_COMPLETE);
                case CALL_INVITE -> handleCallInvite(r);
                case CALL_ACCEPT -> handleCallControl(r, PacketType.CALL_ACCEPT);
                case CALL_REJECT -> handleCallReject(r);
                case CALL_END -> handleCallEnd(r);
                default -> System.out.println("[Server] Unhandled packet type: " + packet.getType());
            }
        } catch (Exception e) {
            System.err.println("[Server] Error handling " + packet.getType() + ": " + e.getMessage());
        }
    }

    private void handleRegister(PayloadReader r) throws Exception {
        String user = r.readString().trim();
        String pass = r.readString();
        if (user.isEmpty() || user.length() > 32 || pass.length() < 3) {
            sendAuthFail("Username (1-32 chars) and password (min 3 chars) required.");
            return;
        }
        boolean created = server.getDatabase().registerUser(user, pass);
        if (!created) {
            sendAuthFail("Username '" + user + "' already exists.");
            return;
        }
        completeLogin(user);
    }

    private void handleLogin(PayloadReader r) throws Exception {
        String user = r.readString().trim();
        String pass = r.readString();
        if (!server.getDatabase().authenticateUser(user, pass)) {
            sendAuthFail("Invalid username or password.");
            return;
        }
        if (server.isOnline(user)) {
            sendAuthFail("User '" + user + "' is already logged in.");
            return;
        }
        completeLogin(user);
    }

    private void completeLogin(String user) throws Exception {
        this.username = user;
        server.registerOnline(user, this);
        byte[] payload = new PayloadWriter().writeString(user).writeInt(server.getUdpPort()).toByteArray();
        sendPacket(new Packet(PacketType.AUTH_OK, payload));
        System.out.println("[Server] User logged in: " + user);
        server.broadcastUserList();
        server.sendGroupListTo(user);
    }

    private void sendAuthFail(String reason) throws IOException {
        byte[] payload = new PayloadWriter().writeString(reason).toByteArray();
        sendPacket(new Packet(PacketType.AUTH_FAIL, payload));
    }

    private void handlePubKeyRegister(PayloadReader r) throws Exception {
        if (username == null) return;
        byte[] pubKeyBytes = r.readBytes();
        server.getDatabase().updatePublicKey(username, pubKeyBytes);
        server.broadcastUserList();
        server.sendGroupListTo(username);
    }

    private void handlePubKeyReq(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        byte[] pubKey = server.getDatabase().getPublicKey(target);
        byte[] res = new PayloadWriter()
                .writeString(target)
                .writeBytes(pubKey != null ? pubKey : new byte[0])
                .toByteArray();
        sendPacket(new Packet(PacketType.PUBKEY_RES, res));
    }

    private void handleSessionKeyExchange(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        byte[] encryptedAesKey = r.readBytes();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeBytes(encryptedAesKey)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.SESSION_KEY_EXCHANGE, Packet.FLAG_ENCRYPTED, fwd));
        }
    }

    private void handleSessionKeyAck(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter().writeString(username).toByteArray();
            dest.sendPacket(new Packet(PacketType.SESSION_KEY_ACK, fwd));
        }
    }

    private void handleChatMsg(PayloadReader r, short flags) throws Exception {
        if (username == null) return;
        String target = r.readString();
        String msgId = r.readString();
        long timestamp = r.readLong();
        byte[] iv = r.readBytes();
        byte[] ciphertext = r.readBytes();

        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeString(msgId)
                    .writeLong(timestamp)
                    .writeBytes(iv)
                    .writeBytes(ciphertext)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.CHAT_MSG, flags, fwd));
        }

        byte[] ack = new PayloadWriter()
                .writeString(target)
                .writeString(msgId)
                .writeBoolean(dest != null)
                .toByteArray();
        sendPacket(new Packet(PacketType.CHAT_ACK, ack));
    }

    private void handleGroupCreate(PayloadReader r) throws Exception {
        if (username == null) return;
        String groupName = r.readString().trim();
        int count = r.readInt();
        List<String> members = new ArrayList<>();
        members.add(username);
        for (int i = 0; i < count; i++) {
            String m = r.readString();
            if (!members.contains(m)) {
                members.add(m);
            }
        }
        String groupId = "grp-" + UUID.randomUUID().toString().substring(0, 8);
        server.getDatabase().createGroup(groupId, groupName, username, members);
        System.out.println("[Server] Group created: " + groupName + " (" + groupId + ") by " + username);

        for (String m : members) {
            server.sendGroupListTo(m);
        }
    }

    private void handleGroupKeyDist(PayloadReader r) throws Exception {
        if (username == null) return;
        String groupId = r.readString();
        String targetMember = r.readString();
        byte[] encryptedRoomKey = r.readBytes();

        ClientHandler dest = server.getOnlineClient(targetMember);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(groupId)
                    .writeString(username)
                    .writeBytes(encryptedRoomKey)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.GROUP_KEY_DIST, Packet.FLAG_ENCRYPTED, fwd));
        }
    }

    private void handleGroupMsg(PayloadReader r, short flags) throws Exception {
        if (username == null) return;
        String groupId = r.readString();
        String msgId = r.readString();
        long timestamp = r.readLong();
        byte[] iv = r.readBytes();
        byte[] ciphertext = r.readBytes();

        List<String> members = server.getDatabase().getGroupMembers(groupId);
        byte[] fwd = new PayloadWriter()
                .writeString(groupId)
                .writeString(username)
                .writeString(msgId)
                .writeLong(timestamp)
                .writeBytes(iv)
                .writeBytes(ciphertext)
                .toByteArray();
        Packet outPacket = new Packet(PacketType.GROUP_MSG, flags, fwd);

        for (String m : members) {
            if (!m.equals(username)) {
                ClientHandler dest = server.getOnlineClient(m);
                if (dest != null) {
                    dest.sendPacket(outPacket);
                }
            }
        }
    }

    private void handleFileOffer(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        boolean isGroup = r.readBoolean();
        String transferId = r.readString();
        String fileName = r.readString();
        long fileSize = r.readLong();
        int totalChunks = r.readInt();
        String sha256 = r.readString();

        byte[] fwd = new PayloadWriter()
                .writeString(username)
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .writeString(fileName)
                .writeLong(fileSize)
                .writeInt(totalChunks)
                .writeString(sha256)
                .toByteArray();
        relayToTargetOrGroup(target, isGroup, new Packet(PacketType.FILE_OFFER, fwd));
    }

    private void handleFileSimpleControl(PayloadReader r, PacketType type) throws Exception {
        if (username == null) return;
        String target = r.readString();
        String transferId = r.readString();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeString(transferId)
                    .toByteArray();
            dest.sendPacket(new Packet(type, fwd));
        }
    }

    private void handleFileReject(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        String transferId = r.readString();
        String reason = r.readString();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeString(transferId)
                    .writeString(reason)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.FILE_REJECT, fwd));
        }
    }

    private void handleFileChunk(PayloadReader r, short flags) throws Exception {
        if (username == null) return;
        String target = r.readString();
        boolean isGroup = r.readBoolean();
        String transferId = r.readString();
        int chunkIndex = r.readInt();
        byte[] iv = r.readBytes();
        byte[] encryptedChunk = r.readBytes();

        byte[] fwd = new PayloadWriter()
                .writeString(username)
                .writeString(target)
                .writeBoolean(isGroup)
                .writeString(transferId)
                .writeInt(chunkIndex)
                .writeBytes(iv)
                .writeBytes(encryptedChunk)
                .toByteArray();
        relayToTargetOrGroup(target, isGroup, new Packet(PacketType.FILE_CHUNK, flags, fwd));
    }

    private void handleFileChunkAck(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        String transferId = r.readString();
        int chunkIndex = r.readInt();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeString(transferId)
                    .writeInt(chunkIndex)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.FILE_CHUNK_ACK, fwd));
        }
    }

    private void handleFileTargetGroupControl(PayloadReader r, PacketType type) throws Exception {
        if (username == null) return;
        String target = r.readString();
        boolean isGroup = r.readBoolean();
        String transferId = r.readString();
        byte[] fwd = new PayloadWriter()
                .writeString(username)
                .writeString(transferId)
                .toByteArray();
        relayToTargetOrGroup(target, isGroup, new Packet(type, fwd));
    }

    private void handleFileResume(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        boolean isGroup = r.readBoolean();
        String transferId = r.readString();
        int resumeFromChunk = r.readInt();
        byte[] fwd = new PayloadWriter()
                .writeString(username)
                .writeString(transferId)
                .writeInt(resumeFromChunk)
                .toByteArray();
        relayToTargetOrGroup(target, isGroup, new Packet(PacketType.FILE_RESUME, fwd));
    }

    private void relayToTargetOrGroup(String target, boolean isGroup, Packet packet) throws Exception {
        if (isGroup) {
            List<String> members = server.getDatabase().getGroupMembers(target);
            for (String m : members) {
                if (!m.equals(username)) {
                    ClientHandler dest = server.getOnlineClient(m);
                    if (dest != null) {
                        dest.sendPacket(packet);
                    }
                }
            }
        } else {
            ClientHandler dest = server.getOnlineClient(target);
            if (dest != null) {
                dest.sendPacket(packet);
            }
        }
    }

    private void handleCallInvite(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        int callId = r.readInt();
        byte[] encryptedCallKey = r.readBytes();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeInt(callId)
                    .writeBytes(encryptedCallKey)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.CALL_INVITE, Packet.FLAG_ENCRYPTED, fwd));
        } else {
            byte[] rej = new PayloadWriter()
                    .writeString(target)
                    .writeInt(callId)
                    .writeString("User is offline.")
                    .toByteArray();
            sendPacket(new Packet(PacketType.CALL_REJECT, rej));
        }
    }

    private void handleCallControl(PayloadReader r, PacketType type) throws Exception {
        if (username == null) return;
        String target = r.readString();
        int callId = r.readInt();
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeInt(callId)
                    .toByteArray();
            dest.sendPacket(new Packet(type, fwd));
        }
    }

    private void handleCallReject(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        int callId = r.readInt();
        String reason = r.readString();
        server.getUdpRelay().clearCall(callId);
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeInt(callId)
                    .writeString(reason)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.CALL_REJECT, fwd));
        }
    }

    private void handleCallEnd(PayloadReader r) throws Exception {
        if (username == null) return;
        String target = r.readString();
        int callId = r.readInt();
        server.getUdpRelay().clearCall(callId);
        ClientHandler dest = server.getOnlineClient(target);
        if (dest != null) {
            byte[] fwd = new PayloadWriter()
                    .writeString(username)
                    .writeInt(callId)
                    .toByteArray();
            dest.sendPacket(new Packet(PacketType.CALL_END, fwd));
        }
    }

    public void disconnect() {
        if (!connected) return;
        connected = false;
        if (username != null) {
            server.unregisterOnline(username, this);
            System.out.println("[Server] User disconnected: " + username);
            server.broadcastUserList();
        }
        try {
            socket.close();
        } catch (IOException ignored) {}
    }
}
