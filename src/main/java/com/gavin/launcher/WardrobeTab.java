package com.gavin.launcher;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;

import static com.gavin.launcher.Theme.*;

/** The Wardrobe screen: skins and capes. */
final class WardrobeTab {
    final LauncherGui app;
    WardrobeTab(LauncherGui app) { this.app = app; }

    // ============================================================ WARDROBE tab

    private PlayerPreview preview;
    private JPanel skinShelf, capeShelf;
    private final java.util.Map<Path, Gif> shown = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile BufferedImage wornSkin, wornCape;
    private volatile Gif movingSkin, movingCape;

    static Path shelf(String kind) { return LauncherGui.ROOT.resolve("wardrobe").resolve(kind); }

    /** The whole screen: the 3D preview next to everything you can change. */
    JComponent buildWardrobeTab() {
        JPanel all = new JPanel(new BorderLayout(16, 0));
        all.setOpaque(false);
        JPanel west = new JPanel(new BorderLayout());
        west.setOpaque(false);
        preview = new PlayerPreview();
        preview.wear(() -> movingSkin != null ? movingSkin.now() : wornSkin != null ? wornSkin : app.accountsUi.activeSkin(),
                () -> movingCape != null ? movingCape.now() : wornCape);
        west.add(preview, BorderLayout.NORTH);
        all.add(west, BorderLayout.WEST);
        all.add(buildChoices(), BorderLayout.CENTER);
        keepWorn();
        refreshShelves();
        return all;
    }

    /** What is worn now, or null. A cape that is switched off isn't worn. */
    private Path worn(String kind) {
        Config.Profile p = app.config.selected();
        for (Path f : kind.equals("skins") ? new Path[]{skinGifFile(p), skinFile(p)} : new Path[]{capeGifFile(p), capeFile(p)})
            if (Files.exists(f)) return f;
        return null;
    }

    /** Puts a skin or cape from before the shelves existed on its shelf, so switching can't lose it. */
    private void keepWorn() {
        for (String kind : new String[]{"skins", "capes"}) {
            Path f = worn(kind);
            try { if (f != null && onShelf(kind, f) == null) toShelf(kind, f, "My " + kind.substring(0, 4)); }
            catch (Exception ex) { System.out.println("  (couldn't keep your " + kind + ": " + ex.getMessage() + ")"); }
        }
    }

    private static java.util.List<Path> shelfFiles(String kind) {
        try (var s = Files.list(shelf(kind))) {
            return s.filter(f -> f.getFileName().toString().toLowerCase().matches(".*\\.(png|gif)")).sorted().toList();
        } catch (java.io.IOException none) { return java.util.List.of(); }
    }

    /** The shelf copy with the same contents as this file, or null. */
    private static Path onShelf(String kind, Path file) throws java.io.IOException {
        for (Path f : shelfFiles(kind)) if (Files.mismatch(f, file) == -1) return f;
        return null;
    }

    /** Reality Tag doesn't send anything bigger to other players. */
    static final long MAX_BYTES = 1 << 20;

    private Path toShelf(String kind, Path file, String name) throws java.io.IOException {
        if (Files.size(file) > MAX_BYTES) throw new java.io.IOException("it is " + LauncherGui.humanSize(Files.size(file))
                + ", and the most is 1 MB, so it can't slow the game down for others");
        Path same = onShelf(kind, file);
        if (same != null) return same;
        Files.createDirectories(shelf(kind));
        String base = Config.safeFolder(name), end = Gif.is(file) ? ".gif" : ".png";
        Path to = shelf(kind).resolve(base + end);
        for (int i = 2; Files.exists(to); i++) to = shelf(kind).resolve(base + " " + i + end);
        Files.copy(file, to);
        return to;
    }

