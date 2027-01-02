package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.JsonAdapter;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Launcher settings + profiles, saved to {@code run/launcher.json} so everything
 * (last version, username, RAM, snapshots, skin, your profiles) survives restarts.
 */
public final class Config {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = Path.of("run", "launcher.json");
    private static final Path BACKUP = Path.of("run", "launcher.json.bak");
    /** The file as it was before sign-ins were locked. They can be read in it, so it only stays for two weeks. */
    private static final Path UNLOCKED = Path.of("run", "launcher.json.before-lock");
    private static final long KEEP_UNLOCKED_MS = 14L * 24 * 60 * 60 * 1000;

    // ---- global settings ----
    public String username = "Gavin";
    public boolean showSnapshots = false;
    public String skinPath = "";          // a PNG shown as your launcher avatar
    public boolean capeEnabled = true;    // show your custom Reality cape; off = your official Minecraft cape
    public String selectedProfile = "";    // name of the active profile

    // ---- launcher preferences (Settings tab) ----
    public int defaultRamMb = 4096;        // default RAM for new profiles
    public String javaPath = "";           // override java executable (folder or java(.exe)); empty = bundled JDK
    public Map<String, String> javaByVersion = new HashMap<>(); // per-MC-version Java path
    public String accentColor = "";        // theme accent hex e.g. "EF4444"; empty = default red
    public String theme = "default";       // "default" or "pixel" (Pixel-Art font theme)
    public String colorTheme = "";         // one of Theme.themeNames(); empty = Reality red
    public String menuBackground = "";     // optional image painted behind the Home / main-menu screen
    public boolean minimizeOnPlay = false; // minimize the launcher window when a game starts
    public boolean backupWorlds = true;    // zip worlds after playing (last 3 of each)
    public boolean askAccountOnPlay = true; // ask which Microsoft account to play as each time

    // ---- Reality SMP branding (editable in Settings) ----
    public String serverAddress = "";      // the Reality SMP IP / address
    public String smpAbout = "Welcome to the Reality SMP — our survival world. "
            + "Launch a profile, join the server, and build with the crew.";

    public String hiddenNews = "";         // the server news you pressed Hide on

    // ---- Microsoft accounts (device-code sign-in) ----
    public String azureClientId = "";         // your Azure app's Application (client) ID
    public Account account = null;            // legacy single account (migrated into accounts)
    public List<Account> accounts = new ArrayList<>();
    public String activeAccount = "";         // name of the signed-in account in use

    public List<Profile> profiles = new ArrayList<>();
    /** Mods that are turned on or off together: group name to mod ids. */
    public Map<String, Set<String>> modGroups = null;

    // ---- hosted servers (Dawn-style local hosting) ----
    public List<Server> servers = new ArrayList<>();
    public boolean eulaAccepted = false;   // accept the Minecraft EULA once for hosting

    /** One hosted server: its own version, loader, RAM and folder under run/server/<name>. */
    public static final class Server {
        public String name;
        public String version = "26.3";
        public String loader = "fabric";   // "vanilla" or "fabric"
        public int ramMb = 4096;
        public int port = 25565;           // the port the server listens on
        public String bindIp = "";         // address to bind to; "" = all networks (the usual choice)
        public boolean tunnel = false;     // expose worldwide via a playit.gg tunnel
        public boolean backups = true;     // every 6 hours while it runs, and when it stops
        public boolean autoRestart = true; // start again after a crash, 3 times at most
        public String publicAddress = "";  // what friends outside your network type in
        public String folder;              // folder under run/server; stays the same when the server is renamed
        public Server() { }
        public Server(String name, String version, String loader, int ramMb) {
            this.name = name; this.version = version; this.loader = loader; this.ramMb = ramMb;
        }
    }

    /** A signed-in Microsoft account. We keep only the refresh token, never a password. */
    public static final class Account {
        public String name;
        public String uuid;
        @JsonAdapter(Secret.Adapter.class)
        public String refreshToken;        // locked with Windows encryption in the file
        public Account() { }
        public Account(String name, String uuid, String refreshToken) {
            this.name = name; this.uuid = uuid; this.refreshToken = refreshToken;
        }
    }

