package com.gavin.launcher;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Java can keep the launcher's loaded code in a file (run/startup.jsa), so the window opens faster the next time. Java
 * makes that file itself when the launcher closes, but never replaces one from before an update. That's done here.
 * It's switched on by the java-options in "Reality Client.cfg"; without them this does nothing.
 */
final class FastStart {
    private FastStart() { }

    static void dropOldFile() {
        String file = System.getProperty("reality.startup");
        if (file == null || file.isBlank()) return;
        try {
            Path code = Path.of(file), madeFor = Path.of(file + ".for");
            String now = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator)).map(File::new)
                    .map(f -> f.getName() + " " + f.length() + " " + f.lastModified()).collect(Collectors.joining("\n"));
            if (Files.exists(madeFor) && Files.readString(madeFor).equals(now)) return;
            Files.deleteIfExists(code);
            Files.writeString(madeFor, now);
        } catch (Exception inUse) { }       // tried again at the next start
    }
}
