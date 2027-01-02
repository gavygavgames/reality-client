package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.gavin.launcher.Theme.*;

/** Colours and fonts shared by every screen of the launcher. */
final class Theme {
    private Theme() { }

    static Color BG, PANEL, FIELD, TEXT, MUTED, ACCENT, ACCENT2, LINE, SIDEBAR, SEL, SELHOVER;
    static Color HERO1, HERO2;     // the two ends of the Play banner
    static boolean light;

    /** BG, PANEL, FIELD, TEXT, MUTED, ACCENT, ACCENT2, LINE, SIDEBAR, SEL, SELHOVER, HERO1, HERO2 */
    private static final Map<String, int[]> THEMES = new LinkedHashMap<>();
    static {
        THEMES.put("Reality red", new int[]{0x1A1C22, 0x272B36, 0x333948, 0xF2F3F6, 0xA6ADBA, 0xF43F5E, 0x8B5CF6, 0x3C4150, 0x15161B, 0x32374A, 0x282C38, 0x9A1F3F, 0x3D1E7A});
        THEMES.put("Nether",      new int[]{0x1E1413, 0x33201D, 0x452C27, 0xFBEFE9, 0xC4A79D, 0xF97316, 0xDC2626, 0x573A33, 0x170E0D, 0x4A2C26, 0x3A2420, 0xB4380F, 0x6B1414});
        THEMES.put("Ocean",       new int[]{0x111C26, 0x1B2C3B, 0x26405A, 0xEEF6FB, 0x9DB6C8, 0x0EA5C6, 0x3B82F6, 0x32506B, 0x0C151D, 0x234258, 0x1D3547, 0x0B6E8F, 0x1E3A8A});
        THEMES.put("End",         new int[]{0x17131F, 0x272036, 0x382E4E, 0xF5F1FB, 0xB2A7C6, 0xA855F7, 0xD9C77E, 0x483C61, 0x110D18, 0x3B2F55, 0x2F2643, 0x6D28A8, 0x2A1C4F});
        THEMES.put("Light",       new int[]{0xF1F3F7, 0xFFFFFF, 0xDFE4EC, 0x1B1F27, 0x59616F, 0xE11D48, 0x7C3AED, 0xCBD2DD, 0xE4E8EF, 0xD3DAE6, 0xEBEEF4, 0xC22548, 0x6D3FD0});
        applyColors("", "");
    }

    static Set<String> themeNames() { return THEMES.keySet(); }

    /** Sets every colour. An unknown theme means Reality red; accentHex replaces the theme's accent if it's set. */
    static void applyColors(String theme, String accentHex) {
        int[] c = THEMES.getOrDefault(theme, THEMES.get("Reality red"));
        light = "Light".equals(theme);
        BG = new Color(c[0]); PANEL = new Color(c[1]); FIELD = new Color(c[2]); TEXT = new Color(c[3]); MUTED = new Color(c[4]);
        ACCENT = new Color(c[5]); ACCENT2 = new Color(c[6]); LINE = new Color(c[7]); SIDEBAR = new Color(c[8]);
        SEL = new Color(c[9]); SELHOVER = new Color(c[10]); HERO1 = new Color(c[11]); HERO2 = new Color(c[12]);
        try { if (accentHex != null && !accentHex.isBlank()) ACCENT = new Color(Integer.parseInt(accentHex.trim().replace("#", ""), 16)); }
        catch (NumberFormatException keepTheThemes) { }
    }

    static String hex(Color c) { return String.format("#%06X", c.getRGB() & 0xFFFFFF); }

    static final Color GREEN    = new Color(0x4CAF50);  // running / installed indicator
    static final Color GREEN_DK = new Color(0x3C8C40);  // letter tiles / toggle on
    static final Color STOP_RED = new Color(0xC0392B);  // Stop button

    /** Cached Font lookup — identical fonts are reused instead of re-allocated on every row/paint. */
    static final Map<String, Font> FONT_CACHE = new ConcurrentHashMap<>();
    static Font font(String family, int style, int size) {
        return FONT_CACHE.computeIfAbsent(family + "|" + style + "|" + size,
                k -> new Font(family, style, size));
    }

