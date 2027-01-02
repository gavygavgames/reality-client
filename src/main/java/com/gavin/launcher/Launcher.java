package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * GavinLauncher -- Milestone 1: a minimal Minecraft launcher.
 *
 * <p>It can download any vanilla version straight from Mojang (the client jar,
 * its libraries and its assets) and then launch it in OFFLINE mode -- enough for
 * singleplayer and offline servers. Online login (Microsoft) is a later milestone.
 *
 * <p>Usage (via {@code gradlew run --args="..."}):
 * <pre>
 *   list                      list the latest versions
 *   install &lt;version&gt;         download a version (e.g. 1.21.4)
 *   run &lt;version&gt; [name]      install (if needed) then launch, offline, as [name]
 * </pre>
 */
public final class Launcher {

    private static final String MANIFEST =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String ASSET_HOST = "https://resources.download.minecraft.net/";

    private static final Gson GSON = new Gson();
    /** Made at the first download, because it takes long enough to notice when the window opens. */
    private static final class Web {
        static final HttpClient HTTP = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    // Where everything lives (kept inside the project so it's easy to find / wipe).
    private static final Path ROOT = Path.of("run");
    private static final Path VERSIONS = ROOT.resolve("versions");
    private static final Path LIBRARIES = ROOT.resolve("libraries");
    private static final Path ASSETS = ROOT.resolve("assets");
    private static final Path NATIVES = ROOT.resolve("natives");

    /** Files that already passed the full check, so Play doesn't have to read every game file again. */
    static final CheckedFiles CHECKED = new CheckedFiles(ROOT.resolve("checked-files.txt"));

    private static final String OS = detectOs();
    private static final String ARCH = detectArch();

    /** Optional progress hook so the GUI can show a real progress bar. */
    interface ProgressListener { void update(String phase, int done, int total); }
    static volatile ProgressListener progressListener = null;
    /** Progress phase sent once, when the game itself has started. */
    static final String STARTED = "Started";

    /** Optional Java override from Settings (a java/java.exe, or a JDK/JRE folder). Empty = bundled JDK. */
    public static volatile String javaOverride = "";

    /** Per-launch Java override (set on the launch thread for a profile's own Java). Beats the global one. */
    public static final ThreadLocal<String> JAVA_OVERRIDE_LOCAL = new ThreadLocal<>();

    /** Extra Java options for the game started from this thread. */
    static final ThreadLocal<List<String>> EXTRA_JAVA_ARGS = ThreadLocal.withInitial(List::of);

    /** Splits typed options on spaces; "quotes" keep one together. */
    static List<String> splitArgs(String typed) {
        List<String> out = new ArrayList<>();
        var m = Pattern.compile("(?:[^\\s\"]|\"[^\"]*\")+").matcher(typed);
        while (m.find()) out.add(m.group().replace("\"", ""));
        return out;
    }

    /** The java executable to launch the game with: per-profile override, else Settings, else this JVM's. */
    private static String javaExecutable() {
        String local = JAVA_OVERRIDE_LOCAL.get();
        String o = (local != null && !local.isBlank()) ? local.trim()
                : (javaOverride == null ? "" : javaOverride.trim());
        if (!o.isEmpty()) {
            Path p = Path.of(o);
            if (Files.isDirectory(p)) {                      // a JDK/JRE home → <home>/bin/java[.exe]
                Path exe = p.resolve("bin").resolve(OS.equals("windows") ? "java.exe" : "java");
                if (Files.exists(exe)) return exe.toString();
            } else if (Files.exists(p)) {                    // a direct java/java.exe
                return p.toString();
            }
            System.out.println("(Java override \"" + o + "\" not found — using the bundled JDK)");
        }
        return Path.of(System.getProperty("java.home"), "bin",
                OS.equals("windows") ? "java.exe" : "java").toString();
    }

