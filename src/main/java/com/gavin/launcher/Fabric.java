package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Fabric support: turns a vanilla version into a modded one so a profile's
 * {@code mods/} folder is actually loaded.
 *
 * <p>Fabric publishes a tiny REST API (meta.fabricmc.net). For a given Minecraft
 * version we grab the newest loader, read its "profile JSON" (extra libraries +
 * a different mainClass), download those libraries, and hand the launcher what it
 * needs to put them on the classpath and boot Fabric instead of vanilla Main.
 */
public final class Fabric {

    private static final String META = "https://meta.fabricmc.net/v2/versions/loader/";
    private static final Gson GSON = new Gson();

    /** Everything the launcher needs to start a Fabric (modded) session. */
    public static final class Spec {
        public final String mainClass;             // net.fabricmc.loader...KnotClient
        public final List<String> classpath;       // absolute paths to Fabric's jars
        public final List<String> jvmArgs;          // extra -D flags Fabric wants
        Spec(String mainClass, List<String> classpath, List<String> jvmArgs) {
            this.mainClass = mainClass;
            this.classpath = classpath;
            this.jvmArgs = jvmArgs;
        }
    }

    /** True if Fabric has a loader published for this Minecraft version. */
    public static boolean isSupported(String mcVersion) {
        try {
            JsonArray arr = GSON.fromJson(Launcher.getString(META + mcVersion), JsonArray.class);
            return arr != null && arr.size() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Downloads the newest Fabric loader for {@code mcVersion} and returns its launch spec. */
    public static Spec install(String mcVersion) throws Exception {
        JsonArray loaders = GSON.fromJson(Launcher.getString(META + mcVersion), JsonArray.class);
        if (loaders == null || loaders.isEmpty())
            throw new RuntimeException("Fabric has no loader for Minecraft " + mcVersion);

        String loaderVersion = loaders.get(0).getAsJsonObject()
                .getAsJsonObject("loader").get("version").getAsString();
        System.out.println("  Fabric loader " + loaderVersion + " for " + mcVersion);

        String profileUrl = META + mcVersion + "/" + loaderVersion + "/profile/json";
        String json = Launcher.getString(profileUrl);
        Spec spec = readSpec(GSON.fromJson(json, JsonObject.class));
        Files.createDirectories(savedProfile(mcVersion).getParent());
        Files.writeString(savedProfile(mcVersion), json);     // for launching with no internet
        return spec;
    }

    /** The Fabric setup saved by the last online {@link #install}. */
    static Path savedProfile(String mcVersion) {
        return Launcher.versionsDir().resolve(mcVersion).resolve("fabric.json");
    }

    /** Like {@link #install} but only uses files that are already on disk. */
    static Spec installOffline(String mcVersion) throws Exception {
        Path saved = savedProfile(mcVersion);
        if (!Files.exists(saved)) throw new Launcher.NotDownloadedException("Fabric for " + mcVersion);
        try {
            return readSpec(GSON.fromJson(Files.readString(saved), JsonObject.class));
        } catch (IOException e) {
            throw new Launcher.NotDownloadedException("Fabric for " + mcVersion);
        }
    }

    /**
     * Saves the Fabric setup for versions downloaded before offline launching existed,
     * so those profiles don't need one more online launch first.
     */
    static void saveMissingProfiles(Config config) {
        for (Config.Profile p : List.copyOf(config.profiles)) {
            if (!"fabric".equalsIgnoreCase(p.loader) || Files.exists(savedProfile(p.version))) continue;
            if (!Launcher.installedVersions().contains(p.version)) continue;
            try { install(p.version); } catch (Exception offline) { return; }
        }
    }

    private static Spec readSpec(JsonObject profile) throws Exception {

        // libraries: {"name":"group:artifact:version[:classifier]","url":"https://maven…/"}
        List<String> cp = new ArrayList<>();
        List<Callable<?>> downloads = new ArrayList<>();
        for (JsonElement e : profile.getAsJsonArray("libraries")) {
            JsonObject lib = e.getAsJsonObject();
            String name = lib.get("name").getAsString();
            String base = lib.has("url") ? lib.get("url").getAsString() : "https://maven.fabricmc.net/";
            if (!base.endsWith("/")) base += "/";
            String relPath = mavenPath(name);
            Path dest = Launcher.librariesDir().resolve(relPath);
            String sha1 = lib.has("sha1") ? lib.get("sha1").getAsString() : null;
            String url = base + relPath;
            downloads.add(() -> { Launcher.download(url, dest, sha1); return null; });
            cp.add(dest.toAbsolutePath().toString());
        }
        Launcher.together(8, downloads, n -> { });

        // extra JVM args Fabric may ask for (usually plain strings)
        List<String> jvm = new ArrayList<>();
        if (profile.has("arguments") && profile.getAsJsonObject("arguments").has("jvm")) {
            for (JsonElement e : profile.getAsJsonObject("arguments").getAsJsonArray("jvm")) {
                if (e.isJsonPrimitive()) jvm.add(e.getAsString());
            }
        }

        String mainClass = profile.get("mainClass").getAsString();
        System.out.println("  Fabric ready (" + cp.size() + " libraries, main " + mainClass + ")");
        return new Spec(mainClass, cp, jvm);
    }

    /** "net.fabricmc:fabric-loader:0.19.3" -> "net/fabricmc/fabric-loader/0.19.3/fabric-loader-0.19.3.jar" */
    private static String mavenPath(String coord) {
        String[] parts = coord.split(":");
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length > 3 ? "-" + parts[3] : "";
        return group + "/" + artifact + "/" + version + "/" + artifact + "-" + version + classifier + ".jar";
    }
}
