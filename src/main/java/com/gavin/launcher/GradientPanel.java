package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;

import static com.gavin.launcher.Theme.*;

/** A panel that paints a rounded horizontal gradient (for the hero banner). */
final class GradientPanel extends JPanel {
    private final Color a, b;
    GradientPanel(Color a, Color b) { this.a = a; this.b = b; setOpaque(false); }
    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setPaint(new GradientPaint(0, 0, a, getWidth(), getHeight(), b));
        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
        g2.dispose();
        super.paintComponent(g);
    }
}
