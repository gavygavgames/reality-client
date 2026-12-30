package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.nio.file.Files;
import java.util.Set;

import static com.gavin.launcher.Theme.*;

/** The Settings screen. */
final class SettingsTab {
    final LauncherGui app;
    SettingsTab(LauncherGui app) { this.app = app; }

    JTextField clientIdField;
    JLabel settingsSkinPreview;

    // ============================================================ SETTINGS tab

    JComponent buildSettingsTab() {
        JPanel root = new JPanel();
        root.setOpaque(false);
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.add(app.heading("Settings", "Saved to run/launcher.json."));
        root.add(Box.createVerticalStrut(12));

        // ---- Microsoft accounts (multiple) ----
        root.add(app.heading("Accounts", "Sign in with one or more Microsoft accounts and switch between them."));
        JPanel accRow = app.row();
        accRow.add(app.muted("Active"));
        app.accountsUi.accountBox = new JComboBox<>();
        app.accountsUi.accountBox.setPreferredSize(new Dimension(180, 32));
        app.accountsUi.accountBox.addActionListener(e -> {
            if (app.accountsUi.updatingAccounts) return;
            String sel = (String) app.accountsUi.accountBox.getSelectedItem();
            if (sel != null && !sel.equals(app.config.activeAccount)) {
                app.config.activeAccount = sel; app.config.save(); app.accountsUi.refreshAccount();
            }
        });
        app.accountsUi.signInOutButton = app.smallButton("Add account");
        app.accountsUi.signInOutButton.addActionListener(e -> app.accountsUi.onSignIn());
        JButton removeAcc = app.smallButton("Remove");
        removeAcc.addActionListener(e -> app.accountsUi.onSignOut());
        accRow.add(app.accountsUi.accountBox);
        accRow.add(app.accountsUi.signInOutButton);
        accRow.add(removeAcc);
        root.add(accRow);
        root.add(Box.createVerticalStrut(16));
        app.accountsUi.refreshAccount();

        // snapshots
        JPanel snapRow = app.row();
        JCheckBox snap = new JCheckBox("Show snapshot versions in dropdowns", app.config.showSnapshots);
        snap.setOpaque(false);
        snap.setForeground(TEXT);
        snap.addActionListener(e -> { app.config.showSnapshots = snap.isSelected(); app.config.save(); });
        snapRow.add(snap);
        root.add(snapRow);

        // (Skin + Cape moved to the Wardrobe tab.)

        // ---- Main-menu background ----
        root.add(Box.createVerticalStrut(12));
        root.add(app.heading("Main-menu background", "An image shown behind the Home screen."));
        JPanel bgRow = app.row();
        JButton bgPick = app.smallButton("Choose image…");
        JButton bgClear = app.smallButton("Clear");
        JLabel bgState = app.muted(app.config.menuBackground == null || app.config.menuBackground.isBlank()
                ? "None" : new File(app.config.menuBackground).getName());
        bgPick.addActionListener(e -> {
            File f = app.pickFileNative("Pick a main-menu background (PNG / JPG / WebP)", "png", "jpg", "jpeg", "gif", "bmp", "webp");
            if (f != null) {
                String path = f.getAbsolutePath();
                app.bannerCache.remove(path); app.bannerMisses.remove(path);
                app.config.menuBackground = path; app.config.save();
                bgState.setText(f.getName());
                if (app.homeTab.homeRoot != null) app.homeTab.homeRoot.repaint();
            }
        });
        bgClear.addActionListener(e -> {
            app.config.menuBackground = ""; app.config.save();
            bgState.setText("None");
            if (app.homeTab.homeRoot != null) app.homeTab.homeRoot.repaint();
        });
        bgRow.add(bgPick);
        bgRow.add(bgClear);
        bgRow.add(bgState);
        root.add(bgRow);

        // ---- Launcher preferences ----
        root.add(Box.createVerticalStrut(16));
        root.add(app.heading("Launcher", "How Reality Client runs your game."));

        // Default RAM for new profiles
        JPanel ramRow = app.row();
        ramRow.add(app.muted("Default RAM (new profiles)"));
        int gb = Math.max(1, app.config.defaultRamMb / 1024);
        JSlider ramSl = LauncherGui.ramSlider(gb);
        ramSl.setOpaque(false);
        ramSl.setPreferredSize(new Dimension(180, 28));
        JLabel ramLbl = app.muted(ramSl.getValue() + " GB");
        ramSl.addChangeListener(e -> {
            ramLbl.setText(ramSl.getValue() + " GB");
            if (!ramSl.getValueIsAdjusting()) { app.config.defaultRamMb = ramSl.getValue() * 1024; app.config.save(); }
        });
        ramRow.add(ramSl); ramRow.add(ramLbl);
        root.add(ramRow);

        // Java override
        JPanel javaRow = app.row();
        javaRow.add(app.muted("Java"));
        JTextField javaField = new JTextField(app.config.javaPath, 24);
        javaField.setMaximumSize(new Dimension(320, 30));
        javaField.putClientProperty("JTextField.placeholderText", "Bundled JDK (leave empty)");
        javaField.addFocusListener(new java.awt.event.FocusAdapter() {
            public void focusLost(java.awt.event.FocusEvent e) {
                app.config.javaPath = javaField.getText().trim(); app.config.save();
                Launcher.javaOverride = app.config.javaPath;
            }
        });
        JButton javaBrowse = app.smallButton("Browse…");
        javaBrowse.addActionListener(e -> {
            File f = app.pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f == null) return;
            app.config.javaPath = f.getAbsolutePath();
            javaField.setText(app.config.javaPath); app.config.save();
            Launcher.javaOverride = app.config.javaPath;
        });
        javaRow.add(javaField); javaRow.add(javaBrowse);
        root.add(javaRow);
        root.add(app.muted("Leave empty to use the JDK bundled with Reality Client."));

