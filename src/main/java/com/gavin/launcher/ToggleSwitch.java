package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import static com.gavin.launcher.Theme.*;

/** A Dawn-style sliding on/off switch (green when on, grey when off). */
final class ToggleSwitch extends JComponent {
    private boolean on;
    ToggleSwitch(boolean on, Runnable onToggle) {
        this.on = on;
        setOpaque(false);
        setPreferredSize(new Dimension(46, 26));
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setToolTipText(on ? "Enabled — click to disable" : "Disabled — click to enable");
        addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                ToggleSwitch.this.on = !ToggleSwitch.this.on;
                repaint();
                if (onToggle != null) onToggle.run();
            }
        });
    }
    @Override protected void paintComponent(Graphics g) {
        Graphics2D g2 = smooth(g);
        int w = getWidth(), h = getHeight();
        int pillH = h - 6, pillY = (h - pillH) / 2;           // vertically centered track
        g2.setColor(on ? GREEN_DK : light ? new Color(0xA9B1BE) : new Color(0x4A4F59));
        g2.fillRoundRect(0, pillY, w, pillH, pillH, pillH);
        g2.setColor(Color.WHITE);
        int knob = pillH - 4, ky = pillY + 2;                 // knob centered on the track
        int kx = on ? w - knob - 2 : 2;
        g2.fillOval(kx, ky, knob, knob);
        g2.dispose();
    }
}
