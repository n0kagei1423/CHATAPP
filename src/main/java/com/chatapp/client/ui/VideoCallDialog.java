package com.chatapp.client.ui;

import com.chatapp.client.net.MediaCallManager;
import com.chatapp.client.net.MediaCallManager.VideoSource;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Telegram-styled Video & Audio Call Dialog with crisp vector icons (zero broken emojis).
 */
public class VideoCallDialog extends JDialog implements MediaCallManager.MediaListener {

    private final VideoCanvas canvas;
    private final JLabel statusLabel;
    private final JLabel timerLabel = new JLabel("00:00");
    private final JButton muteBtn = TelegramTheme.createPillButton("Mute", TelegramTheme.BG_INPUT_PILL, TelegramTheme.TEXT_PRIMARY);
    private final JButton camBtn = TelegramTheme.createPillButton("Cam On", TelegramTheme.BG_INPUT_PILL, TelegramTheme.TEXT_PRIMARY);
    private final JComboBox<VideoSource> sourceCombo = new JComboBox<>(VideoSource.values());
    private final JButton endBtn = TelegramTheme.createPillButton("End Call", TelegramTheme.ACCENT_RED, Color.WHITE);

    private volatile MediaCallManager mediaManager;
    private final Runnable onEndCallback;
    private final Timer callTimer;
    private final Timer pulseTimer;
    private int elapsedSeconds = 0;
    private boolean updatingSourceCombo = false;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public VideoCallDialog(Frame owner, String peerUsername, int callId, String initialStatus, Runnable onEndCallback) {
        super(owner, "Video Call: " + peerUsername, false);
        this.onEndCallback = onEndCallback;
        this.canvas = new VideoCanvas(peerUsername);
        this.statusLabel = new JLabel(
                initialStatus != null ? initialStatus : "Connecting...",
                TelegramIcons.lock(13, TelegramTheme.ACCENT_E2EE),
                JLabel.LEFT);
        this.statusLabel.setIconTextGap(6);

        setSize(820, 590);
        setMinimumSize(new Dimension(620, 440));
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout());
        getContentPane().setBackground(TelegramTheme.BG_CHAT_CANVAS);

