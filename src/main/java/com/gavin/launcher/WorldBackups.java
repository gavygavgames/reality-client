package com.gavin.launcher;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Zip backups of singleplayer worlds in {@code run/backups/<profile folder>/<world>/}, the newest
 * {@link #KEEP} per world. A world is only backed up again after it was played: the zip carries the
 * date of the world's level.dat.
 */
final class WorldBackups {
    private WorldBackups() { }

    static final int KEEP = 3;
    private static final long SPARE_BYTES = 5L << 30;
    private static final long RECENT_MS = 30L * 24 * 3600 * 1000;
    private static final Path ROOT = LauncherGui.ROOT.resolve("backups");
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");

    /** Folder name for a profile's backups; it follows the game folder, so renaming a profile keeps them. */
    static String key(Path gameDir) {
        Path p = gameDir.toAbsolutePath().normalize();
        if (p.getFileName().toString().equals(".minecraft") && p.getParent() != null) p = p.getParent();
        return Config.safeFolder(p.getFileName().toString());
    }

    private static Path folder(Path gameDir) { return ROOT.resolve(key(gameDir)); }

    /** This world's backups, newest first. */
    static List<Path> list(Path gameDir, String world) {
        return zips(folder(gameDir).resolve(world));
    }

    /** The backups in this folder, newest first. */
    static List<Path> zips(Path dir) {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".zip")).sorted(Comparator.reverseOrder()).toList();
        } catch (IOException e) { return List.of(); }
    }

    /** Worlds that have backups, including ones that were deleted. */
    static List<String> worlds(Path gameDir) {
        if (!Files.isDirectory(folder(gameDir))) return List.of();
        try (Stream<Path> s = Files.list(folder(gameDir))) {
            return s.map(p -> p.getFileName().toString()).filter(w -> !list(gameDir, w).isEmpty()).sorted().toList();
        } catch (IOException e) { return List.of(); }
    }

    /** Backs up every world that changed since its last backup; with recentOnly, only worlds played in the last 30 days. */
    static void backupChanged(Path gameDir, boolean recentOnly) throws InterruptedException {
        Path saves = gameDir.resolve("saves");
        if (!Files.isDirectory(saves)) return;
        List<Path> worlds;
        try (Stream<Path> s = Files.list(saves)) { worlds = s.filter(w -> Files.isRegularFile(w.resolve("level.dat"))).toList(); }
        catch (IOException e) { return; }
        for (Path w : worlds) {
            if (Thread.interrupted()) throw new InterruptedException();
            backupIfChanged(gameDir, w, recentOnly);
        }
    }

    private static synchronized void backupIfChanged(Path gameDir, Path world, boolean recentOnly) {
        try {
            FileTime played = Files.getLastModifiedTime(world.resolve("level.dat"));
            if (recentOnly && played.toMillis() < System.currentTimeMillis() - RECENT_MS) return;
            List<Path> have = list(gameDir, world.getFileName().toString());
            if (!changedSince(world, have)) return;
            if (inUse(world)) return;
            System.out.println("  backing up world " + world.getFileName());
            backup(gameDir, world);
        } catch (IOException e) {
            System.out.println("  (couldn't back up " + world.getFileName() + ": " + e.getMessage() + ")");
        }
    }

    /** True while a game has this world open. */
    static boolean inUse(Path world) {
        Path lock = world.resolve("session.lock");
        if (!Files.exists(lock)) return false;
        try (RandomAccessFile f = new RandomAccessFile(lock.toFile(), "rw"); var held = f.getChannel().tryLock()) {
            return held == null;
        } catch (IOException e) { return true; }
    }

    static synchronized Path backup(Path gameDir, Path world) throws IOException {
        if (inUse(world)) throw new IOException("the world is open. Close Minecraft first");
        return zip(world, folder(gameDir).resolve(world.getFileName().toString()), KEEP);
    }

    /** Where a hosted server's backups are. */
    static Path serverFolder(Config.Server s) { return ROOT.resolve("server-" + Config.safeFolder(s.folder)); }

    static boolean changedSince(Path world, List<Path> backups) throws IOException {
        return backups.isEmpty() || Math.abs(Files.getLastModifiedTime(backups.get(0)).toMillis()
                - Files.getLastModifiedTime(world.resolve("level.dat")).toMillis()) >= 2000;
    }

    /** Zips a world into this folder and keeps the newest ones. A running server must have saving switched off. */
    static synchronized Path zip(Path world, Path dir, int keep) throws IOException {
        FileTime played = Files.getLastModifiedTime(world.resolve("level.dat"));
        Files.createDirectories(dir);
        if (Files.getFileStore(dir).getUsableSpace() < LauncherGui.dirSize(world) + SPARE_BYTES)
            throw new IOException("the disk is almost full");
        Path part = dir.resolve("backup.part"), zip = dir.resolve(NAME.format(LocalDateTime.now()) + ".zip");
        try {
            try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(part), 1 << 16))) {
                out.setLevel(1);
                Files.walkFileTree(world, new SimpleFileVisitor<>() {
                    @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                        String name = world.relativize(f).toString().replace('\\', '/');
                        if (name.equals("session.lock")) return FileVisitResult.CONTINUE;
                        ZipEntry e = new ZipEntry(name);
                        e.setLastModifiedTime(a.lastModifiedTime());
                        out.putNextEntry(e);
                        Files.copy(f, out);
                        out.closeEntry();
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            Files.move(part, zip);
            Files.setLastModifiedTime(zip, played);
        } finally {
            Files.deleteIfExists(part);
        }
        List<Path> all = zips(dir);
        for (Path old : all.subList(Math.min(keep, all.size()), all.size())) Files.deleteIfExists(old);
        return zip;
    }

    /** Puts a backup back. The world as it is now goes to the Recycle Bin, only after the backup unpacked fine. */
    static synchronized void restore(Path gameDir, String world, Path zip) throws IOException {
        restoreTo(gameDir.resolve("saves").resolve(world), zip);
    }

    static synchronized void restoreTo(Path target, Path zip) throws IOException {
        Path fresh = target.resolveSibling(".restoring");
        if (Files.exists(target) && inUse(target)) throw new IOException("the world is open. Close it first");
        LauncherGui.deleteRecursively(fresh);
        Files.createDirectories(fresh);
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            for (ZipEntry e : Collections.list(zf.entries())) {
                Path out = fresh.resolve(e.getName()).normalize();
                if (!out.startsWith(fresh) || e.isDirectory()) continue;
                Files.createDirectories(out.getParent());
                try (InputStream in = zf.getInputStream(e)) { Files.copy(in, out); }
                if (e.getLastModifiedTime() != null) Files.setLastModifiedTime(out, e.getLastModifiedTime());
            }
            if (!Files.exists(fresh.resolve("level.dat"))) throw new IOException("this backup is damaged");
            Trash.move(target);
            Files.move(fresh, target);
        } finally {
            LauncherGui.deleteRecursively(fresh);
        }
    }
}
