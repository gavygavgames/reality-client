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

    private static JsonObject readModJson(Path jar) {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry e = zf.getEntry("fabric.mod.json");
            if (e == null) return null;
            try (InputStream in = zf.getInputStream(e)) {
                return GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
            }
        } catch (Exception ex) {
            return null;
        }
    }

    // ------------------------------------------------- Modrinth browse / install

    /** One search result from Modrinth. */
    public static final class Result {
        public String slug, title, description, author, categories;
        public long downloads;
    }

    /** Search Modrinth for Fabric mods matching the query. */
    public static List<Result> search(String query) throws Exception {
        String facets = "[[\"project_type:mod\"],[\"categories:fabric\"]]";
        String url = API + "/search?limit=20&index=relevance&query=" + enc(query)
                + "&facets=" + enc(facets);
        JsonObject res = GSON.fromJson(Launcher.getString(url), JsonObject.class);
        List<Result> out = new ArrayList<>();
        if (res != null && res.has("hits")) {
            for (JsonElement e : res.getAsJsonArray("hits")) {
                JsonObject h = e.getAsJsonObject();
                Result r = new Result();
                r.slug = h.get("slug").getAsString();
                r.title = h.get("title").getAsString();
                r.description = h.has("description") ? h.get("description").getAsString() : "";
                r.author = h.has("author") ? h.get("author").getAsString() : "";
                r.downloads = h.has("downloads") ? h.get("downloads").getAsLong() : 0;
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

    /** Download the optimization pack (+ its deps) into modsDir for this MC version. */
    public static void installOptimizationPack(Path modsDir, String mcVersion) throws Exception {
        Files.createDirectories(modsDir);
        for (String slug : OPTIMIZATION) {
            try { System.out.println("  + " + installMod(slug, modsDir, mcVersion)); }
            catch (Exception ex) { System.out.println("  (skipped " + slug + ": " + ex.getMessage() + ")"); }
        }
        ensureDependencies(modsDir, mcVersion);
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
