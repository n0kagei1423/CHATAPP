package com.chatapp.client.net;

import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.protocol.UdpMediaPacket;
import com.github.sarxos.webcam.Webcam;

import javax.crypto.SecretKey;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Encrypted UDP Video & Audio Call Engine:
 * - Video: Physical Webcam (auto-selects supported resolution, safe fallback to Virtual Cam),
 *   Screen Share (java.awt.Robot), or Virtual Test Camera
 *   (JPEG compressed -> fragmented <= 1050B -> AES-256-GCM encrypted -> UDP)
 * - Audio: 16kHz 16-bit mono PCM (20ms frames = 640B) -> AES-256-GCM encrypted -> UDP
 * - Periodic UDP endpoint registration keepalive so both peers reliably connect via UdpMediaRelay
 */
public class MediaCallManager {

    public enum VideoSource {
        WEBCAM("Webcam"),
        SCREEN_SHARE("Screen Share"),
        VIRTUAL_CAM("Virtual Cam");

        private final String label;

        VideoSource(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public interface MediaListener {
        void onLocalFrame(BufferedImage frame);
        void onRemoteFrame(BufferedImage frame);
        void onStatusChanged(String status);
    }

    private static final int VIDEO_W = 480;
    private static final int VIDEO_H = 360;
    private static final int VIDEO_FPS = 15;
    private static final float JPEG_QUALITY = 0.60f;
    private static final AudioFormat AUDIO_FORMAT = new AudioFormat(16000.0f, 16, 1, true, false);
    private static final int AUDIO_FRAME_BYTES = 640; // 20ms at 16kHz 16-bit mono
    private static final int UDP_BUFFER_BYTES = 512 * 1024; // 512 KB to avoid burst fragment drops

    private final String localUsername;
    private final String serverHost;
    private final int serverUdpPort;
    private final int callId;
    private final SecretKey callAesKey;
    private final MediaListener listener;

    private volatile DatagramSocket udpSocket;
    private InetAddress serverAddr;
    private volatile boolean active = false;
    private volatile boolean micMuted = false;
    private volatile boolean camDisabled = false;
    private volatile VideoSource videoSource = VideoSource.WEBCAM;
    private volatile long lastRegisterSentMs = 0;

    private final AtomicInteger videoFrameSeq = new AtomicInteger(0);
    private final AtomicInteger audioFrameSeq = new AtomicInteger(0);

    private final Object webcamLock = new Object();
    private Webcam webcam;
    private Robot robot;
    private volatile TargetDataLine micLine;
    private volatile SourceDataLine speakerLine;

    public MediaCallManager(String localUsername, String serverHost, int serverUdpPort,
                            int callId, SecretKey callAesKey, MediaListener listener) {
        this.localUsername = localUsername;
        this.serverHost = serverHost;
        this.serverUdpPort = serverUdpPort;
        this.callId = callId;
        this.callAesKey = callAesKey;
        this.listener = listener;
    }

    public void setMicMuted(boolean muted) { this.micMuted = muted; }
    public boolean isMicMuted() { return micMuted; }

    public void setCamDisabled(boolean disabled) { this.camDisabled = disabled; }
    public boolean isCamDisabled() { return camDisabled; }

    public VideoSource getVideoSource() { return videoSource; }

    public void setVideoSource(VideoSource source) {
        if (source == null || source == this.videoSource) {
            return;
        }
        this.videoSource = source;
        if (source != VideoSource.WEBCAM) {
            closeWebcamQuietly();
        }
        listener.onStatusChanged("Video source: " + source);
    }

    public void start() throws Exception {
        this.serverAddr = InetAddress.getByName(serverHost);
        DatagramSocket sock = new DatagramSocket();
        try {
            sock.setSendBufferSize(UDP_BUFFER_BYTES);
            sock.setReceiveBufferSize(UDP_BUFFER_BYTES);
        } catch (Exception ignored) {}
        this.udpSocket = sock;
        this.active = true;

        // Register UDP endpoint with server relay (send 3x immediately for UDP reliability)
        sendRegistrationBurst(3);

        // Start daemon threads
        startDaemon("UDP-Media-Recv-" + callId, this::receiveLoop);
        startDaemon("UDP-Video-Send-" + callId, this::videoSendLoop);
        startDaemon("UDP-Audio-Send-" + callId, this::audioSendLoop);
    }

    private void sendRegistrationBurst(int count) {
        DatagramSocket sock = this.udpSocket;
        if (sock == null || sock.isClosed() || serverAddr == null) return;
        try {
            byte[] regBytes = new UdpMediaPacket(UdpMediaPacket.MEDIA_REGISTER, callId, 0, 0, 1, null, null).encode();
            for (int i = 0; i < count; i++) {
                sock.send(new DatagramPacket(regBytes, regBytes.length, serverAddr, serverUdpPort));
            }
            lastRegisterSentMs = System.currentTimeMillis();
        } catch (Exception ignored) {}
    }

    private void startDaemon(String name, Runnable task) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.start();
    }

