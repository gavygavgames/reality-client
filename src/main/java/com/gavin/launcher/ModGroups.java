package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.gavin.launcher.Theme.*;

/** Groups of mods ("PvP", "Building", your own) that are turned on or off together. */
final class ModGroups {
    final LauncherGui app;
    ModGroups(LauncherGui app) { this.app = app; }

    /** What the two built-in groups start with; only the ones a profile has matter. */
    static void addDefaults(Map<String, Set<String>> groups) {
        groups.put("PvP", new TreeSet<>(List.of("pvpmod", "multibind", "stackdrop", "clearvision", "appleskin")));
        groups.put("Building", new TreeSet<>(List.of("litematica", "minihud", "tweakeroo", "itemscroller", "buildpaste", "worldedit", "gavyorbitals")));
    }

    void show() {
        JDialog d = new JDialog(app.frame, "Mod groups", true);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(new EmptyBorder(16, 18, 14, 18));
        root.add(new JLabel("<html>Turn a whole group of mods on or off in <b>"
                + ModrinthBrowser.htmlEsc(app.config.selected().name) + "</b>.</html>"), BorderLayout.NORTH);
        JPanel list = new VList();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        fill(d, list);
        JScrollPane sc = new JScrollPane(list);
        sc.setPreferredSize(new Dimension(520, 260));
        root.add(sc, BorderLayout.CENTER);
        JButton add = app.smallButton("+ New group"), close = app.smallButton("Close");
        add.addActionListener(e -> {
            String name = JOptionPane.showInputDialog(d, "Name of the group:", "New group", JOptionPane.PLAIN_MESSAGE);
            if (name == null || name.isBlank()) return;
            if (app.config.modGroups.keySet().stream().anyMatch(g -> g.equalsIgnoreCase(name.trim()))) { app.info("There already is a group with that name."); return; }
            if (pickMods(d, name.trim())) fill(d, list);
        });
        close.addActionListener(e -> d.dispose());
        JPanel south = new JPanel(new BorderLayout());
        south.add(add, BorderLayout.WEST);
        south.add(close, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.pack();
        d.setLocationRelativeTo(app.frame);
        d.setVisible(true);
        d.dispose();
    }

    private void fill(JDialog d, JPanel list) {
        list.removeAll();
        List<ContentTab.CItem> mods = mods();
        for (String name : app.config.modGroups.keySet()) {
            List<ContentTab.CItem> here = members(name, mods);
            long on = here.stream().filter(it -> it.enabled).count();
            JPanel row = new JPanel(new BorderLayout(10, 0));
            row.setBorder(new EmptyBorder(8, 10, 8, 10));
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
            row.add(new JLabel("<html><b>" + ModrinthBrowser.htmlEsc(name) + "</b><br><font color='" + hex(MUTED) + "'>"
                    + (here.isEmpty() ? "None of its mods are in this profile" : on + " of " + here.size() + " on") + "</font></html>"), BorderLayout.CENTER);
            JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
            JButton edit = app.iconGhost(new GlyphIcon("settings", 16), "Pick the mods in this group");
            edit.addActionListener(e -> { if (pickMods(d, name)) fill(d, list); });
            JButton del = app.iconGhost(new GlyphIcon("close", 13), "Delete this group (its mods stay)");
            del.addActionListener(e -> {
                if (!app.confirm("Delete the group \"" + name + "\"? Its mods stay.")) return;
                app.config.modGroups.remove(name);
                app.config.save();
                fill(d, list);
            });
            east.add(edit);
            east.add(del);
            if (!here.isEmpty()) {
                boolean allOn = on == here.size();
                east.add(new ToggleSwitch(allOn, () -> { app.contentTab.setEnabled(here, !allOn); fill(d, list); }));
            }
            row.add(east, BorderLayout.EAST);
            list.add(row);
        }
        list.revalidate();
        list.repaint();
    }

    private List<ContentTab.CItem> mods() {
        List<ContentTab.CItem> mods = new ArrayList<>();
        Path dir = app.contentTab.modsDir();
        app.contentTab.scanInto(mods, dir, ContentTab.Kind.MOD);
        mods.removeIf(it -> it.id.isBlank());
        mods.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return mods;
    }

    private List<ContentTab.CItem> members(String group, List<ContentTab.CItem> mods) {
        Set<String> ids = app.config.modGroups.get(group);
        return mods.stream().filter(it -> ids.contains(it.id)).toList();
    }

    /** Lets the player tick the mods of a group. Members this profile doesn't have stay in the group. */
    private boolean pickMods(JDialog d, String group) {
        List<ContentTab.CItem> mods = mods();
        Set<String> ids = new TreeSet<>(app.config.modGroups.getOrDefault(group, Set.of()));
        JPanel boxes = new JPanel();
        boxes.setLayout(new BoxLayout(boxes, BoxLayout.Y_AXIS));
        List<JCheckBox> ticks = new ArrayList<>();
        for (ContentTab.CItem it : mods) {
            JCheckBox b = new JCheckBox(it.name, ids.contains(it.id));
            ticks.add(b);
            boxes.add(b);
        }
        JScrollPane sc = new JScrollPane(boxes);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setPreferredSize(new Dimension(380, 340));
        if (JOptionPane.showConfirmDialog(d, sc, "Mods in " + group, JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE)
                != JOptionPane.OK_OPTION) return false;
        for (int i = 0; i < ticks.size(); i++) {
            if (ticks.get(i).isSelected()) ids.add(mods.get(i).id); else ids.remove(mods.get(i).id);
        }
        app.config.modGroups.put(group, ids);
        app.config.save();
        return true;
    }
}
