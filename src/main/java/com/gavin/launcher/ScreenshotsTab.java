package com.gavin.launcher;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Screenshots screen: every profile's screenshots, newest first. */
final class ScreenshotsTab {
    final LauncherGui app;
    ScreenshotsTab(LauncherGui app) { this.app = app; }

    private static final int PAGE = 40, W = 216, H = 122;
    JPanel host;
    private JLabel count;
    private int shown = PAGE;
    private volatile int loadNo = 0;
    private final Map<Path, ImageIcon> small = new ConcurrentHashMap<>();

    JComponent build() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(app.heading("Screenshots", "From all your profiles, newest first."), BorderLayout.WEST);
        count = app.muted("");
        top.add(count, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);
        host = new JPanel(new WrapLayout(FlowLayout.LEFT, 10, 10));
        host.setOpaque(false);
        JScrollPane sc = new JScrollPane(host);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(20);
        sc.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        root.add(sc, BorderLayout.CENTER);
        return root;
    }

    /** Every screenshot once, also when profiles share their folder. */
    static List<Path> all(Config config) {
        Set<Path> dirs = new LinkedHashSet<>();
        for (Config.Profile p : config.profiles) {
            Path d = LauncherGui.ROOT.resolve(p.gameDir).resolve("screenshots");
            try { if (Files.isDirectory(d)) dirs.add(d.toRealPath()); } catch (java.io.IOException ignored) { }
        }
        List<Path> out = new ArrayList<>();
        for (Path d : dirs) try (Stream<Path> s = Files.list(d)) {
            s.filter(f -> f.getFileName().toString().toLowerCase().endsWith(".png")).forEach(out::add);
        } catch (java.io.IOException ignored) { }
        Map<Path, Long> time = new ConcurrentHashMap<>();
        for (Path f : out) time.put(f, LauncherGui.modMs(f));
        out.sort((a, b) -> Long.compare(time.get(b), time.get(a)));
        return out;
    }

    void refresh() {
        if (host == null) return;
        int no = ++loadNo;
        new Thread(() -> {
            List<Path> files = all(app.config);
            SwingUtilities.invokeLater(() -> { if (no == loadNo) fill(files, no); });
        }, "screenshots").start();
    }

    private void fill(List<Path> files, int no) {
        host.removeAll();
        count.setText(files.size() + (files.size() == 1 ? " screenshot" : " screenshots"));
        List<Path> page = files.subList(0, Math.min(shown, files.size()));
        Map<Path, JLabel> tiles = new java.util.LinkedHashMap<>();
        for (Path f : page) {
            JLabel l = new JLabel(small.get(f));
            l.setHorizontalAlignment(SwingConstants.CENTER);
            l.setOpaque(true);
            l.setBackground(PANEL);
            l.setPreferredSize(new Dimension(W, H));
            l.setToolTipText(f.getFileName().toString());
            l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            l.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseClicked(java.awt.event.MouseEvent e) { open(f); }
            });
            host.add(l);
            if (l.getIcon() == null) tiles.put(f, l);
        }
        if (files.isEmpty()) host.add(app.muted("No screenshots yet. Press F2 in the game to take one."));
        if (files.size() > shown) {
            JButton more = app.smallButton("Show more");
            more.addActionListener(e -> { shown += PAGE; refresh(); });
            host.add(more);
        }
        host.revalidate();
        host.repaint();
        new Thread(() -> {
            for (var t : tiles.entrySet()) {
                if (no != loadNo) return;
                try {
                    ImageIcon icon = new ImageIcon(thumbnail(t.getKey()));
                    small.put(t.getKey(), icon);
                    SwingUtilities.invokeLater(() -> t.getValue().setIcon(icon));
                } catch (Exception damaged) { SwingUtilities.invokeLater(() -> t.getValue().setText("Can't be shown")); }
            }
        }, "screenshot-thumbnails").start();
    }

    /** Reads only as many pixels as a small picture needs. */
    private static BufferedImage thumbnail(Path f) throws Exception {
        ImageReader r = ImageIO.getImageReadersByFormatName("png").next();
        try (ImageInputStream in = ImageIO.createImageInputStream(f.toFile())) {
            r.setInput(in, true, true);
            int step = Math.max(1, r.getWidth(0) / (W * 2));
            ImageReadParam p = r.getDefaultReadParam();
            p.setSourceSubsampling(step, step, 0, 0);
            BufferedImage img = r.read(0, p);
            double k = Math.min(W / (double) img.getWidth(), H / (double) img.getHeight());
            return Gif.scaled(img, Math.max(1, (int) (img.getWidth() * k)), Math.max(1, (int) (img.getHeight() * k)));
        } finally { r.dispose(); }
    }

    private void open(Path f) {
        BufferedImage img;
        try { img = ImageIO.read(f.toFile()); } catch (Exception ex) { img = null; }
        if (img == null) { app.info("This screenshot can't be opened."); return; }
        BufferedImage full = img;
        Dimension scr = Toolkit.getDefaultToolkit().getScreenSize();
        double k = Math.min(1, Math.min((scr.width - 160) / (double) img.getWidth(), (scr.height - 260) / (double) img.getHeight()));
        JDialog d = new JDialog(app.frame, f.getFileName().toString(), true);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(10, 10, 10, 10));
        root.add(new JLabel(new ImageIcon(img.getScaledInstance(Math.max(1, (int) (img.getWidth() * k)), -1, Image.SCALE_SMOOTH))), BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 0));
        buttons.setOpaque(false);
        JButton copy = app.smallButton("Copy"), folder = app.smallButton("Open folder"), banner = app.smallButton("Use as profile banner"),
                menu = app.smallButton("Use as background"), delete = app.smallButton("Delete");
        copy.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new Picture(full), null);
            copy.setText("Copied");
        });
        folder.addActionListener(e -> app.openFolderPath(f.getParent()));
        banner.addActionListener(e -> {
            app.config.selected().bannerPath = f.toString();
            app.config.save();
            app.info("It's now the banner of " + app.config.selected().name + ".");
        });
        menu.addActionListener(e -> { app.config.menuBackground = f.toString(); app.config.save(); app.info("It's now behind your Play screen."); });
        delete.addActionListener(e -> {
            if (!app.confirm("Delete this screenshot?\nIt goes to the Recycle Bin.")) return;
            try { Trash.move(f); d.dispose(); refresh(); }
            catch (Exception ex) { app.info("Couldn't delete it: " + ex.getMessage()); }
        });
        for (JButton b : new JButton[]{copy, folder, banner, menu, delete}) buttons.add(b);
        root.add(buttons, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.pack();
        d.setLocationRelativeTo(app.frame);
        d.setVisible(true);
        d.dispose();
    }

    private record Picture(Image image) implements Transferable {
        @Override public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
        @Override public boolean isDataFlavorSupported(DataFlavor f) { return DataFlavor.imageFlavor.equals(f); }
        @Override public Object getTransferData(DataFlavor f) { return image; }
    }
}
