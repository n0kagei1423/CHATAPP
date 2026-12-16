package com.chatapp.client;

import com.chatapp.client.ui.LoginDialog;
import com.chatapp.client.ui.TelegramTheme;
import com.formdev.flatlaf.FlatDarkLaf;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/**
 * Entry point for SecureChat E2EE Desktop Client (Telegram Night Mode UI).
 */
public class ChatClientApp {

    public static void main(String[] args) {
        String defaultHost = args.length >= 1 ? args[0] : "127.0.0.1";
        int defaultTcpPort = args.length >= 2 ? Integer.parseInt(args[1]) : 9000;

        try {
            UIManager.setLookAndFeel(new FlatDarkLaf());
            TelegramTheme.applyGlobalDefaults();
        } catch (Exception ignored) {}

        SwingUtilities.invokeLater(() -> {
            LoginDialog login = new LoginDialog(defaultHost, defaultTcpPort);
            login.setVisible(true);
        });
    }
}