    private void videoSendLoop() {
        long frameIntervalMs = 1000 / VIDEO_FPS;
        int tick = 0;
        while (active) {
            long t0 = System.currentTimeMillis();
            try {
                // Periodic UDP endpoint keepalive every 3 seconds
                if (t0 - lastRegisterSentMs > 3000) {
                    sendRegistrationBurst(1);
                }

                BufferedImage frame = camDisabled ? renderCameraOffFrame() : captureFrame(tick++);
                if (frame != null && active) {
                    listener.onLocalFrame(frame);
                    sendEncryptedVideoFrame(frame);
                }
            } catch (Exception e) {
                if (active) {
                    listener.onStatusChanged("Video note: " + e.getMessage());
                }
            }
            long sleep = frameIntervalMs - (System.currentTimeMillis() - t0);
            if (sleep > 0) {
                try { Thread.sleep(sleep); } catch (InterruptedException ignored) { break; }
            }
        }
        closeWebcamQuietly();
    }

    private BufferedImage captureFrame(int tick) {
        return switch (videoSource) {
            case WEBCAM -> captureFromWebcamOrFallback(tick);
            case SCREEN_SHARE -> captureScreenRegion();
            case VIRTUAL_CAM -> renderVirtualCamFrame(tick);
        };
    }

    private BufferedImage captureFromWebcamOrFallback(int tick) {
        synchronized (webcamLock) {
            try {
                if (webcam == null) {
                    Webcam detected = Webcam.getDefault(2500);
                    if (detected != null) {
                        if (!detected.isOpen()) {
                            Dimension best = pickBestViewSize(detected.getViewSizes());
                            if (best != null) {
                                detected.setViewSize(best);
                            }
                            detected.open();
                        }
                        webcam = detected;
                    }
                }
                if (webcam != null && webcam.isOpen()) {
                    BufferedImage raw = webcam.getImage();
                    if (raw != null) {
                        return resizeImage(raw, VIDEO_W, VIDEO_H);
                    }
                }
            } catch (Throwable t) {
                closeWebcamQuietly();
                videoSource = VideoSource.VIRTUAL_CAM;
                listener.onStatusChanged("Webcam busy/unavailable -> Virtual Cam");
                return renderVirtualCamFrame(tick);
            }
        }
        videoSource = VideoSource.VIRTUAL_CAM;
        listener.onStatusChanged("No webcam detected -> Virtual Cam");
        return renderVirtualCamFrame(tick);
    }

    /**
     * Picks the closest supported webcam resolution to 640x480 / 320x240 so setViewSize() never throws
     * IllegalArgumentException on webcams that don't advertise 320x240.
     */
    private Dimension pickBestViewSize(Dimension[] supported) {
        if (supported == null || supported.length == 0) {
            return null;
        }
        Dimension best = supported[0];
        int bestScore = Integer.MAX_VALUE;
        for (Dimension d : supported) {
            int score = Math.abs(d.width - VIDEO_W) + Math.abs(d.height - VIDEO_H);
            if (score < bestScore) {
                bestScore = score;
                best = d;
            }
        }
        return best;
    }

    private BufferedImage captureScreenRegion() {
        try {
            if (robot == null) {
                robot = new Robot();
            }
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            int capW = Math.min(screen.width, 1280);
            int capH = Math.min(screen.height, 960);
            int x = (screen.width - capW) / 2;
            int y = (screen.height - capH) / 2;
            BufferedImage shot = robot.createScreenCapture(new Rectangle(x, y, capW, capH));
            return resizeImage(shot, VIDEO_W, VIDEO_H);
        } catch (Exception e) {
            return renderVirtualCamFrame(0);
        }
    }

    private BufferedImage renderVirtualCamFrame(int tick) {
        BufferedImage img = new BufferedImage(VIDEO_W, VIDEO_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        GradientPaint gp = new GradientPaint(0, 0, new Color(14, 22, 33), VIDEO_W, VIDEO_H, new Color(24, 48, 74));
        g.setPaint(gp);
        g.fillRect(0, 0, VIDEO_W, VIDEO_H);

        // Animated wave rings
        g.setColor(new Color(42, 171, 238, 65));
        int r1 = 56 + (int) (Math.sin(tick * 0.15) * 14);
        int r2 = 88 + (int) (Math.cos(tick * 0.12) * 18);
        g.drawOval(VIDEO_W / 2 - r1, VIDEO_H / 2 - r1 - 12, r1 * 2, r1 * 2);
        g.drawOval(VIDEO_W / 2 - r2, VIDEO_H / 2 - r2 - 12, r2 * 2, r2 * 2);

        // Center avatar circle
        g.setColor(new Color(42, 171, 238));
        g.fillOval(VIDEO_W / 2 - 42, VIDEO_H / 2 - 54, 84, 84);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 34));
        String initial = localUsername.isEmpty() ? "?" : localUsername.substring(0, 1).toUpperCase();
        int sw = g.getFontMetrics().stringWidth(initial);
        g.drawString(initial, VIDEO_W / 2 - sw / 2, VIDEO_H / 2);

