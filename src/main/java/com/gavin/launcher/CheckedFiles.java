package com.gavin.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which downloaded files had the right hash, with their size and date. A file is only
 * read in full again when its size or date is different.
 */
final class CheckedFiles {
    private final Path list;
    private Map<String, String> known;      // path -> "sha1 size modified"
    private boolean changed;

    CheckedFiles(Path list) { this.list = list; }

    /** True if this existing file has this hash. */
    boolean isGood(Path file, String sha1) throws Exception {
        String stamp = stamp(file, sha1);
        if (stamp.equals(known().get(file.toString()))) return true;
        if (!sha1.equals(Launcher.sha1(file))) return false;
        put(file, stamp);
        return true;
    }

    /** Remembers a file that was checked while downloading. */
    void add(Path file, String sha1) throws IOException { put(file, stamp(file, sha1)); }

    private static String stamp(Path file, String sha1) throws IOException {
        BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
        return sha1 + " " + a.size() + " " + a.lastModifiedTime().toMillis();
    }

    private void put(Path file, String stamp) {
        known().put(file.toString(), stamp);
        synchronized (this) { changed = true; }
    }

    private synchronized Map<String, String> known() {
        if (known == null) {
            known = new ConcurrentHashMap<>();
            try {
                if (Files.exists(list)) for (String line : Files.readAllLines(list)) {
                    int tab = line.indexOf('\t');
                    if (tab > 0) known.put(line.substring(0, tab), line.substring(tab + 1));
                }
            } catch (IOException unreadable) { known.clear(); }
        }
        return known;
    }

    synchronized void save() {
        if (!changed) return;
        try {
            Path tmp = list.resolveSibling(list.getFileName() + ".tmp");
            Files.write(tmp, known().entrySet().stream().map(e -> e.getKey() + "\t" + e.getValue()).toList());
            Files.move(tmp, list, StandardCopyOption.REPLACE_EXISTING);
            changed = false;
        } catch (IOException e) {
            System.out.println("(couldn't save " + list.getFileName() + ": " + e.getMessage() + ")");
        }
    }

    /** Makes the next launch check every file in full, in case a damaged one broke the game. */
    synchronized void forget() {
        known = new ConcurrentHashMap<>();
        changed = false;
        try { Files.deleteIfExists(list); } catch (IOException ignored) { }
    }
}
