package com.gavin.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minecraft <b>Bedrock</b> (Windows) support.
 *
 * <p>Bedrock is a Microsoft Store (UWP) app, not a downloadable jar — so we can't manage
 * its versions the way we do Java Edition. What we <i>can</i> do (and what Dawn does too)
 * is detect and launch the installed Store app: Release and/or Preview. It signs in with
 * the Microsoft account Windows/the Store is using.
 */
public final class Bedrock {

    private Bedrock() {}

    /** Package family names of the two Store editions. */
    public static final String RELEASE_FAMILY = "Microsoft.MinecraftUWP_8wekyb3d8bbwe";
    public static final String PREVIEW_FAMILY = "Microsoft.MinecraftWindowsBeta_8wekyb3d8bbwe";

    private static final Map<String, Boolean> installedCache = new ConcurrentHashMap<>();

    /** True if that Store package is installed (queried once via PowerShell, then cached). */
    public static boolean isInstalled(String family) {
        return installedCache.computeIfAbsent(family, Bedrock::query);
    }

    private static boolean query(String family) {
        try {
            String name = family.contains("_") ? family.substring(0, family.indexOf('_')) : family;
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "if (Get-AppxPackage -Name '" + name + "') { 'yes' }")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor();
            return out.contains("yes");
        } catch (Exception e) {
            return false;
        }
    }

    /** Launch the installed Bedrock app via its shell AppsFolder entry. */
    public static void launch(String family) throws Exception {
        new ProcessBuilder("explorer.exe", "shell:AppsFolder\\" + family + "!Game").start();
    }
}
