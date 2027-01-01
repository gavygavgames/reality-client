package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Keeps a Fabric profile's {@code mods/} folder runnable: makes sure Fabric API is
 * always present, then reads each installed mod's declared dependencies and pulls
 * any that are missing from Modrinth (the standard mod host). Best-effort -- if a
 * dependency can't be found it's logged and the launch continues.
 */
public final class Mods {

    private static final Gson GSON = new Gson();
    private static final String API = "https://api.modrinth.com/v2";

    /** Dependency ids Fabric/Minecraft provide themselves -- never downloaded. */
    private static final Set<String> BUILTIN = Set.of(
            "minecraft", "java", "fabricloader", "fabric_loader", "mixinextras");

    public static void ensureDependencies(Path modsDir, String mcVersion) {
        try {
            Files.createDirectories(modsDir);

            Set<String> present = new HashSet<>();     // mod ids already in the folder
            List<String> needed = new ArrayList<>();   // dependency ids to satisfy
            scanInstalled(modsDir, present, needed);

            Deque<String> queue = new ArrayDeque<>();
            queue.add("fabric-api");                   // always
            queue.addAll(needed);

            Set<String> handled = new HashSet<>(), nested = null;
            while (!queue.isEmpty()) {
                String raw = queue.poll();
                String id = normalize(raw);
                if (id == null || id.isBlank() || !handled.add(id)) continue;
                if (BUILTIN.contains(id) || present.contains(id)) continue;
                // Fabric API sub-modules (fabric-*-vN, fabric-api-base, …) ship inside the single
                // fabric-api jar we always ensure — never separate Modrinth projects. Skipping them
                // avoids ~a dozen failing API lookups on every launch.
                if (id.startsWith("fabric-") && !id.equals("fabric-api")) continue;

                if (nested == null) nested = allNestedIds(modsDir);
                if (nested.contains(id)) continue;     // packed inside another mod

                Resolved r = resolve(id, mcVersion);
                if (r == null) {
                    System.out.println("  (couldn't find dependency \"" + raw + "\" for " + mcVersion + ")");
                    continue;
                }
                Path dest = modsDir.resolve(r.filename);
                if (Files.exists(dest)) {
                    present.add(id);
                } else {
                    System.out.println("  + " + r.filename);
                    Launcher.download(r.url, dest, null);
                    present.add(id);
                }
                queue.addAll(r.requiredDeps);          // transitive deps (by Modrinth project id)
            }
        } catch (Exception e) {
            System.out.println("(dependency check skipped: " + e.getMessage() + ")");
        }
    }

    // ------------------------------------------------- scan installed jars

    private static void scanInstalled(Path modsDir, Set<String> present, List<String> needed) {
        try (Stream<Path> s = Files.list(modsDir)) {
            s.filter(p -> p.getFileName().toString().endsWith(".jar")).forEach(jar -> {
                JsonObject mod = readModJson(jar);
                if (mod == null) return;
                if (mod.has("id")) present.add(mod.get("id").getAsString().toLowerCase());
                if (mod.has("provides") && mod.get("provides").isJsonArray()) {
                    for (JsonElement e : mod.getAsJsonArray("provides")) present.add(e.getAsString().toLowerCase());
                }
                if (mod.has("depends") && mod.get("depends").isJsonObject()) {
                    for (String dep : mod.getAsJsonObject("depends").keySet()) needed.add(dep);
                }
            });
        } catch (Exception ignored) { }
    }

    /** A friendly "Name version" read from the jar, or the filename if it isn't a Fabric mod. */
    public static String displayName(Path jar) {
        JsonObject m = readModJson(jar);
        if (m == null) return stripExt(jar.getFileName().toString());
        String name = m.has("name") ? m.get("name").getAsString()
                    : m.has("id") ? m.get("id").getAsString()
                    : stripExt(jar.getFileName().toString());
        String ver = m.has("version") ? "  " + m.get("version").getAsString() : "";
        return name + ver;
    }

    private static String stripExt(String n) {
        return n.replace(".jar.disabled", "").replace(".jar", "");
    }

