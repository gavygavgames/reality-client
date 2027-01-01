package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs Modrinth modpacks (.mrpack files) as a new profile. */
final class Modpacks {
    private Modpacks() { }

    private static final Gson GSON = new Gson();
    /** The only sites a modpack may download from, as Modrinth's own rules say. */
    private static final Set<String> SITES = Set.of("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");

    interface Progress { void update(int done, int total); }
    private interface Source { Path file() throws Exception; }

    /** Installs the newest version of a Modrinth modpack, with a progress window. */
    static void installFromModrinth(LauncherGui app, String slug, String title) {
        run(app, title, () -> {
            Path tmp = Files.createTempFile("modpack", ".mrpack");
            Mods.downloadNewest(slug, null, "fabric", tmp);
            return tmp;
        }, true);
    }

    static void installFromFile(LauncherGui app, Path file) { run(app, file.getFileName().toString(), () -> file, false); }

    private static void run(LauncherGui app, String title, Source source, boolean temporary) {
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        bar.setStringPainted(true);
        bar.setString("Downloading…");
        bar.setPreferredSize(new Dimension(380, 24));
        JButton cancel = app.smallButton("Cancel");
        JPanel form = new JPanel(new BorderLayout(0, 12));
        form.setBorder(new EmptyBorder(18, 20, 16, 20));
        form.add(new JLabel("Installing " + title), BorderLayout.NORTH);
        form.add(bar, BorderLayout.CENTER);
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        south.add(cancel);
        form.add(south, BorderLayout.SOUTH);
        JDialog d = new JDialog(app.frame, "Modpack", false);
        d.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        d.setContentPane(form);
        d.pack();
        d.setLocationRelativeTo(app.frame);

        Thread t = new Thread(() -> {
            String msg;
            Path file = null;
            try {
                file = source.file();
                Config.Profile p = install(app, file, (done, total) -> SwingUtilities.invokeLater(() -> {
                    bar.setIndeterminate(false);
                    bar.setMaximum(total);
                    bar.setValue(done);
                    bar.setString(done + " of " + total + " files");
                }));
                msg = p.name + " is ready. It's a new profile for Minecraft " + p.version + ".";
            } catch (InterruptedException stopped) {
                msg = null;
            } catch (Exception ex) {
                msg = "The modpack wasn't installed.\n\n" + GameRunner.reason(ex);
            } finally {
                if (temporary && file != null) try { Files.deleteIfExists(file); } catch (IOException ignored) { }
            }
            String done = msg;
            SwingUtilities.invokeLater(() -> {
                d.dispose();
                app.profilesTab.refreshProfiles();
                if (done != null) app.info(done);
            });
        }, "modpack");
        cancel.addActionListener(e -> { cancel.setEnabled(false); bar.setString("Cancelling…"); t.interrupt(); });
        d.setVisible(true);
        t.start();
    }

    private record Download(Path dest, String url, String sha1) { }

    /** Builds the whole profile first and only then adds it, so a failed install leaves nothing behind. */
    static Config.Profile install(LauncherGui app, Path mrpack, Progress progress) throws Exception {
        try (ZipFile zip = new ZipFile(mrpack.toFile())) {
            ZipEntry entry = zip.getEntry("modrinth.index.json");
            if (entry == null) throw new IOException("this isn't a Modrinth modpack file");
            JsonObject index;
            try (InputStream in = zip.getInputStream(entry)) {
                index = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
            }
            JsonObject needs = index.getAsJsonObject("dependencies");
            for (String other : List.of("forge", "neoforge", "quilt-loader"))
                if (needs.has(other)) throw new IOException("this modpack is made for " + other.replace("-loader", "")
                        + ", and Reality Client only runs Fabric mods");

            String name = freeName(app.config, index.get("name").getAsString());
            Config.Profile p = new Config.Profile(name, needs.get("minecraft").getAsString(),
                    needs.has("fabric-loader") ? "fabric" : "vanilla", app.config.defaultRamMb);
            p.gameDir = app.config.freeGameDir(name, true);
            p.category = "Modpack";
            Path dir = LauncherGui.ROOT.resolve(p.gameDir).toAbsolutePath().normalize();
            try {
                SharedFolders.linkProfile(p);      // its packs and shaders land in the shared folders
                List<Download> downloads = new ArrayList<>();
                for (JsonElement e : index.getAsJsonArray("files")) {
                    JsonObject f = e.getAsJsonObject();
                    if (f.has("env") && f.getAsJsonObject("env").has("client")
                            && "unsupported".equals(f.getAsJsonObject("env").get("client").getAsString())) continue;
                    String url = f.getAsJsonArray("downloads").get(0).getAsString();
                    URI uri = URI.create(url);
                    if (!"https".equals(uri.getScheme()) || !SITES.contains(uri.getHost()))
                        throw new IOException("this modpack wants to download from a site that isn't allowed: " + uri.getHost());
                    downloads.add(new Download(inside(dir, f.get("path").getAsString()), url,
                            f.getAsJsonObject("hashes").get("sha1").getAsString()));
                }
                downloadAll(downloads, progress);
                for (String folder : List.of("overrides/", "client-overrides/")) unpack(zip, folder, dir);
            } catch (Exception ex) {
                SharedFolders.unlinkProfile(dir);
                LauncherGui.deleteRecursively(dir);
                throw ex;
            }
            app.config.profiles.add(p);
            app.config.selectedProfile = p.name;
            app.config.save();
            return p;
        }
    }

    private static void downloadAll(List<Download> downloads, Progress progress) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (Download d : downloads) jobs.add(pool.submit(() -> {
                if (!isOthersFile(d.dest)) Launcher.download(d.url, d.dest, d.sha1);
                return null;
            }));
            int done = 0;
            for (Future<?> job : jobs) {
                try { job.get(); }
                catch (java.util.concurrent.ExecutionException ex) { throw (Exception) ex.getCause(); }
                progress.update(++done, jobs.size());
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private static void unpack(ZipFile zip, String folder, Path dir) throws IOException {
        for (ZipEntry e : zip.stream().filter(x -> !x.isDirectory() && x.getName().startsWith(folder)).toList()) {
            Path dest = inside(dir, e.getName().substring(folder.length()));
            if (isOthersFile(dest)) continue;
            Files.createDirectories(dest.getParent());
            try (InputStream in = zip.getInputStream(e)) { Files.copy(in, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        }
    }

    /** A pack or shader with this name that was already there: every profile shares those, so it's never replaced. */
    private static boolean isOthersFile(Path dest) throws IOException {
        for (Path p = dest.getParent(); p != null && p.getParent() != null; p = p.getParent())
            if (SharedFolders.isSharedName(p.getFileName().toString()) && SharedFolders.isLink(p)) return Files.exists(dest);
        return false;
    }

    /** The place of a modpack file in the profile. Paths that try to leave the profile are refused. */
    private static Path inside(Path dir, String path) throws IOException {
        Path p = dir.resolve(path).normalize();
        if (!p.startsWith(dir) || p.equals(dir)) throw new IOException("this modpack has an unsafe file path: " + path);
        return p;
    }

    private static String freeName(Config config, String name) {
        String base = name.isBlank() ? "Modpack" : name.trim(), free = base;
        for (int i = 2; ; i++) {
            String check = free;
            if (config.profiles.stream().noneMatch(p -> p.name.equalsIgnoreCase(check))) return free;
            free = base + " " + i;
        }
    }
}