    /**
     * Disables launcher-specific mods that only work under their own launcher and would
     * crash the game here — currently Dawn's Feather client ({@code dawn-client.jar}),
     * which Dawn re-injects into its profiles. We rename it to {@code .disabled} before
     * every launch, so a profile shared with Dawn still starts cleanly in Reality Client.
     */
    private static void disableIncompatibleMods(Path modsDir) {
        if (!Files.isDirectory(modsDir)) return;
        try (Stream<Path> s = Files.list(modsDir)) {
            for (Path p : s.toList()) {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (!n.endsWith(".jar")) continue;
                if (n.startsWith("dawn-client") || n.equals("feather.jar")) {
                    try {
                        Files.move(p, p.resolveSibling(p.getFileName().toString() + ".disabled"),
                                StandardCopyOption.REPLACE_EXISTING);
                        System.out.println("  (disabled incompatible mod: " + p.getFileName() + ")");
                    } catch (Exception e) {
                        System.out.println("  (couldn't disable " + p.getFileName() + ": " + e.getMessage() + ")");
                    }
                }
            }
        } catch (Exception ignored) { }
    }

    /** Every running game process — so closing the launcher closes the game(s). */
    private static final List<Process> RUNNING = new CopyOnWriteArrayList<>();
    /** Running games keyed by an instance key (e.g. profile name) so one can be stopped. */
    private static final Map<String, Process> PROCESSES = new ConcurrentHashMap<>();

    /** Close the game launched under this key like its own X button would, so the world saves first. Waits for it. */
    static void stop(String key) {
        Process p = PROCESSES.get(key);
        if (p != null) closeGently(p);
    }

    /** Ends a frozen game right away, without saving. */
    static void kill(String key) {
        Process p = PROCESSES.get(key);
        if (p != null) { p.descendants().forEach(ProcessHandle::destroyForcibly); p.destroyForcibly(); }
    }

    static boolean isRunning(String key) { return PROCESSES.containsKey(key); }

    /** Closes every running game, saving first. Waits until they're gone. */
    static void stopAll() {
        List<Thread> closers = RUNNING.stream().map(p -> Thread.ofVirtual().start(() -> closeGently(p))).toList();
        for (Thread t : closers) try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
    }

