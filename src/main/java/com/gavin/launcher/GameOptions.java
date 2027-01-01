package com.gavin.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Copies keybinds and video settings from one profile's options.txt to another's; everything else stays. */
final class GameOptions {
    private GameOptions() { }

    private static final Set<String> VIDEO = Set.of("ao", "attackIndicator", "biomeBlendRadius", "bobView", "chunkSectionFadeInTime",
            "cloudRange", "cutoutLeaves", "damageTiltStrength", "darknessEffectScale", "enableVsync", "entityDistanceScaling",
            "entityShadows", "exclusiveFullscreen", "fov", "fovEffectScale", "fullscreen", "gamma", "glintSpeed", "glintStrength",
            "graphicsMode", "graphicsPreset", "guiScale", "improvedTransparency", "inactivityFpsLimit", "maxAnisotropyBit", "maxFps",
            "menuBackgroundBlurriness", "mipmapLevels", "particles", "preferredGraphicsBackend", "prioritizeChunkUpdates",
            "renderClouds", "renderDistance", "screenEffectScale", "simulationDistance", "textureFiltering", "vignette", "weatherRadius");

    /** Returns how many settings were copied. */
    static int copy(Path fromDir, Path toDir, boolean keys, boolean video) throws IOException {
        Path source = fromDir.resolve("options.txt"), target = toDir.resolve("options.txt");
        if (!Files.exists(source)) throw new IOException("that profile has no settings yet. Start it once first");
        Map<String, String> from = read(source), to = Files.exists(target) ? read(target) : new LinkedHashMap<>();
        boolean fresh = to.isEmpty();
        if (fresh && from.containsKey("version")) to.put("version", from.get("version"));
        if (keys && !fresh && numbered(from) != numbered(to))
            throw new IOException("one of these versions is from before 1.13 and saves its keybinds in another way");
        int n = 0;
        for (var e : from.entrySet()) {
            boolean key = e.getKey().startsWith("key_");
            // A video setting the other version doesn't have is left out.
            if (key ? !keys : !(video && VIDEO.contains(e.getKey()) && (fresh || to.containsKey(e.getKey())))) continue;
            to.put(e.getKey(), e.getValue());
            n++;
        }
        List<String> lines = new ArrayList<>();
        to.forEach((k, v) -> lines.add(k + ":" + v));
        Files.createDirectories(toDir);
        Path tmp = toDir.resolve("options.txt.tmp");
        Files.write(tmp, lines);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        return n;
    }

    private static Map<String, String> read(Path file) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file)) {
            int colon = line.indexOf(':');
            if (colon > 0) out.put(line.substring(0, colon), line.substring(colon + 1));
        }
        return out;
    }

    /** Before 1.13, keys were saved as numbers. */
    private static boolean numbered(Map<String, String> options) {
        return options.entrySet().stream().anyMatch(e -> e.getKey().startsWith("key_") && e.getValue().matches("-?\\d+"));
    }
}
