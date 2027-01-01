package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.gavin.launcher.Theme.*;

/** The Server screen: create, run and manage local Minecraft servers. */
final class ServersTab {
    final LauncherGui app;
    ServersTab(LauncherGui app) { this.app = app; }

    // Host Server tab
    // Dawn-style multi-server hosting
    final java.util.Map<String, ServerHost> serverHosts = new java.util.HashMap<>();
    final java.util.Map<String, JTextArea> serverLogs = new java.util.HashMap<>();
    CardLayout serverCardLayout;
    JPanel serverCards;        // "list" | "console"
    JPanel serverListHost;     // scrollable host of server cards
    JScrollPane serverConsoleScroll;
    JTextArea serverConsole;   // console of the currently-open server
    JButton serverStartBtn;
    JTextField serverCmd;
    JLabel serverTitleLabel;
    String openServerName;     // which server the console view is showing

    // ============================================================ SERVER tab (Dawn-style multi-server)

    JComponent buildServerCard() {
        serverCardLayout = new CardLayout();
        serverCards = new JPanel(serverCardLayout);
        serverCards.setOpaque(false);
        serverCards.add(buildServerList(), "list");
        serverCards.add(buildServerConsole(), "console");
        return serverCards;
    }

    JComponent buildServerList() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setOpaque(false);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(app.heading("Host Server",
                "Create servers and run them on this PC — friends on your WiFi join your IP."), BorderLayout.CENTER);
        RoundButton create = new RoundButton("+ Create Server", GREEN_DK);
        create.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        create.addActionListener(e -> createServerDialog());
        JButton serversFolder = app.smallButton("Open folder");
        serversFolder.addActionListener(e -> app.openFolderPath(LauncherGui.ROOT.resolve("server")));
        JPanel cr = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        cr.setOpaque(false); cr.add(serversFolder); cr.add(create);
        north.add(cr, BorderLayout.EAST);
        root.add(north, BorderLayout.NORTH);

