package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.gavin.launcher.Theme.*;

/** The Minecraft version list (from Mojang, cached) and version dropdowns. */
final class Versions {
    final LauncherGui app;
    Versions(LauncherGui app) { this.app = app; }

    // =============================================================== shared

    static final Path VERSION_CACHE = Path.of("run", "version-cache.txt");

    void loadVersions() {
        // Instant: seed from the on-disk cache so version dropdowns populate at once (and offline).
        try {
            if (Files.exists(VERSION_CACHE)) {
                List<String> cached = Files.readAllLines(VERSION_CACHE);
                if (!cached.isEmpty()) {
                    synchronized (app.onlineCache) { app.onlineCache.clear(); app.onlineCache.addAll(cached); }
                }
            }
        } catch (Exception ignored) { }
        // Background: refresh from Mojang, update the list, and rewrite the cache for next time.
        new Thread(() -> {
            try {
                List<String> v = Launcher.onlineVersions(true); // fetch all once; filter later
                synchronized (app.onlineCache) { app.onlineCache.clear(); app.onlineCache.addAll(v); }
                try { Files.createDirectories(VERSION_CACHE.getParent()); Files.write(VERSION_CACHE, v); }
                catch (Exception ignored) { }
                System.out.println("version list ready (" + v.size() + " versions)");
            } catch (Exception ex) {
                System.out.println("(offline? using cached version list: " + ex.getMessage() + ")");
            }
        }, "load-versions").start();
    }

    static final String VER_HDR = "──  ";   // prefix marking a non-selectable category header

    static boolean isSnapshotVer(String v) {
        return v.contains("w") || v.contains("-pre") || v.contains("-rc")
                || v.contains("snapshot") || v.contains("experimental");
    }

    /**
     * Fills a version combo grouped into categories (Installed / Vanilla releases / Snapshots)
     * with styled, non-selectable header rows. Keeps the box editable so a custom version can
     * still be typed. Returns the first real (selectable) version, for a sensible default.
     */
    String fillVersionBox(JComboBox<String> box) {
        box.removeAllItems();
        java.util.List<String> installed = Launcher.installedVersions().stream()
                .sorted(Versions::versionCompare).toList();
        java.util.List<String> releases = new ArrayList<>(), snaps = new ArrayList<>();
        synchronized (app.onlineCache) {
            for (String v : app.onlineCache) {
                if (installed.contains(v)) continue;
                if (isSnapshotVer(v)) snaps.add(v); else releases.add(v);
            }
        }
        releases.sort(Versions::versionCompare);
        snaps.sort(Versions::versionCompare);
        String firstReal = null;
        if (!installed.isEmpty()) {
            box.addItem(VER_HDR + "Installed / Custom");
            for (String v : installed) { box.addItem(v); if (firstReal == null) firstReal = v; }
        }
        box.addItem(VER_HDR + "Vanilla — Releases");
        for (String v : releases) { box.addItem(v); if (firstReal == null) firstReal = v; }
        if (app.config.showSnapshots && !snaps.isEmpty()) {
            box.addItem(VER_HDR + "Snapshots");
            for (String v : snaps) box.addItem(v);
        }
        // headers render muted + bold; selecting one jumps to the next real version
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                Component c = super.getListCellRendererComponent(list, value, index, false, false);
                String s = String.valueOf(value);
                if (s.startsWith(VER_HDR)) {
                    setText(s.substring(VER_HDR.length()).toUpperCase());
                    setForeground(MUTED);
                    setFont(getFont().deriveFont(Font.BOLD, getFont().getSize() - 1f));
                } else if (selected) { setBackground(SEL); setForeground(TEXT); }
                return c;
            }
        });
        box.addActionListener(ev -> {
            Object sel = box.getSelectedItem();
            if (sel instanceof String s && s.startsWith(VER_HDR)) {
                int i = box.getSelectedIndex();
                for (int j = i + 1; j < box.getItemCount(); j++)
                    if (!box.getItemAt(j).startsWith(VER_HDR)) { box.setSelectedIndex(j); return; }
                for (int j = i - 1; j >= 0; j--)
                    if (!box.getItemAt(j).startsWith(VER_HDR)) { box.setSelectedIndex(j); return; }
            }
        });
        return firstReal != null ? firstReal : "26.2";
    }

    /** Installed + online versions (snapshots filtered by the setting), newest first. */
    List<String> versionChoices() {
        Set<String> ids = new LinkedHashSet<>(Launcher.installedVersions());
        synchronized (app.onlineCache) {
            for (String v : app.onlineCache) {
                boolean snap = v.contains("w") || v.contains("-pre") || v.contains("-rc") || v.contains("snapshot");
                if (!snap || app.config.showSnapshots) ids.add(v);
            }
        }
        return ids.stream().sorted(Versions::versionCompare).toList();
    }

    String versionDefault() {
        List<String> c = versionChoices();
        if (c.contains("26.2")) return "26.2";
        return c.isEmpty() ? "26.2" : c.get(0);
    }

    static int versionCompare(String a, String b) {
        String[] pa = a.split("[._\\- ]"), pb = b.split("[._\\- ]");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int na = i < pa.length ? parse(pa[i]) : 0;
            int nb = i < pb.length ? parse(pb[i]) : 0;
            if (na != nb) return Integer.compare(nb, na);
        }
        return b.compareTo(a);
    }

    static int parse(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (Exception e) { return 0; }
    }
}
