package com.chatapp.client.ui;

import com.chatapp.client.net.E2EEManager;
import com.chatapp.client.net.NetworkClient;
import com.chatapp.common.protocol.Packet;
import com.chatapp.common.protocol.PacketCodec.PayloadReader;
import com.chatapp.common.protocol.PacketType;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.io.File;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Refined Telegram-style Login & Registration screen with segmented mode toggle,
 * single leading primary CTA, hairline card surface, and synchronized MainFrame handoff.
 */
public class LoginDialog extends JFrame {

    private final JTextField hostField;
    private final JTextField portField;
    private final JTextField userField = new JTextField();
    private final JPasswordField passField = new JPasswordField();
    private final JButton modeSignInBtn = TelegramTheme.createPillButton("Sign In", TelegramTheme.BG_ITEM_SELECTED, TelegramTheme.TEXT_PRIMARY);
    private final JButton modeRegisterBtn = TelegramTheme.createPillButton("Register", TelegramTheme.BG_INPUT_PILL, TelegramTheme.TEXT_SECONDARY);
    private final JButton submitBtn = TelegramTheme.createPillButton("Continue to SecureChat", TelegramTheme.ACCENT_BLUE, Color.WHITE);
    private final JLabel statusLabel = new JLabel(" ");
    private boolean registerMode = false;

    public LoginDialog(String defaultHost, int defaultTcpPort) {
        super("SecureChat: Sign In");
        this.hostField = new JTextField(defaultHost);
        this.portField = new JTextField(String.valueOf(defaultTcpPort));

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(520, 600);
        setLocationRelativeTo(null);
        setResizable(false);

        TelegramTheme.WallpaperPanel backdrop = new TelegramTheme.WallpaperPanel();
        backdrop.setLayout(new GridBagLayout());

        TelegramTheme.RoundedPanel card = new TelegramTheme.RoundedPanel(
                18, TelegramTheme.BG_SIDEBAR, TelegramTheme.BORDER_HAIRLINE);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createEmptyBorder(28, 32, 26, 32));
        card.setPreferredSize(new Dimension(436, 510));

