package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** A small 3D player wearing a skin and cape. Drag to turn it. Suppliers are asked every repaint, so GIFs move. */
final class PlayerPreview extends JComponent {
    private static final double PITCH = Math.toRadians(12);
    private double yaw = Math.toRadians(-28);
    private Supplier<BufferedImage> skin = () -> null, cape = () -> null;

    PlayerPreview() {
        setPreferredSize(new Dimension(230, 340));
        setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
        setToolTipText("Drag to turn");
        MouseAdapter drag = new MouseAdapter() {
            int last;
            @Override public void mousePressed(MouseEvent e) { last = e.getX(); }
            @Override public void mouseDragged(MouseEvent e) { yaw += (e.getX() - last) * 0.012; last = e.getX(); repaint(); }
        };
        addMouseListener(drag);
        addMouseMotionListener(drag);
        new Timer(80, e -> { if (isShowing()) repaint(); }).start();
    }

    void wear(Supplier<BufferedImage> skin, Supplier<BufferedImage> cape) { this.skin = skin; this.cape = cape; repaint(); }

    void turn(double degrees) { yaw = Math.toRadians(degrees); repaint(); }

    /** One textured side: where its picture is on the skin, its top left corner, and which way its right and down go. */
    private record Side(BufferedImage image, double[] corner, double[] right, double[] down, double depth) { }

    private final List<Side> sides = new ArrayList<>();

    @Override protected void paintComponent(Graphics g) {
        BufferedImage s = skin.get(), c = cape.get();
        if (s == null || s.getWidth() < 64 || s.getHeight() < 32) return;
        sides.clear();
        boolean modern = s.getHeight() >= s.getWidth();
        int k = s.getWidth() / 64, arm = modern && (s.getRGB(54 * k, 20 * k) >>> 24) == 0 ? 3 : 4;
        box(s, 0, 0, -4, 24, -4, 8, 8, 8, 0);
        box(s, 32, 0, -4, 24, -4, 8, 8, 8, 0.5);
        box(s, 16, 16, -4, 12, -2, 8, 12, 4, 0);
        box(s, 40, 16, -4 - arm, 12, -2, arm, 12, 4, 0);
        box(s, 0, 16, -4, 0, -2, 4, 12, 4, 0);
        box(s, modern ? 32 : 40, modern ? 48 : 16, 4, 12, -2, arm, 12, 4, 0);
        box(s, modern ? 16 : 0, modern ? 48 : 16, 0, 0, -2, 4, 12, 4, 0);
        if (modern) {
            box(s, 16, 32, -4, 12, -2, 8, 12, 4, 0.25);
            box(s, 40, 32, -4 - arm, 12, -2, arm, 12, 4, 0.25);
            box(s, 48, 48, 4, 12, -2, arm, 12, 4, 0.25);
            box(s, 0, 32, -4, 0, -2, 4, 12, 4, 0.25);
            box(s, 0, 48, 0, 0, -2, 4, 12, 4, 0.25);
        }
        if (c != null && c.getWidth() >= 64) {
            double[] down = {0, -16, -3.5};
            side(c, 1, 1, 10, 16, new double[]{5, 24, -3.3}, new double[]{-10, 0, 0}, down);
            side(c, 12, 1, 10, 16, new double[]{-5, 24, -2.3}, new double[]{10, 0, 0}, down);
            side(c, 0, 1, 1, 16, new double[]{5, 24, -2.3}, new double[]{0, 0, -1}, down);
            side(c, 11, 1, 1, 16, new double[]{-5, 24, -3.3}, new double[]{0, 0, 1}, down);
            side(c, 1, 0, 10, 1, new double[]{-5, 24, -3.3}, new double[]{10, 0, 0}, new double[]{0, 0, 1});
        }
        sides.sort((a, b) -> Double.compare(a.depth, b.depth));

        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        double scale = Math.min(getWidth() / 24.0, getHeight() / 38.0);
        g2.translate(getWidth() / 2.0, getHeight() / 2.0);
        for (Side f : sides) {
            int w = f.image.getWidth(), h = f.image.getHeight();
            g2.drawImage(f.image, new AffineTransform(f.right[0] * scale / w, -f.right[1] * scale / w, f.down[0] * scale / h, -f.down[1] * scale / h,
                    f.corner[0] * scale, -f.corner[1] * scale), null);
        }
        g2.dispose();
    }

    private void box(BufferedImage t, int u, int v, double x, double y, double z, int w, int h, int d, double grow) {
        double x0 = x - grow, y0 = y - grow, z0 = z - grow, x1 = x + w + grow, y1 = y + h + grow, z1 = z + d + grow;
        double[] down = {0, y0 - y1, 0};
        side(t, u + d, v + d, w, h, new double[]{x0, y1, z1}, new double[]{x1 - x0, 0, 0}, down);
        side(t, u + 2 * d + w, v + d, w, h, new double[]{x1, y1, z0}, new double[]{x0 - x1, 0, 0}, down);
        side(t, u, v + d, d, h, new double[]{x0, y1, z0}, new double[]{0, 0, z1 - z0}, down);
        side(t, u + d + w, v + d, d, h, new double[]{x1, y1, z1}, new double[]{0, 0, z0 - z1}, down);
        side(t, u + d, v, w, d, new double[]{x0, y1, z0}, new double[]{x1 - x0, 0, 0}, new double[]{0, 0, z1 - z0});
    }

    private void side(BufferedImage t, int u, int v, int w, int h, double[] corner, double[] right, double[] down) {
        double[] r = turned(right), d = turned(down);
        if (r[0] * d[1] - r[1] * d[0] >= 0) return;                 // facing away
        double[] at = turned(new double[]{corner[0], corner[1] - 16, corner[2]});
        int k = t.getWidth() / 64;
        sides.add(new Side(t.getSubimage(u * k, v * k, w * k, h * k), at, r, d, at[2] + (r[2] + d[2]) / 2));
    }

    private double[] turned(double[] p) {
        double x = p[0] * Math.cos(yaw) + p[2] * Math.sin(yaw), z = p[2] * Math.cos(yaw) - p[0] * Math.sin(yaw);
        return new double[]{x, p[1] * Math.cos(PITCH) - z * Math.sin(PITCH), p[1] * Math.sin(PITCH) + z * Math.cos(PITCH)};
    }
}
