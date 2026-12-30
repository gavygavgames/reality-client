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

    JComponent buildWardrobeTab() {
        JPanel root = new JPanel();
        root.setOpaque(false);
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.add(app.heading("Wardrobe", "Your skin, cape and cosmetics."));
        root.add(Box.createVerticalStrut(14));

        // ---- Skin ----
        root.add(app.heading("Skin", "Shown as your launcher avatar."));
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
        JLabel skinNote = app.muted("<html>The skin shows as your launcher avatar. Your real in-game skin "
                + "comes from your Microsoft account.</html>");
        skinNote.setAlignmentX(Component.LEFT_ALIGNMENT);
        root.add(skinNote);

        // ---- Reality skin (in-game custom skin, PNG or animated GIF) ----
        root.add(Box.createVerticalStrut(18));
        root.add(app.heading("Reality skin", "A custom in-game skin only Reality Client players can see."));
        JPanel rsRow = app.row();
        rsRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        JLabel rsStatus = app.muted(realitySkinIsSet() ? "set" : "none");
        JButton rsSet = app.smallButton("Set skin (PNG/GIF)…");
        rsSet.addActionListener(e -> { setRealitySkin(); rsStatus.setText(realitySkinIsSet() ? "set" : "none"); });
        JButton rsClear = app.smallButton("Remove");
        rsClear.addActionListener(e -> { clearRealitySkin(); rsStatus.setText(realitySkinIsSet() ? "set" : "none"); });
        rsRow.add(rsSet); rsRow.add(rsClear); rsRow.add(rsStatus);
        root.add(rsRow);
        root.add(app.muted("A 64×64 PNG skin, or an animated GIF, shown on your character to other Reality Client players. Rejoin the server to apply."));

        // ---- Cape ----
        root.add(Box.createVerticalStrut(18));
        root.add(app.heading("Cape", "A custom cape only Reality Client players can see."));
        JPanel capeRow = app.row();
        capeRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        JLabel capePreview = new JLabel();
        capePreview.setPreferredSize(new Dimension(44, 70));
        JLabel capeStatus = app.muted(capeIsSet() ? "set" : "none");
        Runnable refreshCape = () -> {
            capePreview.setIcon(capePreviewIcon(44, 70));
            capeStatus.setText(capeIsSet() ? "set" : "none");
        };
        refreshCape.run();
        JButton capeSet = app.smallButton("Set cape image…");
        capeSet.addActionListener(e -> { setCapeImage(); applyCapeEnabled(app.config.capeEnabled); refreshCape.run(); });
        JButton capeClear = app.smallButton("Remove");
        capeClear.addActionListener(e -> { clearCapeImage(); refreshCape.run(); });
        capeRow.add(capePreview); capeRow.add(capeSet); capeRow.add(capeClear); capeRow.add(capeStatus);
        root.add(capeRow);
        root.add(app.muted("A 64×32 PNG or animated GIF, shown to other Reality Client players. Rejoin the server to apply."));

        // Toggle: use the custom Reality cape, or fall back to your official Minecraft cape.
        JCheckBox capeToggle = new JCheckBox("Use my custom Reality cape (PNG/GIF)", app.config.capeEnabled);
        capeToggle.setOpaque(false);
        capeToggle.setForeground(TEXT);
        capeToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        capeToggle.addActionListener(e -> {
            app.config.capeEnabled = capeToggle.isSelected();
            app.config.save();
            applyCapeEnabled(app.config.capeEnabled);
            refreshCape.run();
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
                Auth.Session s = Auth.refresh(app.clientId(), acct.refreshToken, m -> System.out.println("  " + m));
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
                    Auth.Session s = Auth.refresh(app.clientId(), acct.refreshToken, m -> System.out.println("  " + m));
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

    /** Preview of the active profile's cape — the cape's back panel, or a placeholder tile. */
    ImageIcon capePreviewIcon(int w, int h) {
        try {
            Config.Profile p = app.config.selected();
            Path f = null;
            for (Path cand : new Path[]{capeGifFile(p), capeFile(p), capeOff(capeGifFile(p)), capeOff(capeFile(p))}) {
                if (Files.exists(cand)) { f = cand; break; }
            }
            if (f != null && Files.exists(f)) {
                java.awt.image.BufferedImage img = ImageIO.read(f.toFile());
                if (img != null) {
                    double sx = img.getWidth() / 64.0, sy = img.getHeight() / 32.0;
                    int cx = (int) Math.round(1 * sx), cy = (int) Math.round(1 * sy);
                    int cw = Math.max(1, Math.min((int) Math.round(10 * sx), img.getWidth() - cx));
                    int ch = Math.max(1, Math.min((int) Math.round(16 * sy), img.getHeight() - cy));
                    java.awt.image.BufferedImage back = img.getSubimage(cx, cy, cw, ch);
                    java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = out.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                    g.drawImage(back, 0, 0, w, h, null);
                    g.dispose();
                    return new ImageIcon(out);
                }
            }
        } catch (Exception ignored) { }
        return app.modrinthBrowser.placeholderIcon(Math.min(w, h));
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

    boolean realitySkinIsSet() {
        Config.Profile p = app.config.selected();
        return Files.exists(skinFile(p)) || Files.exists(skinGifFile(p));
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
            int n = 0;
            for (Config.Profile p : app.config.profiles) {
                Path png = skinFile(p), gifDest = skinGifFile(p);
                Files.createDirectories(png.getParent());
                if (gif) {
                    Files.copy(src.toPath(), gifDest, StandardCopyOption.REPLACE_EXISTING);
                    Files.deleteIfExists(png);           // the .gif wins, so drop any old static skin
                } else {
                    app.writeStaticPng(src, img, png);
                    Files.deleteIfExists(gifDest);
                }
                n++;
            }
            app.info((gif ? "Animated skin" : "Skin") + " set for " + n + " profile" + (n == 1 ? "" : "s")
                    + ". Rejoin the server to show it.");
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

    /** True if the active profile has a cape image set (whether currently enabled or disabled). */
    boolean capeIsSet() {
        Config.Profile p = app.config.selected();
        return Files.exists(capeFile(p)) || Files.exists(capeGifFile(p))
                || Files.exists(capeOff(capeFile(p))) || Files.exists(capeOff(capeGifFile(p)));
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
            int n = 0;
            for (Config.Profile p : app.config.profiles) {
                Path png = capeFile(p), gifDest = capeGifFile(p);
                Files.createDirectories(png.getParent());
                if (gif) {
                    Files.copy(src.toPath(), gifDest, StandardCopyOption.REPLACE_EXISTING);
                    Files.deleteIfExists(png);           // the .gif wins, so remove any old static cape
                } else {
                    app.writeStaticPng(src, img, png);
                    Files.deleteIfExists(gifDest);
                }
                n++;
            }
            app.info((gif ? "Animated cape" : "Cape") + " set for " + n + " profile" + (n == 1 ? "" : "s")
                    + ". Rejoin the server to show it.");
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