    /** One Dawn-style profile: its own version, loader, RAM and game folder (mods/saves/config). */
    public static final class Profile {
        public String name;
        public String version;
        public String loader = "vanilla";  // "vanilla" or "fabric"
        public int ramMb = 4096;
        public String gameDir;             // relative to run/, e.g. "profiles/Main"
        public String javaPath = "";       // optional Java override for this version (empty = default/bundled)
        public String bannerPath = "";     // optional custom banner image shown on the profile card
        public String category = "Java";   // Java | Bedrock | Custom | Server | Modpack — Profiles-tab filter
        public Set<String> lockedMods = new TreeSet<>();   // mod ids that are never updated
        public String javaArgs = "";       // extra Java options for this profile
        public String color = "";          // card colour as hex; empty = the theme colour
        public long playedMs = 0;          // time played, counted since 2.3
        public boolean pinned = false;     // shows under the "Pinned" tab
        public long lastPlayed = 0;        // epoch millis of last launch (for "Xh ago")

        public Profile() { }
        public Profile(String name, String version, String loader, int ramMb) {
            this.name = name;
            this.version = version;
            this.loader = loader;
            this.ramMb = ramMb;
            this.gameDir = "profiles/" + safeFolder(name);
        }
    }

    // ------------------------------------------------------------- load / save

