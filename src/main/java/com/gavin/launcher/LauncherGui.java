package com.gavin.launcher;

import com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * GavinLauncher -- a Dawn-style graphical front end with profiles, a mods manager
 * and persistent settings. Built on Swing (bundled with the JDK, no extra libs).
 */
public final class LauncherGui {

    // --- dark theme ---
    private static final Color BG       = new Color(0x1A1C22);  // base (a touch lifted, less gloomy)
    private static final Color PANEL    = new Color(0x272B36);  // cards: warmer, lighter
    private static final Color FIELD    = new Color(0x333948);
    private static final Color TEXT     = new Color(0xF2F3F6);  // brighter text
    private static final Color MUTED    = new Color(0xA6ADBA);
    private static Color ACCENT         = new Color(0xF43F5E);  // vibrant Reality rose-red (themable)
    private static Color ACCENT2        = new Color(0x8B5CF6);  // secondary accent for gradients (violet)
    private static final Color LINE     = new Color(0x3C4150);
    private static final Color SIDEBAR  = new Color(0x15161B);  // darker rail
    private static final Color SEL      = new Color(0x32374A);  // active nav item (hint of accent)
    private static final Color SELHOVER = new Color(0x282C38);  // hovered nav item

    private static final Color GREEN    = new Color(0x4CAF50);  // running / installed indicator
    private static final Color GREEN_DK = new Color(0x3C8C40);  // letter tiles / toggle on
    private static final Color STOP_RED = new Color(0xC0392B);  // Stop button

    /** Cached Font lookup — identical fonts are reused instead of re-allocated on every row/paint. */
    private static final java.util.Map<String, Font> FONT_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static Font font(String family, int style, int size) {
        return FONT_CACHE.computeIfAbsent(family + "|" + style + "|" + size,
                k -> new Font(family, style, size));
    }

    // Fonts: a clean UI face + a bolder display face for titles (best available on this PC).
    // Non-final so the Pixel-Art theme can swap them at startup.
    private static String UI_FAMILY = pickFamily("Segoe UI Variable", "Segoe UI", "Inter", "SansSerif");
    private static String DISPLAY_FAMILY = pickFamily("Bahnschrift", "Segoe UI Semibold", "Segoe UI", "SansSerif");