        // Labels
        g.setFont(new Font("SansSerif", Font.BOLD, 15));
        g.drawString(localUsername + " (Virtual Cam)", 16, 28);
        g.setFont(new Font("Monospaced", Font.PLAIN, 12));
        g.setColor(new Color(100, 210, 155));
        g.drawString("E2EE AES-256-GCM UDP | " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), 16, VIDEO_H - 16);
        g.dispose();
        return img;
    }

    private BufferedImage renderCameraOffFrame() {
        BufferedImage img = new BufferedImage(VIDEO_W, VIDEO_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(23, 33, 43));
        g.fillRect(0, 0, VIDEO_W, VIDEO_H);
        g.setColor(new Color(43, 82, 120));
        g.fillOval(VIDEO_W / 2 - 36, VIDEO_H / 2 - 54, 72, 72);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 28));
        String initial = localUsername.isEmpty() ? "?" : localUsername.substring(0, 1).toUpperCase();
        int sw = g.getFontMetrics().stringWidth(initial);
        g.drawString(initial, VIDEO_W / 2 - sw / 2, VIDEO_H / 2 - 8);
        g.setColor(new Color(145, 165, 185));
        g.setFont(new Font("SansSerif", Font.PLAIN, 15));
        String label = localUsername + " — Camera Off";
        int lw = g.getFontMetrics().stringWidth(label);
        g.drawString(label, VIDEO_W / 2 - lw / 2, VIDEO_H / 2 + 44);
        g.dispose();
        return img;
    }

    private BufferedImage resizeImage(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private byte[] encodeJpeg(BufferedImage img) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16_384);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        ImageWriter writer = writers.next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(JPEG_QUALITY);
        try (MemoryCacheImageOutputStream mcios = new MemoryCacheImageOutputStream(baos)) {
            writer.setOutput(mcios);
            writer.write(null, new IIOImage(img, null, null), param);
        } finally {
            writer.dispose();
        }
        return baos.toByteArray();
    }

    private void sendEncryptedVideoFrame(BufferedImage frame) throws Exception {
        DatagramSocket sock = this.udpSocket;
        if (sock == null || sock.isClosed()) return;

        byte[] jpeg = encodeJpeg(frame);
        int maxFrag = UdpMediaPacket.MAX_FRAG_PLAINTEXT;
        int totalFrags = (jpeg.length + maxFrag - 1) / maxFrag;
        if (totalFrags <= 0) return;
        int frameId = videoFrameSeq.incrementAndGet();

        for (int i = 0; i < totalFrags && active && !sock.isClosed(); i++) {
            int offset = i * maxFrag;
            int len = Math.min(maxFrag, jpeg.length - offset);
            byte[] slice = new byte[len];
            System.arraycopy(jpeg, offset, slice, 0, len);

            CryptoUtils.EncryptedData enc = CryptoUtils.aesGcmEncrypt(slice, callAesKey);
            byte[] pktBytes = new UdpMediaPacket(
                    UdpMediaPacket.MEDIA_VIDEO, callId, frameId, i, totalFrags, enc.iv(), enc.ciphertext()).encode();
            sock.send(new DatagramPacket(pktBytes, pktBytes.length, serverAddr, serverUdpPort));
        }
    }

    private void audioSendLoop() {
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, AUDIO_FORMAT);
            if (!AudioSystem.isLineSupported(info)) {
                return;
            }
            TargetDataLine mic = (TargetDataLine) AudioSystem.getLine(info);
            mic.open(AUDIO_FORMAT, AUDIO_FRAME_BYTES * 4);
            mic.start();
            this.micLine = mic;

            byte[] pcm = new byte[AUDIO_FRAME_BYTES];
            while (active) {
                int read = mic.read(pcm, 0, pcm.length);
                DatagramSocket sock = this.udpSocket;
                if (read > 0 && !micMuted && active && sock != null && !sock.isClosed()) {
                    byte[] sample = (read == pcm.length) ? pcm : java.util.Arrays.copyOf(pcm, read);
                    CryptoUtils.EncryptedData enc = CryptoUtils.aesGcmEncrypt(sample, callAesKey);
                    int seq = audioFrameSeq.incrementAndGet();
                    byte[] pktBytes = new UdpMediaPacket(
                            UdpMediaPacket.MEDIA_AUDIO, callId, seq, 0, 1, enc.iv(), enc.ciphertext()).encode();
                    sock.send(new DatagramPacket(pktBytes, pktBytes.length, serverAddr, serverUdpPort));
                }
            }
        } catch (Exception ignored) {
            // Audio mic optional on machines without a microphone
        } finally {
            closeMicQuietly();
        }
    }

    private static final class FrameAssembler {
        final byte[][] parts;
        int receivedCount = 0;

        FrameAssembler(int total) {
            this.parts = new byte[total][];
        }

        boolean addPart(int idx, byte[] data) {
            if (idx < 0 || idx >= parts.length) return false;
            if (parts[idx] == null) {
                parts[idx] = data;
                receivedCount++;
            }
            return receivedCount == parts.length;
        }

        byte[] assemble() {
            int totalLen = 0;
            for (byte[] p : parts) totalLen += p.length;
            byte[] out = new byte[totalLen];
            int pos = 0;
            for (byte[] p : parts) {
                System.arraycopy(p, 0, out, pos, p.length);
                pos += p.length;
            }
            return out;
        }
    }

    private void receiveLoop() {
        initSpeakerQuietly();
        byte[] buf = new byte[2048];
        int lastRenderedFrameId = -1;

        // Bounded LRU cache of in-progress frames (max 6 frames to keep latency low)
        Map<Integer, FrameAssembler> assemblers = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, FrameAssembler> eldest) {
                return size() > 6;
            }
        };

        while (active) {
            try {
                DatagramSocket sock = this.udpSocket;
                if (sock == null || sock.isClosed()) break;

                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                sock.receive(dp);

                UdpMediaPacket pkt = UdpMediaPacket.decode(dp.getData(), dp.getLength());
                if (pkt == null || pkt.getCallId() != callId) continue;
                if (pkt.getMediaType() == UdpMediaPacket.MEDIA_REGISTER) continue;

                byte[] plain = CryptoUtils.aesGcmDecrypt(pkt.getIv(), pkt.getData(), callAesKey);

                if (pkt.getMediaType() == UdpMediaPacket.MEDIA_AUDIO) {
                    SourceDataLine spk = this.speakerLine;
                    if (spk != null && spk.isOpen()) {
                        spk.write(plain, 0, plain.length);
                    }
                } else if (pkt.getMediaType() == UdpMediaPacket.MEDIA_VIDEO) {
                    int fid = pkt.getFrameId();
                    if (fid <= lastRenderedFrameId) continue;
                    int fragTotal = pkt.getFragTotal();
                    if (fragTotal <= 0 || fragTotal > 256) continue;
                    FrameAssembler asm = assemblers.computeIfAbsent(fid, k -> new FrameAssembler(fragTotal));
                    if (asm.addPart(pkt.getFragIndex(), plain)) {
                        assemblers.remove(fid);
                        lastRenderedFrameId = fid;
                        byte[] jpeg = asm.assemble();
                        BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
                        if (img != null && active) {
                            listener.onRemoteFrame(img);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Drop corrupted, late, or closing UDP datagrams
            }
        }
        closeSpeakerQuietly();
    }

    private void initSpeakerQuietly() {
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, AUDIO_FORMAT);
            if (AudioSystem.isLineSupported(info)) {
                SourceDataLine spk = (SourceDataLine) AudioSystem.getLine(info);
                spk.open(AUDIO_FORMAT, AUDIO_FRAME_BYTES * 8);
                spk.start();
                this.speakerLine = spk;
            }
        } catch (Exception ignored) {}
    }

    private void closeWebcamQuietly() {
        synchronized (webcamLock) {
            try {
                if (webcam != null && webcam.isOpen()) {
                    webcam.close();
                }
            } catch (Throwable ignored) {}
            webcam = null;
        }
    }

    private void closeMicQuietly() {
        TargetDataLine mic = this.micLine;
        this.micLine = null;
        if (mic != null) {
            try {
                mic.stop();
                mic.flush();
                mic.close();
            } catch (Exception ignored) {}
        }
    }

    private void closeSpeakerQuietly() {
        SourceDataLine spk = this.speakerLine;
        this.speakerLine = null;
        if (spk != null) {
            try {
                spk.stop();
                spk.flush();
                spk.close();
            } catch (Exception ignored) {}
        }
    }

    public void stop() {
        active = false;
        DatagramSocket sock = this.udpSocket;
        if (sock != null && !sock.isClosed()) {
            sock.close();
        }
        closeMicQuietly();
        closeSpeakerQuietly();
        // Close webcam in a short daemon thread if locked during capture so UI never freezes
        Thread cleaner = new Thread(this::closeWebcamQuietly, "Webcam-Cleanup");
        cleaner.setDaemon(true);
        cleaner.start();
    }
}