    /** Whether the jar says it works on this Minecraft version. */
    static boolean isFor(Path jar, String mcVersion) {
        JsonObject m = readModJson(jar);
        if (m == null) return false;
        JsonElement mc = rules(m, "depends").get("minecraft");
        return mc == null || FabricVersion.matches(mcVersion, mc);
    }

    /** The mod's fabric id, or "" if it isn't a Fabric mod. */
    public static String modId(Path jar) {
        JsonObject m = readModJson(jar);
        return (m != null && m.has("id")) ? m.get("id").getAsString() : "";
    }

    /** The mod's display name (no version), or the filename if it isn't a Fabric mod. */
    public static String modName(Path jar) {
        JsonObject m = readModJson(jar);
        if (m == null) return stripExt(jar.getFileName().toString());
        if (m.has("name")) return m.get("name").getAsString();
        if (m.has("id")) return m.get("id").getAsString();
        return stripExt(jar.getFileName().toString());
    }

    /** The mod's declared version, or "". */
    public static String modVersion(Path jar) {
        JsonObject m = readModJson(jar);
        return (m != null && m.has("version")) ? m.get("version").getAsString() : "";
    }

    /** The mod's author(s) joined with commas, or "". */
    public static String modAuthor(Path jar) {
        JsonObject m = readModJson(jar);
        if (m == null || !m.has("authors") || !m.get("authors").isJsonArray()) return "";
        List<String> names = new ArrayList<>();
        for (JsonElement e : m.getAsJsonArray("authors")) {
            if (e.isJsonPrimitive()) names.add(e.getAsString());
            else if (e.isJsonObject() && e.getAsJsonObject().has("name"))
                names.add(e.getAsJsonObject().get("name").getAsString());
        }
        return String.join(", ", names);
    }

    /** "Modrinth" if the jar's metadata links to modrinth.com, else "Custom". */
    public static String modSource(Path jar) {
        JsonObject m = readModJson(jar);
        if (m != null && m.has("contact") && m.get("contact").isJsonObject()) {
            JsonObject c = m.getAsJsonObject("contact");
            for (String k : c.keySet()) {
                try { if (c.get(k).getAsString().toLowerCase().contains("modrinth.com")) return "Modrinth"; }
                catch (Exception ignored) { }
            }
        }
        return "Custom";
    }

    enum UpdateState { UPDATED, UP_TO_DATE, NOT_ON_MODRINTH, HELD_BACK, FAILED }

    /** What happened to one mod: detail is the new filename, or why it wasn't updated. */
    record UpdateResult(UpdateState state, String detail) { }

    /** One installed jar and, while a newer version is planned for it, that downloaded version. */
    private static final class Plan {
        Path jar, fresh, dest;
        JsonObject old, next;
        boolean enabled;
        UpdateResult result;
        JsonObject current() { return next != null ? next : old; }
        void drop(String why) { next = null; result = new UpdateResult(UpdateState.HELD_BACK, why); }
    }

    /**
     * Updates these mods from Modrinth. A mod is recognised by the exact file (its hash), never by
     * its name or id, so a home-made mod can't be swapped for someone else's mod with the same id.
     * All new versions are checked together first; the ones that wouldn't work with the rest of the
     * folder (new Sodium with an older Iris) stay on their old version.
     */
    static java.util.Map<Path, UpdateResult> updateMods(List<Path> jars, Path modsDir, String mcVersion) throws Exception {
        List<Plan> folder = new ArrayList<>();
        try (Stream<Path> s = Files.list(modsDir)) {
            for (Path p : s.sorted().toList()) {
                String n = p.getFileName().toString();
                if (!n.endsWith(".jar") && !n.endsWith(".jar.disabled")) continue;
                Plan plan = new Plan();
                plan.jar = p; plan.old = readModJson(p); plan.enabled = n.endsWith(".jar");
                folder.add(plan);
            }
        }
        try {
            Set<Path> targets = java.util.concurrent.ConcurrentHashMap.newKeySet();
            Launcher.together(6, folder.stream().filter(p -> jars.contains(p.jar)).map(p -> (java.util.concurrent.Callable<?>) () -> {
                try { findUpdate(p, modsDir, mcVersion, targets); }
                catch (InterruptedException stopped) { throw stopped; }
                catch (Exception ex) { p.next = null; p.result = new UpdateResult(UpdateState.FAILED, ex.getMessage()); }
                return null;
            }).toList(), n -> { });
            holdBackClashes(folder, mcVersion);
            List<Plan> updates = folder.stream().filter(p -> p.next != null).toList();
            swapJars(updates);
            keepForUndo(updates, modsDir);
        } finally {
            for (Plan p : folder) if (p.fresh != null) Files.deleteIfExists(p.fresh);
        }
        java.util.Map<Path, UpdateResult> out = new java.util.LinkedHashMap<>();
        for (Plan p : folder) if (p.result != null) out.put(p.jar, p.result);
        return out;
    }

