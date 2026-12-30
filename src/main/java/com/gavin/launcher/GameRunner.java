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
                    session = Auth.refresh(app.clientId(), acct.refreshToken, m -> System.out.println("  " + m));
                    Config.Account stored = app.config.findAccount(acct.name);   // update token, keep active unchanged
                    if (stored != null) { stored.uuid = session.uuid; stored.refreshToken = session.refreshToken; }
                    app.config.save();
                } catch (Exception authEx) {
                    session = authEx instanceof java.io.IOException && !Launcher.hasInternet()
                            ? Auth.offlineSession(acct) : null;
                    if (session == null) {
                        System.out.println("!! sign-in failed: " + authEx.getMessage());
                        SwingUtilities.invokeLater(() ->
                                app.info("Couldn't sign in as " + acct.name + ". Re-add that account in Settings."));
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
                final Auth.Session fs = session;
                SwingUtilities.invokeLater(() -> {
                    app.progress.setIndeterminate(true);
                    app.progress.setString(fs.name + " playing " + p.name
                            + (offline ? " (no internet, singleplayer only)" : ""));
                    if (app.config.minimizeOnPlay && app.frame != null) app.frame.setState(Frame.ICONIFIED);
                });
                long startedAt = System.currentTimeMillis();
                Launcher.launch(v, p.version, fs.name, gameDir, p.ramMb, fabric, fs, p.name); // blocks until it closes
                checkCrash(gameDir, startedAt);
            } catch (Launcher.NotDownloadedException ex) {
                System.out.println("!! " + ex.getMessage());
                SwingUtilities.invokeLater(() -> app.info(ex.getMessage()));
            } catch (Exception ex) {
                System.out.println("!! " + ex);
                for (StackTraceElement s : ex.getStackTrace()) System.out.println("    at " + s);
            } finally {
                app.accountsInUse.remove(acct.name);
                app.profilesRunning.remove(p.name);
                app.launchingCount--;
                app.launchThreads.remove(p.name);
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

    void stopProfile(Config.Profile p) {
        Thread t = app.launchThreads.get(p.name);
        if (t != null) t.interrupt();   // cancel a launch still signing in / downloading
        Launcher.stop(p.name);          // kill the game if it already started
    }

    /** After a game closes, if it wrote a fresh crash report, show it. */
    void checkCrash(Path gameDir, long since) {
        try {
            Path cr = gameDir.resolve("crash-reports");
            if (!Files.isDirectory(cr)) return;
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
            }
        } catch (Exception ignored) { }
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
