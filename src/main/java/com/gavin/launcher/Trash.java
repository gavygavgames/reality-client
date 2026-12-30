package com.gavin.launcher;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Deletes by moving to the Recycle Bin, so it can be brought back. */
final class Trash {
    private Trash() { }

    static void move(Path p) throws IOException {
        if (!Files.exists(p)) return;
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH))
            throw new IOException("this computer has no Recycle Bin to use");
        boolean gone = Desktop.getDesktop().moveToTrash(p.toAbsolutePath().normalize().toFile());
        if (!gone || Files.exists(p)) throw new IOException("Windows couldn't move it to the Recycle Bin. Close Minecraft and try again");
    }
}