        serverListHost = new JPanel();
        serverListHost.setOpaque(false);
        serverListHost.setLayout(new BoxLayout(serverListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(serverListHost);
        sc.setOpaque(false); sc.getViewport().setOpaque(false); sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        JLabel ipNote = app.muted("<html>This PC: <b style='color:" + hex(ACCENT) + "'>" + ServerHost.localIp()
                + "</b> &nbsp; port <b>25565</b> &nbsp; — WiFi friends use that; internet friends need "
                + "port-forwarding or a free tunnel (playit.gg).</html>");
        root.add(ipNote, BorderLayout.SOUTH);
        return root;
    }

    JComponent buildServerConsole() {
        JPanel root = new JPanel(new BorderLayout(10, 8));
        root.setOpaque(false);

        JPanel top = new JPanel(new BorderLayout(10, 0));
        top.setOpaque(false);
        JButton back = app.smallButton("Servers");
        back.setIcon(new GlyphIcon("back", 13));
        back.setIconTextGap(7);
        back.setPreferredSize(new Dimension(130, 40));
        back.addActionListener(e -> { serverCardLayout.show(serverCards, "list"); refreshServers(); });
        serverTitleLabel = new JLabel("Server");
        serverTitleLabel.setForeground(TEXT);
        serverTitleLabel.setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
        serverStartBtn = app.smallButton("Start");
        serverStartBtn.addActionListener(e -> toggleOpenServer());
        JButton filesBtn = app.smallButton("Open files");
        filesBtn.addActionListener(e -> {
            Config.Server s = openServerName == null ? null : findServer(openServerName);
            if (s != null) openServerFolder(s);
        });
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        left.setOpaque(false); left.add(back); left.add(serverTitleLabel);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton copyBtn = app.smallButton("Copy address");
        copyBtn.setToolTipText("Copies what friends type in to join");
        copyBtn.addActionListener(e -> { Config.Server s = openServer(); if (s != null) manager.copyAddress(s); });
        right.setOpaque(false); right.add(copyBtn); right.add(filesBtn); right.add(serverStartBtn);
        top.add(left, BorderLayout.WEST);
        top.add(right, BorderLayout.EAST);
        JPanel head = new JPanel(new BorderLayout(0, 8));
        head.setOpaque(false);
        head.add(top, BorderLayout.NORTH);
        head.add(manager.buttons(), BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);
        root.add(manager.sidePanel(), BorderLayout.EAST);

        serverConsole = new JTextArea();
        serverConsole.setEditable(false);
        serverConsole.setBackground(PANEL);
        serverConsole.setForeground(TEXT);
        serverConsole.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        serverConsole.setBorder(new EmptyBorder(8, 10, 8, 10));
        serverConsoleScroll = new JScrollPane(serverConsole);
        serverConsoleScroll.setBorder(BorderFactory.createLineBorder(LINE));
        root.add(serverConsoleScroll, BorderLayout.CENTER);

        serverCmd = new JTextField();
        serverCmd.putClientProperty("JTextField.placeholderText", "type a server command (e.g. say hi, time set day) and press Enter…");
        serverCmd.addActionListener(e -> {
            ServerHost h = openServerName == null ? null : serverHosts.get(openServerName);
            if (h != null && h.isRunning()) {
                String c = serverCmd.getText().trim();
                if (!c.isEmpty()) { h.send(c); appendToLog(openServerName, "> " + c); serverCmd.setText(""); }
            }
        });
        root.add(serverCmd, BorderLayout.SOUTH);
        return root;
    }

    final ServerManager manager = new ServerManager(this);

    Config.Server openServer() { return openServerName == null ? null : findServer(openServerName); }

    /** Rebuild the server card list from config.servers. */
    void refreshServers() {
        if (serverListHost == null) return;
        serverListHost.removeAll();
        if (app.config.servers.isEmpty()) {
            JLabel empty = app.muted("No servers yet — click “+ Create Server” to make one.");
            empty.setBorder(new EmptyBorder(18, 4, 0, 0));
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            serverListHost.add(empty);
        } else {
            for (Config.Server s : app.config.servers) {
                serverListHost.add(serverCardRow(s));
                serverListHost.add(Box.createVerticalStrut(8));
            }
        }
        serverListHost.revalidate();
        serverListHost.repaint();
    }

    JComponent serverCardRow(Config.Server s) {
        boolean running = busy(s.name);
        JPanel cardP = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                if (running) {
                    g2.setStroke(new BasicStroke(1.5f)); g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        cardP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        String initial = (s.name == null || s.name.isBlank()) ? "S" : s.name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(app.makeLetterTile(initial, 40,
                running ? GREEN_DK : ACCENT)));
        tile.setPreferredSize(new Dimension(44, 44));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(s.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel meta = new JLabel("<html>" + cap(s.loader) + " " + s.version + "  ·  " + (s.ramMb / 1024) + " GB"
                + "  ·  <font color='" + hex(MUTED) + "'>" + joinAddress(s) + "</font>"
                + (s.tunnel ? "  ·  <font color='" + hex(ACCENT) + "'>public (playit)</font>" : "")
                + (running ? "  ·  <font color='#4CAF50'>running</font>"
                           : "  ·  <font color='" + hex(MUTED) + "'>stopped</font>") + "</html>");
        meta.setFont(font(DISPLAY_FAMILY, Font.PLAIN, 13));
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(Box.createVerticalStrut(2)); txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false);
        RoundButton go = new RoundButton(running ? "Stop" : "Start", running ? ACCENT : GREEN_DK);
        go.setFont(font(UI_FAMILY, Font.BOLD, 14));
        go.addActionListener(e -> {
            if (busy(s.name)) stopServer(s);
            else startServer(s);
        });
        JButton files = new JButton("Files");
        files.setContentAreaFilled(false); files.setBorderPainted(false); files.setFocusPainted(false);
        files.setForeground(MUTED);
        files.setFont(font(UI_FAMILY, Font.BOLD, 13));
        files.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        files.setToolTipText("Open this server's folder (server.properties, world, mods)");
        files.addActionListener(e -> openServerFolder(s));
        JButton gear = new JButton(new GlyphIcon("settings", 16));
        gear.setContentAreaFilled(false); gear.setBorderPainted(false); gear.setFocusPainted(false);
        gear.setForeground(MUTED);
        gear.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        gear.setToolTipText("Edit server");
        gear.addActionListener(e -> editServerDialog(s));
        btns.add(go); btns.add(files); btns.add(gear);
        cardP.add(btns, BorderLayout.EAST);

        cardP.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { openServerConsole(s); }
        });
        return cardP;
    }

    boolean busy(String name) {
        ServerHost h = serverHosts.get(name);
        return h != null && h.isBusy();
    }

    java.util.List<String> busyServers() { return serverHosts.keySet().stream().filter(this::busy).sorted().toList(); }

    static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    Path serverDir(Config.Server s) {
        return LauncherGui.ROOT.resolve("server").resolve(s.folder);
    }

    /** Open a server's folder (server.properties, world, mods) in the system file manager. */
    void openServerFolder(Config.Server s) {
        app.openFolderPath(serverDir(s));
    }

    JTextArea logFor(String serverName) {
        return serverLogs.computeIfAbsent(serverName, k -> {
            JTextArea ta = new JTextArea();
            ta.setEditable(false);
            style(ta);
            return ta;
        });
    }

    void style(JTextArea console) {
        console.setBackground(PANEL);
        console.setForeground(TEXT);
        console.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        console.setBorder(new EmptyBorder(8, 10, 8, 10));
    }

    void appendToLog(String serverName, String line) {
        JTextArea ta = logFor(serverName);
        ta.append(line + "\n");
        javax.swing.text.Document doc = ta.getDocument();
        int over = doc.getLength() - LauncherGui.LOG_MAX_CHARS;
        if (over > 0) {
            try { doc.remove(0, over); } catch (javax.swing.text.BadLocationException ignored) { }
        }
        ta.setCaretPosition(ta.getDocument().getLength());
        if (line.startsWith("== Server ")) {
            SwingUtilities.invokeLater(() -> {
                if (serverName.equals(openServerName) && !busy(serverName)) serverStartBtn.setText("Start");
                refreshServers();
                manager.refresh();
            });
        }
    }

    /** Agree to the Minecraft EULA once (required to host). */
    boolean ensureEula() {
        if (app.config.eulaAccepted) return true;
        int r = JOptionPane.showConfirmDialog(app.frame,
                "Running a server means you agree to the Minecraft EULA (minecraft.net/eula).\nAgree and continue?",
                "Minecraft EULA", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (r == JOptionPane.YES_OPTION) { app.config.eulaAccepted = true; app.config.save(); return true; }
        return false;
    }

    private static final int TRIES = 3;
    private static final long STEADY_MS = 10 * 60_000L;       // after running this long, old crashes don't count any more
    private final java.util.Map<String, Integer> crashes = new java.util.HashMap<>();

    void startServer(Config.Server s) { crashes.remove(s.name); launchServer(s); }

    /** Starts a crashed server again, up to 3 times in a row. */
    void ended(Config.Server s, ServerHost host, boolean crashed) {
        if (!crashed || !s.autoRestart || findServer(s.name) != s || busy(s.name)) return;
        if (System.currentTimeMillis() - host.startedAt > STEADY_MS) crashes.remove(s.name);
        int n = crashes.merge(s.name, 1, Integer::sum);
        if (n > TRIES) {
            appendToLog(s.name, "It keeps crashing, so it stays off.");
            app.info("\"" + s.name + "\" keeps crashing, so it stays off.\nIts console shows what went wrong.");
            return;
        }
        appendToLog(s.name, "Starting it again (try " + n + " of " + TRIES + ")…");
        launchServer(s);
    }

    private void launchServer(Config.Server s) {
        if (!ensureEula()) return;
        if (busy(s.name)) { openServerConsole(s); return; }
        ServerHost host = new ServerHost();
        host.markStarting();
        serverHosts.put(s.name, host);
        boolean again = crashes.containsKey(s.name);
        Path dir = serverDir(s);
        if (s.backups) host.backUpInto(WorldBackups.serverFolder(s));
        host.onEnd = crashed -> SwingUtilities.invokeLater(() -> ended(s, host, crashed));
        if (!again) { logFor(s.name).setText(""); openServerConsole(s); }
        if (s.name.equals(openServerName)) serverStartBtn.setText("Stop");
        new Thread(() -> {
            try {
                host.start(s.version, s.loader, s.ramMb, s.port, s.bindIp, s.tunnel, dir,
                        line -> SwingUtilities.invokeLater(() -> appendToLog(s.name, line)));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    appendToLog(s.name, "!! " + ex.getMessage());
                    appendToLog(s.name, "== Server stopped ==");
                });
            }
        }, "server-start-" + s.name).start();
        SwingUtilities.invokeLater(this::refreshServers);
    }

    void stopServer(Config.Server s) {
        ServerHost h = serverHosts.get(s.name);
        if (h != null) h.stop();
        appendToLog(s.name, "Stopping, the world is being saved…");
        refreshServers();
    }

    void toggleOpenServer() {
        if (openServerName == null) return;
        Config.Server s = findServer(openServerName);
        if (s == null) return;
        if (busy(s.name)) stopServer(s);
        else startServer(s);
    }

    /** The address friends on this network type in to join: LAN IP, plus the port if it isn't the default. */
    static String joinAddress(Config.Server s) {
        String ip = (s.bindIp != null && !s.bindIp.isBlank()) ? s.bindIp.trim() : ServerHost.localIp();
        return s.port == 25565 ? ip : ip + ":" + s.port;
    }

    void openServerConsole(Config.Server s) {
        openServerName = s.name;
        serverTitleLabel.setText(s.name + "  —  " + cap(s.loader) + " " + s.version + "  —  join " + joinAddress(s));
        serverConsoleScroll.setViewportView(logFor(s.name));
        boolean running = busy(s.name);
        serverStartBtn.setText(running ? "Stop" : "Start");
        serverCardLayout.show(serverCards, "console");
        manager.refresh();
    }

    Config.Server findServer(String name) {
        for (Config.Server s : app.config.servers) if (s.name.equals(name)) return s;
        return null;
    }

    void createServerDialog() { serverDialog(null); }
    void editServerDialog(Config.Server s) { serverDialog(s); }

    void serverDialog(Config.Server existing) {
        boolean isNew = existing == null;
        if (!isNew && busy(existing.name)) { app.info("Stop \"" + existing.name + "\" before editing it."); return; }
        JTextField nameF = new JTextField(isNew ? "" : existing.name, 18);
        JComboBox<String> verF = new JComboBox<>(new String[]{"26.3", "26.2", "26.1.2"});
        if (!isNew) verF.setSelectedItem(existing.version);
        JCheckBox againF = new JCheckBox("Start it again if it crashes (" + TRIES + " tries)", isNew || existing.autoRestart);
        JComboBox<String> loadF = new JComboBox<>(new String[]{"fabric", "vanilla"});
        int startGb = isNew ? 4 : Math.max(1, existing.ramMb / 1024);
        JSlider ramF = LauncherGui.ramSlider(startGb);
        JLabel ramL = app.muted(ramF.getValue() + " GB");
        ramF.addChangeListener(e -> ramL.setText(ramF.getValue() + " GB"));
        JTextField portF = new JTextField(isNew ? "25565" : String.valueOf(existing.port), 6);
        JTextField ipF = new JTextField(isNew ? "" : existing.bindIp, 14);
        JCheckBox tunnelF = new JCheckBox("Make public worldwide (playit.gg tunnel)", !isNew && existing.tunnel);
        if (!isNew) loadF.setSelectedItem(existing.loader);

        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("Server name")); form.add(nameF);
        form.add(new JLabel("Version (the [Reality] tag only works on 26.3)")); form.add(verF);
        form.add(new JLabel("Loader (fabric supports mods)")); form.add(loadF);
        JPanel ramRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        ramRow.add(new JLabel("RAM")); ramRow.add(ramF); ramRow.add(ramL);
        form.add(ramRow);
        form.add(new JLabel("Port")); form.add(portF);
        form.add(new JLabel("Bind IP (blank = all networks — the usual choice)")); form.add(ipF);
        form.add(tunnelF);
        form.add(againF);

        if (isNew) {
            int r = JOptionPane.showConfirmDialog(app.frame, form, "Create Server",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (r != JOptionPane.OK_OPTION) return;
        } else {
            Object[] opts = {"Save", "Delete", "Cancel"};
            int r = JOptionPane.showOptionDialog(app.frame, form, "Edit Server",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, opts, "Save");
            if (r == 2 || r == JOptionPane.CLOSED_OPTION) return;
            if (r == 1) {
                if (JOptionPane.showConfirmDialog(app.frame,
                        "Delete server \"" + existing.name + "\"? (Its files on disk are kept.)",
                        "Delete server", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
                ServerHost h = serverHosts.get(existing.name);
                if (h != null) h.stop();
                app.config.servers.remove(existing);
                app.config.save();
                refreshServers();
                return;
            }
        }
        String nm = nameF.getText().trim();
        if (nm.isEmpty()) { app.info("Give the server a name."); return; }
        String ver = String.valueOf(verF.getSelectedItem());
        String loader = String.valueOf(loadF.getSelectedItem());
        int ram = ramF.getValue() * 1024;
        int port = 25565;
        try { port = Integer.parseInt(portF.getText().trim()); } catch (Exception ignore) { }
        if (port < 1 || port > 65535) { app.info("Port must be between 1 and 65535."); return; }
        String bindIp = ipF.getText().trim();
        Config.Server sameName = findServer(nm);
        if (sameName != null && sameName != existing) { app.info("A server named \"" + nm + "\" already exists."); return; }
        if (!isNew && !ver.equals(existing.version)) {
            String warn = WorldInfo.versionWarning(ServerProps.world(serverDir(existing)), ver);
            if (!warn.isEmpty() && !app.confirm("Change " + existing.name + " to Minecraft " + ver + "?" + warn)) return;
        }
        if (isNew) {
            Config.Server ns = new Config.Server(nm, ver, loader, ram);
            ns.port = port; ns.bindIp = bindIp; ns.tunnel = tunnelF.isSelected(); ns.autoRestart = againF.isSelected();
            ns.folder = app.config.freeServerFolder(nm);
            app.config.servers.add(ns);
        } else {
            if (!nm.equals(existing.name)) { serverHosts.remove(existing.name); serverLogs.remove(existing.name); }
            existing.name = nm; existing.version = ver; existing.loader = loader; existing.ramMb = ram;
            existing.port = port; existing.bindIp = bindIp; existing.tunnel = tunnelF.isSelected(); existing.autoRestart = againF.isSelected();
        }
        app.config.save();
        refreshServers();
    }
}
