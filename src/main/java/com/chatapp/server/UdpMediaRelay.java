package com.chatapp.server;

import com.chatapp.common.protocol.UdpMediaPacket;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Zero-Knowledge UDP Relay for encrypted Video & Audio call packets.
 * Clients register their UDP endpoint with MEDIA_REGISTER(callId),
 * and the relay forwards all subsequent encrypted media packets to the other peer(s).
 */
public class UdpMediaRelay implements Runnable {

    private final int port;
    private DatagramSocket socket;
    private volatile boolean running = false;
    private final ConcurrentHashMap<Integer, CopyOnWriteArrayList<InetSocketAddress>> callEndpoints =
            new ConcurrentHashMap<>();

    public UdpMediaRelay(int port) {
        this.port = port;
    }

    public void start() throws SocketException {
        this.socket = new DatagramSocket(port);
        this.running = true;
        Thread t = new Thread(this, "UDP-Media-Relay-" + port);
        t.setDaemon(true);
        t.start();
    }

    public void clearCall(int callId) {
        callEndpoints.remove(callId);
    }

    public void stop() {
        running = false;
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }

    @Override
    public void run() {
        byte[] buf = new byte[2048];
        System.out.println("[UDP Relay] Listening on UDP port " + port);
        while (running) {
            try {
                DatagramPacket incoming = new DatagramPacket(buf, buf.length);
                socket.receive(incoming);

                UdpMediaPacket media = UdpMediaPacket.decode(incoming.getData(), incoming.getLength());
                if (media == null) {
                    continue;
                }

                InetSocketAddress senderAddr = new InetSocketAddress(incoming.getAddress(), incoming.getPort());
                int callId = media.getCallId();

                List<InetSocketAddress> peers = callEndpoints.computeIfAbsent(
                        callId, k -> new CopyOnWriteArrayList<>());

                if (!peers.contains(senderAddr)) {
                    peers.add(senderAddr);
                }

                if (media.getMediaType() == UdpMediaPacket.MEDIA_REGISTER) {
                    continue;
                }

                // Forward raw encrypted UDP payload to all other peers in this call
                for (InetSocketAddress peer : peers) {
                    if (!peer.equals(senderAddr)) {
                        DatagramPacket forward = new DatagramPacket(
                                incoming.getData(), incoming.getLength(),
                                peer.getAddress(), peer.getPort());
                        socket.send(forward);
                    }
                }
            } catch (IOException e) {
                if (running) {
                    System.err.println("[UDP Relay] Error: " + e.getMessage());
                }
            }
        }
    }
}
