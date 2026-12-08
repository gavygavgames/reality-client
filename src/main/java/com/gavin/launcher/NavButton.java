package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

import static com.gavin.launcher.Theme.*;

/** A Dawn-style sidebar nav item: flat, full-width, accent stripe when active. */
final class NavButton extends JButton {
    private boolean active;
    GlyphIcon navIcon;
    Color navColor = ACCENT;
    NavButton(String text) {
        super(text);
        setHorizontalAlignment(SwingConstants.LEFT);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setFocusPainted(false);
        setOpaque(false);
        setForeground(MUTED);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setBorder(new EmptyBorder(15, 22, 15, 14));
        setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        setAlignmentX(Component.LEFT_ALIGNMENT);
    }
    void setNavIcon(GlyphIcon icon, Color color) { this.navIcon = icon; this.navColor = color; setIcon(icon); }
    void setActive(boolean a) { active = a; setForeground(a ? Color.WHITE : MUTED); repaint(); }
    private static Color fade(Color c, int a) { return new Color(c.getRed(), c.getGreen(), c.getBlue(), a); }
    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        boolean hover = getModel().isRollover();
        if (active) {
            g2.setColor(fade(navColor, 46));                                   // soft colour wash
            g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
            g2.setColor(navColor);                                             // colour accent bar
            g2.fillRoundRect(6, 6, 4, getHeight() - 12, 4, 4);
        } else if (hover) {
            g2.setColor(SELHOVER);
            g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
        }
        // colourful, state-reactive icon: full colour when active/hovered, gently dimmed when idle
        if (navIcon != null) navIcon.color = (active || hover) ? navColor : fade(navColor, 150);
        g2.dispose();
        super.paintComponent(g);
    }
}
