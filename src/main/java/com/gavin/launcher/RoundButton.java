package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

import static com.gavin.launcher.Theme.*;

/** A flat, rounded, hover-highlighting button (makes Swing look modern). */
final class RoundButton extends JButton {
    private Color base;
    void setBase(Color c) { this.base = c; repaint(); }
    RoundButton(String text, Color base) {
        super(text);
        this.base = base;
        setForeground(Color.WHITE);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setBorder(new EmptyBorder(11, 22, 11, 22));
    }
    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color c = base;
        if (!isEnabled()) c = new Color(base.getRed(), base.getGreen(), base.getBlue(), 90);
        else if (getModel().isPressed()) c = c.darker();
        else if (getModel().isRollover()) c = c.brighter();
        int w = getWidth(), h = getHeight();
        // glossy vertical gradient: a touch lighter on top
        Color top = new Color(
                Math.min(255, c.getRed() + 28), Math.min(255, c.getGreen() + 28),
                Math.min(255, c.getBlue() + 28), c.getAlpha());
        g2.setPaint(new GradientPaint(0, 0, top, 0, h, c));
        g2.fillRoundRect(0, 0, w, h, 14, 14);
        g2.dispose();
        super.paintComponent(g);
    }
}
