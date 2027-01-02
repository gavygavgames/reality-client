package com.gavin.launcher;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Turns the first seconds of a video into an animated cape, with FFmpeg (a free converter, downloaded once). */
final class VideoCape {
    private VideoCape() { }

    static final int SECONDS = 5, FPS = 10;
    private static final int SCALE = 4;        // pixels per cape pixel: a 256x128 cape
    private static final String RELEASE = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/";
    private static final String ZIP = "ffmpeg-master-latest-win64-lgpl.zip";
    private static final Path CONVERTER = LauncherGui.ROOT.resolve("tools").resolve("ffmpeg.exe");

    interface Status { void say(String text); }

    static boolean hasConverter() { return Files.exists(CONVERTER); }

    static void downloadConverter(Status status) throws Exception {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) throw new IOException("video capes only work on Windows");
        String expected = null;
        for (String line : Launcher.getString(RELEASE + "checksums.sha256").split("\n"))
            if (line.trim().endsWith("  " + ZIP)) expected = line.trim().split(" ")[0];
        if (expected == null) throw new IOException("couldn't check the converter's download");
        Files.createDirectories(CONVERTER.getParent());
        Path zip = CONVERTER.resolveSibling("ffmpeg.zip.part"), fresh = CONVERTER.resolveSibling("ffmpeg.exe.part");
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            var con = URI.create(RELEASE + ZIP).toURL().openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            long total = con.getContentLengthLong(), done = 0;
            try (InputStream in = new DigestInputStream(con.getInputStream(), sha); var out = Files.newOutputStream(zip)) {
                byte[] buf = new byte[1 << 16];
                int lastSaid = -1;
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (Thread.interrupted()) throw new InterruptedException();
                    out.write(buf, 0, n);
                    done += n;
                    int percent = total > 0 ? (int) (done * 100 / total) : 0;
                    if (percent != lastSaid) { status.say("Downloading the video converter…  " + percent + "%"); lastSaid = percent; }
                }
            }
            if (!HexFormat.of().formatHex(sha.digest()).equals(expected)) throw new IOException("the converter's download was damaged, try again");
            try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (!e.getName().endsWith("/bin/ffmpeg.exe")) continue;
                    Files.copy(in, fresh, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(fresh, CONVERTER, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
            throw new IOException("the converter wasn't in its download");
        } finally {
            Files.deleteIfExists(zip);
            Files.deleteIfExists(fresh);
        }
    }

    /** Makes the cape GIF: the video, cropped to the cape's shape, on the outside of the cape. */
    static void convert(Path video, Path gif) throws Exception {
        Path dir = Files.createTempDirectory("video-cape");
        int w = 10 * SCALE, h = 16 * SCALE;
        try {
            Process p = new ProcessBuilder(CONVERTER.toAbsolutePath().toString(), "-hide_banner", "-loglevel", "error", "-nostdin",
                    "-i", video.toAbsolutePath().toString(), "-t", String.valueOf(SECONDS), "-an",
                    "-vf", "fps=" + FPS + ",scale=" + w + ":" + h + ":force_original_aspect_ratio=increase,crop=" + w + ":" + h,
                    dir.resolve("%03d.png").toString()).redirectErrorStream(true).start();
            try {
                p.getInputStream().readAllBytes();
                if (p.waitFor() != 0) throw new IOException("this video can't be read");
            } finally { p.destroyForcibly(); }
            List<BufferedImage> frames = new ArrayList<>();
            List<Path> pictures;
            try (Stream<Path> s = Files.list(dir)) { pictures = s.sorted().toList(); }
            for (Path f : pictures) frames.add(cape(ImageIO.read(f.toFile())));
            if (frames.isEmpty()) throw new IOException("there are no pictures in this video");
            Gif.write(frames, 1000 / FPS, gif);
        } finally { LauncherGui.deleteRecursively(dir); }
    }

    /** Puts one picture on the outside of a cape; the edges and inside get its average colour, darker. */
    private static BufferedImage cape(BufferedImage picture) {
        BufferedImage cape = new BufferedImage(64 * SCALE, 32 * SCALE, BufferedImage.TYPE_INT_RGB), one = Gif.scaled(picture, 1, 1);
        Graphics2D g = cape.createGraphics();
        g.setColor(new Color(one.getRGB(0, 0)).darker());
        g.fillRect(0, 0, 22 * SCALE, 17 * SCALE);
        g.drawImage(picture, SCALE, SCALE, null);
        g.dispose();
        return cape;
    }
}
