package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Worlds screen: single-player worlds in the active profile. */
final class WorldsTab {
    final LauncherGui app;
    WorldsTab(LauncherGui app) { this.app = app; }

    // Worlds + Logs tabs
    JPanel worldListHost;    JLabel worldHeading;

    // ----------------------------------------------------------- Worlds tab

    JComponent buildWorldsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        worldHeading = app.heading("Worlds", "Single-player worlds in this profile.");

        JPanel controls = new JPanel(new BorderLayout(10, 0));
        controls.setOpaque(false);
        controls.setBorder(new EmptyBorder(10, 0, 4, 0));
        JPanel wleft = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        wleft.setOpaque(false);
        wleft.add(app.muted("Profile"));
        app.worldProfileBox = app.makeProfileBox(this::refreshWorlds);
        wleft.add(app.worldProfileBox);
        controls.add(wleft, BorderLayout.WEST);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        toolbar.setOpaque(false);
        JButton open = app.smallButton("Open folder");
        JButton refreshB = app.smallButton("Refresh");
        open.addActionListener(e -> app.openSub("saves"));
        refreshB.addActionListener(e -> refreshWorlds());
        toolbar.add(open); toolbar.add(refreshB);
        controls.add(toolbar, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(worldHeading, BorderLayout.NORTH);
        north.add(controls, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        worldListHost = new JPanel();
        worldListHost.setOpaque(false);
        worldListHost.setLayout(new BoxLayout(worldListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(worldListHost);
        sc.setOpaque(false); sc.getViewport().setOpaque(false); sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);
        return root;
    }

    void refreshWorlds() {
        if (worldListHost == null) return;
        if (app.worldProfileBox != null) app.fillProfileBox(app.worldProfileBox);
        Config.Profile p = app.config.selected();
        worldHeading.setText("<html><b style='font-size:20px'>Worlds</b> &nbsp; "
                + "<font color='#9AA0AA' style='font-size:13px'>" + p.name + " · saves folder</font></html>");
        worldListHost.removeAll();
        Path dir = app.gameDir().resolve("saves");
        List<Path> worlds = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isDirectory)
                 .filter(x -> !x.getFileName().toString().startsWith("."))
                 .sorted((a, b) -> Long.compare(LauncherGui.modMs(b), LauncherGui.modMs(a)))
                 .forEach(worlds::add);
            } catch (Exception ignored) { }
        }
        if (worlds.isEmpty()) {
            JLabel e = app.muted("No worlds yet — create one in-game and it'll show up here.");
            e.setAlignmentX(Component.LEFT_ALIGNMENT);
            e.setBorder(new EmptyBorder(14, 4, 0, 0));
            worldListHost.add(e);
        } else {
            for (Path w : worlds) {
                worldListHost.add(worldRow(w));
                worldListHost.add(Box.createVerticalStrut(8));
            }
        }
        worldListHost.revalidate();
        worldListHost.repaint();
    }

    JComponent worldRow(Path world) {
        String name = world.getFileName().toString();
        Path levelDat = world.resolve("level.dat");
        Path forTime = Files.exists(levelDat) ? levelDat : world;

        JPanel cardP = app.roundCard(false);
        cardP.setLayout(new BorderLayout(14, 0));
        cardP.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));

        String initial = name.isBlank() ? "W" : name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(app.makeLetterTile(initial, 40, GREEN_DK)));
        tile.setPreferredSize(new Dimension(44, 44));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel nameL = new JLabel(name);
        nameL.setForeground(TEXT);
        nameL.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        nameL.setAlignmentX(Component.LEFT_ALIGNMENT);
        final String played = LauncherGui.ago(forTime);
        JLabel meta = app.muted("Last played " + played + "  ·  …");
        meta.setFont(font(DISPLAY_FAMILY, Font.PLAIN, 13));
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        // dirSize walks the whole world recursively — do it off the UI thread so big
        // worlds don't freeze the Worlds tab, then fill in the size when ready.
        new Thread(() -> {
            String size = LauncherGui.humanSize(LauncherGui.dirSize(world));
            SwingUtilities.invokeLater(() -> meta.setText("Last played " + played + "  ·  " + size));
        }, "world-size").start();
        txt.add(nameL); txt.add(Box.createVerticalStrut(2)); txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        JButton open = app.smallButton("Open");
        open.addActionListener(e -> {
            try { Desktop.getDesktop().open(world.toFile()); }
            catch (Exception ex) { app.info("Couldn't open folder: " + ex.getMessage()); }
        });
        JButton delete = app.smallButton("Delete");
        delete.addActionListener(e -> {
            int r = JOptionPane.showConfirmDialog(app.frame,
                    "Permanently delete the world \"" + name + "\"?\nThis cannot be undone.",
                    "Delete world", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) return;
            try { LauncherGui.deleteRecursively(world); } catch (Exception ex) { app.info("Couldn't delete: " + ex.getMessage()); }
            refreshWorlds();
        });
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false); btns.add(open); btns.add(delete);
        cardP.add(btns, BorderLayout.EAST);
        return cardP;
    }
}