        // Top brand row (asymmetric left-aligned)
        JPanel brandRow = new JPanel(new BorderLayout(14, 0));
        brandRow.setOpaque(false);
        brandRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        brandRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel emblem = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(TelegramTheme.ACCENT_BLUE);
                g2.fillOval(0, 2, 48, 48);
                TelegramIcons.paperPlane(26, Color.WHITE).paintIcon(this, g2, 10, 13);
                g2.dispose();
            }
        };
        emblem.setOpaque(false);
        emblem.setPreferredSize(new Dimension(52, 52));

        JPanel titleCol = new JPanel(new BorderLayout(0, 2));
        titleCol.setOpaque(false);
        JLabel title = new JLabel("SecureChat");
        title.setFont(TelegramTheme.font(Font.BOLD, 28));
        title.setForeground(TelegramTheme.TEXT_PRIMARY);
        JLabel subtitle = new JLabel("RSA-2048 & AES-256-GCM End-to-End",
                TelegramIcons.shieldCheck(13, TelegramTheme.ACCENT_E2EE), JLabel.LEFT);
        subtitle.setIconTextGap(5);
        subtitle.setFont(TelegramTheme.font(Font.PLAIN, 11));
        subtitle.setForeground(TelegramTheme.TEXT_SECONDARY);
        titleCol.add(title, BorderLayout.NORTH);
        titleCol.add(subtitle, BorderLayout.SOUTH);

        brandRow.add(emblem, BorderLayout.WEST);
        brandRow.add(titleCol, BorderLayout.CENTER);

        // Segmented Sign In / Register switcher
        TelegramTheme.RoundedPanel switcher = new TelegramTheme.RoundedPanel(12, TelegramTheme.BG_INPUT_PILL);
        switcher.setLayout(new GridLayout(1, 2, 4, 0));
        switcher.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        switcher.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        switcher.setAlignmentX(Component.LEFT_ALIGNMENT);
        modeSignInBtn.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        modeRegisterBtn.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        switcher.add(modeSignInBtn);
        switcher.add(modeRegisterBtn);

        // Server Host & Port row
        JPanel serverRow = new JPanel(new BorderLayout(8, 0));
        serverRow.setOpaque(false);
        serverRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        serverRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        styleInput(hostField, "Server IP or hostname");
        styleInput(portField, "Port");
        portField.setPreferredSize(new Dimension(82, 38));
        serverRow.add(hostField, BorderLayout.CENTER);
        serverRow.add(portField, BorderLayout.EAST);

        styleInput(userField, "Enter your username");
        userField.setAlignmentX(Component.LEFT_ALIGNMENT);
        styleInput(passField, "Enter your password");
        passField.setAlignmentX(Component.LEFT_ALIGNMENT);

        submitBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        submitBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));

        statusLabel.setFont(TelegramTheme.font(Font.PLAIN, 12));
        statusLabel.setForeground(TelegramTheme.ACCENT_RED);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        card.add(brandRow);
        card.add(Box.createVerticalStrut(20));
        card.add(switcher);
        card.add(Box.createVerticalStrut(18));
        card.add(fieldLabel("SERVER ENDPOINT"));
        card.add(Box.createVerticalStrut(5));
        card.add(serverRow);
        card.add(Box.createVerticalStrut(14));
        card.add(fieldLabel("USERNAME"));
        card.add(Box.createVerticalStrut(5));
        card.add(userField);
        card.add(Box.createVerticalStrut(14));
        card.add(fieldLabel("PASSWORD"));
        card.add(Box.createVerticalStrut(5));
        card.add(passField);
        card.add(Box.createVerticalStrut(22));
        card.add(submitBtn);
        card.add(Box.createVerticalStrut(12));
        card.add(statusLabel);

        backdrop.add(card);
        setContentPane(backdrop);

        modeSignInBtn.addActionListener(e -> setMode(false));
        modeRegisterBtn.addActionListener(e -> setMode(true));
        submitBtn.addActionListener(e -> authenticate(registerMode));
        passField.addActionListener(e -> authenticate(registerMode));
        setMode(false);
    }

    private void setMode(boolean isRegister) {
        this.registerMode = isRegister;
        modeSignInBtn.setBackground(!isRegister ? TelegramTheme.BG_ITEM_SELECTED : TelegramTheme.BG_INPUT_PILL);
        modeSignInBtn.setForeground(!isRegister ? TelegramTheme.TEXT_PRIMARY : TelegramTheme.TEXT_SECONDARY);
        modeRegisterBtn.setBackground(isRegister ? TelegramTheme.BG_ITEM_SELECTED : TelegramTheme.BG_INPUT_PILL);
        modeRegisterBtn.setForeground(isRegister ? TelegramTheme.TEXT_PRIMARY : TelegramTheme.TEXT_SECONDARY);
        submitBtn.setText(isRegister ? "Create Encrypted Account" : "Sign In to SecureChat");
        statusLabel.setText(" ");
    }

    private JLabel fieldLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(TelegramTheme.font(Font.BOLD, 10.5f));
        l.setForeground(TelegramTheme.TEXT_SECONDARY);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private void styleInput(JTextField field, String placeholder) {
        field.setFont(TelegramTheme.font(Font.PLAIN, 13.5f));
        field.setBackground(TelegramTheme.BG_INPUT_PILL);
        field.setForeground(TelegramTheme.TEXT_PRIMARY);
        field.setCaretColor(TelegramTheme.ACCENT_BLUE);
        field.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        field.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        field.setPreferredSize(new Dimension(260, 38));
        field.putClientProperty("JTextField.placeholderText", placeholder);
    }

    private void authenticate(boolean isRegister) {
        String host = hostField.getText().trim();
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException ex) {
            showError("Invalid port number.");
            return;
        }
        String username = userField.getText().trim();
        String password = new String(passField.getPassword());
        if (username.isEmpty() || password.isEmpty()) {
            showError("Enter both username and password.");
            return;
        }

        setInputsEnabled(false);
        submitBtn.setText(isRegister ? "Creating RSA-2048 Identity..." : "Signing In...");
        statusLabel.setForeground(TelegramTheme.ACCENT_BLUE);
        statusLabel.setText("Connecting to " + host + ":" + port + "...");

        new Thread(() -> {
            NetworkClient client = new NetworkClient(host, port);
            try {
                CompletableFuture<Packet> authFuture = new CompletableFuture<>();
                client.setPacketListener(new NetworkClient.PacketListener() {
                    @Override
                    public void onPacket(Packet packet) {
                        if (packet.getType() == PacketType.AUTH_OK || packet.getType() == PacketType.AUTH_FAIL) {
                            authFuture.complete(packet);
                        }
                    }

                    @Override
                    public void onDisconnected(String reason) {
                        if (!authFuture.isDone()) {
                            authFuture.completeExceptionally(new RuntimeException(reason));
                        }
                    }
                });

                client.connect();
                if (isRegister) {
                    client.sendRegister(username, password);
                } else {
                    client.sendLogin(username, password);
                }

                Packet res = authFuture.get(10, TimeUnit.SECONDS);
                PayloadReader r = new PayloadReader(res.getPayload());
                if (res.getType() == PacketType.AUTH_FAIL) {
                    String err = r.readString();
                    client.disconnect();
                    showError(err);
                    return;
                }

                String loggedInUser = r.readString();
                int udpPort = r.readInt();
                client.setServerUdpPort(udpPort);

                E2EEManager e2ee = new E2EEManager(loggedInUser, new File("data/keys"));

                SwingUtilities.invokeAndWait(() -> {
                    MainFrame mainFrame = new MainFrame(client, e2ee);
                    mainFrame.setVisible(true);
                    dispose();
                });

                client.sendPublicKeyRegister(e2ee.getPublicKeyEncoded());
            } catch (Exception ex) {
                client.disconnect();
                showError("Connection failed: " + ex.getMessage());
            }
        }, "Auth-Thread").start();
    }

    private void showError(String msg) {
        SwingUtilities.invokeLater(() -> {
            statusLabel.setForeground(TelegramTheme.ACCENT_RED);
            statusLabel.setText(msg);
            setInputsEnabled(true);
            submitBtn.setText(registerMode ? "Create Encrypted Account" : "Sign In to SecureChat");
        });
    }

    private void setInputsEnabled(boolean enabled) {
        hostField.setEnabled(enabled);
        portField.setEnabled(enabled);
        userField.setEnabled(enabled);
        passField.setEnabled(enabled);
        modeSignInBtn.setEnabled(enabled);
        modeRegisterBtn.setEnabled(enabled);
        submitBtn.setEnabled(enabled);
    }
}
