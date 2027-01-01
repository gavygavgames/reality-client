package com.gavin.launcher;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** An animated GIF as whole frames, ready to draw. */
final class Gif {
    private static final int MAX_FRAMES = 80;
    private static final String META = "javax_imageio_gif_image_1.0";

    final List<BufferedImage> frames = new ArrayList<>();
    private final List<Integer> ends = new ArrayList<>();      // when each frame ends, in ms from the start

    static boolean is(Path file) { return file.getFileName().toString().toLowerCase().endsWith(".gif"); }

    boolean animated() { return frames.size() > 1; }

    /** The frame to show now. */
    BufferedImage now() {
        long t = System.currentTimeMillis() % ends.get(ends.size() - 1);
        for (int i = 0; i < ends.size(); i++) if (t < ends.get(i)) return frames.get(i);
        return frames.get(0);
    }

    /** Reads a GIF, made smaller if it's wider than maxWidth. Long ones skip frames so they don't fill the memory. */
    static Gif read(Path file, int maxWidth) throws IOException {
        Gif gif = new Gif();
        ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            reader.setInput(in);
            int n = reader.getNumImages(true), keepEvery = (n + MAX_FRAMES - 1) / MAX_FRAMES, time = 0;
            if (n == 0) throw new IOException("this GIF is empty");
            IIOMetadataNode screen = child((IIOMetadataNode) reader.getStreamMetadata().getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
            int w = Integer.parseInt(screen.getAttribute("logicalScreenWidth")), h = Integer.parseInt(screen.getAttribute("logicalScreenHeight"));
            double k = Math.min(1, maxWidth / (double) w);
            BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < n; i++) {
                IIOMetadataNode root = (IIOMetadataNode) reader.getImageMetadata(i).getAsTree(META);
                IIOMetadataNode at = child(root, "ImageDescriptor"), control = child(root, "GraphicControlExtension");
                BufferedImage part = reader.read(i);
                int x = Integer.parseInt(at.getAttribute("imageLeftPosition")), y = Integer.parseInt(at.getAttribute("imageTopPosition"));
                String after = control == null ? "none" : control.getAttribute("disposalMethod");
                BufferedImage before = after.equals("restoreToPrevious") ? scaled(canvas, w, h) : null;
                Graphics2D g = canvas.createGraphics();
                g.drawImage(part, x, y, null);
                int cs = control == null ? 10 : Integer.parseInt(control.getAttribute("delayTime"));
                time += cs < 2 ? 100 : cs * 10;
                if (i % keepEvery == 0) {
                    gif.frames.add(scaled(canvas, Math.max(1, (int) (w * k)), Math.max(1, (int) (h * k))));
                    gif.ends.add(time);
                } else gif.ends.set(gif.ends.size() - 1, time);
                if (after.equals("restoreToBackgroundColor")) {
                    g.setComposite(AlphaComposite.Clear);
                    g.fillRect(x, y, part.getWidth(), part.getHeight());
                }
                g.dispose();
                if (before != null) canvas = before;
            }
        } finally { reader.dispose(); }
        return gif;
    }

    static BufferedImage scaled(BufferedImage img, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static IIOMetadataNode child(IIOMetadataNode root, String name) {
        return (IIOMetadataNode) root.getElementsByTagName(name).item(0);
    }

    /** Writes whole frames as an endless GIF. */
    static void write(List<BufferedImage> frames, int delayMs, Path file) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        Files.deleteIfExists(file);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            boolean first = true;
            for (BufferedImage f : frames) {
                IIOMetadata meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(f), null);
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(META), control = child(root, "GraphicControlExtension");
                control.setAttribute("delayTime", String.valueOf(delayMs / 10));
                control.setAttribute("disposalMethod", "none");
                if (first) {
                    IIOMetadataNode all = new IIOMetadataNode("ApplicationExtensions"), loop = new IIOMetadataNode("ApplicationExtension");
                    loop.setAttribute("applicationID", "NETSCAPE");
                    loop.setAttribute("authenticationCode", "2.0");
                    loop.setUserObject(new byte[]{1, 0, 0});
                    all.appendChild(loop);
                    root.appendChild(all);
                    first = false;
                }
                meta.setFromTree(META, root);
                writer.writeToSequence(new IIOImage(f, null, meta), null);
            }
            writer.endWriteSequence();
        } finally { writer.dispose(); }
    }
}
