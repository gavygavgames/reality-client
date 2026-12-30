package com.gavin.launcher;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Profiles screen: profile cards, filters and the profile list. */
final class ProfilesTab {
    final LauncherGui app;
    ProfilesTab(LauncherGui app) { this.app = app; }

    JPanel profileCardHost;
    String profileFilter = "Java";             // Java | Bedrock | Pinned | Custom | Server | Modpack
    final List<JButton> profileCatTabs = new ArrayList<>();
    JTextField profileSearch;                  // Profiles-tab search box

    // =========================================================== PROFILES tab

    JComponent buildProfilesTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));

        // heading row with a green "New profile" on the right
        JPanel headRow = new JPanel(new BorderLayout());
        headRow.setOpaque(false);
        headRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        headRow.add(app.heading("Profiles", "Pick a profile and hit Play. Drag cards to reorder them."), BorderLayout.WEST);
        RoundButton newProf = new RoundButton("+ New profile", GREEN);
        newProf.setForeground(Color.WHITE);
        newProf.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        newProf.setPreferredSize(new Dimension(150, 38));
        newProf.addActionListener(e -> app.profileWizard.newProfileWizard());
        JPanel newWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        newWrap.setOpaque(false);
        JButton modpack = app.smallButton("+ Modpack");
        modpack.setToolTipText("Install a modpack from Modrinth as a new profile");
        modpack.addActionListener(e -> app.modrinthBrowser.browse(ModrinthBrowser.Type.MODPACK));
        newWrap.add(modpack);
        newWrap.add(Box.createHorizontalStrut(8));
        newWrap.add(newProf);
        headRow.add(newWrap, BorderLayout.EAST);
        top.add(headRow);
        top.add(Box.createVerticalStrut(8));

        // search box
        profileSearch = new JTextField();
        profileSearch.putClientProperty("JTextField.placeholderText", "Search profiles…");
        profileSearch.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        profileSearch.setAlignmentX(Component.LEFT_ALIGNMENT);
        profileSearch.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
        });
        top.add(profileSearch);
        top.add(Box.createVerticalStrut(8));
        top.add(buildProfileCatBar());
        root.add(top, BorderLayout.NORTH);

        profileCardHost = new JPanel(new WrapLayout(FlowLayout.LEFT, 12, 12));
        profileCardHost.setOpaque(false);
        JScrollPane sc = new JScrollPane(profileCardHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        root.add(sc, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton edit = app.smallButton("Edit");
        JButton dup = app.smallButton("Duplicate");
        JButton del = app.smallButton("Delete");
        JButton use = app.smallButton("Set active");
        JButton undo = app.smallButton("Undo changes");
        undo.setToolTipText("Go back to how the active profile's mods and settings were");
        undo.addActionListener(e -> undoDialog(app.config.selected()));
        JButton folder = app.smallButton("Open folder");
        folder.setToolTipText("Opens a folder with ALL your profiles in it (Dawn ones too)");
        folder.addActionListener(e -> openAllProfilesFolder());
        JButton copy = app.smallButton("Copy settings");
        copy.setToolTipText("Copy keybinds or video settings from one profile to another");
        copy.addActionListener(e -> copySettingsDialog());
        buttons.add(edit); buttons.add(dup); buttons.add(del); buttons.add(use); buttons.add(copy); buttons.add(undo); buttons.add(folder);
        root.add(buttons, BorderLayout.SOUTH);

        dup.addActionListener(e -> {
            if (app.selProfile >= 0 && app.selProfile < app.config.profiles.size())
                duplicateProfile(app.config.profiles.get(app.selProfile));
        });
        edit.addActionListener(e -> {
            if (app.selProfile >= 0 && app.selProfile < app.config.profiles.size()
                    && app.profileWizard.editProfileDialog(app.config.profiles.get(app.selProfile))) refreshProfiles();
        });
        del.addActionListener(e -> {
            if (app.selProfile < 0 || app.selProfile >= app.config.profiles.size()) return;
            if (app.config.profiles.size() == 1) { app.info("You need at least one profile."); return; }
            Config.Profile p = app.config.profiles.get(app.selProfile);
            if (app.profilesRunning.contains(p.name)) { app.info("Close Minecraft (" + p.name + ") first."); return; }
            Object choice = deleteChoice(p);
            if (choice != null) {
                if (choice.equals(REMOVE_FILES)) {
                    try { removeFiles(p); }
                    catch (Exception ex) { app.info("The profile was kept: " + ex.getMessage() + "."); return; }
                }
                app.config.profiles.remove(app.selProfile);
                if (app.config.selectedProfile.equals(p.name)) app.config.selectedProfile = app.config.profiles.get(0).name;
                app.selProfile = 0;
                app.config.save();
                refreshProfiles();
            }
        });
        use.addActionListener(e -> setActiveProfile(app.selProfile));
        return root;
    }

    /** Card colours to pick from; the default follows the theme. */
    static final java.util.Map<String, String> COLORS = new java.util.LinkedHashMap<>();
    static {
        String[] c = {"Default", "", "Orange", "F97316", "Yellow", "EAB308", "Green", "22C55E", "Teal", "14B8A6",
                "Blue", "3B82F6", "Purple", "A855F7", "Pink", "EC4899", "Grey", "6B7280"};
        for (int i = 0; i < c.length; i += 2) COLORS.put(c[i], c[i + 1]);
    }

    static String colorName(String hex) {
        for (var e : COLORS.entrySet()) if (e.getValue().equalsIgnoreCase(hex)) return e.getKey();
        return "Default";
    }

    static Color colorOf(Config.Profile p) {
        try { return p.color.isBlank() ? ACCENT : new Color(Integer.parseInt(p.color, 16)); }
        catch (NumberFormatException bad) { return ACCENT; }
    }

    /** Copies keybinds, video settings or both between two profiles. */
    void copySettingsDialog() {
        List<Config.Profile> all = app.config.profiles;
        if (all.size() < 2) { app.info("You need two profiles for this."); return; }
        String[] names = all.stream().map(p -> p.name).toArray(String[]::new);
        JComboBox<String> from = new JComboBox<>(names), to = new JComboBox<>(names);
        to.setSelectedItem(app.config.selected().name);
        from.setSelectedIndex(to.getSelectedIndex() == 0 ? 1 : 0);
        JCheckBox keys = new JCheckBox("Keybinds", true), video = new JCheckBox("Video settings", true);
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("Copy from")); form.add(from);
        form.add(new JLabel("To")); form.add(to);
        form.add(keys); form.add(video);
        Object[] options = {"Copy", "Cancel"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        app.showTop(pane, "Copy settings");
        if (!options[0].equals(pane.getValue())) return;
        Config.Profile a = all.get(from.getSelectedIndex()), b = all.get(to.getSelectedIndex());
        if (a == b) { app.info("Pick two different profiles."); return; }
        if (!keys.isSelected() && !video.isSelected()) { app.info("Tick keybinds, video settings or both."); return; }
        if (app.profilesRunning.contains(b.name)) { app.info("Close Minecraft (" + b.name + ") first."); return; }
        new Thread(() -> {
            String msg;
            try {
                ProfileSnapshots.take(folderOf(b), "Before copying settings from " + a.name);
                int n = GameOptions.copy(folderOf(a), folderOf(b), keys.isSelected(), video.isSelected());
                msg = "Copied " + n + " settings from " + a.name + " to " + b.name + ".";
            } catch (Exception ex) { msg = "Nothing was copied: " + ex.getMessage() + "."; }
            String done = msg;
            SwingUtilities.invokeLater(() -> app.info(done));
        }, "copy-settings").start();
    }

    /** Puts a dragged profile in the place of the one it was dropped on. */
    void moveProfile(Config.Profile p, Config.Profile onto) {
        if (p == onto) return;
        List<Config.Profile> all = app.config.profiles;
        Config.Profile picked = app.selProfile >= 0 && app.selProfile < all.size() ? all.get(app.selProfile) : p;
        int at = all.indexOf(onto);
        all.remove(p);
        all.add(at, p);
        app.selProfile = all.indexOf(picked);
        app.config.save();
        refreshProfiles();
    }

    private Config.Profile dropOn;      // the card a dragged one would land on

    private static final String KEEP_FILES = "Keep its files", REMOVE_FILES = "Move files to Recycle Bin";

    /** What to do with a deleted profile's files, or null for cancel. Folders of other launchers are never touched. */
    private Object deleteChoice(Config.Profile p) {
        boolean ours = ownsItsFolder(p);
        Object[] options = ours ? new Object[]{KEEP_FILES, REMOVE_FILES, "Cancel"} : new Object[]{KEEP_FILES, "Cancel"};
        JOptionPane pane = new JOptionPane("Delete profile \"" + p.name + "\"?\n\n" + (ours
                ? "Its files are its worlds, mods and settings. Shared packs and screenshots always stay."
                : "Its folder is used by another launcher or profile too, so the files stay."),
                JOptionPane.QUESTION_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, "Cancel");
        app.showTop(pane, "Delete profile");
        return KEEP_FILES.equals(pane.getValue()) || REMOVE_FILES.equals(pane.getValue()) ? pane.getValue() : null;
    }

    boolean ownsItsFolder(Config.Profile p) {
        Path dir = folderOf(p);
        return dir.startsWith(LauncherGui.ROOT.resolve("profiles").toAbsolutePath().normalize()) && !SharedFolders.isLink(dir)
                && app.config.profiles.stream().noneMatch(o -> o != p && folderOf(o).equals(dir));
    }

    private static Path folderOf(Config.Profile p) { return LauncherGui.ROOT.resolve(p.gameDir).toAbsolutePath().normalize(); }

    void removeFiles(Config.Profile p) throws java.io.IOException {
        SharedFolders.unlinkProfile(folderOf(p));
        try { Trash.move(folderOf(p)); }
        catch (java.io.IOException ex) { SharedFolders.linkProfile(p); throw ex; }
    }

    /** Lists the save points of a profile's mods and settings, to go back to one or make a new one. */
    void undoDialog(Config.Profile p) {
        Path dir = LauncherGui.ROOT.resolve(p.gameDir);
        List<ProfileSnapshots.Snapshot> all = ProfileSnapshots.list(dir);
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("MMM d, h:mm a");
        JList<String> list = new JList<>(all.stream().map(s -> when.format(new java.util.Date(s.time())) + "   " + s.label()).toArray(String[]::new));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        if (!all.isEmpty()) list.setSelectedIndex(0);
        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(new JLabel("<html>Go back to how the mods and settings of <b>" + ModrinthBrowser.htmlEsc(p.name)
                + "</b> were.<br>Worlds are not changed.</html>"), BorderLayout.NORTH);
        JScrollPane sc = new JScrollPane(all.isEmpty() ? new JLabel("  No save points yet. One is made before every big change.") : list);
        sc.setPreferredSize(new Dimension(460, 180));
        form.add(sc, BorderLayout.CENTER);
        Object[] options = all.isEmpty() ? new Object[]{"Make a save point", "Close"} : new Object[]{"Go back", "Make a save point", "Close"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, "Close");
        app.showTop(pane, "Undo changes");
        boolean back = "Go back".equals(pane.getValue());
        if (!back && !"Make a save point".equals(pane.getValue())) return;
        if (back && app.profilesRunning.contains(p.name)) { app.info("Close Minecraft (" + p.name + ") first."); return; }
        if (back && list.getSelectedIndex() < 0) { app.info("Pick a save point first."); return; }
        ProfileSnapshots.Snapshot to = back ? all.get(list.getSelectedIndex()) : null;
        new Thread(() -> {
            String msg;
            try {
                if (back) { ProfileSnapshots.restore(dir, to); msg = p.name + " is back to \"" + to.label() + "\"."; }
                else { ProfileSnapshots.take(dir, "Saved by you"); msg = "Save point made for " + p.name + "."; }
            } catch (Exception ex) { msg = "That didn't work: " + ex.getMessage() + "."; }
            String done = msg;
            SwingUtilities.invokeLater(() -> { refreshProfiles(); app.info(done); });
        }, "undo-profile").start();
    }

    void setActiveProfile(int i) {
        if (i < 0 || i >= app.config.profiles.size()) return;
        app.config.selectedProfile = app.config.profiles.get(i).name;
        app.config.save();
        refreshProfiles();
    }

    /** Clones a profile (its mods/config/resourcepacks/options, not worlds) into a new one. */
    void duplicateProfile(Config.Profile src) {
        if (src == null) return;
        String base = src.name + " Copy";
        String nn = base;
        for (int i = 2; app.config.find(nn) != null; i++) nn = base + " " + i;
        final String newName = nn;
        Config.Profile dup = new Config.Profile(newName, src.version, src.loader, src.ramMb);
        dup.gameDir = app.config.freeGameDir(newName, true);
        dup.lockedMods.addAll(src.lockedMods);
        dup.javaPath = src.javaPath;
        dup.javaArgs = src.javaArgs;
        dup.color = src.color;
        app.config.profiles.add(dup);
        app.config.selectedProfile = newName;
        app.config.save();
        refreshProfiles();
        System.out.println("== Duplicating \"" + src.name + "\" -> \"" + newName + "\" (mods, settings, server list; worlds skipped) ==");
        new Thread(() -> {
            Path from = LauncherGui.ROOT.resolve(src.gameDir);
            Path to = LauncherGui.ROOT.resolve(dup.gameDir);
            // Copy everything that makes a profile feel the same — server list (servers.dat),
            // options/keybinds, mods, config and packs — but skip the big worlds folder and
            // regenerable caches/logs so duplicating stays fast.
            java.util.Set<String> skip = java.util.Set.of("saves", "logs", "logs.old", "crash-reports", ".fabric", "downloads", ".last-mod-update");
            try {
                Files.createDirectories(to);
                if (Files.isDirectory(from)) {
                    try (Stream<Path> top = Files.list(from)) {
                        for (Path p : (Iterable<Path>) top::iterator) {
                            String n = p.getFileName().toString();
                            if (skip.contains(n) || SharedFolders.isSharedName(n)) continue;   // shared, linked below
                            if (Files.isDirectory(p)) copyTree(p, to.resolve(n));
                            else Files.copy(p, to.resolve(n), StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            } catch (Exception ex) {
                System.out.println("  (copy issue: " + ex.getMessage() + ")");
            }
            SharedFolders.linkProfile(dup);
            System.out.println("== Duplicate ready: " + newName + " ==");
            SwingUtilities.invokeLater(this::refreshProfiles);
        }, "dup").start();
    }

    void copyTree(Path from, Path to) {
        if (!Files.isDirectory(from)) return;
        try (Stream<Path> w = Files.walk(from)) {
            w.forEach(p -> {
                try {
                    Path dst = to.resolve(from.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(dst);
                    else { Files.createDirectories(dst.getParent()); Files.copy(p, dst, StandardCopyOption.REPLACE_EXISTING); }
                } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    private final java.util.Map<String, Gif> gifBanners = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> gifLoading = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private Timer gifTimer;

    /** The banner to draw now: the current picture of a GIF, or the still image. */
    BufferedImage bannerFor(String path) {
        if (path == null || !path.toLowerCase().endsWith(".gif") || app.bannerMisses.contains(path)) return stillImage(path);
        Gif gif = gifBanners.get(path);
        if (gif != null) return gif.now();
        if (gifLoading.add(path)) new Thread(() -> {
            try {
                Gif loaded = Gif.read(Path.of(path), 480);
                gifBanners.put(path, loaded);
                if (loaded.animated()) SwingUtilities.invokeLater(this::moveBanners);
            } catch (Exception | OutOfMemoryError ex) { app.bannerMisses.add(path); }
            gifLoading.remove(path);
            SwingUtilities.invokeLater(app.frame::repaint);
        }, "gif-banner").start();
        return null;
    }

    void forgetBanner(String path) {
        app.bannerCache.remove(path); app.bannerMisses.remove(path);
        gifBanners.remove(path);
    }

    /** Repaints the cards while an animated banner can be seen. */
    private void moveBanners() {
        if (gifTimer != null) return;
        gifTimer = new Timer(80, e -> {
            if (app.frame.getState() == Frame.ICONIFIED) return;
            if (app.currentCard.equals("profiles") && profileCardHost != null) profileCardHost.repaint();
            if (app.currentCard.equals("home") && app.homeTab.homeRoot != null) app.homeTab.homeRoot.repaint();
        });
        gifTimer.start();
    }

    /** Loads (and caches) a profile's custom banner image, or null if none / unreadable.
     *  Misses are remembered too, so a broken path isn't re-read from disk every repaint. */
    java.awt.image.BufferedImage stillImage(String path) {
        if (path == null || path.isBlank() || app.bannerMisses.contains(path)) return null;
        java.awt.image.BufferedImage img = app.bannerCache.get(path);
        if (img != null) return img;
        try {
            File f = new File(path);
            img = f.exists() ? javax.imageio.ImageIO.read(f) : null;
        } catch (Exception e) { img = null; }
        if (img != null) app.bannerCache.put(path, img); else app.bannerMisses.add(path);
        return img;
    }

    /** A Dawn-style profile row: tile, name, "Fabric 26.3 · 4 GB", Launch/Stop + gear; green glow when running. */
    /** Folder icon on a profile card: opens THAT profile's real game folder (mods, saves, packs...). */
    JButton folderButton(Config.Profile p, int w) {
        RoundButton b = new RoundButton("", FIELD);
        b.setForeground(TEXT);
        b.setIcon(new GlyphIcon("folder", 16));
        b.setPreferredSize(new Dimension(w, 38));
        b.setToolTipText("Open this profile's folder (mods, worlds, packs)");
        b.addActionListener(e -> app.openFolderPath(LauncherGui.ROOT.resolve(p.gameDir)));
        return b;
    }

    /**
     * Opens run\profiles after making sure EVERY profile shows up in it. Profiles imported from
     * Dawn live in Dawn's folder, so they get a link (junction) here named after the profile.
     */
    void openAllProfilesFolder() {
        Path dir = LauncherGui.ROOT.resolve("profiles");
        SharedFolders.linkProfileShortcuts(app.config);
        app.openFolderPath(dir);
    }

    JComponent profileCard(Config.Profile p, int index, boolean onHome) {
        boolean active = p.name.equals(app.config.selectedProfile);
        boolean sel = index == app.selProfile;
        boolean running = app.profilesRunning.contains(p.name);
        final boolean[] hov = {false};

        JPanel cardP = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(sel ? SEL : (hov[0] ? SELHOVER : PANEL));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                // custom banner image (cover-fit, clipped to the rounded card) + dark overlay for text
                java.awt.image.BufferedImage banner = bannerFor(p.bannerPath);
                if (banner != null) {
                    java.awt.Shape oldClip = g2.getClip();
                    g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 14, 14));
                    double sc = Math.max(getWidth() / (double) banner.getWidth(),
                            getHeight() / (double) banner.getHeight());
                    int bw = (int) (banner.getWidth() * sc), bh = (int) (banner.getHeight() * sc);
                    g2.drawImage(banner, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setPaint(new GradientPaint(0, 0, new Color(0, 0, 0, 205),
                            getWidth(), 0, new Color(0, 0, 0, 90)));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.setClip(oldClip);
                }
                if (running) {                     // green glow like Dawn
                    g2.setStroke(new BasicStroke(2f));
                    g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                } else if (active) {
                    g2.setColor(ACCENT);
                    g2.fillRoundRect(0, 6, 5, getHeight() - 12, 4, 4);
                    if (sel) { g2.setStroke(new BasicStroke(1.5f)); g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14); }
                } else if (sel) {
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setBorder(new EmptyBorder(12, 16, 12, 16));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 76));
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        cardP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // colour tile with the profile's initial
        final String initial = p.name.isBlank() ? "?" : p.name.substring(0, 1).toUpperCase();
        JComponent tile = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setPaint(new GradientPaint(0, 0, colorOf(p).brighter(), 0, getHeight(), colorOf(p).darker()));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g2.setColor(Color.WHITE);
                g2.setFont(getFont().deriveFont(Font.BOLD, 22f));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(initial, (getWidth() - fm.stringWidth(initial)) / 2,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                g2.dispose();
            }
        };
        tile.setPreferredSize(new Dimension(50, 50));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(p.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        String loaderWord = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        JLabel meta = new JLabel("<html><font color='" + hex(ACCENT) + "'>" + loaderWord + "</font> "
                + p.version + "  ·  " + (p.ramMb / 1024) + " GB"
                + (running ? "  ·  <font color='#4CAF50'>running</font>" : "") + "</html>");
        meta.setForeground(MUTED);
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name);
        txt.add(Box.createVerticalStrut(4));
        txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        // right side: Launch or Stop, plus a gear (edit)
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        east.setOpaque(false);
        if (running) {
            RoundButton stop = new RoundButton("Stop", STOP_RED);
            stop.setForeground(Color.WHITE);
            stop.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            stop.setPreferredSize(new Dimension(90, 38));
            stop.addActionListener(e -> app.gameRunner.stopProfile(p));
            east.add(stop);
        } else {
            RoundButton play = new RoundButton("Launch", ACCENT);
            play.setForeground(Color.WHITE);
            play.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            play.setPreferredSize(new Dimension(100, 38));
            play.addActionListener(e -> app.gameRunner.playProfile(p));
            east.add(play);
        }
        RoundButton gear = new RoundButton("", FIELD);
        gear.setForeground(TEXT);
        gear.setIcon(new GlyphIcon("settings", 16));
        gear.setPreferredSize(new Dimension(46, 38));
        gear.setToolTipText("Profile settings");
        gear.addActionListener(e -> { if (app.profileWizard.editProfileDialog(p)) refreshProfiles(); });
        east.add(folderButton(p, 46));
        east.add(gear);
        cardP.add(east, BorderLayout.EAST);

        cardP.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { hov[0] = true; cardP.repaint(); }
            public void mouseExited(java.awt.event.MouseEvent e) { hov[0] = false; cardP.repaint(); }
            public void mouseClicked(java.awt.event.MouseEvent e) {
                // Single click opens/activates (more responsive — no double-click needed).
                app.selProfile = index;
                setActiveProfile(index);
                app.showCard("mods");   // open the clicked profile's content (mods + packs + worlds)
            }
        });
        return cardP;
    }

    /** Dawn-style grid card: big banner on top, name, badge, a wide green "Play now" + gear, last-played. */
    JComponent profileGridCard(Config.Profile p, int index) {
        boolean running = app.profilesRunning.contains(p.name);
        boolean active = p.name.equals(app.config.selectedProfile);
        final boolean[] hov = {false};
        final int R = 14, CARD_W = 246, BANNER_H = 104;

        JPanel card = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(hov[0] ? SELHOVER : PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), R, R);
                if (dropOn == p) { g2.setStroke(new BasicStroke(3f)); g2.setColor(TEXT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, R, R); }
                else if (running) { g2.setStroke(new BasicStroke(2f)); g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, R, R); }
                else if (active) { g2.setStroke(new BasicStroke(1.6f)); g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, R, R); }
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setPreferredSize(new Dimension(CARD_W, 232));
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // banner (rounded top corners, square bottom)
        JComponent banner = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight() + R, R, R));
                java.awt.image.BufferedImage img = bannerFor(p.bannerPath);
                if (img != null) {
                    double scl = Math.max(getWidth() / (double) img.getWidth(), getHeight() / (double) img.getHeight());
                    int bw = (int) (img.getWidth() * scl), bh = (int) (img.getHeight() * scl);
                    g2.drawImage(img, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setColor(new Color(0, 0, 0, 70));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                } else {
                    g2.setPaint(new GradientPaint(0, 0, colorOf(p).brighter(), getWidth(), getHeight(), colorOf(p).darker()));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    String ini = p.name.isBlank() ? "?" : p.name.substring(0, 1).toUpperCase();
                    g2.setColor(new Color(255, 255, 255, 230));
                    g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, 44));
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(ini, (getWidth() - fm.stringWidth(ini)) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                }
                if (running) {
                    g2.setColor(GREEN); g2.fillRoundRect(getWidth() - 70, 8, 62, 20, 10, 10);
                    g2.setColor(Color.WHITE); g2.setFont(font(UI_FAMILY, Font.BOLD, 11));
                    g2.drawString("RUNNING", getWidth() - 64, 22);
                }
                g2.dispose();
            }
        };
        banner.setPreferredSize(new Dimension(CARD_W, BANNER_H));
        card.add(banner, BorderLayout.NORTH);

        // body
        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(new EmptyBorder(8, 12, 10, 12));

        JLabel name = new JLabel(p.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        String loaderWord = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        JLabel badge = new JLabel("<html><font color='" + hex(ACCENT) + "'>" + loaderWord + "</font>  "
                + p.version + "</html>");
        badge.setForeground(MUTED);
        badge.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        badge.setAlignmentX(Component.LEFT_ALIGNMENT);

        body.add(name);
        body.add(Box.createVerticalStrut(3));
        body.add(badge);
        body.add(Box.createVerticalStrut(8));

        // Play now (wide) + gear
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);
        actions.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        if (running) {
            RoundButton stop = new RoundButton("Stop", STOP_RED);
            stop.setForeground(Color.WHITE); stop.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            stop.addActionListener(e -> app.gameRunner.stopProfile(p));
            actions.add(stop, BorderLayout.CENTER);
        } else {
            RoundButton play = new RoundButton("Play", GREEN);
            play.setForeground(Color.WHITE); play.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            play.setIcon(new GlyphIcon("play", 13));
            play.setIconTextGap(6);
            play.addActionListener(e -> app.gameRunner.playProfile(p));
            actions.add(play, BorderLayout.CENTER);
        }
        RoundButton gear = new RoundButton("", FIELD);
        gear.setForeground(TEXT);
        gear.setIcon(new GlyphIcon("settings", 16));
        gear.setPreferredSize(new Dimension(42, 38));
        gear.setToolTipText("Profile settings");
        gear.addActionListener(e -> { if (app.profileWizard.editProfileDialog(p)) refreshProfiles(); });
        JPanel side = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        side.setOpaque(false);
        side.add(folderButton(p, 42));
        side.add(gear);
        actions.add(side, BorderLayout.EAST);
        body.add(actions);
        body.add(Box.createVerticalStrut(6));

        JLabel when = new JLabel(lastPlayedText(p.lastPlayed) + playedText(p.playedMs));
        when.setToolTipText("Time played is counted from the day this was added");
        when.setForeground(MUTED);
        when.setFont(font(UI_FAMILY, Font.PLAIN, 11));
        when.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(when);

        card.add(body, BorderLayout.CENTER);

        java.awt.event.MouseAdapter ma = new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { hov[0] = true; card.repaint(); }
            public void mouseExited(java.awt.event.MouseEvent e) {
                if (!card.getBounds().contains(e.getPoint())) { hov[0] = false; card.repaint(); }
            }
            public void mouseClicked(java.awt.event.MouseEvent e) {
                app.selProfile = index; setActiveProfile(index); app.showCard("mods");
            }
            public void mouseDragged(java.awt.event.MouseEvent e) {
                Component under = profileCardHost.getComponentAt(SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), profileCardHost));
                Config.Profile over = under instanceof JComponent c && c.getClientProperty("profile") instanceof Config.Profile o && o != p ? o : null;
                if (over != dropOn) { dropOn = over; profileCardHost.repaint(); }
            }
            public void mouseReleased(java.awt.event.MouseEvent e) {
                Config.Profile onto = dropOn;
                dropOn = null;
                if (onto != null) moveProfile(p, onto);
            }
        };
        card.putClientProperty("profile", p);
        for (JComponent c : new JComponent[]{card, banner, name, badge}) { c.addMouseListener(ma); c.addMouseMotionListener(ma); }
        return card;
    }

    /** "2h ago" / "just now" / "never" from an epoch-millis timestamp. */
    String lastPlayedText(long t) {
        if (t <= 0) return "Never played";
        long d = System.currentTimeMillis() - t;
        long min = d / 60000, hr = min / 60, day = hr / 24;
        if (min < 1) return "Just now";
        if (min < 60) return min + "m ago";
        if (hr < 24) return hr + "h ago";
        if (day < 30) return day + "d ago";
        return (day / 30) + "mo ago";
    }

    /** "  ·  14 h played", or nothing before the first counted minute. */
    static String playedText(long ms) {
        long min = ms / 60000;
        return min < 1 ? "" : "  ·  " + (min < 60 ? min + " min" : min / 60 + " h") + " played";
    }

    /** Category tabs for the Profiles screen (All / Java / Bedrock / Vanilla / Custom). */
    JComponent buildProfileCatBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.setOpaque(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        profileCatTabs.clear();
        for (String c : new String[]{"Java", "Bedrock", "Pinned", "Custom", "Server", "Modpack"}) {
            JButton t = new RoundButton(c, PANEL);
            t.setActionCommand(c);
            t.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
            t.addActionListener(e -> { profileFilter = c; styleProfileCatBar(); refreshProfiles(); });
            profileCatTabs.add(t);
            bar.add(t);
        }
        updateProfileCounts();
        styleProfileCatBar();
        return bar;
    }

    void styleProfileCatBar() {
        for (JButton t : profileCatTabs) {
            boolean active = t.getActionCommand().equals(profileFilter);
            t.setForeground(active ? Color.WHITE : MUTED);
            if (t instanceof RoundButton rb) rb.setBase(active ? ACCENT : PANEL);
            t.repaint();
        }
    }

    /** Refresh the "(n)" counts on each Profiles category tab. */
    void updateProfileCounts() {
        for (JButton t : profileCatTabs) {
            String cat = t.getActionCommand();
            int n = 0;
            for (Config.Profile p : app.config.profiles) if (categoryOf(p, cat)) n++;
            t.setText(cat + " (" + n + ")");
        }
    }

    boolean categoryOf(Config.Profile p, String tab) {
        if ("Pinned".equals(tab)) return p.pinned;
        String cat = (p.category == null || p.category.isBlank()) ? "Java" : p.category;
        if ("Vanilla".equals(cat)) cat = "Java";   // migrate old "Vanilla" category onto Java
        return cat.equals(tab);
    }

    boolean profileMatchesFilter(Config.Profile p) {
        if (!categoryOf(p, profileFilter)) return false;
        if (profileSearch != null) {
            String q = profileSearch.getText().trim().toLowerCase();
            if (!q.isEmpty() && !p.name.toLowerCase().contains(q)) return false;
        }
        return true;
    }

    void refreshProfiles() {
        if (app.selProfile >= app.config.profiles.size()) app.selProfile = app.config.profiles.size() - 1;
        if (app.selProfile < 0) app.selProfile = 0;
        updateProfileCounts();
        // Only the screen that's open is rebuilt; the others are when you go to them.
        if (profileCardHost != null && app.currentCard.equals("profiles")) {
            profileCardHost.removeAll();
            int shown = 0;
            for (int i = 0; i < app.config.profiles.size(); i++) {
                if (!profileMatchesFilter(app.config.profiles.get(i))) continue;
                profileCardHost.add(profileGridCard(app.config.profiles.get(i), i));
                shown++;
            }
            if (shown == 0) {
                JLabel empty = new JLabel("No profiles here yet.");
                empty.setForeground(MUTED);
                empty.setFont(font(UI_FAMILY, Font.PLAIN, 14));
                profileCardHost.add(empty);
            }
            profileCardHost.revalidate();
            profileCardHost.repaint();
        }
        if (app.homeTab.homeProfileHost != null && app.currentCard.equals("home")) {
            app.homeTab.homeProfileHost.removeAll();
            for (int i = 0; i < app.config.profiles.size(); i++) {
                app.homeTab.homeProfileHost.add(profileCard(app.config.profiles.get(i), i, true));
                app.homeTab.homeProfileHost.add(Box.createVerticalStrut(8));
            }
            app.homeTab.homeProfileHost.revalidate();
            app.homeTab.homeProfileHost.repaint();
        }
        app.homeTab.updateWelcome();
        if (app.runningLabel != null) {
            int n = app.profilesRunning.size();
            app.runningLabel.setText(n == 0 ? "No running instances"
                    : n + (n == 1 ? " running instance" : " running instances"));
        }
        app.contentTab.refreshMods();
    }
}