    public static Config load() {
        Config c = read(FILE);
        if (c != null) {
            c.lockSignIns();
            try { Files.copy(FILE, BACKUP, StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) { }
            return c;
        }
        if (Files.exists(FILE)) {       // damaged: keep it aside, never save over it
            try { Files.move(FILE, FILE.resolveSibling("launcher.json.damaged"), StandardCopyOption.REPLACE_EXISTING); }
            catch (Exception ignored) { }
        }
        c = read(BACKUP);
        if (c != null) System.out.println("(launcher.json was damaged or missing; restored the backup)");
        else {
            c = new Config();
            c.ensureDefaults();
        }
        c.save();
        return c;
    }

    /** Saves sign-ins from 2.3 or older again, now locked. Everything stays as it is when the backup can't be made. */
    private void lockSignIns() {
        try {
            if (Files.exists(UNLOCKED) && System.currentTimeMillis() - Files.getLastModifiedTime(UNLOCKED).toMillis() > KEEP_UNLOCKED_MS) Files.delete(UNLOCKED);
            String file = Files.readString(FILE);
            boolean open = false;
            for (Account a : accounts) if (a.refreshToken != null && !a.refreshToken.isBlank() && file.contains(GSON.toJson(a.refreshToken))) open = true;
            if (!open) return;
            if (!Files.exists(UNLOCKED)) Files.copy(FILE, UNLOCKED);
            save();
        } catch (Exception e) {
            System.out.println("(couldn't lock the saved sign-ins: " + e.getMessage() + ")");
        }
    }

    /** The settings in this file, or null if it's missing or damaged. */
    private static Config read(Path file) {
        try {
            if (!Files.exists(file)) return null;
            Config c = GSON.fromJson(Files.readString(file), Config.class);
            if (c == null) return null;
            if (c.profiles == null) c.profiles = new ArrayList<>();
            if (c.servers == null) c.servers = new ArrayList<>();
            c.ensureDefaults();
            return c;
        } catch (Exception e) {
            System.out.println("(couldn't read " + file.getFileName() + ": " + e.getMessage() + ")");
            return null;
        }
    }

    /** Written to a second file first, so a crash halfway can't damage the real one. */
    public synchronized void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling("launcher.json.tmp");
            Files.writeString(tmp, GSON.toJson(this));
            Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            System.out.println("(couldn't save launcher.json: " + e.getMessage() + ")");
        }
    }

    // ------------------------------------------------------------- folders

    /** A name with the characters Windows doesn't allow in folder names replaced. */
    static String safeFolder(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("[. ]+$", "").trim();
        return s.isEmpty() ? "folder" : s;
    }

    /** A game folder for a new profile that no other profile uses (a renamed profile keeps its old folder). */
    public String freeGameDir(String name, boolean mustBeNew) {
        String base = "profiles/" + safeFolder(name), dir = base;
        for (int i = 2; gameDirTaken(dir, mustBeNew); i++) dir = base + " " + i;
        return dir;
    }

    private boolean gameDirTaken(String dir, boolean mustBeNew) {
        for (Profile p : profiles) if (dir.equalsIgnoreCase(p.gameDir)) return true;
        Path path = Path.of("run").resolve(dir);
        return SharedFolders.isLink(path) || (mustBeNew && Files.exists(path));
    }

    /** A folder under run/server that no other server uses. */
    public String freeServerFolder(String name) {
        String base = safeFolder(name.replaceAll("[^a-zA-Z0-9-_ ]", "_")), folder = base;
        for (int i = 2; ; i++) {
            boolean taken = false;
            for (Server s : servers) if (folder.equalsIgnoreCase(s.folder)) taken = true;
            if (!taken) return folder;
            folder = base + " " + i;
        }
    }

    // ------------------------------------------------------------- helpers

    private void ensureDefaults() {
        if (javaByVersion == null) javaByVersion = new HashMap<>();
        if (modGroups == null) { modGroups = new LinkedHashMap<>(); ModGroups.addDefaults(modGroups); }
        if (profiles.isEmpty()) {
            profiles.add(new Profile("Main", "26.2", "vanilla", 4096));
        }
        for (Profile p : profiles) {
            if (p.name == null) p.name = "Profile";
            if (p.lockedMods == null) p.lockedMods = new TreeSet<>();
            if (p.javaArgs == null) p.javaArgs = "";
            if (p.color == null) p.color = "";
            try { if (p.gameDir != null) Path.of(p.gameDir); }
            catch (InvalidPathException bad) { p.gameDir = null; }   // made by 2.3 or older from a name like "PvP: 1"
            if (p.gameDir == null || p.gameDir.isBlank()) p.gameDir = freeGameDir(p.name, false);
        }
        for (Server s : servers) if (s.publicAddress == null) s.publicAddress = "";
        for (Server s : servers) if (s.folder == null || s.folder.isBlank()) {
            String old = s.name.replaceAll("[^a-zA-Z0-9-_ ]", "_").trim();   // where 2.3 and older kept it
            s.folder = old.isEmpty() ? "server" : old;
        }
        if (selectedProfile == null || selectedProfile.isBlank() || find(selectedProfile) == null) {
            selectedProfile = profiles.get(0).name;
        }
        // migrate a legacy single account into the accounts list
        if (accounts == null) accounts = new ArrayList<>();
        if (account != null) {
            if (findAccount(account.name) == null) accounts.add(account);
            if (activeAccount == null || activeAccount.isBlank()) activeAccount = account.name;
            account = null;
        }
        if ((activeAccount == null || activeAccount.isBlank()) && !accounts.isEmpty())
            activeAccount = accounts.get(0).name;
    }

    public Account findAccount(String name) {
        if (name == null) return null;
        for (Account a : accounts) if (a.name.equalsIgnoreCase(name)) return a;
        return null;
    }

    public Account activeAcct() {
        Account a = findAccount(activeAccount);
        return a != null ? a : (accounts.isEmpty() ? null : accounts.get(0));
    }

    /** Adds or replaces an account by name, and makes it active. */
    public void putAccount(Account acc) {
        Account existing = findAccount(acc.name);
        if (existing != null) accounts.remove(existing);
        accounts.add(acc);
        activeAccount = acc.name;
    }

    public Profile find(String name) {
        for (Profile p : profiles) if (p.name.equals(name)) return p;
        return null;
    }

    public Profile selected() {
        Profile p = find(selectedProfile);
        return p != null ? p : profiles.get(0);
    }
}
