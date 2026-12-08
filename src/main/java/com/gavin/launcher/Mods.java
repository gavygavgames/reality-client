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

            Set<String> handled = new HashSet<>();
            while (!queue.isEmpty()) {
                String raw = queue.poll();
                String id = normalize(raw);
                if (id == null || id.isBlank() || !handled.add(id)) continue;
                if (BUILTIN.contains(id) || present.contains(id)) continue;
                // Fabric API sub-modules (fabric-*-vN, fabric-api-base, …) ship inside the single
                // fabric-api jar we always ensure — never separate Modrinth projects. Skipping them
                // avoids ~a dozen failing API lookups on every launch.
                if (id.startsWith("fabric-") && !id.equals("fabric-api")) continue;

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

    /**
     * Check Modrinth for a newer build of this jar (matched by its mod id) for mcVersion.
     * If a different (newer) file is available, downloads it, removes the old jar, and
     * returns the new filename. Returns null if there's nothing newer or no match.
     */
    public static String updateMod(Path jar, Path modsDir, String mcVersion) throws Exception {
        JsonObject m = readModJson(jar);
        if (m == null || !m.has("id")) return null;
        Resolved r = resolve(m.get("id").getAsString(), mcVersion);
        if (r == null) return null;
        String current = jar.getFileName().toString().replace(".disabled", "");
        if (current.equals(r.filename)) return null;      // already the newest build
        Path dest = modsDir.resolve(r.filename);
        if (Files.exists(dest)) return null;
        Launcher.download(r.url, dest, null);
        Files.deleteIfExists(jar);
        ensureDependencies(modsDir, mcVersion);
        return r.filename;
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

    /** Simple search (page 0, no filters). */
    public static List<Result> search(String query) throws Exception {
        return search(query, null, null, 0);
    }

    /**
     * Search Modrinth for Fabric mods. {@code category} filters by a Modrinth category tag
     * (e.g. "optimization", "utility", "adventure"); {@code environment} is "client" or "server";
     * {@code offset} pages the results (20 per page). Nulls/blanks disable that filter.
     */
    public static List<Result> search(String query, String category, String environment, int offset) throws Exception {
        List<String> groups = new ArrayList<>();
        groups.add("[\"project_type:mod\"]");
        groups.add("[\"categories:fabric\"]");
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
        int added = 0;
        for (String slug : OPTIMIZATION) {
            if (present.contains(slug) || present.contains(slug.replace("-", ""))) {
                System.out.println("  " + slug + " already installed");
                continue;
            }
            try { System.out.println("  + " + installMod(slug, modsDir, mcVersion)); added++; }
            catch (Exception ex) { System.out.println("  (skipped " + slug + ": " + ex.getMessage() + ")"); }
        }
        ensureDependencies(modsDir, mcVersion);
        return added;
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
