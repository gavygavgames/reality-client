package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.util.Set;

import static com.gavin.launcher.Theme.*;

/** Colours and fonts shared by every screen of the launcher. */
final class Theme {
    private Theme() { }

    // --- dark theme ---
    static final Color BG       = new Color(0x1A1C22);  // base (a touch lifted, less gloomy)
    static final Color PANEL    = new Color(0x272B36);  // cards: warmer, lighter
    static final Color FIELD    = new Color(0x333948);
    static final Color TEXT     = new Color(0xF2F3F6);  // brighter text
    static final Color MUTED    = new Color(0xA6ADBA);
    static Color ACCENT         = new Color(0xF43F5E);  // vibrant Reality rose-red (themable)
    static Color ACCENT2        = new Color(0x8B5CF6);  // secondary accent for gradients (violet)
    static final Color LINE     = new Color(0x3C4150);
    static final Color SIDEBAR  = new Color(0x15161B);  // darker rail
    static final Color SEL      = new Color(0x32374A);  // active nav item (hint of accent)
    static final Color SELHOVER = new Color(0x282C38);  // hovered nav item

    static final Color GREEN    = new Color(0x4CAF50);  // running / installed indicator
    static final Color GREEN_DK = new Color(0x3C8C40);  // letter tiles / toggle on
    static final Color STOP_RED = new Color(0xC0392B);  // Stop button

    /** Cached Font lookup — identical fonts are reused instead of re-allocated on every row/paint. */
    static final java.util.Map<String, Font> FONT_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    static Font font(String family, int style, int size) {
        return FONT_CACHE.computeIfAbsent(family + "|" + style + "|" + size,
                k -> new Font(family, style, size));
    }

    // Fonts: a clean UI face + a bolder display face for titles (best available on this PC).
    // Non-final so the Pixel-Art theme can swap them at startup.
    static String UI_FAMILY = pickFamily("Segoe UI Variable", "Segoe UI", "Inter", "SansSerif");
    static String DISPLAY_FAMILY = pickFamily("Bahnschrift", "Segoe UI Semibold", "Segoe UI", "SansSerif");

    static String pickFamily(String... prefs) {
        java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String p : prefs) if (have.contains(p)) return p;
        return "SansSerif";
    }

    /** Try to register a bundled pixel font (reality-content/fonts/*.ttf) so the Pixel-Art theme has one even if none is installed. */
    static String registerPixelFont() {
        try {
            File dir = new File("reality-content/fonts");
            File[] ttf = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".ttf") || n.toLowerCase().endsWith(".otf"));
            if (ttf != null && ttf.length > 0) {
                java.awt.GraphicsEnvironment ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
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
    static final java.util.LinkedHashMap<String, Integer> ACCENTS = new java.util.LinkedHashMap<>() {{
        put("Reality Red", 0xEF4444);
        put("Blue",        0x3B82F6);
        put("Green",       0x22C55E);
        put("Purple",      0x8B5CF6);
        put("Orange",      0xF97316);
        put("Cyan",        0x06B6D4);
        put("Pink",        0xEC4899);
    }};
}
