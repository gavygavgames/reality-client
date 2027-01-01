package com.gavin.launcher;

import com.google.gson.JsonObject;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** Starting and stopping the game for a profile, and showing crash reports. */
final class GameRunner {
    final LauncherGui app;
    GameRunner(LauncherGui app) { this.app = app; }

    void onPlay() { playProfile(app.config.selected()); }

    /** Launch a profile. Each concurrent instance must use a different Microsoft account. */
    void playProfile(Config.Profile p) {
        if (p == null) return;

        // pressing Play makes that profile the active one
        app.config.selectedProfile = p.name;
        p.lastPlayed = System.currentTimeMillis();
        app.config.save();
        app.profilesTab.refreshProfiles();

        // Microsoft sign-in is required to play.
        if (app.config.accounts.isEmpty()) {
            app.info("Add your Microsoft account first — click \"Sign in\" (bottom-left) or Settings → Accounts.");
            app.showCard("settings");
            return;
        }
        if (app.profilesRunning.contains(p.name)) { app.info("\"" + p.name + "\" is already running."); return; }

        // pick an account not already in-game
        Config.Account account;
        java.util.List<Config.Account> free = new ArrayList<>();
        for (Config.Account a : app.config.accounts) if (!app.accountsInUse.contains(a.name)) free.add(a);
        if (app.accountsInUse.isEmpty()) {
            if (app.config.askAccountOnPlay && app.config.accounts.size() > 1) {
                // Google-style chooser — pick which account to play as.
                Config.Account chosen = app.accountsUi.pickAccount("Play \"" + p.name + "\" as…", free);
                if (chosen == null) return;   // cancelled Play (or they went to add one)
                account = chosen;
                app.config.activeAccount = account.name;   // reflect the choice in the UI
                app.config.save();
                app.accountsUi.refreshAccount();
            } else {
                account = app.config.activeAcct() != null ? app.config.activeAcct() : free.get(0);
            }
        } else {
            if (free.isEmpty()) {
                app.info("All your accounts are already in-game.\nAdd another Microsoft account "
                        + "(click your account, bottom-left → Add another account) to run more profiles at once.");
                return;
            }
            // another profile is running → must use a different, free account
            Config.Account chosen = app.accountsUi.pickAccount("Pick a different account for \"" + p.name + "\"", free);
            if (chosen == null) return;
            account = chosen;
        }
        final Config.Account acct = account;

        app.accountsInUse.add(acct.name);
        app.profilesRunning.add(p.name);
        app.launchingCount++;
        app.profilesTab.refreshProfiles();      // show RUNNING on that card
        updateLaunchUI();
        app.log.append("\n");
        Launcher.progressListener = (phase, done, total) -> SwingUtilities.invokeLater(() -> {
            app.progress.setIndeterminate(false);
            app.progress.setMaximum(Math.max(1, total));
            app.progress.setValue(done);
            app.progress.setStringPainted(true);
            app.progress.setString(phase + "  " + done + "/" + total);
        });
        Thread playThread = new Thread(() -> {
            // Java for this launch: the profile's own override, else the per-version Java
            // (Settings), else falls through to the global Settings Java / bundled JDK.
            String jv = (p.javaPath != null && !p.javaPath.isBlank()) ? p.javaPath
                    : app.config.javaByVersion.getOrDefault(p.version, "");
            Launcher.JAVA_OVERRIDE_LOCAL.set(jv);
            try {
                Auth.Session session;
                try {
                    System.out.println("== Signing in as " + acct.name + " ==");
                    session = signIn(acct);
                    Config.Account stored = app.config.findAccount(acct.name);   // update token, keep active unchanged
                    if (stored != null) { stored.uuid = session.uuid; stored.refreshToken = session.refreshToken; }
                    app.config.save();
                } catch (InterruptedException stopped) {
                    throw stopped;
                } catch (Exception authEx) {
                    session = authEx instanceof java.io.IOException && !Launcher.hasInternet()
                            ? Auth.offlineSession(acct) : null;
                    if (session == null) {
                        System.out.println("!! sign-in failed: " + authEx.getMessage());
                        SwingUtilities.invokeLater(() ->
                                app.info(needsNewSignIn(authEx)
                                        ? "Microsoft wants you to sign in again as " + acct.name + ".\nAdd that account again in Settings."
                                        : "Couldn't sign in as " + acct.name + " right now. Your account is fine.\n"
                                          + "Microsoft or Mojang may be having problems, so try again in a few minutes.\n\n(" + reason(authEx) + ")"));
                        return;
                    }
                    System.out.println("== No internet: playing offline as " + acct.name + ", singleplayer only ==");
                }
                final boolean offline = session.offline;
                JsonObject v = offline ? Launcher.installOffline(p.version) : Launcher.install(p.version);
                if (offline && !Launcher.canDisableMultiplayer(p.version)) {
                    SwingUtilities.invokeLater(() -> app.info("Minecraft " + p.version
                            + " is too old to be limited to singleplayer, so it needs internet to start."));
                    return;
                }
                Fabric.Spec fabric = null;
                if ("fabric".equalsIgnoreCase(p.loader)) {
                    System.out.println("== Setting up Fabric ==");
                    fabric = offline ? Fabric.installOffline(p.version) : Fabric.install(p.version);
                }
                SharedFolders.linkProfile(p);   // packs/shaders/schematics/screenshots shared by all profiles
                Path gameDir = LauncherGui.ROOT.resolve(p.gameDir);
                if (app.config.backupWorlds) {
                    SwingUtilities.invokeLater(() -> { app.progress.setIndeterminate(true); app.progress.setString("Checking world backups…"); });
                    WorldBackups.backupChanged(gameDir, true);
                }
                final Auth.Session fs = session;
                SwingUtilities.invokeLater(() -> {
                    app.progress.setIndeterminate(true);
                    app.progress.setString(fs.name + " playing " + p.name
                            + (offline ? " (no internet, singleplayer only)" : ""));
                    if (app.config.minimizeOnPlay && app.frame != null) app.frame.setState(Frame.ICONIFIED);
                });
                long startedAt = System.currentTimeMillis();
                Launcher.CHECKED.save();
                int code = Launcher.launch(v, p.version, fs.name, gameDir, p.ramMb, fabric, fs, p.name); // blocks until it closes
                if (app.config.backupWorlds) new Thread(() -> {
                    try { WorldBackups.backupChanged(gameDir, true); } catch (InterruptedException ignored) { }
                }, "world-backup").start();
                if (code != 0 && !stopping.contains(p.name)) Launcher.CHECKED.forget();   // check every file again next time
                if (!checkCrash(gameDir, startedAt) && code != 0 && !stopping.contains(p.name)) {
                    SwingUtilities.invokeLater(() -> {
                        if (app.confirm("Minecraft (" + p.name + ") closed because of a problem (code " + code + ").\n"
                                + "Do you want to see its logs?")) app.showCard("logs");
                    });
                }
            } catch (InterruptedException stopped) {
                System.out.println("== Launch cancelled ==");
            } catch (Launcher.NotDownloadedException ex) {
                System.out.println("!! " + ex.getMessage());
                SwingUtilities.invokeLater(() -> app.info(ex.getMessage()));
            } catch (Exception ex) {
                if (stopping.contains(p.name)) { System.out.println("== Launch cancelled =="); return; }
                System.out.println("!! " + ex);
                for (StackTraceElement s : ex.getStackTrace()) System.out.println("    at " + s);
                SwingUtilities.invokeLater(() -> app.info("Couldn't start \"" + p.name + "\".\n\n" + reason(ex)));
            } finally {
                app.accountsInUse.remove(acct.name);
                app.profilesRunning.remove(p.name);
                app.launchingCount--;
                app.launchThreads.remove(p.name);
                stopping.remove(p.name);
                Launcher.progressListener = null;
                SwingUtilities.invokeLater(() -> { app.profilesTab.refreshProfiles(); updateLaunchUI(); });
            }
        }, "play-" + p.name);
        app.launchThreads.put(p.name, playThread);
        playThread.start();
    }

