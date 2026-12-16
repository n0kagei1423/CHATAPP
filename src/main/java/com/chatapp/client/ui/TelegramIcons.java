package com.chatapp.client.ui;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/**
 * Crisp Graphics2D vector icons for SecureChat Desktop UI.
 * Zero Unicode emoji dependencies; clean stroke weights at every DPI.
 */
public final class TelegramIcons {

    private TelegramIcons() {}

    @FunctionalInterface
    private interface Painter {
        void paint(Graphics2D g2, int x, int y, int s);
    }

    private static Icon make(int size, Color color, Painter painter) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(c != null && !c.isEnabled() ? TelegramTheme.TEXT_MUTED : color);
                painter.paint(g2, x, y, size);
                g2.dispose();
            }

            @Override public int getIconWidth() { return size; }
            @Override public int getIconHeight() { return size; }
        };
    }

    public static Icon paperPlane(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            Path2D p = new Path2D.Float();
            p.moveTo(x + s * 0.10f, y + s * 0.48f);
            p.lineTo(x + s * 0.90f, y + s * 0.14f);
            p.lineTo(x + s * 0.72f, y + s * 0.86f);
            p.lineTo(x + s * 0.44f, y + s * 0.62f);
            p.lineTo(x + s * 0.74f, y + s * 0.30f);
            p.lineTo(x + s * 0.36f, y + s * 0.56f);
            p.closePath();
            g2.fill(p);
        });
    }

    public static Icon allChats(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawRoundRect(x + (int) (s * 0.14), y + (int) (s * 0.18), (int) (s * 0.72), (int) (s * 0.54), 6, 6);
            g2.drawLine(x + (int) (s * 0.28), y + (int) (s * 0.38), x + (int) (s * 0.72), y + (int) (s * 0.38));
            g2.drawLine(x + (int) (s * 0.28), y + (int) (s * 0.54), x + (int) (s * 0.56), y + (int) (s * 0.54));
            g2.drawLine(x + (int) (s * 0.28), y + (int) (s * 0.72), x + (int) (s * 0.20), y + (int) (s * 0.86));
        });
    }

    public static Icon user(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int hr = (int) (s * 0.32);
            g2.drawOval(x + (s - hr) / 2, y + (int) (s * 0.14), hr, hr);
            g2.drawArc(x + (int) (s * 0.18), y + (int) (s * 0.54), (int) (s * 0.64), (int) (s * 0.48), 0, 180);
        });
    }

    public static Icon users(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int r1 = (int) (s * 0.26);
            g2.drawOval(x + (int) (s * 0.22), y + (int) (s * 0.18), r1, r1);
            g2.drawArc(x + (int) (s * 0.10), y + (int) (s * 0.54), (int) (s * 0.50), (int) (s * 0.42), 0, 180);
            int r2 = (int) (s * 0.22);
            g2.drawOval(x + (int) (s * 0.56), y + (int) (s * 0.24), r2, r2);
            g2.drawArc(x + (int) (s * 0.50), y + (int) (s * 0.56), (int) (s * 0.40), (int) (s * 0.36), 0, 150);
        });
    }

    public static Icon infoPanel(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawRoundRect(x + (int) (s * 0.12), y + (int) (s * 0.16), (int) (s * 0.76), (int) (s * 0.68), 5, 5);
            int splitX = x + (int) (s * 0.60);
            g2.drawLine(splitX, y + (int) (s * 0.16), splitX, y + (int) (s * 0.84));
        });
    }

    public static Icon shieldCheck(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Float();
            p.moveTo(x + s * 0.50f, y + s * 0.10f);
            p.lineTo(x + s * 0.84f, y + s * 0.24f);
            p.lineTo(x + s * 0.84f, y + s * 0.52f);
            p.curveTo(x + s * 0.84f, y + s * 0.74f, x + s * 0.66f, y + s * 0.86f, x + s * 0.50f, y + s * 0.92f);
            p.curveTo(x + s * 0.34f, y + s * 0.86f, x + s * 0.16f, y + s * 0.74f, x + s * 0.16f, y + s * 0.52f);
            p.lineTo(x + s * 0.16f, y + s * 0.24f);
            p.closePath();
            g2.draw(p);
            g2.drawLine(x + (int) (s * 0.34), y + (int) (s * 0.52), x + (int) (s * 0.46), y + (int) (s * 0.64));
            g2.drawLine(x + (int) (s * 0.46), y + (int) (s * 0.64), x + (int) (s * 0.68), y + (int) (s * 0.38));
        });
    }

    public static Icon paperclip(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Float();
            p.moveTo(x + s * 0.68f, y + s * 0.30f);
            p.lineTo(x + s * 0.34f, y + s * 0.64f);
            p.curveTo(x + s * 0.24f, y + s * 0.74f, x + s * 0.38f, y + s * 0.88f, x + s * 0.48f, y + s * 0.78f);
            p.lineTo(x + s * 0.80f, y + s * 0.46f);
            p.curveTo(x + s * 0.92f, y + s * 0.34f, x + s * 0.74f, y + s * 0.14f, x + s * 0.60f, y + s * 0.28f);
            p.lineTo(x + s * 0.24f, y + s * 0.64f);
            p.curveTo(x + s * 0.12f, y + s * 0.76f, x + s * 0.28f, y + s * 0.94f, x + s * 0.44f, y + s * 0.82f);
            g2.draw(p);
        });
    }

    public static Icon videoCamera(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawRoundRect(x + (int) (s * 0.10), y + (int) (s * 0.26), (int) (s * 0.54), (int) (s * 0.48), 5, 5);
            Path2D lens = new Path2D.Float();
            lens.moveTo(x + s * 0.66f, y + s * 0.44f);
            lens.lineTo(x + s * 0.90f, y + s * 0.30f);
            lens.lineTo(x + s * 0.90f, y + s * 0.70f);
            lens.lineTo(x + s * 0.66f, y + s * 0.56f);
            lens.closePath();
            g2.draw(lens);
        });
    }

    public static Icon videoCameraOff(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawRoundRect(x + (int) (s * 0.10), y + (int) (s * 0.26), (int) (s * 0.54), (int) (s * 0.48), 5, 5);
            g2.drawLine(x + (int) (s * 0.14), y + (int) (s * 0.14), x + (int) (s * 0.86), y + (int) (s * 0.86));
        });
    }

    public static Icon lock(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int bw = (int) (s * 0.64);
            int bh = (int) (s * 0.46);
            int bx = x + (s - bw) / 2;
            int by = y + (int) (s * 0.44);
            g2.drawRoundRect(bx, by, bw, bh, 4, 4);
            int sw = (int) (s * 0.38);
            g2.drawArc(x + (s - sw) / 2, y + (int) (s * 0.14), sw, (int) (s * 0.50), 0, 180);
        });
    }

    public static Icon key(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int r = (int) (s * 0.32);
            g2.drawOval(x + (int) (s * 0.12), y + (s - r) / 2, r, r);
            int cy = y + s / 2;
            g2.drawLine(x + (int) (s * 0.44), cy, x + (int) (s * 0.88), cy);
            g2.drawLine(x + (int) (s * 0.72), cy, x + (int) (s * 0.72), cy + (int) (s * 0.18));
            g2.drawLine(x + (int) (s * 0.86), cy, x + (int) (s * 0.86), cy + (int) (s * 0.14));
        });
    }

    public static Icon search(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int r = (int) (s * 0.56);
            g2.drawOval(x + (int) (s * 0.12), y + (int) (s * 0.12), r, r);
            g2.drawLine(x + (int) (s * 0.60), y + (int) (s * 0.60), x + (int) (s * 0.88), y + (int) (s * 0.88));
        });
    }

    public static Icon plus(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int m = s / 2;
            g2.drawLine(x + m, y + (int) (s * 0.18), x + m, y + (int) (s * 0.82));
            g2.drawLine(x + (int) (s * 0.18), y + m, x + (int) (s * 0.82), y + m);
        });
    }

    public static Icon close(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int p = (int) (s * 0.22);
            g2.drawLine(x + p, y + p, x + s - p, y + s - p);
            g2.drawLine(x + s - p, y + p, x + p, y + s - p);
        });
    }

    public static Icon mic(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int mw = (int) (s * 0.30);
            int mh = (int) (s * 0.44);
            g2.drawRoundRect(x + (s - mw) / 2, y + (int) (s * 0.12), mw, mh, mw, mw);
            g2.drawArc(x + (int) (s * 0.22), y + (int) (s * 0.32), (int) (s * 0.56), (int) (s * 0.38), 180, 180);
            g2.drawLine(x + s / 2, y + (int) (s * 0.70), x + s / 2, y + (int) (s * 0.88));
            g2.drawLine(x + (int) (s * 0.34), y + (int) (s * 0.88), x + (int) (s * 0.66), y + (int) (s * 0.88));
        });
    }

    public static Icon micOff(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int mw = (int) (s * 0.30);
            int mh = (int) (s * 0.44);
            g2.drawRoundRect(x + (s - mw) / 2, y + (int) (s * 0.12), mw, mh, mw, mw);
            g2.drawLine(x + (int) (s * 0.16), y + (int) (s * 0.16), x + (int) (s * 0.84), y + (int) (s * 0.84));
        });
    }

    public static Icon phone(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawArc(x + (int) (s * 0.12), y + (int) (s * 0.34), (int) (s * 0.76), (int) (s * 0.56), 20, 140);
            g2.fillOval(x + (int) (s * 0.12), y + (int) (s * 0.52), (int) (s * 0.20), (int) (s * 0.20));
            g2.fillOval(x + (int) (s * 0.68), y + (int) (s * 0.52), (int) (s * 0.20), (int) (s * 0.20));
        });
    }

    public static Icon doubleCheck(int size, Color color) {
        return make(size, color, (g2, x, y, s) -> {
            g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.drawLine(x + 1, y + (int) (s * 0.55), x + (int) (s * 0.30), y + (int) (s * 0.80));
            g2.drawLine(x + (int) (s * 0.30), y + (int) (s * 0.80), x + (int) (s * 0.66), y + (int) (s * 0.25));
            g2.drawLine(x + (int) (s * 0.44), y + (int) (s * 0.72), x + (int) (s * 0.54), y + (int) (s * 0.80));
            g2.drawLine(x + (int) (s * 0.54), y + (int) (s * 0.80), x + (int) (s * 0.92), y + (int) (s * 0.25));
        });
    }
}
