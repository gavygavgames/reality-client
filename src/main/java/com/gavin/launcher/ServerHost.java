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
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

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
            }
        }, "server-shutdown"));
    }

    private Process proc;
    private BufferedWriter stdin;
    private Path dir;

    public boolean isRunning() { return proc != null && proc.isAlive(); }
    public Path dir() { return dir; }

    /** Download (if needed) + start the server. Streams console lines to onLine. */
    public void start(String version, String loader, int ramMb, Consumer<String> onLine) throws Exception {
        boolean fabric = "fabric".equalsIgnoreCase(loader);
        dir = Path.of("run", "server", (fabric ? "fabric-" : "vanilla-") + version);
        Files.createDirectories(dir);
        Path jar = dir.resolve("server.jar");

        if (!Files.exists(jar)) {
            onLine.accept("Downloading " + (fabric ? "Fabric" : "vanilla") + " server for " + version + "…");
            String url = fabric ? fabricServerUrl(version) : vanillaServerUrl(version);
            Launcher.download(url, jar, null);
            onLine.accept("Server downloaded.");
        }
        Files.writeString(dir.resolve("eula.txt"), "eula=true\n");

        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (ramMb > 0) { cmd.add("-Xmx" + ramMb + "m"); cmd.add("-Xms" + Math.min(ramMb, 1024) + "m"); }
        cmd.add("-jar");
        cmd.add("server.jar");
        cmd.add("nogui");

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
    }

    /** Send a console command to the running server. */
    public void send(String command) {
        if (stdin == null) return;
        try { stdin.write(command); stdin.newLine(); stdin.flush(); } catch (Exception ignored) { }
    }

    /** Graceful stop (sends /stop; force-kills after a moment if needed). */
    public void stop() {
        if (proc == null) return;
        send("stop");
        Process p = proc;
        new Thread(() -> {
            try { if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly(); }
            catch (Exception e) { p.destroyForcibly(); }
        }, "server-stopper").start();
    }

    /** This PC's LAN address, for friends on the same network. */
    public static String localIp() {
        try { return InetAddress.getLocalHost().getHostAddress(); }
        catch (Exception e) { return "127.0.0.1"; }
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