    void updateLaunchUI() {
        boolean busy = app.launchingCount > 0;
        app.progress.setVisible(busy);
        app.progress.setIndeterminate(busy);
        app.progress.setStringPainted(busy);
        if (app.runningLabel != null) {
            int n = app.profilesRunning.size();
            app.runningLabel.setText(n == 0 ? "No running instances"
                    : n + (n == 1 ? " running instance" : " running instances"));
        }
    }

    /** Profiles the player pressed Stop on, so their exit isn't reported as a problem. */
    private final java.util.Set<String> stopping = java.util.concurrent.ConcurrentHashMap.newKeySet();

    void stopProfile(Config.Profile p) {
        Thread t = app.launchThreads.get(p.name);
        if (t == null) return;
        if (!stopping.add(p.name)) {          // pressed again: it isn't reacting
            if (Launcher.isRunning(p.name) && app.confirm("\"" + p.name + "\" is still saving and closing.\n"
                    + "Force it to close now? Anything not saved yet is lost.")) Launcher.kill(p.name);
            return;
        }
        if (!Launcher.isRunning(p.name)) { t.interrupt(); return; }   // still signing in / downloading
        app.progress.setString("Saving and closing " + p.name + "…");
        new Thread(() -> Launcher.stop(p.name), "stop-" + p.name).start();
    }

