package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The Java each Minecraft version was made for, downloaded from Mojang into {@code run/java/<name>} the first
 * time it's needed. Versions made for the same Java as the launcher's own just use that one.
 */
final class JavaRuntimes {
    private JavaRuntimes() { }

    /** Mojang's list of Java downloads for every system. */
    private static final String LIST = "https://launchermeta.mojang.com/v1/products/java-runtime/"
            + "2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
    private static final Gson GSON = new Gson();
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
    /** Minecraft made for Java 21 still runs on the launcher's newer Java; older ones often don't start on it. */
    private static final int RUNS_ON_NEWER = 21;

    /** Folder of the Java for this version, or "" to use the launcher's own. */
    static String homeFor(JsonObject version, boolean offline) throws Exception {
        String name = "jre-legacy";       // the oldest versions don't say, and need Java 8
        int major = 8;
        if (version.has("javaVersion")) {
            name = version.getAsJsonObject("javaVersion").get("component").getAsString();
            major = version.getAsJsonObject("javaVersion").get("majorVersion").getAsInt();
        }
        if (major == Runtime.version().feature()) return "";
        Path root = LauncherGui.ROOT.resolve("java").toAbsolutePath().normalize(), home = root.resolve(name).normalize();
        if (!home.startsWith(root) || home.equals(root)) throw new IOException("unexpected Java name: " + name);
        if (Files.exists(home.resolve(".done"))) return home.toString();
        try {
            if (offline) throw new Launcher.NotDownloadedException("Java " + major);
            System.out.println("== Downloading Java " + major + " for this version ==");
            download(name, home);
            return home.toString();
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception e) {
            if (major < RUNS_ON_NEWER) throw e;
            System.out.println("  (couldn't get Java " + major + ", using the launcher's own: " + e.getMessage() + ")");
            return "";
        }
    }

    private static void download(String name, Path home) throws Exception {
        JsonObject system = GSON.fromJson(Launcher.getString(LIST), JsonObject.class).getAsJsonObject(system());
        JsonArray builds = system == null ? null : system.getAsJsonArray(name);
        if (builds == null || builds.isEmpty()) throw new IOException("Mojang has no \"" + name + "\" Java for this computer");
        JsonObject source = builds.get(0).getAsJsonObject().getAsJsonObject("manifest");
        Path manifest = home.resolve(".manifest.json");
        Launcher.download(source.get("url").getAsString(), manifest, source.get("sha1").getAsString());
        JsonObject files = GSON.fromJson(Files.readString(manifest), JsonObject.class).getAsJsonObject("files");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (var e : files.entrySet()) {
                JsonObject f = e.getValue().getAsJsonObject();
                if (!"file".equals(f.get("type").getAsString())) continue;
                Path dest = home.resolve(e.getKey()).normalize();
                if (!dest.startsWith(home)) throw new IOException("unexpected file in the Java download: " + e.getKey());
                JsonObject raw = f.getAsJsonObject("downloads").getAsJsonObject("raw");
                boolean program = f.has("executable") && f.get("executable").getAsBoolean();
                jobs.add(pool.submit(() -> {
                    Launcher.download(raw.get("url").getAsString(), dest, raw.get("sha1").getAsString());
                    if (program && !WINDOWS) dest.toFile().setExecutable(true);
                    return null;
                }));
            }
            int done = 0;
            for (Future<?> job : jobs) {
                try { job.get(); }
                catch (java.util.concurrent.ExecutionException ex) { throw (Exception) ex.getCause(); }
                Launcher.progress("Java", ++done, jobs.size());
            }
        } finally { pool.shutdownNow(); }
        Files.writeString(home.resolve(".done"), "");
    }

    private static String system() {
        String os = System.getProperty("os.name", "").toLowerCase(), arch = System.getProperty("os.arch", "").toLowerCase();
        boolean arm = arch.contains("aarch64") || arch.contains("arm64");
        if (WINDOWS) return arm ? "windows-arm64" : arch.contains("64") ? "windows-x64" : "windows-x86";
        if (os.contains("mac")) return arm ? "mac-os-arm64" : "mac-os";
        return arch.contains("64") ? "linux" : "linux-i386";
    }
}