        // Per-version Java: a different JDK for specific Minecraft versions.
        JPanel perVerRow = app.row();
        JButton perVerBtn = app.smallButton("Per-version Java…");
        perVerBtn.addActionListener(e -> perVersionJavaDialog());
        perVerRow.add(perVerBtn);
        root.add(perVerRow);
        root.add(app.muted("Point specific versions at their own JDK (e.g. old versions on JDK 21). Beaten by a profile's own Java."));

        // Theme
        root.add(Box.createVerticalStrut(8));
        JPanel themeRow = app.row();
        themeRow.add(app.muted("Theme"));
        JComboBox<String> themeBox = new JComboBox<>(themeNames().toArray(String[]::new));
        themeBox.setSelectedItem(themeNames().contains(app.config.colorTheme) ? app.config.colorTheme : "Reality red");
        themeBox.addActionListener(e -> {
            app.config.colorTheme = String.valueOf(themeBox.getSelectedItem());
            app.config.accentColor = "";
            app.config.save();
            SwingUtilities.invokeLater(app::restyle);
        });
        themeRow.add(themeBox);
        root.add(themeRow);

        // Accent colour
        root.add(Box.createVerticalStrut(8));
        JPanel accentRow = app.row();
        accentRow.add(app.muted("Accent colour"));
        for (java.util.Map.Entry<String, Integer> e : ACCENTS.entrySet()) accentRow.add(accentSwatch(e.getKey(), e.getValue()));
        root.add(accentRow);
        root.add(app.muted("Picking a theme sets its own accent colour. You can change it after."));

        // Pixel-Art theme
        root.add(Box.createVerticalStrut(8));
        JPanel pixRow = app.row();
        JCheckBox pixCb = new JCheckBox("Pixel-Art theme (Minecraft-style font)", "pixel".equalsIgnoreCase(app.config.theme));
        pixCb.setOpaque(false); pixCb.setForeground(TEXT);
        pixCb.addActionListener(e -> {
            app.config.theme = pixCb.isSelected() ? "pixel" : "default";
            app.config.save();
            SwingUtilities.invokeLater(app::restyle);
        });
        pixRow.add(pixCb);
        root.add(pixRow);

        // Behaviour
        root.add(Box.createVerticalStrut(8));
        JPanel askRow = app.row();
        JCheckBox askCb = new JCheckBox("Ask which account to play as each time (you have multiple)", app.config.askAccountOnPlay);
        askCb.setOpaque(false); askCb.setForeground(TEXT);
        askCb.addActionListener(e -> { app.config.askAccountOnPlay = askCb.isSelected(); app.config.save(); });
        askRow.add(askCb);
        root.add(askRow);

        JPanel minRow = app.row();
        JCheckBox minCb = new JCheckBox("Minimise the launcher when a game starts", app.config.minimizeOnPlay);
        minCb.setOpaque(false); minCb.setForeground(TEXT);
        minCb.addActionListener(e -> { app.config.minimizeOnPlay = minCb.isSelected(); app.config.save(); });
        minRow.add(minCb);
        root.add(minRow);

