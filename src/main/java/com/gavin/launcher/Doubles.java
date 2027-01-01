package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** Finds mods, packs and schematics that are there twice, and asks which copy to keep. */
final class Doubles {
    private Doubles() { }

    /** Copies of the same thing, the one to keep first. */
    record Group(String name, List<Path> copies) { }

    /** Enabled mods with the same id, newest version first. */
    static List<Group> mods(Path modsDir) {
        Map<String, List<Path>> byId = new TreeMap<>();
        for (Path j : Mods.enabledJars(modsDir)) {
            String id = Mods.modId(j);
            if (!id.isBlank()) byId.computeIfAbsent(id, k -> new ArrayList<>()).add(j);
        }
        List<Group> out = new ArrayList<>();
        for (List<Path> same : byId.values()) {
            if (same.size() < 2) continue;
            same.sort((a, b) -> {
                int c = FabricVersion.compare(Mods.modVersion(b), Mods.modVersion(a));
                return c != 0 ? c : Long.compare(LauncherGui.modMs(b), LauncherGui.modMs(a));
            });
            out.add(new Group(Mods.modName(same.get(0)), same));
        }
        return out;
    }

    /** Files or folders in this folder with exactly the same contents, the shortest name first. */
    static List<Group> sameContents(Path dir) {
        if (!Files.isDirectory(dir)) return List.of();
        List<Path> kids;
        try (Stream<Path> s = Files.list(dir)) { kids = s.sorted().toList(); } catch (IOException e) { return List.of(); }
        Map<Long, List<Path>> bySize = new LinkedHashMap<>();
        for (Path k : kids) bySize.computeIfAbsent(LauncherGui.dirSize(k), x -> new ArrayList<>()).add(k);
        List<Group> out = new ArrayList<>();
        for (var e : bySize.entrySet()) {
            if (e.getKey() == 0 || e.getValue().size() < 2) continue;
            Map<String, List<Path>> byContents = new LinkedHashMap<>();
            for (Path p : e.getValue()) {
                try { byContents.computeIfAbsent(contents(p), x -> new ArrayList<>()).add(p); } catch (Exception unreadable) { }
            }
            for (List<Path> same : byContents.values()) {
                if (same.size() < 2) continue;
                same.sort(java.util.Comparator.comparingInt(p -> p.getFileName().toString().length()));
                out.add(new Group(same.get(0).getFileName().toString(), same));
            }
        }
        return out;
    }

    private static String contents(Path p) throws Exception {
        if (Files.isRegularFile(p)) return Launcher.sha1(p);
        StringBuilder sb = new StringBuilder("folder");
        List<Path> files;
        try (Stream<Path> s = Files.walk(p)) { files = s.filter(Files::isRegularFile).sorted().toList(); }
        for (Path f : files) sb.append('|').append(p.relativize(f)).append('=').append(Launcher.sha1(f));
        return sb.toString();
    }

    /** Asks which copy of each to keep. Returns the files to remove, or null when the player doesn't want to. */
    static List<Path> ask(LauncherGui app, List<Group> groups) {
        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        List<List<JRadioButton>> picks = new ArrayList<>();
        java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("MMM d, yyyy");
        for (Group g : groups) {
            JLabel title = new JLabel("You have " + g.copies.size() + " of these: " + g.name);
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            title.setAlignmentX(Component.LEFT_ALIGNMENT);
            title.setBorder(BorderFactory.createEmptyBorder(8, 4, 2, 4));
            list.add(title);
            ButtonGroup one = new ButtonGroup();
            List<JRadioButton> buttons = new ArrayList<>();
            for (Path p : g.copies) {
                String version = Mods.modVersion(p);
                JRadioButton b = new JRadioButton("Keep " + p.getFileName() + (version.isBlank() ? "" : "   v" + version)
                        + "   " + date.format(new java.util.Date(LauncherGui.modMs(p))), buttons.isEmpty());
                b.setAlignmentX(Component.LEFT_ALIGNMENT);
                one.add(b); buttons.add(b); list.add(b);
            }
            picks.add(buttons);
        }
        JScrollPane sc = new JScrollPane(list);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setPreferredSize(new Dimension(600, Math.min(360, 60 + groups.stream().mapToInt(g -> 34 + 28 * g.copies.size()).sum())));
        JPanel form = new JPanel(new BorderLayout(0, 8));
        form.add(new JLabel("<html>Would you like to clean it up and remove the duplicates?<br>"
                + "The ones you don't keep go to the Recycle Bin.</html>"), BorderLayout.NORTH);
        form.add(sc, BorderLayout.CENTER);
        Object[] options = {"Remove the duplicates", "Not now"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.QUESTION_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[1]);
        app.showTop(pane, "Duplicates found");
        if (!options[0].equals(pane.getValue())) return null;
        List<Path> remove = new ArrayList<>();
        for (int g = 0; g < groups.size(); g++)
            for (int i = 0; i < picks.get(g).size(); i++)
                if (!picks.get(g).get(i).isSelected()) remove.add(groups.get(g).copies.get(i));
        return remove;
    }

    static String remove(List<Path> files) { return moveToBin(files, "Duplicates removed: "); }

    /** Moves these to the Recycle Bin and says how it went. */
    static String moveToBin(List<Path> files, String done) {
        int n = 0;
        List<String> failed = new ArrayList<>();
        for (Path p : files) {
            try { Trash.move(p); n++; } catch (IOException e) { failed.add(p.getFileName() + ": " + e.getMessage()); }
        }
        return done + n + "."
                + (failed.isEmpty() ? "" : "\n\nCouldn't remove:\n• " + String.join("\n• ", failed));
    }
}
