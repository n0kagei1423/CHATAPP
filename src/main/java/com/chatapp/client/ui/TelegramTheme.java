package com.chatapp.client.ui;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Semantic design tokens and reusable Swing primitives for SecureChat Desktop
 * (Telegram Night Mode architecture: single source of truth for surface, border,
 * text, accent, destructive, and interactive states).
 */
public final class TelegramTheme {

    // Surface Tokens (layered dark navy elevation)
    public static final Color BG_RAIL          = new Color(14, 22, 33);   // #0E1621 far-left rail
    public static final Color BG_CHAT_CANVAS   = new Color(11, 18, 28);   // #0B121C deep chat canvas
    public static final Color BG_SIDEBAR       = new Color(23, 33, 43);   // #17212B conversation list
    public static final Color BG_HEADER        = new Color(23, 33, 43);   // #17212B top/bottom bars
    public static final Color BG_SURFACE_ALT   = new Color(28, 40, 53);   // #1C2835 elevated cards
    public static final Color BG_INPUT_PILL    = new Color(36, 47, 61);   // #242F3D input fields
    public static final Color BG_ITEM_HOVER    = new Color(32, 43, 54);   // #202B36 hover state
    public static final Color BG_ITEM_SELECTED = new Color(43, 82, 120);  // #2B5278 selected state

    // Message Bubble Tokens
    public static final Color BUBBLE_OUTGOING  = new Color(43, 82, 120);  // #2B5278
    public static final Color BUBBLE_OUT_EDGE  = new Color(58, 104, 148);
    public static final Color BUBBLE_INCOMING  = new Color(24, 37, 51);   // #182533
    public static final Color BUBBLE_IN_EDGE   = new Color(36, 54, 72);
    public static final Color BUBBLE_SYSTEM    = new Color(24, 37, 51, 225);

    // Semantic Intent Tokens (one primary accent + status tokens)
    public static final Color ACCENT_BLUE      = new Color(42, 171, 238); // #2AABEE primary action
    public static final Color ACCENT_BLUE_HOV  = new Color(64, 186, 248);
    public static final Color ACCENT_BLUE_ACT  = new Color(32, 146, 206);
    public static final Color ACCENT_GREEN     = new Color(77, 205, 94);  // #4DCD5E online / accept
    public static final Color ACCENT_E2EE      = new Color(102, 214, 158);
    public static final Color ACCENT_RED       = new Color(223, 63, 64);  // #DF3F40 destructive
    public static final Color ACCENT_RED_HOV   = new Color(238, 82, 83);

    // Typography & Hairline Border Tokens
    public static final Color TEXT_PRIMARY     = new Color(242, 245, 248);
    public static final Color TEXT_SECONDARY   = new Color(138, 156, 174);
    public static final Color TEXT_MUTED       = new Color(104, 120, 136);
    public static final Color TEXT_TIME_OUT    = new Color(156, 198, 232);
    public static final Color BORDER_SUBTLE    = new Color(18, 28, 38);
    public static final Color BORDER_HAIRLINE  = new Color(38, 52, 68);

    private static final Color[] AVATAR_COLORS = {
            new Color(225, 112, 118),
            new Color(242, 158, 102),
            new Color(158, 140, 226),
            new Color(114, 194, 96),
            new Color(92, 166, 222),
            new Color(232, 116, 168),
            new Color(94, 198, 206)
    };

    private static final String FONT_FAMILY = resolveFontFamily();

    private TelegramTheme() {}