    private static void closeGently(Process p) {
        try {
            boolean asked = false;
            if (OS.equals("windows") && OldGameWindow.pressX(p.pid())) asked = true;
            else if (OS.equals("windows")) {      // without /F this only presses the window's X
                Process ask = new ProcessBuilder("taskkill", "/PID", String.valueOf(p.pid())).redirectErrorStream(true).start();
                ask.getInputStream().readAllBytes();
                asked = ask.waitFor() == 0;
            } else {
                asked = p.supportsNormalTermination();
                p.destroy();
            }
            if (asked && p.waitFor(90, TimeUnit.SECONDS)) return;
        } catch (Exception ignored) { }
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
    }
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (Process p : RUNNING) {
                try {
                    p.descendants().forEach(ProcessHandle::destroyForcibly);
                    p.destroyForcibly();
                } catch (Exception ignored) { }
            }
        }, "kill-games-on-exit"));
    }
    static void progress(String phase, int done, int total) {
        ProgressListener l = progressListener;
        if (l != null) l.update(phase, done, total);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            // No command -> open the graphical launcher window.
            LauncherGui.launch();
            return;
        }
        switch (args[0]) {
            case "list" -> list();
            case "install" -> install(require(args, 1, "version"));
            case "run" -> {
                String version = require(args, 1, "version");
                String name = args.length > 2 ? args[2] : "Player";
                boolean fabric = args.length > 3 && args[3].equalsIgnoreCase("fabric");
                JsonObject v = install(version);
                Fabric.Spec spec = null;
                if (fabric) {
                    System.out.println("== Setting up Fabric ==");
                    spec = Fabric.install(version);
                }
                launch(v, version, name, ROOT, 0, spec);
            }
            case "packall" -> packAll();
            default -> System.out.println("Unknown command: " + args[0]);
        }
    }

    /** Download the optimization pack into every Fabric profile in launcher.json. */
    private static void packAll() throws Exception {
        Config c = Config.load();
        for (Config.Profile p : c.profiles) {
            if (!"fabric".equalsIgnoreCase(p.loader)) continue;
            Path modsDir = ROOT.resolve(p.gameDir).resolve("mods");
            System.out.println("== " + p.name + " (" + p.version + ") ==");
            try { Mods.installOptimizationPack(modsDir, p.version); }
            catch (Exception ex) { System.out.println("  !! " + ex.getMessage()); }
        }
        System.out.println("== done ==");
    }

    // ------------------------------------------------------------------ list

    private static void list() throws Exception {
        JsonObject manifest = GSON.fromJson(getString(MANIFEST), JsonObject.class);
        JsonObject latest = manifest.getAsJsonObject("latest");
        System.out.println("Latest release:  " + latest.get("release").getAsString());
        System.out.println("Latest snapshot: " + latest.get("snapshot").getAsString());
        System.out.println("\nRecent versions:");
        JsonArray versions = manifest.getAsJsonArray("versions");
        int shown = 0;
        for (JsonElement e : versions) {
            JsonObject v = e.getAsJsonObject();
            if (v.get("type").getAsString().equals("release")) {
                System.out.println("  " + v.get("id").getAsString());
                if (++shown >= 15) break;
            }
        }
    }

    // --------------------------------------------------------------- install

    /** Version ids from Mojang, newest first; includes snapshots when asked. */
    static List<String> onlineVersions(boolean includeSnapshots) throws Exception {
        JsonObject manifest = GSON.fromJson(getString(MANIFEST), JsonObject.class);
        List<String> out = new ArrayList<>();
        for (JsonElement e : manifest.getAsJsonArray("versions")) {
            JsonObject v = e.getAsJsonObject();
            String type = v.get("type").getAsString();
            if (type.equals("release") || (includeSnapshots && type.equals("snapshot"))) {
                out.add(v.get("id").getAsString());
            }
        }
        return out;
    }

    /** Versions already downloaded under run/versions (so the GUI works offline too). */
    static List<String> installedVersions() {
        List<String> out = new ArrayList<>();
        if (Files.isDirectory(VERSIONS)) {
            try (var s = Files.list(VERSIONS)) {
                s.filter(Files::isDirectory).forEach(p -> out.add(p.getFileName().toString()));
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** Something needed for an offline launch was never downloaded (the message is shown to the player). */
    static final class NotDownloadedException extends Exception {
        NotDownloadedException(String what) {
            super(what + " isn't fully downloaded yet.\nConnect to the internet and press Play once, then it works offline.");
        }
    }

    /** False only when Mojang's download server can't be reached at all. */
    static boolean hasInternet() throws InterruptedException {
        try {
            Web.HTTP.send(HttpRequest.newBuilder(URI.create(MANIFEST)).timeout(Duration.ofSeconds(15))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.discarding());
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Like {@link #install} but only uses files that are already on disk. */
    static JsonObject installOffline(String version) throws Exception {
        System.out.println("== Checking downloaded files for " + version + " ==");
        Path versionJson = VERSIONS.resolve(version).resolve(version + ".json");
        if (!Files.exists(versionJson)) throw new NotDownloadedException("Minecraft " + version);
        JsonObject v = GSON.fromJson(Files.readString(versionJson), JsonObject.class);
        try {
            installFiles(v, version);
        } catch (IOException e) {
            throw new NotDownloadedException("Minecraft " + version);
        }
        return v;
    }

    /** True if this version understands --disableMultiplayer (older ones ignore it). */
    static boolean canDisableMultiplayer(String version) throws Exception {
        try (var jar = new ZipFile(VERSIONS.resolve(version).resolve(version + ".jar").toFile())) {
            ZipEntry main = jar.getEntry("net/minecraft/client/main/Main.class");
            if (main == null) return false;
            try (InputStream in = jar.getInputStream(main)) {
                return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains("disableMultiplayer");
            }
        }
    }

    /** Downloads everything for a version and returns its parsed version JSON. */
    static JsonObject install(String version) throws Exception {
        System.out.println("== Installing " + version + " ==");
        JsonObject manifest = GSON.fromJson(getString(MANIFEST), JsonObject.class);
        String versionUrl = null, versionSha1 = null;
        for (JsonElement e : manifest.getAsJsonArray("versions")) {
            JsonObject v = e.getAsJsonObject();
            if (v.get("id").getAsString().equals(version)) {
                versionUrl = v.get("url").getAsString();
                versionSha1 = v.has("sha1") ? v.get("sha1").getAsString() : null;
                break;
            }
        }
        if (versionUrl == null) throw new RuntimeException("Version not found: " + version);

        Path versionDir = VERSIONS.resolve(version);
        Files.createDirectories(versionDir);
        Path versionJsonPath = versionDir.resolve(version + ".json");
        if (versionSha1 == null) Files.write(versionJsonPath, getBytes(versionUrl));
        else download(versionUrl, versionJsonPath, versionSha1);
        JsonObject v = GSON.fromJson(Files.readString(versionJsonPath), JsonObject.class);
        installFiles(v, version);
        System.out.println("== " + version + " installed ==");
        return v;
    }

    /** Client jar, libraries and assets; files already on disk with the right hash aren't downloaded again. */
    private static void installFiles(JsonObject v, String version) throws Exception {
        Path versionDir = VERSIONS.resolve(version);

        // 1) client jar
        JsonObject client = v.getAsJsonObject("downloads").getAsJsonObject("client");
        Path clientJar = versionDir.resolve(version + ".jar");
        download(client.get("url").getAsString(), clientJar, client.get("sha1").getAsString());
        System.out.println("  client.jar ok");

        // 2) libraries (+ extract any natives)
        AtomicInteger libCount = new AtomicInteger();
        JsonArray libs = v.getAsJsonArray("libraries");
        together(8, libs.asList().stream().map(e -> (Callable<?>) () -> {
            if (installLibrary(e.getAsJsonObject(), version)) libCount.incrementAndGet();
            return null;
        }).toList(), n -> progress("Libraries", n, libs.size()));
        System.out.println("  " + libCount + " libraries ok");

        // 3) assets
        installAssets(v);
        CHECKED.save();
    }

    /** Returns true if this library applies to our OS (so it belongs on the classpath). */
    private static boolean installLibrary(JsonObject lib, String version) throws Exception {
        if (lib.has("rules") && !rulesAllow(lib.getAsJsonArray("rules"))) return false;
        if (!lib.has("downloads")) return false;
        JsonObject downloads = lib.getAsJsonObject("downloads");

        String name = lib.has("name") ? lib.get("name").getAsString() : "";
        boolean isNative = name.contains(":natives-");

        // Modern manifests ship every arch's natives with the SAME os rule
        // ({"os":{"name":"windows"}}) and tell them apart only by the classifier
        // suffix (natives-windows = x64, -x86 = 32-bit, -arm64 = ARM). Skip the
        // ones that don't match this machine, or a wrong-arch .dll overwrites the
        // right one and the game crashes with "Failed to locate library: lwjgl.dll".
        if (isNative && !nativeMatchesArch(name)) return false;

        if (downloads.has("artifact")) {
            JsonObject art = downloads.getAsJsonObject("artifact");
            Path dest = LIBRARIES.resolve(art.get("path").getAsString());
            download(art.get("url").getAsString(), dest, art.get("sha1").getAsString());
            if (isNative) extractNatives(dest, version);
        }
        // Older versions keep natives under downloads.classifiers + a "natives" map.
        if (lib.has("natives") && downloads.has("classifiers")) {
            JsonObject natives = lib.getAsJsonObject("natives");
            if (natives.has(OS)) {
                String classifier = natives.get(OS).getAsString().replace("${arch}", ARCH.contains("64") ? "64" : "32");
                JsonObject classifiers = downloads.getAsJsonObject("classifiers");
                if (classifiers.has(classifier)) {
                    JsonObject nat = classifiers.getAsJsonObject(classifier);
                    Path dest = LIBRARIES.resolve(nat.get("path").getAsString());
                    download(nat.get("url").getAsString(), dest, nat.get("sha1").getAsString());
                    extractNatives(dest, version);
                }
            }
        }
        return true;
    }

    private static void extractNatives(Path jar, String version) throws Exception {
        Path out = NATIVES.resolve(version);
        Files.createDirectories(out);
        try (var zip = new ZipFile(jar.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                String n = entry.getName();
                if (entry.isDirectory() || n.startsWith("META-INF")) continue;
                if (n.endsWith(".dll") || n.endsWith(".so") || n.endsWith(".dylib")) {
                    Path target = out.resolve(Path.of(n).getFileName().toString());
                    if (Files.exists(target) && Files.size(target) == entry.getSize()) continue;   // unpacked before
                    try (InputStream in = zip.getInputStream(entry)) { Files.write(target, in.readAllBytes()); }
                }
            }
        }
    }

    private static void installAssets(JsonObject v) throws Exception {
        JsonObject assetIndex = v.getAsJsonObject("assetIndex");
        String indexId = assetIndex.get("id").getAsString();
        Path indexPath = ASSETS.resolve("indexes").resolve(indexId + ".json");
        download(assetIndex.get("url").getAsString(), indexPath, assetIndex.get("sha1").getAsString());

        JsonObject index = GSON.fromJson(Files.readString(indexPath), JsonObject.class);
        JsonObject objects = index.getAsJsonObject("objects");
        int total = objects.size();
        AtomicInteger done = new AtomicInteger();
        System.out.println("  downloading " + total + " asset objects...");

        Queue<String> failed = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(16);
        for (Map.Entry<String, JsonElement> e : objects.entrySet()) {
            String hash = e.getValue().getAsJsonObject().get("hash").getAsString();
            String sub = hash.substring(0, 2);
            Path dest = ASSETS.resolve("objects").resolve(sub).resolve(hash);
            pool.submit(() -> {
                for (int attempt = 1; attempt <= 2; attempt++) {
                    try { download(ASSET_HOST + sub + "/" + hash, dest, hash); break; }
                    catch (Exception ex) { if (attempt == 2) failed.add(hash + " (" + ex.getMessage() + ")"); }
                }
                int d = done.incrementAndGet();
                if (d % 50 == 0 || d == total) progress("Assets", d, total);
                if (d % 250 == 0 || d == total) System.out.println("    assets " + d + "/" + total);
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(30, TimeUnit.MINUTES);
        } catch (InterruptedException cancel) {
            pool.shutdownNow();                 // Stop pressed mid-download → abort
            Thread.currentThread().interrupt();
            throw cancel;
        }
        if (!failed.isEmpty()) {
            System.out.println("  !! assets failed: " + failed);
            throw new IOException(failed.size() + " game file" + (failed.size() == 1 ? "" : "s")
                    + " couldn't be downloaded. Check your internet and press Play again.");
        }
        System.out.println("  assets ok");
    }

    // ---------------------------------------------------------------- launch

    /** Simple offline launch into the shared run/ folder (used by the CLI). */
    static void launch(JsonObject v, String version, String playerName) throws Exception {
        launch(v, version, playerName, ROOT, 0, null, null);
    }

    static void launch(JsonObject v, String version, String playerName,
                       Path gameDir, int ramMb, Fabric.Spec fabric) throws Exception {
        launch(v, version, playerName, gameDir, ramMb, fabric, null, null);
    }

    static void launch(JsonObject v, String version, String playerName,
                       Path gameDir, int ramMb, Fabric.Spec fabric, Auth.Session session) throws Exception {
        launch(v, version, playerName, gameDir, ramMb, fabric, session, null);
    }

    /**
     * Launch a version.
     *
     * @param gameDir      where saves/mods/config live (per-profile)
     * @param ramMb        max heap in MB, or 0 for the JVM default
     * @param fabric       Fabric launch spec for a modded profile, or null for vanilla
     * @param session      a signed-in Microsoft session (online play + real skin), or null for offline
     * @param instanceKey  a key (e.g. profile name) this game can be {@link #stop(String)}ped by, or null
     * @return the game's exit code (0 = closed normally)
     */
    static int launch(JsonObject v, String version, String playerName,
                       Path gameDir, int ramMb, Fabric.Spec fabric, Auth.Session session,
                       String instanceKey) throws Exception {
        Path versionDir = VERSIONS.resolve(version);
        Path clientJar = versionDir.resolve(version + ".jar");

        // classpath = every applicable library + the client jar.
        // Modern MC (1.19+) loads natives from the jars ON the classpath: LWJGL finds its
        // bundled .dll inside its jar and self-extracts it to the dir given by
        // -Dorg.lwjgl.system.SharedLibraryExtractPath. So the native jar for THIS arch must
        // be on the classpath; other-arch jars are skipped so a wrong .dll can't be picked.
        List<String> cp = new ArrayList<>();
        if (fabric != null) cp.addAll(fabric.classpath); // Fabric's own jars go first
        for (JsonElement e : v.getAsJsonArray("libraries")) {
            JsonObject lib = e.getAsJsonObject();
            if (lib.has("rules") && !rulesAllow(lib.getAsJsonArray("rules"))) continue;
            if (!lib.has("downloads")) continue;
            String name = lib.has("name") ? lib.get("name").getAsString() : "";
            if (name.contains(":natives-") && !nativeMatchesArch(name)) continue; // wrong-arch native
            JsonObject downloads = lib.getAsJsonObject("downloads");
            if (downloads.has("artifact")) {
                cp.add(LIBRARIES.resolve(downloads.getAsJsonObject("artifact").get("path").getAsString())
                        .toAbsolutePath().toString());
            }
        }
        cp.add(clientJar.toAbsolutePath().toString());
        String classpath = String.join(File.pathSeparator, cp);

        // The manifest points -D props at natives subfolders (…/java, …/jna, …/lwjgl, …/netty);
        // create them so each library has a writable dir to self-extract into.
        Path nativesBase = NATIVES.resolve(version);
        for (String sub : new String[]{"java", "jna", "lwjgl", "netty"}) {
            Files.createDirectories(nativesBase.resolve(sub));
        }

        // per-profile game folder (worlds, mods, config, resourcepacks)
        Files.createDirectories(gameDir);
        Files.createDirectories(gameDir.resolve("mods"));

        // Fabric profiles: guarantee Fabric API + any mod dependencies are present
        boolean offline = session != null && session.offline;
        if (fabric != null) disableIncompatibleMods(gameDir.resolve("mods"));
        if (fabric != null && !offline) {
            System.out.println("== Checking Fabric API + mod dependencies ==");
            Mods.ensureDependencies(gameDir.resolve("mods"), version);
        }

        // identity: real Microsoft session when signed in, otherwise a stable offline one
        String name = session != null ? session.name : playerName;
        String uuid = session != null ? session.uuid
                : UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8))
                      .toString().replace("-", "");
        String accessToken = session != null ? session.accessToken : "0";
        String xuid = session != null ? session.xuid : "0";

        Map<String, String> vars = Map.ofEntries(
                Map.entry("natives_directory", NATIVES.resolve(version).toAbsolutePath().toString()),
                Map.entry("launcher_name", "RealityClient"),
                Map.entry("launcher_version", "1.0"),
                Map.entry("classpath", classpath),
                Map.entry("auth_player_name", name),
                Map.entry("version_name", version),
                Map.entry("game_directory", gameDir.toAbsolutePath().toString()),
                Map.entry("assets_root", ASSETS.toAbsolutePath().toString()),
                Map.entry("assets_index_name", v.getAsJsonObject("assetIndex").get("id").getAsString()),
                Map.entry("auth_uuid", uuid),
                Map.entry("auth_access_token", accessToken),
                Map.entry("clientid", "0"),
                Map.entry("auth_xuid", xuid),
                Map.entry("user_type", "msa"),
                Map.entry("user_properties", "{}"),            // these three are only used by versions before 1.9
                Map.entry("auth_session", accessToken),
                Map.entry("game_assets", ASSETS.toAbsolutePath().toString()),
                Map.entry("version_type", v.get("type").getAsString())
        );

        List<String> command = new ArrayList<>();
        command.add(javaExecutable());

        if (ramMb > 0) {                 // RAM slider
            command.add("-Xmx" + ramMb + "m");
            command.add("-Xms" + Math.min(ramMb, 512) + "m");
        }

        // Performance flags: Aikar's well-tested G1GC tuning for smoother frame times.
        // Left out when the player picked another garbage collector: Java refuses to start with two.
        List<String> extra = EXTRA_JAVA_ARGS.get();
        if (extra.stream().noneMatch(a -> a.matches("-XX:\\+Use\\w+GC") && !a.equals("-XX:+UseG1GC"))) {
            command.add("-XX:+UseG1GC");
            command.add("-XX:+ParallelRefProcEnabled");
            command.add("-XX:MaxGCPauseMillis=200");
            command.add("-XX:+UnlockExperimentalVMOptions");
            command.add("-XX:+DisableExplicitGC");
            command.add("-XX:+AlwaysPreTouch");
            command.add("-XX:G1NewSizePercent=30");
            command.add("-XX:G1MaxNewSizePercent=40");
            command.add("-XX:G1HeapRegionSize=8M");
            command.add("-XX:G1ReservePercent=20");
            command.add("-XX:G1HeapWastePercent=5");
            command.add("-XX:G1MixedGCCountTarget=4");
            command.add("-XX:InitiatingHeapOccupancyPercent=15");
            command.add("-XX:G1MixedGCLiveThresholdPercent=90");
            command.add("-XX:G1RSetUpdatingPauseTimePercent=5");
            command.add("-XX:SurvivorRatio=32");
            command.add("-XX:+PerfDisableSharedMem");
            command.add("-XX:MaxTenuringThreshold=1");
        }
        command.addAll(extra);
        command.add("-Dreality.wardrobe=" + WardrobeTab.shelf("").toAbsolutePath().normalize());   // for the wardrobe in the game

        // JVM arguments (1.13+ provide them; older versions get sensible defaults)
        if (v.has("arguments")) {
            collectArgs(v.getAsJsonObject("arguments").getAsJsonArray("jvm"), vars, command);
        } else {
            command.add("-Djava.library.path=" + vars.get("natives_directory"));
            command.add("-cp");
            command.add(classpath);
        }

        // Fabric's extra JVM flags, then boot Fabric instead of vanilla Main
        String mainClass = v.get("mainClass").getAsString();
        if (fabric != null) {
            for (String a : fabric.jvmArgs) command.add(substitute(a, vars));
            mainClass = fabric.mainClass;
        }
        command.add(mainClass);

        // game arguments
        if (v.has("arguments")) {
            collectArgs(v.getAsJsonObject("arguments").getAsJsonArray("game"), vars, command);
        } else if (v.has("minecraftArguments")) {
            for (String a : v.get("minecraftArguments").getAsString().split(" ")) {
                command.add(substitute(a, vars));
            }
        }

        if (offline) command.add("--disableMultiplayer");   // greys out Multiplayer on the title screen

        if (Thread.currentThread().isInterrupted()) {   // Stop pressed before the game spawned
            throw new InterruptedException("Launch cancelled");
        }
        System.out.println("== Launching " + version + (fabric != null ? " + Fabric" : "")
                + " as " + name + (session != null && !offline ? " (online) ==" : " (offline) =="));
        ProcessBuilder pb = new ProcessBuilder(command)
                .directory(gameDir.toAbsolutePath().toFile());
        pb.redirectErrorStream(true);            // merge stderr into stdout
        Process p = pb.start();
        RUNNING.add(p);                          // so closing the launcher closes the game
        if (instanceKey != null) PROCESSES.put(instanceKey, p);
        progress(STARTED, 1, 1);
        int code;
        try (var reader = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) System.out.println(line);  // stream game/server logs
            code = p.waitFor();
        } finally {
            RUNNING.remove(p);
            if (instanceKey != null) PROCESSES.remove(instanceKey);
        }
        System.out.println("== Minecraft exited (code " + code + ") ==");
        return code;
    }

    /** Appends manifest argument entries (plain strings or rule-gated objects) after substitution. */
    private static void collectArgs(JsonArray args, Map<String, String> vars, List<String> out) {
        for (JsonElement e : args) {
            if (e.isJsonPrimitive()) {
                out.add(substitute(e.getAsString(), vars));
            } else if (e.isJsonObject()) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("rules") && !rulesAllow(o.getAsJsonArray("rules"))) continue;
                JsonElement value = o.get("value");
                if (value.isJsonPrimitive()) {
                    out.add(substitute(value.getAsString(), vars));
                } else if (value.isJsonArray()) {
                    for (JsonElement ve : value.getAsJsonArray()) out.add(substitute(ve.getAsString(), vars));
                }
            }
        }
    }

    private static String substitute(String s, Map<String, String> vars) {
        for (Map.Entry<String, String> e : vars.entrySet()) {
            s = s.replace("${" + e.getKey() + "}", e.getValue());
        }
        return s;
    }

    // ----------------------------------------------------------------- rules

    private static boolean rulesAllow(JsonArray rules) {
        boolean allowed = false;
        for (JsonElement e : rules) {
            JsonObject rule = e.getAsJsonObject();
            if (ruleMatches(rule)) {
                allowed = rule.get("action").getAsString().equals("allow");
            }
        }
        return allowed;
    }

    private static boolean ruleMatches(JsonObject rule) {
        if (rule.has("features")) return false; // we don't enable demo / custom-resolution / quickplay
        if (rule.has("os")) {
            JsonObject os = rule.getAsJsonObject("os");
            if (os.has("name") && !os.get("name").getAsString().equals(OS)) return false;
            if (os.has("arch") && !os.get("arch").getAsString().equals(ARCH)) return false;
        }
        return true;
    }

    // -------------------------------------------------------------- download

    /** Shared libraries directory (used by the Fabric engine too). */
    static Path librariesDir() { return LIBRARIES; }
    static Path versionsDir() { return VERSIONS; }

    /** Runs jobs several at a time and waits for all of them. Stops at the first problem, or when Stop is pressed. */
    static void together(int atOnce, List<? extends Callable<?>> jobs, IntConsumer done) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(atOnce);
        try {
            var finished = new ExecutorCompletionService<Object>(pool);
            for (var job : jobs) finished.submit(() -> job.call());
            for (int i = 1; i <= jobs.size(); i++) {
                try { finished.take().get(); }
                catch (ExecutionException ex) {
                    if (ex.getCause() instanceof Exception e) throw e;
                    throw new RuntimeException(ex.getCause());
                }
                done.accept(i);
            }
        } finally {
            pool.shutdownNow();
            pool.close();
        }
    }

    /** Downloads url to dest unless dest already exists with the right SHA-1. */
    static void download(String url, Path dest, String sha1) throws Exception {
        if (Files.exists(dest) && (sha1 == null || CHECKED.isGood(dest, sha1))) return;
        Files.createDirectories(dest.getParent());
        byte[] data = getBytes(url);
        Path part = Files.createTempFile(dest.getParent(), "download", ".part");
        try {
            Files.write(part, data);
            if (sha1 != null && !sha1.equals(sha1(part)))
                throw new IOException("a download was damaged: " + dest.getFileName());
            Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
            if (sha1 != null) CHECKED.add(dest, sha1);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    static String getString(String url) throws Exception {
        return new String(getBytes(url), StandardCharsets.UTF_8);
    }

    /** A picture from the internet, or null when it isn't one Java can read. */
    static BufferedImage getImage(String url) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(getBytes(url, Duration.ofSeconds(15))));
    }

    static byte[] getBytes(String url) throws Exception { return getBytes(url, Duration.ofHours(1)); }

    private static byte[] getBytes(String url, Duration most) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(most)
                .header("User-Agent", "GavinLauncher/1.0")
                .GET().build();
        HttpResponse<byte[]> resp = Web.HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw new RuntimeException("HTTP " + resp.statusCode() + " for " + url);
        }
        return resp.body();
    }

    /** POSTs JSON and returns the reply, or null when the server says "not found". */
    static String postJson(String url, String json) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "GavinLauncher/1.0").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        HttpResponse<String> resp = Web.HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() == 404) return null;
        if (resp.statusCode() != 200) throw new RuntimeException("HTTP " + resp.statusCode() + " for " + url);
        return resp.body();
    }

    static String sha1(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // --------------------------------------------------------------- helpers

    private static String require(String[] args, int i, String what) {
        if (args.length <= i) throw new RuntimeException("Missing argument: " + what);
        return args[i];
    }

    private static String detectOs() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return "windows";
        if (os.contains("mac") || os.contains("darwin")) return "osx";
        return "linux";
    }

    private static String detectArch() {
        String a = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (a.contains("64")) return a.contains("aarch") || a.contains("arm") ? "arm64" : "x86_64";
        return "x86";
    }

    /** True if a ":natives-*" library jar is built for THIS machine's CPU arch.
     *  Classifier with no arch suffix = the 64-bit (x86_64) build. */
    private static boolean nativeMatchesArch(String name) {
        int idx = name.indexOf(":natives-");
        if (idx < 0) return true; // not a native jar
        String classifier = name.substring(idx + ":natives-".length()); // e.g. windows, windows-arm64, windows-x86
        if (classifier.endsWith("-arm64")) return ARCH.equals("arm64");
        if (classifier.endsWith("-x86"))   return ARCH.equals("x86");
        return ARCH.equals("x86_64");
    }
}
