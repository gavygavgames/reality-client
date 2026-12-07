package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Launcher settings + profiles, saved to {@code run/launcher.json} so everything
 * (last version, username, RAM, snapshots, skin, your profiles) survives restarts.
 */
public final class Config {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = Path.of("run", "launcher.json");

    // ---- global settings ----
    public String username = "Gavin";
    public boolean showSnapshots = false;
    public String skinPath = "";          // a PNG shown as your launcher avatar
    public boolean capeEnabled = true;    // show your custom Reality cape; off = your official Minecraft cape
    public String selectedProfile = "";    // name of the active profile

    // ---- launcher preferences (Settings tab) ----
    public int defaultRamMb = 4096;        // default RAM for new profiles
    public String javaPath = "";           // override java executable (folder or java(.exe)); empty = bundled JDK
    public java.util.Map<String, String> javaByVersion = new java.util.HashMap<>(); // per-MC-version Java path
    public String accentColor = "";        // theme accent hex e.g. "EF4444"; empty = default red
    public String theme = "default";       // "default" or "pixel" (Pixel-Art font theme)
    public String menuBackground = "";     // optional image painted behind the Home / main-menu screen
    public boolean minimizeOnPlay = false; // minimize the launcher window when a game starts
    public boolean askAccountOnPlay = true; // ask which Microsoft account to play as each time

    // ---- Reality SMP branding (editable in Settings) ----
    public String serverAddress = "";      // the Reality SMP IP / address
    public String smpAbout = "Welcome to the Reality SMP — our survival world. "
            + "Launch a profile, join the server, and build with the crew.";

    // ---- Microsoft accounts (device-code sign-in) ----
    public String azureClientId = "";         // your Azure app's Application (client) ID
    public Account account = null;            // legacy single account (migrated into accounts)
    public List<Account> accounts = new ArrayList<>();
    public String activeAccount = "";         // name of the signed-in account in use

    public List<Profile> profiles = new ArrayList<>();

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
        public Server() { }
        public Server(String name, String version, String loader, int ramMb) {
            this.name = name; this.version = version; this.loader = loader; this.ramMb = ramMb;
        }
    }

    /** A signed-in Microsoft account. We keep only the refresh token, never a password. */
    public static final class Account {
        public String name;
        public String uuid;
        public String refreshToken;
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
        public boolean pinned = false;     // shows under the "Pinned" tab
        public long lastPlayed = 0;        // epoch millis of last launch (for "Xh ago")

        public Profile() { }
        public Profile(String name, String version, String loader, int ramMb) {
            this.name = name;
            this.version = version;
            this.loader = loader;
            this.ramMb = ramMb;
            this.gameDir = "profiles/" + name;
        }
    }

    // ------------------------------------------------------------- load / save

    public static Config load() {
        try {
            if (Files.exists(FILE)) {
                Config c = GSON.fromJson(Files.readString(FILE), Config.class);
                if (c != null) {
                    if (c.profiles == null) c.profiles = new ArrayList<>();
                    if (c.servers == null) c.servers = new ArrayList<>();
                    c.ensureDefaults();
                    return c;
                }
            }
        } catch (Exception e) {
            System.out.println("(couldn't read launcher.json, starting fresh: " + e.getMessage() + ")");
        }
        Config c = new Config();
        c.ensureDefaults();
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(this));
        } catch (Exception e) {
            System.out.println("(couldn't save launcher.json: " + e.getMessage() + ")");
        }
    }

    // ------------------------------------------------------------- helpers

    private void ensureDefaults() {
        if (javaByVersion == null) javaByVersion = new java.util.HashMap<>();
        if (profiles.isEmpty()) {
            profiles.add(new Profile("Main", "26.2", "vanilla", 4096));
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
