package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** Creating and editing profiles, plus installing the built-in Reality mods. */
final class ProfileWizard {
    final LauncherGui app;
    ProfileWizard(LauncherGui app) { this.app = app; }

    static final Path REALITY_CONTENT = Path.of("reality-content");

    /**
     * The built-in "Reality Mods" — Gavin's own client mods bundled with the client,
     * keyed by fabric mod id → display name. Jars live in reality-content/mods/reality/
     * and are auto-installed into every provisioned profile. (Loaf/Catt deliberately
     * excluded — not shipped as built-ins.)
     */
    static final java.util.Map<String, String> REALITY_MODS = new java.util.LinkedHashMap<>() {{
        put("realitycore", "Reality Core (in-game menu — Right Shift)");
        put("coordsonly",  "Coords Only");
        put("pvpmod",      "PvP HUD (armor, durability + potions)");
        put("clearvision", "Clear Vision");
        put("multibind",   "MultiBind");
        put("realitytag",  "Reality Tag");
        put("stackdrop",   "Custom Stack Drop Key");
        put("kits",        "Kits (/kit commands — singleplayer & servers)");
        put("gavyorbitals", "All the Orbitals (/orbitals — orbital cannon rods)");
    }};
    static final Path REALITY_MODS_DIR = REALITY_CONTENT.resolve("mods").resolve("reality");