    private static String resolveFontFamily() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return "Segoe UI";
        if (os.contains("mac")) return "SF Pro Text";
        return "SansSerif";
    }

    public static Font font(int style, float size) {
        return new Font(FONT_FAMILY, style, Math.round(size));
    }

    public static Font mono(float size) {
        return new Font("Consolas", Font.PLAIN, Math.round(size));
    }

    public static void applyGlobalDefaults() {
        UIManager.put("defaultFont", font(Font.PLAIN, 13));
        UIManager.put("Panel.background", BG_SIDEBAR);
        UIManager.put("Viewport.background", BG_SIDEBAR);
        UIManager.put("ScrollPane.background", BG_SIDEBAR);
        UIManager.put("OptionPane.background", BG_SIDEBAR);
        UIManager.put("OptionPane.messageForeground", TEXT_PRIMARY);

        UIManager.put("TextField.background", BG_INPUT_PILL);
        UIManager.put("TextField.foreground", TEXT_PRIMARY);
        UIManager.put("TextField.caretForeground", ACCENT_BLUE);
        UIManager.put("PasswordField.background", BG_INPUT_PILL);
        UIManager.put("PasswordField.foreground", TEXT_PRIMARY);
        UIManager.put("PasswordField.caretForeground", ACCENT_BLUE);

        UIManager.put("Component.arc", 10);
        UIManager.put("Button.arc", 12);
        UIManager.put("TextComponent.arc", 14);
        UIManager.put("ProgressBar.arc", 8);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.width", 7);
        UIManager.put("ScrollBar.thumb", new Color(48, 66, 84));
        UIManager.put("ScrollBar.hoverThumbColor", new Color(72, 98, 124));
        UIManager.put("ScrollBar.track", BG_CHAT_CANVAS);
        UIManager.put("Component.focusColor", ACCENT_BLUE);
        UIManager.put("Component.focusedBorderColor", ACCENT_BLUE);
        UIManager.put("ProgressBar.foreground", ACCENT_BLUE);
        UIManager.put("ProgressBar.background", BG_INPUT_PILL);
    }

    public static Color avatarColor(String key) {
        if (key == null || key.isEmpty()) return ACCENT_BLUE;
        int idx = Math.abs(key.hashCode()) % AVATAR_COLORS.length;
        return AVATAR_COLORS[idx];
    }

    public static String initials(String name) {
        if (name == null || name.isBlank()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2) {
            return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase();
        }
        return name.trim().substring(0, Math.min(2, name.trim().length())).toUpperCase();
    }

    public static void paintAvatar(Graphics2D g2, int x, int y, int size, String name, boolean isGroup, boolean online) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        Color base = avatarColor(name);
        Color top = new Color(
                Math.min(255, base.getRed() + 18),
                Math.min(255, base.getGreen() + 18),
                Math.min(255, base.getBlue() + 18));
        g2.setPaint(new GradientPaint(x, y, top, x, y + size, base.darker()));
        g2.fillOval(x, y, size, size);

        String label = isGroup ? "#" : initials(name);
        g2.setColor(Color.WHITE);
        g2.setFont(font(Font.BOLD, size * 0.38f));
        FontMetrics fm = g2.getFontMetrics();
        int tx = x + (size - fm.stringWidth(label)) / 2;
        int ty = y + (size - fm.getHeight()) / 2 + fm.getAscent();
        g2.drawString(label, tx, ty);

        if (!isGroup && online) {
            int dot = Math.max(10, size / 4);
            int dx = x + size - dot + 1;
            int dy = y + size - dot + 1;
            g2.setColor(BG_SIDEBAR);
            g2.fillOval(dx - 2, dy - 2, dot + 4, dot + 4);
            g2.setColor(ACCENT_GREEN);
            g2.fillOval(dx, dy, dot, dot);
        }
    }

    public static JButton createCircleIconButton(Icon icon, Color baseBg, Color hoverBg, int diameter, String tooltip) {
        JButton btn = new JButton(icon) {
            private boolean hovered = false;
            private boolean pressed = false;
            {
                addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { hovered = true; repaint(); }
                    @Override public void mouseExited(MouseEvent e) { hovered = false; pressed = false; repaint(); }
                    @Override public void mousePressed(MouseEvent e) { pressed = true; repaint(); }
                    @Override public void mouseReleased(MouseEvent e) { pressed = false; repaint(); }
                });
            }

            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color fill = baseBg;
                if (isEnabled()) {
                    if (pressed && hoverBg != null) fill = hoverBg.darker();
                    else if (hovered && hoverBg != null) fill = hoverBg;
                }
                if (fill != null) {
                    g2.setColor(fill);
                    g2.fillOval(1, 1, getWidth() - 2, getHeight() - 2);
                }
                if (isFocusOwner()) {
                    g2.setColor(ACCENT_BLUE);
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.drawOval(1, 1, getWidth() - 3, getHeight() - 3);
                }
                g2.dispose();
                super.paintComponent(g);
            }
        };
        btn.setToolTipText(tooltip);
        btn.setPreferredSize(new Dimension(diameter, diameter));
        btn.setMinimumSize(new Dimension(diameter, diameter));
        btn.setMaximumSize(new Dimension(diameter, diameter));
        btn.setBorderPainted(false);
        btn.setContentAreaFilled(false);
        btn.setFocusPainted(false);
        btn.setOpaque(false);
        btn.setMargin(new Insets(0, 0, 0, 0));
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return btn;
    }

    public static JButton createPillButton(String text, Color bg, Color fg) {
        JButton btn = new JButton(text) {
            private boolean hovered = false;
            private boolean pressed = false;
            {
                addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { hovered = true; repaint(); }
                    @Override public void mouseExited(MouseEvent e) { hovered = false; pressed = false; repaint(); }
                    @Override public void mousePressed(MouseEvent e) { pressed = true; repaint(); }
                    @Override public void mouseReleased(MouseEvent e) { pressed = false; repaint(); }
                });
            }

            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Color c = getBackground();
                if (!isEnabled()) {
                    c = new Color(c.getRed(), c.getGreen(), c.getBlue(), 110);
                } else if (pressed) {
                    c = c.darker();
                } else if (hovered) {
                    c = new Color(
                            Math.min(255, c.getRed() + 14),
                            Math.min(255, c.getGreen() + 14),
                            Math.min(255, c.getBlue() + 14));
                }
                g2.setColor(c);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                if (isFocusOwner()) {
                    g2.setColor(ACCENT_BLUE);
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 12, 12);
                }
                g2.dispose();
                super.paintComponent(g);
            }
        };
        btn.setFont(font(Font.BOLD, 13));
        btn.setBackground(bg);
        btn.setForeground(fg);
        btn.setFocusPainted(false);
        btn.setBorderPainted(false);
        btn.setContentAreaFilled(false);
        btn.setOpaque(false);
        btn.setMargin(new Insets(0, 0, 0, 0));
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.setBorder(BorderFactory.createEmptyBorder(9, 16, 9, 16));
        return btn;
    }

    public static class RoundedPanel extends JPanel {
        private final int radius;
        private final Color fillColor;
        private final Color borderColor;

        public RoundedPanel(int radius, Color fillColor) {
            this(radius, fillColor, null);
        }

        public RoundedPanel(int radius, Color fillColor, Color borderColor) {
            this.radius = radius;
            this.fillColor = fillColor;
            this.borderColor = borderColor;
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(fillColor);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), radius, radius);
            if (borderColor != null) {
                g2.setColor(borderColor);
                g2.setStroke(new BasicStroke(1f));
                g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * Subtle Telegram Night Mode geometric wallpaper background for the chat canvas.
     */
    public static class WallpaperPanel extends JPanel {
        public WallpaperPanel() {
            setBackground(BG_CHAT_CANVAS);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(32, 48, 66, 36));
            int step = 72;
            for (int y = 20; y < getHeight(); y += step) {
                for (int x = 20; x < getWidth(); x += step) {
                    int ox = ((y / step) % 2 == 0) ? x : x + step / 2;
                    g2.drawOval(ox, y, 7, 7);
                    g2.drawRoundRect(ox + 26, y + 4, 9, 9, 3, 3);
                }
            }
            g2.dispose();
        }
    }
}