        // Top Telegram header bar
        JPanel topBar = new JPanel(new BorderLayout(12, 0));
        topBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, TelegramTheme.BORDER_SUBTLE),
                BorderFactory.createEmptyBorder(10, 16, 10, 16)
        ));
        topBar.setBackground(TelegramTheme.BG_HEADER);

        JPanel leftInfo = new JPanel(new BorderLayout(0, 2));
        leftInfo.setOpaque(false);
        JLabel peerTitleLabel = new JLabel(peerUsername);
        peerTitleLabel.setFont(TelegramTheme.font(Font.BOLD, 15));
        peerTitleLabel.setForeground(TelegramTheme.TEXT_PRIMARY);
        statusLabel.setFont(TelegramTheme.font(Font.PLAIN, 12));
        statusLabel.setForeground(TelegramTheme.ACCENT_E2EE);
        leftInfo.add(peerTitleLabel, BorderLayout.NORTH);
        leftInfo.add(statusLabel, BorderLayout.SOUTH);

        JPanel rightInfo = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        rightInfo.setOpaque(false);
        JLabel idTag = new JLabel("Call #" + callId);
        idTag.setFont(TelegramTheme.mono(11.5f));
        idTag.setForeground(TelegramTheme.TEXT_SECONDARY);
        timerLabel.setFont(TelegramTheme.mono(14));
        timerLabel.setForeground(TelegramTheme.TEXT_PRIMARY);
        rightInfo.add(idTag);
        rightInfo.add(timerLabel);

        topBar.add(leftInfo, BorderLayout.WEST);
        topBar.add(rightInfo, BorderLayout.EAST);

        // Bottom control dock with vector icons
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 12));
        controls.setBackground(TelegramTheme.BG_HEADER);
        controls.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, TelegramTheme.BORDER_SUBTLE));

        muteBtn.setIcon(TelegramIcons.mic(16, TelegramTheme.TEXT_PRIMARY));
        muteBtn.setIconTextGap(6);
        camBtn.setIcon(TelegramIcons.videoCamera(16, TelegramTheme.TEXT_PRIMARY));
        camBtn.setIconTextGap(6);
        endBtn.setIcon(TelegramIcons.phone(16, Color.WHITE));
        endBtn.setIconTextGap(6);

        sourceCombo.setBackground(TelegramTheme.BG_INPUT_PILL);
        sourceCombo.setForeground(TelegramTheme.TEXT_PRIMARY);
        sourceCombo.setFont(TelegramTheme.font(Font.PLAIN, 12.5f));
        sourceCombo.setPrototypeDisplayValue(VideoSource.SCREEN_SHARE);
        sourceCombo.setPreferredSize(new Dimension(145, 36));
        sourceCombo.setFocusable(false);

        muteBtn.setEnabled(false);
        camBtn.setEnabled(false);
        sourceCombo.setEnabled(false);

        controls.add(muteBtn);
        controls.add(camBtn);
        controls.add(sourceCombo);
        controls.add(endBtn);

        add(topBar, BorderLayout.NORTH);
        add(canvas, BorderLayout.CENTER);
        add(controls, BorderLayout.SOUTH);

        muteBtn.addActionListener(e -> {
            MediaCallManager mgr = this.mediaManager;
            if (mgr != null) {
                boolean muted = !mgr.isMicMuted();
                mgr.setMicMuted(muted);
                muteBtn.setText(muted ? "Unmute" : "Mute");
                muteBtn.setIcon(muted
                        ? TelegramIcons.micOff(16, Color.WHITE)
                        : TelegramIcons.mic(16, TelegramTheme.TEXT_PRIMARY));
                muteBtn.setBackground(muted ? new Color(180, 70, 70) : TelegramTheme.BG_INPUT_PILL);
            }
        });

        camBtn.addActionListener(e -> {
            MediaCallManager mgr = this.mediaManager;
            if (mgr != null) {
                boolean off = !mgr.isCamDisabled();
                mgr.setCamDisabled(off);
                camBtn.setText(off ? "Cam Off" : "Cam On");
                camBtn.setIcon(off
                        ? TelegramIcons.videoCameraOff(16, Color.WHITE)
                        : TelegramIcons.videoCamera(16, TelegramTheme.TEXT_PRIMARY));
                camBtn.setBackground(off ? new Color(180, 70, 70) : TelegramTheme.BG_INPUT_PILL);
            }
        });

        sourceCombo.addActionListener(e -> {
            if (updatingSourceCombo) return;
            MediaCallManager mgr = this.mediaManager;
            if (mgr != null) {
                VideoSource selected = (VideoSource) sourceCombo.getSelectedItem();
                if (selected != null) {
                    mgr.setVideoSource(selected);
                }
            }
        });

        endBtn.addActionListener(e -> closeAndNotify());

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeAndNotify();
            }
        });

        callTimer = new Timer(1000, e -> {
            elapsedSeconds++;
            timerLabel.setText(String.format("%02d:%02d", elapsedSeconds / 60, elapsedSeconds % 60));
        });

        pulseTimer = new Timer(60, e -> canvas.tickPulse());
        pulseTimer.start();
    }

    public void attachMediaManager(MediaCallManager manager) {
        this.mediaManager = manager;
        SwingUtilities.invokeLater(() -> {
            if (closed.get()) return;
            statusLabel.setText("E2EE AES-256-GCM UDP Active");
            canvas.setOverlayText("Connecting encrypted video stream...");
            muteBtn.setEnabled(true);
            camBtn.setEnabled(true);
            sourceCombo.setEnabled(true);
            callTimer.start();
        });
    }

    public void closeFromRemote() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        MediaCallManager mgr = this.mediaManager;
        this.mediaManager = null;
        if (mgr != null) {
            mgr.stop();
        }
        SwingUtilities.invokeLater(() -> {
            callTimer.stop();
            pulseTimer.stop();
            dispose();
        });
    }

    private void closeAndNotify() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        MediaCallManager mgr = this.mediaManager;
        this.mediaManager = null;
        if (mgr != null) {
            mgr.stop();
        }
        SwingUtilities.invokeLater(() -> {
            callTimer.stop();
            pulseTimer.stop();
            dispose();
        });
        if (onEndCallback != null) {
            onEndCallback.run();
        }
    }

    @Override
    public void onLocalFrame(BufferedImage frame) {
        if (!closed.get()) {
            canvas.setLocalFrame(frame);
        }
    }

    @Override
    public void onRemoteFrame(BufferedImage frame) {
        if (!closed.get()) {
            canvas.setRemoteFrame(frame);
        }
    }

    @Override
    public void onStatusChanged(String status) {
        SwingUtilities.invokeLater(() -> {
            if (closed.get()) return;
            statusLabel.setText(status);
            MediaCallManager mgr = this.mediaManager;
            if (mgr != null) {
                VideoSource actual = mgr.getVideoSource();
                if (sourceCombo.getSelectedItem() != actual) {
                    updatingSourceCombo = true;
                    try {
                        sourceCombo.setSelectedItem(actual);
                    } finally {
                        updatingSourceCombo = false;
                    }
                }
            }
        });
    }

    private static final class VideoCanvas extends JPanel {
        private final String peerName;
        private volatile BufferedImage remoteFrame;
        private volatile BufferedImage localFrame;
        private volatile String overlayText = "Ringing...";
        private int pulseTick = 0;

        VideoCanvas(String peerName) {
            this.peerName = peerName;
            setBackground(TelegramTheme.BG_CHAT_CANVAS);
            setPreferredSize(new Dimension(780, 460));
        }

        void setOverlayText(String text) {
            this.overlayText = text;
            repaint();
        }

        void tickPulse() {
            if (remoteFrame == null) {
                pulseTick++;
                repaint();
            }
        }

        void setRemoteFrame(BufferedImage img) {
            this.remoteFrame = img;
            repaint();
        }

        void setLocalFrame(BufferedImage img) {
            this.localFrame = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            int w = getWidth();
            int h = getHeight();

            BufferedImage rf = this.remoteFrame;
            if (rf != null) {
                double imgAspect = (double) rf.getWidth() / rf.getHeight();
                double panelAspect = (double) w / Math.max(1, h);
                int drawW, drawH;
                if (panelAspect > imgAspect) {
                    drawH = h;
                    drawW = (int) Math.round(h * imgAspect);
                } else {
                    drawW = w;
                    drawH = (int) Math.round(w / imgAspect);
                }
                int dx = (w - drawW) / 2;
                int dy = (h - drawH) / 2;
                g2.drawImage(rf, dx, dy, drawW, drawH, null);
            } else {
                int cx = w / 2;
                int cy = h / 2 - 22;
                int ring = 62 + (int) (Math.sin(pulseTick * 0.12) * 14);
                g2.setColor(new Color(42, 171, 238, 45));
                g2.fillOval(cx - ring, cy - ring, ring * 2, ring * 2);
                TelegramTheme.paintAvatar(g2, cx - 48, cy - 48, 96, peerName, false, false);

                g2.setColor(TelegramTheme.TEXT_PRIMARY);
                g2.setFont(TelegramTheme.font(Font.BOLD, 18));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(peerName, cx - fm.stringWidth(peerName) / 2, cy + 78);

                g2.setColor(TelegramTheme.TEXT_SECONDARY);
                g2.setFont(TelegramTheme.font(Font.PLAIN, 13));
                FontMetrics fm2 = g2.getFontMetrics();
                String msg = overlayText;
                g2.drawString(msg, cx - fm2.stringWidth(msg) / 2, cy + 102);
            }

            BufferedImage lf = this.localFrame;
            if (lf != null) {
                int pipW = Math.min(210, Math.max(140, w / 4));
                int pipH = (pipW * 3) / 4;
                int x = w - pipW - 18;
                int y = h - pipH - 18;

                RoundRectangle2D clip = new RoundRectangle2D.Float(x, y, pipW, pipH, 14, 14);
                Graphics2D gPip = (Graphics2D) g2.create();
                gPip.setClip(clip);
                gPip.drawImage(lf, x, y, pipW, pipH, null);
                gPip.dispose();

                g2.setColor(TelegramTheme.ACCENT_BLUE);
                g2.setStroke(new BasicStroke(2f));
                g2.draw(clip);
            }
            g2.dispose();
        }
    }

    /**
     * Non-blocking Telegram-style Incoming Call dialog that auto-closes if caller hangs up.
     */
    public static final class IncomingCallDialog extends JDialog {
        private final AtomicBoolean handled = new AtomicBoolean(false);

        public IncomingCallDialog(Frame owner, String caller, int callId, Runnable onAccept, Runnable onDecline) {
            super(owner, "Incoming Video Call", false);
            setSize(340, 295);
            setResizable(false);
            setLocationRelativeTo(owner);
            getContentPane().setBackground(TelegramTheme.BG_SIDEBAR);
            setLayout(new BorderLayout(0, 12));

            JPanel center = new JPanel(new BorderLayout(0, 8));
            center.setOpaque(false);
            center.setBorder(BorderFactory.createEmptyBorder(24, 24, 10, 24));

            JPanel avatarPanel = new JPanel() {
                @Override
                protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    TelegramTheme.paintAvatar((Graphics2D) g, (getWidth() - 76) / 2, 4, 76, caller, false, true);
                }
            };
            avatarPanel.setOpaque(false);
            avatarPanel.setPreferredSize(new Dimension(280, 86));

            JLabel nameLbl = new JLabel(caller, SwingConstants.CENTER);
            nameLbl.setFont(TelegramTheme.font(Font.BOLD, 19));
            nameLbl.setForeground(TelegramTheme.TEXT_PRIMARY);

            JLabel subLbl = new JLabel("Encrypted Video Call (#" + callId + ")",
                    TelegramIcons.lock(13, TelegramTheme.ACCENT_E2EE), SwingConstants.CENTER);
            subLbl.setIconTextGap(6);
            subLbl.setFont(TelegramTheme.font(Font.PLAIN, 12.5f));
            subLbl.setForeground(TelegramTheme.ACCENT_E2EE);

            center.add(avatarPanel, BorderLayout.NORTH);
            center.add(nameLbl, BorderLayout.CENTER);
            center.add(subLbl, BorderLayout.SOUTH);

            JPanel actions = new JPanel(new FlowLayout(FlowLayout.CENTER, 18, 16));
            actions.setOpaque(false);
            JButton acceptBtn = TelegramTheme.createPillButton("Accept", TelegramTheme.ACCENT_GREEN, Color.WHITE);
            acceptBtn.setIcon(TelegramIcons.videoCamera(15, Color.WHITE));
            acceptBtn.setIconTextGap(6);
            JButton declineBtn = TelegramTheme.createPillButton("Decline", TelegramTheme.ACCENT_RED, Color.WHITE);
            declineBtn.setIcon(TelegramIcons.close(14, Color.WHITE));
            declineBtn.setIconTextGap(6);
            actions.add(declineBtn);
            actions.add(acceptBtn);

            add(center, BorderLayout.CENTER);
            add(actions, BorderLayout.SOUTH);

            acceptBtn.addActionListener(e -> {
                if (handled.compareAndSet(false, true)) {
                    dispose();
                    onAccept.run();
                }
            });
            declineBtn.addActionListener(e -> {
                if (handled.compareAndSet(false, true)) {
                    dispose();
                    onDecline.run();
                }
            });
            addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    if (handled.compareAndSet(false, true)) {
                        onDecline.run();
                    }
                }
            });
        }

        public void dismissFromRemote() {
            if (handled.compareAndSet(false, true)) {
                SwingUtilities.invokeLater(this::dispose);
            }
        }
    }
}
