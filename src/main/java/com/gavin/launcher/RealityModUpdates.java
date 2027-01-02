package com.gavin.launcher;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Gets newer Reality Mods without a new launcher version. They are on the launcher's public GitHub page in a
 * release named {@value #RELEASE}, with a list of them in {@value #LIST}. New ones go into the launcher's own
 * copies; "Updates" then offers them for each profile.
 */
final class RealityModUpdates {
    private RealityModUpdates() { }

    static final String RELEASE = "reality-mods", LIST = "reality-mods.json";

    /** Downloads the Reality Mods that are newer than the launcher's copies. Quiet when offline or when there is no list. */
    static int refresh(Path bundle) {
        return refresh("https://github.com/" + LauncherGui.UPDATE_REPO + "/releases/download/" + RELEASE + "/", bundle);
    }

    static synchronized int refresh(String base, Path bundle) {
        int n = 0;
        try {
            JsonObject list = new Gson().fromJson(Launcher.getString(base + LIST), JsonObject.class);
            for (JsonElement e : list.getAsJsonArray("mods")) {
                JsonObject m = e.getAsJsonObject();
                String file = m.get("file").getAsString();
                if (!file.matches("[A-Za-z0-9_-]+-mc\\d+(\\.\\d+)*\\.jar")) continue;
                Path now = bundle.resolve(file);
                if (Files.exists(now) && FabricVersion.compare(m.get("version").getAsString(), Mods.modVersion(now)) <= 0) continue;
                Path fresh = bundle.resolve(file + ".new");
                try {
                    Files.deleteIfExists(fresh);
                    Launcher.download(base + file, fresh, m.get("sha1").getAsString());
                    if (!ProfileWizard.isRealityMod(Mods.modId(fresh))) continue;
                    Files.move(fresh, now, StandardCopyOption.REPLACE_EXISTING);
                    System.out.println("  new Reality Mod: " + file + " " + m.get("version").getAsString());
                    n++;
                } finally { Files.deleteIfExists(fresh); }
            }
        } catch (Exception ignored) { }
        return n;
    }

    /** The launcher's copy of this installed Reality Mod if it's newer, or null. */
    static Path newerCopy(Path installed, String mcVersion) {
        String id = Mods.modId(installed);
        if (!ProfileWizard.isRealityMod(id)) return null;
        for (Path jar : ProfileWizard.realityModsFor(mcVersion))
            if (Mods.modId(jar).equals(id)) return FabricVersion.compare(Mods.modVersion(jar), Mods.modVersion(installed)) > 0 ? jar : null;
        return null;
    }

    /** Swaps installed Reality Mods for the launcher's newer copies. Returns the ones that didn't work. */
    static List<Path> install(List<Path> installed, String mcVersion) {
        List<Path> failed = new ArrayList<>();
        for (Path old : installed) {
            Path jar = newerCopy(old, mcVersion);
            if (jar == null) continue;
            boolean off = old.getFileName().toString().endsWith(".disabled");
            Path dest = old.resolveSibling(jar.getFileName() + (off ? ".disabled" : "")), fresh = old.resolveSibling(jar.getFileName() + ".part");
            try {
                Files.copy(jar, fresh, StandardCopyOption.REPLACE_EXISTING);
                Files.delete(old);          // fails while the game is using it, and then nothing has changed
                Files.move(fresh, dest, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException inUse) {
                failed.add(old);
                try { Files.deleteIfExists(fresh); } catch (IOException ignored) { }
            }
        }
        return failed;
    }
}
