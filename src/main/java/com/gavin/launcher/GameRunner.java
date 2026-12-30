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
    GameRunner(LauncherGui app) {
        this.app = app;
        new javax.swing.Timer(MINUTE, e -> countPlaytime()).start();
    }

    private static final int MINUTE = 60_000;

    /** Counted every minute instead of at the end, so it isn't lost when the launcher closes with the game. */
    private void countPlaytime() {
        boolean any = false;
        for (Config.Profile p : app.config.profiles) if (Launcher.isRunning(p.name)) { p.playedMs += MINUTE; any = true; }
        if (any) app.config.save();
    }

    private static final int STEPS = 6;
    private volatile String step = "";

    /** Shows which step of starting the game this is. */
    private void step(int n, String what) {
        step = "Step " + n + " of " + STEPS + ":  " + what;
        String text = step;
        System.out.println("== " + text + " ==");
        SwingUtilities.invokeLater(() -> { app.progress.setIndeterminate(true); app.progress.setStringPainted(true); app.progress.setString(text); });
    }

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
            if (phase.equals(Launcher.STARTED)) {
                app.progress.setIndeterminate(true);
                app.progress.setString(acct.name + " is playing " + p.name);
                return;
            }
            app.progress.setIndeterminate(false);
            app.progress.setMaximum(Math.max(1, total));
            app.progress.setValue(done);
            app.progress.setStringPainted(true);
            app.progress.setString(step + "  (" + phase + " " + done + "/" + total + ")");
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
                    step(1, "Signing in as " + acct.name);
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
                step(2, "Checking game files");
                JsonObject v = offline ? Launcher.installOffline(p.version) : Launcher.install(p.version);
                if (offline && !Launcher.canDisableMultiplayer(p.version)) {
                    SwingUtilities.invokeLater(() -> app.info("Minecraft " + p.version
                            + " is too old to be limited to singleplayer, so it needs internet to start."));
                    return;
                }
                boolean modded = "fabric".equalsIgnoreCase(p.loader);
                step(3, modded ? "Setting up Java and Fabric" : "Setting up Java");
                if (jv.isBlank() && app.config.javaPath.isBlank()) Launcher.JAVA_OVERRIDE_LOCAL.set(JavaRuntimes.homeFor(v, offline));
                Fabric.Spec fabric = null;
                if (modded) {
                    fabric = offline ? Fabric.installOffline(p.version) : Fabric.install(p.version);
                }
                SharedFolders.linkProfile(p);   // packs/shaders/schematics/screenshots shared by all profiles
                Path gameDir = LauncherGui.ROOT.resolve(p.gameDir);
                step(4, "Checking mods");
                if (fabric != null && !checkMods(p, gameDir.resolve("mods"))) return;
                if (app.config.backupWorlds) {
                    step(5, "Backing up worlds");
                    WorldBackups.backupChanged(gameDir, true);
                }
                final Auth.Session fs = session;
                step(6, "Starting Minecraft" + (offline ? " (no internet, singleplayer only)" : ""));
                Launcher.EXTRA_JAVA_ARGS.set(Launcher.splitArgs(p.javaArgs));
                SwingUtilities.invokeLater(() -> {
                    if (app.config.minimizeOnPlay && app.frame != null) app.frame.setState(Frame.ICONIFIED);
                });
                long startedAt = System.currentTimeMillis();
                Launcher.CHECKED.save();
                int code = Launcher.launch(v, p.version, fs.name, gameDir,
                        Math.min(p.ramMb, LauncherGui.MAX_RAM_GB * 1024), fabric, fs, p.name); // blocks until it closes
                if (app.config.backupWorlds) new Thread(() -> {
                    try { WorldBackups.backupChanged(gameDir, true); } catch (InterruptedException ignored) { }
                }, "world-backup").start();
                if (code != 0 && !stopping.contains(p.name)) Launcher.CHECKED.forget();   // check every file again next time
                boolean quick = System.currentTimeMillis() - startedAt < 5000;
                if (!checkCrash(gameDir, startedAt) && code != 0 && !stopping.contains(p.name)) {
                    if (quick && !p.javaArgs.isBlank()) SwingUtilities.invokeLater(() -> app.info("Java couldn't start with the extra options of \"" + p.name
                            + "\":\n\n" + p.javaArgs + "\n\nChange or clear them in the profile's settings and try again."));
                    else explainExit(p, gameDir, code);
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

    /** Before starting: offers to turn off mods for another game version and to remove doubles. False = don't start. */
    private boolean checkMods(Config.Profile p, Path modsDir) throws Exception {
        List<Path> wrong = Mods.enabledJars(modsDir).stream()
                .filter(j -> !Mods.modId(j).isBlank() && !Mods.isFor(j, p.version)).toList();
        List<Doubles.Group> doubles = Doubles.mods(modsDir).stream()
                .filter(g -> g.copies().stream().noneMatch(wrong::contains)).toList();
        String seen = doubles.toString();
        boolean askDoubles = !doubles.isEmpty() && !seen.equals(doublesAsked.get(p.name));
        if (wrong.isEmpty() && !askDoubles) return true;
        boolean[] go = {true};
        SwingUtilities.invokeAndWait(() -> {
            if (!wrong.isEmpty()) go[0] = askWrongVersion(p, wrong);
            if (!go[0] || !askDoubles) return;
            doublesAsked.put(p.name, seen);       // "Not now" counts until something changes
            List<Path> remove = Doubles.ask(app, doubles);
            if (remove != null && !remove.isEmpty()) app.info(Doubles.remove(remove));
        });
        if (!go[0]) System.out.println("== Launch cancelled ==");
        SwingUtilities.invokeLater(app.contentTab::refreshMods);
        return go[0];
    }

    private final java.util.Map<String, String> doublesAsked = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean askWrongVersion(Config.Profile p, List<Path> wrong) {
        Object[] options = {"Turn them off and play", "Play anyway", "Cancel"};
        JOptionPane pane = new JOptionPane("These mods aren't made for Minecraft " + p.version + ":\n\n• "
                + String.join("\n• ", wrong.stream().map(Mods::displayName).toList())
                + "\n\nMinecraft probably won't start with them on.",
                JOptionPane.WARNING_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        app.showTop(pane, "Mods for another version");
        if (options[1].equals(pane.getValue())) return true;
        if (!options[0].equals(pane.getValue())) return false;
        for (Path j : wrong) if (!turnOff(j)) return false;
        return true;
    }

    private boolean turnOff(Path jar) {
        try {
            Files.move(jar, jar.resolveSibling(jar.getFileName() + ".disabled"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception ex) {
            app.info("Couldn't turn off " + jar.getFileName() + ". Close Minecraft and try again.");
            return false;
        }
    }

    /** The game stopped with an error but no crash report: use what Fabric or the log says about it. */
    private void explainExit(Config.Profile p, Path gameDir, int code) {
        String log = "";
        try { log = new String(Files.readAllBytes(gameDir.resolve("logs").resolve("latest.log")), java.nio.charset.StandardCharsets.UTF_8); }
        catch (Exception ignored) { }
        String advice = CrashHelper.fabricAdvice(log);
        SwingUtilities.invokeLater(() -> {
            if (app.confirm("Minecraft (" + p.name + ") closed because of a problem (code " + code + ").\n"
                    + (advice == null ? "" : "\nYour mods don't fit together:\n" + advice + "\n")
                    + "\nDo you want to see its logs?")) app.showCard("logs");
        });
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
                final Path suspect = CrashHelper.suspect(content, Mods.enabledJars(gameDir.resolve("mods")));
                SwingUtilities.invokeLater(() -> showCrash(file, content, suspect));
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    void showCrash(Path file, String content, Path suspect) {
        JTextArea ta = new JTextArea(content);
        ta.setEditable(false);
        ta.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        ta.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(660, 440));
        String mod = suspect == null ? null : Mods.modName(suspect);
        JPanel form = new JPanel(new BorderLayout(0, 10));
        form.add(new JLabel(mod == null ? "Minecraft crashed. The report doesn't point at one mod."
                : "<html>Minecraft crashed. It looks like <b>" + ModrinthBrowser.htmlEsc(mod) + "</b> caused it.<br>"
                  + "You can turn it off and try again. This is a good guess, not a sure thing.</html>"), BorderLayout.NORTH);
        form.add(sp, BorderLayout.CENTER);
        Object off = "Turn off " + mod, folder = "Open crash folder";
        Object[] opts = mod == null ? new Object[]{folder, "Close"} : new Object[]{off, folder, "Close"};
        JOptionPane pane = new JOptionPane(form, JOptionPane.ERROR_MESSAGE, JOptionPane.DEFAULT_OPTION, null, opts, "Close");
        app.showTop(pane, "Minecraft crashed");
        if (folder.equals(pane.getValue())) app.openFolderPath(file.getParent());
        else if (mod != null && off.equals(pane.getValue())) {
            List<String> needers = Mods.neededBy(suspect, suspect.getParent());
            if (!needers.isEmpty() && !app.confirm("These mods need \"" + mod + "\":\n\n• " + String.join("\n• ", needers)
                    + "\n\nTurn it off anyway?")) return;
            if (turnOff(suspect)) { app.contentTab.refreshMods(); app.info("\"" + mod + "\" is off now. You can turn it back on in Content."); }
        }
    }
}