        JPanel backupRow = app.row();
        JCheckBox backupCb = new JCheckBox("Back up worlds after playing (keeps the last " + WorldBackups.KEEP + " of each)", app.config.backupWorlds);
        backupCb.setOpaque(false); backupCb.setForeground(TEXT);
        backupCb.addActionListener(e -> { app.config.backupWorlds = backupCb.isSelected(); app.config.save(); });
        backupRow.add(backupCb);
        root.add(backupRow);

        JPanel dataRow = app.row();
        dataRow.add(app.muted("Data folder"));
        JButton openData = app.smallButton("Open run folder");
        openData.addActionListener(e -> {
            app.openFolderPath(LauncherGui.ROOT);
        });
        dataRow.add(openData);
        JButton cleanUp = app.smallButton("Clean up…");
        cleanUp.setToolTipText("Finds old backups, logs and leftovers. Always asks first");
        cleanUp.addActionListener(e -> CleanUp.ask(app));
        dataRow.add(cleanUp);
        root.add(dataRow);

        root.add(Box.createVerticalStrut(10));

        JScrollPane sp = new JScrollPane(root);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    /** A small clickable accent-colour swatch. */
    JButton accentSwatch(String name, int rgb) {
        RoundButton b = new RoundButton("", new Color(rgb));
        b.setPreferredSize(new Dimension(34, 24));
        b.setToolTipText(name);
        b.addActionListener(e -> {
            app.config.accentColor = String.format("%06X", rgb & 0xFFFFFF);
            app.config.save();
            SwingUtilities.invokeLater(app::restyle);
        });
        return b;
    }

    /** Manage a Java path per Minecraft version (used at launch unless a profile overrides it). */
    void perVersionJavaDialog() {
        JDialog d = new JDialog(app.frame, "Per-version Java", true);
        d.setLayout(new BorderLayout(0, 8));

        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(list);
        sc.setPreferredSize(new Dimension(540, 220));

        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            list.removeAll();
            if (app.config.javaByVersion.isEmpty()) {
                list.add(new JLabel("  No per-version Java set — all versions use the Settings / bundled Java."));
            } else {
                for (java.util.Map.Entry<String, String> en : new java.util.TreeMap<>(app.config.javaByVersion).entrySet()) {
                    JPanel r = new JPanel(new BorderLayout(8, 0));
                    r.add(new JLabel("  " + en.getKey()), BorderLayout.WEST);
                    r.add(new JLabel(en.getValue()), BorderLayout.CENTER);
                    JButton rm = new JButton("Remove");
                    rm.addActionListener(ev -> { app.config.javaByVersion.remove(en.getKey()); app.config.save(); rebuild[0].run(); });
                    r.add(rm, BorderLayout.EAST);
                    r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
                    list.add(r);
                }
            }
            list.revalidate();
            list.repaint();
        };
        rebuild[0].run();

        JPanel add = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JComboBox<String> verBox = new JComboBox<>();
        verBox.setEditable(true);
        app.versionsUi.fillVersionBox(verBox);
        JTextField pathF = new JTextField(18);
        pathF.putClientProperty("JTextField.placeholderText", "JDK folder or java.exe");
        JButton browse = new JButton("Browse…");
        browse.addActionListener(ev -> {
            File f = app.pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f != null) pathF.setText(f.getAbsolutePath());
        });
        JButton set = new JButton("Set");
        set.addActionListener(ev -> {
            String v = String.valueOf(verBox.getSelectedItem()).trim();
            String pth = pathF.getText().trim();
            if (v.isEmpty() || v.startsWith(Versions.VER_HDR)) { app.info("Pick a Minecraft version first."); return; }
            if (pth.isEmpty()) app.config.javaByVersion.remove(v);
            else app.config.javaByVersion.put(v, pth);
            app.config.save();
            pathF.setText("");
            rebuild[0].run();
        });
        add.add(new JLabel("Version")); add.add(verBox); add.add(pathF); add.add(browse); add.add(set);

        JButton done = new JButton("Done");
        done.addActionListener(ev -> d.dispose());
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(add, BorderLayout.CENTER);
        south.add(done, BorderLayout.EAST);

        d.add(new JLabel("  A Java path per Minecraft version (empty path = remove):"), BorderLayout.NORTH);
        d.add(sc, BorderLayout.CENTER);
        d.add(south, BorderLayout.SOUTH);
        d.pack();
        d.setLocationRelativeTo(app.frame);
        d.setVisible(true);
    }
}
