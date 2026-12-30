package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Runs a Minecraft server on this PC: downloads the server jar (vanilla or Fabric),
 * accepts the EULA, starts it, streams its console, and lets you send commands / stop.
 */
public final class ServerHost {

    private static final Gson GSON = new Gson();
    private static final String MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String FABRIC = "https://meta.fabricmc.net/v2/versions";

    /** Every hosted server, so we can kill them if the launcher exits. */
    private static final List<ServerHost> LIVE = new ArrayList<>();
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (ServerHost h : new ArrayList<>(LIVE)) {
                try { if (h.proc != null) h.proc.destroyForcibly(); } catch (Exception ignored) { }
                try { if (h.playit != null) h.playit.destroyForcibly(); } catch (Exception ignored) { }
            }
        }, "server-shutdown"));
    }

    private Process proc;
    private Process playit;          // playit.gg tunnel agent, when the server is made public
    private BufferedWriter stdin;
    private Path dir;

    private volatile boolean starting, cancelled;

    public boolean isRunning() { return proc != null && proc.isAlive(); }
    /** Running, or still downloading / getting ready to start. */
    public boolean isBusy() { return starting || isRunning(); }
    public void markStarting() { starting = true; }
    public Path dir() { return dir; }

    /** Download (if needed) + start the server in its default per-version folder. */
    public void start(String version, String loader, int ramMb, Consumer<String> onLine) throws Exception {
        boolean fab = "fabric".equalsIgnoreCase(loader);
        start(version, loader, ramMb, 25565, "", false,
                Path.of("run", "server", (fab ? "fabric-" : "vanilla-") + version), onLine);
    }

    /** Download (if needed) + start the server in a specific folder. Streams console lines to onLine. */
    public void start(String version, String loader, int ramMb, int port, String bindIp, boolean tunnel,
                      Path serverDir, Consumer<String> onLine) throws Exception {
        starting = true;
        try {
            prepareAndRun(version, loader, ramMb, port, bindIp, tunnel, serverDir, onLine);
        } finally {
            starting = false;
        }
    }

    private void prepareAndRun(String version, String loader, int ramMb, int port, String bindIp, boolean tunnel,
                               Path serverDir, Consumer<String> onLine) throws Exception {
        boolean fabric = "fabric".equalsIgnoreCase(loader);
        dir = serverDir;
        Files.createDirectories(dir);
        Path jar = dir.resolve("server.jar");

        if (Files.exists(jar) && !isServerJarFor(jar, version, fabric)) {
            onLine.accept("The server file is for another version, getting " + version + "…");
            Files.delete(jar);
        }
        if (!Files.exists(jar)) {
            onLine.accept("Downloading " + (fabric ? "Fabric" : "vanilla") + " server for " + version + "…");
            String url = fabric ? fabricServerUrl(version) : vanillaServerUrl(version);
            Launcher.download(url, jar, null);
            onLine.accept("Server downloaded.");
        }
        Files.writeString(dir.resolve("eula.txt"), "eula=true\n");
        writeServerProperties(dir, port, bindIp, onLine);

        // Fabric servers get the Reality Tag server mod (+ Fabric API) auto-installed,
        // so Reality Client players show their "[Reality]" tag to everyone.
        if (fabric) installRealityServerMods(dir.resolve("mods"), version, onLine);

        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (ramMb > 0) { cmd.add("-Xmx" + ramMb + "m"); cmd.add("-Xms" + Math.min(ramMb, 1024) + "m"); }
        cmd.add("-jar");
        cmd.add("server.jar");
        cmd.add("nogui");

        if (cancelled) { onLine.accept("== Server stopped =="); return; }
        onLine.accept("Starting server…");
        proc = new ProcessBuilder(cmd).directory(dir.toAbsolutePath().toFile())
                .redirectErrorStream(true).start();
        stdin = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8));
        synchronized (LIVE) { LIVE.add(this); }

        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) onLine.accept(line);
            } catch (Exception ignored) { }
            synchronized (LIVE) { LIVE.remove(this); }
            onLine.accept("== Server stopped ==");
        }, "server-console");
        t.setDaemon(true);
        t.start();

        if (tunnel) startTunnel(port, onLine);
    }

    /**
     * Start a playit.gg tunnel agent so the server is reachable from anywhere (no port
     * forwarding). Downloads the official agent on first use. The agent prints a claim
     * link the first time — open it to sign in to playit.gg and point the tunnel at
     * {@code 127.0.0.1:<port>}; your public address then shows on your playit dashboard.
     */
    private void startTunnel(int port, Consumer<String> onLine) {
        try {
            Path pdir = Path.of("run", "playit");
            Files.createDirectories(pdir);
            boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
            Path exe = pdir.resolve(win ? "playit.exe" : "playit");
            if (!Files.exists(exe)) {
                onLine.accept("== Setting up playit.gg tunnel (first time) ==");
                String url = playitAgentUrl(win);
                onLine.accept("Downloading tunnel agent…");
                Launcher.download(url, exe, null);
                if (!win) exe.toFile().setExecutable(true);
            }
            onLine.accept("Starting playit.gg tunnel — point it at 127.0.0.1:" + port
                    + " (watch below for a one-time claim link to sign in).");
            playit = new ProcessBuilder(exe.toAbsolutePath().toString())
                    .directory(pdir.toAbsolutePath().toFile())
                    .redirectErrorStream(true).start();
            Thread pt = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(playit.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) onLine.accept("[playit] " + line);
                } catch (Exception ignored) { }
            }, "playit-console");
            pt.setDaemon(true);
            pt.start();
        } catch (Exception e) {
            onLine.accept("(couldn't start playit.gg tunnel: " + e.getMessage() + ")");
        }
    }

    /** Find the Windows (or current-OS) playit agent download from the latest GitHub release. */
    private static String playitAgentUrl(boolean win) throws Exception {
        String api = "https://api.github.com/repos/playit-cloud/playit-agent/releases/latest";
        JsonObject rel = GSON.fromJson(Launcher.getString(api), JsonObject.class);
        JsonArray assets = rel.getAsJsonArray("assets");
        String fallback = null;
        for (JsonElement e : assets) {
            JsonObject a = e.getAsJsonObject();
            String n = a.get("name").getAsString().toLowerCase();
            String dl = a.get("browser_download_url").getAsString();
            if (win) {
                if (n.contains("windows") && n.endsWith(".exe")) {
                    if (n.contains("signed")) return dl;   // prefer the signed build
                    fallback = dl;
                }
            } else if (n.contains("linux") && (n.contains("amd64") || n.contains("x86_64"))
                       && !n.endsWith(".deb") && !n.endsWith(".rpm")) {
                return dl;
            }
        }
        if (fallback != null) return fallback;
        throw new RuntimeException("No playit agent build found for this OS");
    }

    /** Send a console command to the running server. */
    public void send(String command) {
        if (stdin == null) return;
        try { stdin.write(command); stdin.newLine(); stdin.flush(); } catch (Exception ignored) { }
    }

    /** Graceful stop (sends /stop; force-kills after a moment if needed). */
    public void stop() {
        if (proc == null) { cancelled = true; return; }      // still downloading: don't start it afterwards
        new Thread(this::stopAndWait, "server-stopper").start();
    }

    /** Sends /stop and waits while the world saves; only a server that hangs is force-closed. */
    private void stopAndWait() {
        cancelled = true;
        try { if (playit != null) { playit.destroyForcibly(); playit = null; } } catch (Exception ignored) { }
        Process p = proc;
        if (p == null) return;
        send("stop");
        try { if (!p.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly(); }
        catch (InterruptedException e) { p.destroyForcibly(); }
    }

    /** Stops every hosted server and waits for their worlds to save. */
    static void stopAll() {
        List<ServerHost> all;
        synchronized (LIVE) { all = new ArrayList<>(LIVE); }
        List<Thread> stoppers = all.stream().map(h -> Thread.ofVirtual().start(h::stopAndWait)).toList();
        for (Thread t : stoppers) try { t.join(); } catch (InterruptedException e) { return; }
    }

    /** Whether server.jar is this version and loader (it says so inside). Unknown jars are left as they are. */
    static boolean isServerJarFor(Path jar, String version, boolean fabric) {
        try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
            var fabricInfo = zip.getEntry("install.properties");
            if (fabricInfo != null) {
                java.util.Properties p = new java.util.Properties();
                try (var in = zip.getInputStream(fabricInfo)) { p.load(in); }
                return fabric && version.equals(p.getProperty("game-version", version));
            }
            var vanillaInfo = zip.getEntry("version.json");
            if (vanillaInfo != null) {
                try (var in = zip.getInputStream(vanillaInfo)) {
                    JsonObject v = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
                    return !fabric && version.equals(v.get("id").getAsString());
                }
            }
            return true;
        } catch (Exception damaged) {
            return false;
        }
    }

    /**
     * Write the chosen port / bind address into {@code server.properties}, preserving any
     * other settings already there. Blank bindIp = listen on all networks (the usual case).
     */
    private static void writeServerProperties(Path dir, int port, String bindIp, Consumer<String> onLine) {
        try {
            Path pf = dir.resolve("server.properties");
            java.util.Properties props = new java.util.Properties();
            if (Files.exists(pf)) {
                try (var in = Files.newInputStream(pf)) { props.load(in); }
            }
            int p = (port >= 1 && port <= 65535) ? port : 25565;
            String ip = bindIp == null ? "" : bindIp.trim();
            props.setProperty("server-port", String.valueOf(p));
            props.setProperty("server-ip", ip);
            try (var out = Files.newOutputStream(pf)) { props.store(out, "Reality Client hosted server"); }
            onLine.accept("Listening on " + (ip.isEmpty() ? "all networks" : ip) + " : " + p);
        } catch (Exception e) {
            onLine.accept("(couldn't write server.properties: " + e.getMessage() + ")");
        }
    }

    /** This PC's LAN address, for friends on the same network. */
    public static String localIp() {
        try { return InetAddress.getLocalHost().getHostAddress(); }
        catch (Exception e) { return "127.0.0.1"; }
    }

    /**
     * Drops the bundled Reality server mod(s) from {@code reality-content/mods/server/}
     * into a hosted Fabric server's {@code mods/} folder, then makes sure Fabric API
     * (which those mods need) is present. Best-effort: logged and skipped on any error.
     */
    private static void installRealityServerMods(Path modsDir, String version, Consumer<String> onLine) {
        try {
            Files.createDirectories(modsDir);
            // Mods this launcher put here for another Minecraft version would stop the server from starting.
            try (Stream<Path> s = Files.list(modsDir)) {
                for (Path p : s.filter(x -> x.getFileName().toString().endsWith(".jar")).toList()) {
                    String id = Mods.modId(p);
                    if ((id.equals("fabric-api") || id.equals("realitytagserver")) && !Mods.isFor(p, version)) Files.delete(p);
                }
            }
            Path bundle = Path.of("reality-content", "mods", "server");
            if (Files.isDirectory(bundle)) {
                List<Path> jars;
                try (Stream<Path> s = Files.list(bundle)) {
                    jars = s.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar")).toList();
                }
                for (Path src : jars) {
                    if (!Mods.isFor(src, version)) {
                        onLine.accept("Skipped " + src.getFileName() + " (it isn't made for " + version + ")");
                        continue;
                    }
                    Files.copy(src, modsDir.resolve(src.getFileName().toString()),
                            StandardCopyOption.REPLACE_EXISTING);
                    onLine.accept("Installed server mod: " + src.getFileName());
                }
            }
            onLine.accept("Checking Fabric API…");
            Mods.ensureDependencies(modsDir, version);
        } catch (Exception e) {
            onLine.accept("(couldn't auto-install Reality server mods: " + e.getMessage() + ")");
        }
    }

    // ---- server jar URLs ----

    private static String vanillaServerUrl(String version) throws Exception {
        JsonObject manifest = GSON.fromJson(Launcher.getString(MANIFEST), JsonObject.class);
        String versionUrl = null;
        for (JsonElement e : manifest.getAsJsonArray("versions")) {
            JsonObject v = e.getAsJsonObject();
            if (v.get("id").getAsString().equals(version)) { versionUrl = v.get("url").getAsString(); break; }
        }
        if (versionUrl == null) throw new RuntimeException("Version not found: " + version);
        JsonObject vj = GSON.fromJson(Launcher.getString(versionUrl), JsonObject.class);
        JsonObject downloads = vj.getAsJsonObject("downloads");
        if (!downloads.has("server")) throw new RuntimeException("No server jar for " + version);
        return downloads.getAsJsonObject("server").get("url").getAsString();
    }

    private static String fabricServerUrl(String version) throws Exception {
        JsonArray loaders = GSON.fromJson(Launcher.getString(FABRIC + "/loader/" + version), JsonArray.class);
        if (loaders == null || loaders.isEmpty()) throw new RuntimeException("Fabric has no loader for " + version);
        String loader = loaders.get(0).getAsJsonObject().getAsJsonObject("loader").get("version").getAsString();
        JsonArray installers = GSON.fromJson(Launcher.getString(FABRIC + "/installer"), JsonArray.class);
        String installer = installers.get(0).getAsJsonObject().get("version").getAsString();
        return FABRIC + "/loader/" + version + "/" + loader + "/" + installer + "/server/jar";
    }
}