    /** A newer version on Modrinth for one installed jar. */
    record Available(Path jar, String newVersion) { }

    /** Which of these jars have a newer version, asked in one go. Nothing is downloaded. */
    static List<Available> findUpdates(List<Path> jars, String mcVersion) throws Exception {
        java.util.Map<Path, String> hashes = new java.util.LinkedHashMap<>();
        for (Path p : jars) hashes.put(p, Launcher.sha1(p));
        JsonObject ask = new JsonObject();
        ask.add("hashes", GSON.toJsonTree(new HashSet<>(hashes.values())));
        ask.addProperty("algorithm", "sha1");
        ask.add("loaders", GSON.toJsonTree(List.of("fabric")));
        ask.add("game_versions", GSON.toJsonTree(List.of(mcVersion)));
        String res = Launcher.postJson(API + "/version_files/update", ask.toString());
        JsonObject found = res == null ? new JsonObject() : GSON.fromJson(res, JsonObject.class);
        List<Available> out = new ArrayList<>();
        for (var e : hashes.entrySet()) {
            if (!found.has(e.getValue())) continue;
            JsonObject version = found.getAsJsonObject(e.getValue()), file = primaryFile(version);
            if (file == null || file.getAsJsonObject("hashes").get("sha1").getAsString().equals(e.getValue())) continue;
            out.add(new Available(e.getKey(), version.get("version_number").getAsString()));
        }
        return out;
    }

