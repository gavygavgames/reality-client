package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Content screen: mods, resource packs and shaders for the active profile. */
final class ContentTab {
    final LauncherGui app;
    ContentTab(LauncherGui app) { this.app = app; }

    // Dawn-style content manager (mods + resource packs + shaders in one tabbed table)
    private JButton updateAllBtn;
    JPanel contentListHost;  JLabel contentHeading;
    JTextField contentSearch; String contentFilter = "";
    String contentCat = "All";                 // All | Mods | Resource Packs | Shaders | Disabled
    final List<JButton> contentCatTabs = new ArrayList<>();
    private final java.util.Set<Path> selected = new java.util.HashSet<>();
    private List<CItem> shownItems = List.of();
    private String sort = "Name";
    private JPanel selectBar;
    private JLabel selectLabel;
    int modsScanGen = 0;                        // guards against stale async mod scans
    /** Cache of downloaded+decoded catalog mod icons, keyed by url@size, so re-renders don't refetch. */
    final java.util.Map<String, ImageIcon> modIconCache = new java.util.concurrent.ConcurrentHashMap<>();

    // =============================================================== MODS tab

    /**
     * The Dawn-style content manager: mods, resource packs and shaders for the active
     * profile in one tabbed table (All / Mods / Resource Packs / Shaders / Disabled),
     * each row with a type badge, source, version, update / gear / toggle / remove.
     */
    JComponent buildModsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        contentHeading = app.heading("Content", "Mods, resource packs and shaders for this profile.");

