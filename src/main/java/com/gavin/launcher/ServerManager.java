package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static com.gavin.launcher.Theme.*;

/** Everything around a server's console: players, memory and lag, settings, mods and backups. */
final class ServerManager {
    private final ServersTab tab;
    ServerManager(ServersTab tab) { this.tab = tab; }

    private JLabel status;
    private JList<String> online;
    private Timer timer;

    JComponent buttons() {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.setOpaque(false);
        button(row, "Settings", s -> ServerProps.edit(tab.app, s.name, tab.serverDir(s), tab.busy(s.name)));
        button(row, "Mods", this::mods);
        button(row, "Players", this::players);
        button(row, "Backups", this::backups);
        button(row, "Copy world to profile", this::worldToProfile);
        return row;
    }

    private void button(JPanel row, String text, Consumer<Config.Server> action) {
        JButton b = tab.app.smallButton(text);
        b.addActionListener(e -> { Config.Server s = tab.openServer(); if (s != null) action.accept(s); });
        row.add(b);
    }

    JComponent sidePanel() {
        JPanel side = new JPanel(new BorderLayout(0, 8));
        side.setOpaque(false);
        side.setPreferredSize(new Dimension(210, 10));
        status = new JLabel("Stopped");
        status.setForeground(TEXT);
        side.add(status, BorderLayout.NORTH);
        online = new JList<>(new DefaultListModel<>());
        online.setBackground(PANEL);
        online.setForeground(TEXT);
        online.setToolTipText("Click a player for op, kick and ban");
        online.addMouseListener(new MouseAdapter() {
            @Override public void mouseReleased(MouseEvent e) {
                int i = online.locationToIndex(e.getPoint());
                if (i < 0 || !online.getCellBounds(i, i).contains(e.getPoint())) return;
                online.setSelectedIndex(i);
                playerMenu(online.getModel().getElementAt(i)).show(online, e.getX(), e.getY());
            }
        });
        side.add(new JScrollPane(online), BorderLayout.CENTER);
        if (timer == null) { timer = new Timer(4000, e -> refresh()); timer.start(); }
        return side;
    }

    void refresh() {
        Config.Server s = tab.openServer();
        if (s == null || status == null || !tab.app.currentCard.equals("server")) return;
        ServerHost h = tab.serverHosts.get(s.name);
        List<String> names = h == null ? List.of() : List.copyOf(h.players);
        DefaultListModel<String> model = (DefaultListModel<String>) online.getModel();
        if (!Collections.list(model.elements()).equals(names)) { model.clear(); names.forEach(model::addElement); }
        if (h == null || !h.isRunning()) { status.setText(h != null && h.isBusy() ? "Working…" : "Stopped"); return; }
        h.askSpeed();
        new Thread(() -> {
            long mb = h.memoryMb();
            try { Thread.sleep(400); } catch (InterruptedException e) { return; }      // time for the answer to askSpeed
            String text = describe(h, mb);
            SwingUtilities.invokeLater(() -> { if (s == tab.openServer() && h.isRunning()) status.setText(text); });
        }, "server-status").start();
    }

    static String describe(ServerHost h, long mb) {
        long min = (System.currentTimeMillis() - h.startedAt) / 60000;
        double tps = ServerHost.ticksPerSecond(h.msPerTick);
        int n = h.players.size();
        return "<html>" + (h.ready ? "Running for " + (min < 60 ? min + " min" : min / 60 + " h " + min % 60 + " min") : "Starting…")
                + "<br>Memory: " + (mb < 0 ? "…" : String.format(Locale.ROOT, "%.1f GB", mb / 1024.0))
                + "<br>" + (h.msPerTick < 0 ? "Lag: …" : tps >= 19.5 ? "No lag (20 of 20 ticks)" : String.format(Locale.ROOT, "Lagging (%.1f of 20 ticks)", tps))
                + "<br><br><b>" + n + (n == 1 ? " player" : " players") + " online</b></html>";
    }

    // ------------------------------------------------------------- players

    private void tell(String command) {
        Config.Server s = tab.openServer();
        ServerHost h = s == null ? null : tab.serverHosts.get(s.name);
        if (h == null || !h.isRunning() || !h.ready) { tab.app.info("Start the server first."); return; }
        h.send(command);
        tab.appendToLog(s.name, "> " + command);
    }

    private JPopupMenu playerMenu(String player) {
        JPopupMenu menu = new JPopupMenu();
        menu.add("Make operator").addActionListener(e -> {
            if (tab.app.confirm("Make " + player + " an operator?\nOperators can use every command.")) tell("op " + player);
        });
        menu.add("Remove operator").addActionListener(e -> tell("deop " + player));
        menu.add("Kick").addActionListener(e -> tell("kick " + player));
        menu.add("Ban").addActionListener(e -> {
            if (tab.app.confirm("Ban " + player + "?\nThey can't join any more until you unban them.")) tell("ban " + player);
        });
        return menu;
    }

