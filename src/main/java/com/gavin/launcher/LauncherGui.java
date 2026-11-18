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
    private static final Color BG       = new Color(0x1E2127);
    private static final Color PANEL    = new Color(0x2A2E37);
    private static final Color FIELD    = new Color(0x343A44);
    private static final Color TEXT     = new Color(0xE6E6E6);
    private static final Color MUTED    = new Color(0x9AA0AA);
    private static final Color ACCENT   = new Color(0xEF4444);  // Reality red
    private static final Color LINE     = new Color(0x3A3F4A);
    private static final Color SIDEBAR  = new Color(0x17191E);  // darker rail
    private static final Color SEL      = new Color(0x2E333C);  // active nav item
    private static final Color SELHOVER = new Color(0x262A32);  // hovered nav item

    // Fonts: a clean UI face + a bolder display face for titles (best available on this PC).
    private static final String UI_FAMILY = pickFamily("Segoe UI Variable", "Segoe UI", "Inter", "SansSerif");
    private static final String DISPLAY_FAMILY = pickFamily("Bahnschrift", "Segoe UI Semibold", "Segoe UI", "SansSerif");

    private static String pickFamily(String... prefs) {
        java.util.Set<String> have = new java.util.HashSet<>(java.util.Arrays.asList(
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String p : prefs) if (have.contains(p)) return p;
        return "SansSerif";
    }

    private static final Path ROOT = Path.of("run");
    /** Built-in Azure app so users just click "Add account" — no Azure setup needed. */
    private static final String DEFAULT_CLIENT_ID = "44b9663a-ccbc-48b4-8957-19ebb919a0aa";
    private String clientId() {
        String c = config.azureClientId;
        return (c == null || c.isBlank()) ? DEFAULT_CLIENT_ID : c.trim();
    }

    private final Config config = Config.load();
    private final List<String> onlineCache = new ArrayList<>(); // versions fetched from Mojang

    private JFrame frame;
    private JLabel avatar;
    private JTextArea log;
    private JProgressBar progress;

    private JPanel profileCardHost;
    private JPanel homeProfileHost;
    private int selProfile = 0;
    private JPanel modCardHost;
    private int selMod = -1;
    private JTextField modSearchField;
    private String modFilter = "";

    // Host Server tab
    private ServerHost serverHost;
    private JTextArea serverConsole;
    private JButton serverStartBtn;
    private JComboBox<String> serverVersionBox;
    private JComboBox<String> serverLoaderBox;
    private JSlider serverRam;
    private JLabel serverRamLabel;
    private JCheckBox serverEula;
    private JTextField serverCmd;

    // multi-instance: which accounts/profiles are currently in-game
    private final java.util.Set<String> accountsInUse = new java.util.HashSet<>();
    private final java.util.Set<String> profilesRunning = new java.util.HashSet<>();
    private int launchingCount = 0;
    private JLabel modsHeading;

    private JLabel accountStatus;
    private JButton signInOutButton;
    private JComboBox<String> accountBox;
    private JTextField clientIdField;
    private JLabel settingsSkinPreview;
    private JLabel homeWelcome;
    private JLabel heroName;
    private JLabel heroAvatar;
    private JComboBox<String> heroAccountBox;
    private JLabel runningLabel;
    private boolean updatingAccounts = false;   // guards combo listeners during programmatic refill
    private JLabel playAccountLabel;
    private JDialog codeDialog;

    private final List<Path> modFiles = new ArrayList<>(); // parallel to modListModel rows

    private CardLayout cardLayout;
    private JPanel cards;
    private final List<NavButton> navButtons = new ArrayList<>();


    /** A Dawn-style sidebar nav item: flat, full-width, accent stripe when active. */
    private static final class NavButton extends JButton {
        private boolean active;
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
            setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 17));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        void setActive(boolean a) { active = a; setForeground(a ? Color.WHITE : MUTED); repaint(); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (active) {
                g2.setColor(SEL);
                g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
                g2.setColor(ACCENT);
                g2.fillRoundRect(6, 6, 4, getHeight() - 12, 4, 4);
            } else if (getModel().isRollover()) {
                g2.setColor(SELHOVER);
                g2.fillRoundRect(6, 2, getWidth() - 10, getHeight() - 4, 10, 10);
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /** A flat, rounded, hover-highlighting button (makes Swing look modern). */
    private static final class RoundButton extends JButton {
        private final Color base;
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
            g2.setPaint(new GradientPaint(0, 0, new Color(0x2B1D22), 0, h, BG));
            g2.fillRect(0, 0, w, h);
            g2.setPaint(new RadialGradientPaint(
                    new Point2D.Float(w * 0.5f, 0f), Math.max(w, h) * 0.75f,
                    new float[]{0f, 1f},
                    new Color[]{new Color(239, 68, 68, 60), new Color(239, 68, 68, 0)}));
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
        GlyphIcon(String kind, int size) { this.kind = kind; this.size = size; }
        public int getIconWidth() { return size; }
        public int getIconHeight() { return size; }
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(c.getForeground());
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
                        g2.setColor(new Color(0x4CAF50));
                        g2.fillOval((int)(s*0.70), yy + h/2 - 2, 4, 4);
                        g2.setColor(c.getForeground());
                    }
                }
            }
            g2.dispose();
        }
    }

    public static void launch() {
        SwingUtilities.invokeLater(() -> new LauncherGui().build());
    }

    /** Modern flat dark theme (FlatLaf) tuned to our palette + rounded corners. */
    private void setupTheme() {
        try {
            com.formdev.flatlaf.FlatDarkLaf.setup();   // install first...
            // ...then override its defaults with our palette + rounded corners
            UIManager.put("defaultFont", new Font(UI_FAMILY, Font.PLAIN, 15));  // bigger text everywhere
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
        setupTheme();
        frame = new JFrame("Reality Client");
        frame.setIconImage(brandImage());
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(940, 620);
        frame.setMinimumSize(new Dimension(780, 520));
        frame.setLocationRelativeTo(null);
        frame.getContentPane().setBackground(BG);

        // swappable content pages (with ambient gradient background)
        cardLayout = new CardLayout();
        cards = new BackgroundPanel(cardLayout);
        cards.add(pad(buildHomeCard()), "home");
        cards.add(pad(buildProfilesTab()), "profiles");
        cards.add(pad(buildModsTab()), "mods");
        cards.add(pad(buildServerCard()), "server");
        cards.add(pad(buildSettingsTab()), "settings");

        JPanel main = new JPanel(new BorderLayout());
        main.setBackground(BG);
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

    /** A branded app icon: red rounded square with a white "R". */
    private BufferedImage makeAppIcon(int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setPaint(new GradientPaint(0, 0, ACCENT.brighter(), 0, s, ACCENT.darker()));
        g2.fillRoundRect(0, 0, s, s, (int)(s*0.28), (int)(s*0.28));
        g2.setColor(Color.WHITE);
        g2.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, (int)(s*0.62)));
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
        logo.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 16));
        logo.setAlignmentX(Component.LEFT_ALIGNMENT);
        logo.setBorder(new EmptyBorder(4, 6, 18, 0));
        side.add(logo);

        side.add(navButton("Play", "home"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Profiles", "profiles"));
        side.add(Box.createVerticalStrut(4));
        side.add(navButton("Mods", "mods"));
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
        chip.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (config.activeAcct() == null) {
                    onSignIn();
                } else {
                    showCard("settings");
                }
            }
        });
        side.add(chip);
        return side;
    }

    private JButton navButton(String text, String card) {
        NavButton b = new NavButton(text);
        b.setActionCommand(card);
        b.setIcon(new GlyphIcon(card, 16));
        b.setIconTextGap(12);
        b.addActionListener(e -> showCard(card));
        navButtons.add(b);
        return b;
    }

    private void showCard(String card) {
        cardLayout.show(cards, card);
        for (NavButton b : navButtons) b.setActive(b.getActionCommand().equals(card));
        if (card.equals("mods")) refreshMods();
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
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setOpaque(false);

        // ---- account hero (avatar + username + account switcher) ----
        GradientPanel hero = new GradientPanel(new Color(0x3A1116), new Color(0x7A1A22));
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
        heroName.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 24));
        heroName.setAlignmentX(Component.LEFT_ALIGNMENT);
        homeWelcome = new JLabel();     // reused for the "playing X" subline
        homeWelcome.setForeground(new Color(255, 255, 255, 210));
        homeWelcome.setFont(new Font(UI_FAMILY, Font.PLAIN, 13));
        homeWelcome.setAlignmentX(Component.LEFT_ALIGNMENT);
        heroAccountBox = new JComboBox<>();
        heroAccountBox.setMaximumSize(new Dimension(220, 30));
        heroAccountBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        heroAccountBox.addActionListener(e -> {
            if (updatingAccounts) return;
            String sel = (String) heroAccountBox.getSelectedItem();
            if (sel != null && !sel.equals("+ Sign in") && !sel.equals(config.activeAccount)) {
                config.activeAccount = sel; config.save(); refreshAccount();
            } else if ("+ Sign in".equals(sel)) {
                onSignIn();
            }
        });
        heroMid.add(heroName);
        heroMid.add(Box.createVerticalStrut(2));
        heroMid.add(homeWelcome);
        heroMid.add(Box.createVerticalStrut(8));
        heroMid.add(heroAccountBox);
        hero.add(heroMid, BorderLayout.CENTER);

        JLabel heroLogo = new JLabel("REALITY");
        heroLogo.setForeground(new Color(255, 255, 255, 120));
        heroLogo.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 20));
        heroLogo.setVerticalAlignment(SwingConstants.TOP);
        hero.add(heroLogo, BorderLayout.EAST);
        root.add(hero, BorderLayout.NORTH);

        // ---- profile rows ----
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        JLabel yourProfiles = muted("Your profiles");
        yourProfiles.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 14));
        yourProfiles.setBorder(new EmptyBorder(4, 2, 0, 0));
        center.add(yourProfiles, BorderLayout.NORTH);

        homeProfileHost = new JPanel();
        homeProfileHost.setOpaque(false);
        homeProfileHost.setLayout(new BoxLayout(homeProfileHost, BoxLayout.Y_AXIS));
        JScrollPane pScroll = new JScrollPane(homeProfileHost);
        pScroll.setOpaque(false);
        pScroll.getViewport().setOpaque(false);
        pScroll.setBorder(null);
        pScroll.getVerticalScrollBar().setUnitIncrement(16);
        center.add(pScroll, BorderLayout.CENTER);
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
        log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        log.setBorder(new EmptyBorder(8, 10, 8, 10));
        log.setText("Welcome to Reality Client.\n");
        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(LINE), "Log",
                javax.swing.border.TitledBorder.LEFT, javax.swing.border.TitledBorder.TOP,
                new Font(UI_FAMILY, Font.BOLD, 12), MUTED));
        logScroll.setPreferredSize(new Dimension(10, 96));
        south.add(logScroll, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    /** Hero subline: which profile is active. */
    private void updateWelcome() {
        if (homeWelcome == null) return;
        homeWelcome.setText(config.selectedProfile == null || config.selectedProfile.isBlank()
                ? "" : "Playing " + config.selectedProfile);
    }

    private void onPlay() { playProfile(config.selected()); }

    /** Launch a profile. Each concurrent instance must use a different Microsoft account. */
    private void playProfile(Config.Profile p) {
        if (p == null) return;

        // pressing Play makes that profile the active one
        config.selectedProfile = p.name;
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
            account = config.activeAcct() != null ? config.activeAcct() : free.get(0);
        } else {
            if (free.isEmpty()) {
                info("All your accounts are already in-game.\nAdd another Microsoft account "
                        + "(Settings → Accounts) to run more profiles at once.");
                return;
            }
            String[] names = free.stream().map(a -> a.name).toArray(String[]::new);
            Object pick = JOptionPane.showInputDialog(frame,
                    "Another profile is already running, so this one needs a different account.\n"
                            + "Pick the account for \"" + p.name + "\":",
                    "Choose a different account", JOptionPane.QUESTION_MESSAGE, null, names, names[0]);
            if (pick == null) return;
            account = config.findAccount(pick.toString());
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
        new Thread(() -> {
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
                Launcher.progressListener = null;
                SwingUtilities.invokeLater(() -> { refreshProfiles(); updateLaunchUI(); });
            }
        }, "play-" + p.name).start();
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
        Launcher.stop(p.name);   // the launch thread's finally cleans up + refreshes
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
        ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        ta.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(ta);
        sp.setPreferredSize(new Dimension(660, 440));
        Object[] opts = {"Open crash folder", "Close"};
        int r = JOptionPane.showOptionDialog(frame, sp, "Minecraft crashed — " + file.getFileName(),
                JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, opts, "Close");
        if (r == 0) { try { Desktop.getDesktop().open(file.getParent().toFile()); } catch (Exception ignored) { } }
    }

    // ------------------------------------------------- Microsoft sign-in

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
        // hero (Dawn-style account panel)
        if (heroName != null) heroName.setText(signed ? a.name : "Not signed in");
        if (heroAvatar != null) heroAvatar.setIcon(heroAvatarIcon(72));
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
        g2.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, (int) (size * 0.5)));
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
                Auth.DeviceCode dc = Auth.startDeviceCode(cid);
                SwingUtilities.invokeLater(() -> showCodeDialog(dc));
                Auth.Session s = Auth.pollForToken(cid, dc, m -> System.out.println("  " + m));
                config.putAccount(new Config.Account(s.name, s.uuid, s.refreshToken));
                config.save();
                SwingUtilities.invokeLater(() -> { closeCodeDialog(); refreshAccount(); info("Signed in as " + s.name + "!"); });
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

        JTextField code = new JTextField(dc.userCode);
        code.setEditable(false);
        code.setFont(new Font(Font.MONOSPACED, Font.BOLD, 24));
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

        JLabel status = muted("Waiting for you to finish in the browser…");
        status.setAlignmentX(Component.LEFT_ALIGNMENT);

        p.add(l1); p.add(Box.createVerticalStrut(10)); p.add(code);
        p.add(Box.createVerticalStrut(10)); p.add(btns);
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
        root.add(heading("Profiles", "Click to select · double-click to open its mods."),
                BorderLayout.NORTH);

        profileCardHost = new JPanel();
        profileCardHost.setOpaque(false);
        profileCardHost.setLayout(new BoxLayout(profileCardHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(profileCardHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        buttons.setOpaque(false);
        JButton add = smallButton("New");
        JButton edit = smallButton("Edit");
        JButton dup = smallButton("Duplicate");
        JButton del = smallButton("Delete");
        JButton use = smallButton("Set active");
        buttons.add(add); buttons.add(edit); buttons.add(dup); buttons.add(del); buttons.add(use);
        root.add(buttons, BorderLayout.SOUTH);

        add.addActionListener(e -> newProfileWizard());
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
        System.out.println("== Duplicating \"" + src.name + "\" -> \"" + newName + "\" (mods + settings, not worlds) ==");
        new Thread(() -> {
            Path from = ROOT.resolve(src.gameDir);
            Path to = ROOT.resolve(dup.gameDir);
            for (String sub : new String[]{"mods", "config", "resourcepacks", "shaderpacks"})
                copyTree(from.resolve(sub), to.resolve(sub));
            try {
                Path opt = from.resolve("options.txt");
                if (Files.exists(opt)) { Files.createDirectories(to); Files.copy(opt, to.resolve("options.txt"), StandardCopyOption.REPLACE_EXISTING); }
            } catch (Exception ignored) { }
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
                if (running) {                     // green glow like Dawn
                    g2.setStroke(new BasicStroke(2f));
                    g2.setColor(new Color(0x4CAF50));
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
        name.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 17));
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
            RoundButton stop = new RoundButton("Stop", new Color(0xC0392B));
            stop.setForeground(Color.WHITE);
            stop.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 14));
            stop.setPreferredSize(new Dimension(90, 38));
            stop.addActionListener(e -> stopProfile(p));
            east.add(stop);
        } else {
            RoundButton play = new RoundButton("Launch", ACCENT);
            play.setForeground(Color.WHITE);
            play.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 14));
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
                selProfile = index;
                if (e.getClickCount() == 2) {
                    setActiveProfile(index);
                    if (!onHome) showCard("mods");
                } else refreshProfiles();
            }
        });
        return cardP;
    }

    private static final Path REALITY_CONTENT = Path.of("reality-content");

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
        for (String v : versionChoices()) versionBox.addItem(v);
        versionBox.setSelectedItem(versionDefault());
        JSlider ram = new JSlider(1, 16, 4);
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
        if (optimized || doOrbital || doBoss || doTexture) {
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
        for (String v : versionChoices()) versionBox.addItem(v);
        versionBox.setSelectedItem(isNew ? (onlineCache.isEmpty() ? "26.2" : versionDefault()) : existing.version);

        JComboBox<String> loaderBox = new JComboBox<>(new String[]{"vanilla", "fabric"});
        loaderBox.setSelectedItem(isNew ? "vanilla" : existing.loader);

        JSlider ram = new JSlider(1, 16, isNew ? 4 : Math.max(1, existing.ramMb / 1024));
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
        JPanel ramRow = new JPanel(new BorderLayout(8, 0));
        ramRow.add(new JLabel("Memory"), BorderLayout.WEST);
        ramRow.add(ram, BorderLayout.CENTER);
        ramRow.add(ramLabel, BorderLayout.EAST);
        form.add(ramRow);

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
        String loader = String.valueOf(loaderBox.getSelectedItem());
        int ramMb = ram.getValue() * 1024;

        if (isNew) {
            Config.Profile p = new Config.Profile(name, version, loader, ramMb);
            config.profiles.add(p);
            config.selectedProfile = name;
        } else {
            existing.name = name;
            existing.version = version;
            existing.loader = loader;
            existing.ramMb = ramMb;
            if (existing.gameDir == null || existing.gameDir.isBlank()) existing.gameDir = "profiles/" + name;
        }
        config.save();
        return true;
    }

    // =============================================================== MODS tab

    private JComponent buildModsTab() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setOpaque(false);
        modsHeading = heading("Mods", "Jars in the active profile's mods folder.");

        // toolbar: search + Modrinth browser + optimization pack
        JPanel toolbar = new JPanel(new BorderLayout(10, 0));
        toolbar.setOpaque(false);
        toolbar.setBorder(new EmptyBorder(10, 0, 4, 0));
        modSearchField = new JTextField();
        modSearchField.putClientProperty("JTextField.placeholderText", "Search your mods…");
        modSearchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { modFilter = modSearchField.getText(); refreshMods(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { modFilter = modSearchField.getText(); refreshMods(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { }
        });
        toolbar.add(modSearchField, BorderLayout.CENTER);
        JPanel tbBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        tbBtns.setOpaque(false);
        JButton addOwn = smallButton("Add own mods");
        JButton browse = smallButton("Browse Modrinth");
        JButton open = smallButton("Open folder");
        addOwn.addActionListener(e -> addMod());
        browse.addActionListener(e -> browseModrinth());
        open.addActionListener(e -> openModsFolder());
        tbBtns.add(addOwn); tbBtns.add(browse); tbBtns.add(open);
        toolbar.add(tbBtns, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.setOpaque(false);
        north.add(modsHeading, BorderLayout.NORTH);
        north.add(toolbar, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        modCardHost = new JPanel();
        modCardHost.setOpaque(false);
        modCardHost.setLayout(new BoxLayout(modCardHost, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(modCardHost);
        sc.setOpaque(false);
        sc.getViewport().setOpaque(false);
        sc.setBorder(null);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        root.add(sc, BorderLayout.CENTER);

        // drag .jar files straight onto the list to add them
        new DropTarget(modCardHost, new DropTargetAdapter() {
            @Override @SuppressWarnings("unchecked")
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    List<File> files = (List<File>) e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    copyJars(files.toArray(new File[0]));
                } catch (Exception ex) {
                    info("Couldn't add dropped files: " + ex.getMessage());
                }
            }
        });

        return root;
    }

    // ------------------------------------------------- Modrinth browser + optimization pack

    private static final String[] OPTIMIZATION_SLUGS = {
            "sodium", "lithium", "ferrite-core", "entityculling", "immediatelyfast", "modernfix"
    };

    private void browseModrinth() {
        Config.Profile p = config.selected();
        JDialog d = new JDialog(frame, "Browse Modrinth — " + p.version, true);
        d.setSize(720, 560);
        d.setLocationRelativeTo(frame);
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setBorder(new EmptyBorder(14, 14, 14, 14));
        root.setBackground(BG);
        d.setContentPane(root);

        // search bar
        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setOpaque(false);
        JTextField q = new JTextField();
        q.putClientProperty("JTextField.placeholderText", "Search Modrinth for mods…");
        JButton go = smallButton("Search");
        top.add(q, BorderLayout.CENTER);
        top.add(go, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);

        // left: results list
        JPanel results = new JPanel();
        results.setOpaque(false);
        results.setLayout(new BoxLayout(results, BoxLayout.Y_AXIS));
        JScrollPane sc = new JScrollPane(results);
        sc.setBorder(BorderFactory.createLineBorder(LINE));
        sc.getViewport().setBackground(PANEL);
        sc.getVerticalScrollBar().setUnitIncrement(16);
        sc.setPreferredSize(new Dimension(320, 10));

        // right: detail panel (shows what the mod does + Add mod)
        JPanel detail = new JPanel(new BorderLayout(0, 10));
        detail.setBackground(PANEL);
        detail.setBorder(new EmptyBorder(14, 14, 14, 14));
        JLabel dTitle = new JLabel("Select a mod");
        dTitle.setForeground(TEXT);
        dTitle.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 20));
        JLabel dMeta = muted("");
        JPanel dHead = new JPanel();
        dHead.setOpaque(false);
        dHead.setLayout(new BoxLayout(dHead, BoxLayout.Y_AXIS));
        dTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        dMeta.setAlignmentX(Component.LEFT_ALIGNMENT);
        dHead.add(dTitle); dHead.add(Box.createVerticalStrut(4)); dHead.add(dMeta);
        detail.add(dHead, BorderLayout.NORTH);

        JTextArea dDesc = new JTextArea("Click a mod on the left to see what it does.");
        dDesc.setEditable(false);
        dDesc.setLineWrap(true);
        dDesc.setWrapStyleWord(true);
        dDesc.setBackground(PANEL);
        dDesc.setForeground(new Color(0xC9CDD4));
        dDesc.setFont(new Font(UI_FAMILY, Font.PLAIN, 14));
        JScrollPane dScroll = new JScrollPane(dDesc);
        dScroll.setBorder(null);
        dScroll.getViewport().setBackground(PANEL);
        detail.add(dScroll, BorderLayout.CENTER);

        JButton addMod = bigButton("Add mod");
        addMod.setPreferredSize(new Dimension(160, 46));
        addMod.setEnabled(false);
        JLabel addNote = muted("Finds the best build for " + p.version + " and its dependencies.");
        JPanel dSouth = new JPanel(new BorderLayout(10, 6));
        dSouth.setOpaque(false);
        dSouth.add(addNote, BorderLayout.NORTH);
        dSouth.add(addMod, BorderLayout.EAST);
        detail.add(dSouth, BorderLayout.SOUTH);

        final Mods.Result[] selected = {null};
        addMod.addActionListener(e -> {
            Mods.Result r = selected[0];
            if (r == null) return;
            addMod.setEnabled(false);
            addMod.setText("Adding…");
            new Thread(() -> {
                try {
                    Path dir = modsDir();
                    String f = Mods.installMod(r.slug, dir, p.version);
                    System.out.println("added from Modrinth: " + f);
                    Mods.ensureDependencies(dir, p.version);
                    SwingUtilities.invokeLater(() -> { addMod.setText("Added ✓"); refreshMods(); });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        addMod.setEnabled(true); addMod.setText("Add mod");
                        info("Couldn't add " + r.title + ": " + ex.getMessage());
                    });
                }
            }, "modrinth-add").start();
        });

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sc, detail);
        split.setDividerLocation(320);
        split.setBorder(null);
        split.setOpaque(false);
        root.add(split, BorderLayout.CENTER);

        // clicking a result fills the detail panel
        java.util.function.Consumer<Mods.Result> showDetail = r -> {
            selected[0] = r;
            dTitle.setText(r.title);
            String dl = r.downloads > 0 ? String.format("%,d downloads", r.downloads) : "";
            dMeta.setText("<html>" + (r.author.isBlank() ? "" : "by " + r.author)
                    + (dl.isEmpty() ? "" : "  ·  " + dl)
                    + (r.categories == null || r.categories.isBlank() ? "" : "<br>" + r.categories) + "</html>");
            dDesc.setText(r.description);
            dDesc.setCaretPosition(0);
            addMod.setEnabled(true);
            addMod.setText("Add mod");
        };

        Runnable doSearch = () -> {
            results.removeAll();
            results.add(muted("  Searching…"));
            results.revalidate(); results.repaint();
            String query = q.getText().trim();
            new Thread(() -> {
                try {
                    List<Mods.Result> hits = Mods.search(query);
                    SwingUtilities.invokeLater(() -> {
                        results.removeAll();
                        if (hits.isEmpty()) results.add(muted("  No results."));
                        else for (Mods.Result r : hits) results.add(modrinthRow(r, showDetail));
                        results.revalidate(); results.repaint();
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        results.removeAll(); results.add(muted("  Search failed: " + ex.getMessage()));
                        results.revalidate(); results.repaint();
                    });
                }
            }, "modrinth-search").start();
        };
        go.addActionListener(e -> doSearch.run());
        q.addActionListener(e -> doSearch.run());
        d.setVisible(true);
    }

    /** A clickable search-result row; clicking shows it in the detail panel. */
    private JComponent modrinthRow(Mods.Result r, java.util.function.Consumer<Mods.Result> onClick) {
        JPanel card = new JPanel(new BorderLayout(10, 0));
        card.setBackground(SEL);
        card.setBorder(new EmptyBorder(10, 12, 10, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 72));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(r.title);
        title.setForeground(TEXT);
        title.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 15));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        String desc = r.description.length() > 70 ? r.description.substring(0, 70) + "…" : r.description;
        JLabel sub = muted(desc);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(title); txt.add(Box.createVerticalStrut(3)); txt.add(sub);
        card.add(txt, BorderLayout.CENTER);

        card.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) { onClick.accept(r); }
            public void mouseEntered(java.awt.event.MouseEvent e) { card.setBackground(SELHOVER); }
            public void mouseExited(java.awt.event.MouseEvent e) { card.setBackground(SEL); }
        });

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(new EmptyBorder(4, 4, 4, 4));
        wrap.add(card, BorderLayout.CENTER);
        wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 82));
        wrap.setAlignmentX(Component.LEFT_ALIGNMENT);
        return wrap;
    }

    private Path modsDir() {
        return ROOT.resolve(config.selected().gameDir).resolve("mods");
    }

    private void refreshMods() {
        if (modCardHost == null) return;
        Config.Profile p = config.selected();
        modsHeading.setText("<html><b style='font-size:20px'>Mods</b> &nbsp; <font color='#9AA0AA' style='font-size:13px'>"
                + p.name + " · " + p.loader
                + ("fabric".equalsIgnoreCase(p.loader) ? "" : " (switch loader to Fabric for mods to load)")
                + "</font></html>");
        modCardHost.removeAll();
        modFiles.clear();

        Path dir = modsDir();
        List<Path> jars = new ArrayList<>();
        String filter = modFilter == null ? "" : modFilter.trim().toLowerCase();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(Files::isRegularFile)
                 .filter(f -> { String n = f.getFileName().toString(); return n.endsWith(".jar") || n.endsWith(".jar.disabled"); })
                 .filter(f -> filter.isEmpty() || Mods.displayName(f).toLowerCase().contains(filter))
                 .sorted()
                 .forEach(jars::add);
            } catch (Exception ignored) { }
        }
        if (jars.isEmpty()) {
            JLabel empty = muted(filter.isEmpty()
                    ? "No mods yet — “Add jar”, drag jars here, or Browse Modrinth."
                    : "No mods match “" + modFilter + "”.");
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            empty.setBorder(new EmptyBorder(14, 4, 0, 0));
            modCardHost.add(empty);
        } else {
            for (int i = 0; i < jars.size(); i++) {
                modFiles.add(jars.get(i));
                modCardHost.add(modCard(jars.get(i), i));
                modCardHost.add(Box.createVerticalStrut(8));
            }
        }
        if (selMod >= modFiles.size()) selMod = -1;
        modCardHost.revalidate();
        modCardHost.repaint();
    }

    /** A visual mod card: puzzle tile, name+version, enabled/disabled state. */
    private JComponent modCard(Path jar, int index) {
        boolean disabled = jar.getFileName().toString().endsWith(".disabled");
        boolean sel = index == selMod;
        final boolean[] hov = {false};

        JPanel cardP = new JPanel(new BorderLayout(14, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(sel ? SEL : (hov[0] ? SELHOVER : PANEL));
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                if (sel) { g2.setStroke(new BasicStroke(1.5f)); g2.setColor(ACCENT);
                    g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14); }
                g2.dispose();
            }
        };
        cardP.setOpaque(false);
        cardP.setBorder(new EmptyBorder(10, 14, 10, 14));
        cardP.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
        cardP.setAlignmentX(Component.LEFT_ALIGNMENT);
        cardP.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        // the mod's own icon (from its jar), falling back to the generic glyph
        BufferedImage modImg = Mods.iconImage(jar);
        JLabel tile = modImg != null
                ? new JLabel(new ImageIcon(modImg.getScaledInstance(36, 36, Image.SCALE_SMOOTH)))
                : new JLabel(new GlyphIcon("mods", 22));
        tile.setForeground(disabled ? MUTED : ACCENT);
        tile.setBorder(new EmptyBorder(0, 2, 0, 2));
        tile.setPreferredSize(new Dimension(40, 40));
        cardP.add(tile, BorderLayout.WEST);

        JPanel txt = new JPanel();
        txt.setOpaque(false);
        txt.setLayout(new BoxLayout(txt, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(Mods.displayName(jar));
        name.setForeground(disabled ? MUTED : TEXT);
        name.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 15));
        name.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel state = new JLabel(disabled ? "✗ disabled" : "✓ enabled");
        state.setForeground(disabled ? new Color(0xC25B5B) : new Color(0x66BB6A));
        state.setAlignmentX(Component.LEFT_ALIGNMENT);
        txt.add(name);
        txt.add(Box.createVerticalStrut(3));
        txt.add(state);
        cardP.add(txt, BorderLayout.CENTER);

        // per-mod ON/OFF toggle + Remove
        RoundButton tgl = new RoundButton(disabled ? "OFF" : "ON",
                disabled ? new Color(0x55585F) : new Color(0x3C8C40));
        tgl.setForeground(Color.WHITE);
        tgl.setFont(new Font(UI_FAMILY, Font.BOLD, 14));
        tgl.setPreferredSize(new Dimension(70, 36));
        tgl.addActionListener(ev -> toggleModFile(jar));
        RoundButton rem = new RoundButton("Remove", FIELD);
        rem.setForeground(new Color(0xE57373));
        rem.setFont(new Font(UI_FAMILY, Font.BOLD, 13));
        rem.setPreferredSize(new Dimension(104, 36));
        rem.addActionListener(ev -> removeModFile(jar));
        JPanel east = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        east.setOpaque(false);
        east.add(tgl);
        east.add(rem);
        cardP.add(east, BorderLayout.EAST);

        cardP.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent e) { hov[0] = true; cardP.repaint(); }
            public void mouseExited(java.awt.event.MouseEvent e) { hov[0] = false; cardP.repaint(); }
            public void mouseClicked(java.awt.event.MouseEvent e) { selMod = index; refreshMods(); }
        });
        return cardP;
    }

    /** The currently selected mod file, or null. */
    private void addMod() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Mod jars (*.jar)", "jar"));
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        copyJars(fc.getSelectedFiles());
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

    // ============================================================ SERVER tab

    private JComponent buildServerCard() {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setOpaque(false);

        JPanel north = new JPanel();
        north.setOpaque(false);
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        north.add(heading("Host Server", "Run a server on this PC — friends on your WiFi join your IP."));

        JPanel cfg = row();
        serverVersionBox = new JComboBox<>();
        serverVersionBox.setPreferredSize(new Dimension(130, 30));
        serverLoaderBox = new JComboBox<>(new String[]{"fabric", "vanilla"});
        serverRam = new JSlider(1, 16, 4);
        serverRam.setPreferredSize(new Dimension(130, 30));
        serverRamLabel = muted("4 GB");
        serverRam.addChangeListener(e -> serverRamLabel.setText(serverRam.getValue() + " GB"));
        cfg.add(muted("Version")); cfg.add(serverVersionBox);
        cfg.add(muted("Loader")); cfg.add(serverLoaderBox);
        cfg.add(muted("RAM")); cfg.add(serverRam); cfg.add(serverRamLabel);
        north.add(cfg);

        JPanel cfg2 = row();
        serverEula = new JCheckBox("I agree to the Minecraft EULA (minecraft.net/eula)");
        serverEula.setOpaque(false);
        serverEula.setForeground(TEXT);
        serverStartBtn = smallButton("Start Server");
        serverStartBtn.addActionListener(e -> toggleServer());
        cfg2.add(serverEula);
        cfg2.add(serverStartBtn);
        north.add(cfg2);
        root.add(north, BorderLayout.NORTH);

        serverConsole = new JTextArea();
        serverConsole.setEditable(false);
        serverConsole.setBackground(PANEL);
        serverConsole.setForeground(TEXT);
        serverConsole.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        serverConsole.setBorder(new EmptyBorder(8, 10, 8, 10));
        serverConsole.setText("Pick a version + loader, tick the EULA, and Start Server.\n");
        JScrollPane sc = new JScrollPane(serverConsole);
        sc.setBorder(BorderFactory.createLineBorder(LINE));
        root.add(sc, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setOpaque(false);
        JLabel ipNote = muted("<html>This PC: <b style='color:#EF4444'>" + ServerHost.localIp()
                + "</b> &nbsp; port <b>25565</b> &nbsp; — WiFi friends use that; internet friends need "
                + "port-forwarding or a free tunnel (playit.gg).</html>");
        serverCmd = new JTextField();
        serverCmd.putClientProperty("JTextField.placeholderText", "type a server command (e.g. say hi, op Gavin) and press Enter…");
        serverCmd.addActionListener(e -> {
            if (serverHost != null && serverHost.isRunning()) {
                String c = serverCmd.getText().trim();
                if (!c.isEmpty()) { serverHost.send(c); appendConsole("> " + c); serverCmd.setText(""); }
            }
        });
        south.add(ipNote, BorderLayout.NORTH);
        south.add(serverCmd, BorderLayout.SOUTH);
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    private void toggleServer() {
        if (serverHost != null && serverHost.isRunning()) {
            serverHost.stop();
            serverStartBtn.setText("Start Server");
            return;
        }
        if (!serverEula.isSelected()) { info("Tick the EULA agreement first (it's required to run a server)."); return; }
        // populate version list lazily
        if (serverVersionBox.getItemCount() == 0) {
            for (String v : versionChoices()) serverVersionBox.addItem(v);
            serverVersionBox.setSelectedItem(serverVersionBox.getItemCount() > 0 ? "26.3" : null);
        }
        String ver = String.valueOf(serverVersionBox.getSelectedItem());
        String loader = String.valueOf(serverLoaderBox.getSelectedItem());
        int ram = serverRam.getValue() * 1024;
        serverConsole.setText("");
        serverStartBtn.setText("Stop Server");
        serverHost = new ServerHost();
        new Thread(() -> {
            try {
                serverHost.start(ver, loader, ram, line -> SwingUtilities.invokeLater(() -> appendConsole(line)));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> { appendConsole("!! " + ex.getMessage()); serverStartBtn.setText("Start Server"); });
            }
        }, "server-start").start();
    }

    private void appendConsole(String line) {
        if (serverConsole == null) return;
        serverConsole.append(line + "\n");
        serverConsole.setCaretPosition(serverConsole.getDocument().getLength());
        if (line.contains("== Server stopped ==") && serverStartBtn != null) serverStartBtn.setText("Start Server");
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
        JPanel accRow2 = row();
        accountStatus = muted("");
        accRow2.add(accountStatus);
        root.add(accRow2);

        JPanel idRow = row();
        idRow.add(muted("Azure Client ID"));
        clientIdField = new JTextField(config.azureClientId, 30);
        clientIdField.setMaximumSize(new Dimension(360, 30));
        clientIdField.addFocusListener(new java.awt.event.FocusAdapter() {
            public void focusLost(java.awt.event.FocusEvent e) {
                config.azureClientId = clientIdField.getText().trim(); config.save();
            }
        });
        idRow.add(clientIdField);
        root.add(idRow);
        root.add(muted("<html><font color='#9AA0AA'>Reality Client is already set up — just click "
                + "<b>Add account</b> and sign in. (The Client ID box is optional/advanced.)</font></html>"));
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

        // ---- Skin ----
        root.add(Box.createVerticalStrut(12));
        root.add(heading("Skin", "Shown as your launcher avatar."));
        JPanel skinRow = row();
        skinRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        settingsSkinPreview = new JLabel();
        settingsSkinPreview.setPreferredSize(new Dimension(48, 48));
        JButton pick = smallButton("Choose PNG…");
        JButton clear = smallButton("Clear");
        pick.addActionListener(e -> chooseSkin());
        clear.addActionListener(e -> { config.skinPath = ""; config.save(); refreshAvatar(); });
        skinRow.add(settingsSkinPreview);
        skinRow.add(pick);
        skinRow.add(clear);
        root.add(skinRow);

        JLabel note = muted("<html>Tip: the skin shows as your launcher avatar. Your real in-game "
                + "skin comes from your Microsoft account.</html>");
        note.setAlignmentX(Component.LEFT_ALIGNMENT);
        root.add(note);

        root.add(Box.createVerticalGlue());
        return root;
    }

    private void chooseSkin() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Skin image (*.png)", "png"));
        if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        config.skinPath = fc.getSelectedFile().getAbsolutePath();
        config.save();
        refreshAvatar();
    }

    private void refreshAvatar() {
        if (avatar != null) avatar.setIcon(makeAvatar(config.skinPath, 40));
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

    private void loadVersions() {
        new Thread(() -> {
            try {
                List<String> v = Launcher.onlineVersions(true); // fetch all once; filter later
                synchronized (onlineCache) { onlineCache.clear(); onlineCache.addAll(v); }
                System.out.println("version list ready (" + v.size() + " versions)");
            } catch (Exception ex) {
                System.out.println("(offline? couldn't fetch version list: " + ex.getMessage() + ")");
            }
        }, "load-versions").start();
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
        if (profileCardHost != null) {
            profileCardHost.removeAll();
            for (int i = 0; i < config.profiles.size(); i++) {
                profileCardHost.add(profileCard(config.profiles.get(i), i, false));
                profileCardHost.add(Box.createVerticalStrut(8));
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
        l.setFont(new Font(DISPLAY_FAMILY, Font.PLAIN, 15));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    private JButton bigButton(String t) {
        RoundButton b = new RoundButton(t, ACCENT);
        b.setFont(new Font(DISPLAY_FAMILY, Font.BOLD, 21));
        b.setPreferredSize(new Dimension(190, 56));
        return b;
    }

    private JButton smallButton(String t) {
        RoundButton b = new RoundButton(t, FIELD);
        b.setForeground(TEXT);
        b.setFont(new Font(UI_FAMILY, Font.BOLD, 15));
        b.setPreferredSize(new Dimension(b.getPreferredSize().width, 40));
        return b;
    }

    private void info(String msg) { JOptionPane.showMessageDialog(frame, msg); }
    private boolean confirm(String msg) {
        return JOptionPane.showConfirmDialog(frame, msg, "Confirm", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
    }

    // --------------------------------------------------- console -> log pane

    private void redirectConsoleToLog() {
        PrintStream console = System.out;
        OutputStream tee = new OutputStream() {
            @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                console.write(b, off, len);
                console.flush();
                String s = new String(b, off, len, StandardCharsets.UTF_8);
                SwingUtilities.invokeLater(() -> {
                    if (log == null) return;
                    log.append(s);
                    log.setCaretPosition(log.getDocument().getLength());
                });
            }
        };
        PrintStream ps = new PrintStream(tee, true, StandardCharsets.UTF_8);
        System.setOut(ps);
        System.setErr(ps);
    }
}
