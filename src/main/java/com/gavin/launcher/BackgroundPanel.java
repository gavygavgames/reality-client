package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Point2D;

import static com.gavin.launcher.Theme.*;

/** Full-area ambient background: vertical dark gradient + a soft red glow up top. */
final class BackgroundPanel extends JPanel {
    BackgroundPanel(LayoutManager lm) { super(lm); setOpaque(true); }
    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        // diagonal base gradient with a hint of warmth
        g2.setPaint(new GradientPaint(0, 0, new Color(0x2A1A24), w, h, BG));
        g2.fillRect(0, 0, w, h);
        // vibrant twin glows: accent (rose) top-left, violet top-right
        g2.setPaint(new RadialGradientPaint(
                new Point2D.Float(w * 0.18f, h * -0.05f), Math.max(w, h) * 0.8f,
                new float[]{0f, 1f},
                new Color[]{new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), 70),
                        new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), 0)}));
        g2.fillRect(0, 0, w, h);
        g2.setPaint(new RadialGradientPaint(
                new Point2D.Float(w * 0.92f, h * 0.02f), Math.max(w, h) * 0.7f,
                new float[]{0f, 1f},
                new Color[]{new Color(ACCENT2.getRed(), ACCENT2.getGreen(), ACCENT2.getBlue(), 55),
                        new Color(ACCENT2.getRed(), ACCENT2.getGreen(), ACCENT2.getBlue(), 0)}));
        g2.fillRect(0, 0, w, h);
        g2.dispose();
        super.paintComponent(g);
    }
}
