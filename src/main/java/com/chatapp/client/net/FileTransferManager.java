package com.chatapp.client.net;

import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.model.FileTransferMeta;

import javax.crypto.SecretKey;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Streaming Chunked File Transfer Engine (64KB per chunk, AES-256-GCM encrypted):
 * - Constant memory footprint (< 2MB RAM) even for multi-hundred-MB or GB files
 * - Sliding window flow control (FILE_CHUNK_ACK) so chat remains responsive
 * - Supports Pause, Resume (from last chunk), Cancel, and SHA-256 verification
 */
public class FileTransferManager {

    public static final int CHUNK_SIZE = 65_536; // 64 KB
    private static final int MAX_IN_FLIGHT = 8;  // 512 KB sliding window

    public enum TransferState {
        HASHING, OFFERED, TRANSFERRING, PAUSED, COMPLETED, FAILED, CANCELLED
    }

    public interface TransferListener {
        void onIncomingOffer(FileTransferMeta meta);
        void onTransferStarted(String transferId, FileTransferMeta meta, boolean outgoing);
        void onTransferProgress(String transferId, long bytesTransferred, long totalBytes, double speedMBps, TransferState state);
        void onTransferFinished(String transferId, File savedFile, boolean verifiedSha256, String message);
    }

    private static final class OutgoingTransfer {
        final FileTransferMeta meta;
        final File sourceFile;
        final SecretKey aesKey;
        final AtomicBoolean paused = new AtomicBoolean(false);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicBoolean accepted = new AtomicBoolean(false);
        final AtomicInteger lastAckedChunk = new AtomicInteger(-1);
        final Object signalLock = new Object();
        volatile int nextChunkToSend = 0;

        OutgoingTransfer(FileTransferMeta meta, File sourceFile, SecretKey aesKey) {
            this.meta = meta;
            this.sourceFile = sourceFile;
            this.aesKey = aesKey;
        }
    }

    private static final class IncomingTransfer {
        final FileTransferMeta meta;
        final File partFile;
        final File finalFile;
        final SecretKey aesKey;
        final RandomAccessFile raf;
        final AtomicBoolean paused = new AtomicBoolean(false);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final long startTimeMs = System.currentTimeMillis();
        long bytesReceived = 0;
        int chunksReceived = 0;

        IncomingTransfer(FileTransferMeta meta, File partFile, File finalFile, SecretKey aesKey) throws IOException {
            this.meta = meta;
            this.partFile = partFile;
            this.finalFile = finalFile;
            this.aesKey = aesKey;
            this.raf = new RandomAccessFile(partFile, "rw");
        }
    }