    /** Puts this skin or cape on in every profile. */
    void wear(String kind, Path file) {
        boolean skin = kind.equals("skins"), gif = Gif.is(file);
        try {
            for (Config.Profile p : app.config.profiles) {
                Path png = skin ? skinFile(p) : capeFile(p), moving = skin ? skinGifFile(p) : capeGifFile(p);
                Files.createDirectories(png.getParent());
                Files.copy(file, gif ? moving : png, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(gif ? png : moving);       // the mod shows the .gif if both are there
                if (!skin) { Files.deleteIfExists(capeOff(png)); Files.deleteIfExists(capeOff(moving)); }
            }
            if (!skin && !app.config.capeEnabled) { app.config.capeEnabled = true; app.config.save(); }
        } catch (Exception ex) { app.info("Couldn't put it on: " + ex.getMessage()); }
        refreshShelves();
    }

    /** Fills both shelves and dresses the preview, reading the pictures in the background. */
    void refreshShelves() {
        if (skinShelf == null) return;
        if (capeToggle != null) capeToggle.setSelected(app.config.capeEnabled);
        new Thread(() -> {
            Path s = worn("skins"), c = worn("capes");
            movingSkin = moving(s); movingCape = moving(c);
            wornSkin = still(s); wornCape = still(c);
            for (String kind : new String[]{"skins", "capes"}) {
                java.util.List<JComponent> tiles = new java.util.ArrayList<>();
                Path on = null;
                try { Path w = kind.equals("skins") ? s : c; on = w == null ? null : onShelf(kind, w); } catch (java.io.IOException ignored) { }
                for (Path f : shelfFiles(kind)) tiles.add(tile(kind, f, f.equals(on)));
                SwingUtilities.invokeLater(() -> {
                    JPanel shelf = kind.equals("skins") ? skinShelf : capeShelf;
                    shelf.removeAll();
                    if (tiles.isEmpty()) shelf.add(app.muted("Nothing saved yet. Add one and it stays here."));
                    for (JComponent t : tiles) shelf.add(t);
                    shelf.revalidate();
                    shelf.repaint();
                    if (preview != null) preview.repaint();
                });
            }
        }, "wardrobe").start();
    }

    private static Gif moving(Path f) {
        try { Gif g = f != null && Gif.is(f) ? Gif.read(f, 512) : null; return g != null && g.animated() ? g : null; }
        catch (Exception | OutOfMemoryError ex) { return null; }
    }

    private static BufferedImage still(Path f) {
        try { BufferedImage i = f == null ? null : ImageIO.read(f.toFile()); return i == null ? null : Gif.scaled(i, i.getWidth(), i.getHeight()); }
        catch (Exception ex) { return null; }
    }

    private JComponent tile(String kind, Path f, boolean on) {
        BufferedImage img = still(f);
        boolean skin = kind.equals("skins");
        BufferedImage look = new BufferedImage(48, 60, BufferedImage.TYPE_INT_ARGB);
        if (img != null && img.getWidth() >= 64 && img.getHeight() >= 32) {
            int k = img.getWidth() / 64;
            Graphics2D g = look.createGraphics();
            if (skin) {
                g.drawImage(img.getSubimage(8 * k, 8 * k, 8 * k, 8 * k), 2, 8, 44, 44, null);
                g.drawImage(img.getSubimage(40 * k, 8 * k, 8 * k, 8 * k), 2, 8, 44, 44, null);
            } else g.drawImage(img.getSubimage(k, k, 10 * k, 16 * k), 6, 2, 36, 56, null);
            g.dispose();
        }
        String name = f.getFileName().toString().replaceAll("\\.(png|gif)$", "");
        JLabel l = new JLabel(name.length() > 11 ? name.substring(0, 10) + "…" : name, new ImageIcon(look), SwingConstants.CENTER);
        l.setHorizontalTextPosition(SwingConstants.CENTER);
        l.setVerticalTextPosition(SwingConstants.BOTTOM);
        l.setForeground(on ? TEXT : MUTED);
        l.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        l.setPreferredSize(new Dimension(88, 92));
        l.setOpaque(true);
        l.setBackground(PANEL);
        l.setBorder(BorderFactory.createLineBorder(on ? ACCENT : PANEL, 2));
        l.setToolTipText(name + (on ? " (on now)" : ": click to put it on") + ". Right-click for more");
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                if (!l.contains(e.getPoint())) return;
                if (SwingUtilities.isLeftMouseButton(e)) { if (!on) wear(kind, f); return; }
                JPopupMenu menu = new JPopupMenu();
                if (!on) menu.add("Put on").addActionListener(x -> wear(kind, f));
                if (skin && !Gif.is(f)) menu.add("Use as my real Minecraft skin…").addActionListener(x -> changeRealSkin(f));
                menu.add("Delete").addActionListener(x -> {
                    if (!app.confirm("Delete \"" + name + "\" from your saved " + kind + "?\nIt goes to the Recycle Bin."
                            + (on ? " You keep wearing it until you pick another one." : ""))) return;
                    try { Trash.move(f); } catch (Exception ex) { app.info("Couldn't delete it: " + ex.getMessage()); }
                    refreshShelves();
                });
                menu.show(l, e.getX(), e.getY());
            }
        });
        return l;
    }

    /** Changes the skin everyone sees. Always asks first. */
    void changeRealSkin(Path png) {
        Config.Account acct = app.config.activeAcct();
        if (acct == null) { app.info("Sign in first."); return; }
        BufferedImage img = still(png);
        if (img == null || img.getWidth() != 64 || (img.getHeight() != 64 && img.getHeight() != 32)) {
            app.info("Minecraft only takes skins of 64×64 or 64×32 pixels."); return;
        }
        boolean slim = img.getHeight() == 64 && (img.getRGB(54, 20) >>> 24) == 0;
        if (!app.confirm("Change the real Minecraft skin of " + acct.name + "?\n\nEveryone on every server will see it."
                + (slim ? "\nIt will use the slim arms." : ""))) return;
        new Thread(() -> {
            String msg;
            try {
                Auth.Session s = Auth.session(app.clientId(), acct, m -> System.out.println("  " + m));
                app.config.save();
                Auth.setSkin(s.accessToken, png, slim);
                app.accountsUi.forgetSkin(s.uuid);
                msg = "Your skin is changed. Rejoin a server to see it there.";
            } catch (Exception ex) { msg = "Your skin wasn't changed: " + GameRunner.reason(ex); }
            String done = msg;
            SwingUtilities.invokeLater(() -> { refreshAvatar(); app.info(done); });
        }, "change-skin").start();
    }

    /** Makes a cape out of a video, after getting the converter the first time. */
    private void capeFromVideo(JLabel status) {
        File video = app.pickFileNative("Pick a video", "mp4", "mov", "webm", "mkv", "avi");
        if (video == null) return;
        if (!VideoCape.hasConverter() && !app.confirm("The first time, this downloads FFmpeg, a free video converter (about 180 MB).\nContinue?")) return;
        status.setText("Working…");
        new Thread(() -> {
            Path gif = null;
            String msg = null;
            try {
                if (!VideoCape.hasConverter()) VideoCape.downloadConverter(t -> SwingUtilities.invokeLater(() -> status.setText(t)));
                SwingUtilities.invokeLater(() -> status.setText("Making the cape…"));
                gif = Files.createTempFile("cape", ".gif");
                VideoCape.convert(video.toPath(), gif);
                Path saved = toShelf("capes", gif, video.getName().replaceAll("\\.[^.]+$", ""));
                SwingUtilities.invokeLater(() -> wear("capes", saved));
            } catch (Exception ex) { msg = "The cape wasn't made: " + GameRunner.reason(ex); }
            finally { if (gif != null) try { Files.deleteIfExists(gif); } catch (java.io.IOException ignored) { } }
            String problem = msg;
            SwingUtilities.invokeLater(() -> { status.setText(""); if (problem != null) app.info(problem); });
        }, "video-cape").start();
    }

    private JCheckBox capeToggle;

    private JPanel newShelf() {
        JPanel p = new JPanel(new WrapLayout(FlowLayout.LEFT, 8, 8));
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private JComponent buildChoices() {
        JPanel root = new VList();
        root.setOpaque(false);
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.add(app.heading("Wardrobe", "Click a saved skin or cape to put it on."));
        root.add(Box.createVerticalStrut(14));

        // ---- Skin ----
        root.add(app.heading("Launcher avatar", "The little head you see in the launcher."));
        JPanel skinRow = app.row();
        skinRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        app.settingsTab.settingsSkinPreview = new JLabel();
        app.settingsTab.settingsSkinPreview.setPreferredSize(new Dimension(56, 56));
        JButton pick = app.smallButton("Choose PNG…");
        JButton clear = app.smallButton("Clear");
        pick.addActionListener(e -> chooseSkin());
        clear.addActionListener(e -> { app.config.skinPath = ""; app.config.save(); refreshAvatar(); });
        skinRow.add(app.settingsTab.settingsSkinPreview); skinRow.add(pick); skinRow.add(clear);
        root.add(skinRow);

        // ---- Reality skin (in-game custom skin, PNG or animated GIF) ----
        root.add(Box.createVerticalStrut(18));
        root.add(app.heading("Reality skin", "A custom in-game skin only Reality Client players can see."));
        JPanel rsRow = app.row();
        rsRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        JButton rsSet = app.smallButton("Add skin…");
        rsSet.addActionListener(e -> setRealitySkin());
        JButton rsClear = app.smallButton("Take off");
        rsClear.addActionListener(e -> { clearRealitySkin(); refreshShelves(); });
        JButton real = app.smallButton("Change my real skin…");
        real.addActionListener(e -> {
            File f = app.pickFileNative("Pick a skin (64×64 PNG)", "png");
            if (f != null) changeRealSkin(f.toPath());
        });
        rsRow.add(rsSet); rsRow.add(rsClear); rsRow.add(real);
        skinShelf = newShelf();
        root.add(skinShelf);
        root.add(rsRow);
        root.add(app.muted("A 64×64 PNG or an animated GIF. Rejoin the server to show it."));

        // ---- Cape ----
        root.add(Box.createVerticalStrut(18));
        root.add(app.heading("Cape", "A custom cape only Reality Client players can see."));
        JPanel capeRow = app.row();
        capeRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        JLabel capeStatus = app.muted("");
        JButton capeSet = app.smallButton("Add cape…");
        capeSet.addActionListener(e -> setCapeImage());
        JButton capeVideo = app.smallButton("From video…");
        capeVideo.setToolTipText("The first " + VideoCape.SECONDS + " seconds of a video become an animated cape");
        capeVideo.addActionListener(e -> capeFromVideo(capeStatus));
        JButton capeClear = app.smallButton("Take off");
        capeClear.addActionListener(e -> { clearCapeImage(); refreshShelves(); });
        capeRow.add(capeSet); capeRow.add(capeVideo); capeRow.add(capeClear); capeRow.add(capeStatus);
        capeShelf = newShelf();
        root.add(capeShelf);
        root.add(capeRow);
        root.add(app.muted("A 64×32 PNG or an animated GIF. Rejoin the server to show it."));

        // Toggle: use the custom Reality cape, or fall back to your official Minecraft cape.
        capeToggle = new JCheckBox("Use my custom Reality cape (PNG/GIF)", app.config.capeEnabled);
        capeToggle.setOpaque(false);
        capeToggle.setForeground(TEXT);
        capeToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        capeToggle.addActionListener(e -> {
            app.config.capeEnabled = capeToggle.isSelected();
            app.config.save();
            applyCapeEnabled(app.config.capeEnabled);
            refreshShelves();
        });
        root.add(capeToggle);
        root.add(app.muted("Off = your official Minecraft cape shows instead. On = your custom PNG/GIF cape. Rejoin to apply."));

        // ---- Official Minecraft capes: list what the account owns, equip one account-wide ----
        root.add(Box.createVerticalStrut(18));
        root.add(app.heading("Official capes", "Pick which Minecraft cape is active on your account (everyone sees this)."));
        JComboBox<String> officialCapeBox = new JComboBox<>();
        java.util.ArrayList<String> officialCapeIds = new java.util.ArrayList<>();
        JLabel officialCapeStatus = app.muted("");
        JPanel officialCapeRow = app.row();
        JButton loadCapes = app.smallButton("Show my official capes…");
        JButton wearCape = app.smallButton("Make active");
        officialCapeRow.add(officialCapeBox); officialCapeRow.add(loadCapes); officialCapeRow.add(wearCape); officialCapeRow.add(officialCapeStatus);
        root.add(officialCapeRow);

        loadCapes.addActionListener(e -> new Thread(() -> {
            try {
                Config.Account acct = app.config.findAccount(app.config.activeAccount);
                if (acct == null) {
                    SwingUtilities.invokeLater(() -> officialCapeStatus.setText("Sign in first."));
                    return;
                }
                Auth.Session s = Auth.session(app.clientId(), acct, m -> System.out.println("  " + m));
                com.google.gson.JsonArray capes = Auth.listCapes(s.accessToken);
                SwingUtilities.invokeLater(() -> {
                    officialCapeIds.clear();
                    ((DefaultComboBoxModel<String>) officialCapeBox.getModel()).removeAllElements();
                    for (var el : capes) {
                        com.google.gson.JsonObject c = el.getAsJsonObject();
                        String alias = c.has("alias") && !c.get("alias").isJsonNull()
                                ? c.get("alias").getAsString() : c.get("id").getAsString();
                        boolean active = c.has("state") && "ACTIVE".equalsIgnoreCase(c.get("state").getAsString());
                        ((DefaultComboBoxModel<String>) officialCapeBox.getModel()).addElement(active ? alias + "   (worn)" : alias);
                        officialCapeIds.add(c.get("id").getAsString());
                    }
                    officialCapeStatus.setText(capes.size() + " owned");
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> officialCapeStatus.setText("Failed: " + ex.getMessage()));
            }
        }, "official-capes").start());

        wearCape.addActionListener(e -> {
            int sel = officialCapeBox.getSelectedIndex();
            if (sel < 0 || sel >= officialCapeIds.size()) {
                officialCapeStatus.setText("Load your capes first.");
                return;
            }
            String capeId = officialCapeIds.get(sel);
            officialCapeStatus.setText("Equipping…");
            new Thread(() -> {
                try {
                    Config.Account acct = app.config.findAccount(app.config.activeAccount);
                    if (acct == null) {
                        SwingUtilities.invokeLater(() -> officialCapeStatus.setText("Sign in first."));
                        return;
                    }
                    Auth.Session s = Auth.session(app.clientId(), acct, m -> System.out.println("  " + m));
                    Auth.setActiveCape(s.accessToken, capeId);
                    SwingUtilities.invokeLater(() -> {
                        officialCapeStatus.setText("Equipped — rejoin to see it in game.");
                        loadCapes.doClick();
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> officialCapeStatus.setText("Failed: " + ex.getMessage()));
                }
            }, "official-capes-wear").start();
        });

        refreshAvatar();   // fill the skin preview

        JScrollPane sp = new JScrollPane(root);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    void chooseSkin() {
        File f = app.pickFileNative("Pick a skin (PNG)", "png");
        if (f == null) return;
        app.config.skinPath = f.getAbsolutePath();
        app.config.save();
        refreshAvatar();
    }

    void refreshAvatar() {
        app.accountsUi.loadAccountHeads();   // account's MC head (or custom skin) on hero/pill/sidebar
        if (app.settingsTab.settingsSkinPreview != null) {
            app.settingsTab.settingsSkinPreview.setIcon(makeAvatar(app.config.skinPath, 48));
            if (app.settingsTab.settingsSkinPreview.getIcon() == null) app.settingsTab.settingsSkinPreview.setText("—");
            else app.settingsTab.settingsSkinPreview.setText("");
            app.settingsTab.settingsSkinPreview.setForeground(MUTED);
        }
    }

    /** Loads a skin PNG; if it's a 64x* Minecraft skin, crops the face, else scales the whole image. */
    ImageIcon makeAvatar(String path, int size) {
        if (path == null || path.isBlank()) return null;
        try {
            BufferedImage img = ImageIO.read(new File(path));
            if (img == null) return null;
            BufferedImage src = img;
            if (img.getWidth() >= 64 && img.getHeight() >= 32) {
                int u = img.getWidth() / 64;          // skin scale unit
                src = img.getSubimage(8 * u, 8 * u, 8 * u, 8 * u); // the face
            }
            Image scaled = src.getScaledInstance(size, size, Image.SCALE_FAST);
            return new ImageIcon(scaled);
        } catch (Exception e) {
            return null;
        }
    }

    /** Where a profile's Reality skin PNG lives (read by the Reality Tag mod). */
    Path skinFile(Config.Profile p) {
        return LauncherGui.ROOT.resolve(p.gameDir).resolve("config").resolve("reality-skin.png");
    }

    /** Where a profile's animated (GIF) Reality skin lives. The mod prefers the .gif if present. */
    Path skinGifFile(Config.Profile p) {
        return LauncherGui.ROOT.resolve(p.gameDir).resolve("config").resolve("reality-skin.gif");
    }

    /** Pick a PNG or animated GIF skin and install it in every profile's config folder. */
    void setRealitySkin() {
        File src = app.pickFileNative("Pick a skin (64×64 PNG/WebP, or an animated GIF)", "png", "gif", "webp");
        if (src == null) return;
        boolean gif = src.getName().toLowerCase().endsWith(".gif");
        try {
            java.awt.image.BufferedImage img = ImageIO.read(src);   // first frame for a GIF
            if (img == null) { app.info("That file isn't a readable image."); return; }
            if (img.getWidth() != img.getHeight() && img.getHeight() * 2 != img.getWidth()) {
                if (!app.confirm("A Minecraft skin is 64×64 (or legacy 64×32). Yours is " + img.getWidth() + "×"
                        + img.getHeight() + " — it may look wrong. Use it anyway?")) return;
            }
            Path file = src.toPath();
            Path png = null;
            if (!gif && !src.getName().toLowerCase().endsWith(".png")) {      // Minecraft only reads PNG
                png = Files.createTempFile("wardrobe", ".png");
                ImageIO.write(img, "png", png.toFile());
                file = png;
            }
            Path saved = toShelf("skins", file, src.getName().replaceAll("\\.[^.]+$", ""));
            if (png != null) Files.deleteIfExists(png);
            wear("skins", saved);
        } catch (Exception ex) {
            app.info("Couldn't set the skin: " + ex.getMessage());
        }
    }

    /** Remove the custom Reality skin (static + animated) from every profile. */
    void clearRealitySkin() {
        if (!app.confirm("Remove your custom Reality skin from all profiles?")) return;
        int n = 0;
        for (Config.Profile p : app.config.profiles) {
            boolean removed = false;
            try { removed |= Files.deleteIfExists(skinFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(skinGifFile(p)); } catch (Exception ignored) { }
            if (removed) n++;
        }
        app.info("Skin removed from " + n + " profile" + (n == 1 ? "" : "s") + ". Rejoin to apply.");
    }

    /** Where a profile's Reality cape PNG lives (read by the Reality Tag mod). */
    Path capeFile(Config.Profile p) {
        return LauncherGui.ROOT.resolve(p.gameDir).resolve("config").resolve("reality-cape.png");
    }

    /** Where a profile's animated (GIF) cape lives. The mod prefers the .gif if present. */
    Path capeGifFile(Config.Profile p) {
        return LauncherGui.ROOT.resolve(p.gameDir).resolve("config").resolve("reality-cape.gif");
    }

    /** The "disabled" sibling of a cape file (hidden from the mod when the toggle is off). */
    Path capeOff(Path active) {
        return active.resolveSibling(active.getFileName().toString() + ".off");
    }

    /**
     * Enable or disable the custom cape across all profiles by moving the cape files to/from a
     * ".off" name. When off, the mod finds no reality-cape.* and your official Minecraft cape shows.
     */
    void applyCapeEnabled(boolean on) {
        for (Config.Profile p : app.config.profiles) {
            for (Path active : new Path[]{capeFile(p), capeGifFile(p)}) {
                Path off = capeOff(active);
                try {
                    if (on) {
                        if (Files.exists(off)) Files.move(off, active, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        if (Files.exists(active)) Files.move(active, off, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    /** Gives a new profile the Reality skin and cape your other profiles have. */
    void copyCosmeticsTo(Config.Profile target) {
        for (var where : java.util.List.<java.util.function.Function<Config.Profile, Path>>of(this::skinFile, this::skinGifFile,
                this::capeFile, this::capeGifFile, p -> capeOff(capeFile(p)), p -> capeOff(capeGifFile(p)))) {
            for (Config.Profile p : app.config.profiles) {
                if (p == target || !Files.exists(where.apply(p))) continue;
                try {
                    Path dest = where.apply(target);
                    if (Files.exists(dest)) break;
                    Files.createDirectories(dest.getParent());
                    Files.copy(where.apply(p), dest);
                } catch (Exception ex) { System.out.println("  (couldn't copy your skin/cape: " + ex.getMessage() + ")"); }
                break;
            }
        }
    }

    /** Pick a PNG or animated GIF and install it as the cape in every profile's config folder. */
    void setCapeImage() {
        File src = app.pickFileNative("Pick a cape image (64×32 PNG/WebP, or an animated GIF)", "png", "gif", "webp");
        if (src == null) return;
        boolean gif = src.getName().toLowerCase().endsWith(".gif");
        try {
            java.awt.image.BufferedImage img = ImageIO.read(src);   // first frame for a GIF
            if (img == null) { app.info("That file isn't a readable image."); return; }
            if (img.getWidth() != 64 || img.getHeight() != 32) {
                if (!app.confirm("A Minecraft cape is 64×32. Yours is " + img.getWidth() + "×" + img.getHeight()
                        + " — it may look wrong. Use it anyway?")) return;
            }
            Path file = src.toPath();
            Path png = null;
            if (!gif && !src.getName().toLowerCase().endsWith(".png")) {      // Minecraft only reads PNG
                png = Files.createTempFile("wardrobe", ".png");
                ImageIO.write(img, "png", png.toFile());
                file = png;
            }
            Path saved = toShelf("capes", file, src.getName().replaceAll("\\.[^.]+$", ""));
            if (png != null) Files.deleteIfExists(png);
            wear("capes", saved);
        } catch (Exception ex) {
            app.info("Couldn't set the cape: " + ex.getMessage());
        }
    }

    /** Remove the cape image (static + animated) from every profile. */
    void clearCapeImage() {
        if (!app.confirm("Remove your cape from all profiles?")) return;
        int n = 0;
        for (Config.Profile p : app.config.profiles) {
            boolean removed = false;
            try { removed |= Files.deleteIfExists(capeFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeGifFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeOff(capeFile(p))); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeOff(capeGifFile(p))); } catch (Exception ignored) { }
            if (removed) n++;
        }
        app.info("Cape removed from " + n + " profile" + (n == 1 ? "" : "s") + ". Rejoin to apply.");
    }
}
