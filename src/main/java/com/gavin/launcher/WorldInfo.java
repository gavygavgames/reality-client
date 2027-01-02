package com.gavin.launcher;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;

/** What a world's level.dat says about it, and copying whole worlds. Unknown parts are "". */
record WorldInfo(String name, String mode, String version) {

    static WorldInfo of(Path world) {
        try {
            Map<?, ?> d = (Map<?, ?>) Nbt.read(world.resolve("level.dat")).get("Data");
            Object hard = d.get("difficulty_settings") instanceof Map<?, ?> s ? s.get("hardcore") : d.get("hardcore");
            int type = d.get("GameType") instanceof Number n ? n.intValue() : -1;
            String mode = hard instanceof Number h && h.intValue() == 1 ? "Hardcore" : switch (type) {
                case 0 -> "Survival"; case 1 -> "Creative"; case 2 -> "Adventure"; case 3 -> "Spectator"; default -> "";
            };
            return new WorldInfo(d.get("LevelName") instanceof String s ? s : "", mode,
                    d.get("Version") instanceof Map<?, ?> v && v.get("Name") instanceof String s ? s : "");
        } catch (Exception unreadable) { return new WorldInfo("", "", ""); }
    }

    /** A warning when this world moves to another Minecraft version, or "" if that's fine. */
    static String versionWarning(Path world, String mcVersion) {
        String from = of(world).version;
        if (from.isEmpty() || from.equals(mcVersion)) return "";
        return "\n\nThis world was last played in " + from + ". Minecraft " + mcVersion + (FabricVersion.compare(from, mcVersion) > 0
                ? " is older and can't open it properly." : " will update it, and it can't go back after that.");
    }

    /** Copies a closed world. The copy only gets its real name once everything is there. */
    static void copy(Path from, Path to) throws IOException {
        if (WorldBackups.inUse(from)) throw new IOException("the world is open. Close Minecraft or the server first");
        if (Files.exists(to)) throw new IOException("there already is a world there");
        Files.createDirectories(to.getParent());
        if (Files.getFileStore(to.getParent()).getUsableSpace() < LauncherGui.dirSize(from) + (1L << 30)) throw new IOException("the disk is almost full");
        Path part = to.resolveSibling(".copying-" + to.getFileName());
        LauncherGui.deleteRecursively(part);
        try {
            Files.walkFileTree(from, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                    Files.createDirectories(part.resolve(from.relativize(d).toString()));
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                    if (!f.getFileName().toString().equals("session.lock"))
                        Files.copy(f, part.resolve(from.relativize(f).toString()), StandardCopyOption.COPY_ATTRIBUTES);
                    return FileVisitResult.CONTINUE;
                }
            });
            Files.move(part, to);
        } finally { LauncherGui.deleteRecursively(part); }
    }

    /** Gives a stopped server a copy of this world. The world it had stays next to it as "old world". */
    static void giveToServer(Path world, Path serverDir) throws IOException {
        Path target = ServerProps.world(serverDir), fresh = free(serverDir, "new world"), kept = free(serverDir, "old " + target.getFileName());
        if (WorldBackups.inUse(target)) throw new IOException("the server is still running");
        copy(world, fresh);
        boolean had = Files.exists(target);
        if (had) Files.move(target, kept);
        try { Files.move(fresh, target); }
        catch (IOException e) {
            if (had) Files.move(kept, target);
            throw e;
        }
        String mode = of(target).mode.toLowerCase();       // or the server would turn a creative world into survival
        if (List.of("survival", "creative", "adventure", "spectator").contains(mode)) ServerProps.put(serverDir, Map.of("gamemode", () -> mode));
    }

    /** A folder with this name that isn't used yet. */
    static Path free(Path parent, String name) {
        String base = Config.safeFolder(name);
        Path p = parent.resolve(base);
        for (int i = 2; Files.exists(p); i++) p = parent.resolve(base + " " + i);
        return p;
    }
}