    private final NetworkClient network;
    private final E2EEManager e2ee;
    private final TransferListener listener;
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "FileTransfer-Worker");
        t.setDaemon(true);
        return t;
    });

    private final ConcurrentHashMap<String, OutgoingTransfer> outgoingMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, IncomingTransfer> incomingMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, FileTransferMeta> pendingOffers = new ConcurrentHashMap<>();

    public FileTransferManager(NetworkClient network, E2EEManager e2ee, TransferListener listener) {
        this.network = network;
        this.e2ee = e2ee;
        this.listener = listener;
    }

    /**
     * Initiates an outgoing chunked encrypted file transfer.
     */
    public String startSendFile(String target, boolean isGroup, File file) {
        String transferId = "ft-" + UUID.randomUUID().toString().substring(0, 8);
        executor.submit(() -> {
            try {
                SecretKey key = isGroup ? e2ee.getGroupRoomKey(target) : e2ee.getPeerSessionKey(target);
                if (key == null) {
                    listener.onTransferFinished(transferId, null, false, "Missing E2EE key for " + target);
                    return;
                }
                long fileSize = file.length();
                int totalChunks = (int) Math.max(1, (fileSize + CHUNK_SIZE - 1) / CHUNK_SIZE);

                FileTransferMeta hashingMeta = new FileTransferMeta(
                        transferId, e2ee.getUsername(), target, isGroup, file.getName(), fileSize, totalChunks, "computing...");
                listener.onTransferStarted(transferId, hashingMeta, true);
                listener.onTransferProgress(transferId, 0, fileSize, 0.0, TransferState.HASHING);

                // Streaming SHA-256 (never loads file into RAM)
                String sha256 = CryptoUtils.sha256Hex(file);
                FileTransferMeta meta = new FileTransferMeta(
                        transferId, e2ee.getUsername(), target, isGroup, file.getName(), fileSize, totalChunks, sha256);

                OutgoingTransfer ot = new OutgoingTransfer(meta, file, key);
                outgoingMap.put(transferId, ot);

                listener.onTransferProgress(transferId, 0, fileSize, 0.0, TransferState.OFFERED);
                network.sendFileOffer(target, isGroup, transferId, file.getName(), fileSize, totalChunks, sha256);

                // Wait for FILE_ACCEPT
                synchronized (ot.signalLock) {
                    while (!ot.accepted.get() && !ot.cancelled.get()) {
                        ot.signalLock.wait(500);
                    }
                }
                if (ot.cancelled.get()) {
                    outgoingMap.remove(transferId);
                    return;
                }

                streamFileChunks(ot);
            } catch (Exception e) {
                outgoingMap.remove(transferId);
                listener.onTransferFinished(transferId, null, false, "Send error: " + e.getMessage());
            }
        });
        return transferId;
    }

    private void streamFileChunks(OutgoingTransfer ot) {
        String tid = ot.meta.transferId();
        long totalBytes = ot.meta.fileSize();
        int totalChunks = ot.meta.totalChunks();
        long startTime = System.currentTimeMillis();
        byte[] buffer = new byte[CHUNK_SIZE];

        try (RandomAccessFile raf = new RandomAccessFile(ot.sourceFile, "r")) {
            long bytesSent = 0;
            while (ot.nextChunkToSend < totalChunks && !ot.cancelled.get()) {
                // Handle Pause
                if (ot.paused.get()) {
                    listener.onTransferProgress(tid, bytesSent, totalBytes, 0.0, TransferState.PAUSED);
                    synchronized (ot.signalLock) {
                        while (ot.paused.get() && !ot.cancelled.get()) {
                            ot.signalLock.wait(300);
                        }
                    }
                    if (ot.cancelled.get()) break;
                }

                // Sliding window flow control for 1-1 transfers
                if (!ot.meta.isGroup()) {
                    synchronized (ot.signalLock) {
                        while ((ot.nextChunkToSend - ot.lastAckedChunk.get()) > MAX_IN_FLIGHT
                                && !ot.cancelled.get() && !ot.paused.get()) {
                            ot.signalLock.wait(200);
                        }
                    }
                    if (ot.cancelled.get()) break;
                    if (ot.paused.get()) continue;
                }

                int chunkIdx = ot.nextChunkToSend;
                long offset = (long) chunkIdx * CHUNK_SIZE;
                raf.seek(offset);
                int read = raf.read(buffer);
                byte[] chunkBytes;
                if (read <= 0) {
                    chunkBytes = new byte[0];
                } else if (read == CHUNK_SIZE) {
                    chunkBytes = buffer;
                } else {
                    chunkBytes = new byte[read];
                    System.arraycopy(buffer, 0, chunkBytes, 0, read);
                }

                CryptoUtils.EncryptedData enc = CryptoUtils.aesGcmEncrypt(chunkBytes, ot.aesKey);
                network.sendFileChunk(ot.meta.target(), ot.meta.isGroup(), tid, chunkIdx, enc.iv(), enc.ciphertext());

                ot.nextChunkToSend++;
                bytesSent = Math.min(totalBytes, (long) ot.nextChunkToSend * CHUNK_SIZE);
                double elapsedSec = Math.max(0.05, (System.currentTimeMillis() - startTime) / 1000.0);
                double speedMBps = (bytesSent / (1024.0 * 1024.0)) / elapsedSec;
                listener.onTransferProgress(tid, bytesSent, totalBytes, speedMBps, TransferState.TRANSFERRING);
            }

            if (ot.cancelled.get()) {
                listener.onTransferProgress(tid, 0, totalBytes, 0.0, TransferState.CANCELLED);
                listener.onTransferFinished(tid, null, false, "Transfer cancelled.");
            } else {
                network.sendFileComplete(ot.meta.target(), ot.meta.isGroup(), tid);
                listener.onTransferProgress(tid, totalBytes, totalBytes, 0.0, TransferState.COMPLETED);
                listener.onTransferFinished(tid, ot.sourceFile, true, "Sent successfully (AES-256-GCM + SHA-256).");
            }
        } catch (Exception e) {
            listener.onTransferProgress(tid, 0, totalBytes, 0.0, TransferState.FAILED);
            listener.onTransferFinished(tid, null, false, "Send failed: " + e.getMessage());
        } finally {
            outgoingMap.remove(tid);
        }
    }

    // ---- Incoming packet handlers ----

    public void handleIncomingOffer(FileTransferMeta meta) {
        pendingOffers.put(meta.transferId(), meta);
        listener.onIncomingOffer(meta);
    }

    public void acceptIncomingOffer(String transferId, File saveDir) throws IOException {
        FileTransferMeta meta = pendingOffers.remove(transferId);
        if (meta == null) return;

        SecretKey key = meta.isGroup()
                ? e2ee.getGroupRoomKey(meta.target())
                : e2ee.getPeerSessionKey(meta.sender());
        if (key == null) {
            rejectIncomingOffer(meta, "Missing E2EE session/room key");
            return;
        }

        if (!saveDir.exists()) {
            saveDir.mkdirs();
        }
        File finalFile = uniqueFile(saveDir, meta.fileName());
        File partFile = new File(saveDir, finalFile.getName() + ".part");

        IncomingTransfer it = new IncomingTransfer(meta, partFile, finalFile, key);
        incomingMap.put(transferId, it);

        listener.onTransferStarted(transferId, meta, false);
        listener.onTransferProgress(transferId, 0, meta.fileSize(), 0.0, TransferState.TRANSFERRING);
        network.sendFileAccept(meta.sender(), transferId);
    }

    public void rejectIncomingOffer(String transferId, String reason) throws IOException {
        FileTransferMeta meta = pendingOffers.remove(transferId);
        if (meta != null) {
            rejectIncomingOffer(meta, reason);
        }
    }

    private void rejectIncomingOffer(FileTransferMeta meta, String reason) throws IOException {
        network.sendFileReject(meta.sender(), meta.transferId(), reason);
    }

    public void handleFileAccept(String transferId) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            ot.accepted.set(true);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
        }
    }

    public void handleFileReject(String transferId, String reason) {
        OutgoingTransfer ot = outgoingMap.remove(transferId);
        if (ot != null) {
            ot.cancelled.set(true);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
            listener.onTransferFinished(transferId, null, false, "Rejected: " + reason);
        }
    }

    public void handleIncomingChunk(String sender, String transferId, int chunkIndex, byte[] iv, byte[] encryptedChunk) {
        IncomingTransfer it = incomingMap.get(transferId);
        if (it == null || it.cancelled.get()) return;

        try {
            byte[] plain = CryptoUtils.aesGcmDecrypt(iv, encryptedChunk, it.aesKey);
            synchronized (it) {
                it.raf.seek((long) chunkIndex * CHUNK_SIZE);
                it.raf.write(plain);
                it.bytesReceived += plain.length;
                it.chunksReceived++;
            }
            network.sendFileChunkAck(sender, transferId, chunkIndex);

            double elapsedSec = Math.max(0.05, (System.currentTimeMillis() - it.startTimeMs) / 1000.0);
            double speedMBps = (it.bytesReceived / (1024.0 * 1024.0)) / elapsedSec;
            listener.onTransferProgress(
                    transferId,
                    Math.min(it.bytesReceived, it.meta.fileSize()),
                    it.meta.fileSize(),
                    speedMBps,
                    it.paused.get() ? TransferState.PAUSED : TransferState.TRANSFERRING);
        } catch (Exception e) {
            cancelTransfer(transferId, false);
            listener.onTransferFinished(transferId, null, false, "Chunk decryption failed: " + e.getMessage());
        }
    }

    public void handleFileChunkAck(String transferId, int chunkIndex) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            ot.lastAckedChunk.accumulateAndGet(chunkIndex, Math::max);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
        }
    }

    public void handleFilePause(String transferId) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            ot.paused.set(true);
        }
        IncomingTransfer it = incomingMap.get(transferId);
        if (it != null) {
            it.paused.set(true);
            listener.onTransferProgress(transferId, it.bytesReceived, it.meta.fileSize(), 0.0, TransferState.PAUSED);
        }
    }

    public void handleFileResume(String transferId, int resumeFromChunk) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            if (resumeFromChunk >= 0) {
                ot.nextChunkToSend = resumeFromChunk;
            }
            ot.paused.set(false);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
        }
        IncomingTransfer it = incomingMap.get(transferId);
        if (it != null) {
            it.paused.set(false);
            listener.onTransferProgress(transferId, it.bytesReceived, it.meta.fileSize(), 0.0, TransferState.TRANSFERRING);
        }
    }

    public void handleFileCancel(String transferId) {
        cancelLocalOnly(transferId, "Cancelled by peer.");
    }

    public void handleFileComplete(String transferId) {
        IncomingTransfer it = incomingMap.remove(transferId);
        if (it == null) return;
        executor.submit(() -> {
            try {
                synchronized (it) {
                    it.raf.close();
                }
                String actualSha256 = CryptoUtils.sha256Hex(it.partFile);
                boolean matched = actualSha256.equalsIgnoreCase(it.meta.sha256());
                if (matched) {
                    Files.move(it.partFile.toPath(), it.finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    listener.onTransferProgress(transferId, it.meta.fileSize(), it.meta.fileSize(), 0.0, TransferState.COMPLETED);
                    listener.onTransferFinished(transferId, it.finalFile, true,
                            "Saved & SHA-256 verified: " + it.finalFile.getName());
                } else {
                    it.partFile.delete();
                    listener.onTransferProgress(transferId, 0, it.meta.fileSize(), 0.0, TransferState.FAILED);
                    listener.onTransferFinished(transferId, null, false,
                            "SHA-256 mismatch! File corrupted.");
                }
            } catch (Exception e) {
                listener.onTransferFinished(transferId, null, false, "Finalize error: " + e.getMessage());
            }
        });
    }

    // ---- Local UI Controls: Pause / Resume / Cancel ----

    public void pauseTransfer(String transferId) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            ot.paused.set(true);
            try { network.sendFilePause(ot.meta.target(), ot.meta.isGroup(), transferId); } catch (IOException ignored) {}
            return;
        }
        IncomingTransfer it = incomingMap.get(transferId);
        if (it != null) {
            it.paused.set(true);
            listener.onTransferProgress(transferId, it.bytesReceived, it.meta.fileSize(), 0.0, TransferState.PAUSED);
            try { network.sendFilePause(it.meta.sender(), false, transferId); } catch (IOException ignored) {}
        }
    }

    public void resumeTransfer(String transferId) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null) {
            ot.paused.set(false);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
            try { network.sendFileResume(ot.meta.target(), ot.meta.isGroup(), transferId, -1); } catch (IOException ignored) {}
            return;
        }
        IncomingTransfer it = incomingMap.get(transferId);
        if (it != null) {
            it.paused.set(false);
            listener.onTransferProgress(transferId, it.bytesReceived, it.meta.fileSize(), 0.0, TransferState.TRANSFERRING);
            try { network.sendFileResume(it.meta.sender(), false, transferId, it.chunksReceived); } catch (IOException ignored) {}
        }
    }

    public void cancelTransfer(String transferId, boolean notifyPeer) {
        OutgoingTransfer ot = outgoingMap.get(transferId);
        if (ot != null && notifyPeer) {
            try { network.sendFileCancel(ot.meta.target(), ot.meta.isGroup(), transferId); } catch (IOException ignored) {}
        }
        IncomingTransfer it = incomingMap.get(transferId);
        if (it != null && notifyPeer) {
            try { network.sendFileCancel(it.meta.sender(), false, transferId); } catch (IOException ignored) {}
        }
        cancelLocalOnly(transferId, "Cancelled.");
    }

    private void cancelLocalOnly(String transferId, String msg) {
        OutgoingTransfer ot = outgoingMap.remove(transferId);
        if (ot != null) {
            ot.cancelled.set(true);
            synchronized (ot.signalLock) {
                ot.signalLock.notifyAll();
            }
            listener.onTransferProgress(transferId, 0, ot.meta.fileSize(), 0.0, TransferState.CANCELLED);
            listener.onTransferFinished(transferId, null, false, msg);
        }
        IncomingTransfer it = incomingMap.remove(transferId);
        if (it != null) {
            it.cancelled.set(true);
            try {
                synchronized (it) { it.raf.close(); }
            } catch (IOException ignored) {}
            it.partFile.delete();
            listener.onTransferProgress(transferId, 0, it.meta.fileSize(), 0.0, TransferState.CANCELLED);
            listener.onTransferFinished(transferId, null, false, msg);
        }
    }

    private File uniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) return candidate;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int i = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            i++;
        }
        return candidate;
    }

    public void shutdown() {
        executor.shutdownNow();
    }
}
