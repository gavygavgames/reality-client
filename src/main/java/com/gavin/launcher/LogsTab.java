package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Logs screen: game logs and crash reports for the active profile. */
final class LogsTab {
    final LauncherGui app;
    LogsTab(LauncherGui app) { this.app = app; }

    JPanel logListHost;      JLabel logHeading;
    JTextArea logView;       JScrollPane logViewScroll;

    // ------------------------------------------------------------- Logs tab

    JComponent buildLogsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        logHeading = app.heading("Logs", "Game logs for the active profile.");

        JPanel controls = new JPanel(new BorderLayout(10, 0));
        controls.setOpaque(false);
        controls.setBorder(new EmptyBorder(10, 0, 4, 0));
        JPanel lleft = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        lleft.setOpaque(false);
        lleft.add(app.muted("Profile"));
        app.logProfileBox = app.makeProfileBox(this::refreshLogs);
        lleft.add(app.logProfileBox);
        controls.add(lleft, BorderLayout.WEST);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        toolbar.setOpaque(false);
        JButton open = app.smallButton("Open folder");
        JButton refreshB = app.smallButton("Refresh");
        open.addActionListener(e -> app.openSub("logs"));
        refreshB.addActionListener(e -> refreshLogs());
        toolbar.add(open); toolbar.add(refreshB);
        controls.add(toolbar, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(logHeading, BorderLayout.NORTH);
        north.add(controls, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        logListHost = new JPanel();
        logListHost.setOpaque(false);
        logListHost.setLayout(new BoxLayout(logListHost, BoxLayout.Y_AXIS));
        JScrollPane listScroll = new JScrollPane(logListHost);
        listScroll.setBorder(BorderFactory.createLineBorder(LINE));
        listScroll.getViewport().setBackground(PANEL);
        listScroll.getVerticalScrollBar().setUnitIncrement(16);
        listScroll.setPreferredSize(new Dimension(230, 10));

        logView = new JTextArea();
        logView.setEditable(false);
        logView.setBackground(PANEL);
        logView.setForeground(TEXT);
        logView.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        logView.setBorder(new EmptyBorder(8, 10, 8, 10));
        logViewScroll = new JScrollPane(logView);
        logViewScroll.setBorder(BorderFactory.createLineBorder(LINE));
        logViewScroll.getViewport().setBackground(PANEL);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, logViewScroll);
        split.setDividerLocation(230);
        split.setBorder(null);
        split.setOpaque(false);
        root.add(split, BorderLayout.CENTER);
        return root;
    }

    void refreshLogs() {
        if (logListHost == null) return;
        if (app.logProfileBox != null) app.fillProfileBox(app.logProfileBox);
        Config.Profile p = app.config.selected();
        logHeading.setText("<html><b style='font-size:20px'>Logs</b> &nbsp; "
                + "<font color='" + hex(MUTED) + "' style='font-size:13px'>" + p.name + " · logs folder</font></html>");
        logListHost.removeAll();
        Path dir = app.gameDir().resolve("logs");
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isRegularFile)
                 .filter(f -> { String n = f.getFileName().toString().toLowerCase();
                                return n.endsWith(".log") || n.endsWith(".log.gz") || n.endsWith(".txt"); })
                 .forEach(files::add);
            } catch (Exception ignored) { }
        }
        // latest.log pinned to the top, then newest-modified first
        files.sort((a, b) -> {
            boolean la = a.getFileName().toString().equalsIgnoreCase("latest.log");
            boolean lb = b.getFileName().toString().equalsIgnoreCase("latest.log");
            if (la != lb) return la ? -1 : 1;
            return Long.compare(LauncherGui.modMs(b), LauncherGui.modMs(a));
        });
        if (files.isEmpty()) {
            JLabel e = app.muted("No logs");
            e.setAlignmentX(Component.LEFT_ALIGNMENT);
            e.setBorder(new EmptyBorder(14, 8, 0, 0));
            logListHost.add(e);
            logView.setText("No logs yet — launch this profile to generate logs.\n");
        } else {
            for (Path f : files) logListHost.add(logRow(f));
            loadLog(files.get(0));
        }
        logListHost.revalidate();
        logListHost.repaint();
    }

    /** A clickable log-file row; clicking loads it into the viewer on the right. */
    JComponent logRow(Path f) {
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(SEL);
        card.setBorder(new EmptyBorder(9, 12, 9, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(f.getFileName().toString());
        name.setForeground(TEXT);
        name.setFont(font(UI_FAMILY, Font.BOLD, 13));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel size = app.muted(LauncherGui.humanSize(LauncherGui.dirSize(f)));
        size.setFont(font(UI_FAMILY, Font.PLAIN, 11));
        size.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(size);
        card.add(txt, BorderLayout.CENTER);

        card.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { loadLog(f); }
            public void mouseEntered(java.awt.event.MouseEvent e) { card.setBackground(SELHOVER); }
            public void mouseExited(java.awt.event.MouseEvent e) { card.setBackground(SEL); }
        });

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(3, 3, 3, 3));
        wrap.add(card, BorderLayout.CENTER);
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrap;
    }

    /** Read a log file (gzip-aware) into the viewer, showing the tail if it's huge. */
    void loadLog(Path f) {
        if (logView == null) return;
        logView.setText("Loading " + f.getFileName() + "…");
        new Thread(() -> {
            String content;
            try {
                byte[] raw;
                if (f.getFileName().toString().toLowerCase().endsWith(".gz")) {
                    try (java.util.zip.GZIPInputStream in =
                                 new java.util.zip.GZIPInputStream(Files.newInputStream(f))) {
                        raw = in.readAllBytes();
                    }
                } else {
                    raw = Files.readAllBytes(f);
                }
                content = new String(raw, StandardCharsets.UTF_8);
                int cap = 500_000;
                if (content.length() > cap) {
                    content = "… (showing the last " + (cap / 1000) + " KB of "
                            + LauncherGui.humanSize(raw.length) + ") …\n\n" + content.substring(content.length() - cap);
                }
            } catch (Exception ex) {
                content = "Couldn't read " + f.getFileName() + ": " + ex.getMessage();
            }
            final String c = content;
            SwingUtilities.invokeLater(() -> {
                logView.setText(c);
                logView.setCaretPosition(logView.getDocument().getLength());  // jump to newest lines
            });
        }, "load-log").start();
    }
}
