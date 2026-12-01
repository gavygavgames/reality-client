package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Auto-update check against GitHub Releases. On startup the launcher asks the repo for
 * its latest release; if the tag is a newer version than this build, it offers to
 * download the release's installer .exe and run it (the installer replaces the app).
 * Inert until {@link LauncherGui#UPDATE_REPO} is set to a real "owner/repo".
 */
public final class Updater {

    private Updater() { }

    public record Update(String version, String exeUrl) { }

    /** Latest newer release, or null if up to date / not configured / offline. */
    public static Update check(String repo, String current) {
        if (repo == null || repo.isBlank() || repo.contains("OWNER")) {
            return null; // not configured yet
        }
        try {
            String api = "https://api.github.com/repos/" + repo + "/releases/latest";
            JsonObject rel = new Gson().fromJson(Launcher.getString(api), JsonObject.class);
            if (rel == null || !rel.has("tag_name")) {
                return null;
            }
            String tag = rel.get("tag_name").getAsString().replaceFirst("^[vV]", "").trim();
            if (!isNewer(tag, current)) {
                return null;
            }
            String exe = null;
            if (rel.has("assets")) {
                for (JsonElement e : rel.getAsJsonArray("assets")) {
                    JsonObject a = e.getAsJsonObject();
                    if (a.get("name").getAsString().toLowerCase().endsWith(".exe")) {
                        exe = a.get("browser_download_url").getAsString();
                        break;
                    }
                }
            }
            if (exe == null) {
                return null; // release has no installer attached
            }
            return new Update(tag, exe);
        } catch (Exception e) {
            return null; // never block startup on an update check
        }
    }

    /** Download the installer to a temp file; returns its path. */
    public static Path downloadInstaller(String url) throws Exception {
        Path dest = Files.createTempDirectory("reality-update").resolve("Reality Client Update.exe");
        Launcher.download(url, dest, null);
        return dest;
    }

    /** True if remote version (e.g. "1.8") is newer than the local one ("1.7"). */
    private static boolean isNewer(String remote, String local) {
        String[] r = remote.split("[.]");
        String[] l = local.split("[.]");
        for (int i = 0; i < Math.max(r.length, l.length); i++) {
            int ri = i < r.length ? num(r[i]) : 0;
            int li = i < l.length ? num(l[i]) : 0;
            if (ri != li) {
                return ri > li;
            }
        }
        return false;
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (Exception e) { return 0; }
    }
}
