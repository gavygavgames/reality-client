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
    public String selectedProfile = "";    // name of the active profile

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
