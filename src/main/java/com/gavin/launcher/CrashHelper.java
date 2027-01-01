package com.gavin.launcher;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Reads a crash report or game log and works out which mod most likely caused the problem. */
final class CrashHelper {
    private CrashHelper() { }

    /** Mods everything else builds on: they show up in most crashes without being the cause. */
    private static final Set<String> NEVER_BLAME = Set.of("fabric-api", "fabricloader", "minecraft", "java", "mixinextras");
    private static final Pattern NAMED = Pattern.compile("(?:from mod |provided by ')([a-z0-9_-]+)");
    private static final Pattern MIXIN_CONFIG = Pattern.compile("([a-z0-9_-]+)\\.mixins\\.json");
    private static final Pattern CLASS_NAME = Pattern.compile("\\b((?:[a-z][A-Za-z0-9_]*\\.)+[A-Z][A-Za-z0-9_$]*)");
    private static final Pattern INJECTED = Pattern.compile("\\$[a-z]{3}\\d{3}\\$([a-z0-9_-]+)\\$");

    /** The most likely mod among these enabled jars, or null if the report doesn't point at one. */
    static Path suspect(String report, List<Path> jars) {
        Map<String, Path> byId = new LinkedHashMap<>();
        for (Path j : jars) {
            String id = Mods.modId(j).toLowerCase();
            if (!id.isBlank() && !NEVER_BLAME.contains(id)) byId.put(id, j);
        }
        // The last "Caused by" is where it really went wrong, so read the causes from the bottom up.
        String[] causes = errorPart(report).split("(?m)^Caused by: ");
        for (Pattern p : List.of(NAMED, MIXIN_CONFIG)) {
            for (int i = causes.length - 1; i >= 0; i--) {
                Matcher m = p.matcher(causes[i]);
                while (m.find()) if (byId.containsKey(m.group(1))) return byId.get(m.group(1));
            }
        }
        Map<Path, Set<String>> packages = new LinkedHashMap<>();
        for (Path j : byId.values()) packages.put(j, packagesIn(j));
        for (int i = causes.length - 1; i >= 0; i--) {
            Matcher m = CLASS_NAME.matcher(causes[i]);
            while (m.find()) {
                String pkg = m.group(1).substring(0, m.group(1).lastIndexOf('.'));
                for (var e : packages.entrySet()) if (e.getValue().contains(pkg)) return e.getKey();
            }
        }
        for (int i = causes.length - 1; i >= 0; i--) {
            Matcher m = INJECTED.matcher(causes[i]);
            while (m.find()) if (byId.containsKey(m.group(1))) return byId.get(m.group(1));
        }
        return null;
    }

    /** The error itself, without the long lists of system details and installed mods after it. */
    private static String errorPart(String report) {
        int from = report.indexOf("Description:"), to = report.indexOf("A detailed walkthrough of the error");
        return report.substring(Math.max(0, from), to > from ? to : report.length());
    }

    private static Set<String> packagesIn(Path jar) {
        Set<String> out = new HashSet<>();
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            zf.stream().map(e -> e.getName()).filter(n -> n.endsWith(".class") && n.contains("/"))
                    .forEach(n -> out.add(n.substring(0, n.lastIndexOf('/')).replace('/', '.')));
        } catch (Exception ignored) { }
        return out;
    }

    /** Fabric's own explanation when mods don't fit together ("Install X", "Replace Y"), or null. */
    static String fabricAdvice(String log) {
        int start = log.lastIndexOf("Incompatible mods found!");
        if (start < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (String line : log.substring(start).lines().skip(1).toList()) {
            String t = line.strip();
            if (t.startsWith("at ") || t.startsWith("[")) break;
            if (t.startsWith("- ")) sb.append("• ").append(t.substring(2)).append('\n');
            if (sb.length() > 900) break;
        }
        return sb.isEmpty() ? null : sb.toString().strip();
    }
}
