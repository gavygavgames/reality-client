package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** The "Clean up" button: finds files nobody needs any more and moves the ticked ones to the Recycle Bin. */
final class CleanUp {
    private CleanUp() { }

    private static final long DAY = 86_400_000L;
    /** Newer ones may still be wanted to go back to. */
    static final int BACKUP_DAYS = 14, LOG_DAYS = 30;

    record Pile(String name, List<Path> files, long bytes) { }

    static List<Pile> find(Config config) {
        Path app = Path.of("").toAbsolutePath();
        Set<Path> games = new LinkedHashSet<>();
        for (Config.Profile p : config.profiles) games.add(LauncherGui.ROOT.resolve(p.gameDir).toAbsolutePath().normalize());

        List<Path> java = new ArrayList<>(), backups = new ArrayList<>(), logs = new ArrayList<>();
        if (Files.isDirectory(app.resolve("runtime.old"))) java.add(app.resolve("runtime.old"));
        for (String d : List.of("app", "reality-content/mods/reality", "reality-content/mods/server")) addBackups(app.resolve(d), backups);
        for (Path game : games) {
            addBackups(game.resolve("mods"), backups);
            addOld(game.resolve("logs"), ".*\\.log\\.gz", LOG_DAYS, logs);
            addOld(game.resolve("crash-reports"), ".*\\.txt", LOG_DAYS, logs);
        }
        List<Pile> out = new ArrayList<>();
        add(out, "An old copy of the launcher's Java", java);
        add(out, "Old backups of mods and of the launcher (over " + BACKUP_DAYS + " days)", backups);
        add(out, "Old game logs and crash reports (over " + LOG_DAYS + " days)", logs);
        return out;
    }

    private static void addBackups(Path dir, List<Path> to) { addOld(dir, ".*\\.jar\\..*bak.*", BACKUP_DAYS, to); }

    private static void addOld(Path dir, String name, int days, List<Path> to) {
        if (!Files.isDirectory(dir)) return;
        long before = System.currentTimeMillis() - days * DAY;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(f -> f.getFileName().toString().matches(name) && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)
                    && LauncherGui.modMs(f) < before).sorted().forEach(to::add);
        } catch (java.io.IOException ignored) { }
    }

    private static void add(List<Pile> out, String name, List<Path> files) {
        if (!files.isEmpty()) out.add(new Pile(name, files, files.stream().mapToLong(LauncherGui::dirSize).sum()));
    }

    static void ask(LauncherGui app) {
        new Thread(() -> {
            List<Pile> piles = find(app.config);
            SwingUtilities.invokeLater(() -> show(app, piles));
        }, "clean-up").start();
    }

    private static void show(LauncherGui app, List<Pile> piles) {
        if (piles.isEmpty()) { app.info("There is nothing to clean up."); return; }
        JPanel form = new JPanel(new GridLayout(0, 1, 0, 8));
        form.add(new JLabel("Tick what may go. It moves to the Recycle Bin, so you can still get it back."));
        List<JCheckBox> boxes = new ArrayList<>();
        for (Pile p : piles) {
            JCheckBox b = new JCheckBox(p.name + ":  " + LauncherGui.humanSize(p.bytes), true);
            boxes.add(b);
            form.add(b);
        }
        Object[] options = {"Clean up", "Cancel"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.QUESTION_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[1]);
        app.showTop(pane, "Clean up");
        if (!options[0].equals(pane.getValue())) return;
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isSelected()) files.addAll(piles.get(i).files);
        if (files.isEmpty()) return;
        new Thread(() -> {
            String done = Doubles.moveToBin(files, "Moved to the Recycle Bin: ");
            SwingUtilities.invokeLater(() -> app.info(done));
        }, "clean-up-move").start();
    }
}