    private enum Action {
        WHITELIST_ADD("Add to whitelist", "whitelist add", true), WHITELIST_REMOVE("Remove from whitelist", "whitelist remove", true),
        WHITELIST_ON("Turn whitelist on", "whitelist on", false), WHITELIST_OFF("Turn whitelist off", "whitelist off", false),
        OP("Make operator", "op", true), DEOP("Remove operator", "deop", true), KICK("Kick", "kick", true), BAN("Ban", "ban", true), UNBAN("Unban", "pardon", true);
        final String label, command;
        final boolean needsName;
        Action(String label, String command, boolean needsName) { this.label = label; this.command = command; this.needsName = needsName; }
        @Override public String toString() { return label; }
    }

    /** For players who aren't online too, plus the whitelist. */
    private void players(Config.Server s) {
        JTextField name = new JTextField(16);
        JComboBox<Action> what = new JComboBox<>(Action.values());
        what.addActionListener(e -> name.setEnabled(((Action) what.getSelectedItem()).needsName));
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("What to do"));
        form.add(what);
        form.add(new JLabel("Player name"));
        form.add(name);
        if (!"Do it".equals(choose(form, "Players of " + s.name, "Do it", "Close"))) return;
        Action a = (Action) what.getSelectedItem();
        String who = name.getText().trim();
        if (a.needsName && !who.matches("\\.?\\w{1,16}")) { tab.app.info("Type a player name."); return; }
        if ((a == Action.OP || a == Action.BAN) && !tab.app.confirm(a.label + ": " + who + "?")) return;
        tell(a.needsName ? a.command + " " + who : a.command);
    }

    private Object choose(JComponent form, String title, Object... options) {
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[options.length - 1]);
        tab.app.showTop(pane, title);
        return pane.getValue();
    }

    // ------------------------------------------------------------- address

    void copyAddress(Config.Server s) {
        ServerHost h = tab.serverHosts.get(s.name);
        if (h != null && !h.publicAddress.isBlank()) s.publicAddress = h.publicAddress;
        if (s.tunnel && s.publicAddress.isBlank()) {
            String typed = JOptionPane.showInputDialog(tab.app.frame, "Paste the public address from your playit.gg page once. It's remembered after that.",
                    "Public address", JOptionPane.PLAIN_MESSAGE);
            if (typed == null || typed.isBlank()) return;
            s.publicAddress = typed.trim();
        }
        tab.app.config.save();
        boolean open = s.tunnel && !s.publicAddress.isBlank();
        String address = open ? s.publicAddress : ServersTab.joinAddress(s);
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(address), null);
        tab.app.info("Copied: " + address + (open ? "" : "\n\nThis one only works for people on your own network."));
    }

    // ------------------------------------------------------------- mods

    private void mods(Config.Server s) {
        LauncherGui app = tab.app;
        if (!"fabric".equalsIgnoreCase(s.loader)) { app.info("Only Fabric servers can have mods. You can change that with the gear in the server list."); return; }
        Path dir = tab.serverDir(s).resolve("mods");
        while (true) {
            List<ContentTab.CItem> items = new ArrayList<>();
            app.contentTab.scanInto(items, dir, ContentTab.Kind.MOD);
            items.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            JList<String> list = new JList<>(items.stream().map(it -> it.name + "   " + it.version + (it.enabled ? "" : "   (off)")).toArray(String[]::new));
            JScrollPane sc = new JScrollPane(items.isEmpty() ? new JLabel("  No mods yet.") : list);
            sc.setPreferredSize(new Dimension(520, 260));
            JPanel form = new JPanel(new BorderLayout(0, 8));
            form.add(new JLabel("Changes start working the next time the server starts."), BorderLayout.NORTH);
            form.add(sc, BorderLayout.CENTER);
            Object did = choose(form, "Mods of " + s.name, "Browse Modrinth", "Add file", "Turn on or off", "Remove", "Close");
            List<Path> picked = Arrays.stream(list.getSelectedIndices()).mapToObj(i -> items.get(i).file).toList();
            switch (String.valueOf(did)) {
                case "Browse Modrinth" -> {
                    Config.Profile asProfile = new Config.Profile(s.name, s.version, "fabric", s.ramMb);
                    asProfile.gameDir = "server/" + s.folder;
                    app.modrinthBrowser.browse(ModrinthBrowser.Type.MOD, asProfile, true);
                }
                case "Add file" -> addFiles(s, dir);
                case "Turn on or off", "Remove" -> {
                    if (tab.busy(s.name)) app.info("Stop the server first.");
                    else if (picked.isEmpty()) app.info("Pick a mod in the list first.");
                    else if (did.equals("Remove")) {
                        if (app.confirm("Remove " + picked.size() + (picked.size() == 1 ? " mod" : " mods") + "?\nThey go to the Recycle Bin."))
                            app.info(Doubles.moveToBin(picked, "Removed "));
                    } else for (Path f : picked) toggle(f);
                }
                default -> { return; }
            }
        }
    }

    private void addFiles(Config.Server s, Path dir) {
        for (java.io.File f : tab.app.pickFilesNative("Add mods to " + s.name, true, "jar")) {
            if (!f.getName().toLowerCase().endsWith(".jar")) continue;
            try {
                Files.createDirectories(dir);
                Files.copy(f.toPath(), dir.resolve(f.getName()), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ex) { tab.app.info("Couldn't add " + f.getName() + ": " + ex.getMessage()); }
        }
    }

    private void toggle(Path f) {
        String n = f.getFileName().toString();
        try { Files.move(f, f.resolveSibling(n.endsWith(".disabled") ? n.replaceAll("\\.disabled$", "") : n + ".disabled")); }
        catch (Exception ex) { tab.app.info("Couldn't change " + n + "."); }
    }

    // ------------------------------------------------------------- backups and worlds

    private void backups(Config.Server s) {
        LauncherGui app = tab.app;
        Path folder = WorldBackups.serverFolder(s);
        List<Path> all = WorldBackups.zips(folder);
        JList<String> list = new JList<>(all.stream().map(z -> WorldsTab.backupTime(z) + "   " + LauncherGui.humanSize(LauncherGui.dirSize(z))).toArray(String[]::new));
        if (!all.isEmpty()) list.setSelectedIndex(0);
        JScrollPane sc = new JScrollPane(all.isEmpty() ? new JLabel("  No backups yet.") : list);
        sc.setPreferredSize(new Dimension(480, 180));
        JCheckBox auto = new JCheckBox("Back up every " + ServerHost.BACKUP_HOURS + " hours while it runs, and when it stops", s.backups);
        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(new JLabel("<html>The last " + ServerHost.KEEP_BACKUPS + " backups are kept.<br>"
                + "Putting one back moves the world it has now to the Recycle Bin.</html>"), BorderLayout.NORTH);
        form.add(sc, BorderLayout.CENTER);
        form.add(auto, BorderLayout.SOUTH);
        Object did = choose(form, "Backups of " + s.name, "Put back", "Back up now", "Close");
        if (auto.isSelected() != s.backups) { s.backups = auto.isSelected(); app.config.save(); }
        if ("Put back".equals(did)) {
            if (list.getSelectedIndex() < 0 || all.isEmpty()) { app.info("Pick a backup first."); return; }
            if (tab.busy(s.name)) { app.info("Stop the server first."); return; }
            Path zip = all.get(list.getSelectedIndex());
            app.worldsTab.work("server-restore", () -> {
                WorldBackups.restoreTo(ServerProps.world(tab.serverDir(s)), zip);
                return "The world of " + s.name + " is back to " + WorldsTab.backupTime(zip) + ".";
            });
        } else if ("Back up now".equals(did)) {
            ServerHost running = tab.busy(s.name) ? tab.serverHosts.get(s.name) : null;
            if (running != null && !running.ready) { app.info("The server is still starting. Try again in a moment."); return; }
            app.worldsTab.work("server-backup", () -> (running != null ? running : new ServerHost(tab.serverDir(s))).backUp(folder));
        }
    }

    private void worldToProfile(Config.Server s) {
        LauncherGui app = tab.app;
        Path world = ServerProps.world(tab.serverDir(s));
        if (tab.busy(s.name)) { app.info("Stop the server first."); return; }
        if (!Files.exists(world.resolve("level.dat"))) { app.info("This server has no world yet."); return; }
        Config.Profile p = app.worldsTab.pickProfile(null, "Which profile gets a copy of the server's world?");
        if (p == null || !app.confirm("Copy the world of " + s.name + " to " + p.name + "?\nThe server keeps its own."
                + WorldInfo.versionWarning(world, p.version))) return;
        app.worldsTab.work("server-world-to-profile", () -> {
            Path to = WorldInfo.free(LauncherGui.ROOT.resolve(p.gameDir).resolve("saves"), s.name);
            WorldInfo.copy(world, to);
            return "The world is in " + p.name + " as \"" + to.getFileName() + "\".";
        });
    }
}
