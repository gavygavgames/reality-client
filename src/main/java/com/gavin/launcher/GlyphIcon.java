package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;

import static com.gavin.launcher.Theme.*;

/** Small vector icons drawn in the component's foreground colour (no image files). */
final class GlyphIcon implements Icon {
    private final String kind;
    final int size;
    Color color;   // when set, overrides the component foreground (lets nav icons be colourful)
    GlyphIcon(String kind, int size) { this.kind = kind; this.size = size; }
    public int getIconWidth() { return size; }
    public int getIconHeight() { return size; }
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(color != null ? color : c.getForeground());
        g2.translate(x, y);
        int s = size;
        switch (kind) {
            case "home" -> g2.fillPolygon(
                    new int[]{(int)(s*0.22), (int)(s*0.22), (int)(s*0.84)},
                    new int[]{(int)(s*0.15), (int)(s*0.85), (int)(s*0.50)}, 3);
            case "profiles" -> {
                int r = (int)(s*0.26);
                g2.fillOval(s/2 - r, (int)(s*0.08), r*2, r*2);
                g2.fillRoundRect((int)(s*0.16), (int)(s*0.56), (int)(s*0.68), (int)(s*0.42), 10, 10);
            }
            case "mods" -> {
                int gap = (int)(s*0.12), w = (int)(s*0.30);
                g2.fillRoundRect(gap, gap, w, w, 3, 3);
                g2.fillRoundRect(s-gap-w, gap, w, w, 3, 3);
                g2.fillRoundRect(gap, s-gap-w, w, w, 3, 3);
                g2.fillRoundRect(s-gap-w, s-gap-w, w, w, 3, 3);
            }
            case "settings" -> {
                g2.setStroke(new BasicStroke(Math.max(2f, s*0.12f)));
                int cx = s/2, cy = s/2, rr = (int)(s*0.26);
                g2.drawOval(cx-rr, cy-rr, rr*2, rr*2);
                for (int i = 0; i < 8; i++) {
                    double an = Math.PI * i / 4;
                    int x1 = (int)(cx+Math.cos(an)*rr),        y1 = (int)(cy+Math.sin(an)*rr);
                    int x2 = (int)(cx+Math.cos(an)*(s*0.46)),  y2 = (int)(cy+Math.sin(an)*(s*0.46));
                    g2.drawLine(x1, y1, x2, y2);
                }
            }
            case "server" -> {
                int h = (int)(s*0.26), g3 = (int)(s*0.08);
                for (int row = 0; row < 2; row++) {
                    int yy = (int)(s*0.16) + row * (h + (int)(s*0.1));
                    g2.fillRoundRect((int)(s*0.12), yy, (int)(s*0.76), h, 3, 3);
                    g2.setColor(GREEN);
                    g2.fillOval((int)(s*0.70), yy + h/2 - 2, 4, 4);
                    g2.setColor(c.getForeground());
                }
            }
            case "bedrock" -> {
                // a simple isometric block (Bedrock = block game)
                int cx = s/2, cy = s/2, w = (int)(s*0.32), hh = (int)(s*0.18);
                int[] tx = {cx, cx + w, cx, cx - w};
                int[] ty = {cy - hh * 2, cy - hh, cy, cy - hh};
                g2.drawPolygon(tx, ty, 4);
                g2.drawLine(cx - w, cy - hh, cx - w, cy + hh);
                g2.drawLine(cx + w, cy - hh, cx + w, cy + hh);
                g2.drawLine(cx, cy, cx, cy + hh * 2);
                g2.drawLine(cx - w, cy + hh, cx, cy + hh * 2);
                g2.drawLine(cx + w, cy + hh, cx, cy + hh * 2);
            }
            case "back" -> {
                g2.setStroke(new BasicStroke(Math.max(2f, s*0.14f),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cy = s/2;
                // arrow shaft
                g2.drawLine((int)(s*0.22), cy, (int)(s*0.82), cy);
                // arrow head
                g2.drawLine((int)(s*0.22), cy, (int)(s*0.46), (int)(s*0.26));
                g2.drawLine((int)(s*0.22), cy, (int)(s*0.46), (int)(s*0.74));
            }
            case "shaders" -> {
                // a half-shaded sphere (light + shadow)
                int r = (int)(s*0.36), cx = s/2, cy = s/2;
                g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                g2.drawOval(cx - r, cy - r, r*2, r*2);
                g2.fillArc(cx - r, cy - r, r*2, r*2, 90, 180);
            }
            case "textures" -> {
                // a checkerboard (texture swatch)
                int cell = (int)(s*0.26), ox = (int)(s*0.11), oy = (int)(s*0.11);
                for (int i = 0; i < 3; i++)
                    for (int j = 0; j < 3; j++)
                        if (((i + j) & 1) == 0) g2.fillRect(ox + i*cell, oy + j*cell, cell, cell);
            }
            case "folder" -> {
                // a file folder: tab on top-left + body
                g2.fillRoundRect((int)(s*0.08), (int)(s*0.18), (int)(s*0.38), (int)(s*0.20), 4, 4);
                g2.fillRoundRect((int)(s*0.08), (int)(s*0.28), (int)(s*0.84), (int)(s*0.58), 5, 5);
            }
            case "screenshots" -> {   // a camera
                g2.fillRoundRect((int)(s*0.08), (int)(s*0.28), (int)(s*0.84), (int)(s*0.56), 6, 6);
                g2.fillRect((int)(s*0.34), (int)(s*0.16), (int)(s*0.32), (int)(s*0.16));
                g2.setColor(BG);
                g2.fillOval((int)(s*0.35), (int)(s*0.40), (int)(s*0.30), (int)(s*0.30));
            }
            case "worlds" -> {
                // a globe
                int r = (int)(s*0.36), cx = s/2, cy = s/2;
                g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                g2.drawOval(cx - r, cy - r, r*2, r*2);
                g2.drawLine(cx - r, cy, cx + r, cy);
                g2.drawOval(cx - (int)(r*0.45), cy - r, (int)(r*0.9), r*2);
            }
            case "logs" -> {
                // a document with lines
                int rx = (int)(s*0.20), ry = (int)(s*0.12), w = (int)(s*0.60), h = (int)(s*0.76);
                g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                g2.drawRoundRect(rx, ry, w, h, 4, 4);
                for (int i = 0; i < 3; i++) {
                    int ly = ry + (int)(h*0.30) + (int)(i * h * 0.22);
                    g2.drawLine(rx + (int)(w*0.22), ly, rx + (int)(w*0.78), ly);
                }
            }
            case "close" -> {
                g2.setStroke(new BasicStroke(Math.max(2f, s*0.13f),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawLine((int)(s*0.28), (int)(s*0.28), (int)(s*0.72), (int)(s*0.72));
                g2.drawLine((int)(s*0.72), (int)(s*0.28), (int)(s*0.28), (int)(s*0.72));
            }
            case "update" -> {
                // two opposing arrows (up / down) = check for updates
                g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.10f),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int lx = (int)(s*0.34), rx2 = (int)(s*0.66);
                g2.drawLine(lx, (int)(s*0.18), lx, (int)(s*0.82));          // left shaft
                g2.drawLine(lx, (int)(s*0.18), (int)(s*0.22), (int)(s*0.40)); // up head
                g2.drawLine(lx, (int)(s*0.18), (int)(s*0.46), (int)(s*0.40));
                g2.drawLine(rx2, (int)(s*0.18), rx2, (int)(s*0.82));         // right shaft
                g2.drawLine(rx2, (int)(s*0.82), (int)(s*0.54), (int)(s*0.60)); // down head
                g2.drawLine(rx2, (int)(s*0.82), (int)(s*0.78), (int)(s*0.60));
            }
            case "play" -> g2.fillPolygon(
                    new int[]{(int)(s*0.26), (int)(s*0.26), (int)(s*0.80)},
                    new int[]{(int)(s*0.18), (int)(s*0.82), (int)(s*0.50)}, 3);
            case "chevron" -> {   // a down caret
                g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.12f),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.drawLine((int)(s*0.26), (int)(s*0.38), (int)(s*0.50), (int)(s*0.64));
                g2.drawLine((int)(s*0.50), (int)(s*0.64), (int)(s*0.74), (int)(s*0.38));
            }
            case "download" -> {
                g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.11f),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = s/2;
                g2.drawLine(cx, (int)(s*0.16), cx, (int)(s*0.62));            // shaft
                g2.drawLine(cx, (int)(s*0.62), (int)(s*0.30), (int)(s*0.44)); // head
                g2.drawLine(cx, (int)(s*0.62), (int)(s*0.70), (int)(s*0.44));
                g2.drawLine((int)(s*0.22), (int)(s*0.82), (int)(s*0.78), (int)(s*0.82)); // tray
            }
            case "lock", "unlock" -> {
                g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.10f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int left = kind.equals("lock") ? (int)(s*0.30) : (int)(s*0.46);
                g2.drawArc(left, (int)(s*0.12), (int)(s*0.40), (int)(s*0.56), 0, 180);
                g2.fillRoundRect((int)(s*0.20), (int)(s*0.44), (int)(s*0.60), (int)(s*0.44), 4, 4);
            }
            case "wardrobe" -> {   // a clothes hanger
                g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.09f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = s/2;
                g2.drawArc((int)(s*0.42), (int)(s*0.14), (int)(s*0.16), (int)(s*0.16), -30, 190); // hook
                g2.drawLine(cx, (int)(s*0.28), cx, (int)(s*0.34));                                  // neck
                g2.drawLine(cx, (int)(s*0.34), (int)(s*0.16), (int)(s*0.64));                       // left arm
                g2.drawLine(cx, (int)(s*0.34), (int)(s*0.84), (int)(s*0.64));                       // right arm
                g2.drawLine((int)(s*0.16), (int)(s*0.64), (int)(s*0.84), (int)(s*0.64));            // bar
            }
        }
        g2.dispose();
    }
}
