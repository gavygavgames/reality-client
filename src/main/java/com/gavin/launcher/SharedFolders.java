package com.gavin.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Folders that every profile shares, so you only have ONE copy of each:
 * resource packs, shaders, Litematica schematics and screenshots.
 *
 * <p>The real files live in {@code run/shared/<folder>}. Inside each profile,
 * {@code run/profiles/<name>/<folder>} becomes a link (a Windows "junction") that points
 * at the shared folder, so Minecraft and mods like Litematica still find them in the
 * usual place. Mods, config, worlds and options stay per profile.
 *
 * <p>The first time a profile is linked, anything already in its own folder is moved into
 * the shared one (same-name duplicates are dropped if they're the same size, otherwise
 * kept with the profile name added). If making the link fails, the profile just keeps
 * a normal folder, so nothing breaks.
 */
final class SharedFolders {
    private SharedFolders() { }

    static final Path SHARED = LauncherGui.ROOT.resolve("shared");
    /** Sub-folders shared between profiles (everything else stays per profile). */
    static final List<String> NAMES = List.of("resourcepacks", "shaderpacks", "schematics", "screenshots");

    static Path shared(String name) { return SHARED.resolve(name); }

    static boolean isSharedName(String name) { return NAMES.contains(name); }

    /** Links one profile's shared folders. Safe to call every launch: already-linked folders are skipped. */
    static synchronized void linkProfile(Config.Profile p) {
        if (p == null || p.gameDir == null || p.gameDir.isBlank()) return;
        Path gameDir = LauncherGui.ROOT.resolve(p.gameDir).toAbsolutePath().normalize();
        // Only manage our own profile folders (run/profiles/...), never another launcher's.
        Path profilesRoot = LauncherGui.ROOT.resolve("profiles").toAbsolutePath().normalize();
        if (!gameDir.startsWith(profilesRoot) || gameDir.equals(profilesRoot)) return;
        try { Files.createDirectories(gameDir); } catch (IOException e) { return; }
        for (String name : NAMES) {
            try { linkOne(gameDir.resolve(name), shared(name).toAbsolutePath().normalize(), p.name); }
            catch (Exception ex) { System.out.println("  (couldn't share " + name + " for " + p.name + ": " + ex.getMessage() + ")"); }
        }
    }

    /** Links every profile (runs once at startup, in the background). */
    static void linkAll(Config config) {
        for (Config.Profile p : List.copyOf(config.profiles)) linkProfile(p);
    }

    /** True if {@code dir} already points at the shared folder. */
    static boolean isLinked(Path dir, Path target) {
        try {
            if (!Files.exists(dir)) return false;
            return dir.toRealPath().equals(target.toRealPath());
        } catch (IOException e) {
            return false;
        }
    }

    private static void linkOne(Path dir, Path target, String profileName) throws Exception {
        Files.createDirectories(target);
        if (isLinked(dir, target)) return;

        // Move what's already in the profile's own folder into the shared one.
        if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            List<Path> kids;
            try (Stream<Path> s = Files.list(dir)) { kids = s.toList(); }
            for (Path kid : kids) moveIntoShared(kid, target, profileName);
            try (Stream<Path> s = Files.list(dir)) {
                if (s.findAny().isPresent()) return;     // something couldn't move (in use?) — try again next time
            }
            Files.delete(dir);
        } else if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(dir);                           // a broken old link or a stray file
        }

        if (!makeLink(dir, target)) {
            Files.createDirectories(dir);                // fall back to a normal folder
            System.out.println("  (couldn't link " + dir.getFileName() + " for " + profileName + "; using a normal folder)");
        }
    }

    private static void moveIntoShared(Path kid, Path target, String profileName) {
        String n = kid.getFileName().toString();
        Path dest = target.resolve(n);
        try {
            if (Files.exists(dest)) {
                boolean bothFiles = Files.isRegularFile(kid) && Files.isRegularFile(dest);
                if (bothFiles && Files.size(kid) == Files.size(dest)) {   // same thing twice — keep one
                    Files.delete(kid);
                    return;
                }
                if (Files.isDirectory(kid) && isEmptyDir(kid)) { Files.delete(kid); return; }
                dest = target.resolve(withSuffix(n, " (" + safe(profileName) + ")"));
                for (int i = 2; Files.exists(dest); i++) dest = target.resolve(withSuffix(n, " (" + safe(profileName) + " " + i + ")"));
            }
            Files.move(kid, dest);
        } catch (Exception ex) {
            System.out.println("  (couldn't move " + n + ": " + ex.getMessage() + ")");
        }
    }

    private static boolean isEmptyDir(Path d) throws IOException {
        try (Stream<Path> s = Files.list(d)) { return s.findAny().isEmpty(); }
    }

    private static String safe(String s) { return s == null ? "profile" : s.replaceAll("[\\\\/:*?\"<>|]", "_"); }

    private static String withSuffix(String name, String suffix) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) + suffix + name.substring(dot) : name + suffix;
    }

    /** Windows: a directory junction (needs no admin rights). Elsewhere: a normal symlink. */
    private static boolean makeLink(Path link, Path target) {
        try {
            if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
                Process pr = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                        link.toAbsolutePath().toString(), target.toAbsolutePath().toString())
                        .redirectErrorStream(true).start();
                pr.getInputStream().readAllBytes();
                if (!pr.waitFor(15, TimeUnit.SECONDS)) { pr.destroyForcibly(); return false; }
                return pr.exitValue() == 0 && isLinked(link, target);
            }
            Files.createSymbolicLink(link, target);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }
}