    private static String pickFamily(String... prefs) {
        java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String p : prefs) if (have.contains(p)) return p;
        return "SansSerif";
    }

    /** Try to register a bundled pixel font (reality-content/fonts/*.ttf) so the Pixel-Art theme has one even if none is installed. */
    private static String registerPixelFont() {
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
    private static void applyFontTheme(String theme) {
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

    private static final Path ROOT = Path.of("run");
    /** Built-in Azure app so users just click "Add account" — no Azure setup needed. */
    private static final String DEFAULT_CLIENT_ID = "44b9663a-ccbc-48b4-8957-19ebb919a0aa";

    /** This build's version (keep in step with the installer --app-version). */
    static final String VERSION = "2.2";
    /** GitHub "owner/repo" to auto-update from. Empty = auto-update off until set. */
    static final String UPDATE_REPO = "gavygavgames/reality-client";
    private String clientId() {
        String c = config.azureClientId;
        return (c == null || c.isBlank()) ? DEFAULT_CLIENT_ID : c.trim();
    }

    private final Config config = Config.load();
    private final List<String> onlineCache = new ArrayList<>(); // versions fetched from Mojang

    private JFrame frame;
    private JLabel avatar;
    private JTextArea log;
    private final StringBuilder logBuffer = new StringBuilder();  // console output waiting to be shown
    private javax.swing.Timer logFlushTimer;                      // batches appends so the game can't flood the UI
    private static final int LOG_MAX_CHARS = 200_000;             // cap the log pane so it never grows unbounded
    private JProgressBar progress;

    private JPanel profileCardHost;
    private JPanel homeProfileHost;
    private JComponent homeRoot;                 // Home screen root (paints the main-menu background image)
    private JLabel playCardName, playCardSub;   // big "Selected profile" play card on Home
    private JComponent playCard;                 // the card itself (repainted when its banner changes)
    private int selProfile = 0;

    // Host Server tab
    // Dawn-style multi-server hosting
    private final java.util.Map<String, ServerHost> serverHosts = new java.util.HashMap<>();
    private final java.util.Map<String, JTextArea> serverLogs = new java.util.HashMap<>();
    private CardLayout serverCardLayout;
    private JPanel serverCards;        // "list" | "console"
    private JPanel serverListHost;     // scrollable host of server cards
    private JScrollPane serverConsoleScroll;
    private JTextArea serverConsole;   // console of the currently-open server
    private JButton serverStartBtn;
    private JTextField serverCmd;
    private JLabel serverTitleLabel;
    private String openServerName;     // which server the console view is showing

    // Dawn-style content manager (mods + resource packs + shaders in one tabbed table)
    private JPanel contentListHost;  private JLabel contentHeading;
    private JTextField contentSearch; private String contentFilter = "";
    private String contentCat = "All";                 // All | Mods | Resource Packs | Shaders | Disabled
    private final List<JButton> contentCatTabs = new ArrayList<>();
    private int modsScanGen = 0;                        // guards against stale async mod scans
    private String profileFilter = "Java";             // Java | Bedrock | Pinned | Custom | Server | Modpack
    private final List<JButton> profileCatTabs = new ArrayList<>();
    private JTextField profileSearch;                  // Profiles-tab search box
    // Worlds + Logs tabs
    private JPanel worldListHost;    private JLabel worldHeading;
    private JPanel logListHost;      private JLabel logHeading;
    private JTextArea logView;       private JScrollPane logViewScroll;
    // profile pickers on the content/worlds/logs tabs, all synced to the active profile
    private JComboBox<String> contentProfileBox, worldProfileBox, logProfileBox;
    private boolean syncingProfileBox = false;   // guards the pickers during programmatic refill

    // multi-instance: which accounts/profiles are currently in-game
    private final java.util.Set<String> accountsInUse = new java.util.HashSet<>();
    private final java.util.Set<String> profilesRunning = new java.util.HashSet<>();
    /** Live launch threads by profile name, so Stop can cancel a launch still downloading. */
    private final java.util.Map<String, Thread> launchThreads = new java.util.concurrent.ConcurrentHashMap<>();
    /** Cache of loaded profile banner images, keyed by file path (so paint isn't reloading from disk). */
    private final java.util.Map<String, java.awt.image.BufferedImage> bannerCache = new java.util.concurrent.ConcurrentHashMap<>();
    /** Banner paths that failed to load, so we don't retry them from disk on every repaint. */
    private final java.util.Set<String> bannerMisses = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Lazy tab construction: builders for tabs not yet created, and the set already built. */
    private final java.util.Map<String, java.util.function.Supplier<JComponent>> cardBuilders = new java.util.HashMap<>();
    private final java.util.Set<String> builtCards = new java.util.HashSet<>();
    private int launchingCount = 0;

    private JLabel accountStatus;
    private JButton signInOutButton;
    private JComboBox<String> accountBox;
    private JTextField clientIdField;
    private JLabel settingsSkinPreview;
    private JLabel homeWelcome;
    private JLabel heroName;
    private JButton updateBtn;              // hidden until an update is found
    private Updater.Update pendingUpdate;   // the available update, when any
    private JLabel heroAvatar;
    private JComboBox<String> heroAccountBox;
    private JLabel accountPillAvatar, accountPillName;   // Dawn-style account picker pill
    private JLabel runningLabel;
    private boolean updatingAccounts = false;   // guards combo listeners during programmatic refill
    private JLabel playAccountLabel;
    private JDialog codeDialog;
    private Config.Account pickResult;     // result of the account chooser dialog
    private boolean pickAddRequested;      // chooser's "Add another account" was clicked

    private CardLayout cardLayout;
    private JPanel cards;
    private final List<NavButton> navButtons = new ArrayList<>();
    private final java.util.Deque<String> navHistory = new java.util.ArrayDeque<>();
    private String currentCard = "home";
    private JButton backButton;
    private JLabel crumbLabel;


    /** A Dawn-style sidebar nav item: flat, full-width, accent stripe when active. */
    private static final class NavButton extends JButton {
        private boolean active;
        private GlyphIcon navIcon;
        private Color navColor = ACCENT;
        NavButton(String text) {
            super(text);
            setHorizontalAlignment(SwingConstants.LEFT);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setForeground(MUTED);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(15, 22, 15, 14));
            setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        void setNavIcon(GlyphIcon icon, Color color) { this.navIcon = icon; this.navColor = color; setIcon(icon); }
        void setActive(boolean a) { active = a; setForeground(a ? Color.WHITE : MUTED); repaint(); }
        private static Color fade(Color c, int a) { return new Color(c.getRed(), c.getGreen(), c.getBlue(), a); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            boolean hover = getModel().isRollover();
            if (active) {
                g2.setColor(fade(navColor, 46));                                   // soft colour wash
                g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
                g2.setColor(navColor);                                             // colour accent bar
                g2.fillRoundRect(6, 6, 4, getHeight() - 12, 4, 4);
            } else if (hover) {
                g2.setColor(SELHOVER);
                g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
            }
            // colourful, state-reactive icon: full colour when active/hovered, gently dimmed when idle
            if (navIcon != null) navIcon.color = (active || hover) ? navColor : fade(navColor, 150);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** A flat, rounded, hover-highlighting button (makes Swing look modern). */
    private static final class RoundButton extends JButton {
        private Color base;
        void setBase(Color c) { this.base = c; repaint(); }
        RoundButton(String text, Color base) {
            super(text);
            this.base = base;
            setForeground(Color.WHITE);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(11, 22, 11, 22));
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color c = base;
            if (!isEnabled()) c = new Color(base.getRed(), base.getGreen(), base.getBlue(), 90);
            else if (getModel().isPressed()) c = c.darker();
            else if (getModel().isRollover()) c = c.brighter();
            int w = getWidth(), h = getHeight();
            // glossy vertical gradient: a touch lighter on top
            Color top = new Color(
                    Math.min(255, c.getRed() + 28), Math.min(255, c.getGreen() + 28),
                    Math.min(255, c.getBlue() + 28), c.getAlpha());
            g2.setPaint(new GradientPaint(0, 0, top, 0, h, c));
            g2.fillRoundRect(0, 0, w, h, 14, 14);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Full-area ambient background: vertical dark gradient + a soft red glow up top. */
    private static final class BackgroundPanel extends JPanel {
        BackgroundPanel(LayoutManager lm) { super(lm); setOpaque(true); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            // diagonal base gradient with a hint of warmth
            g2.setPaint(new GradientPaint(0, 0, new Color(0x2A1A24), w, h, BG));
            g2.fillRect(0, 0, w, h);
            // vibrant twin glows: accent (rose) top-left, violet top-right
            g2.setPaint(new RadialGradientPaint(
                    new Point2D.Float(w * 0.18f, h * -0.05f), Math.max(w, h) * 0.8f,
                    new float[]{0f, 1f},
                    new Color[]{new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), 70),
                            new Color(ACCENT.getRed(), ACCENT.getGreen(), ACCENT.getBlue(), 0)}));
            g2.fillRect(0, 0, w, h);
            g2.setPaint(new RadialGradientPaint(
                    new Point2D.Float(w * 0.92f, h * 0.02f), Math.max(w, h) * 0.7f,
                    new float[]{0f, 1f},
                    new Color[]{new Color(ACCENT2.getRed(), ACCENT2.getGreen(), ACCENT2.getBlue(), 55),
                            new Color(ACCENT2.getRed(), ACCENT2.getGreen(), ACCENT2.getBlue(), 0)}));
            g2.fillRect(0, 0, w, h);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** A panel that paints a rounded horizontal gradient (for the hero banner). */
    private static final class GradientPanel extends JPanel {
        private final Color a, b;
        GradientPanel(Color a, Color b) { this.a = a; this.b = b; setOpaque(false); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setPaint(new GradientPaint(0, 0, a, getWidth(), getHeight(), b));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** Small vector icons drawn in the component's foreground colour (no image files). */
    private static final class GlyphIcon implements Icon {
        private final String kind;
        private final int size;
        Color color;   // when set, overrides the component foreground (lets nav icons be colourful)
        GlyphIcon(String kind, int size) { this.kind = kind; this.size = size; }
        public int getIconWidth() { return size; }
        public int getIconHeight() { return size; }
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(color != null ? color : c.getForeground());
            g2.translate(x, y);
            int s = size;
            switch (kind) {
                case "home" -> g2.fillPolygon(
                        new int[]{(int)(s*0.22), (int)(s*0.22), (int)(s*0.84)},
                        new int[]{(int)(s*0.15), (int)(s*0.85), (int)(s*0.50)}, 3);
                case "profiles" -> {
                    int r = (int)(s*0.26);
                    g2.fillOval(s/2 - r, (int)(s*0.08), r*2, r*2);
                    g2.fillRoundRect((int)(s*0.16), (int)(s*0.56), (int)(s*0.68), (int)(s*0.42), 10, 10);
                }
                case "mods" -> {
                    int gap = (int)(s*0.12), w = (int)(s*0.30);
                    g2.fillRoundRect(gap, gap, w, w, 3, 3);
                    g2.fillRoundRect(s-gap-w, gap, w, w, 3, 3);
                    g2.fillRoundRect(gap, s-gap-w, w, w, 3, 3);
                    g2.fillRoundRect(s-gap-w, s-gap-w, w, w, 3, 3);
                }
                case "settings" -> {
                    g2.setStroke(new BasicStroke(Math.max(2f, s*0.12f)));
                    int cx = s/2, cy = s/2, rr = (int)(s*0.26);
                    g2.drawOval(cx-rr, cy-rr, rr*2, rr*2);
                    for (int i = 0; i < 8; i++) {
                        double an = Math.PI * i / 4;
                        int x1 = (int)(cx+Math.cos(an)*rr),        y1 = (int)(cy+Math.sin(an)*rr);
                        int x2 = (int)(cx+Math.cos(an)*(s*0.46)),  y2 = (int)(cy+Math.sin(an)*(s*0.46));
                        g2.drawLine(x1, y1, x2, y2);
                    }
                }
                case "server" -> {
                    int h = (int)(s*0.26), g3 = (int)(s*0.08);
                    for (int row = 0; row < 2; row++) {
                        int yy = (int)(s*0.16) + row * (h + (int)(s*0.1));
                        g2.fillRoundRect((int)(s*0.12), yy, (int)(s*0.76), h, 3, 3);
                        g2.setColor(GREEN);
                        g2.fillOval((int)(s*0.70), yy + h/2 - 2, 4, 4);
                        g2.setColor(c.getForeground());
                    }
                }
                case "bedrock" -> {
                    // a simple isometric block (Bedrock = block game)
                    int cx = s/2, cy = s/2, w = (int)(s*0.32), hh = (int)(s*0.18);
                    int[] tx = {cx, cx + w, cx, cx - w};
                    int[] ty = {cy - hh * 2, cy - hh, cy, cy - hh};
                    g2.drawPolygon(tx, ty, 4);
                    g2.drawLine(cx - w, cy - hh, cx - w, cy + hh);
                    g2.drawLine(cx + w, cy - hh, cx + w, cy + hh);
                    g2.drawLine(cx, cy, cx, cy + hh * 2);
                    g2.drawLine(cx - w, cy + hh, cx, cy + hh * 2);
                    g2.drawLine(cx + w, cy + hh, cx, cy + hh * 2);
                }
                case "back" -> {
                    g2.setStroke(new BasicStroke(Math.max(2f, s*0.14f),
                            BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int cy = s/2;
                    // arrow shaft
                    g2.drawLine((int)(s*0.22), cy, (int)(s*0.82), cy);
                    // arrow head
                    g2.drawLine((int)(s*0.22), cy, (int)(s*0.46), (int)(s*0.26));
                    g2.drawLine((int)(s*0.22), cy, (int)(s*0.46), (int)(s*0.74));
                }
                case "shaders" -> {
                    // a half-shaded sphere (light + shadow)
                    int r = (int)(s*0.36), cx = s/2, cy = s/2;
                    g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                    g2.drawOval(cx - r, cy - r, r*2, r*2);
                    g2.fillArc(cx - r, cy - r, r*2, r*2, 90, 180);
                }
                case "textures" -> {
                    // a checkerboard (texture swatch)
                    int cell = (int)(s*0.26), ox = (int)(s*0.11), oy = (int)(s*0.11);
                    for (int i = 0; i < 3; i++)
                        for (int j = 0; j < 3; j++)
                            if (((i + j) & 1) == 0) g2.fillRect(ox + i*cell, oy + j*cell, cell, cell);
                }
                case "worlds" -> {
                    // a globe
                    int r = (int)(s*0.36), cx = s/2, cy = s/2;
                    g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                    g2.drawOval(cx - r, cy - r, r*2, r*2);
                    g2.drawLine(cx - r, cy, cx + r, cy);
                    g2.drawOval(cx - (int)(r*0.45), cy - r, (int)(r*0.9), r*2);
                }
                case "logs" -> {
                    // a document with lines
                    int rx = (int)(s*0.20), ry = (int)(s*0.12), w = (int)(s*0.60), h = (int)(s*0.76);
                    g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.08f)));
                    g2.drawRoundRect(rx, ry, w, h, 4, 4);
                    for (int i = 0; i < 3; i++) {
                        int ly = ry + (int)(h*0.30) + (int)(i * h * 0.22);
                        g2.drawLine(rx + (int)(w*0.22), ly, rx + (int)(w*0.78), ly);
                    }
                }
                case "close" -> {
                    g2.setStroke(new BasicStroke(Math.max(2f, s*0.13f),
                            BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.drawLine((int)(s*0.28), (int)(s*0.28), (int)(s*0.72), (int)(s*0.72));
                    g2.drawLine((int)(s*0.72), (int)(s*0.28), (int)(s*0.28), (int)(s*0.72));
                }
                case "update" -> {
                    // two opposing arrows (up / down) = check for updates
                    g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.10f),
                            BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int lx = (int)(s*0.34), rx2 = (int)(s*0.66);
                    g2.drawLine(lx, (int)(s*0.18), lx, (int)(s*0.82));          // left shaft
                    g2.drawLine(lx, (int)(s*0.18), (int)(s*0.22), (int)(s*0.40)); // up head
                    g2.drawLine(lx, (int)(s*0.18), (int)(s*0.46), (int)(s*0.40));
                    g2.drawLine(rx2, (int)(s*0.18), rx2, (int)(s*0.82));         // right shaft
                    g2.drawLine(rx2, (int)(s*0.82), (int)(s*0.54), (int)(s*0.60)); // down head
                    g2.drawLine(rx2, (int)(s*0.82), (int)(s*0.78), (int)(s*0.60));
                }
                case "play" -> g2.fillPolygon(
                        new int[]{(int)(s*0.26), (int)(s*0.26), (int)(s*0.80)},
                        new int[]{(int)(s*0.18), (int)(s*0.82), (int)(s*0.50)}, 3);
                case "chevron" -> {   // a down caret
                    g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.12f),
                            BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.drawLine((int)(s*0.26), (int)(s*0.38), (int)(s*0.50), (int)(s*0.64));
                    g2.drawLine((int)(s*0.50), (int)(s*0.64), (int)(s*0.74), (int)(s*0.38));
                }
                case "download" -> {
                    g2.setStroke(new BasicStroke(Math.max(1.8f, s*0.11f),
                            BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int cx = s/2;
                    g2.drawLine(cx, (int)(s*0.16), cx, (int)(s*0.62));            // shaft
                    g2.drawLine(cx, (int)(s*0.62), (int)(s*0.30), (int)(s*0.44)); // head
                    g2.drawLine(cx, (int)(s*0.62), (int)(s*0.70), (int)(s*0.44));
                    g2.drawLine((int)(s*0.22), (int)(s*0.82), (int)(s*0.78), (int)(s*0.82)); // tray
                }
                case "wardrobe" -> {   // a clothes hanger
                    g2.setStroke(new BasicStroke(Math.max(1.6f, s*0.09f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int cx = s/2;
                    g2.drawArc((int)(s*0.42), (int)(s*0.14), (int)(s*0.16), (int)(s*0.16), -30, 190); // hook
                    g2.drawLine(cx, (int)(s*0.28), cx, (int)(s*0.34));                                  // neck
                    g2.drawLine(cx, (int)(s*0.34), (int)(s*0.16), (int)(s*0.64));                       // left arm
                    g2.drawLine(cx, (int)(s*0.34), (int)(s*0.84), (int)(s*0.64));                       // right arm
                    g2.drawLine((int)(s*0.16), (int)(s*0.64), (int)(s*0.84), (int)(s*0.64));            // bar
                }
            }
            g2.dispose();
        }
    }

    /** A Dawn-style sliding on/off switch (green when on, grey when off). */
    private static final class ToggleSwitch extends JComponent {
        private boolean on;
        ToggleSwitch(boolean on, Runnable onToggle) {
            this.on = on;
            setOpaque(false);
            setPreferredSize(new Dimension(46, 26));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(on ? "Enabled — click to disable" : "Disabled — click to enable");
            addMouseListener(new java.awt.event.MouseAdapter() {
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    ToggleSwitch.this.on = !ToggleSwitch.this.on;
                    repaint();
                    if (onToggle != null) onToggle.run();
                }
            });
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            int pillH = h - 6, pillY = (h - pillH) / 2;           // vertically centered track
            g2.setColor(on ? GREEN_DK : new Color(0x4A4F59));
            g2.fillRoundRect(0, pillY, w, pillH, pillH, pillH);
            g2.setColor(Color.WHITE);
            int knob = pillH - 4, ky = pillY + 2;                 // knob centered on the track
            int kx = on ? w - knob - 2 : 2;
            g2.fillOval(kx, ky, knob, knob);
            g2.dispose();
        }
    }

    public static void launch() {
        SwingUtilities.invokeLater(() -> new LauncherGui().build());
    }

    /** Named accent presets offered in Settings. */
    private static final java.util.LinkedHashMap<String, Integer> ACCENTS = new java.util.LinkedHashMap<>() {{
        put("Reality Red", 0xEF4444);
        put("Blue",        0x3B82F6);
        put("Green",       0x22C55E);
        put("Purple",      0x8B5CF6);
        put("Orange",      0xF97316);
        put("Cyan",        0x06B6D4);
        put("Pink",        0xEC4899);
    }};

    /** Set the global accent colour from config (hex like "EF4444"); default Reality red. */
    private void applyAccent() {
        try {
            String hex = config.accentColor == null ? "" : config.accentColor.trim().replace("#", "");
            if (!hex.isEmpty()) ACCENT = new Color(Integer.parseInt(hex, 16));
        } catch (Exception ignored) { }
    }

    /** Modern flat dark theme (FlatLaf) tuned to our palette + rounded corners. */
    private void setupTheme() {
        try {
            com.formdev.flatlaf.FlatDarkLaf.setup();   // install first...
            // ...then override its defaults with our palette + rounded corners
            UIManager.put("defaultFont", font(UI_FAMILY, Font.PLAIN, 15));  // bigger text everywhere
            UIManager.put("Button.arc", 14);
            UIManager.put("Component.arc", 12);
            UIManager.put("ProgressBar.arc", 12);
            UIManager.put("TextComponent.arc", 10);
            UIManager.put("ScrollBar.thumbArc", 999);
            UIManager.put("ScrollBar.width", 12);
            UIManager.put("Panel.background", BG);
            UIManager.put("OptionPane.background", BG);
            UIManager.put("Viewport.background", PANEL);
            UIManager.put("List.background", PANEL);
            UIManager.put("TextArea.background", PANEL);
            UIManager.put("ScrollPane.background", PANEL);
            UIManager.put("TextField.background", FIELD);
            UIManager.put("ComboBox.background", FIELD);
            UIManager.put("TabbedPane.background", BG);
            UIManager.put("TabbedPane.selectedBackground", PANEL);
            UIManager.put("TabbedPane.tabHeight", 36);
            UIManager.put("TabbedPane.selectedForeground", ACCENT);
            UIManager.put("TabbedPane.underlineColor", ACCENT);
            UIManager.put("Component.focusColor", ACCENT);
            UIManager.put("ProgressBar.foreground", ACCENT);
        } catch (Exception ignored) { }
    }

    private void build() {
        applyAccent();                               // theme colour from Settings
        Launcher.javaOverride = config.javaPath;     // Java override from Settings
        applyFontTheme(config.theme);                 // Pixel-Art theme (or default) fonts
        try { ImageIO.scanForPlugins(); } catch (Exception ignored) { }  // register WebP reader for mod icons
        setupTheme();
        frame = new JFrame("Reality Client");
        frame.setIconImage(brandImage());
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        // Bigger default window (clamped to the screen so it still fits small laptops).
        java.awt.Dimension scr = java.awt.Toolkit.getDefaultToolkit().getScreenSize();
        frame.setSize(Math.min(1180, scr.width - 80), Math.min(760, scr.height - 80));
        frame.setMinimumSize(new Dimension(780, 520));
        frame.setLocationRelativeTo(null);
        frame.getContentPane().setBackground(BG);

        // swappable content pages (with ambient gradient background)
        cardLayout = new CardLayout();
        cards = new BackgroundPanel(cardLayout);
        // Build only the Home card now; the rest build the first time they're opened (faster startup).
        cards.add(pad(buildHomeCard()), "home");
        builtCards.add("home");
        cardBuilders.put("profiles", this::buildProfilesTab);
        cardBuilders.put("mods",     this::buildModsTab);
        cardBuilders.put("wardrobe", this::buildWardrobeTab);
        cardBuilders.put("worlds",   this::buildWorldsTab);
        cardBuilders.put("logs",     this::buildLogsTab);
        cardBuilders.put("server",   this::buildServerCard);
        cardBuilders.put("settings", this::buildSettingsTab);

        JPanel main = new JPanel(new BorderLayout());
        main.setBackground(BG);
        main.add(buildTopBar(), BorderLayout.NORTH);
        main.add(cards, BorderLayout.CENTER);
        main.add(buildPlayBar(), BorderLayout.SOUTH);

        frame.add(buildSidebar(), BorderLayout.WEST);
        frame.add(main, BorderLayout.CENTER);

        redirectConsoleToLog();
        frame.setVisible(true);

        showCard("home");
        refreshProfiles();
        refreshAvatar();
        refreshAccount();
        loadVersions();
        String startCard = System.getenv("RC_CARD");
        if (startCard != null && !startCard.isBlank()) showCard(startCard);
        maybeScreenshot();
        checkForUpdate();
    }

    /** On startup, check GitHub Releases; if a newer build exists, reveal the Update button. */
    private void checkForUpdate() {
        new Thread(() -> {
            Updater.Update u = Updater.check(UPDATE_REPO, VERSION);
            if (u == null) return;
            SwingUtilities.invokeLater(() -> {
                pendingUpdate = u;
                if (updateBtn != null) {
                    updateBtn.setText("Update to " + u.version());
                    updateBtn.setVisible(true);
                }
            });
        }, "update-check").start();
    }

    /** Download the update's installer and run it, then quit so it can replace the app. */
    private void doUpdate(Updater.Update u) {
        if (!confirm("Update Reality Client to " + u.version() + " now?")) return;
        log.append("\nDownloading update " + u.version() + "…\n");
        new Thread(() -> {
            try {
                Path exe = Updater.downloadInstaller(u.exeUrl());
                new ProcessBuilder(exe.toAbsolutePath().toString()).start();
                SwingUtilities.invokeLater(() -> System.exit(0));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> info("Update failed: " + ex.getMessage()));
            }
        }, "update-download").start();
    }

    /** If RC_SHOT is set, paint the window to that PNG (works even on a locked screen). */
    private void maybeScreenshot() {
        String path = System.getenv("RC_SHOT");
        if (path == null || path.isBlank()) return;
        javax.swing.Timer t = new javax.swing.Timer(1100, e -> {
            try {
                BufferedImage img = new BufferedImage(Math.max(1, frame.getWidth()),
                        Math.max(1, frame.getHeight()), BufferedImage.TYPE_INT_RGB);
                Graphics2D g = img.createGraphics();
                frame.paintAll(g);
                g.dispose();
                ImageIO.write(img, "png", new File(path));
                System.out.println("screenshot written: " + path);
            } catch (Exception ex) { System.out.println("shot failed: " + ex); }
        });
        t.setRepeats(false);
        t.start();
    }

    private JComponent pad(JComponent c) {
        c.setBorder(new EmptyBorder(18, 20, 14, 20));
        return c;
    }

    /** The app icon image: reality-content/icon.png if present, else a drawn fallback. */
    private Image brandImage() {
        try {
            File f = new File("reality-content/icon.png");
            if (f.exists()) { BufferedImage b = ImageIO.read(f); if (b != null) return b; }
        } catch (Exception ignored) { }
        return makeAppIcon(64);
    }

    /** Loads a PNG scaled square, or null if the file isn't there. */
    private ImageIcon loadScaledIcon(String path, int size) {
        try {
            File f = new File(path);
            if (!f.exists()) return null;
            BufferedImage b = ImageIO.read(f);
            if (b == null) return null;
            return new ImageIcon(b.getScaledInstance(size, size, Image.SCALE_SMOOTH));
        } catch (Exception e) { return null; }
    }

    /** A rounded gradient tile with centered white letters (e.g. "CU" for custom mods). */
    private BufferedImage makeLetterTile(String letters, int s, Color col) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setPaint(new GradientPaint(0, 0, col.brighter(), 0, s, col.darker()));
        g2.fillRoundRect(0, 0, s, s, (int)(s*0.28), (int)(s*0.28));
        g2.setColor(Color.WHITE);
        int fs = (int)(s * 0.40);
        g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, fs));
        FontMetrics fm = g2.getFontMetrics();
        // shrink to fit if the text is too wide
        while (fm.stringWidth(letters) > s * 0.80 && fs > 6) {
            fs--; g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, fs)); fm = g2.getFontMetrics();
        }
        g2.drawString(letters, (s - fm.stringWidth(letters)) / 2,
                (s + fm.getAscent() - fm.getDescent()) / 2);
        g2.dispose();
        return img;
    }

    /** A branded app icon: red rounded square with a white "R". */
    private BufferedImage makeAppIcon(int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setPaint(new GradientPaint(0, 0, ACCENT.brighter(), 0, s, ACCENT.darker()));
        g2.fillRoundRect(0, 0, s, s, (int)(s*0.28), (int)(s*0.28));
        g2.setColor(Color.WHITE);
        g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, (int)(s*0.62)));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString("R", (s - fm.stringWidth("R")) / 2, (s + fm.getAscent() - fm.getDescent()) / 2);
        g2.dispose();
        return img;
    }

    // =============================================================== sidebar

    private JComponent buildSidebar() {
        JPanel side = new JPanel();
        side.setBackground(SIDEBAR);
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(new EmptyBorder(18, 10, 12, 10));
        side.setPreferredSize(new Dimension(196, 10));

        ImageIcon logoIcon = loadScaledIcon("reality-content/logo.png", 30);
        JLabel logo = logoIcon != null
                ? new JLabel("  Reality Client", logoIcon, SwingConstants.LEFT)
                : new JLabel("<html><span style='color:#EF4444'>❖</span> Reality <b>Client</b></html>");
        logo.setIconTextGap(8);
        logo.setForeground(TEXT);
        logo.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        logo.setAlignmentX(Component.LEFT_ALIGNMENT);
        logo.setBorder(new EmptyBorder(4, 6, 18, 0));
        side.add(logo);

        side.add(navButton("Play", "home"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Profiles", "profiles"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Content", "mods"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Wardrobe", "wardrobe"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Worlds", "worlds"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Logs", "logs"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Server", "server"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Settings", "settings"));

        side.add(Box.createVerticalGlue());

        // account chip = sign-in / account button
        JPanel chip = new JPanel(new BorderLayout(10, 0));
        chip.setBackground(SEL);
        chip.setAlignmentX(Component.LEFT_ALIGNMENT);
        chip.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        chip.setBorder(new EmptyBorder(8, 10, 8, 10));
        chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        avatar = new JLabel();
        avatar.setPreferredSize(new Dimension(38, 38));
        chip.add(avatar, BorderLayout.WEST);
        playAccountLabel = muted("Sign in");
        chip.add(playAccountLabel, BorderLayout.CENTER);
        JLabel caret = new JLabel(new GlyphIcon("chevron", 12));   // hints this switches accounts
        caret.setForeground(MUTED);
        chip.add(caret, BorderLayout.EAST);
        chip.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (config.accounts.isEmpty()) {
                    onSignIn();
                } else {
                    showAccountMenu(chip);
                }
            }
        });
        side.add(chip);
        return side;
    }

    private JButton navButton(String text, String card) {
        NavButton b = new NavButton(text);
        b.setActionCommand(card);
        b.setNavIcon(new GlyphIcon(card, 18), navColor(card));
        b.setIconTextGap(12);
        b.addActionListener(e -> showCard(card));
        navButtons.add(b);
        return b;
    }

    /** A cheerful per-tab icon colour. */
    private static Color navColor(String card) {
        return switch (card) {
            case "home"     -> new Color(0x4CAF50);  // green
            case "profiles" -> new Color(0x3B82F6);  // blue
            case "mods"     -> new Color(0xF97316);  // orange
            case "wardrobe" -> new Color(0xEC4899);  // pink
            case "worlds"   -> new Color(0x06B6D4);  // cyan
            case "logs"     -> new Color(0xA855F7);  // purple
            case "server"   -> new Color(0x14B8A6);  // teal
            case "settings" -> new Color(0xF5B301);  // amber
            default          -> ACCENT;
        };
    }

    /** A slim top bar: a Back button (history-aware) + the current page name. */
    private JComponent buildTopBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBackground(BG);
        bar.setBorder(new EmptyBorder(10, 16, 2, 16));

        backButton = new JButton("Back");
        backButton.setIcon(new GlyphIcon("back", 14));
        backButton.setIconTextGap(8);
        backButton.setFocusPainted(false);
        backButton.setForeground(TEXT);
        backButton.setBackground(SEL);
        backButton.setBorder(new EmptyBorder(6, 14, 6, 16));
        backButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        backButton.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
        backButton.setContentAreaFilled(true);
        backButton.addActionListener(e -> goBack());
        backButton.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { if (backButton.isEnabled()) backButton.setBackground(SELHOVER); }
            public void mouseExited(java.awt.event.MouseEvent e)  { backButton.setBackground(SEL); }
        });

        crumbLabel = new JLabel("Play");
        crumbLabel.setForeground(MUTED);
        crumbLabel.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));

        bar.add(backButton, BorderLayout.WEST);
        bar.add(crumbLabel, BorderLayout.CENTER);
        updateBackButton();
        return bar;
    }

    private static String cardTitle(String card) {
        switch (card) {
            case "home":     return "Play";
            case "profiles": return "Profiles";
            case "mods":     return "Content";
            case "wardrobe": return "Wardrobe";
            case "worlds":   return "Worlds";
            case "logs":     return "Logs";
            case "server":   return "Host Server";
            case "bedrock":  return "Bedrock";
            case "settings": return "Settings";
            default:         return card;
        }
    }

    private void updateBackButton() {
        if (backButton != null) {
            boolean can = !navHistory.isEmpty();
            backButton.setEnabled(can);
            backButton.setForeground(can ? TEXT : new Color(0x5A5F68));
            // when enabled it reads as a pill; when there's nowhere to go, it blends into the bar
            backButton.setContentAreaFilled(can);
            backButton.setBackground(can ? SEL : BG);
            backButton.setCursor(Cursor.getPredefinedCursor(can ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        }
        if (crumbLabel != null) crumbLabel.setText(cardTitle(currentCard));
    }

    private void goBack() {
        if (navHistory.isEmpty()) return;
        showCard(navHistory.pop(), false);
    }

    private void showCard(String card) { showCard(card, true); }

    /** Build a tab the first time it's opened (lazy construction for faster startup). */
    private void ensureCardBuilt(String card) {
        if (builtCards.contains(card)) return;
        java.util.function.Supplier<JComponent> builder = cardBuilders.get(card);
        if (builder == null) return;
        cards.add(pad(builder.get()), card);
        builtCards.add(card);
    }

    private void showCard(String card, boolean record) {
        if (record && !card.equals(currentCard)) {
            navHistory.push(currentCard);
            if (navHistory.size() > 50) navHistory.removeLast();
        }
        currentCard = card;
        ensureCardBuilt(card);
        cardLayout.show(cards, card);
        for (NavButton b : navButtons) b.setActive(b.getActionCommand().equals(card));
        if (card.equals("profiles")) refreshProfiles();
        if (card.equals("mods")) refreshMods();
        if (card.equals("worlds")) refreshWorlds();
        if (card.equals("logs")) refreshLogs();
        if (card.equals("server")) { if (serverCardLayout != null) serverCardLayout.show(serverCards, "list"); refreshServers(); }
        updateBackButton();
    }

    // =============================================================== play bar

    private JComponent buildPlayBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(PANEL);
        bar.setBorder(new EmptyBorder(8, 18, 8, 18));
        progress = new JProgressBar();
        progress.setVisible(false);
        progress.setForeground(ACCENT);
        progress.setBackground(FIELD);
        progress.setPreferredSize(new Dimension(10, 24));
        bar.add(progress, BorderLayout.CENTER);
        return bar;
    }

    // =============================================================== Home card

    private JComponent buildHomeCard() {
        JPanel root = new JPanel(new BorderLayout(0, 12)) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                java.awt.image.BufferedImage bg = bannerFor(config.menuBackground);
                if (bg != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    double scl = Math.max(getWidth() / (double) bg.getWidth(), getHeight() / (double) bg.getHeight());
                    int bw = (int) (bg.getWidth() * scl), bh = (int) (bg.getHeight() * scl);
                    g2.drawImage(bg, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setColor(new Color(0x14, 0x16, 0x1C, 175));   // dark scrim so cards/text stay readable
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.dispose();
                }
            }
        };
        root.setOpaque(false);
        homeRoot = root;

        // ---- account hero (avatar + username + account switcher) ----
        GradientPanel hero = new GradientPanel(new Color(0x9A1F3F), new Color(0x3D1E7A));
        hero.setLayout(new BorderLayout(16, 0));
        hero.setBorder(new EmptyBorder(14, 18, 14, 18));
        hero.setPreferredSize(new Dimension(10, 134));

        heroAvatar = new JLabel();
        heroAvatar.setPreferredSize(new Dimension(76, 76));
        heroAvatar.setHorizontalAlignment(SwingConstants.CENTER);
        hero.add(heroAvatar, BorderLayout.WEST);

        JPanel heroMid = new JPanel();
        heroMid.setOpaque(false);
        heroMid.setLayout(new BoxLayout(heroMid, BoxLayout.Y_AXIS));
        heroName = new JLabel("Not signed in");
        heroName.setForeground(Color.WHITE);
        heroName.setFont(font(DISPLAY_FAMILY, Font.BOLD, 24));
        heroName.setAlignmentX(Component.LEFT_ALIGNMENT);
        homeWelcome = new JLabel();     // reused for the "playing X" subline
        homeWelcome.setForeground(new Color(255, 255, 255, 210));
        homeWelcome.setFont(font(UI_FAMILY, Font.PLAIN, 13));
        homeWelcome.setAlignmentX(Component.LEFT_ALIGNMENT);
        heroAccountBox = null;   // replaced by the pill picker below
        heroMid.add(heroName);
        heroMid.add(Box.createVerticalStrut(2));
        heroMid.add(homeWelcome);
        heroMid.add(Box.createVerticalStrut(8));
        heroMid.add(buildAccountPill());
        heroMid.add(Box.createVerticalStrut(8));
        updateBtn = smallButton("Update available");
        updateBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        updateBtn.setMaximumSize(new Dimension(190, 32));
        updateBtn.setVisible(false);   // only appears when there's an update
        updateBtn.addActionListener(e -> { if (pendingUpdate != null) doUpdate(pendingUpdate); });
        heroMid.add(updateBtn);
        hero.add(heroMid, BorderLayout.CENTER);

        ImageIcon heroLogoIcon = loadScaledIcon("reality-content/logo.png", 64);
        JLabel heroLogo = heroLogoIcon != null ? new JLabel(heroLogoIcon) : new JLabel("REALITY");
        if (heroLogoIcon == null) {
            heroLogo.setForeground(new Color(255, 255, 255, 120));
            heroLogo.setFont(font(DISPLAY_FAMILY, Font.BOLD, 20));
        }
        heroLogo.setVerticalAlignment(SwingConstants.TOP);
        hero.add(heroLogo, BorderLayout.EAST);

        // hero + big "Selected profile" play card, stacked at the top
        hero.setAlignmentX(Component.LEFT_ALIGNMENT);
        hero.setMaximumSize(new Dimension(Integer.MAX_VALUE, 134));
        JPanel topStack = new JPanel();
        topStack.setOpaque(false);
        topStack.setLayout(new BoxLayout(topStack, BoxLayout.Y_AXIS));
        topStack.add(hero);
        topStack.add(Box.createVerticalStrut(12));
        topStack.add(buildPlayCard());
        root.add(topStack, BorderLayout.NORTH);

        // ---- profile rows ----
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        JLabel yourProfiles = muted("Your profiles");
        yourProfiles.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        yourProfiles.setBorder(new EmptyBorder(4, 2, 0, 0));

        homeProfileHost = new JPanel();
        homeProfileHost.setOpaque(false);
        homeProfileHost.setLayout(new BoxLayout(homeProfileHost, BoxLayout.Y_AXIS));
        JScrollPane pScroll = new JScrollPane(homeProfileHost);
        pScroll.setOpaque(false);
        pScroll.getViewport().setOpaque(false);
        pScroll.setBorder(null);
        pScroll.getVerticalScrollBar().setUnitIncrement(16);
        pScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

        // Bedrock editions panel (shown when the Bedrock edition is selected)
        JPanel bedrockPanel = new JPanel();
        bedrockPanel.setOpaque(false);
        bedrockPanel.setLayout(new BoxLayout(bedrockPanel, BoxLayout.Y_AXIS));
        bedrockPanel.add(bedrockRow("Bedrock — Release", Bedrock.RELEASE_FAMILY));
        bedrockPanel.add(Box.createVerticalStrut(10));
        bedrockPanel.add(bedrockRow("Bedrock — Preview", Bedrock.PREVIEW_FAMILY));
        bedrockPanel.add(Box.createVerticalGlue());

        // Java / Bedrock edition switch (like Dawn's content-edition toggle)
        CardLayout editionLayout = new CardLayout();
        JPanel editionArea = new JPanel(editionLayout);
        editionArea.setOpaque(false);
        editionArea.add(pScroll, "java");
        editionArea.add(bedrockPanel, "bedrock");

        JButton javaTab = smallButton("Java");
        JButton bedrockTab = smallButton("Bedrock");
        Runnable selJava = () -> { editionLayout.show(editionArea, "java");
            yourProfiles.setText("Your profiles"); javaTab.setBackground(ACCENT); bedrockTab.setBackground(SEL); };
        Runnable selBed = () -> { editionLayout.show(editionArea, "bedrock");
            yourProfiles.setText("Bedrock editions"); bedrockTab.setBackground(ACCENT); javaTab.setBackground(SEL); };
        javaTab.addActionListener(e -> selJava.run());
        bedrockTab.addActionListener(e -> selBed.run());

        JPanel seg = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        seg.setOpaque(false);
        seg.add(javaTab);
        seg.add(bedrockTab);
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(yourProfiles, BorderLayout.WEST);
        top.add(seg, BorderLayout.EAST);
        center.add(top, BorderLayout.NORTH);
        center.add(editionArea, BorderLayout.CENTER);
        selJava.run();

        root.add(center, BorderLayout.CENTER);

        // ---- bottom: action bar + compact log ----
        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);

        JPanel actionBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actionBar.setOpaque(false);
        JButton manageBtn = smallButton("Manage All Profiles");
        JButton addModsBtn = smallButton("Add Mods");
        manageBtn.addActionListener(e -> showCard("profiles"));
        addModsBtn.addActionListener(e -> showCard("mods"));
        runningLabel = muted("No running instances");
        runningLabel.setBorder(new EmptyBorder(0, 10, 0, 0));
        actionBar.add(manageBtn);
        actionBar.add(addModsBtn);
        actionBar.add(runningLabel);
        south.add(actionBar, BorderLayout.NORTH);

        log = new JTextArea();
        log.setEditable(false);
        log.setBackground(PANEL);
        log.setForeground(TEXT);
        log.setCaretColor(TEXT);
        log.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        log.setBorder(new EmptyBorder(8, 10, 8, 10));
        log.setText("Welcome to Reality Client.\n");
        // Log panel removed from Home (the Logs tab covers logs). The JTextArea stays in memory
        // so progress messages written via log.append / redirected stdout still have a sink.
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    /** A rounded info card for the Home side column, with an accent title; add body after. */
    private JPanel homeInfoCard(String title) {
        JPanel card = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(12, 14, 14, 14));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel t = new JLabel(title.toUpperCase());
        t.setForeground(ACCENT);
        t.setFont(font(DISPLAY_FAMILY, Font.BOLD, 12));
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(t);
        card.add(Box.createVerticalStrut(8));
        return card;
    }

    /** A "label: value" row for the At-a-glance card. */
    private JComponent statLine(String k, String v) {
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        JLabel kl = new JLabel(k);
        kl.setForeground(MUTED);
        kl.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        JLabel vl = new JLabel(v);
        vl.setForeground(TEXT);
        vl.setFont(font(UI_FAMILY, Font.BOLD, 12));
        row.add(kl, BorderLayout.WEST);
        row.add(vl, BorderLayout.EAST);
        return row;
    }

    // =============================================================== Bedrock

    /**
     * One Bedrock edition row: name, installed status, Launch button. The install check
     * shells out to PowerShell, so it runs on a background thread (never the UI thread)
     * and updates the row when it finishes — the launcher never freezes at startup.
     */
    private JComponent bedrockRow(String title, String family) {
        JPanel card = new JPanel(new BorderLayout(12, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setBorder(new EmptyBorder(14, 16, 14, 16));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 74));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(title);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel st = new JLabel("Checking…");
        st.setForeground(MUTED);
        st.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        st.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name);
        txt.add(Box.createVerticalStrut(3));
        txt.add(st);
        card.add(txt, BorderLayout.CENTER);

        RoundButton launch = new RoundButton("Launch", ACCENT);
        launch.setForeground(Color.WHITE);
        launch.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        launch.setPreferredSize(new Dimension(110, 38));
        launch.setEnabled(false);   // until the background check confirms it's installed
        launch.addActionListener(e -> {
            try { Bedrock.launch(family); log.append("Launching Bedrock (" + title + ")…\n"); }
            catch (Exception ex) { info("Couldn't launch Bedrock: " + ex.getMessage()); }
        });
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        east.setOpaque(false);
        east.add(launch);
        card.add(east, BorderLayout.EAST);

        // detect off the UI thread, then update the row
        new Thread(() -> {
            boolean inst = Bedrock.isInstalled(family);
            SwingUtilities.invokeLater(() -> {
                st.setText(inst ? "Installed" : "Not installed");
                st.setForeground(inst ? GREEN : MUTED);
                launch.setEnabled(inst);
            });
        }, "bedrock-check").start();

        return card;
    }

    /** Hero subline: which profile is active. */
    private void updateWelcome() {
        if (homeWelcome == null) return;
        homeWelcome.setText(config.selectedProfile == null || config.selectedProfile.isBlank()
                ? "" : "Playing " + config.selectedProfile);
        updatePlayCard();
    }

    /** The big "Selected profile" card on Home: profile name, specs, and a large Play button. */
    private JComponent buildPlayCard() {
        JPanel card = new JPanel(new BorderLayout(16, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                // selected profile's background photo (cover-fit, clipped, with a dark overlay for text)
                Config.Profile sp = config.selected();
                java.awt.image.BufferedImage banner = sp == null ? null : bannerFor(sp.bannerPath);
                if (banner != null) {
                    java.awt.Shape oldClip = g2.getClip();
                    g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 16, 16));
                    double scl = Math.max(getWidth() / (double) banner.getWidth(), getHeight() / (double) banner.getHeight());
                    int bw = (int) (banner.getWidth() * scl), bh = (int) (banner.getHeight() * scl);
                    g2.drawImage(banner, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setPaint(new GradientPaint(0, 0, new Color(0, 0, 0, 210), getWidth(), 0, new Color(0, 0, 0, 120)));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.setClip(oldClip);
                }
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setBorder(new EmptyBorder(14, 18, 14, 18));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 112));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel lbl = new JLabel("SELECTED PROFILE");
        lbl.setForeground(ACCENT);
        lbl.setFont(font(DISPLAY_FAMILY, Font.BOLD, 12));
        lbl.setAlignmentX(Component.LEFT_ALIGNMENT);
        playCardName = new JLabel("—");
        playCardName.setForeground(TEXT);
        playCardName.setFont(font(DISPLAY_FAMILY, Font.BOLD, 26));
        playCardName.setAlignmentX(Component.LEFT_ALIGNMENT);
        playCardSub = new JLabel("");
        playCardSub.setForeground(MUTED);
        playCardSub.setFont(font(UI_FAMILY, Font.PLAIN, 13));
        playCardSub.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(Box.createVerticalGlue());
        txt.add(lbl);
        txt.add(Box.createVerticalStrut(3));
        txt.add(playCardName);
        txt.add(Box.createVerticalStrut(3));
        txt.add(playCardSub);
        txt.add(Box.createVerticalGlue());
        card.add(txt, BorderLayout.CENTER);

        JButton play = bigButton("Play");
        play.addActionListener(e -> onPlay());
        JPanel east = new JPanel(new GridBagLayout());
        east.setOpaque(false);
        east.add(play);
        card.add(east, BorderLayout.EAST);
        playCard = card;

        updatePlayCard();
        return card;
    }

    private void updatePlayCard() {
        if (playCard != null) playCard.repaint();   // refresh the background photo
        if (playCardName == null) return;
        Config.Profile p = config.selected();
        if (p == null) { playCardName.setText("No profile"); playCardSub.setText(""); return; }
        playCardName.setText(p.name);
        String loader = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        String sub = p.version + " · " + loader + " · " + Math.max(1, p.ramMb / 1024) + " GB";
        int mods = countMods(p);
        if (mods > 0) sub += " · " + mods + (mods == 1 ? " mod" : " mods");
        playCardSub.setText(sub);
    }

    /** Count enabled .jar mods in a profile's mods folder (0 if none / not Fabric). */
    private int countMods(Config.Profile p) {
        try {
            Path mods = ROOT.resolve(p.gameDir).resolve("mods");
            if (!Files.isDirectory(mods)) return 0;
            try (Stream<Path> s = Files.list(mods)) {
                return (int) s.filter(f -> f.getFileName().toString().toLowerCase().endsWith(".jar")).count();
            }
        } catch (Exception e) { return 0; }
    }

    private void onPlay() { playProfile(config.selected()); }

    /** Launch a profile. Each concurrent instance must use a different Microsoft account. */
    private void playProfile(Config.Profile p) {
        if (p == null) return;

        // pressing Play makes that profile the active one
        config.selectedProfile = p.name;
        p.lastPlayed = System.currentTimeMillis();
        config.save();
        refreshProfiles();

        // Microsoft sign-in is required to play.
        if (config.accounts.isEmpty()) {
            info("Add your Microsoft account first — click \"Sign in\" (bottom-left) or Settings → Accounts.");
            showCard("settings");
            return;
        }
        if (profilesRunning.contains(p.name)) { info("\"" + p.name + "\" is already running."); return; }

        // pick an account not already in-game
        Config.Account account;
        java.util.List<Config.Account> free = new ArrayList<>();
        for (Config.Account a : config.accounts) if (!accountsInUse.contains(a.name)) free.add(a);
        if (accountsInUse.isEmpty()) {
            if (config.askAccountOnPlay && config.accounts.size() > 1) {
                // Google-style chooser — pick which account to play as.
                Config.Account chosen = pickAccount("Play \"" + p.name + "\" as…", free);
                if (chosen == null) return;   // cancelled Play (or they went to add one)
                account = chosen;
                config.activeAccount = account.name;   // reflect the choice in the UI
                config.save();
                refreshAccount();
            } else {
                account = config.activeAcct() != null ? config.activeAcct() : free.get(0);
            }
        } else {
            if (free.isEmpty()) {
                info("All your accounts are already in-game.\nAdd another Microsoft account "
                        + "(click your account, bottom-left → Add another account) to run more profiles at once.");
                return;
            }
            // another profile is running → must use a different, free account
            Config.Account chosen = pickAccount("Pick a different account for \"" + p.name + "\"", free);
            if (chosen == null) return;
            account = chosen;
        }
        final Config.Account acct = account;

        accountsInUse.add(acct.name);
        profilesRunning.add(p.name);
        launchingCount++;
        refreshProfiles();      // show RUNNING on that card
        updateLaunchUI();
        log.append("\n");
        Launcher.progressListener = (phase, done, total) -> SwingUtilities.invokeLater(() -> {
            progress.setIndeterminate(false);
            progress.setMaximum(Math.max(1, total));
            progress.setValue(done);
            progress.setStringPainted(true);
            progress.setString(phase + "  " + done + "/" + total);
        });
        Thread playThread = new Thread(() -> {
            // Java for this launch: the profile's own override, else the per-version Java
            // (Settings), else falls through to the global Settings Java / bundled JDK.
            String jv = (p.javaPath != null && !p.javaPath.isBlank()) ? p.javaPath
                    : config.javaByVersion.getOrDefault(p.version, "");
            Launcher.JAVA_OVERRIDE_LOCAL.set(jv);
            try {
                Auth.Session session;
                try {
                    System.out.println("== Signing in as " + acct.name + " ==");
                    session = Auth.refresh(clientId(), acct.refreshToken, m -> System.out.println("  " + m));
                    Config.Account stored = config.findAccount(acct.name);   // update token, keep active unchanged
                    if (stored != null) { stored.uuid = session.uuid; stored.refreshToken = session.refreshToken; }
                    config.save();
                } catch (Exception authEx) {
                    System.out.println("!! sign-in failed: " + authEx.getMessage());
                    SwingUtilities.invokeLater(() ->
                            info("Couldn't sign in as " + acct.name + ". Re-add that account in Settings."));
                    return;
                }
                JsonObject v = Launcher.install(p.version);
                Fabric.Spec fabric = null;
                if ("fabric".equalsIgnoreCase(p.loader)) {
                    System.out.println("== Setting up Fabric ==");
                    fabric = Fabric.install(p.version);
                }
                Path gameDir = ROOT.resolve(p.gameDir);
                final Auth.Session fs = session;
                SwingUtilities.invokeLater(() -> {
                    progress.setIndeterminate(true);
                    progress.setString(fs.name + " playing " + p.name);
                    if (config.minimizeOnPlay && frame != null) frame.setState(Frame.ICONIFIED);
                });
                long startedAt = System.currentTimeMillis();
                Launcher.launch(v, p.version, fs.name, gameDir, p.ramMb, fabric, fs, p.name); // blocks until it closes
                checkCrash(gameDir, startedAt);
            } catch (Exception ex) {
                System.out.println("!! " + ex);
                for (StackTraceElement s : ex.getStackTrace()) System.out.println("    at " + s);
            } finally {
                accountsInUse.remove(acct.name);
                profilesRunning.remove(p.name);
                launchingCount--;
                launchThreads.remove(p.name);
                Launcher.progressListener = null;
                SwingUtilities.invokeLater(() -> { refreshProfiles(); updateLaunchUI(); });
            }
        }, "play-" + p.name);
        launchThreads.put(p.name, playThread);
        playThread.start();
    }

    private void updateLaunchUI() {
        boolean busy = launchingCount > 0;
        progress.setVisible(busy);
        progress.setIndeterminate(busy);
        progress.setStringPainted(busy);
        if (runningLabel != null) {
            int n = profilesRunning.size();
            runningLabel.setText(n == 0 ? "No running instances"
                    : n + (n == 1 ? " running instance" : " running instances"));
        }
    }

    private void stopProfile(Config.Profile p) {
        Thread t = launchThreads.get(p.name);
        if (t != null) t.interrupt();   // cancel a launch still signing in / downloading
        Launcher.stop(p.name);          // kill the game if it already started
    }

    /** After a game closes, if it wrote a fresh crash report, show it. */
    private void checkCrash(Path gameDir, long since) {
        try {
            Path cr = gameDir.resolve("crash-reports");
            if (!Files.isDirectory(cr)) return;
            Path newest = null; long newestT = 0;
            try (Stream<Path> s = Files.list(cr)) {
                for (Path p : (Iterable<Path>) s::iterator) {
                    if (!p.getFileName().toString().endsWith(".txt")) continue;
                    long m = Files.getLastModifiedTime(p).toMillis();
                    if (m >= since && m > newestT) { newestT = m; newest = p; }
                }
            }
            if (newest != null) {
                final Path file = newest;
                final String content = Files.readString(newest);
                SwingUtilities.invokeLater(() -> showCrash(file, content));
            }
        } catch (Exception ignored) { }
    }

    private void showCrash(Path file, String content) {
        JTextArea ta = new JTextArea(content);
        ta.setEditable(false);
        ta.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        ta.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(660, 440));
        Object[] opts = {"Open crash folder", "Close"};
        int r = JOptionPane.showOptionDialog(frame, sp, "Minecraft crashed — " + file.getFileName(),
                JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, opts, "Close");
        if (r == 0) { try { Desktop.getDesktop().open(file.getParent().toFile()); } catch (Exception ignored) { } }
    }

    // ------------------------------------------------- Microsoft sign-in

    /** Sidebar chip: open the Google-style account chooser to switch/add accounts. */
    private void showAccountMenu(Component anchor) {
        Config.Account chosen = pickAccount("Choose an account", config.accounts);
        if (chosen != null) {
            config.activeAccount = chosen.name;
            config.save();
            refreshAccount();
        }
    }

    /**
     * A Google-style account chooser: a list of your accounts (click one to pick it)
     * plus "Add another account". Modal; returns the chosen account, or null if the
     * dialog was cancelled or "add" was picked (in which case the sign-in flow starts).
     */
    private Config.Account pickAccount(String title, java.util.List<Config.Account> options) {
        pickResult = null;
        pickAddRequested = false;

        JDialog d = new JDialog(frame, title, true);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(20, 20, 18, 20));
        d.setContentPane(root);

        JLabel h = new JLabel(title);
        h.setForeground(TEXT);
        h.setFont(font(DISPLAY_FAMILY, Font.BOLD, 19));
        JLabel sub = muted("Pick which Microsoft account to use");
        JPanel head = new JPanel();
        head.setOpaque(false);
        head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
        h.setAlignmentX(Component.LEFT_ALIGNMENT);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        head.add(h); head.add(Box.createVerticalStrut(2)); head.add(sub);
        root.add(head, BorderLayout.NORTH);

        JPanel list = new JPanel();
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        Config.Account active = config.activeAcct();
        for (Config.Account a : options) {
            boolean cur = active != null && a.name.equals(active.name);
            list.add(accountRow(a.name, cur ? "In use" : "Microsoft account", cur,
                    () -> { pickResult = a; d.dispose(); }));
            list.add(Box.createVerticalStrut(6));
        }
        list.add(accountRow("Add another account", "Sign in with a new Microsoft account", false,
                () -> { pickAddRequested = true; d.dispose(); }));

        JScrollPane sc = new JScrollPane(list);
        sc.setBorder(null);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        int rows = options.size() + 1;
        d.setSize(380, Math.min(540, 120 + rows * 62));
        d.setLocationRelativeTo(frame);
        d.setAlwaysOnTop(true);   // never hide behind a fullscreen game (that froze the launcher)
        d.toFront();
        d.setVisible(true);   // blocks until a row is clicked or the dialog is closed

        if (pickAddRequested) { onSignIn(); return null; }
        return pickResult;
    }

    /** One clickable row in the account chooser: avatar tile + name + subline. */
    private JComponent accountRow(String name, String subline, boolean active, Runnable onClick) {
        JPanel card = new JPanel(new BorderLayout(12, 0));
        card.setBackground(active ? SEL : PANEL);
        card.setBorder(new EmptyBorder(10, 12, 10, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        boolean isAdd = subline != null && subline.startsWith("Sign in");
        String initial = name.isBlank() ? "?" : name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(makeLetterTile(isAdd ? "+" : initial, 36,
                isAdd ? new Color(0x3A3F4A) : ACCENT)));
        tile.setPreferredSize(new Dimension(40, 40));
        card.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel nm = new JLabel(name);
        nm.setForeground(TEXT);
        nm.setFont(font(DISPLAY_FAMILY, Font.BOLD, 15));
        nm.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel sb = muted(subline);
        sb.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        sb.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(nm); txt.add(Box.createVerticalStrut(2)); txt.add(sb);
        card.add(txt, BorderLayout.CENTER);

        card.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { onClick.run(); }
            public void mouseEntered(java.awt.event.MouseEvent e) { card.setBackground(SELHOVER); }
            public void mouseExited(java.awt.event.MouseEvent e) { card.setBackground(active ? SEL : PANEL); }
        });

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(card, BorderLayout.CENTER);
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrap;
    }

    private void refreshAccount() {
        Config.Account a = config.activeAcct();
        boolean signed = a != null;
        if (accountStatus != null)
            accountStatus.setText(signed ? "   Active: " + a.name
                                         : "   Not signed in");
        if (signInOutButton != null)
            signInOutButton.setText("Add account");
        updatingAccounts = true;
        if (accountBox != null) {
            accountBox.removeAllItems();
            for (Config.Account acc : config.accounts) accountBox.addItem(acc.name);
            if (signed) accountBox.setSelectedItem(a.name);
            accountBox.setEnabled(!config.accounts.isEmpty());
        }
        updatingAccounts = false;
        if (playAccountLabel != null)
            playAccountLabel.setText(signed ? a.name + " · online" : "Sign in");
        // hero (Dawn-style account panel) — show the account's Minecraft head
        if (heroName != null) heroName.setText(signed ? a.name : "Not signed in");
        if (accountPillName != null) accountPillName.setText(signed ? a.name : "Not signed in");
        loadAccountHeads();
        updatingAccounts = true;
        if (heroAccountBox != null) {
            heroAccountBox.removeAllItems();
            for (Config.Account acc : config.accounts) heroAccountBox.addItem(acc.name);
            heroAccountBox.addItem("+ Sign in");
            if (signed) heroAccountBox.setSelectedItem(a.name);
        }
        updatingAccounts = false;
        updateWelcome();
    }

    /** Dawn-style account picker: avatar head + name + chevron; click opens the account menu. */
    private JComponent buildAccountPill() {
        JPanel pill = new JPanel(new BorderLayout(8, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(0, 0, 0, 95));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
                g2.dispose();
            }
        };
        pill.setOpaque(false);
        pill.setBorder(new EmptyBorder(5, 8, 5, 12));
        pill.setPreferredSize(new Dimension(210, 38));
        pill.setMaximumSize(new Dimension(240, 40));
        pill.setAlignmentX(Component.LEFT_ALIGNMENT);
        pill.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        accountPillAvatar = new JLabel(heroAvatarIcon(24));
        pill.add(accountPillAvatar, BorderLayout.WEST);

        accountPillName = new JLabel("Not signed in");
        accountPillName.setForeground(Color.WHITE);
        accountPillName.setFont(font(UI_FAMILY, Font.BOLD, 14));
        pill.add(accountPillName, BorderLayout.CENTER);

        JLabel chev = new JLabel(new GlyphIcon("chevron", 13));
        chev.setForeground(new Color(255, 255, 255, 175));
        pill.add(chev, BorderLayout.EAST);

        pill.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mousePressed(java.awt.event.MouseEvent e) { showAccountMenu(pill); }
        });
        return pill;
    }

    private void showAccountMenu(JComponent anchor) {
        JPopupMenu menu = new JPopupMenu();
        for (Config.Account acc : config.accounts) {
            JMenuItem it = new JMenuItem(acc.name);
            if (acc.name.equals(config.activeAccount)) it.setFont(it.getFont().deriveFont(Font.BOLD));
            it.addActionListener(ev -> { config.activeAccount = acc.name; config.save(); refreshAccount(); });
            menu.add(it);
        }
        if (!config.accounts.isEmpty()) menu.addSeparator();
        JMenuItem add = new JMenuItem("Add account…");
        add.addActionListener(ev -> onSignIn());
        menu.add(add);
        if (!config.accounts.isEmpty()) {
            JMenuItem rm = new JMenuItem("Remove \"" + config.activeAccount + "\"");
            rm.addActionListener(ev -> onSignOut());
            menu.add(rm);
        }
        menu.show(anchor, 0, anchor.getHeight() + 2);
    }

    private final java.util.Map<String, java.awt.image.BufferedImage> headImgCache = new java.util.concurrent.ConcurrentHashMap<>();
    /** Cache of downloaded+decoded catalog mod icons, keyed by url@size, so re-renders don't refetch. */
    private final java.util.Map<String, ImageIcon> modIconCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** Scale the 8×8 head crisply (nearest-neighbor) so it stays pixel-sharp like Minecraft. */
    private ImageIcon scaledHead(java.awt.image.BufferedImage b, int size) {
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(b, 0, 0, size, size, null);
        g.dispose();
        return new ImageIcon(out);
    }

    /** Crop a player's face (+ hat overlay) from their skin PNG into an 8×8 head image. */
    private java.awt.image.BufferedImage renderHead(java.awt.image.BufferedImage skin) {
        java.awt.image.BufferedImage head = new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = head.createGraphics();
        g.drawImage(skin, 0, 0, 8, 8, 8, 8, 16, 16, null);     // face layer
        g.drawImage(skin, 0, 0, 8, 8, 40, 8, 48, 16, null);    // hat overlay
        g.dispose();
        return head;
    }

    /**
     * Put the active account's Minecraft head (skin face, by UUID) on all three main-menu avatars:
     * the big hero avatar, the account-switcher pill, and the sidebar chip. One network fetch updates
     * all three. Shows the custom-skin/initial fallback first; a Settings → Skin image still wins.
     */
    private void loadAccountHeads() {
        JLabel[] labels = { heroAvatar, accountPillAvatar, avatar };
        int[] sizes = { 72, 26, 36 };
        for (int i = 0; i < labels.length; i++)
            if (labels[i] != null) labels[i].setIcon(heroAvatarIcon(sizes[i]));
        if (config.skinPath != null && !config.skinPath.isBlank()) return;   // user's custom skin wins
        Config.Account a = config.activeAcct();
        if (a == null || a.uuid == null || a.uuid.isBlank()) return;
        String uuid = a.uuid.replace("-", "");
        Runnable apply = () -> {
            java.awt.image.BufferedImage b = headImgCache.get(uuid);
            if (b == null) return;
            for (int i = 0; i < labels.length; i++)
                if (labels[i] != null) labels[i].setIcon(scaledHead(b, sizes[i]));
        };
        if (headImgCache.containsKey(uuid)) { apply.run(); return; }
        new Thread(() -> {
            try {
                // Official Mojang route: profile -> base64 textures -> skin PNG -> crop head.
                String profileJson = Launcher.getString(
                        "https://sessionserver.mojang.com/session/minecraft/profile/" + uuid);
                com.google.gson.JsonObject prof = new com.google.gson.Gson().fromJson(profileJson, com.google.gson.JsonObject.class);
                String b64 = prof.getAsJsonArray("properties").get(0).getAsJsonObject().get("value").getAsString();
                String texJson = new String(java.util.Base64.getDecoder().decode(b64), java.nio.charset.StandardCharsets.UTF_8);
                com.google.gson.JsonObject tex = new com.google.gson.Gson().fromJson(texJson, com.google.gson.JsonObject.class);
                String skinUrl = tex.getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URI(skinUrl).toURL().openConnection();
                con.setRequestProperty("User-Agent", "RealityClient/" + VERSION);
                con.setConnectTimeout(8000); con.setReadTimeout(8000);
                con.setInstanceFollowRedirects(true);
                java.awt.image.BufferedImage skin;
                try (java.io.InputStream in = con.getInputStream()) { skin = ImageIO.read(in); }
                if (skin != null) { headImgCache.put(uuid, renderHead(skin)); SwingUtilities.invokeLater(apply); }
            } catch (Exception ignored) { }   // offline / no skin → keep the fallback tile
        }, "account-head").start();
    }

    /** The hero avatar: your skin face if set, else a red tile with your initial. */
    private ImageIcon heroAvatarIcon(int size) {
        ImageIcon skin = makeAvatar(config.skinPath, size);
        if (skin != null) return skin;
        Config.Account a = config.activeAcct();
        String ini = (a != null && !a.name.isBlank()) ? a.name.substring(0, 1).toUpperCase() : "?";
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setPaint(new GradientPaint(0, 0, ACCENT.brighter(), 0, size, ACCENT.darker()));
        g2.fillRoundRect(0, 0, size, size, 16, 16);
        g2.setColor(Color.WHITE);
        g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, (int) (size * 0.5)));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(ini, (size - fm.stringWidth(ini)) / 2, (size + fm.getAscent() - fm.getDescent()) / 2);
        g2.dispose();
        return new ImageIcon(img);
    }

    private void onSignOut() {   // removes the active account
        Config.Account a = config.activeAcct();
        if (a == null) return;
        if (!confirm("Remove account \"" + a.name + "\"?")) return;
        config.accounts.remove(a);
        config.activeAccount = config.accounts.isEmpty() ? "" : config.accounts.get(0).name;
        config.save();
        refreshAccount();
    }

    private void onSignIn() {     // adds a new account (uses the built-in app ID; no setup needed)
        if (clientIdField != null) {
            String typed = clientIdField.getText().trim();
            if (!typed.isEmpty()) { config.azureClientId = typed; config.save(); }
        }
        final String cid = clientId();
        if (signInOutButton != null) signInOutButton.setEnabled(false);
        new Thread(() -> {
            try {
                Auth.Session s;
                try {
                    // Browser account picker (prompt=select_account) — lets you choose/add ANY
                    // Microsoft account each time, so multiple accounts work. This is the default.
                    s = Auth.signInInteractive(cid, m -> System.out.println("  " + m));
                } catch (Exception interactiveFailed) {
                    // Fall back to device-code only if the browser/loopback couldn't be used.
                    System.out.println("  (browser sign-in unavailable, using device code: " + interactiveFailed.getMessage() + ")");
                    Auth.DeviceCode dc = Auth.startDeviceCode(cid);
                    SwingUtilities.invokeLater(() -> showCodeDialog(dc));
                    s = Auth.pollForToken(cid, dc, m -> System.out.println("  " + m));
                }
                final Auth.Session signedIn = s;
                config.putAccount(new Config.Account(signedIn.name, signedIn.uuid, signedIn.refreshToken));
                config.save();
                SwingUtilities.invokeLater(() -> { closeCodeDialog(); refreshAccount(); info("Signed in as " + signedIn.name + "!"); });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> { closeCodeDialog(); info("Sign-in failed: " + ex.getMessage()); });
            } finally {
                SwingUtilities.invokeLater(() -> signInOutButton.setEnabled(true));
            }
        }, "ms-signin").start();
    }

    private void showCodeDialog(Auth.DeviceCode dc) {
        try { Desktop.getDesktop().browse(java.net.URI.create(dc.verificationUri)); } catch (Exception ignored) { }
        codeDialog = new JDialog(frame, "Sign in with Microsoft", false);
        JPanel p = new JPanel();
        p.setBackground(BG);
        p.setBorder(new EmptyBorder(16, 16, 16, 16));
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));

        JLabel l1 = new JLabel("<html>1. Your browser opened <b>" + dc.verificationUri
                + "</b><br>&nbsp;&nbsp;&nbsp;(if not, click \"Open page\")<br><br>2. Enter this code:</html>");
        l1.setForeground(TEXT); l1.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel l3 = new JLabel("<html>3. <b>Pick which email to use:</b> if the page jumps straight into the<br>"
                + "&nbsp;&nbsp;&nbsp;wrong account, click <b>\"Use another account\"</b> (or \"Sign in with a<br>"
                + "&nbsp;&nbsp;&nbsp;different account\") and choose the email you want.</html>");
        l3.setForeground(TEXT); l3.setAlignmentX(Component.LEFT_ALIGNMENT);

        JTextField code = new JTextField(dc.userCode);
        code.setEditable(false);
        code.setFont(font(Font.MONOSPACED, Font.BOLD, 24));
        code.setMaximumSize(new Dimension(240, 44));
        code.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        btns.setBackground(BG); btns.setAlignmentX(Component.LEFT_ALIGNMENT);
        JButton copy = smallButton("Copy code");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(dc.userCode), null));
        JButton open = smallButton("Open page");
        open.addActionListener(e -> {
            try { Desktop.getDesktop().browse(java.net.URI.create(dc.verificationUri)); } catch (Exception ignored) { }
        });
        btns.add(copy); btns.add(open);

        JLabel tip = muted("<html>Tip: already signed into Microsoft in your browser? Open the page in a<br>"
                + "private / incognito window to pick the email freely.</html>");
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel status = muted("Waiting for you to finish in the browser…");
        status.setAlignmentX(Component.LEFT_ALIGNMENT);

        p.add(l1); p.add(Box.createVerticalStrut(10)); p.add(code);
        p.add(Box.createVerticalStrut(10)); p.add(btns);
        p.add(Box.createVerticalStrut(14)); p.add(l3);
        p.add(Box.createVerticalStrut(10)); p.add(tip);
        p.add(Box.createVerticalStrut(12)); p.add(status);

        codeDialog.setContentPane(p);
        codeDialog.pack();
        codeDialog.setLocationRelativeTo(frame);
        codeDialog.setVisible(true);
    }

    private void closeCodeDialog() {
        if (codeDialog != null) { codeDialog.dispose(); codeDialog = null; }
    }

    // =========================================================== PROFILES tab

    private JComponent buildProfilesTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));

        // heading row with a green "New profile" on the right
        JPanel headRow = new JPanel(new BorderLayout());
        headRow.setOpaque(false);
        headRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        headRow.add(heading("Profiles", "Pick a profile and hit Play."), BorderLayout.WEST);
        RoundButton newProf = new RoundButton("+ New profile", GREEN);
        newProf.setForeground(Color.WHITE);
        newProf.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        newProf.setPreferredSize(new Dimension(150, 38));
        newProf.addActionListener(e -> newProfileWizard());
        JPanel newWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        newWrap.setOpaque(false);
        newWrap.add(newProf);
        headRow.add(newWrap, BorderLayout.EAST);
        top.add(headRow);
        top.add(Box.createVerticalStrut(8));

        // search box
        profileSearch = new JTextField();
        profileSearch.putClientProperty("JTextField.placeholderText", "Search profiles…");
        profileSearch.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        profileSearch.setAlignmentX(Component.LEFT_ALIGNMENT);
        profileSearch.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refreshProfiles(); }
        });
        top.add(profileSearch);
        top.add(Box.createVerticalStrut(8));
        top.add(buildProfileCatBar());
        root.add(top, BorderLayout.NORTH);

        profileCardHost = new JPanel(new WrapLayout(FlowLayout.LEFT, 12, 12));
        profileCardHost.setOpaque(false);
        JScrollPane sc = new JScrollPane(profileCardHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        root.add(sc, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton edit = smallButton("Edit");
        JButton dup = smallButton("Duplicate");
        JButton del = smallButton("Delete");
        JButton use = smallButton("Set active");
        JButton folder = smallButton("Open folder");
        folder.addActionListener(e -> openFolderPath(ROOT.resolve(Path.of("run", "profiles"))));
        buttons.add(edit); buttons.add(dup); buttons.add(del); buttons.add(use); buttons.add(folder);
        root.add(buttons, BorderLayout.SOUTH);

        dup.addActionListener(e -> {
            if (selProfile >= 0 && selProfile < config.profiles.size())
                duplicateProfile(config.profiles.get(selProfile));
        });
        edit.addActionListener(e -> {
            if (selProfile >= 0 && selProfile < config.profiles.size()
                    && editProfileDialog(config.profiles.get(selProfile))) refreshProfiles();
        });
        del.addActionListener(e -> {
            if (selProfile < 0 || selProfile >= config.profiles.size()) return;
            if (config.profiles.size() == 1) { info("You need at least one profile."); return; }
            Config.Profile p = config.profiles.get(selProfile);
            if (confirm("Delete profile \"" + p.name + "\"? (its worlds/mods folder stays on disk)")) {
                config.profiles.remove(selProfile);
                if (config.selectedProfile.equals(p.name)) config.selectedProfile = config.profiles.get(0).name;
                selProfile = 0;
                config.save();
                refreshProfiles();
            }
        });
        use.addActionListener(e -> setActiveProfile(selProfile));
        return root;
    }

    private void setActiveProfile(int i) {
        if (i < 0 || i >= config.profiles.size()) return;
        config.selectedProfile = config.profiles.get(i).name;
        config.save();
        refreshProfiles();
    }

    /** Clones a profile (its mods/config/resourcepacks/options, not worlds) into a new one. */
    private void duplicateProfile(Config.Profile src) {
        if (src == null) return;
        String base = src.name + " Copy";
        String nn = base;
        for (int i = 2; config.find(nn) != null; i++) nn = base + " " + i;
        final String newName = nn;
        Config.Profile dup = new Config.Profile(newName, src.version, src.loader, src.ramMb);
        dup.gameDir = "profiles/" + newName;
        config.profiles.add(dup);
        config.selectedProfile = newName;
        config.save();
        refreshProfiles();
        System.out.println("== Duplicating \"" + src.name + "\" -> \"" + newName + "\" (mods, settings, server list; worlds skipped) ==");
        new Thread(() -> {
            Path from = ROOT.resolve(src.gameDir);
            Path to = ROOT.resolve(dup.gameDir);
            // Copy everything that makes a profile feel the same — server list (servers.dat),
            // options/keybinds, mods, config and packs — but skip the big worlds folder and
            // regenerable caches/logs so duplicating stays fast.
            java.util.Set<String> skip = java.util.Set.of("saves", "logs", "logs.old", "crash-reports", ".fabric", "downloads");
            try {
                Files.createDirectories(to);
                if (Files.isDirectory(from)) {
                    try (Stream<Path> top = Files.list(from)) {
                        for (Path p : (Iterable<Path>) top::iterator) {
                            String n = p.getFileName().toString();
                            if (skip.contains(n)) continue;
                            if (Files.isDirectory(p)) copyTree(p, to.resolve(n));
                            else Files.copy(p, to.resolve(n), StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            } catch (Exception ex) {
                System.out.println("  (copy issue: " + ex.getMessage() + ")");
            }
            System.out.println("== Duplicate ready: " + newName + " ==");
            SwingUtilities.invokeLater(this::refreshProfiles);
        }, "dup").start();
    }

    private void copyTree(Path from, Path to) {
        if (!Files.isDirectory(from)) return;
        try (Stream<Path> w = Files.walk(from)) {
            w.forEach(p -> {
                try {
                    Path dst = to.resolve(from.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(dst);
                    else { Files.createDirectories(dst.getParent()); Files.copy(p, dst, StandardCopyOption.REPLACE_EXISTING); }
                } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    /** Loads (and caches) a profile's custom banner image, or null if none / unreadable.
     *  Misses are remembered too, so a broken path isn't re-read from disk every repaint. */
    private java.awt.image.BufferedImage bannerFor(String path) {
        if (path == null || path.isBlank() || bannerMisses.contains(path)) return null;
        java.awt.image.BufferedImage img = bannerCache.get(path);
        if (img != null) return img;
        try {
            File f = new File(path);
            img = f.exists() ? javax.imageio.ImageIO.read(f) : null;
        } catch (Exception e) { img = null; }
        if (img != null) bannerCache.put(path, img); else bannerMisses.add(path);
        return img;
    }

    /** A Dawn-style profile row: tile, name, "Fabric 26.3 · 4 GB", Launch/Stop + gear; green glow when running. */
    private JComponent profileCard(Config.Profile p, int index, boolean onHome) {
        boolean active = p.name.equals(config.selectedProfile);
        boolean sel = index == selProfile;
        boolean running = profilesRunning.contains(p.name);
        final boolean[] hov = {false};

        JPanel cardP = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(sel ? SEL : (hov[0] ? SELHOVER : PANEL));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                // custom banner image (cover-fit, clipped to the rounded card) + dark overlay for text
                java.awt.image.BufferedImage banner = bannerFor(p.bannerPath);
                if (banner != null) {
                    java.awt.Shape oldClip = g2.getClip();
                    g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 14, 14));
                    double sc = Math.max(getWidth() / (double) banner.getWidth(),
                            getHeight() / (double) banner.getHeight());
                    int bw = (int) (banner.getWidth() * sc), bh = (int) (banner.getHeight() * sc);
                    g2.drawImage(banner, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setPaint(new GradientPaint(0, 0, new Color(0, 0, 0, 205),
                            getWidth(), 0, new Color(0, 0, 0, 90)));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.setClip(oldClip);
                }
                if (running) {                     // green glow like Dawn
                    g2.setStroke(new BasicStroke(2f));
                    g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                } else if (active) {
                    g2.setColor(ACCENT);
                    g2.fillRoundRect(0, 6, 5, getHeight() - 12, 4, 4);
                    if (sel) { g2.setStroke(new BasicStroke(1.5f)); g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14); }
                } else if (sel) {
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setBorder(new EmptyBorder(12, 16, 12, 16));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 76));
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        cardP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // colour tile with the profile's initial
        final String initial = p.name.isBlank() ? "?" : p.name.substring(0, 1).toUpperCase();
        JComponent tile = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setPaint(new GradientPaint(0, 0, ACCENT.brighter(), 0, getHeight(), ACCENT.darker()));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g2.setColor(Color.WHITE);
                g2.setFont(getFont().deriveFont(Font.BOLD, 22f));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(initial, (getWidth() - fm.stringWidth(initial)) / 2,
                        (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                g2.dispose();
            }
        };
        tile.setPreferredSize(new Dimension(50, 50));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(p.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        String loaderWord = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        JLabel meta = new JLabel("<html><font color='#EF4444'>" + loaderWord + "</font> "
                + p.version + "  ·  " + (p.ramMb / 1024) + " GB"
                + (running ? "  ·  <font color='#4CAF50'>running</font>" : "") + "</html>");
        meta.setForeground(MUTED);
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name);
        txt.add(Box.createVerticalStrut(4));
        txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        // right side: Launch or Stop, plus a gear (edit)
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        east.setOpaque(false);
        if (running) {
            RoundButton stop = new RoundButton("Stop", STOP_RED);
            stop.setForeground(Color.WHITE);
            stop.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            stop.setPreferredSize(new Dimension(90, 38));
            stop.addActionListener(e -> stopProfile(p));
            east.add(stop);
        } else {
            RoundButton play = new RoundButton("Launch", ACCENT);
            play.setForeground(Color.WHITE);
            play.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            play.setPreferredSize(new Dimension(100, 38));
            play.addActionListener(e -> playProfile(p));
            east.add(play);
        }
        RoundButton gear = new RoundButton("", FIELD);
        gear.setForeground(TEXT);
        gear.setIcon(new GlyphIcon("settings", 16));
        gear.setPreferredSize(new Dimension(46, 38));
        gear.setToolTipText("Profile settings");
        gear.addActionListener(e -> { if (editProfileDialog(p)) refreshProfiles(); });
        east.add(gear);
        cardP.add(east, BorderLayout.EAST);

        cardP.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { hov[0] = true; cardP.repaint(); }
            public void mouseExited(java.awt.event.MouseEvent e) { hov[0] = false; cardP.repaint(); }
            public void mouseClicked(java.awt.event.MouseEvent e) {
                // Single click opens/activates (more responsive — no double-click needed).
                selProfile = index;
                setActiveProfile(index);
                showCard("mods");   // open the clicked profile's content (mods + packs + worlds)
            }
        });
        return cardP;
    }

    /** Dawn-style grid card: big banner on top, name, badge, a wide green "Play now" + gear, last-played. */
    private JComponent profileGridCard(Config.Profile p, int index) {
        boolean running = profilesRunning.contains(p.name);
        boolean active = p.name.equals(config.selectedProfile);
        final boolean[] hov = {false};
        final int R = 14, CARD_W = 246, BANNER_H = 112;

        JPanel card = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(hov[0] ? SELHOVER : PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), R, R);
                if (running) { g2.setStroke(new BasicStroke(2f)); g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, R, R); }
                else if (active) { g2.setStroke(new BasicStroke(1.6f)); g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, R, R); }
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setPreferredSize(new Dimension(CARD_W, 210));
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // banner (rounded top corners, square bottom)
        JComponent banner = new JComponent() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight() + R, R, R));
                java.awt.image.BufferedImage img = bannerFor(p.bannerPath);
                if (img != null) {
                    double scl = Math.max(getWidth() / (double) img.getWidth(), getHeight() / (double) img.getHeight());
                    int bw = (int) (img.getWidth() * scl), bh = (int) (img.getHeight() * scl);
                    g2.drawImage(img, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setColor(new Color(0, 0, 0, 70));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                } else {
                    g2.setPaint(new GradientPaint(0, 0, ACCENT.brighter(), getWidth(), getHeight(), ACCENT.darker()));
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    String ini = p.name.isBlank() ? "?" : p.name.substring(0, 1).toUpperCase();
                    g2.setColor(new Color(255, 255, 255, 230));
                    g2.setFont(font(DISPLAY_FAMILY, Font.BOLD, 44));
                    FontMetrics fm = g2.getFontMetrics();
                    g2.drawString(ini, (getWidth() - fm.stringWidth(ini)) / 2, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
                }
                if (running) {
                    g2.setColor(GREEN); g2.fillRoundRect(getWidth() - 70, 8, 62, 20, 10, 10);
                    g2.setColor(Color.WHITE); g2.setFont(font(UI_FAMILY, Font.BOLD, 11));
                    g2.drawString("RUNNING", getWidth() - 64, 22);
                }
                g2.dispose();
            }
        };
        banner.setPreferredSize(new Dimension(CARD_W, BANNER_H));
        card.add(banner, BorderLayout.NORTH);

        // body
        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBorder(new EmptyBorder(8, 12, 10, 12));

        JLabel name = new JLabel(p.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        String loaderWord = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        JLabel badge = new JLabel("<html><font color='#EF4444'>" + loaderWord + "</font>  "
                + p.version + "</html>");
        badge.setForeground(MUTED);
        badge.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        badge.setAlignmentX(Component.LEFT_ALIGNMENT);

        body.add(name);
        body.add(Box.createVerticalStrut(3));
        body.add(badge);
        body.add(Box.createVerticalStrut(8));

        // Play now (wide) + gear
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        actions.setAlignmentX(Component.LEFT_ALIGNMENT);
        actions.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        if (running) {
            RoundButton stop = new RoundButton("Stop", STOP_RED);
            stop.setForeground(Color.WHITE); stop.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            stop.addActionListener(e -> stopProfile(p));
            actions.add(stop, BorderLayout.CENTER);
        } else {
            RoundButton play = new RoundButton("Play now", GREEN);
            play.setForeground(Color.WHITE); play.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
            play.setIcon(new GlyphIcon("play", 13));
            play.setIconTextGap(6);
            play.addActionListener(e -> playProfile(p));
            actions.add(play, BorderLayout.CENTER);
        }
        RoundButton gear = new RoundButton("", FIELD);
        gear.setForeground(TEXT);
        gear.setIcon(new GlyphIcon("settings", 16));
        gear.setPreferredSize(new Dimension(42, 38));
        gear.setToolTipText("Profile settings");
        gear.addActionListener(e -> { if (editProfileDialog(p)) refreshProfiles(); });
        actions.add(gear, BorderLayout.EAST);
        body.add(actions);
        body.add(Box.createVerticalStrut(6));

        JLabel when = new JLabel(lastPlayedText(p.lastPlayed));
        when.setForeground(MUTED);
        when.setFont(font(UI_FAMILY, Font.PLAIN, 11));
        when.setAlignmentX(Component.LEFT_ALIGNMENT);
        body.add(when);

        card.add(body, BorderLayout.CENTER);

        java.awt.event.MouseAdapter ma = new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { hov[0] = true; card.repaint(); }
            public void mouseExited(java.awt.event.MouseEvent e) {
                if (!card.getBounds().contains(e.getPoint())) { hov[0] = false; card.repaint(); }
            }
            public void mouseClicked(java.awt.event.MouseEvent e) {
                selProfile = index; setActiveProfile(index); showCard("mods");
            }
        };
        card.addMouseListener(ma);
        banner.addMouseListener(ma);
        name.addMouseListener(ma);
        badge.addMouseListener(ma);
        return card;
    }

    /** "2h ago" / "just now" / "never" from an epoch-millis timestamp. */
    private String lastPlayedText(long t) {
        if (t <= 0) return "Never played";
        long d = System.currentTimeMillis() - t;
        long min = d / 60000, hr = min / 60, day = hr / 24;
        if (min < 1) return "Just now";
        if (min < 60) return min + "m ago";
        if (hr < 24) return hr + "h ago";
        if (day < 30) return day + "d ago";
        return (day / 30) + "mo ago";
    }

    /** A vertical list panel that fills the scroll viewport's width (so BorderLayout.EAST stays visible). */
    static class VList extends JPanel implements Scrollable {
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle v, int orient, int dir) { return 16; }
        public int getScrollableBlockIncrement(Rectangle v, int orient, int dir) { return Math.max(16, v.height - 24); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }

    /** FlowLayout that wraps to multiple rows and reports the correct wrapped height in a scroll pane. */
    static class WrapLayout extends FlowLayout {
        WrapLayout(int align, int hgap, int vgap) { super(align, hgap, vgap); }
        @Override public Dimension preferredLayoutSize(Container target) { return layoutSize(target, true); }
        @Override public Dimension minimumLayoutSize(Container target) {
            Dimension d = layoutSize(target, false); d.width -= (getHgap() + 1); return d;
        }
        private Dimension layoutSize(Container target, boolean preferred) {
            synchronized (target.getTreeLock()) {
                Container c = target;
                while (c.getSize().width == 0 && c.getParent() != null) c = c.getParent();
                int targetWidth = c.getSize().width;
                if (targetWidth == 0) targetWidth = Integer.MAX_VALUE;
                int hgap = getHgap(), vgap = getVgap();
                Insets insets = target.getInsets();
                int maxWidth = targetWidth - (insets.left + insets.right + hgap * 2);
                Dimension dim = new Dimension(0, 0);
                int rowWidth = 0, rowHeight = 0;
                for (int i = 0; i < target.getComponentCount(); i++) {
                    Component m = target.getComponent(i);
                    if (!m.isVisible()) continue;
                    Dimension d = preferred ? m.getPreferredSize() : m.getMinimumSize();
                    if (rowWidth + d.width > maxWidth) { addRow(dim, rowWidth, rowHeight); rowWidth = 0; rowHeight = 0; }
                    if (rowWidth != 0) rowWidth += hgap;
                    rowWidth += d.width;
                    rowHeight = Math.max(rowHeight, d.height);
                }
                addRow(dim, rowWidth, rowHeight);
                dim.width += insets.left + insets.right + hgap * 2;
                dim.height += insets.top + insets.bottom + vgap * 2;
                Container sp = SwingUtilities.getAncestorOfClass(JScrollPane.class, target);
                if (sp != null && target.isValid()) dim.width -= (hgap + 1);
                return dim;
            }
        }
        private void addRow(Dimension dim, int rowWidth, int rowHeight) {
            dim.width = Math.max(dim.width, rowWidth);
            if (dim.height > 0) dim.height += getVgap();
            dim.height += rowHeight;
        }
    }

    private static final Path REALITY_CONTENT = Path.of("reality-content");

    /**
     * The built-in "Reality Mods" — Gavin's own client mods bundled with the client,
     * keyed by fabric mod id → display name. Jars live in reality-content/mods/reality/
     * and are auto-installed into every provisioned profile. (Loaf/Catt deliberately
     * excluded — not shipped as built-ins.)
     */
    private static final java.util.Map<String, String> REALITY_MODS = new java.util.LinkedHashMap<>() {{
        put("realitycore", "Reality Core (in-game menu — Right Shift)");
        put("coordsonly",  "Coords Only");
        put("pvpmod",      "PvP HUD (armor, durability + potions)");
        put("clearvision", "Clear Vision");
        put("multibind",   "MultiBind");
        put("realitytag",  "Reality Tag");
        put("stackdrop",   "Custom Stack Drop Key");
        put("kits",        "Kits (/kit commands — singleplayer & servers)");
    }};
    private static final Path REALITY_MODS_DIR = REALITY_CONTENT.resolve("mods").resolve("reality");

    /** Copy every bundled Reality Mod jar into a profile's mods folder (skips ones already present by id). */
    private int installRealityMods(Path modsDir) {
        int n = 0;
        if (!Files.isDirectory(REALITY_MODS_DIR)) return 0;
        try {
            Files.createDirectories(modsDir);
            // ids already installed (enabled or disabled) so we don't double-add
            java.util.Set<String> present = new java.util.HashSet<>();
            try (Stream<Path> s = Files.list(modsDir)) {
                s.filter(Files::isRegularFile).forEach(f -> {
                    String id = Mods.modId(f);
                    if (!id.isBlank()) present.add(id);
                });
            } catch (Exception ignored) { }
            try (Stream<Path> s = Files.list(REALITY_MODS_DIR)) {
                for (Path jar : (Iterable<Path>) s.filter(f -> f.getFileName().toString().endsWith(".jar"))::iterator) {
                    String id = Mods.modId(jar);
                    if (!id.isBlank() && present.contains(id)) continue;   // already there
                    Files.copy(jar, modsDir.resolve(jar.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
                    System.out.println("  + Reality Mod: " + jar.getFileName());
                    n++;
                }
            }
        } catch (Exception ex) {
            System.out.println("  (couldn't add Reality Mods: " + ex.getMessage() + ")");
        }
        return n;
    }

    private static boolean isRealityMod(String id) {
        return id != null && REALITY_MODS.containsKey(id.toLowerCase());
    }

    /** Install the built-in Reality Mods into the active profile (Content tab button). */
    private void addRealityModsToCurrent() {
        Config.Profile p = config.selected();
        if (!"fabric".equalsIgnoreCase(p.loader)) {
            info("Reality Mods need a Fabric profile — switch " + p.name + "'s loader to Fabric first.");
            return;
        }
        Path modsDir = modsDir();
        new Thread(() -> {
            int n = installRealityMods(modsDir);
            try { Mods.ensureDependencies(modsDir, p.version); } catch (Exception ignored) { }
            SwingUtilities.invokeLater(() -> {
                refreshMods();
                info(n == 0 ? "Reality Mods are already installed in " + p.name + "."
                            : "Added " + n + " Reality Mod" + (n == 1 ? "" : "s") + " to " + p.name + ".");
            });
        }, "reality-mods").start();
    }

    /** One-click: add the performance mods (Sodium, Lithium, …) to the active profile. */
    private void optimizeCurrentProfile() {
        Config.Profile p = config.selected();
        if (!"fabric".equalsIgnoreCase(p.loader)) {
            info("Performance mods need a Fabric profile — switch " + p.name + "'s loader to Fabric first.");
            return;
        }
        Path modsDir = modsDir();
        log.append("\n== Optimizing " + p.name + " (adding performance mods) ==\n");
        new Thread(() -> {
            int n;
            try { n = Mods.installOptimizationPack(modsDir, p.version); }
            catch (Exception ex) { n = -1; System.out.println("  !! " + ex.getMessage()); }
            final int added = n;
            SwingUtilities.invokeLater(() -> {
                refreshMods();
                if (added < 0) info("Couldn't add performance mods — check your connection and try again.");
                else info(added == 0 ? p.name + " already has the performance mods."
                        : "Added " + added + " performance mod" + (added == 1 ? "" : "s") + " to " + p.name
                          + " (Sodium, Lithium, etc.) — should be a solid FPS boost.");
            });
        }, "optimize-profile").start();
    }

    /** Step-by-step New Profile wizard (asks a series of questions). */
    private void newProfileWizard() {
        // 1) name
        String name = JOptionPane.showInputDialog(frame, "Name your profile:", "New Profile — Step 1",
                JOptionPane.PLAIN_MESSAGE);
        if (name == null) return;
        name = name.trim();
        if (name.isEmpty()) { info("Please enter a name."); return; }
        for (Config.Profile p : config.profiles)
            if (p.name.equalsIgnoreCase(name)) { info("A profile called \"" + name + "\" already exists."); return; }

        // 2) vanilla or modded
        int t = JOptionPane.showOptionDialog(frame, "What kind of profile do you want?",
                "New Profile — Step 2", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new String[]{"Modded", "Vanilla"}, "Modded");
        if (t == JOptionPane.CLOSED_OPTION) return;
        boolean modded = (t == 0);

        // 3) loader (modded only)
        String loader = "vanilla";
        if (modded) {
            Object pick = JOptionPane.showInputDialog(frame, "Choose a mod loader:",
                    "New Profile — Loader", JOptionPane.QUESTION_MESSAGE, null,
                    new String[]{"Fabric", "Quilt (soon)", "Forge (soon)", "NeoForge (soon)"}, "Fabric");
            if (pick == null) return;
            if (pick.toString().startsWith("Fabric")) {
                loader = "fabric";
            } else {
                String nm = pick.toString().replace(" (soon)", "");
                if (!confirm(nm + " isn't supported for launching yet — only Fabric works right now.\n"
                        + "Create this profile as Fabric instead?")) return;
                loader = "fabric";
            }
        }

        // 4) version + RAM
        JComboBox<String> versionBox = new JComboBox<>();
        versionBox.setEditable(true);
        String verDefault = fillVersionBox(versionBox);
        versionBox.setSelectedItem(onlineCache.isEmpty() ? "26.2" : verDefault);
        JSlider ram = new JSlider(1, 16, Math.max(1, config.defaultRamMb / 1024));
        ram.setMajorTickSpacing(1); ram.setPaintTicks(true); ram.setSnapToTicks(true);
        JLabel ramLabel = new JLabel(ram.getValue() + " GB");
        ram.addChangeListener(e -> ramLabel.setText(ram.getValue() + " GB"));
        JPanel vform = new JPanel(new GridLayout(0, 1, 0, 6));
        vform.add(new JLabel("Version"));
        vform.add(versionBox);
        JPanel ramRow = new JPanel(new BorderLayout(8, 0));
        ramRow.add(new JLabel("Memory"), BorderLayout.WEST);
        ramRow.add(ram, BorderLayout.CENTER);
        ramRow.add(ramLabel, BorderLayout.EAST);
        vform.add(ramRow);
        if (JOptionPane.showConfirmDialog(frame, vform, "New Profile — Version",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String version = String.valueOf(versionBox.getSelectedItem()).trim();
        if (version.startsWith(VER_HDR)) { info("Please pick a Minecraft version."); return; }
        int ramMb = ram.getValue() * 1024;

        // 5) optimized vs normal (modded only)
        boolean optimized = false;
        if (modded) {
            int o = JOptionPane.showOptionDialog(frame,
                    "Optimized adds performance mods (Sodium, Lithium, etc.) so the game + server run smoother.",
                    "New Profile — Performance", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    new String[]{"Optimized", "Normal modded"}, "Optimized");
            if (o == JOptionPane.CLOSED_OPTION) return;
            optimized = (o == 0);
        }

        // 6) fun mods
        JCheckBox orbital = new JCheckBox("Orbital mod", true);
        JCheckBox boss = new JCheckBox("Boss mod", true);
        JCheckBox texture = new JCheckBox("Reality texture pack", true);
        for (JCheckBox cb : new JCheckBox[]{orbital, boss, texture}) cb.setOpaque(false);
        JPanel funForm = new JPanel(new GridLayout(0, 1, 0, 4));
        funForm.add(new JLabel("Do you want some fun mods for your profile?"));
        funForm.add(orbital); funForm.add(boss); funForm.add(texture);
        boolean wantFun = JOptionPane.showConfirmDialog(frame, funForm, "New Profile — Fun mods",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;

        // create
        Config.Profile prof = new Config.Profile(name, version, loader, ramMb);
        config.profiles.add(prof);
        config.selectedProfile = name;
        config.save();
        refreshProfiles();

        boolean doOrbital = wantFun && orbital.isSelected();
        boolean doBoss = wantFun && boss.isSelected();
        boolean doTexture = wantFun && texture.isSelected();
        // Always provision Fabric profiles so the built-in Reality Mods get installed.
        if ("fabric".equalsIgnoreCase(loader) || optimized || doOrbital || doBoss || doTexture) {
            showCard("mods");
            provisionProfile(prof, optimized, doOrbital, doBoss, doTexture);
        }
    }

    /** Downloads the optimization pack and/or copies the Reality content into a new profile. */
    private void provisionProfile(Config.Profile p, boolean optimized,
                                  boolean orbital, boolean boss, boolean texture) {
        new Thread(() -> {
            Path modsDir = ROOT.resolve(p.gameDir).resolve("mods");
            Path rpDir = ROOT.resolve(p.gameDir).resolve("resourcepacks");
            try { Files.createDirectories(modsDir); Files.createDirectories(rpDir); } catch (Exception ignored) { }

            if (optimized) {
                System.out.println("== Adding optimization pack ==");
                for (String slug : OPTIMIZATION_SLUGS) {
                    try { System.out.println("  + " + Mods.installMod(slug, modsDir, p.version)); }
                    catch (Exception ex) { System.out.println("  (skipped " + slug + ": " + ex.getMessage() + ")"); }
                }
            }
            // Every Fabric profile ships with the built-in Reality Mods.
            if ("fabric".equalsIgnoreCase(p.loader)) {
                System.out.println("== Adding Reality Mods ==");
                int n = installRealityMods(modsDir);
                if (n == 0) System.out.println("  (Reality Mods already present)");
            }

            if (orbital) copyContent(REALITY_CONTENT.resolve("mods"), "orbit", p.version, modsDir, "Orbital mod");
            if (boss)    copyContent(REALITY_CONTENT.resolve("mods"), "boss", p.version, modsDir, "Boss mod");
            if (texture) copyContent(REALITY_CONTENT.resolve("resourcepacks"), "", p.version, rpDir, "Reality texture pack");

            try { if ("fabric".equalsIgnoreCase(p.loader)) Mods.ensureDependencies(modsDir, p.version); }
            catch (Exception ignored) { }
            SwingUtilities.invokeLater(this::refreshMods);
        }, "provision").start();
    }

    /** Copies the first file in srcDir whose name contains key (any file if key is empty) into destDir. */
    private void copyContent(Path srcDir, String key, String version, Path destDir, String label) {
        try {
            if (!Files.isDirectory(srcDir)) { System.out.println("  (" + label + " not added yet — send me the file)"); return; }
            List<Path> candidates = new ArrayList<>();
            try (Stream<Path> s = Files.list(srcDir)) {
                s.filter(Files::isRegularFile)
                 .filter(f -> key.isEmpty() || f.getFileName().toString().toLowerCase().contains(key))
                 .forEach(candidates::add);
            }
            if (candidates.isEmpty()) { System.out.println("  (" + label + " not added yet — send me the file)"); return; }
            // prefer a version-specific build whose name contains mc<version>. , else the first match
            String marker = "mc" + version.toLowerCase() + ".";
            Path match = candidates.stream()
                    .filter(f -> f.getFileName().toString().toLowerCase().contains(marker))
                    .findFirst().orElse(candidates.get(0));
            Files.createDirectories(destDir);
            Files.copy(match, destDir.resolve(match.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
            System.out.println("  + " + label + ": " + match.getFileName());
        } catch (Exception ex) {
            System.out.println("  (couldn't add " + label + ": " + ex.getMessage() + ")");
        }
    }

    /** Add/edit dialog. Returns true if saved. */
    private boolean editProfileDialog(Config.Profile existing) {
        boolean isNew = existing == null;

        JTextField nameField = new JTextField(isNew ? "" : existing.name, 16);
        JComboBox<String> versionBox = new JComboBox<>();
        versionBox.setEditable(true);
        String verDef = fillVersionBox(versionBox);
        versionBox.setSelectedItem(isNew ? (onlineCache.isEmpty() ? "26.2" : verDef) : existing.version);

        JComboBox<String> loaderBox = new JComboBox<>(new String[]{"vanilla", "fabric"});
        loaderBox.setSelectedItem(isNew ? "vanilla" : existing.loader);

        JComboBox<String> catBox = new JComboBox<>(new String[]{"Java", "Bedrock", "Custom", "Server", "Modpack"});
        catBox.setSelectedItem(isNew ? "Java"
                : (existing.category == null || existing.category.isBlank() || "Vanilla".equals(existing.category)
                   ? "Java" : existing.category));
        JCheckBox pinBox = new JCheckBox("Pin to top (Pinned tab)", !isNew && existing.pinned);

        JSlider ram = new JSlider(1, 16, isNew ? Math.max(1, config.defaultRamMb / 1024) : Math.max(1, existing.ramMb / 1024));
        ram.setMajorTickSpacing(1);
        ram.setPaintTicks(true);
        ram.setSnapToTicks(true);
        JLabel ramLabel = new JLabel(ram.getValue() + " GB");
        ram.addChangeListener(e -> ramLabel.setText(ram.getValue() + " GB"));

        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("Profile name"));
        form.add(nameField);
        form.add(new JLabel("Version"));
        form.add(versionBox);
        form.add(new JLabel("Loader (Fabric = mods work)"));
        form.add(loaderBox);
        form.add(new JLabel("Category (Profiles tab)"));
        form.add(catBox);
        form.add(pinBox);
        JPanel ramRow = new JPanel(new BorderLayout(8, 0));
        ramRow.add(new JLabel("Memory"), BorderLayout.WEST);
        ramRow.add(ram, BorderLayout.CENTER);
        ramRow.add(ramLabel, BorderLayout.EAST);
        form.add(ramRow);

        // Per-version Java override (old MC versions need older Java; blank = bundled/default)
        form.add(new JLabel("Java for this version (blank = default; set for old versions)"));
        JTextField javaField = new JTextField(isNew || existing.javaPath == null ? "" : existing.javaPath, 16);
        JPanel javaRow = new JPanel(new BorderLayout(8, 0));
        javaRow.add(javaField, BorderLayout.CENTER);
        JButton javaBrowse = smallButton("Browse");
        javaBrowse.addActionListener(ev -> {
            File f = pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f != null) javaField.setText(f.getAbsolutePath());
        });
        javaRow.add(javaBrowse, BorderLayout.EAST);
        form.add(javaRow);

        // Custom banner image for the profile card
        form.add(new JLabel("Banner image (optional — shown on the profile card)"));
        JTextField bannerField = new JTextField(isNew || existing.bannerPath == null ? "" : existing.bannerPath, 16);
        JPanel bannerRow = new JPanel(new BorderLayout(8, 0));
        bannerRow.add(bannerField, BorderLayout.CENTER);
        JButton bannerBrowse = smallButton("Browse");
        bannerBrowse.addActionListener(ev -> {
            File f = pickFileNative("Pick a banner image (PNG / JPG / WebP)", "png", "jpg", "jpeg", "gif", "bmp", "webp");
            if (f != null) bannerField.setText(f.getAbsolutePath());
        });
        bannerRow.add(bannerBrowse, BorderLayout.EAST);
        form.add(bannerRow);

        int res = JOptionPane.showConfirmDialog(frame, form,
                isNew ? "New profile" : "Edit profile", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (res != JOptionPane.OK_OPTION) return false;

        String name = nameField.getText().trim();
        if (name.isEmpty()) { info("Please enter a name."); return false; }
        // name collision check (allow keeping same name when editing)
        for (Config.Profile p : config.profiles) {
            if (p != existing && p.name.equalsIgnoreCase(name)) { info("A profile called \"" + name + "\" already exists."); return false; }
        }

        String version = String.valueOf(versionBox.getSelectedItem()).trim();
        if (version.startsWith(VER_HDR)) { info("Please pick a Minecraft version."); return false; }
        String loader = String.valueOf(loaderBox.getSelectedItem());
        int ramMb = ram.getValue() * 1024;

        String javaPath = javaField.getText().trim();
        String bannerPath = bannerField.getText().trim();
        bannerCache.remove(bannerPath); bannerMisses.remove(bannerPath);   // force a fresh load if the image changed
        if (isNew) {
            Config.Profile p = new Config.Profile(name, version, loader, ramMb);
            p.javaPath = javaPath;
            p.bannerPath = bannerPath;
            p.category = String.valueOf(catBox.getSelectedItem());
            p.pinned = pinBox.isSelected();
            config.profiles.add(p);
            config.selectedProfile = name;
        } else {
            existing.name = name;
            existing.version = version;
            existing.loader = loader;
            existing.ramMb = ramMb;
            existing.javaPath = javaPath;
            existing.bannerPath = bannerPath;
            existing.category = String.valueOf(catBox.getSelectedItem());
            existing.pinned = pinBox.isSelected();
            if (existing.gameDir == null || existing.gameDir.isBlank()) existing.gameDir = "profiles/" + name;
        }
        config.save();
        return true;
    }

    // =============================================================== MODS tab

    /**
     * The Dawn-style content manager: mods, resource packs and shaders for the active
     * profile in one tabbed table (All / Mods / Resource Packs / Shaders / Disabled),
     * each row with a type badge, source, version, update / gear / toggle / remove.
     */
    private JComponent buildModsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        contentHeading = heading("Content", "Mods, resource packs and shaders for this profile.");

        // --- row 1: profile picker (left) + search (right) ---
        JPanel row1 = new JPanel(new BorderLayout(10, 0));
        row1.setOpaque(false);
        row1.setBorder(new EmptyBorder(10, 0, 2, 0));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(muted("Profile"));
        contentProfileBox = makeProfileBox(this::refreshMods);
        left.add(contentProfileBox);
        row1.add(left, BorderLayout.WEST);
        contentSearch = new JTextField(16);
        contentSearch.putClientProperty("JTextField.placeholderText", "Search…");
        // Debounced: wait ~160ms after the last keystroke so fast typing doesn't rebuild the list each key.
        javax.swing.Timer searchDebounce = new javax.swing.Timer(160, ev -> refreshMods());
        searchDebounce.setRepeats(false);
        contentSearch.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void changed() { contentFilter = contentSearch.getText(); searchDebounce.restart(); }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { changed(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { }
        });
        JPanel searchWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        searchWrap.setOpaque(false); searchWrap.add(contentSearch);
        row1.add(searchWrap, BorderLayout.EAST);

        // --- row 2: action buttons (right-aligned) ---
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        row2.setOpaque(false);
        JButton realityBtn = new RoundButton("+ Reality Mods", ACCENT);
        realityBtn.setFont(font(UI_FAMILY, Font.BOLD, 13));
        JButton updateAll = smallButton("Update All");
        JButton add = smallButton("Add");
        JButton browse = smallButton("Browse Modrinth");
        JButton optimize = smallButton("Optimize");
        optimize.setToolTipText("Add performance mods (Sodium, Lithium, FerriteCore, …) to this profile");
        realityBtn.addActionListener(e -> addRealityModsToCurrent());
        updateAll.addActionListener(e -> updateAllMods());
        add.addActionListener(e -> addForCategory());
        browse.addActionListener(e -> browseModrinth());
        optimize.addActionListener(e -> optimizeCurrentProfile());
        row2.add(realityBtn); row2.add(add); row2.add(browse); row2.add(optimize); row2.add(updateAll);

        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        contentHeading.setAlignmentX(Component.LEFT_ALIGNMENT);
        row1.setAlignmentX(Component.LEFT_ALIGNMENT);
        row1.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        row2.setAlignmentX(Component.LEFT_ALIGNMENT);
        row2.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        north.add(contentHeading);
        north.add(row1);
        north.add(row2);
        north.add(Box.createVerticalStrut(6));
        north.add(buildCatBar());
        root.add(north, BorderLayout.NORTH);

        contentListHost = new JPanel();
        contentListHost.setOpaque(false);
        contentListHost.setLayout(new BoxLayout(contentListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(contentListHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        // drag files straight onto the list — jars→mods, zips→the active category's folder
        new DropTarget(contentListHost, new DropTargetAdapter() {
            @Override @SuppressWarnings("unchecked")
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    List<File> files = (List<File>) e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    dropContent(files.toArray(new File[0]));
                } catch (Exception ex) {
                    info("Couldn't add dropped files: " + ex.getMessage());
                }
            }
        });

        return root;
    }

    /** The segmented category tabs (All / Mods / Resource Packs / Shaders / Disabled). */
    private JComponent buildCatBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.setOpaque(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        contentCatTabs.clear();
        for (String c : new String[]{"All", "Mods", "Resource Packs", "Shaders", "Disabled"}) {
            JButton t = new RoundButton(c, PANEL);
            t.setActionCommand(c);
            t.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
            t.setForeground(c.equals(contentCat) ? Color.WHITE : MUTED);
            t.addActionListener(e -> { contentCat = c; refreshMods(); });
            contentCatTabs.add(t);
            bar.add(t);
        }
        styleCatBar();
        return bar;
    }

    private void styleCatBar() {
        for (JButton t : contentCatTabs) {
            boolean active = t.getActionCommand().equals(contentCat);
            t.setForeground(active ? Color.WHITE : MUTED);
            if (t instanceof RoundButton rb) rb.setBase(active ? ACCENT : PANEL);
            t.repaint();
        }
    }

    /** Category tabs for the Profiles screen (All / Java / Bedrock / Vanilla / Custom). */
    private JComponent buildProfileCatBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.setOpaque(false);
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        profileCatTabs.clear();
        for (String c : new String[]{"Java", "Bedrock", "Pinned", "Custom", "Server", "Modpack"}) {
            JButton t = new RoundButton(c, PANEL);
            t.setActionCommand(c);
            t.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
            t.addActionListener(e -> { profileFilter = c; styleProfileCatBar(); refreshProfiles(); });
            profileCatTabs.add(t);
            bar.add(t);
        }
        updateProfileCounts();
        styleProfileCatBar();
        return bar;
    }

    private void styleProfileCatBar() {
        for (JButton t : profileCatTabs) {
            boolean active = t.getActionCommand().equals(profileFilter);
            t.setForeground(active ? Color.WHITE : MUTED);
            if (t instanceof RoundButton rb) rb.setBase(active ? ACCENT : PANEL);
            t.repaint();
        }
    }

    /** Refresh the "(n)" counts on each Profiles category tab. */
    private void updateProfileCounts() {
        for (JButton t : profileCatTabs) {
            String cat = t.getActionCommand();
            int n = 0;
            for (Config.Profile p : config.profiles) if (categoryOf(p, cat)) n++;
            t.setText(cat + " (" + n + ")");
        }
    }

    private boolean categoryOf(Config.Profile p, String tab) {
        if ("Pinned".equals(tab)) return p.pinned;
        String cat = (p.category == null || p.category.isBlank()) ? "Java" : p.category;
        if ("Vanilla".equals(cat)) cat = "Java";   // migrate old "Vanilla" category onto Java
        return cat.equals(tab);
    }

    private boolean profileMatchesFilter(Config.Profile p) {
        if (!categoryOf(p, profileFilter)) return false;
        if (profileSearch != null) {
            String q = profileSearch.getText().trim().toLowerCase();
            if (!q.isEmpty() && !p.name.toLowerCase().contains(q)) return false;
        }
        return true;
    }

    // ------------------------------------------------- Modrinth browser + optimization pack

    private static final String[] OPTIMIZATION_SLUGS = {
            "sodium", "lithium", "ferrite-core", "entityculling", "immediatelyfast", "modernfix"
    };

    private void browseModrinth() {
        Config.Profile p = config.selected();
        JDialog d = new JDialog(frame, "Mod Catalog — " + p.version, true);
        d.setSize(940, 640);
        d.setLocationRelativeTo(frame);
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(14, 14, 14, 14));
        root.setBackground(BG);
        d.setContentPane(root);

        final String[] query = {""};
        final String[] category = {""};
        final String[] environment = {""};
        final int[] offset = {0};
        final Runnable[] doSearch = new Runnable[1];

        // ---- top: search + pager ----
        JTextField q = new JTextField();
        q.putClientProperty("JTextField.placeholderText", "Search mod catalog…");
        JButton go = smallButton("Search");
        JPanel searchWrap = new JPanel(new BorderLayout(8, 0));
        searchWrap.setOpaque(false);
        searchWrap.add(q, BorderLayout.CENTER);
        searchWrap.add(go, BorderLayout.EAST);

        JButton prev = smallButton("Prev");
        JButton next = smallButton("Next");
        JLabel pageLbl = muted("");
        JPanel pager = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        pager.setOpaque(false);
        pager.add(prev); pager.add(pageLbl); pager.add(next);

        JPanel top = new JPanel(new BorderLayout(10, 0));
        top.setOpaque(false);
        top.add(searchWrap, BorderLayout.CENTER);
        top.add(pager, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);

        // ---- results ----
        JPanel results = new VList();   // tracks viewport width so each row's Install button stays on-screen
        results.setOpaque(false);
        results.setLayout(new BoxLayout(results, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(results);
        sc.setBorder(BorderFactory.createLineBorder(LINE));
        sc.getViewport().setBackground(BG);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);  // keep rows (and the Install button) within width
        root.add(sc, BorderLayout.CENTER);

        // ---- filters sidebar ----
        JPanel filters = new JPanel();
        filters.setOpaque(false);
        filters.setLayout(new BoxLayout(filters, BoxLayout.Y_AXIS));
        filters.setPreferredSize(new Dimension(172, 10));
        JLabel ftitle = new JLabel("Filters");
        ftitle.setForeground(TEXT);
        ftitle.setFont(font(DISPLAY_FAMILY, Font.BOLD, 18));
        ftitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        filters.add(ftitle);
        filters.add(Box.createVerticalStrut(12));

        filters.add(filterHeader("Category"));
        ButtonGroup catGrp = new ButtonGroup();
        String[][] cats = {{"All", ""}, {"Optimization", "optimization"}, {"Utility", "utility"},
                {"Adventure", "adventure"}, {"Library", "library"}, {"Decoration", "decoration"}, {"Technology", "technology"}};
        for (String[] c : cats) {
            JToggleButton b = filterChip(c[0], c[1].isEmpty());
            b.addActionListener(e -> { category[0] = c[1]; offset[0] = 0; doSearch[0].run(); });
            catGrp.add(b);
            filters.add(b); filters.add(Box.createVerticalStrut(4));
        }
        filters.add(Box.createVerticalStrut(12));
        filters.add(filterHeader("Environment"));
        ButtonGroup envGrp = new ButtonGroup();
        String[][] envs = {{"Any", ""}, {"Client", "client"}, {"Server", "server"}};
        for (String[] en : envs) {
            JToggleButton b = filterChip(en[0], en[1].isEmpty());
            b.addActionListener(e -> { environment[0] = en[1]; offset[0] = 0; doSearch[0].run(); });
            envGrp.add(b);
            filters.add(b); filters.add(Box.createVerticalStrut(4));
        }
        root.add(filters, BorderLayout.WEST);

        doSearch[0] = () -> {
            results.removeAll();
            results.add(muted("  Searching…"));
            results.revalidate(); results.repaint();
            new Thread(() -> {
                try {
                    List<Mods.Result> hits = Mods.search(query[0], category[0], environment[0], offset[0]);
                    int total = Mods.lastTotalHits;
                    SwingUtilities.invokeLater(() -> {
                        results.removeAll();
                        if (hits.isEmpty()) results.add(muted("  No results."));
                        else for (Mods.Result r : hits) { results.add(catalogRow(r, p)); results.add(Box.createVerticalStrut(4)); }
                        int pages = Math.max(1, (int) Math.ceil(total / 20.0));
                        int cur = offset[0] / 20 + 1;
                        pageLbl.setText("  " + cur + " / " + pages + "  ");
                        prev.setEnabled(offset[0] > 0);
                        next.setEnabled(cur < pages);
                        results.revalidate(); results.repaint();
                        sc.getVerticalScrollBar().setValue(0);
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        results.removeAll(); results.add(muted("  Search failed: " + ex.getMessage()));
                        results.revalidate(); results.repaint();
                    });
                }
            }, "modrinth-search").start();
        };

        go.addActionListener(e -> { query[0] = q.getText().trim(); offset[0] = 0; doSearch[0].run(); });
        q.addActionListener(e -> { query[0] = q.getText().trim(); offset[0] = 0; doSearch[0].run(); });
        prev.addActionListener(e -> { if (offset[0] >= 20) { offset[0] -= 20; doSearch[0].run(); } });
        next.addActionListener(e -> { offset[0] += 20; doSearch[0].run(); });

        doSearch[0].run();   // initial popular load
        d.setVisible(true);
    }

    private JComponent filterHeader(String t) {
        JLabel l = new JLabel(t.toUpperCase());
        l.setForeground(ACCENT);
        l.setFont(font(DISPLAY_FAMILY, Font.BOLD, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(new EmptyBorder(2, 0, 4, 0));
        return l;
    }

    private JToggleButton filterChip(String text, boolean selected) {
        JToggleButton b = new JToggleButton(text, selected);
        b.setFocusPainted(false);
        b.setForeground(TEXT);
        b.setBackground(selected ? ACCENT : FIELD);
        b.setFont(font(UI_FAMILY, Font.PLAIN, 13));
        b.setAlignmentX(Component.LEFT_ALIGNMENT);
        b.setMaximumSize(new Dimension(172, 30));
        b.addItemListener(e -> b.setBackground(b.isSelected() ? ACCENT : FIELD));
        return b;
    }

    /** A catalog row: icon, name + author, description, downloads, and an inline green Install button. */
    private JComponent catalogRow(Mods.Result r, Config.Profile p) {
        JPanel card = new JPanel(new BorderLayout(12, 0));
        card.setBackground(PANEL);
        card.setBorder(new EmptyBorder(10, 12, 10, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel icon = new JLabel();
        icon.setPreferredSize(new Dimension(44, 44));
        icon.setHorizontalAlignment(SwingConstants.CENTER);
        icon.setIcon(placeholderIcon(44));     // neutral tile until the real icon loads
        loadModIcon(r.iconUrl, 44, icon);
        card.add(icon, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel title = new JLabel("<html><b>" + htmlEsc(r.title) + "</b>"
                + (r.author == null || r.author.isBlank() ? "" : " <font color='#9AA0AA'>by " + htmlEsc(r.author) + "</font>")
                + "</html>");
        title.setForeground(TEXT);
        title.setFont(font(DISPLAY_FAMILY, Font.BOLD, 15));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        String descTxt = r.description == null ? "" : r.description;
        if (descTxt.length() > 100) descTxt = descTxt.substring(0, 100) + "…";
        JLabel sub = muted(descTxt);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel dl = muted((r.downloads > 0 ? String.format("%,d downloads", r.downloads) : "")
                + (r.categories == null || r.categories.isBlank() ? "" : "    " + r.categories));
        dl.setFont(font(UI_FAMILY, Font.PLAIN, 11));
        dl.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(title); txt.add(Box.createVerticalStrut(2)); txt.add(sub);
        txt.add(Box.createVerticalStrut(2)); txt.add(dl);
        card.add(txt, BorderLayout.CENTER);

        JPanel ep = new JPanel(new GridBagLayout());
        ep.setOpaque(false);
        ep.setPreferredSize(new Dimension(122, 44));

        RoundButton install = new RoundButton("Install", GREEN);
        install.setForeground(Color.WHITE);
        install.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));
        install.setPreferredSize(new Dimension(108, 38));

        JProgressBar prog = new JProgressBar();
        prog.setIndeterminate(true);
        prog.setForeground(GREEN);
        prog.setPreferredSize(new Dimension(108, 16));

        Runnable markDone = () -> {
            install.setText("Done"); install.setEnabled(false);
            install.setBase(FIELD); install.setForeground(MUTED);
            ep.removeAll(); ep.add(install); ep.revalidate(); ep.repaint();
        };
        if (catalogInstalled(r.slug, p)) { markDone.run(); }

        install.addActionListener(e -> {
            ep.removeAll(); ep.add(prog); ep.revalidate(); ep.repaint();
            new Thread(() -> {
                try {
                    Path dir = ROOT.resolve(p.gameDir).resolve("mods");
                    String f = Mods.installMod(r.slug, dir, p.version);
                    Mods.ensureDependencies(dir, p.version);
                    System.out.println("installed from Modrinth: " + f);
                    SwingUtilities.invokeLater(() -> { markDone.run(); refreshMods(); });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        install.setText("Install"); install.setEnabled(true);
                        ep.removeAll(); ep.add(install); ep.revalidate(); ep.repaint();
                        info("Couldn't install " + r.title + ": " + ex.getMessage());
                    });
                }
            }, "modrinth-install").start();
        });
        ep.add(install);
        card.add(ep, BorderLayout.EAST);
        return card;
    }

    /** True if a mod matching this Modrinth slug is already in the profile's mods folder (enabled or disabled). */
    private boolean catalogInstalled(String slug, Config.Profile p) {
        if (slug == null || slug.isBlank()) return false;
        try {
            Path mods = ROOT.resolve(p.gameDir).resolve("mods");
            if (!Files.isDirectory(mods)) return false;
            String key = slug.toLowerCase().replace("-", "").replace("_", "");
            try (Stream<Path> s = Files.list(mods)) {
                return s.anyMatch(f -> {
                    String n = f.getFileName().toString().toLowerCase().replace("-", "").replace("_", "").replace(" ", "");
                    return (n.endsWith(".jar") || n.endsWith(".jar.disabled")) && n.contains(key);
                });
            }
        } catch (Exception e) { return false; }
    }

    /** Fetch a mod's icon off the EDT and drop it into the label; failures just keep the letter tile. */
    /** A neutral grey mod-icon placeholder (4-dot glyph), shown until the real icon loads. */
    private ImageIcon placeholderIcon(int s) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(s, s, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(FIELD);
        g2.fillRoundRect(0, 0, s, s, 10, 10);
        g2.setColor(MUTED);
        int gap = (int)(s*0.20), w = (int)(s*0.24);
        g2.fillRoundRect(gap, gap, w, w, 3, 3);
        g2.fillRoundRect(s-gap-w, gap, w, w, 3, 3);
        g2.fillRoundRect(gap, s-gap-w, w, w, 3, 3);
        g2.fillRoundRect(s-gap-w, s-gap-w, w, w, 3, 3);
        g2.dispose();
        return new ImageIcon(img);
    }

    private void loadModIcon(String url, int size, JLabel label) {
        if (url == null || url.isBlank()) return;
        String key = url + "@" + size;
        ImageIcon cached = modIconCache.get(key);
        if (cached != null) { label.setIcon(cached); return; }   // already fetched — no network
        new Thread(() -> {
            try {
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URI(url).toURL().openConnection();
                con.setRequestProperty("User-Agent", "RealityClient/" + VERSION);
                con.setConnectTimeout(7000);
                con.setReadTimeout(7000);
                con.setInstanceFollowRedirects(true);
                java.awt.image.BufferedImage img;
                try (java.io.InputStream in = con.getInputStream()) { img = ImageIO.read(in); }
                if (img != null) {
                    ImageIcon icon = new ImageIcon(img.getScaledInstance(size, size, Image.SCALE_SMOOTH));
                    modIconCache.put(key, icon);
                    SwingUtilities.invokeLater(() -> label.setIcon(icon));
                }
            } catch (Exception ignored) { }   // webp/unreadable icons just keep the placeholder
        }, "mod-icon").start();
    }

    private static String htmlEsc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private Path modsDir() {
        return ROOT.resolve(config.selected().gameDir).resolve("mods");
    }

    // ---- content model (one mod / resource pack / shader) ----
    private enum Kind { MOD, RESOURCEPACK, SHADER }
    private static final class CItem {
        Path file; Kind kind; boolean enabled;
        String id = "", name = "", author = "", version = "", source = "";
        BufferedImage icon;
    }

    private static String kindLabel(Kind k) {
        return switch (k) { case MOD -> "Mod"; case RESOURCEPACK -> "Resource Pack"; case SHADER -> "Shader"; };
    }
    private static Color kindColor(Kind k) {
        return switch (k) {
            case MOD -> new Color(0x2E7D46);
            case RESOURCEPACK -> new Color(0x4A54C7);
            case SHADER -> new Color(0xB9771E);
        };
    }
    private String kindFolder(Kind k) {
        return switch (k) { case MOD -> "mods"; case RESOURCEPACK -> "resourcepacks"; case SHADER -> "shaderpacks"; };
    }

    /** Scan the active profile's mods/resourcepacks/shaderpacks folders into one list. */
    private List<CItem> scanContent() { return scanContent(gameDir()); }

    private List<CItem> scanContent(Path base) {
        List<CItem> out = new ArrayList<>();
        scanInto(out, base.resolve("mods"), Kind.MOD);
        scanInto(out, base.resolve("resourcepacks"), Kind.RESOURCEPACK);
        scanInto(out, base.resolve("shaderpacks"), Kind.SHADER);
        out.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    private void scanInto(List<CItem> out, Path dir, Kind kind) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(x -> !x.getFileName().toString().startsWith(".")).forEach(x -> {
                String n = x.getFileName().toString();
                boolean disabled = n.endsWith(".disabled");
                if (kind == Kind.MOD) {
                    if (!(n.endsWith(".jar") || n.endsWith(".jar.disabled"))) return;
                } else {
                    boolean ok = n.endsWith(".zip") || n.endsWith(".zip.disabled") || Files.isDirectory(x);
                    if (!ok) return;
                }
                CItem it = new CItem();
                it.file = x; it.kind = kind; it.enabled = !disabled;
                if (kind == Kind.MOD) {
                    it.id = Mods.modId(x);
                    it.name = Mods.modName(x);
                    it.author = Mods.modAuthor(x);
                    it.version = Mods.modVersion(x);
                    it.source = isRealityMod(it.id) ? "Reality Client" : Mods.modSource(x);
                    it.icon = Mods.iconImage(x);
                } else {
                    it.name = n.replace(".disabled", "").replaceAll("\\.zip$", "");
                    it.source = Files.isDirectory(x) ? "Folder" : "Local";
                }
                out.add(it);
            });
        } catch (Exception ignored) { }
    }

    private void refreshMods() {
        if (contentListHost == null) return;
        Config.Profile p = config.selected();
        if (contentProfileBox != null) fillProfileBox(contentProfileBox);
        styleCatBar();
        boolean fabric = "fabric".equalsIgnoreCase(p.loader);
        contentHeading.setText("<html><b style='font-size:20px'>Content</b> &nbsp; "
                + "<font color='#9AA0AA' style='font-size:13px'>" + p.name + " · " + p.loader
                + (fabric ? "" : " (switch loader to Fabric for mods to load)") + "</font></html>");
        // Scan the mod jars OFF the UI thread — reading dozens of jars (fabric.mod.json + icons)
        // on the EDT froze the launcher, badly so while a game was hammering the disk.
        final int gen = ++modsScanGen;
        final String cat = contentCat;
        final String filter = contentFilter == null ? "" : contentFilter.trim().toLowerCase();
        final Path base = gameDir();
        contentListHost.removeAll();
        JLabel loading = muted("  Loading content…");
        loading.setAlignmentX(Component.LEFT_ALIGNMENT);
        loading.setBorder(new EmptyBorder(14, 4, 0, 0));
        contentListHost.add(loading);
        contentListHost.revalidate();
        contentListHost.repaint();

        new Thread(() -> {
            List<CItem> all;
            try { all = scanContent(base); } catch (Exception ex) { all = new ArrayList<>(); }
            List<CItem> shown = new ArrayList<>();
            for (CItem it : all) {
                boolean catOk = switch (cat) {
                    case "Mods" -> it.kind == Kind.MOD;
                    case "Resource Packs" -> it.kind == Kind.RESOURCEPACK;
                    case "Shaders" -> it.kind == Kind.SHADER;
                    case "Disabled" -> !it.enabled;
                    default -> true;
                };
                if (!catOk) continue;
                if (!filter.isEmpty() && !it.name.toLowerCase().contains(filter)) continue;
                shown.add(it);
            }
            final List<CItem> fshown = shown;
            SwingUtilities.invokeLater(() -> {
                if (gen != modsScanGen || contentListHost == null) return;   // a newer refresh superseded this
                contentListHost.removeAll();
                if (fshown.isEmpty()) {
                    JLabel empty = muted(filter.isEmpty()
                            ? "Nothing here yet — use “Add” or “Browse Modrinth”, or drag files onto this list."
                            : "Nothing matches “" + contentFilter + "”.");
                    empty.setAlignmentX(Component.LEFT_ALIGNMENT);
                    empty.setBorder(new EmptyBorder(14, 4, 0, 0));
                    contentListHost.add(empty);
                } else {
                    for (CItem it : fshown) {
                        contentListHost.add(contentRow(it));
                        contentListHost.add(Box.createVerticalStrut(8));
                    }
                }
                contentListHost.revalidate();
                contentListHost.repaint();
            });
        }, "mods-scan").start();
    }

    /** A Dawn-style content row: icon, name + by-author · source, type badge, version, update/gear/toggle/remove. */
    private JComponent contentRow(CItem it) {
        boolean disabled = !it.enabled;
        JPanel cardP = roundCard(false);
        cardP.setLayout(new BorderLayout(14, 0));
        cardP.setBorder(new EmptyBorder(8, 14, 8, 12));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));

        JLabel tile = it.icon != null
                ? new JLabel(new ImageIcon(it.icon.getScaledInstance(36, 36, Image.SCALE_SMOOTH)))
                : new JLabel(new ImageIcon(makeLetterTile(
                        it.name.isBlank() ? "?" : it.name.substring(0, 1).toUpperCase(), 36,
                        disabled ? new Color(0x55585F) : kindColor(it.kind))));
        tile.setPreferredSize(new Dimension(40, 40));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(it.name);
        name.setForeground(disabled ? MUTED : TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 15));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        // Subline is just the source word — "Custom" or "Modrinth" (no author clutter).
        JLabel subL = muted(it.source);
        subL.setFont(font(UI_FAMILY, Font.PLAIN, 12));
        subL.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(Box.createVerticalStrut(2)); txt.add(subL);
        cardP.add(txt, BorderLayout.CENTER);

        // right cluster: [REALITY] · type badge · version · update · gear · toggle · remove
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 7, 0));
        east.setOpaque(false);
        boolean builtin = isRealityMod(it.id);
        if (builtin) east.add(badge("REALITY", disabled ? new Color(0x3A3F4A) : ACCENT, Color.WHITE));
        east.add(badge(kindLabel(it.kind), disabled ? new Color(0x3A3F4A) : kindColor(it.kind), Color.WHITE));
        if (!it.version.isBlank()) {
            JLabel ver = muted("v" + it.version);
            ver.setFont(font(UI_FAMILY, Font.PLAIN, 12));
            east.add(ver);
        }
        if (it.kind == Kind.MOD) {
            JButton upd = iconGhost(new GlyphIcon("update", 16), "Check Modrinth for an update");
            upd.addActionListener(e -> updateOne(it));
            east.add(upd);
        } else {
            east.add(Box.createRigidArea(new Dimension(28, 1)));  // keep gear/toggle/remove in a straight column
        }
        JButton gear = iconGhost(new GlyphIcon("settings", 16), "Open containing folder");
        gear.addActionListener(e -> {
            try { Desktop.getDesktop().open(it.file.getParent().toFile()); }
            catch (Exception ex) { info("Couldn't open folder: " + ex.getMessage()); }
        });
        east.add(gear);
        east.add(new ToggleSwitch(it.enabled, () -> toggleContent(it.file)));
        JButton rem = new JButton(new GlyphIcon("close", 13));
        rem.setToolTipText("Remove");
        rem.setForeground(Color.WHITE);
        rem.setBackground(STOP_RED);
        rem.setFocusPainted(false);
        rem.setBorder(new EmptyBorder(6, 8, 6, 8));
        rem.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        rem.addActionListener(e -> removeContent(it));
        east.add(rem);
        cardP.add(east, BorderLayout.EAST);
        return cardP;
    }

    // ---- content actions ----

    private void toggleContent(Path f) {
        try {
            String n = f.getFileName().toString();
            Path target = n.endsWith(".disabled")
                    ? f.resolveSibling(n.substring(0, n.length() - ".disabled".length()))
                    : f.resolveSibling(n + ".disabled");
            Files.move(f, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            info("Couldn't toggle: " + ex.getMessage());
        }
        refreshMods();
    }

    private void removeContent(CItem it) {
        if (!confirm("Remove \"" + it.name + "\"? Its files will be deleted.")) return;
        try { deleteRecursively(it.file); } catch (Exception ex) { info("Couldn't remove: " + ex.getMessage()); }
        refreshMods();
    }

    private static final String UPDATE_CONFIRM =
            "It will replace the current mod with an updated version, data may be lost. Proceed? Yes/No";

    private void updateOne(CItem it) {
        if (it.kind != Kind.MOD) return;
        if (JOptionPane.showConfirmDialog(frame, UPDATE_CONFIRM, "Update mod",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        String ver = config.selected().version;
        new Thread(() -> {
            try {
                String f = Mods.updateMod(it.file, modsDir(), ver);
                SwingUtilities.invokeLater(() -> {
                    if (f == null) info("\"" + it.name + "\" is already up to date (or no Modrinth build for " + ver + ").");
                    else { System.out.println("updated " + it.name + " → " + f); refreshMods(); }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> info("Couldn't update " + it.name + ": " + ex.getMessage()));
            }
        }, "update-one").start();
    }

    private void updateAllMods() {
        if (JOptionPane.showConfirmDialog(frame, UPDATE_CONFIRM, "Update all mods",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
        String ver = config.selected().version;
        List<CItem> mods = new ArrayList<>();
        for (CItem it : scanContent()) if (it.kind == Kind.MOD) mods.add(it);
        new Thread(() -> {
            int n = 0;
            for (CItem it : mods) {
                try { if (Mods.updateMod(it.file, modsDir(), ver) != null) n++; }
                catch (Exception ex) { System.out.println("(update skipped " + it.name + ": " + ex.getMessage() + ")"); }
            }
            final int count = n;
            SwingUtilities.invokeLater(() -> {
                info(count == 0 ? "All mods are already up to date." : "Updated " + count + " mod" + (count == 1 ? "" : "s") + ".");
                refreshMods();
            });
        }, "update-all").start();
    }

    /** "Add" button: file chooser scoped to the active category (jars for mods, zips for packs). */
    private void addForCategory() {
        Kind k = switch (contentCat) {
            case "Resource Packs" -> Kind.RESOURCEPACK;
            case "Shaders" -> Kind.SHADER;
            default -> Kind.MOD;
        };
        File[] sel = (k == Kind.MOD)
                ? pickFilesNative("Add mod jars", true, "jar")
                : pickFilesNative("Add pack archives", true, "zip");
        if (sel.length == 0) return;
        if (k == Kind.MOD) copyJars(sel);
        else { copyPacks(sel, kindFolder(k)); refreshMods(); }
    }

    /** Dropped files: .jar → mods, .zip → the active category's folder (resourcepacks/shaderpacks). */
    private void dropContent(File[] files) {
        List<File> jars = new ArrayList<>(), zips = new ArrayList<>();
        for (File f : files) {
            String n = f.getName().toLowerCase();
            if (n.endsWith(".jar")) jars.add(f);
            else if (n.endsWith(".zip")) zips.add(f);
        }
        if (!jars.isEmpty()) copyJars(jars.toArray(new File[0]));
        if (!zips.isEmpty()) {
            Kind k = switch (contentCat) { case "Shaders" -> Kind.SHADER; default -> Kind.RESOURCEPACK; };
            copyPacks(zips.toArray(new File[0]), kindFolder(k));
        }
        refreshMods();
    }

    /** A small rounded badge/pill with centered text (type labels, etc.). */
    private JComponent badge(String text, Color bg, Color fg) {
        JLabel l = new JLabel(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(bg);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        l.setOpaque(false);
        l.setForeground(fg);
        l.setFont(font(UI_FAMILY, Font.BOLD, 11));
        l.setBorder(new EmptyBorder(3, 9, 3, 9));
        l.setHorizontalAlignment(SwingConstants.CENTER);
        return l;
    }

    /** A borderless icon button that highlights on hover. */
    private JButton iconGhost(Icon icon, String tip) {
        JButton b = new JButton(icon);
        b.setToolTipText(tip);
        b.setForeground(MUTED);
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(5, 6, 5, 6));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    // ---- profile picker synced to the active profile (used on Content / Worlds / Logs) ----

    private JComboBox<String> makeProfileBox(Runnable onChange) {
        JComboBox<String> box = new JComboBox<>();
        box.setMaximumSize(new Dimension(220, 30));
        box.setPreferredSize(new Dimension(190, 30));
        fillProfileBox(box);
        box.addActionListener(e -> {
            if (syncingProfileBox) return;
            String sel = (String) box.getSelectedItem();
            if (sel != null && !sel.equals(config.selectedProfile) && config.find(sel) != null) {
                config.selectedProfile = sel;
                config.save();
                refreshProfiles();     // keep Home/Profiles and the other pickers in sync
                onChange.run();
            }
        });
        return box;
    }

    private void fillProfileBox(JComboBox<String> box) {
        syncingProfileBox = true;
        box.removeAllItems();
        for (Config.Profile p : config.profiles) box.addItem(p.name);
        box.setSelectedItem(config.selectedProfile);
        syncingProfileBox = false;
    }

    private void addMod() {
        File[] sel = pickFilesNative("Add mod jars", true, "jar");
        if (sel.length == 0) return;
        copyJars(sel);
    }

    private void copyJars(File[] files) {
        try {
            Path dir = modsDir();
            Files.createDirectories(dir);
            int n = 0;
            for (File f : files) {
                if (!f.getName().toLowerCase().endsWith(".jar")) continue;
                Files.copy(f.toPath(), dir.resolve(f.getName()), StandardCopyOption.REPLACE_EXISTING);
                System.out.println("added mod: " + f.getName());
                n++;
            }
            if (n == 0) info("Those weren't .jar files — drop Fabric mod jars.");
        } catch (Exception ex) {
            info("Couldn't add mod: " + ex.getMessage());
        }
        refreshMods();
    }

    private void toggleModFile(Path f) {
        if (f == null) return;
        try {
            String n = f.getFileName().toString();
            Path target = n.endsWith(".disabled")
                    ? f.resolveSibling(n.replace(".jar.disabled", ".jar"))
                    : f.resolveSibling(n + ".disabled");
            Files.move(f, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            info("Couldn't toggle mod: " + ex.getMessage());
        }
        refreshMods();
    }

    private void removeModFile(Path f) {
        if (f == null) return;
        if (!confirm("Remove " + Mods.displayName(f) + "?")) return;
        try { Files.deleteIfExists(f); } catch (Exception ex) { info("Couldn't remove: " + ex.getMessage()); }
        refreshMods();
    }

    /** Opens the active profile's whole folder (worlds, mods, config, resourcepacks). */
    private void openModsFolder() {
        try {
            Path dir = ROOT.resolve(config.selected().gameDir);
            Files.createDirectories(dir);
            Desktop.getDesktop().open(dir.toFile());
        } catch (Exception ex) {
            info("Couldn't open folder: " + ex.getMessage());
        }
    }

    // ============================================================ SERVER tab (Dawn-style multi-server)

    private JComponent buildServerCard() {
        serverCardLayout = new CardLayout();
        serverCards = new JPanel(serverCardLayout);
        serverCards.setOpaque(false);
        serverCards.add(buildServerList(), "list");
        serverCards.add(buildServerConsole(), "console");
        return serverCards;
    }

    private JComponent buildServerList() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setOpaque(false);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(heading("Host Server",
                "Create servers and run them on this PC — friends on your WiFi join your IP."), BorderLayout.CENTER);
        RoundButton create = new RoundButton("+ Create Server", GREEN_DK);
        create.setFont(font(DISPLAY_FAMILY, Font.BOLD, 14));
        create.addActionListener(e -> createServerDialog());
        JButton serversFolder = smallButton("Open folder");
        serversFolder.addActionListener(e -> openFolderPath(ROOT.resolve(Path.of("run", "server"))));
        JPanel cr = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        cr.setOpaque(false); cr.add(serversFolder); cr.add(create);
        north.add(cr, BorderLayout.EAST);
        root.add(north, BorderLayout.NORTH);

        serverListHost = new JPanel();
        serverListHost.setOpaque(false);
        serverListHost.setLayout(new BoxLayout(serverListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(serverListHost);
        sc.setOpaque(false); sc.getViewport().setOpaque(false); sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        JLabel ipNote = muted("<html>This PC: <b style='color:#EF4444'>" + ServerHost.localIp()
                + "</b> &nbsp; port <b>25565</b> &nbsp; — WiFi friends use that; internet friends need "
                + "port-forwarding or a free tunnel (playit.gg).</html>");
        root.add(ipNote, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildServerConsole() {
        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setOpaque(false);

        JPanel top = new JPanel(new BorderLayout(10, 0));
        top.setOpaque(false);
        JButton back = smallButton("Servers");
        back.setIcon(new GlyphIcon("back", 13));
        back.setIconTextGap(7);
        back.addActionListener(e -> { serverCardLayout.show(serverCards, "list"); refreshServers(); });
        serverTitleLabel = new JLabel("Server");
        serverTitleLabel.setForeground(TEXT);
        serverTitleLabel.setFont(font(DISPLAY_FAMILY, Font.BOLD, 17));
        serverStartBtn = smallButton("Start");
        serverStartBtn.addActionListener(e -> toggleOpenServer());
        JButton filesBtn = smallButton("Open files");
        filesBtn.addActionListener(e -> {
            Config.Server s = openServerName == null ? null : findServer(openServerName);
            if (s != null) openServerFolder(s);
        });
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        left.setOpaque(false); left.add(back); left.add(serverTitleLabel);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false); right.add(filesBtn); right.add(serverStartBtn);
        top.add(left, BorderLayout.WEST);
        top.add(right, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);

        serverConsole = new JTextArea();
        serverConsole.setEditable(false);
        serverConsole.setBackground(PANEL);
        serverConsole.setForeground(TEXT);
        serverConsole.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        serverConsole.setBorder(new EmptyBorder(8, 10, 8, 10));
        serverConsoleScroll = new JScrollPane(serverConsole);
        serverConsoleScroll.setBorder(BorderFactory.createLineBorder(LINE));
        root.add(serverConsoleScroll, BorderLayout.CENTER);

        serverCmd = new JTextField();
        serverCmd.putClientProperty("JTextField.placeholderText", "type a server command (e.g. say hi, time set day) and press Enter…");
        serverCmd.addActionListener(e -> {
            ServerHost h = openServerName == null ? null : serverHosts.get(openServerName);
            if (h != null && h.isRunning()) {
                String c = serverCmd.getText().trim();
                if (!c.isEmpty()) { h.send(c); appendToLog(openServerName, "> " + c); serverCmd.setText(""); }
            }
        });
        root.add(serverCmd, BorderLayout.SOUTH);
        return root;
    }

    /** Rebuild the server card list from config.servers. */
    private void refreshServers() {
        if (serverListHost == null) return;
        serverListHost.removeAll();
        if (config.servers.isEmpty()) {
            JLabel empty = muted("No servers yet — click “+ Create Server” to make one.");
            empty.setBorder(new EmptyBorder(18, 4, 0, 0));
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            serverListHost.add(empty);
        } else {
            for (Config.Server s : config.servers) {
                serverListHost.add(serverCardRow(s));
                serverListHost.add(Box.createVerticalStrut(8));
            }
        }
        serverListHost.revalidate();
        serverListHost.repaint();
    }

    private JComponent serverCardRow(Config.Server s) {
        boolean running = serverHosts.containsKey(s.name) && serverHosts.get(s.name).isRunning();
        JPanel cardP = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                if (running) {
                    g2.setStroke(new BasicStroke(1.5f)); g2.setColor(GREEN);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        cardP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        String initial = (s.name == null || s.name.isBlank()) ? "S" : s.name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(makeLetterTile(initial, 40,
                running ? GREEN_DK : ACCENT)));
        tile.setPreferredSize(new Dimension(44, 44));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(s.name);
        name.setForeground(TEXT);
        name.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel meta = new JLabel("<html>" + cap(s.loader) + " " + s.version + "  ·  " + (s.ramMb / 1024) + " GB"
                + "  ·  <font color='#9AA0AA'>" + joinAddress(s) + "</font>"
                + (s.tunnel ? "  ·  <font color='#EF4444'>public (playit)</font>" : "")
                + (running ? "  ·  <font color='#4CAF50'>running</font>"
                           : "  ·  <font color='#9AA0AA'>stopped</font>") + "</html>");
        meta.setFont(font(DISPLAY_FAMILY, Font.PLAIN, 13));
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(Box.createVerticalStrut(2)); txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false);
        RoundButton go = new RoundButton(running ? "Stop" : "Start", running ? ACCENT : GREEN_DK);
        go.setFont(font(UI_FAMILY, Font.BOLD, 14));
        go.addActionListener(e -> {
            if (serverHosts.containsKey(s.name) && serverHosts.get(s.name).isRunning()) stopServer(s);
            else startServer(s);
        });
        JButton files = new JButton("Files");
        files.setContentAreaFilled(false); files.setBorderPainted(false); files.setFocusPainted(false);
        files.setForeground(MUTED);
        files.setFont(font(UI_FAMILY, Font.BOLD, 13));
        files.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        files.setToolTipText("Open this server's folder (server.properties, world, mods)");
        files.addActionListener(e -> openServerFolder(s));
        JButton gear = new JButton(new GlyphIcon("settings", 16));
        gear.setContentAreaFilled(false); gear.setBorderPainted(false); gear.setFocusPainted(false);
        gear.setForeground(MUTED);
        gear.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        gear.setToolTipText("Edit server");
        gear.addActionListener(e -> editServerDialog(s));
        btns.add(go); btns.add(files); btns.add(gear);
        cardP.add(btns, BorderLayout.EAST);

        cardP.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { openServerConsole(s); }
        });
        return cardP;
    }

    private static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private Path serverDir(Config.Server s) {
        String safe = s.name.replaceAll("[^a-zA-Z0-9-_ ]", "_").trim();
        return ROOT.resolve(Path.of("run", "server", safe.isEmpty() ? "server" : safe));
    }

    /** Native Windows Explorer "open" dialog. Returns the picked files, or empty if cancelled. */
    private File[] pickFilesNative(String title, boolean multi, String... exts) {
        FileDialog fd = new FileDialog(frame, title, FileDialog.LOAD);
        if (exts != null && exts.length > 0) {
            // NOTE: do NOT call fd.setFile("*.png;*.gif") — the native Windows dialog
            // treats that as a literal name pattern and hides every file (only folders show).
            // FilenameFilter is honoured on macOS/Linux and ignored on Windows, so on Windows
            // all files show and we validate the extension after the pick instead.
            final java.util.Set<String> set = new java.util.HashSet<>();
            for (String e : exts) set.add("." + e.toLowerCase());
            fd.setFilenameFilter((dir, name) -> {
                String n = name.toLowerCase();
                for (String s : set) if (n.endsWith(s)) return true;
                return false;
            });
        }
        fd.setMultipleMode(multi);
        fd.setVisible(true);
        File[] files = fd.getFiles();
        return files == null ? new File[0] : files;
    }

    /** Native Explorer open dialog for a single file. Returns null if cancelled. */
    private File pickFileNative(String title, String... exts) {
        File[] f = pickFilesNative(title, false, exts);
        return f.length == 0 ? null : f[0];
    }

    /**
     * Save a picked static image to dest as a real PNG. A .png source is copied byte-for-byte;
     * anything else (webp, jpg, bmp…) is re-encoded from the already-decoded image so Minecraft
     * — which only reads PNG — gets valid pixels, not raw bytes under a .png name.
     */
    private void writeStaticPng(File src, BufferedImage img, Path dest) throws java.io.IOException {
        if (src.getName().toLowerCase().endsWith(".png")) {
            Files.copy(src.toPath(), dest, StandardCopyOption.REPLACE_EXISTING);
        } else {
            ImageIO.write(img, "png", dest.toFile());
        }
    }

    /** Open an arbitrary folder (creating it first) in the system file manager. */
    private void openFolderPath(Path dir) {
        try {
            Files.createDirectories(dir);
            Desktop.getDesktop().open(dir.toFile());
        } catch (Exception ex) {
            info("Couldn't open that folder: " + ex.getMessage());
        }
    }

    /** Open a server's folder (server.properties, world, mods) in the system file manager. */
    private void openServerFolder(Config.Server s) {
        try {
            Path d = serverDir(s);
            Files.createDirectories(d);
            Desktop.getDesktop().open(d.toFile());
        } catch (Exception ex) {
            info("Couldn't open the server folder: " + ex.getMessage());
        }
    }

    private JTextArea logFor(String serverName) {
        return serverLogs.computeIfAbsent(serverName, k -> {
            JTextArea ta = new JTextArea();
            ta.setEditable(false);
            ta.setBackground(PANEL);
            ta.setForeground(TEXT);
            ta.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
            ta.setBorder(new EmptyBorder(8, 10, 8, 10));
            return ta;
        });
    }

    private void appendToLog(String serverName, String line) {
        JTextArea ta = logFor(serverName);
        ta.append(line + "\n");
        javax.swing.text.Document doc = ta.getDocument();
        int over = doc.getLength() - LOG_MAX_CHARS;
        if (over > 0) {
            try { doc.remove(0, over); } catch (javax.swing.text.BadLocationException ignored) { }
        }
        ta.setCaretPosition(ta.getDocument().getLength());
        if (line.contains("== Server stopped ==")) {
            SwingUtilities.invokeLater(() -> {
                if (serverName.equals(openServerName)) serverStartBtn.setText("Start");
                refreshServers();
            });
        }
    }

    /** Agree to the Minecraft EULA once (required to host). */
    private boolean ensureEula() {
        if (config.eulaAccepted) return true;
        int r = JOptionPane.showConfirmDialog(frame,
                "Running a server means you agree to the Minecraft EULA (minecraft.net/eula).\nAgree and continue?",
                "Minecraft EULA", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (r == JOptionPane.YES_OPTION) { config.eulaAccepted = true; config.save(); return true; }
        return false;
    }

    private void startServer(Config.Server s) {
        if (!ensureEula()) return;
        ServerHost existing = serverHosts.get(s.name);
        if (existing != null && existing.isRunning()) { openServerConsole(s); return; }
        ServerHost host = new ServerHost();
        serverHosts.put(s.name, host);
        logFor(s.name).setText("");
        Path dir = serverDir(s);
        openServerConsole(s);
        serverStartBtn.setText("Stop");
        new Thread(() -> {
            try {
                host.start(s.version, s.loader, s.ramMb, s.port, s.bindIp, s.tunnel, dir,
                        line -> SwingUtilities.invokeLater(() -> appendToLog(s.name, line)));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> appendToLog(s.name, "!! " + ex.getMessage()));
            }
        }, "server-start-" + s.name).start();
        SwingUtilities.invokeLater(this::refreshServers);
    }

    private void stopServer(Config.Server s) {
        ServerHost h = serverHosts.get(s.name);
        if (h != null) h.stop();
        if (s.name.equals(openServerName) && serverStartBtn != null) serverStartBtn.setText("Start");
        refreshServers();
    }

    private void toggleOpenServer() {
        if (openServerName == null) return;
        Config.Server s = findServer(openServerName);
        if (s == null) return;
        ServerHost h = serverHosts.get(s.name);
        if (h != null && h.isRunning()) stopServer(s);
        else startServer(s);
    }

    /** The address friends on this network type in to join: LAN IP, plus the port if it isn't the default. */
    private static String joinAddress(Config.Server s) {
        String ip = (s.bindIp != null && !s.bindIp.isBlank()) ? s.bindIp.trim() : ServerHost.localIp();
        return s.port == 25565 ? ip : ip + ":" + s.port;
    }

    private void openServerConsole(Config.Server s) {
        openServerName = s.name;
        serverTitleLabel.setText(s.name + "  —  " + cap(s.loader) + " " + s.version + "  —  join " + joinAddress(s));
        serverConsoleScroll.setViewportView(logFor(s.name));
        boolean running = serverHosts.containsKey(s.name) && serverHosts.get(s.name).isRunning();
        serverStartBtn.setText(running ? "Stop" : "Start");
        serverCardLayout.show(serverCards, "console");
    }

    private Config.Server findServer(String name) {
        for (Config.Server s : config.servers) if (s.name.equals(name)) return s;
        return null;
    }

    private void createServerDialog() { serverDialog(null); }
    private void editServerDialog(Config.Server s) { serverDialog(s); }

    private void serverDialog(Config.Server existing) {
        boolean isNew = existing == null;
        JTextField nameF = new JTextField(isNew ? "" : existing.name, 18);
        JComboBox<String> verF = new JComboBox<>(new String[]{"26.3"});
        verF.setEnabled(false);   // Reality Client only hosts 26.3 servers
        JComboBox<String> loadF = new JComboBox<>(new String[]{"fabric", "vanilla"});
        int startGb = isNew ? 4 : Math.max(1, existing.ramMb / 1024);
        JSlider ramF = new JSlider(1, 16, startGb);
        JLabel ramL = muted(startGb + " GB");
        ramF.addChangeListener(e -> ramL.setText(ramF.getValue() + " GB"));
        JTextField portF = new JTextField(isNew ? "25565" : String.valueOf(existing.port), 6);
        JTextField ipF = new JTextField(isNew ? "" : existing.bindIp, 14);
        JCheckBox tunnelF = new JCheckBox("Make public worldwide (playit.gg tunnel)", !isNew && existing.tunnel);
        if (!isNew) loadF.setSelectedItem(existing.loader);

        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.add(new JLabel("Server name")); form.add(nameF);
        form.add(new JLabel("Version (servers run 26.3 only)")); form.add(verF);
        form.add(new JLabel("Loader (fabric supports mods)")); form.add(loadF);
        JPanel ramRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        ramRow.add(new JLabel("RAM")); ramRow.add(ramF); ramRow.add(ramL);
        form.add(ramRow);
        form.add(new JLabel("Port")); form.add(portF);
        form.add(new JLabel("Bind IP (blank = all networks — the usual choice)")); form.add(ipF);
        form.add(tunnelF);

        if (isNew) {
            int r = JOptionPane.showConfirmDialog(frame, form, "Create Server",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (r != JOptionPane.OK_OPTION) return;
        } else {
            Object[] opts = {"Save", "Delete", "Cancel"};
            int r = JOptionPane.showOptionDialog(frame, form, "Edit Server",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, opts, "Save");
            if (r == 2 || r == JOptionPane.CLOSED_OPTION) return;
            if (r == 1) {
                if (JOptionPane.showConfirmDialog(frame,
                        "Delete server \"" + existing.name + "\"? (Its files on disk are kept.)",
                        "Delete server", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
                ServerHost h = serverHosts.get(existing.name);
                if (h != null) h.stop();
                config.servers.remove(existing);
                config.save();
                refreshServers();
                return;
            }
        }
        String nm = nameF.getText().trim();
        if (nm.isEmpty()) { info("Give the server a name."); return; }
        String ver = "26.3";   // servers are always 26.3
        String loader = String.valueOf(loadF.getSelectedItem());
        int ram = ramF.getValue() * 1024;
        int port = 25565;
        try { port = Integer.parseInt(portF.getText().trim()); } catch (Exception ignore) { }
        if (port < 1 || port > 65535) { info("Port must be between 1 and 65535."); return; }
        String bindIp = ipF.getText().trim();
        if (isNew) {
            if (findServer(nm) != null) { info("A server named \"" + nm + "\" already exists."); return; }
            Config.Server ns = new Config.Server(nm, ver, loader, ram);
            ns.port = port; ns.bindIp = bindIp; ns.tunnel = tunnelF.isSelected();
            config.servers.add(ns);
        } else {
            existing.name = nm; existing.version = ver; existing.loader = loader; existing.ramMb = ram;
            existing.port = port; existing.bindIp = bindIp; existing.tunnel = tunnelF.isSelected();
        }
        config.save();
        refreshServers();
    }

    // ========================================================= CONTENT tabs
    //  Shaders, Texture Packs, Worlds and Logs — each works on the active
    //  profile's game folder (run/<gameDir>/{shaderpacks,resourcepacks,saves,logs}).

    /** The active profile's game directory (where mods/worlds/packs/logs live). */
    private Path gameDir() { return ROOT.resolve(config.selected().gameDir); }

    /** Open one of the active profile's sub-folders in the system file manager. */
    private void openSub(String sub) {
        try {
            Path d = gameDir().resolve(sub);
            Files.createDirectories(d);
            Desktop.getDesktop().open(d.toFile());
        } catch (Exception ex) {
            info("Couldn't open folder: " + ex.getMessage());
        }
    }

    // -------------------------------------- shared helper: copy pack archives

    private void copyPacks(File[] files, String sub) {
        try {
            Path dir = gameDir().resolve(sub);
            Files.createDirectories(dir);
            int n = 0;
            for (File f : files) {
                if (!f.getName().toLowerCase().endsWith(".zip")) continue;
                Files.copy(f.toPath(), dir.resolve(f.getName()), StandardCopyOption.REPLACE_EXISTING);
                System.out.println("added to " + sub + ": " + f.getName());
                n++;
            }
            if (n == 0) info("Those weren't .zip files — add a pack archive.");
        } catch (Exception ex) {
            info("Couldn't add pack: " + ex.getMessage());
        }
    }

    // ----------------------------------------------------------- Worlds tab

    private JComponent buildWorldsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        worldHeading = heading("Worlds", "Single-player worlds in this profile.");

        JPanel controls = new JPanel(new BorderLayout(10, 0));
        controls.setOpaque(false);
        controls.setBorder(new EmptyBorder(10, 0, 4, 0));
        JPanel wleft = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        wleft.setOpaque(false);
        wleft.add(muted("Profile"));
        worldProfileBox = makeProfileBox(this::refreshWorlds);
        wleft.add(worldProfileBox);
        controls.add(wleft, BorderLayout.WEST);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        toolbar.setOpaque(false);
        JButton open = smallButton("Open folder");
        JButton refreshB = smallButton("Refresh");
        open.addActionListener(e -> openSub("saves"));
        refreshB.addActionListener(e -> refreshWorlds());
        toolbar.add(open); toolbar.add(refreshB);
        controls.add(toolbar, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(worldHeading, BorderLayout.NORTH);
        north.add(controls, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        worldListHost = new JPanel();
        worldListHost.setOpaque(false);
        worldListHost.setLayout(new BoxLayout(worldListHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(worldListHost);
        sc.setOpaque(false); sc.getViewport().setOpaque(false); sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);
        return root;
    }

    private void refreshWorlds() {
        if (worldListHost == null) return;
        if (worldProfileBox != null) fillProfileBox(worldProfileBox);
        Config.Profile p = config.selected();
        worldHeading.setText("<html><b style='font-size:20px'>Worlds</b> &nbsp; "
                + "<font color='#9AA0AA' style='font-size:13px'>" + p.name + " · saves folder</font></html>");
        worldListHost.removeAll();
        Path dir = gameDir().resolve("saves");
        List<Path> worlds = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isDirectory)
                 .filter(x -> !x.getFileName().toString().startsWith("."))
                 .sorted((a, b) -> Long.compare(modMs(b), modMs(a)))
                 .forEach(worlds::add);
            } catch (Exception ignored) { }
        }
        if (worlds.isEmpty()) {
            JLabel e = muted("No worlds yet — create one in-game and it'll show up here.");
            e.setAlignmentX(Component.LEFT_ALIGNMENT);
            e.setBorder(new EmptyBorder(14, 4, 0, 0));
            worldListHost.add(e);
        } else {
            for (Path w : worlds) {
                worldListHost.add(worldRow(w));
                worldListHost.add(Box.createVerticalStrut(8));
            }
        }
        worldListHost.revalidate();
        worldListHost.repaint();
    }

    private JComponent worldRow(Path world) {
        String name = world.getFileName().toString();
        Path levelDat = world.resolve("level.dat");
        Path forTime = Files.exists(levelDat) ? levelDat : world;

        JPanel cardP = roundCard(false);
        cardP.setLayout(new BorderLayout(14, 0));
        cardP.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 70));

        String initial = name.isBlank() ? "W" : name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(makeLetterTile(initial, 40, GREEN_DK)));
        tile.setPreferredSize(new Dimension(44, 44));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel nameL = new JLabel(name);
        nameL.setForeground(TEXT);
        nameL.setFont(font(DISPLAY_FAMILY, Font.BOLD, 16));
        nameL.setAlignmentX(Component.LEFT_ALIGNMENT);
        final String played = ago(forTime);
        JLabel meta = muted("Last played " + played + "  ·  …");
        meta.setFont(font(DISPLAY_FAMILY, Font.PLAIN, 13));
        meta.setAlignmentX(Component.LEFT_ALIGNMENT);
        // dirSize walks the whole world recursively — do it off the UI thread so big
        // worlds don't freeze the Worlds tab, then fill in the size when ready.
        new Thread(() -> {
            String size = humanSize(dirSize(world));
            SwingUtilities.invokeLater(() -> meta.setText("Last played " + played + "  ·  " + size));
        }, "world-size").start();
        txt.add(nameL); txt.add(Box.createVerticalStrut(2)); txt.add(meta);
        cardP.add(txt, BorderLayout.CENTER);

        JButton open = smallButton("Open");
        open.addActionListener(e -> {
            try { Desktop.getDesktop().open(world.toFile()); }
            catch (Exception ex) { info("Couldn't open folder: " + ex.getMessage()); }
        });
        JButton delete = smallButton("Delete");
        delete.addActionListener(e -> {
            int r = JOptionPane.showConfirmDialog(frame,
                    "Permanently delete the world \"" + name + "\"?\nThis cannot be undone.",
                    "Delete world", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) return;
            try { deleteRecursively(world); } catch (Exception ex) { info("Couldn't delete: " + ex.getMessage()); }
            refreshWorlds();
        });
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btns.setOpaque(false); btns.add(open); btns.add(delete);
        cardP.add(btns, BorderLayout.EAST);
        return cardP;
    }

    // ------------------------------------------------------------- Logs tab

    private JComponent buildLogsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        logHeading = heading("Logs", "Game logs for the active profile.");

        JPanel controls = new JPanel(new BorderLayout(10, 0));
        controls.setOpaque(false);
        controls.setBorder(new EmptyBorder(10, 0, 4, 0));
        JPanel lleft = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        lleft.setOpaque(false);
        lleft.add(muted("Profile"));
        logProfileBox = makeProfileBox(this::refreshLogs);
        lleft.add(logProfileBox);
        controls.add(lleft, BorderLayout.WEST);
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        toolbar.setOpaque(false);
        JButton open = smallButton("Open folder");
        JButton refreshB = smallButton("Refresh");
        open.addActionListener(e -> openSub("logs"));
        refreshB.addActionListener(e -> refreshLogs());
        toolbar.add(open); toolbar.add(refreshB);
        controls.add(toolbar, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(logHeading, BorderLayout.NORTH);
        north.add(controls, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        logListHost = new JPanel();
        logListHost.setOpaque(false);
        logListHost.setLayout(new BoxLayout(logListHost, BoxLayout.Y_AXIS));
        JScrollPane listScroll = new JScrollPane(logListHost);
        listScroll.setBorder(BorderFactory.createLineBorder(LINE));
        listScroll.getViewport().setBackground(PANEL);
        listScroll.getVerticalScrollBar().setUnitIncrement(16);
        listScroll.setPreferredSize(new Dimension(230, 10));

        logView = new JTextArea();
        logView.setEditable(false);
        logView.setBackground(PANEL);
        logView.setForeground(TEXT);
        logView.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        logView.setBorder(new EmptyBorder(8, 10, 8, 10));
        logViewScroll = new JScrollPane(logView);
        logViewScroll.setBorder(BorderFactory.createLineBorder(LINE));
        logViewScroll.getViewport().setBackground(PANEL);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, logViewScroll);
        split.setDividerLocation(230);
        split.setBorder(null);
        split.setOpaque(false);
        root.add(split, BorderLayout.CENTER);
        return root;
    }

    private void refreshLogs() {
        if (logListHost == null) return;
        if (logProfileBox != null) fillProfileBox(logProfileBox);
        Config.Profile p = config.selected();
        logHeading.setText("<html><b style='font-size:20px'>Logs</b> &nbsp; "
                + "<font color='#9AA0AA' style='font-size:13px'>" + p.name + " · logs folder</font></html>");
        logListHost.removeAll();
        Path dir = gameDir().resolve("logs");
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isRegularFile)
                 .filter(f -> { String n = f.getFileName().toString().toLowerCase();
                                return n.endsWith(".log") || n.endsWith(".log.gz") || n.endsWith(".txt"); })
                 .forEach(files::add);
            } catch (Exception ignored) { }
        }
        // latest.log pinned to the top, then newest-modified first
        files.sort((a, b) -> {
            boolean la = a.getFileName().toString().equalsIgnoreCase("latest.log");
            boolean lb = b.getFileName().toString().equalsIgnoreCase("latest.log");
            if (la != lb) return la ? -1 : 1;
            return Long.compare(modMs(b), modMs(a));
        });
        if (files.isEmpty()) {
            JLabel e = muted("No logs");
            e.setAlignmentX(Component.LEFT_ALIGNMENT);
            e.setBorder(new EmptyBorder(14, 8, 0, 0));
            logListHost.add(e);
            logView.setText("No logs yet — launch this profile to generate logs.\n");
        } else {
            for (Path f : files) logListHost.add(logRow(f));
            loadLog(files.get(0));
        }
        logListHost.revalidate();
        logListHost.repaint();
    }

    /** A clickable log-file row; clicking loads it into the viewer on the right. */
    private JComponent logRow(Path f) {
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(SEL);
        card.setBorder(new EmptyBorder(9, 12, 9, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(f.getFileName().toString());
        name.setForeground(TEXT);
        name.setFont(font(UI_FAMILY, Font.BOLD, 13));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel size = muted(humanSize(dirSize(f)));
        size.setFont(font(UI_FAMILY, Font.PLAIN, 11));
        size.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name); txt.add(size);
        card.add(txt, BorderLayout.CENTER);

        card.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { loadLog(f); }
            public void mouseEntered(java.awt.event.MouseEvent e) { card.setBackground(SELHOVER); }
            public void mouseExited(java.awt.event.MouseEvent e) { card.setBackground(SEL); }
        });

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(3, 3, 3, 3));
        wrap.add(card, BorderLayout.CENTER);
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrap;
    }

    /** Read a log file (gzip-aware) into the viewer, showing the tail if it's huge. */
    private void loadLog(Path f) {
        if (logView == null) return;
        logView.setText("Loading " + f.getFileName() + "…");
        new Thread(() -> {
            String content;
            try {
                byte[] raw;
                if (f.getFileName().toString().toLowerCase().endsWith(".gz")) {
                    try (java.util.zip.GZIPInputStream in =
                                 new java.util.zip.GZIPInputStream(Files.newInputStream(f))) {
                        raw = in.readAllBytes();
                    }
                } else {
                    raw = Files.readAllBytes(f);
                }
                content = new String(raw, StandardCharsets.UTF_8);
                int cap = 500_000;
                if (content.length() > cap) {
                    content = "… (showing the last " + (cap / 1000) + " KB of "
                            + humanSize(raw.length) + ") …\n\n" + content.substring(content.length() - cap);
                }
            } catch (Exception ex) {
                content = "Couldn't read " + f.getFileName() + ": " + ex.getMessage();
            }
            final String c = content;
            SwingUtilities.invokeLater(() -> {
                logView.setText(c);
                logView.setCaretPosition(logView.getDocument().getLength());  // jump to newest lines
            });
        }, "load-log").start();
    }

    // -------------------------------------------------- content tab helpers

    /** A rounded PANEL-coloured card background (shared by pack/world rows). */
    private JPanel roundCard(boolean highlight) {
        JPanel cardP = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                if (highlight) {
                    g2.setStroke(new BasicStroke(1.5f)); g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
                }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        return cardP;
    }

    private static long modMs(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (Exception e) { return 0; }
    }

    private static String ago(Path p) {
        long t = modMs(p);
        if (t <= 0) return "unknown";
        return new java.text.SimpleDateFormat("MMM d, yyyy").format(new java.util.Date(t));
    }

    private static String humanSize(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format("%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format("%.1f MB", m);
        return String.format("%.2f GB", m / 1024.0);
    }

    private static long dirSize(Path p) {
        try {
            if (Files.isRegularFile(p)) return Files.size(p);
            try (Stream<Path> s = Files.walk(p)) {
                return s.filter(Files::isRegularFile).mapToLong(f -> {
                    try { return Files.size(f); } catch (Exception e) { return 0L; }
                }).sum();
            }
        } catch (Exception e) { return 0L; }
    }

    private static void deleteRecursively(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(x -> {
                try { Files.deleteIfExists(x); } catch (Exception ignored) { }
            });
        }
    }

    // ============================================================ WARDROBE tab

    private JComponent buildWardrobeTab() {
        JPanel root = new JPanel();
        root.setOpaque(false);
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.add(heading("Wardrobe", "Your skin, cape and cosmetics."));
        root.add(Box.createVerticalStrut(14));

        // ---- Skin ----
        root.add(heading("Skin", "Shown as your launcher avatar."));
        JPanel skinRow = row();
        skinRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        settingsSkinPreview = new JLabel();
        settingsSkinPreview.setPreferredSize(new Dimension(56, 56));
        JButton pick = smallButton("Choose PNG…");
        JButton clear = smallButton("Clear");
        pick.addActionListener(e -> chooseSkin());
        clear.addActionListener(e -> { config.skinPath = ""; config.save(); refreshAvatar(); });
        skinRow.add(settingsSkinPreview); skinRow.add(pick); skinRow.add(clear);
        root.add(skinRow);
        JLabel skinNote = muted("<html>The skin shows as your launcher avatar. Your real in-game skin "
                + "comes from your Microsoft account.</html>");
        skinNote.setAlignmentX(Component.LEFT_ALIGNMENT);
        root.add(skinNote);

        // ---- Reality skin (in-game custom skin, PNG or animated GIF) ----
        root.add(Box.createVerticalStrut(18));
        root.add(heading("Reality skin", "A custom in-game skin only Reality Client players can see."));
        JPanel rsRow = row();
        rsRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        JLabel rsStatus = muted(realitySkinIsSet() ? "set" : "none");
        JButton rsSet = smallButton("Set skin (PNG/GIF)…");
        rsSet.addActionListener(e -> { setRealitySkin(); rsStatus.setText(realitySkinIsSet() ? "set" : "none"); });
        JButton rsClear = smallButton("Remove");
        rsClear.addActionListener(e -> { clearRealitySkin(); rsStatus.setText(realitySkinIsSet() ? "set" : "none"); });
        rsRow.add(rsSet); rsRow.add(rsClear); rsRow.add(rsStatus);
        root.add(rsRow);
        root.add(muted("A 64×64 PNG skin, or an animated GIF, shown on your character to other Reality Client players. Rejoin the server to apply."));

        // ---- Cape ----
        root.add(Box.createVerticalStrut(18));
        root.add(heading("Cape", "A custom cape only Reality Client players can see."));
        JPanel capeRow = row();
        capeRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        JLabel capePreview = new JLabel();
        capePreview.setPreferredSize(new Dimension(44, 70));
        JLabel capeStatus = muted(capeIsSet() ? "set" : "none");
        Runnable refreshCape = () -> {
            capePreview.setIcon(capePreviewIcon(44, 70));
            capeStatus.setText(capeIsSet() ? "set" : "none");
        };
        refreshCape.run();
        JButton capeSet = smallButton("Set cape image…");
        capeSet.addActionListener(e -> { setCapeImage(); applyCapeEnabled(config.capeEnabled); refreshCape.run(); });
        JButton capeClear = smallButton("Remove");
        capeClear.addActionListener(e -> { clearCapeImage(); refreshCape.run(); });
        capeRow.add(capePreview); capeRow.add(capeSet); capeRow.add(capeClear); capeRow.add(capeStatus);
        root.add(capeRow);
        root.add(muted("A 64×32 PNG or animated GIF, shown to other Reality Client players. Rejoin the server to apply."));

        // Toggle: use the custom Reality cape, or fall back to your official Minecraft cape.
        JCheckBox capeToggle = new JCheckBox("Use my custom Reality cape (PNG/GIF)", config.capeEnabled);
        capeToggle.setOpaque(false);
        capeToggle.setForeground(TEXT);
        capeToggle.setAlignmentX(Component.LEFT_ALIGNMENT);
        capeToggle.addActionListener(e -> {
            config.capeEnabled = capeToggle.isSelected();
            config.save();
            applyCapeEnabled(config.capeEnabled);
            refreshCape.run();
        });
        root.add(capeToggle);
        root.add(muted("Off = your official Minecraft cape shows instead. On = your custom PNG/GIF cape. Rejoin to apply."));

        refreshAvatar();   // fill the skin preview

        JScrollPane sp = new JScrollPane(root);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    /** Preview of the active profile's cape — the cape's back panel, or a placeholder tile. */
    private ImageIcon capePreviewIcon(int w, int h) {
        try {
            Config.Profile p = config.selected();
            Path f = null;
            for (Path cand : new Path[]{capeGifFile(p), capeFile(p), capeOff(capeGifFile(p)), capeOff(capeFile(p))}) {
                if (Files.exists(cand)) { f = cand; break; }
            }
            if (f != null && Files.exists(f)) {
                java.awt.image.BufferedImage img = ImageIO.read(f.toFile());
                if (img != null) {
                    double sx = img.getWidth() / 64.0, sy = img.getHeight() / 32.0;
                    int cx = (int) Math.round(1 * sx), cy = (int) Math.round(1 * sy);
                    int cw = Math.max(1, Math.min((int) Math.round(10 * sx), img.getWidth() - cx));
                    int ch = Math.max(1, Math.min((int) Math.round(16 * sy), img.getHeight() - cy));
                    java.awt.image.BufferedImage back = img.getSubimage(cx, cy, cw, ch);
                    java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = out.createGraphics();
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                    g.drawImage(back, 0, 0, w, h, null);
                    g.dispose();
                    return new ImageIcon(out);
                }
            }
        } catch (Exception ignored) { }
        return placeholderIcon(Math.min(w, h));
    }

    // ============================================================ SETTINGS tab

    private JComponent buildSettingsTab() {
        JPanel root = new JPanel();
        root.setOpaque(false);
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.add(heading("Settings", "Saved to run/launcher.json."));
        root.add(Box.createVerticalStrut(12));

        // ---- Microsoft accounts (multiple) ----
        root.add(heading("Accounts", "Sign in with one or more Microsoft accounts and switch between them."));
        JPanel accRow = row();
        accRow.add(muted("Active"));
        accountBox = new JComboBox<>();
        accountBox.setPreferredSize(new Dimension(180, 32));
        accountBox.addActionListener(e -> {
            if (updatingAccounts) return;
            String sel = (String) accountBox.getSelectedItem();
            if (sel != null && !sel.equals(config.activeAccount)) {
                config.activeAccount = sel; config.save(); refreshAccount();
            }
        });
        signInOutButton = smallButton("Add account");
        signInOutButton.addActionListener(e -> onSignIn());
        JButton removeAcc = smallButton("Remove");
        removeAcc.addActionListener(e -> onSignOut());
        accRow.add(accountBox);
        accRow.add(signInOutButton);
        accRow.add(removeAcc);
        root.add(accRow);
        root.add(Box.createVerticalStrut(16));
        refreshAccount();

        // snapshots
        JPanel snapRow = row();
        JCheckBox snap = new JCheckBox("Show snapshot versions in dropdowns", config.showSnapshots);
        snap.setOpaque(false);
        snap.setForeground(TEXT);
        snap.addActionListener(e -> { config.showSnapshots = snap.isSelected(); config.save(); });
        snapRow.add(snap);
        root.add(snapRow);

        // (Skin + Cape moved to the Wardrobe tab.)

        // ---- Main-menu background ----
        root.add(Box.createVerticalStrut(12));
        root.add(heading("Main-menu background", "An image shown behind the Home screen."));
        JPanel bgRow = row();
        JButton bgPick = smallButton("Choose image…");
        JButton bgClear = smallButton("Clear");
        JLabel bgState = muted(config.menuBackground == null || config.menuBackground.isBlank()
                ? "None" : new File(config.menuBackground).getName());
        bgPick.addActionListener(e -> {
            File f = pickFileNative("Pick a main-menu background (PNG / JPG / WebP)", "png", "jpg", "jpeg", "gif", "bmp", "webp");
            if (f != null) {
                String path = f.getAbsolutePath();
                bannerCache.remove(path); bannerMisses.remove(path);
                config.menuBackground = path; config.save();
                bgState.setText(f.getName());
                if (homeRoot != null) homeRoot.repaint();
            }
        });
        bgClear.addActionListener(e -> {
            config.menuBackground = ""; config.save();
            bgState.setText("None");
            if (homeRoot != null) homeRoot.repaint();
        });
        bgRow.add(bgPick);
        bgRow.add(bgClear);
        bgRow.add(bgState);
        root.add(bgRow);

        // ---- Launcher preferences ----
        root.add(Box.createVerticalStrut(16));
        root.add(heading("Launcher", "How Reality Client runs your game."));

        // Default RAM for new profiles
        JPanel ramRow = row();
        ramRow.add(muted("Default RAM (new profiles)"));
        int gb = Math.max(1, config.defaultRamMb / 1024);
        JSlider ramSl = new JSlider(1, 16, gb);
        ramSl.setOpaque(false);
        ramSl.setPreferredSize(new Dimension(180, 28));
        JLabel ramLbl = muted(gb + " GB");
        ramSl.addChangeListener(e -> {
            ramLbl.setText(ramSl.getValue() + " GB");
            if (!ramSl.getValueIsAdjusting()) { config.defaultRamMb = ramSl.getValue() * 1024; config.save(); }
        });
        ramRow.add(ramSl); ramRow.add(ramLbl);
        root.add(ramRow);

        // Java override
        JPanel javaRow = row();
        javaRow.add(muted("Java"));
        JTextField javaField = new JTextField(config.javaPath, 24);
        javaField.setMaximumSize(new Dimension(320, 30));
        javaField.putClientProperty("JTextField.placeholderText", "Bundled JDK (leave empty)");
        javaField.addFocusListener(new java.awt.event.FocusAdapter() {
            public void focusLost(java.awt.event.FocusEvent e) {
                config.javaPath = javaField.getText().trim(); config.save();
                Launcher.javaOverride = config.javaPath;
            }
        });
        JButton javaBrowse = smallButton("Browse…");
        javaBrowse.addActionListener(e -> {
            File f = pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f == null) return;
            config.javaPath = f.getAbsolutePath();
            javaField.setText(config.javaPath); config.save();
            Launcher.javaOverride = config.javaPath;
        });
        javaRow.add(javaField); javaRow.add(javaBrowse);
        root.add(javaRow);
        root.add(muted("Leave empty to use the JDK bundled with Reality Client."));

        // Per-version Java: a different JDK for specific Minecraft versions.
        JPanel perVerRow = row();
        JButton perVerBtn = smallButton("Per-version Java…");
        perVerBtn.addActionListener(e -> perVersionJavaDialog());
        perVerRow.add(perVerBtn);
        root.add(perVerRow);
        root.add(muted("Point specific versions at their own JDK (e.g. old versions on JDK 21). Beaten by a profile's own Java."));

        // Accent colour
        root.add(Box.createVerticalStrut(8));
        JPanel accentRow = row();
        accentRow.add(muted("Accent colour"));
        for (java.util.Map.Entry<String, Integer> e : ACCENTS.entrySet()) accentRow.add(accentSwatch(e.getKey(), e.getValue()));
        root.add(accentRow);
        root.add(muted("Restart the launcher to apply the new colour."));

        // Pixel-Art theme
        root.add(Box.createVerticalStrut(8));
        JPanel pixRow = row();
        JCheckBox pixCb = new JCheckBox("Pixel-Art theme (Minecraft-style font)", "pixel".equalsIgnoreCase(config.theme));
        pixCb.setOpaque(false); pixCb.setForeground(TEXT);
        pixCb.addActionListener(e -> {
            config.theme = pixCb.isSelected() ? "pixel" : "default";
            config.save();
            info("Pixel-Art theme " + (pixCb.isSelected() ? "on" : "off")
                    + " — restart Reality Client to apply.\n\nTip: drop a pixel font (.ttf) into "
                    + "reality-content/fonts/ for the full look; otherwise the closest installed font is used.");
        });
        pixRow.add(pixCb);
        root.add(pixRow);

        // Behaviour
        root.add(Box.createVerticalStrut(8));
        JPanel askRow = row();
        JCheckBox askCb = new JCheckBox("Ask which account to play as each time (you have multiple)", config.askAccountOnPlay);
        askCb.setOpaque(false); askCb.setForeground(TEXT);
        askCb.addActionListener(e -> { config.askAccountOnPlay = askCb.isSelected(); config.save(); });
        askRow.add(askCb);
        root.add(askRow);

        JPanel minRow = row();
        JCheckBox minCb = new JCheckBox("Minimise the launcher when a game starts", config.minimizeOnPlay);
        minCb.setOpaque(false); minCb.setForeground(TEXT);
        minCb.addActionListener(e -> { config.minimizeOnPlay = minCb.isSelected(); config.save(); });
        minRow.add(minCb);
        root.add(minRow);

        JPanel dataRow = row();
        dataRow.add(muted("Data folder"));
        JButton openData = smallButton("Open run folder");
        openData.addActionListener(e -> {
            try { Files.createDirectories(ROOT); Desktop.getDesktop().open(ROOT.toFile()); }
            catch (Exception ex) { info("Couldn't open folder: " + ex.getMessage()); }
        });
        dataRow.add(openData);
        root.add(dataRow);

        root.add(Box.createVerticalStrut(10));

        JScrollPane sp = new JScrollPane(root);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    /** A small clickable accent-colour swatch; picking one saves it (applies on restart). */
    private JButton accentSwatch(String name, int rgb) {
        RoundButton b = new RoundButton("", new Color(rgb));
        b.setPreferredSize(new Dimension(34, 24));
        b.setToolTipText(name);
        b.addActionListener(e -> {
            config.accentColor = String.format("%06X", rgb & 0xFFFFFF);
            config.save();
            info("Accent set to " + name + " — restart Reality Client to apply.");
        });
        return b;
    }

    private void chooseSkin() {
        File f = pickFileNative("Pick a skin (PNG)", "png");
        if (f == null) return;
        config.skinPath = f.getAbsolutePath();
        config.save();
        refreshAvatar();
    }

    private void refreshAvatar() {
        loadAccountHeads();   // account's MC head (or custom skin) on hero/pill/sidebar
        if (settingsSkinPreview != null) {
            settingsSkinPreview.setIcon(makeAvatar(config.skinPath, 48));
            if (settingsSkinPreview.getIcon() == null) settingsSkinPreview.setText("—");
            else settingsSkinPreview.setText("");
            settingsSkinPreview.setForeground(MUTED);
        }
    }

    /** Loads a skin PNG; if it's a 64x* Minecraft skin, crops the face, else scales the whole image. */
    private ImageIcon makeAvatar(String path, int size) {
        if (path == null || path.isBlank()) return null;
        try {
            BufferedImage img = ImageIO.read(new File(path));
            if (img == null) return null;
            BufferedImage src = img;
            if (img.getWidth() >= 64 && img.getHeight() >= 32) {
                int u = img.getWidth() / 64;          // skin scale unit
                src = img.getSubimage(8 * u, 8 * u, 8 * u, 8 * u); // the face
            }
            Image scaled = src.getScaledInstance(size, size, Image.SCALE_FAST);
            return new ImageIcon(scaled);
        } catch (Exception e) {
            return null;
        }
    }

    // =============================================================== shared

    private static final Path VERSION_CACHE = Path.of("run", "version-cache.txt");

    private void loadVersions() {
        // Instant: seed from the on-disk cache so version dropdowns populate at once (and offline).
        try {
            if (Files.exists(VERSION_CACHE)) {
                List<String> cached = Files.readAllLines(VERSION_CACHE);
                if (!cached.isEmpty()) {
                    synchronized (onlineCache) { onlineCache.clear(); onlineCache.addAll(cached); }
                }
            }
        } catch (Exception ignored) { }
        // Background: refresh from Mojang, update the list, and rewrite the cache for next time.
        new Thread(() -> {
            try {
                List<String> v = Launcher.onlineVersions(true); // fetch all once; filter later
                synchronized (onlineCache) { onlineCache.clear(); onlineCache.addAll(v); }
                try { Files.createDirectories(VERSION_CACHE.getParent()); Files.write(VERSION_CACHE, v); }
                catch (Exception ignored) { }
                System.out.println("version list ready (" + v.size() + " versions)");
            } catch (Exception ex) {
                System.out.println("(offline? using cached version list: " + ex.getMessage() + ")");
            }
        }, "load-versions").start();
    }

    private static final String VER_HDR = "──  ";   // prefix marking a non-selectable category header

    private static boolean isSnapshotVer(String v) {
        return v.contains("w") || v.contains("-pre") || v.contains("-rc")
                || v.contains("snapshot") || v.contains("experimental");
    }

    /**
     * Fills a version combo grouped into categories (Installed / Vanilla releases / Snapshots)
     * with styled, non-selectable header rows. Keeps the box editable so a custom version can
     * still be typed. Returns the first real (selectable) version, for a sensible default.
     */
    private String fillVersionBox(JComboBox<String> box) {
        box.removeAllItems();
        java.util.List<String> installed = Launcher.installedVersions().stream()
                .sorted(LauncherGui::versionCompare).toList();
        java.util.List<String> releases = new ArrayList<>(), snaps = new ArrayList<>();
        synchronized (onlineCache) {
            for (String v : onlineCache) {
                if (installed.contains(v)) continue;
                if (isSnapshotVer(v)) snaps.add(v); else releases.add(v);
            }
        }
        releases.sort(LauncherGui::versionCompare);
        snaps.sort(LauncherGui::versionCompare);
        String firstReal = null;
        if (!installed.isEmpty()) {
            box.addItem(VER_HDR + "Installed / Custom");
            for (String v : installed) { box.addItem(v); if (firstReal == null) firstReal = v; }
        }
        box.addItem(VER_HDR + "Vanilla — Releases");
        for (String v : releases) { box.addItem(v); if (firstReal == null) firstReal = v; }
        if (config.showSnapshots && !snaps.isEmpty()) {
            box.addItem(VER_HDR + "Snapshots");
            for (String v : snaps) box.addItem(v);
        }
        // headers render muted + bold; selecting one jumps to the next real version
        box.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                Component c = super.getListCellRendererComponent(list, value, index, false, false);
                String s = String.valueOf(value);
                if (s.startsWith(VER_HDR)) {
                    setText(s.substring(VER_HDR.length()).toUpperCase());
                    setForeground(MUTED);
                    setFont(getFont().deriveFont(Font.BOLD, getFont().getSize() - 1f));
                } else if (selected) { setBackground(SEL); setForeground(TEXT); }
                return c;
            }
        });
        box.addActionListener(ev -> {
            Object sel = box.getSelectedItem();
            if (sel instanceof String s && s.startsWith(VER_HDR)) {
                int i = box.getSelectedIndex();
                for (int j = i + 1; j < box.getItemCount(); j++)
                    if (!box.getItemAt(j).startsWith(VER_HDR)) { box.setSelectedIndex(j); return; }
                for (int j = i - 1; j >= 0; j--)
                    if (!box.getItemAt(j).startsWith(VER_HDR)) { box.setSelectedIndex(j); return; }
            }
        });
        return firstReal != null ? firstReal : "26.2";
    }

    /** Installed + online versions (snapshots filtered by the setting), newest first. */
    private List<String> versionChoices() {
        Set<String> ids = new LinkedHashSet<>(Launcher.installedVersions());
        synchronized (onlineCache) {
            for (String v : onlineCache) {
                boolean snap = v.contains("w") || v.contains("-pre") || v.contains("-rc") || v.contains("snapshot");
                if (!snap || config.showSnapshots) ids.add(v);
            }
        }
        return ids.stream().sorted(LauncherGui::versionCompare).toList();
    }

    private String versionDefault() {
        List<String> c = versionChoices();
        if (c.contains("26.2")) return "26.2";
        return c.isEmpty() ? "26.2" : c.get(0);
    }

    private void refreshProfiles() {
        if (selProfile >= config.profiles.size()) selProfile = config.profiles.size() - 1;
        if (selProfile < 0) selProfile = 0;
        updateProfileCounts();
        if (profileCardHost != null) {
            profileCardHost.removeAll();
            int shown = 0;
            for (int i = 0; i < config.profiles.size(); i++) {
                if (!profileMatchesFilter(config.profiles.get(i))) continue;
                profileCardHost.add(profileGridCard(config.profiles.get(i), i));
                shown++;
            }
            if (shown == 0) {
                JLabel empty = new JLabel("No profiles here yet.");
                empty.setForeground(MUTED);
                empty.setFont(font(UI_FAMILY, Font.PLAIN, 14));
                profileCardHost.add(empty);
            }
            profileCardHost.revalidate();
            profileCardHost.repaint();
        }
        if (homeProfileHost != null) {
            homeProfileHost.removeAll();
            for (int i = 0; i < config.profiles.size(); i++) {
                homeProfileHost.add(profileCard(config.profiles.get(i), i, true));
                homeProfileHost.add(Box.createVerticalStrut(8));
            }
            homeProfileHost.revalidate();
            homeProfileHost.repaint();
        }
        updateWelcome();
        if (runningLabel != null) {
            int n = profilesRunning.size();
            runningLabel.setText(n == 0 ? "No running instances"
                    : n + (n == 1 ? " running instance" : " running instances"));
        }
        refreshMods();
    }

    private static int versionCompare(String a, String b) {
        String[] pa = a.split("[._\\- ]"), pb = b.split("[._\\- ]");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int na = i < pa.length ? parse(pa[i]) : 0;
            int nb = i < pb.length ? parse(pb[i]) : 0;
            if (na != nb) return Integer.compare(nb, na);
        }
        return b.compareTo(a);
    }

    private static int parse(String s) {
        try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (Exception e) { return 0; }
    }

    // ---- little UI helpers ----

    private JLabel muted(String t) { JLabel l = new JLabel(t); l.setForeground(MUTED); return l; }

    private JPanel row() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        return p;
    }

    private JLabel heading(String title, String sub) {
        JLabel l = new JLabel("<html><b style='font-size:20px'>" + title
                + "</b> &nbsp; <font color='#9AA0AA' style='font-size:13px'>" + sub + "</font></html>");
        l.setForeground(TEXT);
        l.setFont(font(DISPLAY_FAMILY, Font.PLAIN, 15));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private JButton bigButton(String t) {
        RoundButton b = new RoundButton(t, ACCENT);
        b.setFont(font(DISPLAY_FAMILY, Font.BOLD, 21));
        b.setPreferredSize(new Dimension(190, 56));
        return b;
    }

    private JButton smallButton(String t) {
        RoundButton b = new RoundButton(t, FIELD);
        b.setForeground(TEXT);
        b.setFont(font(UI_FAMILY, Font.BOLD, 15));
        b.setPreferredSize(new Dimension(b.getPreferredSize().width, 40));
        return b;
    }

    /** Manage a Java path per Minecraft version (used at launch unless a profile overrides it). */
    private void perVersionJavaDialog() {
        JDialog d = new JDialog(frame, "Per-version Java", true);
        d.setLayout(new BorderLayout(0, 8));

        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(list);
        sc.setPreferredSize(new Dimension(540, 220));

        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            list.removeAll();
            if (config.javaByVersion.isEmpty()) {
                list.add(new JLabel("  No per-version Java set — all versions use the Settings / bundled Java."));
            } else {
                for (java.util.Map.Entry<String, String> en : new java.util.TreeMap<>(config.javaByVersion).entrySet()) {
                    JPanel r = new JPanel(new BorderLayout(8, 0));
                    r.add(new JLabel("  " + en.getKey()), BorderLayout.WEST);
                    r.add(new JLabel(en.getValue()), BorderLayout.CENTER);
                    JButton rm = new JButton("Remove");
                    rm.addActionListener(ev -> { config.javaByVersion.remove(en.getKey()); config.save(); rebuild[0].run(); });
                    r.add(rm, BorderLayout.EAST);
                    r.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
                    list.add(r);
                }
            }
            list.revalidate();
            list.repaint();
        };
        rebuild[0].run();

        JPanel add = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JComboBox<String> verBox = new JComboBox<>();
        verBox.setEditable(true);
        fillVersionBox(verBox);
        JTextField pathF = new JTextField(18);
        pathF.putClientProperty("JTextField.placeholderText", "JDK folder or java.exe");
        JButton browse = new JButton("Browse…");
        browse.addActionListener(ev -> {
            File f = pickFileNative("Pick java.exe (or type a JDK folder path)", "exe");
            if (f != null) pathF.setText(f.getAbsolutePath());
        });
        JButton set = new JButton("Set");
        set.addActionListener(ev -> {
            String v = String.valueOf(verBox.getSelectedItem()).trim();
            String pth = pathF.getText().trim();
            if (v.isEmpty() || v.startsWith(VER_HDR)) { info("Pick a Minecraft version first."); return; }
            if (pth.isEmpty()) config.javaByVersion.remove(v);
            else config.javaByVersion.put(v, pth);
            config.save();
            pathF.setText("");
            rebuild[0].run();
        });
        add.add(new JLabel("Version")); add.add(verBox); add.add(pathF); add.add(browse); add.add(set);

        JButton done = new JButton("Done");
        done.addActionListener(ev -> d.dispose());
        JPanel south = new JPanel(new BorderLayout(8, 0));
        south.add(add, BorderLayout.CENTER);
        south.add(done, BorderLayout.EAST);

        d.add(new JLabel("  A Java path per Minecraft version (empty path = remove):"), BorderLayout.NORTH);
        d.add(sc, BorderLayout.CENTER);
        d.add(south, BorderLayout.SOUTH);
        d.pack();
        d.setLocationRelativeTo(frame);
        d.setVisible(true);
    }

    /** Where a profile's Reality skin PNG lives (read by the Reality Tag mod). */
    private Path skinFile(Config.Profile p) {
        return ROOT.resolve(p.gameDir).resolve("config").resolve("reality-skin.png");
    }

    /** Where a profile's animated (GIF) Reality skin lives. The mod prefers the .gif if present. */
    private Path skinGifFile(Config.Profile p) {
        return ROOT.resolve(p.gameDir).resolve("config").resolve("reality-skin.gif");
    }

    private boolean realitySkinIsSet() {
        Config.Profile p = config.selected();
        return Files.exists(skinFile(p)) || Files.exists(skinGifFile(p));
    }

    /** Pick a PNG or animated GIF skin and install it in every profile's config folder. */
    private void setRealitySkin() {
        File src = pickFileNative("Pick a skin (64×64 PNG/WebP, or an animated GIF)", "png", "gif", "webp");
        if (src == null) return;
        boolean gif = src.getName().toLowerCase().endsWith(".gif");
        try {
            java.awt.image.BufferedImage img = ImageIO.read(src);   // first frame for a GIF
            if (img == null) { info("That file isn't a readable image."); return; }
            if (img.getWidth() != img.getHeight() && img.getHeight() * 2 != img.getWidth()) {
                if (!confirm("A Minecraft skin is 64×64 (or legacy 64×32). Yours is " + img.getWidth() + "×"
                        + img.getHeight() + " — it may look wrong. Use it anyway?")) return;
            }
            int n = 0;
            for (Config.Profile p : config.profiles) {
                Path png = skinFile(p), gifDest = skinGifFile(p);
                Files.createDirectories(png.getParent());
                if (gif) {
                    Files.copy(src.toPath(), gifDest, StandardCopyOption.REPLACE_EXISTING);
                    Files.deleteIfExists(png);           // the .gif wins, so drop any old static skin
                } else {
                    writeStaticPng(src, img, png);
                    Files.deleteIfExists(gifDest);
                }
                n++;
            }
            info((gif ? "Animated skin" : "Skin") + " set for " + n + " profile" + (n == 1 ? "" : "s")
                    + ". Rejoin the server to show it.");
        } catch (Exception ex) {
            info("Couldn't set the skin: " + ex.getMessage());
        }
    }

    /** Remove the custom Reality skin (static + animated) from every profile. */
    private void clearRealitySkin() {
        if (!confirm("Remove your custom Reality skin from all profiles?")) return;
        int n = 0;
        for (Config.Profile p : config.profiles) {
            boolean removed = false;
            try { removed |= Files.deleteIfExists(skinFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(skinGifFile(p)); } catch (Exception ignored) { }
            if (removed) n++;
        }
        info("Skin removed from " + n + " profile" + (n == 1 ? "" : "s") + ". Rejoin to apply.");
    }

    /** Where a profile's Reality cape PNG lives (read by the Reality Tag mod). */
    private Path capeFile(Config.Profile p) {
        return ROOT.resolve(p.gameDir).resolve("config").resolve("reality-cape.png");
    }

    /** Where a profile's animated (GIF) cape lives. The mod prefers the .gif if present. */
    private Path capeGifFile(Config.Profile p) {
        return ROOT.resolve(p.gameDir).resolve("config").resolve("reality-cape.gif");
    }

    /** The "disabled" sibling of a cape file (hidden from the mod when the toggle is off). */
    private Path capeOff(Path active) {
        return active.resolveSibling(active.getFileName().toString() + ".off");
    }

    /** True if the active profile has a cape image set (whether currently enabled or disabled). */
    private boolean capeIsSet() {
        Config.Profile p = config.selected();
        return Files.exists(capeFile(p)) || Files.exists(capeGifFile(p))
                || Files.exists(capeOff(capeFile(p))) || Files.exists(capeOff(capeGifFile(p)));
    }

    /**
     * Enable or disable the custom cape across all profiles by moving the cape files to/from a
     * ".off" name. When off, the mod finds no reality-cape.* and your official Minecraft cape shows.
     */
    private void applyCapeEnabled(boolean on) {
        for (Config.Profile p : config.profiles) {
            for (Path active : new Path[]{capeFile(p), capeGifFile(p)}) {
                Path off = capeOff(active);
                try {
                    if (on) {
                        if (Files.exists(off)) Files.move(off, active, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        if (Files.exists(active)) Files.move(active, off, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    /** Pick a PNG or animated GIF and install it as the cape in every profile's config folder. */
    private void setCapeImage() {
        File src = pickFileNative("Pick a cape image (64×32 PNG/WebP, or an animated GIF)", "png", "gif", "webp");
        if (src == null) return;
        boolean gif = src.getName().toLowerCase().endsWith(".gif");
        try {
            java.awt.image.BufferedImage img = ImageIO.read(src);   // first frame for a GIF
            if (img == null) { info("That file isn't a readable image."); return; }
            if (img.getWidth() != 64 || img.getHeight() != 32) {
                if (!confirm("A Minecraft cape is 64×32. Yours is " + img.getWidth() + "×" + img.getHeight()
                        + " — it may look wrong. Use it anyway?")) return;
            }
            int n = 0;
            for (Config.Profile p : config.profiles) {
                Path png = capeFile(p), gifDest = capeGifFile(p);
                Files.createDirectories(png.getParent());
                if (gif) {
                    Files.copy(src.toPath(), gifDest, StandardCopyOption.REPLACE_EXISTING);
                    Files.deleteIfExists(png);           // the .gif wins, so remove any old static cape
                } else {
                    writeStaticPng(src, img, png);
                    Files.deleteIfExists(gifDest);
                }
                n++;
            }
            info((gif ? "Animated cape" : "Cape") + " set for " + n + " profile" + (n == 1 ? "" : "s")
                    + ". Rejoin the server to show it.");
        } catch (Exception ex) {
            info("Couldn't set the cape: " + ex.getMessage());
        }
    }

    /** Remove the cape image (static + animated) from every profile. */
    private void clearCapeImage() {
        if (!confirm("Remove your cape from all profiles?")) return;
        int n = 0;
        for (Config.Profile p : config.profiles) {
            boolean removed = false;
            try { removed |= Files.deleteIfExists(capeFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeGifFile(p)); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeOff(capeFile(p))); } catch (Exception ignored) { }
            try { removed |= Files.deleteIfExists(capeOff(capeGifFile(p))); } catch (Exception ignored) { }
            if (removed) n++;
        }
        info("Cape removed from " + n + " profile" + (n == 1 ? "" : "s") + ". Rejoin to apply.");
    }

    /** Show a dialog that always sits on top (so it can't hide behind a fullscreen game and freeze the UI). */
    private void showTop(JOptionPane pane, String title) {
        JDialog d = pane.createDialog(frame, title);
        d.setAlwaysOnTop(true);
        d.toFront();
        d.setVisible(true);
        d.dispose();
    }

    private void info(String msg) {
        showTop(new JOptionPane(msg, JOptionPane.INFORMATION_MESSAGE), "Reality Client");
    }
    private boolean confirm(String msg) {
        JOptionPane pane = new JOptionPane(msg, JOptionPane.QUESTION_MESSAGE, JOptionPane.YES_NO_OPTION);
        showTop(pane, "Confirm");
        Object v = pane.getValue();
        return v instanceof Integer && (Integer) v == JOptionPane.YES_OPTION;
    }

    // --------------------------------------------------- console -> log pane

    private void redirectConsoleToLog() {
        PrintStream console = System.out;
        OutputStream tee = new OutputStream() {
            @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                console.write(b, off, len);
                console.flush();
                // Buffer only — a chatty game process (Minecraft logs thousands of lines)
                // must NOT post a Swing task per line, or it floods the UI thread and the
                // whole launcher (switching tabs, opening profiles) locks up.
                synchronized (logBuffer) { logBuffer.append(new String(b, off, len, StandardCharsets.UTF_8)); }
            }
        };
        PrintStream ps = new PrintStream(tee, true, StandardCharsets.UTF_8);
        System.setOut(ps);
        System.setErr(ps);

        // Drain the buffer into the log pane in one batch a few times a second, on the
        // EDT. The UI stays responsive no matter how much the game prints.
        logFlushTimer = new javax.swing.Timer(120, e -> flushLog());
        logFlushTimer.start();
    }

    /** Append all buffered console output at once and keep the pane bounded. Runs on the EDT. */
    private void flushLog() {
        if (log == null) return;
        String chunk;
        synchronized (logBuffer) {
            if (logBuffer.length() == 0) return;
            chunk = logBuffer.toString();
            logBuffer.setLength(0);
        }
        log.append(chunk);
        javax.swing.text.Document doc = log.getDocument();
        int over = doc.getLength() - LOG_MAX_CHARS;
        if (over > 0) {
            try { doc.remove(0, over); } catch (javax.swing.text.BadLocationException ignored) { }
        }
        log.setCaretPosition(log.getDocument().getLength());
    }
}