    /** Signs in with the saved token; one short network hiccup is tried again. */
    private Auth.Session signIn(Config.Account acct) throws Exception {
        try {
            return Auth.refresh(app.clientId(), acct.refreshToken, m -> System.out.println("  " + m));
        } catch (InterruptedException stopped) {
            throw stopped;
        } catch (Exception first) {
            if (needsNewSignIn(first)) throw first;
            System.out.println("  (sign-in hiccup, trying once more: " + reason(first) + ")");
            Thread.sleep(2000);
            return Auth.refresh(app.clientId(), acct.refreshToken, m -> System.out.println("  " + m));
        }
    }

    /** True when Microsoft rejected the saved sign-in itself, not when a server is just down. */
    static boolean needsNewSignIn(Exception e) {
        String m = String.valueOf(e.getMessage());
        return m.contains("invalid_grant") || m.contains("interaction_required") || m.contains("Xbox")
                || m.contains("child account") || m.contains("own Minecraft");
    }

    static String reason(Exception e) {
        String m = e.getMessage();
        if (e instanceof java.net.ConnectException || e instanceof java.net.UnknownHostException
                || e instanceof java.net.http.HttpTimeoutException) return "Couldn't reach the download servers. Check your internet.";
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m.length() > 300 ? m.substring(0, 300) + "…" : m;
    }

    /** After a game closes, if it wrote a fresh crash report, show it. Returns whether there was one. */
    boolean checkCrash(Path gameDir, long since) {
        try {
            Path cr = gameDir.resolve("crash-reports");
            if (!Files.isDirectory(cr)) return false;
            Path newest = null; long newestT = 0;
            try (Stream<Path> s = Files.list(cr)) {
                for (Path p : (Iterable<Path>) s::iterator) {
                    if (!p.getFileName().toString().endsWith(".txt")) continue;
                    long m = Files.getLastModifiedTime(p).toMillis();
                    if (m >= since && m > newestT) { newestT = m; newest = p; }
                }
            }
            if (newest != null) {
                final Path file = newest;
                final String content = Files.readString(newest);
                SwingUtilities.invokeLater(() -> showCrash(file, content));
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    void showCrash(Path file, String content) {
        JTextArea ta = new JTextArea(content);
        ta.setEditable(false);
        ta.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        ta.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(660, 440));
        Object[] opts = {"Open crash folder", "Close"};
        int r = JOptionPane.showOptionDialog(app.frame, sp, "Minecraft crashed — " + file.getFileName(),
                JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, opts, "Close");
        if (r == 0) { app.openFolderPath(file.getParent()); }
    }
}
