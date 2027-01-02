package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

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

    ServerHost() { }
    /** Only for backing up a server that isn't running. */
    ServerHost(Path dir) { this.dir = dir; }

    // what the server is doing now, read from its console
    final Set<String> players = new ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);
    volatile boolean ready;                  // finished starting
    volatile double msPerTick = -1;          // -1 = not known yet
    volatile String publicAddress = "";      // the tunnel's address, once it says so
    volatile long startedAt;
    /** Told when the server has ended, with whether that was a crash. */
    interface End { void ended(boolean crashed); }
    volatile End onEnd = crashed -> { };
    private Path backupDir;                  // null = no automatic backups
    private volatile boolean finishing;      // ended, but its last backup isn't done
    private volatile Thread console;
    private volatile long askedTicks;
    private volatile CountDownLatch saved = new CountDownLatch(1);

    static final int KEEP_BACKUPS = 5, BACKUP_HOURS = 6;
    private static final Pattern LINE = Pattern.compile("^\\[[^\\]]*] \\[Server thread/INFO](?: \\([^)]*\\))?: (?:System chat: )?(.*)$");
    private static final Pattern JOINED = Pattern.compile("(\\.?\\w{1,16}) (joined|left) the game");
    private static final Pattern TICK = Pattern.compile("Average time per tick: ([\\d.,]+) ?ms.*");
    private static final Pattern TUNNEL = Pattern.compile("\\b((?:[\\w-]+\\.)+(?:playit\\.gg|ply\\.gg|joinmc\\.link|playit\\.plus)(?::\\d+)?)(?![\\w/.-])");

    /** Notices joins, saves and speed in a console line. False = an answer to our own question, not for the console. */
    boolean notice(String line) {
        boolean asked = System.currentTimeMillis() - askedTicks < 4000;
        var t = TICK.matcher(line);        // 26.3 prints this part on a line of its own
        if (asked && t.matches()) return speed(t.group(1));
        var m = LINE.matcher(line);
        if (!m.matches()) return true;
        String said = m.group(1);
        var j = JOINED.matcher(said);
        if (j.matches()) { if (j.group(2).equals("joined")) players.add(j.group(1)); else players.remove(j.group(1)); }
        if (said.startsWith("Done (")) ready = true;
        if (said.startsWith("Saved the game")) saved.countDown();
        if (!asked) return true;
        t = TICK.matcher(said);
        if (t.matches()) return speed(t.group(1));
        return !said.startsWith("The game is running normally") && !said.startsWith("Target tick rate") && !said.startsWith("Percentiles:");
    }

    private boolean speed(String ms) { msPerTick = Double.parseDouble(ms.replace(',', '.')); return false; }

    static String tunnelAddress(String line) {
        var a = TUNNEL.matcher(line);
        return a.find() ? a.group(1) : "";
    }

    /** Asks how long a tick takes; the answer ends up in {@link #msPerTick}. */
    void askSpeed() {
        if (!isRunning() || !ready) return;
        askedTicks = System.currentTimeMillis();
        send("tick query");
    }

    /** Ticks per second from the time one tick takes; 20 is full speed. */
    static double ticksPerSecond(double ms) { return ms <= 50 ? 20 : 1000 / ms; }

    /** How much memory the server uses in MB, or -1. Asks Windows, so not for the UI thread. */
    long memoryMb() {
        if (!isRunning()) return -1;
        try {
            Process p = new ProcessBuilder("tasklist", "/FI", "PID eq " + proc.pid(), "/FO", "CSV", "/NH").redirectErrorStream(true).start();
            String[] parts = new String(p.getInputStream().readAllBytes()).trim().split("\",\"");
            return parts.length < 5 ? -1 : Long.parseLong(parts[4].replaceAll("\\D", "")) / 1024;
        } catch (Exception e) { return -1; }
    }

    void backUpInto(Path folder) { backupDir = folder; }

    /** Backs up the world if it changed. A running server saves first and pauses saving while it is copied. */
    synchronized String backUp(Path folder) throws Exception {
        Path world = ServerProps.world(dir);
        if (!Files.exists(world.resolve("level.dat"))) return "There is no world to back up yet.";
        boolean live = isRunning();
        try {
            if (live) {
                saved = new CountDownLatch(1);
                send("save-off");
                send("save-all flush");
                if (!saved.await(120, TimeUnit.SECONDS)) throw new IOException("the server didn't finish saving");
            }
            if (!WorldBackups.changedSince(world, WorldBackups.zips(folder))) return "Nothing changed since the last backup.";
            WorldBackups.zip(world, folder, KEEP_BACKUPS);
            return "World backed up.";
        } finally { if (live) send("save-on"); }
    }

    private void backUpQuietly(Consumer<String> onLine) {
        try { onLine.accept(backUp(backupDir)); }
        catch (Exception e) { onLine.accept("(couldn't back up the world: " + e.getMessage() + ")"); }
    }

    private Process proc;
    private Process playit;          // playit.gg tunnel agent, when the server is made public
    private BufferedWriter stdin;
    private Path dir;

    private volatile boolean starting, cancelled;

    public boolean isRunning() { return proc != null && proc.isAlive(); }
    /** Running, or still downloading / getting ready to start. */
    public boolean isBusy() { return starting || finishing || isRunning(); }
    public void markStarting() { starting = true; }
    public Path dir() { return dir; }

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
        startedAt = System.currentTimeMillis();
        finishing = true;
        stdin = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8));
        synchronized (LIVE) { LIVE.add(this); }

        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) if (notice(line)) onLine.accept(line);
            } catch (Exception ignored) { }
            int code = -1;
            try { code = proc.waitFor(); } catch (InterruptedException ignored) { }
            players.clear();
            boolean crashed = code != 0 && !cancelled;
            if (backupDir != null) backUpQuietly(onLine);
            try { if (playit != null) playit.destroyForcibly(); } catch (Exception ignored) { }
            synchronized (LIVE) { LIVE.remove(this); }
            finishing = false;
            onLine.accept(crashed ? "== Server crashed (code " + code + ") ==" : "== Server stopped ==");
            onEnd.ended(crashed);
        }, "server-console");
        t.setDaemon(true);
        console = t;
        t.start();
        if (backupDir != null) Thread.ofVirtual().start(() -> {
            try { while (!proc.waitFor(BACKUP_HOURS, TimeUnit.HOURS)) backUpQuietly(onLine); }
            catch (InterruptedException ignored) { }
        });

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
                    while ((line = r.readLine()) != null) {
                        if (!tunnelAddress(line).isEmpty()) publicAddress = tunnelAddress(line);
                        onLine.accept("[playit] " + line);
                    }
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
        try {
            if (!p.waitFor(90, TimeUnit.SECONDS)) p.destroyForcibly();
            if (console != null) console.join();       // until the last backup is done
        }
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
        try (var zip = new ZipFile(jar.toFile())) {
            var fabricInfo = zip.getEntry("install.properties");
            if (fabricInfo != null) {
                Properties p = new Properties();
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
            Properties props = new Properties();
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
