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
        JButton allBackups = app.smallButton("All backups");
        allBackups.setToolTipText("Also has worlds you deleted");
        allBackups.addActionListener(e -> backupsDialog(null));
        toolbar.add(allBackups); toolbar.add(open); toolbar.add(refreshB);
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

    /** Looks into a few worlds at a time, so a profile with many doesn't keep the whole disk busy. */
    private static final java.util.concurrent.ExecutorService SLOW = java.util.concurrent.Executors.newFixedThreadPool(4,
            Thread.ofPlatform().daemon().name("world-info").factory());
    private volatile int listNo;

    void refreshWorlds() {
        if (worldListHost == null || !app.currentCard.equals("worlds")) return;    // showCard refreshes it when it's opened
        listNo++;
        if (app.worldProfileBox != null) app.fillProfileBox(app.worldProfileBox);
        Config.Profile p = app.config.selected();
        worldHeading.setText("<html><b style='font-size:20px'>Worlds</b> &nbsp; "
                + "<font color='" + hex(MUTED) + "' style='font-size:13px'>" + p.name + " · saves folder</font></html>");
        worldListHost.removeAll();
        Path dir = app.gameDir().resolve("saves");
        List<Path> worlds = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isDirectory)
                 .filter(x -> !x.getFileName().toString().startsWith("."))
                 .forEach(worlds::add);
            } catch (Exception ignored) { }
            LauncherGui.newestFirst(worlds);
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

    private record Backup(String world, Path zip) { }

    /** Lists the backups of one world (or of every world, when null) to put one back or make a new one. */
    void backupsDialog(String onlyWorld) {
        Config.Profile p = app.config.selected();
        Path dir = app.gameDir();
        List<Backup> all = new ArrayList<>();
        for (String w : onlyWorld != null ? List.of(onlyWorld) : WorldBackups.worlds(dir))
            for (Path z : WorldBackups.list(dir, w)) all.add(new Backup(w, z));
        JList<String> list = new JList<>(all.stream().map(b -> b.world + "   " + backupTime(b.zip) + "   "
                + LauncherGui.humanSize(LauncherGui.dirSize(b.zip))).toArray(String[]::new));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        if (!all.isEmpty()) list.setSelectedIndex(0);
        JScrollPane sc = new JScrollPane(all.isEmpty() ? new JLabel("  No backups yet.") : list);
        sc.setPreferredSize(new Dimension(520, 220));
        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(new JLabel("<html>Worlds are backed up after you play. The last " + WorldBackups.KEEP
                + " of each world are kept.<br>Putting one back moves the world you have now to the Recycle Bin.</html>"), BorderLayout.NORTH);
        form.add(sc, BorderLayout.CENTER);
        List<Object> options = new ArrayList<>();
        if (!all.isEmpty()) options.add("Put back");
        if (onlyWorld != null) options.add("Back up now");
        options.add("Close");
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options.toArray(), "Close");
        app.showTop(pane, onlyWorld == null ? "World backups" : "Backups of " + onlyWorld);
        boolean putBack = "Put back".equals(pane.getValue()), now = "Back up now".equals(pane.getValue());
        if (!putBack && !now) return;
        if (app.profilesRunning.contains(p.name)) { app.info("Close Minecraft (" + p.name + ") first."); return; }
        if (putBack && list.getSelectedIndex() < 0) { app.info("Pick a backup first."); return; }
        Backup pick = putBack ? all.get(list.getSelectedIndex()) : null;
        new Thread(() -> {
            String msg;
            try {
                if (putBack) { WorldBackups.restore(dir, pick.world, pick.zip); msg = "\"" + pick.world + "\" is back to " + backupTime(pick.zip) + "."; }
                else { WorldBackups.backup(dir, dir.resolve("saves").resolve(onlyWorld)); msg = "Backed up \"" + onlyWorld + "\"."; }
            } catch (Exception ex) { msg = "That didn't work: " + ex.getMessage() + "."; }
            String done = msg;
            SwingUtilities.invokeLater(() -> { refreshWorlds(); app.info(done); });
        }, "world-backup").start();
    }

    private void toProfile(Path world, boolean move) {
        Config.Profile here = app.config.selected();
        Config.Profile to = pickProfile(here, move ? "Move the world to" : "Copy the world to");
        if (to == null) return;
        if (app.profilesRunning.contains(here.name) || app.profilesRunning.contains(to.name)) { app.info("Close Minecraft first."); return; }
        String name = world.getFileName().toString();
        if (!app.confirm((move ? "Move \"" : "Copy \"") + name + "\" to " + to.name + "?" + WorldInfo.versionWarning(world, to.version))) return;
        Path target = WorldInfo.free(LauncherGui.ROOT.resolve(to.gameDir).resolve("saves"), name);
        work("copy-world", () -> {
            WorldInfo.copy(world, target);
            if (move) Trash.move(world);
            return "\"" + name + "\" is in " + to.name + " now." + (move ? " The old one is in the Recycle Bin." : "");
        });
    }

    Config.Profile pickProfile(Config.Profile not, String question) {
        List<Config.Profile> others = app.config.profiles.stream().filter(p -> p != not).toList();
        if (others.isEmpty()) { app.info("You need another profile for this."); return null; }
        int i = pick(others.stream().map(p -> p.name + "  (" + p.version + ")").toArray(String[]::new), question);
        return i < 0 ? null : others.get(i);
    }

    private int pick(String[] choices, String question) {
        JComboBox<String> box = new JComboBox<>(choices);
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel(question));
        form.add(box);
        Object[] options = {"Next", "Cancel"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        app.showTop(pane, "World");
        return options[0].equals(pane.getValue()) ? box.getSelectedIndex() : -1;
    }

    private void toServer(Path world) {
        List<Config.Server> servers = app.config.servers;
        if (servers.isEmpty()) { app.info("Make a server first, on the Server page."); return; }
        int i = pick(servers.stream().map(s -> s.name + "  (" + s.version + ")").toArray(String[]::new), "Which server gets a copy of this world?");
        if (i < 0) return;
        Config.Server s = servers.get(i);
        if (app.serversTab.busy(s.name)) { app.info("Stop \"" + s.name + "\" first."); return; }
        if (!app.confirm("Use a copy of \"" + world.getFileName() + "\" on " + s.name + "?\nThe world the server has now is kept in its folder."
                + WorldInfo.versionWarning(world, s.version))) return;
        work("world-to-server", () -> {
            WorldInfo.giveToServer(world, app.serversTab.serverDir(s));
            return s.name + " uses a copy of that world now.";
        });
    }

    interface Work { String run() throws Exception; }

    /** Runs something slow in the background and says how it went. */
    void work(String name, Work w) {
        new Thread(() -> {
            String msg;
            try { msg = w.run(); } catch (Exception ex) { msg = "That didn't work: " + ex.getMessage() + "."; }
            String done = msg;
            SwingUtilities.invokeLater(() -> { refreshWorlds(); app.info(done); });
        }, name).start();
    }

    /** When the world in this backup was last played. */
    static String backupTime(Path zip) {
        return new java.text.SimpleDateFormat("MMM d, h:mm a").format(new java.util.Date(LauncherGui.modMs(zip)));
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
        // Reading the picture and adding up the size is slow for big worlds, so the row is shown first.
        int list = listNo;
        SLOW.execute(() -> {
            if (list != listNo) return;     // not on the screen any more
            try {
                java.awt.image.BufferedImage icon = javax.imageio.ImageIO.read(world.resolve("icon.png").toFile());
                if (icon != null) { ImageIcon small = new ImageIcon(Gif.scaled(icon, 44, 44)); SwingUtilities.invokeLater(() -> tile.setIcon(small)); }
            } catch (Exception noPicture) { }
            WorldInfo info = WorldInfo.of(world);
            String about = (info.mode().isEmpty() ? "" : info.mode() + "  ·  ") + (info.version().isEmpty() ? "" : info.version() + "  ·  ");
            String size = LauncherGui.humanSize(LauncherGui.dirSize(world));
            SwingUtilities.invokeLater(() -> {
                if (!info.name().isBlank() && !info.name().equals(name)) nameL.setText(info.name() + "  (" + name + ")");
                meta.setText(about + "Last played " + played + "  ·  " + size);
            });
        });
        txt.add(nameL); txt.add(Box.createVerticalStrut(2)); txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        JButton open = app.smallButton("Open");
        open.addActionListener(e -> {
            app.openFolderPath(world);
        });
        JButton backups = app.smallButton("Backups");
        backups.addActionListener(e -> backupsDialog(name));
        JButton more = app.smallButton("More");
        more.addActionListener(e -> {
            JPopupMenu menu = new JPopupMenu();
            menu.add("Copy to another profile…").addActionListener(x -> toProfile(world, false));
            menu.add("Move to another profile…").addActionListener(x -> toProfile(world, true));
            menu.add("Use a copy on a server…").addActionListener(x -> toServer(world));
            menu.show(more, 0, more.getHeight() + 2);
        });
        JButton delete = app.smallButton("Delete");
        delete.addActionListener(e -> {
            int r = JOptionPane.showConfirmDialog(app.frame,
                    "Delete the world \"" + name + "\"?\nIt goes to the Recycle Bin.",
                    "Delete world", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) return;
            try { Trash.move(world); } catch (Exception ex) { app.info("Couldn't delete: " + ex.getMessage()); }
            refreshWorlds();
        });
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false); btns.add(open); btns.add(backups); btns.add(more); btns.add(delete);
        cardP.add(btns, BorderLayout.EAST);
        return cardP;
    }
}