    // Fonts: a clean UI face + a bolder display face for titles (best available on this PC).
    // Non-final so the Pixel-Art theme can swap them at startup.
    static String UI_FAMILY = "SansSerif", DISPLAY_FAMILY = "SansSerif";

    /** The fonts on this PC. Listing them is slow, so it's done once, and already while the launcher starts. */
    private static final class Installed {
        static final Set<String> FONTS = Set.copyOf(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
    }

    /** Gets the slow part of the fonts ready. Can run on any thread. */
    static void warmUp() { pickFamily(); }

    static String pickFamily(String... prefs) {
        for (String p : prefs) if (Installed.FONTS.contains(p)) return p;
        return "SansSerif";
    }

    /** Try to register a bundled pixel font (reality-content/fonts/*.ttf) so the Pixel-Art theme has one even if none is installed. */
    static String registerPixelFont() {
        try {
            File dir = new File("reality-content/fonts");
            File[] ttf = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".ttf") || n.toLowerCase().endsWith(".otf"));
            if (ttf != null && ttf.length > 0) {
                GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
                Font f = Font.createFont(Font.TRUETYPE_FONT, ttf[0]);
                ge.registerFont(f);
                return f.getFamily();
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Switch the global UI fonts for the Pixel-Art theme ("pixel") or back to default. Call before building the UI. */
    static void applyFontTheme(String theme) {
        if ("pixel".equalsIgnoreCase(theme)) {
            String bundled = registerPixelFont();
            String pix = bundled != null ? bundled
                    : pickFamily("Monocraft", "Minecraft", "Minecraftia", "Press Start 2P", "VT323",
                                 "Perfect DOS VGA 437", "Consolas", "Monospaced");
            UI_FAMILY = pix;
            DISPLAY_FAMILY = pix;
        } else {
            UI_FAMILY = pickFamily("Segoe UI Variable", "Segoe UI", "Inter", "SansSerif");
            DISPLAY_FAMILY = pickFamily("Bahnschrift", "Segoe UI Semibold", "Segoe UI", "SansSerif");
        }
        FONT_CACHE.clear();
    }

    /** Named accent presets offered in Settings. */
    static final LinkedHashMap<String, Integer> ACCENTS = new LinkedHashMap<>() {{
        put("Reality Red", 0xEF4444);
        put("Blue",        0x3B82F6);
        put("Green",       0x22C55E);
        put("Purple",      0x8B5CF6);
        put("Orange",      0xF97316);
        put("Cyan",        0x06B6D4);
        put("Pink",        0xEC4899);
    }};

    // ---- small building blocks every screen is made of ----

    /** A copy of this pen that draws without jagged edges. Dispose it after. */
    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g2;
    }

    static void outline(Graphics2D g2, JComponent c, Color color, float width, int round) {
        g2.setStroke(new BasicStroke(width));
        g2.setColor(color);
        g2.drawRoundRect(1, 1, c.getWidth() - 3, c.getHeight() - 3, round, round);
    }

    /** Draws a picture so it fills the whole area; what sticks out is cut off. */
    static void cover(Graphics2D g2, BufferedImage img, JComponent area) {
        double k = Math.max(area.getWidth() / (double) img.getWidth(), area.getHeight() / (double) img.getHeight());
        int w = (int) (img.getWidth() * k), h = (int) (img.getHeight() * k);
        g2.drawImage(img, (area.getWidth() - w) / 2, (area.getHeight() - h) / 2, w, h, null);
    }

    /** Text that lines up on the left. */
    static JLabel label(String text, Color color, Font font) {
        JLabel l = new JLabel(text);
        l.setForeground(color);
        l.setFont(font);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    /** A see-through panel. */
    static JPanel clear(LayoutManager layout) {
        JPanel p = new JPanel(layout);
        p.setOpaque(false);
        return p;
    }

    /** A see-through panel that puts things under each other. */
    static JPanel column() {
        JPanel p = clear(null);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        return p;
    }

    /** A see-through scroll area without a border. */
    static JScrollPane scroll(JComponent inside) {
        JScrollPane sc = new JScrollPane(inside);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        return sc;
    }
}
