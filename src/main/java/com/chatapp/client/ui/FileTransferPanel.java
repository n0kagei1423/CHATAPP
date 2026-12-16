package com.chatapp.client.ui;

import com.chatapp.client.net.FileTransferManager;
import com.chatapp.client.net.FileTransferManager.TransferState;
import com.chatapp.common.model.FileTransferMeta;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Telegram-styled File Transfer Drawer (vector icons, zero broken emojis).
 */
public class FileTransferPanel extends JPanel {

    private final FileTransferManager manager;
    private final JPanel listContainer = new JPanel();
    private final Map<String, TransferCard> cards = new ConcurrentHashMap<>();

    public FileTransferPanel(FileTransferManager manager) {
        this.manager = manager;
        setLayout(new BorderLayout());
        setBackground(TelegramTheme.BG_SIDEBAR);
        setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, TelegramTheme.BORDER_SUBTLE));
        setPreferredSize(new Dimension(600, 168));

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(TelegramTheme.BG_SIDEBAR);
        header.setBorder(BorderFactory.createEmptyBorder(6, 14, 4, 10));
        JLabel hdrLabel = new JLabel("Encrypted File Transfers (64KB Chunking, AES-256-GCM)",
                TelegramIcons.paperclip(14, TelegramTheme.ACCENT_BLUE), JLabel.LEFT);
        hdrLabel.setIconTextGap(6);
        hdrLabel.setFont(TelegramTheme.font(Font.BOLD, 11.5f));
        hdrLabel.setForeground(TelegramTheme.TEXT_SECONDARY);

        JButton hideBtn = TelegramTheme.createCircleIconButton(
                TelegramIcons.close(14, TelegramTheme.TEXT_SECONDARY),
                null, TelegramTheme.BG_ITEM_HOVER, 26, "Hide transfer drawer");
        hideBtn.addActionListener(e -> setVisible(false));
        header.add(hdrLabel, BorderLayout.WEST);
        header.add(hideBtn, BorderLayout.EAST);

        listContainer.setLayout(new BoxLayout(listContainer, BoxLayout.Y_AXIS));
        listContainer.setBackground(TelegramTheme.BG_SIDEBAR);
        listContainer.setBorder(BorderFactory.createEmptyBorder(2, 12, 8, 12));

        JScrollPane scroll = new JScrollPane(listContainer);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(TelegramTheme.BG_SIDEBAR);

        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        setVisible(false);
    }

    public void addTransfer(String transferId, FileTransferMeta meta, boolean outgoing) {
        SwingUtilities.invokeLater(() -> {
            setVisible(true);
            TransferCard card = new TransferCard(transferId, meta, outgoing);
            cards.put(transferId, card);
            listContainer.add(card, 0);
            listContainer.add(Box.createVerticalStrut(6), 1);
            listContainer.revalidate();
            listContainer.repaint();
            revalidate();
        });
    }

    public void updateProgress(String transferId, long transferred, long total, double speedMBps, TransferState state) {
        SwingUtilities.invokeLater(() -> {
            TransferCard card = cards.get(transferId);
            if (card != null) {
                card.update(transferred, total, speedMBps, state);
            }
        });
    }

    public void markFinished(String transferId, File savedFile, boolean verified, String message) {
        SwingUtilities.invokeLater(() -> {
            TransferCard card = cards.get(transferId);
            if (card != null) {
                card.finish(verified, message);
            }
        });
    }

    private final class TransferCard extends TelegramTheme.RoundedPanel {
        private final String transferId;
        private final JProgressBar progressBar = new JProgressBar(0, 100);
        private final JLabel statusLabel = new JLabel("Initializing...");
        private final JButton pauseResumeBtn = TelegramTheme.createPillButton("Pause", TelegramTheme.BG_INPUT_PILL, TelegramTheme.TEXT_PRIMARY);
        private final JButton cancelBtn = TelegramTheme.createPillButton("Cancel", new Color(90, 42, 48), TelegramTheme.TEXT_PRIMARY);
        private boolean isPaused = false;

        TransferCard(String transferId, FileTransferMeta meta, boolean outgoing) {
            super(12, TelegramTheme.BUBBLE_INCOMING, TelegramTheme.BORDER_HAIRLINE);
            this.transferId = transferId;
            setLayout(new BorderLayout(8, 5));
            setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 92));

            String dir = outgoing ? "Sending to " + meta.target() : "Receiving from " + meta.sender();
            JLabel title = new JLabel(dir + ": " + meta.fileName() + " (" + formatSize(meta.fileSize()) + ")");
            title.setFont(TelegramTheme.font(Font.BOLD, 12));
            title.setForeground(TelegramTheme.TEXT_PRIMARY);

            progressBar.setStringPainted(true);
            progressBar.setForeground(TelegramTheme.ACCENT_BLUE);
            progressBar.setBackground(TelegramTheme.BG_CHAT_CANVAS);
            progressBar.setPreferredSize(new Dimension(200, 16));

            statusLabel.setFont(TelegramTheme.font(Font.PLAIN, 11));
            statusLabel.setForeground(TelegramTheme.TEXT_SECONDARY);

            pauseResumeBtn.setFont(TelegramTheme.font(Font.BOLD, 11));
            pauseResumeBtn.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
            cancelBtn.setFont(TelegramTheme.font(Font.BOLD, 11));
            cancelBtn.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));

            JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            controls.setOpaque(false);
            controls.add(pauseResumeBtn);
            controls.add(cancelBtn);

            pauseResumeBtn.addActionListener(e -> {
                if (!isPaused) {
                    isPaused = true;
                    pauseResumeBtn.setText("Resume");
                    manager.pauseTransfer(this.transferId);
                } else {
                    isPaused = false;
                    pauseResumeBtn.setText("Pause");
                    manager.resumeTransfer(this.transferId);
                }
            });

            cancelBtn.addActionListener(e -> manager.cancelTransfer(this.transferId, true));

            JPanel top = new JPanel(new BorderLayout());
            top.setOpaque(false);
            top.add(title, BorderLayout.WEST);
            top.add(controls, BorderLayout.EAST);

            add(top, BorderLayout.NORTH);
            add(progressBar, BorderLayout.CENTER);
            add(statusLabel, BorderLayout.SOUTH);
        }

        void update(long transferred, long total, double speedMBps, TransferState state) {
            int pct = total > 0 ? (int) Math.min(100, (transferred * 100L) / total) : 100;
            progressBar.setValue(pct);
            String speedText = speedMBps > 0.01 ? String.format(", %.2f MB/s", speedMBps) : "";
            statusLabel.setText(state.name() + ": " + formatSize(transferred) + " / " + formatSize(total) + speedText);
            if (state == TransferState.PAUSED) {
                isPaused = true;
                pauseResumeBtn.setText("Resume");
            } else if (state == TransferState.TRANSFERRING) {
                isPaused = false;
                pauseResumeBtn.setText("Pause");
            }
        }

        void finish(boolean verified, String message) {
            pauseResumeBtn.setEnabled(false);
            cancelBtn.setEnabled(false);
            if (verified) {
                progressBar.setValue(100);
                progressBar.setForeground(TelegramTheme.ACCENT_GREEN);
                statusLabel.setForeground(TelegramTheme.ACCENT_E2EE);
            } else {
                statusLabel.setForeground(TelegramTheme.ACCENT_RED);
            }
            statusLabel.setText(message);
        }
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format("%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.2f MB", mb);
        return String.format("%.2f GB", mb / 1024.0);
    }
}