    /** Copy every bundled Reality Mod jar into a profile's mods folder (skips ones already present by id). */
    int installRealityMods(Path modsDir) {
        int n = 0;
        if (!Files.isDirectory(REALITY_MODS_DIR)) return 0;
        try {
            Files.createDirectories(modsDir);
            // ids already installed (enabled or disabled) so we don't double-add
            java.util.Set<String> present = new java.util.HashSet<>();
            try (Stream<Path> s = Files.list(modsDir)) {
                s.filter(Files::isRegularFile).forEach(f -> {
                    String id = Mods.modId(f);
                    if (!id.isBlank()) present.add(id);
                });
            } catch (Exception ignored) { }
            try (Stream<Path> s = Files.list(REALITY_MODS_DIR)) {
                for (Path jar : (Iterable<Path>) s.filter(f -> f.getFileName().toString().endsWith(".jar"))::iterator) {
                    String id = Mods.modId(jar);
                    if (!id.isBlank() && present.contains(id)) continue;   // already there
                    Files.copy(jar, modsDir.resolve(jar.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
                    System.out.println("  + Reality Mod: " + jar.getFileName());
                    n++;
                }
            }
        } catch (Exception ex) {
            System.out.println("  (couldn't add Reality Mods: " + ex.getMessage() + ")");
        }
        return n;
    }

    static boolean isRealityMod(String id) {
        return id != null && REALITY_MODS.containsKey(id.toLowerCase());
    }

    /** Install the built-in Reality Mods into the active profile (Content tab button). */
    void addRealityModsToCurrent() {
        Config.Profile p = app.config.selected();
        if (!"fabric".equalsIgnoreCase(p.loader)) {
            app.info("Reality Mods need a Fabric profile — switch " + p.name + "'s loader to Fabric first.");
            return;
        }
        Path modsDir = app.contentTab.modsDir();
        new Thread(() -> {
            int n = installRealityMods(modsDir);
            try { Mods.ensureDependencies(modsDir, p.version); } catch (Exception ignored) { }
            SwingUtilities.invokeLater(() -> {
                app.contentTab.refreshMods();
                app.info(n == 0 ? "Reality Mods are already installed in " + p.name + "."
                            : "Added " + n + " Reality Mod" + (n == 1 ? "" : "s") + " to " + p.name + ".");
            });
        }, "reality-mods").start();
    }

    /** One-click: add the performance mods (Sodium, Lithium, …) to the active profile. */
    void optimizeCurrentProfile() {
        Config.Profile p = app.config.selected();
        if (!"fabric".equalsIgnoreCase(p.loader)) {
            app.info("Performance mods need a Fabric profile — switch " + p.name + "'s loader to Fabric first.");
            return;
        }
        Path modsDir = app.contentTab.modsDir();
        app.log.append("\n== Optimizing " + p.name + " (adding performance mods) ==\n");
        new Thread(() -> {
            int n;
            try { n = Mods.installOptimizationPack(modsDir, p.version); }
            catch (Exception ex) { n = -1; System.out.println("  !! " + ex.getMessage()); }
            final int added = n;
            SwingUtilities.invokeLater(() -> {
                app.contentTab.refreshMods();
                if (added < 0) app.info("Couldn't add performance mods — check your connection and try again.");
                else app.info(added == 0 ? p.name + " already has the performance mods."
                        : "Added " + added + " performance mod" + (added == 1 ? "" : "s") + " to " + p.name
                          + " (Sodium, Lithium, etc.) — should be a solid FPS boost.");
            });
        }, "optimize-profile").start();
    }

    /** Step-by-step New Profile wizard (asks a series of questions). */
    void newProfileWizard() {
        // 1) name
        String name = JOptionPane.showInputDialog(app.frame, "Name your profile:", "New Profile — Step 1",
                JOptionPane.PLAIN_MESSAGE);
        if (name == null) return;
        name = name.trim();
        if (name.isEmpty()) { app.info("Please enter a name."); return; }
        for (Config.Profile p : app.config.profiles)
            if (p.name.equalsIgnoreCase(name)) { app.info("A profile called \"" + name + "\" already exists."); return; }

        // 2) vanilla or modded
        int t = JOptionPane.showOptionDialog(app.frame, "What kind of profile do you want?",
                "New Profile — Step 2", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new String[]{"Modded", "Vanilla"}, "Modded");
        if (t == JOptionPane.CLOSED_OPTION) return;
        boolean modded = (t == 0);

        // 3) loader (modded only)
        String loader = "vanilla";
        if (modded) {
            Object pick = JOptionPane.showInputDialog(app.frame, "Choose a mod loader:",
                    "New Profile — Loader", JOptionPane.QUESTION_MESSAGE, null,
                    new String[]{"Fabric", "Quilt (soon)", "Forge (soon)", "NeoForge (soon)"}, "Fabric");
            if (pick == null) return;
            if (pick.toString().startsWith("Fabric")) {
                loader = "fabric";
            } else {
                String nm = pick.toString().replace(" (soon)", "");
                if (!app.confirm(nm + " isn't supported for launching yet — only Fabric works right now.\n"
                        + "Create this profile as Fabric instead?")) return;
                loader = "fabric";
            }
        }

        // 4) version + RAM
        JComboBox<String> versionBox = new JComboBox<>();
        versionBox.setEditable(true);
        String verDefault = app.versionsUi.fillVersionBox(versionBox);
        versionBox.setSelectedItem(app.onlineCache.isEmpty() ? "26.2" : verDefault);
        JSlider ram = new JSlider(1, 16, Math.max(1, app.config.defaultRamMb / 1024));
        ram.setMajorTickSpacing(1); ram.setPaintTicks(true); ram.setSnapToTicks(true);
        JLabel ramLabel = new JLabel(ram.getValue() + " GB");
        ram.addChangeListener(e -> ramLabel.setText(ram.getValue() + " GB"));
        JPanel vform = new JPanel(new GridLayout(0, 1, 0, 6));
        vform.add(new JLabel("Version"));
        vform.add(versionBox);
        JPanel ramRow = new JPanel(new BorderLayout(8, 0));
        ramRow.add(new JLabel("Memory"), BorderLayout.WEST);
        ramRow.add(ram, BorderLayout.CENTER);
        ramRow.add(ramLabel, BorderLayout.EAST);
        vform.add(ramRow);
        if (JOptionPane.showConfirmDialog(app.frame, vform, "New Profile — Version",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String version = String.valueOf(versionBox.getSelectedItem()).trim();
        if (version.startsWith(Versions.VER_HDR)) { app.info("Please pick a Minecraft version."); return; }
        int ramMb = ram.getValue() * 1024;

        // 5) optimized vs normal (modded only)
        boolean optimized = false;
        if (modded) {
            int o = JOptionPane.showOptionDialog(app.frame,
                    "Optimized adds performance mods (Sodium, Lithium, etc.) so the game + server run smoother.",
                    "New Profile — Performance", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    new String[]{"Optimized", "Normal modded"}, "Optimized");
            if (o == JOptionPane.CLOSED_OPTION) return;
            optimized = (o == 0);
        }

        // 6) fun mods
        JCheckBox orbital = new JCheckBox("Orbital mod", true);
        JCheckBox boss = new JCheckBox("Boss mod", true);
        JCheckBox texture = new JCheckBox("Reality texture pack", true);
        for (JCheckBox cb : new JCheckBox[]{orbital, boss, texture}) cb.setOpaque(false);
        JPanel funForm = new JPanel(new GridLayout(0, 1, 0, 4));
        funForm.add(new JLabel("Do you want some fun mods for your profile?"));
        funForm.add(orbital); funForm.add(boss); funForm.add(texture);
        boolean wantFun = JOptionPane.showConfirmDialog(app.frame, funForm, "New Profile — Fun mods",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;

        // create
        Config.Profile prof = new Config.Profile(name, version, loader, ramMb);
        app.config.profiles.add(prof);
        app.config.selectedProfile = name;
        app.config.save();
        app.profilesTab.refreshProfiles();

        boolean doOrbital = wantFun && orbital.isSelected();
        boolean doBoss = wantFun && boss.isSelected();
        boolean doTexture = wantFun && texture.isSelected();
        // Always provision Fabric profiles so the built-in Reality Mods get installed.
        if ("fabric".equalsIgnoreCase(loader) || optimized || doOrbital || doBoss || doTexture) {
            app.showCard("mods");
            provisionProfile(prof, optimized, doOrbital, doBoss, doTexture);
        }
    }

    /** Downloads the optimization pack and/or copies the Reality content into a new profile. */
    void provisionProfile(Config.Profile p, boolean optimized,
                                  boolean orbital, boolean boss, boolean texture) {
        new Thread(() -> {
            Path modsDir = LauncherGui.ROOT.resolve(p.gameDir).resolve("mods");
            Path rpDir = LauncherGui.ROOT.resolve(p.gameDir).resolve("resourcepacks");
            try { Files.createDirectories(modsDir); Files.createDirectories(rpDir); } catch (Exception ignored) { }

            if (optimized) {
                System.out.println("== Adding optimization pack ==");
                for (String slug : ModrinthBrowser.OPTIMIZATION_SLUGS) {
                    try { System.out.println("  + " + Mods.installMod(slug, modsDir, p.version)); }
                    catch (Exception ex) { System.out.println("  (skipped " + slug + ": " + ex.getMessage() + ")"); }
                }
            }
            // Every Fabric profile ships with the built-in Reality Mods.
            if ("fabric".equalsIgnoreCase(p.loader)) {
                System.out.println("== Adding Reality Mods ==");
                int n = installRealityMods(modsDir);
                if (n == 0) System.out.println("  (Reality Mods already present)");
            }

            if (orbital) copyContent(REALITY_CONTENT.resolve("mods"), "orbit", p.version, modsDir, "Orbital mod");
            if (boss)    copyContent(REALITY_CONTENT.resolve("mods"), "boss", p.version, modsDir, "Boss mod");
            if (texture) copyContent(REALITY_CONTENT.resolve("resourcepacks"), "", p.version, rpDir, "Reality texture pack");

            try { if ("fabric".equalsIgnoreCase(p.loader)) Mods.ensureDependencies(modsDir, p.version); }
            catch (Exception ignored) { }
            SwingUtilities.invokeLater(app.contentTab::refreshMods);
        }, "provision").start();
    }

    /** Copies the first file in srcDir whose name contains key (any file if key is empty) into destDir. */
    void copyContent(Path srcDir, String key, String version, Path destDir, String label) {
        try {
            if (!Files.isDirectory(srcDir)) { System.out.println("  (" + label + " not added yet — send me the file)"); return; }
            List<Path> candidates = new ArrayList<>();
            try (Stream<Path> s = Files.list(srcDir)) {
                s.filter(Files::isRegularFile)
                 .filter(f -> key.isEmpty() || f.getFileName().toString().toLowerCase().contains(key))
                 .forEach(candidates::add);
            }
            if (candidates.isEmpty()) { System.out.println("  (" + label + " not added yet — send me the file)"); return; }
            // prefer a version-specific build whose name contains mc<version>. , else the first match
            String marker = "mc" + version.toLowerCase() + ".";
            Path match = candidates.stream()
                    .filter(f -> f.getFileName().toString().toLowerCase().contains(marker))
                    .findFirst().orElse(candidates.get(0));
            Files.createDirectories(destDir);
            Files.copy(match, destDir.resolve(match.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
            System.out.println("  + " + label + ": " + match.getFileName());
        } catch (Exception ex) {
            System.out.println("  (couldn't add " + label + ": " + ex.getMessage() + ")");
        }
    }

    /** Add/edit dialog. Returns true if saved. */
    boolean editProfileDialog(Config.Profile existing) {
        boolean isNew = existing == null;

        JTextField nameField = new JTextField(isNew ? "" : existing.name, 16);
        JComboBox<String> versionBox = new JComboBox<>();
        versionBox.setEditable(true);
        String verDef = app.versionsUi.fillVersionBox(versionBox);
        versionBox.setSelectedItem(isNew ? (app.onlineCache.isEmpty() ? "26.2" : verDef) : existing.version);

        JComboBox<String> loaderBox = new JComboBox<>(new String[]{"vanilla", "fabric"});
        loaderBox.setSelectedItem(isNew ? "vanilla" : existing.loader);

        JComboBox<String> catBox = new JComboBox<>(new String[]{"Java", "Bedrock", "Custom", "Server", "Modpack"});
        catBox.setSelectedItem(isNew ? "Java"
                : (existing.category == null || existing.category.isBlank() || "Vanilla".equals(existing.category)
                   ? "Java" : existing.category));
        JCheckBox pinBox = new JCheckBox("Pin to top (Pinned tab)", !isNew && existing.pinned);

        JSlider ram = new JSlider(1, 16, isNew ? Math.max(1, app.config.defaultRamMb / 1024) : Math.max(1, existing.ramMb / 1024));
        ram.setMajorTickSpacing(1);
        ram.setPaintTicks(true);
        ram.setSnapToTicks(true);
        JLabel ramLabel = new JLabel(ram.getValue() + " GB");
        ram.addChangeListener(e -> ramLabel.setText(ram.getValue() + " GB"));

        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("Profile name"));
        form.add(nameField);
        form.add(new JLabel("Version"));
        form.add(versionBox);
        form.add(new JLabel("Loader (Fabric = mods work)"));
        form.add(loaderBox);
        form.add(new JLabel("Category (Profiles tab)"));
        form.add(catBox);
        form.add(pinBox);
        JPanel ramRow = new JPanel(new BorderLayout(8, 0));
        ramRow.add(new JLabel("Memory"), BorderLayout.WEST);
        ramRow.add(ram, BorderLayout.CENTER);
        ramRow.add(ramLabel, BorderLayout.EAST);
        form.add(ramRow);

        // Per-version Java override (old MC versions need older Java; blank = bundled/default)
        form.add(new JLabel("Java for this version (blank = default; set for old versions)"));
        JTextField javaField = new JTextField(isNew || existing.javaPath == null ? "" : existing.javaPath, 16);
        JPanel javaRow = new JPanel(new BorderLayout(8, 0));
        javaRow.add(javaField, BorderLayout.CENTER);
        JButton javaBrowse = app.smallButton("Browse");
        javaBrowse.addActionListener(ev -> {
            File f = app.pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f != null) javaField.setText(f.getAbsolutePath());
        });
        javaRow.add(javaBrowse, BorderLayout.EAST);
        form.add(javaRow);

        // Custom banner image for the profile card
        form.add(new JLabel("Banner image (optional — shown on the profile card)"));
        JTextField bannerField = new JTextField(isNew || existing.bannerPath == null ? "" : existing.bannerPath, 16);
        JPanel bannerRow = new JPanel(new BorderLayout(8, 0));
        bannerRow.add(bannerField, BorderLayout.CENTER);
        JButton bannerBrowse = app.smallButton("Browse");
        bannerBrowse.addActionListener(ev -> {
            File f = app.pickFileNative("Pick a banner image (PNG / JPG / WebP)", "png", "jpg", "jpeg", "gif", "bmp", "webp");
            if (f != null) bannerField.setText(f.getAbsolutePath());
        });
        bannerRow.add(bannerBrowse, BorderLayout.EAST);
        form.add(bannerRow);

        int res = JOptionPane.showConfirmDialog(app.frame, form,
                isNew ? "New profile" : "Edit profile", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (res != JOptionPane.OK_OPTION) return false;

        String name = nameField.getText().trim();
        if (name.isEmpty()) { app.info("Please enter a name."); return false; }
        // name collision check (allow keeping same name when editing)
        for (Config.Profile p : app.config.profiles) {
            if (p != existing && p.name.equalsIgnoreCase(name)) { app.info("A profile called \"" + name + "\" already exists."); return false; }
        }

        String version = String.valueOf(versionBox.getSelectedItem()).trim();
        if (version.startsWith(Versions.VER_HDR)) { app.info("Please pick a Minecraft version."); return false; }
        String loader = String.valueOf(loaderBox.getSelectedItem());
        int ramMb = ram.getValue() * 1024;

        String javaPath = javaField.getText().trim();
        String bannerPath = bannerField.getText().trim();
        app.bannerCache.remove(bannerPath); app.bannerMisses.remove(bannerPath);   // force a fresh load if the image changed
        if (isNew) {
            Config.Profile p = new Config.Profile(name, version, loader, ramMb);
            p.javaPath = javaPath;
            p.bannerPath = bannerPath;
            p.category = String.valueOf(catBox.getSelectedItem());
            p.pinned = pinBox.isSelected();
            app.config.profiles.add(p);
            app.config.selectedProfile = name;
        } else {
            existing.name = name;
            existing.version = version;
            existing.loader = loader;
            existing.ramMb = ramMb;
            existing.javaPath = javaPath;
            existing.bannerPath = bannerPath;
            existing.category = String.valueOf(catBox.getSelectedItem());
            existing.pinned = pinBox.isSelected();
            if (existing.gameDir == null || existing.gameDir.isBlank()) existing.gameDir = "profiles/" + name;
        }
        app.config.save();
        return true;
    }
}