    static List<Path> enabledJars(Path modsDir) {
        try (Stream<Path> s = Files.list(modsDir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList();
        } catch (Exception e) { return List.of(); }
    }

    /** Names of the enabled mods that stop working without this one. */
    static List<String> neededBy(Path jar, Path modsDir) { return neededBy(List.of(jar), modsDir); }

    /** Names of the other enabled mods that stop working without these. */
    static List<String> neededBy(List<Path> jars, Path modsDir) {
        Set<String> ids = new HashSet<>();
        for (Path jar : jars) {
            JsonObject m = readModJson(jar);
            if (m != null && m.has("id")) ids.addAll(idsOf(m));
        }
        List<Path> others = enabledJars(modsDir).stream().filter(p -> !jars.contains(p)).toList();
        for (Path p : others) {      // another copy still provides it
            JsonObject o = readModJson(p);
            if (o != null && o.has("id")) ids.removeAll(idsOf(o));
        }
        List<String> out = new ArrayList<>();
        for (Path p : others) {
            JsonObject o = readModJson(p);
            if (o != null && ids.stream().anyMatch(rules(o, "depends")::has)) out.add(modName(p));
        }
        return out;
    }

    /** Asks Modrinth about this exact file and downloads the newer version, if there is one, next to it. */
    private static void findUpdate(Plan p, Path modsDir, String mcVersion, Set<Path> targets) throws Exception {
        String hash = Launcher.sha1(p.jar);
        String body = "{\"loaders\":[\"fabric\"],\"game_versions\":[" + GSON.toJson(mcVersion) + "]}";
        String res = Launcher.postJson(API + "/version_file/" + hash + "/update?algorithm=sha1", body);
        if (res == null) { p.result = new UpdateResult(UpdateState.NOT_ON_MODRINTH, ""); return; }

        p.result = new UpdateResult(UpdateState.UP_TO_DATE, "");
        JsonObject file = primaryFile(GSON.fromJson(res, JsonObject.class));
        if (file == null) return;
        String newHash = file.getAsJsonObject("hashes").get("sha1").getAsString();
        String filename = Path.of(file.get("filename").getAsString()).getFileName().toString();
        p.dest = modsDir.resolve(p.enabled ? filename : filename + ".disabled");
        if (newHash.equals(hash) || (Files.exists(p.dest) && !p.dest.equals(p.jar)) || !targets.add(p.dest)) return;

        p.fresh = Files.createTempFile(modsDir, "update", ".part");
        Files.write(p.fresh, Launcher.getBytes(file.get("url").getAsString()));
        if (!Launcher.sha1(p.fresh).equals(newHash)) throw new java.io.IOException("the download was damaged, try again");
        p.next = readModJson(p.fresh);
        if (p.next == null || !p.next.has("id") || !p.next.has("version")) { p.drop("the new file isn't a Fabric mod"); return; }
        JsonElement mc = rules(p.next, "depends").get("minecraft");
        if (mc != null && !FabricVersion.matches(mcVersion, mc)) { p.drop("the new version isn't for Minecraft " + mcVersion); return; }
        p.result = new UpdateResult(UpdateState.UPDATED, filename);
    }

    /** Drops planned updates one at a time until the enabled mods that are left all accept each other. */
    private static void holdBackClashes(List<Plan> folder, String mcVersion) {
        List<Plan> on = folder.stream().filter(p -> p.enabled && p.old != null && p.old.has("id") && p.old.has("version")).toList();
        while (dropOneClash(on, mcVersion)) { }
    }

    private static boolean dropOneClash(List<Plan> on, String mcVersion) {
        java.util.Map<String, List<Plan>> byId = new java.util.HashMap<>();
        for (Plan p : on) for (String id : idsOf(p.current())) byId.computeIfAbsent(id, k -> new ArrayList<>()).add(p);

        for (Plan p : on) {
            for (var rule : rules(p.current(), "breaks").entrySet()) {
                List<Plan> others = byId.getOrDefault(rule.getKey(), List.of());
                if (others.isEmpty() || others.contains(p)) continue;
                if (others.stream().allMatch(o -> FabricVersion.matches(versionOf(o), rule.getValue()))
                        && dropEither(p, others)) return true;
            }
            for (var rule : rules(p.current(), "depends").entrySet()) {
                String id = rule.getKey();
                if (BUILTIN.contains(id) || id.startsWith("fabric-") || id.equals("fabric")) continue;
                List<Plan> others = byId.getOrDefault(id, List.of());
                if (!others.isEmpty()) {
                    if (others.stream().noneMatch(o -> FabricVersion.matches(versionOf(o), rule.getValue()))
                            && dropEither(p, others)) return true;
                    continue;
                }
                // Nobody provides it any more: either an update renamed itself, or a new version wants a mod you don't have.
                for (Plan o : on) if (o != p && o.next != null && idsOf(o.old).contains(id)) {
                    o.drop("your " + nameOf(p) + " still needs the old version");
                    return true;
                }
                if (p.next != null && !nestedIds(p.fresh).contains(id) && bySlug(id, mcVersion) == null) {
                    p.drop("the new version needs another mod you don't have (" + id + ")");
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean dropEither(Plan p, List<Plan> others) {
        if (p.next != null) { p.drop("the new version doesn't work with your " + nameOf(others.get(0))); return true; }
        for (Plan o : others) if (o.next != null) { o.drop("the new version doesn't work with your " + nameOf(p)); return true; }
        return false;
    }

    /** Puts the new jars in place. If any old jar is in use by a running game, nothing changes. */
    private static void swapJars(List<Plan> updates) throws java.io.IOException {
        List<Plan> moved = new ArrayList<>();
        try {
            for (Plan p : updates) {
                Files.move(p.jar, aside(p), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                moved.add(p);
            }
            for (Plan p : updates) Files.move(p.fresh, p.dest);
        } catch (java.io.IOException e) {
            for (Plan p : moved) {
                if (!Files.exists(p.fresh)) Files.deleteIfExists(p.dest);
                Files.move(aside(p), p.jar);
            }
            throw new java.io.IOException("a mod file is in use. Close Minecraft and try again");
        }
    }

    private static Path lastUpdate(Path modsDir) { return modsDir.resolveSibling(".last-mod-update"); }

    /** Keeps the replaced jars of the newest update next to the mods folder, with a list of what replaced what. */
    private static void keepForUndo(List<Plan> updates, Path modsDir) throws java.io.IOException {
        if (updates.isEmpty()) return;
        Path keep = lastUpdate(modsDir);
        LauncherGui.deleteRecursively(keep);
        Files.createDirectories(keep);
        List<String> list = new ArrayList<>();
        for (Plan p : updates) {
            Files.move(aside(p), keep.resolve(p.jar.getFileName().toString()));
            list.add(p.jar.getFileName() + "\t" + p.dest.getFileName());
        }
        Files.write(keep.resolve("list.txt"), list);
    }

    /** How many mods the last update changed, or 0 if there is nothing to undo. */
    static int undoableUpdates(Path modsDir) {
        try { return Files.readAllLines(lastUpdate(modsDir).resolve("list.txt")).size(); } catch (Exception none) { return 0; }
    }

    /** Puts the jars from before the last update back. Mods that were removed since then stay removed. */
    static int undoLastUpdate(Path modsDir) throws java.io.IOException {
        Path keep = lastUpdate(modsDir);
        int n = 0;
        List<String> left = new ArrayList<>(Files.readAllLines(keep.resolve("list.txt")));
        for (String line : List.copyOf(left)) {
            String[] names = line.split("\t");
            Path old = keep.resolve(names[0]), now = modsDir.resolve(names[1]), off = modsDir.resolve(names[1] + ".disabled");
            boolean disabledSince = !Files.exists(now) && Files.exists(off);
            Path current = disabledSince ? off : now;
            if (Files.exists(old) && Files.exists(current)) {
                try { Files.delete(current); }
                catch (java.io.IOException inUse) { throw new java.io.IOException("a mod file is in use. Close Minecraft and try again"); }
                Files.move(old, modsDir.resolve(disabledSince ? names[0] + ".disabled" : names[0]));
                n++;
            }
            left.remove(line);
            Files.write(keep.resolve("list.txt"), left);
        }
        LauncherGui.deleteRecursively(keep);
        return n;
    }

    private static Path aside(Plan p) { return p.jar.resolveSibling(p.jar.getFileName() + ".old"); }

    private static String versionOf(Plan p) { return p.current().get("version").getAsString(); }

    private static String nameOf(Plan p) { return p.old.has("name") ? p.old.get("name").getAsString() : p.old.get("id").getAsString(); }

    private static JsonObject rules(JsonObject mod, String key) {
        return mod.has(key) && mod.get(key).isJsonObject() ? mod.getAsJsonObject(key) : new JsonObject();
    }

    private static Set<String> idsOf(JsonObject mod) {
        Set<String> ids = new HashSet<>();
        ids.add(mod.get("id").getAsString());
        if (mod.has("provides") && mod.get("provides").isJsonArray())
            for (JsonElement e : mod.getAsJsonArray("provides")) ids.add(e.getAsString());
        return ids;
    }

    private static Set<String> allNestedIds(Path modsDir) throws Exception {
        List<Path> jars;
        try (Stream<Path> s = Files.list(modsDir)) { jars = s.filter(p -> p.getFileName().toString().endsWith(".jar")).toList(); }
        Set<String> ids = java.util.concurrent.ConcurrentHashMap.newKeySet();
        jars.parallelStream().forEach(j -> nestedIds(j).forEach(id -> ids.add(id.toLowerCase())));
        return ids;
    }

    /** Ids of the mods packed inside this jar. */
    private static Set<String> nestedIds(Path jar) {
        Set<String> ids = new HashSet<>();
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            for (ZipEntry e : zf.stream().filter(x -> x.getName().endsWith(".jar")).toList()) {
                try (var in = new java.util.zip.ZipInputStream(zf.getInputStream(e))) {
                    for (ZipEntry n; (n = in.getNextEntry()) != null; ) {
                        if (!n.getName().equals("fabric.mod.json")) continue;
                        ids.addAll(idsOf(GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class)));
                        break;
                    }
                }
            }
        } catch (Exception ignored) { }
        return ids;
    }

    /** The main download of a Modrinth version (not its sources jar or signature). */
    private static JsonObject primaryFile(JsonObject version) {
        JsonArray files = version.getAsJsonArray("files");
        for (JsonElement e : files) {
            JsonObject f = e.getAsJsonObject();
            if (f.has("primary") && f.get("primary").getAsBoolean()) return f;
        }
        return files.isEmpty() ? null : files.get(0).getAsJsonObject();
    }

    /** The mod's own icon image (from its fabric.mod.json "icon"), or null. */
    public static java.awt.image.BufferedImage iconImage(Path jar) {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry mj = zf.getEntry("fabric.mod.json");
            if (mj == null) return null;
            JsonObject mod;
            try (InputStream in = zf.getInputStream(mj)) {
                mod = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
            }
            if (mod == null || !mod.has("icon") || mod.get("icon").isJsonNull()) return null;
            JsonElement ic = mod.get("icon");
            String iconPath;
            if (ic.isJsonPrimitive()) iconPath = ic.getAsString();
            else if (ic.isJsonObject() && ic.getAsJsonObject().size() > 0)
                iconPath = ic.getAsJsonObject().entrySet().iterator().next().getValue().getAsString();
            else return null;
            ZipEntry ie = zf.getEntry(iconPath);
            if (ie == null) return null;
            try (InputStream in = zf.getInputStream(ie)) {
                return javax.imageio.ImageIO.read(in);
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Cache of parsed fabric.mod.json keyed by jar path + last-modified, so the Content tab
     *  (which reads id/name/version/author/source per mod) opens each jar once, not ~5×. */
    private static final java.util.Map<String, JsonObject> MOD_JSON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static JsonObject readModJson(Path jar) {
        try {
            String key = jar.toString() + "|" + Files.getLastModifiedTime(jar).toMillis();
            JsonObject cached = MOD_JSON_CACHE.get(key);
            if (cached != null) return cached;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                ZipEntry e = zf.getEntry("fabric.mod.json");
                if (e == null) return null;
                try (InputStream in = zf.getInputStream(e)) {
                    JsonObject o = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
                    if (o != null) MOD_JSON_CACHE.put(key, o);
                    return o;
                }
            }
        } catch (Exception ex) {
            return null;
        }
    }

    // ------------------------------------------------- Modrinth browse / install

    /** One search result from Modrinth. */
    public static final class Result {
        public String slug, title, description, author, categories, iconUrl = "";
        public long downloads;
    }

    /** Total hits reported by the most recent {@link #search} call (for pagination). */
    public static volatile int lastTotalHits = 0;

    /** A project's full description and its pictures. */
    record Page(String body, List<String> pictures) { }

    static Page page(String slug) throws Exception {
        JsonObject p = GSON.fromJson(Launcher.getString(API + "/project/" + enc(slug)), JsonObject.class);
        List<String> pictures = new ArrayList<>();
        if (p.has("gallery") && p.get("gallery").isJsonArray())
            for (JsonElement e : p.getAsJsonArray("gallery")) {
                JsonObject g = e.getAsJsonObject();
                pictures.add(g.get(g.has("raw_url") && !g.get("raw_url").isJsonNull() ? "raw_url" : "url").getAsString());
            }
        return new Page(p.get("body").getAsString(), pictures);
    }

    /** Downloads the newest file of a project; Minecraft version and loader may be null for "any". */
    static void downloadNewest(String slug, String mcVersion, String loader, Path dest) throws Exception {
        JsonObject file = newestFile(slug, mcVersion, loader);
        Files.deleteIfExists(dest);
        Launcher.download(file.get("url").getAsString(), dest, file.getAsJsonObject("hashes").get("sha1").getAsString());
    }

    /** Downloads the newest version of a resource pack or shader into this folder and returns its filename. */
    static String installPack(String slug, Path dir, String mcVersion) throws Exception {
        JsonObject file = newestFile(slug, mcVersion, null);
        String name = Path.of(file.get("filename").getAsString()).getFileName().toString();
        Launcher.download(file.get("url").getAsString(), dir.resolve(name), file.getAsJsonObject("hashes").get("sha1").getAsString());
        return name;
    }

    private static JsonObject newestFile(String slug, String mcVersion, String loader) throws Exception {
        String url = API + "/project/" + enc(slug) + "/version?" + (loader == null ? "" : "loaders=" + enc("[\"" + loader + "\"]") + "&")
                + (mcVersion == null ? "" : "game_versions=" + enc("[\"" + mcVersion + "\"]"));
        JsonArray versions = GSON.fromJson(Launcher.getString(url), JsonArray.class);
        JsonObject file = versions == null || versions.isEmpty() ? null : primaryFile(versions.get(0).getAsJsonObject());
        if (file == null) throw new java.io.IOException("it has no version for " + (mcVersion != null ? "Minecraft " + mcVersion : "Fabric"));
        return file;
    }

    /**
     * Search Modrinth. {@code type} is mod, resourcepack, shader or modpack, and {@code mcVersion} hides what
     * wouldn't run on it (null = any). {@code category} filters by a Modrinth category tag
     * (e.g. "optimization", "utility", "adventure"); {@code environment} is "client" or "server";
     * {@code offset} pages the results (20 per page). Nulls/blanks disable that filter.
     */
    public static List<Result> search(String query, String type, String mcVersion, String category, String environment, int offset) throws Exception {
        List<String> groups = new ArrayList<>();
        groups.add("[\"project_type:" + type + "\"]");
        if (type.startsWith("mod")) groups.add("[\"categories:fabric\"]");
        if (mcVersion != null) groups.add("[\"versions:" + mcVersion + "\"]");
        if (category != null && !category.isBlank())
            groups.add("[\"categories:" + category.toLowerCase() + "\"]");
        if ("client".equalsIgnoreCase(environment)) groups.add("[\"client_side:required\"]");
        else if ("server".equalsIgnoreCase(environment)) groups.add("[\"server_side:required\"]");
        String facets = "[" + String.join(",", groups) + "]";
        String url = API + "/search?limit=20&offset=" + Math.max(0, offset)
                + "&index=relevance&query=" + enc(query) + "&facets=" + enc(facets);
        JsonObject res = GSON.fromJson(Launcher.getString(url), JsonObject.class);
        List<Result> out = new ArrayList<>();
        if (res != null && res.has("hits")) {
            lastTotalHits = res.has("total_hits") ? res.get("total_hits").getAsInt() : 0;
            for (JsonElement e : res.getAsJsonArray("hits")) {
                JsonObject h = e.getAsJsonObject();
                Result r = new Result();
                r.slug = h.get("slug").getAsString();
                r.title = h.get("title").getAsString();
                r.description = h.has("description") ? h.get("description").getAsString() : "";
                r.author = h.has("author") ? h.get("author").getAsString() : "";
                r.downloads = h.has("downloads") ? h.get("downloads").getAsLong() : 0;
                r.iconUrl = h.has("icon_url") && !h.get("icon_url").isJsonNull() ? h.get("icon_url").getAsString() : "";
                if (h.has("categories") && h.get("categories").isJsonArray()) {
                    List<String> cats = new ArrayList<>();
                    for (JsonElement ce : h.getAsJsonArray("categories")) cats.add(ce.getAsString());
                    r.categories = String.join(", ", cats);
                } else r.categories = "";
                out.add(r);
            }
        }
        return out;
    }

    /** The performance mods installed by the "Optimized" option. */
    public static final String[] OPTIMIZATION = {
            "sodium", "lithium", "ferrite-core", "entityculling", "immediatelyfast", "modernfix"
    };

    /** Download the optimization pack (+ its deps) into modsDir for this MC version.
     *  Skips any perf mod already installed so re-running never creates a duplicate
     *  (two Sodiums = a crash). Returns how many were newly added. */
    public static int installOptimizationPack(Path modsDir, String mcVersion) throws Exception {
        Files.createDirectories(modsDir);
        Set<String> present = new HashSet<>();
        List<String> needed = new ArrayList<>();
        scanInstalled(modsDir, present, needed);
        List<String> missing = java.util.Arrays.stream(OPTIMIZATION).filter(s -> !present.contains(s) && !present.contains(s.replace("-", ""))).toList();
        int added = installMods(missing, modsDir, mcVersion);
        ensureDependencies(modsDir, mcVersion);
        return added;
    }

    /** Downloads several Modrinth mods at a time. Returns how many worked; the others are named in the log. */
    static int installMods(List<String> slugs, Path modsDir, String mcVersion) throws Exception {
        var added = new java.util.concurrent.atomic.AtomicInteger();
        Launcher.together(6, slugs.stream().map(slug -> (java.util.concurrent.Callable<?>) () -> {
            try { System.out.println("  + " + installMod(slug, modsDir, mcVersion)); added.incrementAndGet(); }
            catch (InterruptedException stopped) { throw stopped; }
            catch (Exception ex) { System.out.println("  (skipped " + slug + ": " + ex.getMessage() + ")"); }
            return null;
        }).toList(), n -> { });
        return added.get();
    }

    /** Download a Modrinth mod (by slug) for this MC version into modsDir. Returns the filename. */
    public static String installMod(String slug, Path modsDir, String mcVersion) throws Exception {
        Resolved r = bySlug(slug, mcVersion);
        if (r == null) throw new RuntimeException("No " + mcVersion + " Fabric build found for \"" + slug + "\"");
        Files.createDirectories(modsDir);
        Path dest = modsDir.resolve(r.filename);
        Launcher.download(r.url, dest, null);
        return r.filename;
    }

    // ------------------------------------------------- Modrinth resolution

    private static final class Resolved {
        String url, filename;
        List<String> requiredDeps = new ArrayList<>();
    }

    /** "fabric" is the old alias for Fabric API; everything else lower-cased. */
    private static String normalize(String id) {
        if (id == null) return null;
        id = id.toLowerCase().trim();
        return id.equals("fabric") ? "fabric-api" : id;
    }

    private static Resolved resolve(String id, String mc) {
        // try the id as a slug, then the id with any trailing digits dropped (cloth-config2 -> cloth-config)
        for (String slug : new String[]{id, id.replaceAll("\\d+$", "")}) {
            Resolved r = bySlug(slug, mc);
            if (r != null) return r;
        }
        // last resort: Modrinth search
        try {
            String url = API + "/search?limit=1&query=" + enc(id)
                    + "&facets=" + enc("[[\"project_type:mod\"]]");
            JsonObject res = GSON.fromJson(Launcher.getString(url), JsonObject.class);
            JsonArray hits = res.getAsJsonArray("hits");
            if (hits != null && hits.size() > 0) {
                String slug = hits.get(0).getAsJsonObject().get("slug").getAsString();
                return bySlug(slug, mc);
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static Resolved bySlug(String slug, String mc) {
        try {
            String url = API + "/project/" + enc(slug) + "/version"
                    + "?loaders=" + enc("[\"fabric\"]")
                    + "&game_versions=" + enc("[\"" + mc + "\"]");
            JsonArray versions = GSON.fromJson(Launcher.getString(url), JsonArray.class);
            if (versions == null || versions.isEmpty()) return null;

            JsonObject ver = versions.get(0).getAsJsonObject(); // newest compatible
            JsonArray files = ver.getAsJsonArray("files");
            JsonObject file = null;
            for (JsonElement fe : files) {
                JsonObject f = fe.getAsJsonObject();
                if (f.has("primary") && f.get("primary").getAsBoolean()) { file = f; break; }
            }
            if (file == null && !files.isEmpty()) file = files.get(0).getAsJsonObject();
            if (file == null) return null;

            Resolved r = new Resolved();
            r.url = file.get("url").getAsString();
            r.filename = file.get("filename").getAsString();
            if (ver.has("dependencies")) {
                for (JsonElement de : ver.getAsJsonArray("dependencies")) {
                    JsonObject d = de.getAsJsonObject();
                    boolean required = d.has("dependency_type")
                            && "required".equals(d.get("dependency_type").getAsString());
                    if (required && d.has("project_id") && !d.get("project_id").isJsonNull()) {
                        r.requiredDeps.add(d.get("project_id").getAsString());
                    }
                }
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