        // --- row 1: profile picker (left) + search (right) ---
        JPanel row1 = new JPanel(new BorderLayout(10, 0));
        row1.setOpaque(false);
        row1.setBorder(new EmptyBorder(10, 0, 2, 0));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(app.muted("Profile"));
        app.contentProfileBox = app.makeProfileBox(this::refreshMods);
        left.add(app.contentProfileBox);
        row1.add(left, BorderLayout.WEST);
        contentSearch = new JTextField(16);
        contentSearch.putClientProperty("JTextField.placeholderText", "Search…");
        // Debounced: wait ~160ms after the last keystroke so fast typing doesn't rebuild the list each key.
        javax.swing.Timer searchDebounce = new javax.swing.Timer(160, ev -> refreshMods());
        searchDebounce.setRepeats(false);
        contentSearch.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void changed() { contentFilter = contentSearch.getText(); searchDebounce.restart(); }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { }
        });
        JPanel searchWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        JComboBox<String> sortBox = new JComboBox<>(new String[]{"Name", "Newest", "Type", "On first"});
        sortBox.addActionListener(e -> { sort = String.valueOf(sortBox.getSelectedItem()); refreshMods(); });
        searchWrap.setOpaque(false);
        searchWrap.add(app.muted("Sort by  ")); searchWrap.add(sortBox); searchWrap.add(Box.createHorizontalStrut(10));
        searchWrap.add(contentSearch);
        row1.add(searchWrap, BorderLayout.EAST);

        // --- row 2: action buttons (right-aligned) ---
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        row2.setOpaque(false);
        JButton realityBtn = new RoundButton("+ Reality Mods", ACCENT);
        realityBtn.setFont(font(UI_FAMILY, Font.BOLD, 13));
        updateAllBtn = app.smallButton("Updates");
        updateAllBtn.setToolTipText("Shows which mods have a newer version");
        JButton groups = app.smallButton("Groups");
        groups.setToolTipText("Turn a whole group of mods on or off, like PvP or Building");
        groups.addActionListener(e -> app.modGroups.show());
        JButton schematics = app.smallButton("Schematics");
        schematics.setToolTipText("Opens this profile's schematics folder, for Litematica");
        schematics.addActionListener(e -> app.openSub("schematics"));
        JButton more = app.smallButton("More");
        more.addActionListener(e -> {
            JPopupMenu menu = new JPopupMenu();
            menu.add("Undo last update").addActionListener(x -> undoUpdate());
            menu.add("Find duplicates").addActionListener(x -> findDoubles());
            menu.add("Open folder").addActionListener(x -> openFolderForTab());
            menu.show(more, 0, more.getHeight() + 2);
        });
        JButton add = app.smallButton("Add");
        JButton browse = app.smallButton("Browse");
        JButton optimize = app.smallButton("Optimize");
        optimize.setToolTipText("Add performance mods (Sodium, Lithium, FerriteCore, …) to this profile");
        realityBtn.addActionListener(e -> app.profileWizard.addRealityModsToCurrent());
        updateAllBtn.addActionListener(e -> updateAllMods());
        add.addActionListener(e -> addForCategory());
        browse.addActionListener(e -> app.modrinthBrowser.browse(switch (contentCat) {
            case "Resource Packs" -> ModrinthBrowser.Type.RESOURCEPACK;
            case "Shaders" -> ModrinthBrowser.Type.SHADER;
            default -> ModrinthBrowser.Type.MOD;
        }));
        optimize.addActionListener(e -> app.profileWizard.optimizeCurrentProfile());
        row2.add(realityBtn); row2.add(add); row2.add(browse); row2.add(optimize); row2.add(updateAllBtn); row2.add(groups); row2.add(schematics); row2.add(more);

        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        contentHeading.setAlignmentX(Component.LEFT_ALIGNMENT);
        row1.setAlignmentX(Component.LEFT_ALIGNMENT);
        row1.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        row2.setAlignmentX(Component.LEFT_ALIGNMENT);
        row2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        north.add(contentHeading);
        north.add(row1);
        north.add(row2);
        north.add(Box.createVerticalStrut(6));
        north.add(buildCatBar());
        north.add(buildSelectBar());
        root.add(north, BorderLayout.NORTH);

        contentListHost = new JPanel();
        contentListHost.setOpaque(false);
        contentListHost.setLayout(new BoxLayout(contentListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(contentListHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        // drag files straight onto the list — jars→mods, zips→the active category's folder
        new DropTarget(contentListHost, new DropTargetAdapter() {
            @Override @SuppressWarnings("unchecked")
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    List<File> files = (List<File>) e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    dropContent(files.toArray(new File[0]));
                } catch (Exception ex) {
                    app.info("Couldn't add dropped files: " + ex.getMessage());
                }
            }
        });

        return root;
    }

    /** The segmented category tabs (All / Mods / Resource Packs / Shaders / Disabled). */
    JComponent buildCatBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.setOpaque(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        contentCatTabs.clear();
        for (String c : new String[]{"All", "Mods", "Resource Packs", "Shaders", "Disabled"}) {
            JButton t = new RoundButton(c, PANEL);
            t.setActionCommand(c);
            t.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
            t.setForeground(c.equals(contentCat) ? Color.WHITE : MUTED);
            t.addActionListener(e -> { contentCat = c; refreshMods(); });
            contentCatTabs.add(t);
            bar.add(t);
        }
        styleCatBar();
        return bar;
    }

    /** Shown while mods or packs are ticked: does one thing to all of them. */
    private JComponent buildSelectBar() {
        selectBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        selectBar.setOpaque(false);
        selectBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        selectBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 52));
        selectLabel = new JLabel();
        selectLabel.setForeground(TEXT);
        JButton all = app.smallButton("Select all"), on = app.smallButton("Turn on"), off = app.smallButton("Turn off"),
                remove = app.smallButton("Remove"), clear = app.smallButton("Clear");
        all.addActionListener(e -> { for (CItem it : shownItems) selected.add(it.file); refreshMods(); });
        on.addActionListener(e -> setEnabled(selectedItems(), true));
        off.addActionListener(e -> setEnabled(selectedItems(), false));
        remove.addActionListener(e -> removeSelected());
        clear.addActionListener(e -> { selected.clear(); refreshMods(); });
        selectBar.add(selectLabel);
        for (JButton b : new JButton[]{all, on, off, remove, clear}) selectBar.add(b);
        updateSelectBar();
        return selectBar;
    }

    private void updateSelectBar() {
        int n = selectedItems().size();
        selectLabel.setText(n + " selected  ");
        selectBar.setVisible(n > 0);
    }

    private List<CItem> selectedItems() { return shownItems.stream().filter(it -> selected.contains(it.file)).toList(); }

    /** Turns these mods and packs on or off together. */
    void setEnabled(List<CItem> items, boolean on) {
        List<CItem> change = items.stream().filter(it -> it.enabled != on).toList();
        List<Path> mods = change.stream().filter(it -> it.kind == Kind.MOD).map(it -> it.file).toList();
        if (!mods.isEmpty() && gameOpen(app.config.selected())) { refreshMods(); return; }
        if (!on && !okWithout(mods, "Turn them off")) { refreshMods(); return; }
        List<String> failed = new ArrayList<>();
        for (CItem it : change) {
            String n = it.file.getFileName().toString();
            try { Files.move(it.file, it.file.resolveSibling(on ? n.replaceAll("\\.disabled$", "") : n + ".disabled")); }
            catch (Exception ex) { failed.add(it.name); }
        }
        selected.clear();
        refreshMods();
        if (!failed.isEmpty()) app.info("Couldn't change:\n\n• " + String.join("\n• ", failed));
    }

    private void removeSelected() {
        List<CItem> items = selectedItems();
        List<Path> mods = items.stream().filter(it -> it.kind == Kind.MOD).map(it -> it.file).toList();
        if (!mods.isEmpty() && gameOpen(app.config.selected())) return;
        if (!okWithout(mods, "Remove them")) return;
        boolean shared = items.stream().anyMatch(it -> it.kind != Kind.MOD && SharedFolders.isLink(it.file.getParent()));
        if (!app.confirm("Remove these " + items.size() + "?\nThey go to the Recycle Bin."
                + (shared ? "\n\nPacks and shaders are shared, so they disappear from all your profiles." : ""))) return;
        app.info(Doubles.moveToBin(items.stream().map(it -> it.file).toList(), "Removed "));
        selected.clear();
        refreshMods();
    }

    private static java.util.Comparator<CItem> order(String sort) {
        java.util.Comparator<CItem> name = (a, b) -> a.name.compareToIgnoreCase(b.name);
        return switch (sort) {
            case "Newest" -> java.util.Comparator.comparingLong((CItem it) -> LauncherGui.modMs(it.file)).reversed().thenComparing(name);
            case "Type" -> java.util.Comparator.comparing((CItem it) -> it.kind).thenComparing(name);
            case "On first" -> java.util.Comparator.comparing((CItem it) -> !it.enabled).thenComparing(name);
            default -> name;
        };
    }

    void styleCatBar() {
        for (JButton t : contentCatTabs) {
            boolean active = t.getActionCommand().equals(contentCat);
            t.setForeground(active ? Color.WHITE : MUTED);
            if (t instanceof RoundButton rb) rb.setBase(active ? ACCENT : PANEL);
            t.repaint();
        }
    }

    Path modsDir() {
        return LauncherGui.ROOT.resolve(app.config.selected().gameDir).resolve("mods");
    }

    // ---- content model (one mod / resource pack / shader) ----
    enum Kind { MOD, RESOURCEPACK, SHADER }
    static final class CItem {
        Path file; Kind kind; boolean enabled;
        String id = "", name = "", author = "", version = "", source = "";
        BufferedImage icon;
    }

    static String kindLabel(Kind k) {
        return switch (k) { case MOD -> "Mod"; case RESOURCEPACK -> "Resource Pack"; case SHADER -> "Shader"; };
    }
    static Color kindColor(Kind k) {
        return switch (k) {
            case MOD -> new Color(0x2E7D46);
            case RESOURCEPACK -> new Color(0x4A54C7);
            case SHADER -> new Color(0xB9771E);
        };
    }
    String kindFolder(Kind k) {
        return switch (k) { case MOD -> "mods"; case RESOURCEPACK -> "resourcepacks"; case SHADER -> "shaderpacks"; };
    }

    /** Scan the active profile's mods/resourcepacks/shaderpacks folders into one list. */
    List<CItem> scanContent() { return scanContent(app.gameDir()); }

    List<CItem> scanContent(Path base) {
        List<CItem> out = new ArrayList<>();
        scanInto(out, base.resolve("mods"), Kind.MOD);
        scanInto(out, base.resolve("resourcepacks"), Kind.RESOURCEPACK);
        scanInto(out, base.resolve("shaderpacks"), Kind.SHADER);
        out.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    void scanInto(List<CItem> out, Path dir, Kind kind) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(x -> !x.getFileName().toString().startsWith(".")).forEach(x -> {
                String n = x.getFileName().toString();
                boolean disabled = n.endsWith(".disabled");
                if (kind == Kind.MOD) {
                    if (!(n.endsWith(".jar") || n.endsWith(".jar.disabled"))) return;
                } else {
                    boolean ok = n.endsWith(".zip") || n.endsWith(".zip.disabled") || Files.isDirectory(x);
                    if (!ok) return;
                }
                CItem it = new CItem();
                it.file = x; it.kind = kind; it.enabled = !disabled;
                if (kind == Kind.MOD) {
                    it.id = Mods.modId(x);
                    it.name = Mods.modName(x);
                    it.author = Mods.modAuthor(x);
                    it.version = Mods.modVersion(x);
                    it.source = ProfileWizard.isRealityMod(it.id) ? "Reality Client" : Mods.modSource(x);
                    it.icon = Mods.iconImage(x);
                } else {
                    it.name = n.replace(".disabled", "").replaceAll("\\.zip$", "");
                    it.source = Files.isDirectory(x) ? "Folder" : "Local";
                }
                out.add(it);
            });
        } catch (Exception ignored) { }
    }

    void refreshMods() {
        if (contentListHost == null || !app.currentCard.equals("mods")) return;   // showCard refreshes it when it's opened
        Config.Profile p = app.config.selected();
        if (app.contentProfileBox != null) app.fillProfileBox(app.contentProfileBox);
        styleCatBar();
        boolean fabric = "fabric".equalsIgnoreCase(p.loader);
        contentHeading.setText("<html><b style='font-size:20px'>Content</b> &nbsp; "
                + "<font color='" + hex(MUTED) + "' style='font-size:13px'>" + p.name + " · " + p.loader
                + (fabric ? "" : " (switch loader to Fabric for mods to load)") + "</font><br>"
                + "<font color='" + hex(MUTED) + "' style='font-size:12px'>Mods are just for this profile. "
                + "Resource packs, shaders, schematics and screenshots are shared by all your profiles.</font></html>");
        // Scan the mod jars OFF the UI thread — reading dozens of jars (fabric.mod.json + icons)
        // on the EDT froze the launcher, badly so while a game was hammering the disk.
        final int gen = ++modsScanGen;
        final String cat = contentCat;
        final String filter = contentFilter == null ? "" : contentFilter.trim().toLowerCase();
        final Path base = app.gameDir();
        final String order = sort;
        contentListHost.removeAll();
        JLabel loading = app.muted("  Loading content…");
        loading.setAlignmentX(Component.LEFT_ALIGNMENT);
        loading.setBorder(new EmptyBorder(14, 4, 0, 0));
        contentListHost.add(loading);
        contentListHost.revalidate();
        contentListHost.repaint();

        new Thread(() -> {
            List<CItem> all;
            try { all = scanContent(base); } catch (Exception ex) { all = new ArrayList<>(); }
            List<CItem> shown = new ArrayList<>();
            for (CItem it : all) {
                boolean catOk = switch (cat) {
                    case "Mods" -> it.kind == Kind.MOD;
                    case "Resource Packs" -> it.kind == Kind.RESOURCEPACK;
                    case "Shaders" -> it.kind == Kind.SHADER;
                    case "Disabled" -> !it.enabled;
                    default -> true;
                };
                if (!catOk) continue;
                if (!filter.isEmpty() && !it.name.toLowerCase().contains(filter)) continue;
                shown.add(it);
            }
            shown.sort(order(order));
            final List<CItem> fshown = shown;
            SwingUtilities.invokeLater(() -> {
                if (gen != modsScanGen || contentListHost == null) return;   // a newer refresh superseded this
                contentListHost.removeAll();
                shownItems = fshown;
                selected.retainAll(fshown.stream().map(it -> it.file).toList());
                updateSelectBar();
                if (fshown.isEmpty()) {
                    JLabel empty = app.muted(filter.isEmpty()
                            ? "Nothing here yet — use “Add” or “Browse”, or drag files onto this list."
                            : "Nothing matches “" + contentFilter + "”.");
                    empty.setAlignmentX(Component.LEFT_ALIGNMENT);
                    empty.setBorder(new EmptyBorder(14, 4, 0, 0));
                    contentListHost.add(empty);
                } else {
                    for (CItem it : fshown) {
                        contentListHost.add(contentRow(it));
                        contentListHost.add(Box.createVerticalStrut(8));
                    }
                }
                contentListHost.revalidate();
                contentListHost.repaint();
            });
        }, "mods-scan").start();
    }

    /** A Dawn-style content row: icon, name + by-author · source, type badge, version, update/gear/toggle/remove. */
    JComponent contentRow(CItem it) {
        boolean disabled = !it.enabled;
        JPanel cardP = app.roundCard(false);
        cardP.setLayout(new BorderLayout(14, 0));
        cardP.setBorder(new EmptyBorder(8, 14, 8, 12));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));

        JLabel tile = it.icon != null
                ? new JLabel(new ImageIcon(it.icon.getScaledInstance(36, 36, Image.SCALE_SMOOTH)))
                : new JLabel(new ImageIcon(app.makeLetterTile(
                        it.name.isBlank() ? "?" : it.name.substring(0, 1).toUpperCase(), 36,
                        disabled ? new Color(0x55585F) : kindColor(it.kind))));
        tile.setPreferredSize(new Dimension(40, 40));
        JCheckBox pick = new JCheckBox("", selected.contains(it.file));
        pick.setOpaque(false);
        pick.setToolTipText("Tick several to change them together");
        pick.addActionListener(e -> { if (pick.isSelected()) selected.add(it.file); else selected.remove(it.file); updateSelectBar(); });
        JPanel west = new JPanel(new BorderLayout(8, 0));
        west.setOpaque(false);
        west.add(pick, BorderLayout.WEST);
        west.add(tile, BorderLayout.CENTER);
        cardP.add(west, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(it.name);
        name.setForeground(disabled ? MUTED : TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 15));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        // Subline is just the source word — "Custom" or "Modrinth" (no author clutter).
        JLabel subL = app.muted(it.source);
        subL.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        subL.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(Box.createVerticalStrut(2)); txt.add(subL);
        cardP.add(txt, BorderLayout.CENTER);

        // right cluster: [REALITY] · type badge · version · update · gear · toggle · remove
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 7, 0));
        east.setOpaque(false);
        boolean builtin = ProfileWizard.isRealityMod(it.id);
        if (builtin) east.add(app.badge("REALITY", disabled ? new Color(0x3A3F4A) : ACCENT, Color.WHITE));
        east.add(app.badge(kindLabel(it.kind), disabled ? new Color(0x3A3F4A) : kindColor(it.kind), Color.WHITE));
        if (!it.version.isBlank()) {
            JLabel ver = app.muted("v" + it.version);
            ver.setFont(font(UI_FAMILY, Font.PLAIN, 12));
            east.add(ver);
        }
        if (it.kind == Kind.MOD) {
            JButton upd = app.iconGhost(new GlyphIcon("update", 16), "Check Modrinth for an update");
            upd.addActionListener(e -> updateOne(it));
            boolean locked = app.config.selected().lockedMods.contains(it.id);
            JButton lock = app.iconGhost(new GlyphIcon(locked ? "lock" : "unlock", 16),
                    locked ? "Locked: never updated. Click to unlock" : "Click to lock this version, so it never updates");
            if (locked) lock.setForeground(ACCENT);
            lock.addActionListener(e -> toggleLock(it));
            east.add(lock);
            upd.setEnabled(!locked);
            east.add(upd);
        } else {
            east.add(Box.createRigidArea(new Dimension(63, 1)));  // keep gear/toggle/remove in a straight column
        }
        JButton gear = app.iconGhost(new GlyphIcon("settings", 16), "Open containing folder");
        gear.addActionListener(e -> {
            app.openFolderPath(it.file.getParent());
        });
        east.add(gear);
        east.add(new ToggleSwitch(it.enabled, () -> {
            if (!it.enabled || it.kind != Kind.MOD || okWithout(List.of(it.file), "Turn it off")) toggleContent(it.file); else refreshMods();
        }));
        JButton rem = new JButton(new GlyphIcon("close", 13));
        rem.setToolTipText("Remove");
        rem.setForeground(Color.WHITE);
        rem.setBackground(STOP_RED);
        rem.setFocusPainted(false);
        rem.setBorder(new EmptyBorder(6, 8, 6, 8));
        rem.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        rem.addActionListener(e -> removeContent(it));
        east.add(rem);
        cardP.add(east, BorderLayout.EAST);
        return cardP;
    }

    // ---- content actions ----

    void toggleContent(Path f) {
        try {
            String n = f.getFileName().toString();
            Path target = n.endsWith(".disabled")
                    ? f.resolveSibling(n.substring(0, n.length() - ".disabled".length()))
                    : f.resolveSibling(n + ".disabled");
            Files.move(f, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            app.info("Couldn't toggle: " + ex.getMessage());
        }
        refreshMods();
    }

    void removeContent(CItem it) {
        if (it.kind == Kind.MOD && it.enabled && !okWithout(List.of(it.file), "Remove it")) return;
        if (!app.confirm("Remove \"" + it.name + "\"?\nIt goes to the Recycle Bin."
                + (it.kind == Kind.MOD || !SharedFolders.isLink(it.file.getParent()) ? ""
                   : "\n\nIt is shared by all your profiles, so it disappears from every one of them."))) return;
        try { Trash.move(it.file); } catch (Exception ex) { app.info("Couldn't remove: " + ex.getMessage()); }
        refreshMods();
    }

    static final String UPDATE_CONFIRM = "This replaces the mod with its newest version from Modrinth. Continue?";

    /** Swapping a jar while its game runs crashes that game. */
    private boolean gameOpen(Config.Profile p) {
        if (!app.profilesRunning.contains(p.name)) return false;
        app.info("Close Minecraft (" + p.name + ") before changing its mods.");
        return true;
    }

    void updateOne(CItem it) {
        if (it.kind != Kind.MOD) return;
        Config.Profile p = app.config.selected();
        if (gameOpen(p)) return;
        if (p.lockedMods.contains(it.id)) { app.info("\"" + it.name + "\" is locked. Click its lock first to update it."); return; }
        if (ProfileWizard.isRealityMod(it.id)) { updateRealityMod(it, p); return; }
        if (JOptionPane.showConfirmDialog(app.frame, UPDATE_CONFIRM, "Update mod",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        Path dir = modsDir();
        new Thread(() -> {
            try {
                savePoint("Before updating " + it.name);
                Mods.UpdateResult r = Mods.updateMods(List.of(it.file), dir, p.version).get(it.file);
                if (r.state() == Mods.UpdateState.UPDATED) Mods.ensureDependencies(dir, p.version);
                SwingUtilities.invokeLater(() -> {
                    switch (r.state()) {
                        case UPDATED -> { System.out.println("updated " + it.name + " → " + r.detail()); refreshMods(); }
                        case UP_TO_DATE -> app.info("\"" + it.name + "\" is already up to date.");
                        case NOT_ON_MODRINTH -> app.info("\"" + it.name + "\" didn't come from Modrinth, or has no "
                                + p.version + " version there, so it was left alone.");
                        case HELD_BACK -> app.info("\"" + it.name + "\" was not updated: " + r.detail() + ".");
                        case FAILED -> app.info("Couldn't update " + it.name + ": " + r.detail());
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> app.info("Couldn't update " + it.name + ": " + ex.getMessage()));
            }
        }, "update-one").start();
    }

    private void updateRealityMod(CItem it, Config.Profile p) {
        Path newer = RealityModUpdates.newerCopy(it.file, p.version);
        if (newer == null) { app.info("\"" + it.name + "\" is already up to date."); return; }
        if (!app.confirm("Update " + it.name + " from " + it.version + " to " + Mods.modVersion(newer) + "?")) return;
        new Thread(() -> {
            savePoint("Before updating " + it.name);
            boolean ok = RealityModUpdates.install(List.of(it.file), p.version).isEmpty();
            SwingUtilities.invokeLater(() -> {
                refreshMods();
                if (!ok) app.info("Couldn't update " + it.name + ". Close Minecraft and try again.");
            });
        }, "update-reality").start();
    }

    /** Remembers the active profile's mods and settings before a big change. */
    void savePoint(String label) {
        try { ProfileSnapshots.take(app.gameDir(), label); }
        catch (Exception ex) { System.out.println("  (couldn't make a save point: " + ex.getMessage() + ")"); }
    }

    void undoUpdate() {
        Config.Profile p = app.config.selected();
        Path dir = modsDir();
        int n = Mods.undoableUpdates(dir);
        if (n == 0) { app.info("There is no mod update to undo in " + p.name + "."); return; }
        if (gameOpen(p) || !app.confirm("Undo the last mod update in " + p.name + "?\n" + n + " mod" + (n == 1 ? " goes" : "s go")
                + " back to the version from before.")) return;
        new Thread(() -> {
            String done;
            try { int back = Mods.undoLastUpdate(dir); done = "Put back the old version of " + back + " mod" + (back == 1 ? "" : "s") + "."; }
            catch (Exception ex) { done = "Couldn't undo everything: " + ex.getMessage() + "."; }
            String msg = done;
            SwingUtilities.invokeLater(() -> { refreshMods(); app.info(msg); });
        }, "undo-update").start();
    }

    void updateAllMods() {
        Config.Profile p = app.config.selected();
        if (gameOpen(p)) return;
        Path base = app.gameDir(), dir = modsDir();
        updateAllBtn.setEnabled(false);
        updateAllBtn.setText("Checking…");
        new Thread(() -> {
            List<CItem> mods = new ArrayList<>();
            scanInto(mods, dir, Kind.MOD);
            java.util.Map<Path, String> found = new java.util.HashMap<>();
            String problem = null;
            try { for (Mods.Available a : Mods.findUpdates(mods.stream().map(it -> it.file).toList(), p.version)) found.put(a.jar(), a.newVersion()); }
            catch (Exception ex) { problem = GameRunner.reason(ex); }
            java.util.Set<Path> reality = new java.util.HashSet<>();
            for (CItem it : mods) {
                Path newer = RealityModUpdates.newerCopy(it.file, p.version);
                if (newer != null) { reality.add(it.file); found.put(it.file, Mods.modVersion(newer)); }
            }
            String failed = problem;
            SwingUtilities.invokeLater(() -> {
                updateAllBtn.setEnabled(true);
                updateAllBtn.setText("Updates");
                if (failed != null) { app.info("Couldn't check for updates.\n\n" + failed); return; }
                mods.removeIf(it -> !found.containsKey(it.file));
                List<CItem> chosen = pickUpdates(p, mods, found);
                if (chosen.isEmpty() || gameOpen(p)) return;
                new Thread(() -> {
                    try { ProfileSnapshots.take(base, "Before updating mods"); }
                    catch (Exception ex) { System.out.println("  (couldn't make a save point: " + ex.getMessage() + ")"); }
                    List<Path> failedReality = RealityModUpdates.install(chosen.stream().map(it -> it.file).filter(reality::contains).toList(), p.version);
                    long doneReality = chosen.stream().filter(it -> reality.contains(it.file)).count() - failedReality.size();
                    List<CItem> modrinth = chosen.stream().filter(it -> !reality.contains(it.file)).toList();
                    String summary = (doneReality > 0 ? "Updated " + doneReality + " Reality Mod" + (doneReality == 1 ? "" : "s") + ".\n" : "")
                            + (failedReality.isEmpty() ? "" : "Couldn't update " + failedReality.size() + " Reality Mods. Close Minecraft and try again.\n")
                            + (modrinth.isEmpty() ? "" : updateAll(modrinth, dir, p.version));
                    SwingUtilities.invokeLater(() -> { app.info(summary); refreshMods(); });
                }, "update-all").start();
            });
        }, "check-updates").start();
    }

    /** Shows the mods with a newer version and lets the player tick which ones to update. */
    private List<CItem> pickUpdates(Config.Profile p, List<CItem> mods, java.util.Map<Path, String> newVersions) {
        if (mods.isEmpty()) { app.info("All your mods are up to date."); return List.of(); }
        mods.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        List<JCheckBox> boxes = new ArrayList<>();
        for (CItem it : mods) {
            boolean locked = p.lockedMods.contains(it.id);
            JCheckBox b = new JCheckBox(it.name + "   " + it.version + "  →  " + newVersions.get(it.file) + (locked ? "   (locked)" : ""), !locked);
            b.setEnabled(!locked);
            boxes.add(b);
            list.add(b);
        }
        JScrollPane sc = new JScrollPane(list);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setPreferredSize(new Dimension(560, Math.min(380, 24 + 28 * mods.size())));
        JCheckBox all = new JCheckBox("Select all", true);
        all.addActionListener(e -> { for (JCheckBox b : boxes) if (b.isEnabled()) b.setSelected(all.isSelected()); });
        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(new JLabel("<html>" + mods.size() + " mod" + (mods.size() == 1 ? " has" : "s have")
                + " a newer version. Tick the ones to update.<br>Mods that aren't on Modrinth or made by Reality never show up here.</html>"), BorderLayout.NORTH);
        form.add(sc, BorderLayout.CENTER);
        form.add(all, BorderLayout.SOUTH);
        Object[] options = {"Update", "Cancel"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        app.showTop(pane, "Mod updates");
        List<CItem> chosen = new ArrayList<>();
        if (options[0].equals(pane.getValue()))
            for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isSelected()) chosen.add(mods.get(i));
        return chosen;
    }

    void toggleLock(CItem it) {
        java.util.Set<String> locked = app.config.selected().lockedMods;
        if (!locked.remove(it.id)) locked.add(it.id);
        app.config.save();
        refreshMods();
    }

    /** Looks for duplicate mods, packs and schematics and offers to clean them up. */
    void findDoubles() {
        Config.Profile p = app.config.selected();
        Path dir = modsDir(), base = app.gameDir();
        new Thread(() -> {
            List<Doubles.Group> found = new ArrayList<>(Doubles.mods(dir));
            for (String f : List.of("resourcepacks", "shaderpacks", "schematics")) found.addAll(Doubles.sameContents(base.resolve(f)));
            SwingUtilities.invokeLater(() -> {
                if (found.isEmpty()) { app.info("No duplicates found in " + p.name + "."); return; }
                List<Path> remove = Doubles.ask(app, found);
                if (remove == null || remove.isEmpty() || gameOpen(p)) return;
                String done = Doubles.remove(remove);
                refreshMods();
                app.info(done);
            });
        }, "find-doubles").start();
    }

    /** Warns when other mods need these. True to go on. */
    private boolean okWithout(List<Path> mods, String action) {
        List<Path> on = mods.stream().filter(m -> m.getFileName().toString().endsWith(".jar")).toList();
        List<String> needers = on.isEmpty() ? List.of() : Mods.neededBy(on, on.get(0).getParent());
        if (needers.isEmpty()) return true;
        return app.confirm("These mods need " + (on.size() == 1 ? "\"" + Mods.modName(on.get(0)) + "\"" : "the ones you picked") + " to work:\n\n• "
                + String.join("\n• ", needers) + "\n\nMinecraft may not start then. " + action + " anyway?");
    }

    /** Updates every mod in the list and returns the message to show. */
    static String updateAll(List<CItem> mods, Path dir, String mcVersion) {
        java.util.Map<Path, Mods.UpdateResult> results;
        try { results = Mods.updateMods(mods.stream().map(it -> it.file).toList(), dir, mcVersion); }
        catch (Exception ex) { return "No mods were updated: " + ex.getMessage() + "."; }
        int updated = 0, own = 0;
        List<String> held = new ArrayList<>(), failed = new ArrayList<>();
        for (CItem it : mods) {
            Mods.UpdateResult r = results.get(it.file);
            if (r == null) continue;
            switch (r.state()) {
                case UPDATED -> { updated++; System.out.println("updated " + it.name + " → " + r.detail()); }
                case NOT_ON_MODRINTH -> own++;
                case HELD_BACK -> held.add(it.name + ": " + r.detail());
                case FAILED -> failed.add(it.name + ": " + r.detail());
                case UP_TO_DATE -> { }
            }
        }
        if (updated > 0) Mods.ensureDependencies(dir, mcVersion);
        StringBuilder sb = new StringBuilder(updated == 0 ? "No mods were updated."
                : "Updated " + updated + " mod" + (updated == 1 ? "" : "s") + ".");
        if (own > 0) sb.append("\nLeft alone (your own, or not on Modrinth for ").append(mcVersion).append("): ").append(own);
        if (!held.isEmpty()) sb.append("\n\nKept on the old version:\n• ").append(String.join("\n• ", held));
        if (!failed.isEmpty()) sb.append("\n\nCouldn't update:\n• ").append(String.join("\n• ", failed));
        return sb.toString();
    }

    /** "Add" button: file chooser scoped to the active category (jars for mods, zips for packs). */
    void addForCategory() {
        Kind k = switch (contentCat) {
            case "Resource Packs" -> Kind.RESOURCEPACK;
            case "Shaders" -> Kind.SHADER;
            default -> Kind.MOD;
        };
        File[] sel = (k == Kind.MOD)
                ? app.pickFilesNative("Add mod jars", true, "jar")
                : app.pickFilesNative("Add pack archives", true, "zip");
        if (sel.length == 0) return;
        if (k == Kind.MOD) copyJars(sel);
        else { app.copyPacks(sel, kindFolder(k)); refreshMods(); }
    }

    /** Dropped files: .jar → mods, .zip → the active category's folder (resourcepacks/shaderpacks). */
    void dropContent(File[] files) {
        List<File> jars = new ArrayList<>(), zips = new ArrayList<>();
        for (File f : files) {
            String n = f.getName().toLowerCase();
            if (n.endsWith(".jar")) jars.add(f);
            else if (n.endsWith(".zip")) zips.add(f);
        }
        if (!jars.isEmpty()) copyJars(jars.toArray(new File[0]));
        if (!zips.isEmpty()) {
            Kind k = switch (contentCat) { case "Shaders" -> Kind.SHADER; default -> Kind.RESOURCEPACK; };
            app.copyPacks(zips.toArray(new File[0]), kindFolder(k));
        }
        refreshMods();
    }

    void addMod() {
        File[] sel = app.pickFilesNative("Add mod jars", true, "jar");
        if (sel.length == 0) return;
        copyJars(sel);
    }

    void copyJars(File[] files) {
        try {
            Path dir = modsDir();
            Files.createDirectories(dir);
            int n = 0;
            for (File f : files) {
                if (!f.getName().toLowerCase().endsWith(".jar")) continue;
                Files.copy(f.toPath(), dir.resolve(f.getName()), StandardCopyOption.REPLACE_EXISTING);
                System.out.println("added mod: " + f.getName());
                n++;
            }
            if (n == 0) app.info("Those weren't .jar files — drop Fabric mod jars.");
        } catch (Exception ex) {
            app.info("Couldn't add mod: " + ex.getMessage());
        }
        refreshMods();
    }

    void toggleModFile(Path f) {
        if (f == null) return;
        try {
            String n = f.getFileName().toString();
            Path target = n.endsWith(".disabled")
                    ? f.resolveSibling(n.replace(".jar.disabled", ".jar"))
                    : f.resolveSibling(n + ".disabled");
            Files.move(f, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            app.info("Couldn't toggle mod: " + ex.getMessage());
        }
        refreshMods();
    }

    void removeModFile(Path f) {
        if (f == null) return;
        if (!app.confirm("Remove " + Mods.displayName(f) + "?")) return;
        try { Files.deleteIfExists(f); } catch (Exception ex) { app.info("Couldn't remove: " + ex.getMessage()); }
        refreshMods();
    }

    /**
     * "Open folder": opens File Explorer straight at the folder for the tab you're on
     * (Mods tab -> mods, Resource Packs -> resourcepacks, Shaders -> shaderpacks,
     * All / Disabled -> the whole profile folder).
     */
    void openFolderForTab() {
        switch (contentCat) {
            case "Mods" -> app.openSub("mods");
            case "Resource Packs" -> app.openSub("resourcepacks");
            case "Shaders" -> app.openSub("shaderpacks");
            default -> openModsFolder();
        }
    }

    /** Opens the active profile's whole folder (worlds, mods, config, resourcepacks). */
    void openModsFolder() {
        try {
            Path dir = LauncherGui.ROOT.resolve(app.config.selected().gameDir);
            app.openFolderPath(dir);
        } catch (Exception ex) {
            app.info("Couldn't open folder: " + ex.getMessage());
        }
    }
}
