package com.gavin.launcher;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Save points of a profile's mods and settings (never worlds) in {@code run/undo/<profile folder>/<time>/},
 * made before big changes so they can be undone. The newest {@link #KEEP} are kept.
 */
final class ProfileSnapshots {
    private ProfileSnapshots() { }

    static final int KEEP = 5;
    private static final List<String> FOLDERS = List.of("mods", "config");
    private static final List<String> FILES = List.of("options.txt", "servers.dat");

    record Snapshot(Path dir, long time, String label) { }

    private static Path folder(Path gameDir) { return LauncherGui.ROOT.resolve("undo").resolve(WorldBackups.key(gameDir)); }

    /** Newest first. */
    static List<Snapshot> list(Path gameDir) {
        if (!Files.isDirectory(folder(gameDir))) return List.of();
        try (Stream<Path> s = Files.list(folder(gameDir))) {
            return s.map(ProfileSnapshots::read).filter(Objects::nonNull)
                    .sorted((a, b) -> Long.compare(b.time, a.time)).toList();
        } catch (IOException e) { return List.of(); }
    }

    /** Null for a folder without a label: a save point that was never finished. */
    private static Snapshot read(Path dir) {
        try { return new Snapshot(dir, Long.parseLong(dir.getFileName().toString()), Files.readString(dir.resolve("label.txt"))); }
        catch (IOException | NumberFormatException e) { return null; }
    }

    static synchronized void take(Path gameDir, String label) throws IOException {
        Path dir = folder(gameDir).resolve(String.valueOf(System.currentTimeMillis()));
        Files.createDirectories(dir);
        try {
            for (String f : FOLDERS) copyTree(gameDir.resolve(f), dir.resolve(f));
            for (String f : FILES) if (Files.exists(gameDir.resolve(f))) Files.copy(gameDir.resolve(f), dir.resolve(f));
            Files.writeString(dir.resolve("label.txt"), label);
        } catch (IOException e) {
            LauncherGui.deleteRecursively(dir);
            throw e;
        }
        List<Snapshot> all = list(gameDir);
        for (Snapshot old : all.subList(Math.min(KEEP, all.size()), all.size())) LauncherGui.deleteRecursively(old.dir);
    }

    /** Goes back to a save point. The way it is now becomes a save point too, so this can be undone as well. */
    static synchronized void restore(Path gameDir, Snapshot to) throws IOException {
        Path hold = gameDir.resolve(".before-undo"), incoming = gameDir.resolve(".undo-files");
        if (Files.exists(hold)) throw new IOException("an earlier undo stopped halfway. Your files are in " + hold);
        LauncherGui.deleteRecursively(incoming);
        Files.createDirectories(incoming);
        List<String> all = Stream.concat(FOLDERS.stream(), FILES.stream()).toList();
        List<String> moved = new ArrayList<>();
        try {
            // Copied before the new save point is made, because that one may push this one out.
            for (String f : FOLDERS) copyTree(to.dir.resolve(f), incoming.resolve(f));
            for (String f : FILES) if (Files.exists(to.dir.resolve(f))) Files.copy(to.dir.resolve(f), incoming.resolve(f));
            take(gameDir, "Before going back");
            Files.createDirectories(hold);
            for (String f : all) {
                if (!Files.exists(gameDir.resolve(f))) continue;
                Files.move(gameDir.resolve(f), hold.resolve(f));
                moved.add(f);
            }
            for (String f : all) if (Files.exists(incoming.resolve(f))) Files.move(incoming.resolve(f), gameDir.resolve(f));
        } catch (IOException e) {
            for (String f : moved) {
                LauncherGui.deleteRecursively(gameDir.resolve(f));
                Files.move(hold.resolve(f), gameDir.resolve(f));
            }
            LauncherGui.deleteRecursively(hold);
            throw new IOException("a file is in use. Close Minecraft and try again", e);
        } finally {
            LauncherGui.deleteRecursively(incoming);
        }
        LauncherGui.deleteRecursively(hold);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) return;
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(d).toString()));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.copy(f, to.resolve(from.relativize(f).toString()), StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
