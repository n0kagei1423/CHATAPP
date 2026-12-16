package com.chatapp.server;

import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.model.GroupInfo;
import com.chatapp.common.protocol.Packet;
import com.chatapp.common.protocol.PacketCodec.PayloadWriter;
import com.chatapp.common.protocol.PacketType;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main SecureChat Server:
 * - TCP ServerSocket (default 9000) for binary protocol packets
 * - UDP Media Relay (default 9001) for encrypted video/audio streaming
 * - SQLite DatabaseManager for user accounts, public keys, and group memberships
 */
public class ChatServer {

    private final int tcpPort;
    private final int udpPort;
    private final DatabaseManager db;
    private final UdpMediaRelay udpRelay;
    private final ConcurrentHashMap<String, ClientHandler> onlineClients = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private ServerSocket serverSocket;
    private volatile boolean running = false;

    public ChatServer(int tcpPort, int udpPort, String dbPath) throws SQLException {
        this.tcpPort = tcpPort;
        this.udpPort = udpPort;
        this.db = new DatabaseManager(dbPath);
        this.udpRelay = new UdpMediaRelay(udpPort);
    }

    public DatabaseManager getDatabase() {
        return db;
    }

    public UdpMediaRelay getUdpRelay() {
        return udpRelay;
    }

    public int getUdpPort() {
        return udpPort;
    }

    public void registerOnline(String username, ClientHandler handler) {
        onlineClients.put(username, handler);
    }

    public void unregisterOnline(String username, ClientHandler handler) {
        onlineClients.remove(username, handler);
    }

    public boolean isOnline(String username) {
        return onlineClients.containsKey(username);
    }

    public ClientHandler getOnlineClient(String username) {
        return onlineClients.get(username);
    }

    public void broadcastUserList() {
        try {
            Map<String, byte[]> allUsers = db.getAllUsersWithPublicKeys();
            PayloadWriter pw = new PayloadWriter();
            pw.writeInt(allUsers.size());
            for (Map.Entry<String, byte[]> entry : allUsers.entrySet()) {
                String u = entry.getKey();
                pw.writeString(u);
                pw.writeBoolean(onlineClients.containsKey(u));
                pw.writeString(CryptoUtils.publicKeyFingerprint(entry.getValue()));
            }
            Packet packet = new Packet(PacketType.USER_LIST, pw.toByteArray());
            for (ClientHandler ch : onlineClients.values()) {
                ch.sendPacket(packet);
            }
        } catch (Exception e) {
            System.err.println("[Server] Failed to broadcast user list: " + e.getMessage());
        }
    }

    public void sendGroupListTo(String username) {
        ClientHandler ch = onlineClients.get(username);
        if (ch == null) return;
        try {
            List<GroupInfo> groups = db.getGroupsForUser(username);
            PayloadWriter pw = new PayloadWriter();
            pw.writeInt(groups.size());
            for (GroupInfo g : groups) {
                pw.writeString(g.groupId());
                pw.writeString(g.groupName());
                pw.writeString(g.creator());
                pw.writeInt(g.members().size());
                for (String m : g.members()) {
                    pw.writeString(m);
                }
            }
            ch.sendPacket(new Packet(PacketType.GROUP_LIST, pw.toByteArray()));
        } catch (Exception e) {
            System.err.println("[Server] Failed to send group list: " + e.getMessage());
        }
    }

    public void start() throws IOException {
        udpRelay.start();
        serverSocket = new ServerSocket(tcpPort);
        running = true;
        System.out.println("====================================================");
        System.out.println("  SecureChat E2EE Server started");
        System.out.println("  TCP Control/Chat/File Port : " + tcpPort);
        System.out.println("  UDP Video/Audio Relay Port : " + udpPort);
        System.out.println("====================================================");

        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(clientSocket, this);
                executor.submit(handler);
            } catch (IOException e) {
                if (running) {
                    System.err.println("[Server] Accept error: " + e.getMessage());
                }
            }
        }
    }

    public void startAsync() throws IOException {
        udpRelay.start();
        serverSocket = new ServerSocket(tcpPort);
        running = true;
        Thread acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket clientSocket = serverSocket.accept();
                    executor.submit(new ClientHandler(clientSocket, this));
                } catch (IOException e) {
                    if (running) {
                        System.err.println("[Server] Accept error: " + e.getMessage());
                    }
                }
            }
        }, "ChatServer-Accept-" + tcpPort);
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        for (ClientHandler ch : onlineClients.values()) {
            ch.disconnect();
        }
        onlineClients.clear();
        udpRelay.stop();
        try {
            if (serverSocket != null && !serverSocket.isClosed()) {
                serverSocket.close();
            }
        } catch (IOException ignored) {}
        executor.shutdownNow();
        db.close();
    }

    public static void main(String[] args) {
        int tcpPort = args.length >= 1 ? Integer.parseInt(args[0]) : 9000;
        int udpPort = args.length >= 2 ? Integer.parseInt(args[1]) : 9001;
        String dbPath = args.length >= 3 ? args[2] : "data/server.db";
        try {
            ChatServer server = new ChatServer(tcpPort, udpPort, dbPath);
            Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
            server.start();
        } catch (Exception e) {
            System.err.println("[Server] Fatal startup error: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
