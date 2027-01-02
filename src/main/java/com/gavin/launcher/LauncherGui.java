package com.gavin.launcher;


import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/**
 * GavinLauncher -- a Dawn-style graphical front end with profiles, a mods manager
 * and persistent settings. Built on Swing (bundled with the JDK, no extra libs).
 */
public final class LauncherGui {

    // --- each screen lives in its own file now; this class holds the shared stuff
    //     (the window, sidebar, navigation, config, log pane and small UI helpers).
    //     Code in a screen reaches shared things through "app.", e.g. app.config.
    final HomeTab homeTab = new HomeTab(this);
    final GameRunner gameRunner = new GameRunner(this);
    final AccountsUi accountsUi = new AccountsUi(this);
    final ProfilesTab profilesTab = new ProfilesTab(this);
    final ProfileWizard profileWizard = new ProfileWizard(this);
    final ContentTab contentTab = new ContentTab(this);
    final ModGroups modGroups = new ModGroups(this);
    final ModrinthBrowser modrinthBrowser = new ModrinthBrowser(this);
    final ServersTab serversTab = new ServersTab(this);
    final WorldsTab worldsTab = new WorldsTab(this);
    final ScreenshotsTab screenshotsTab = new ScreenshotsTab(this);
    final LogsTab logsTab = new LogsTab(this);
    final WardrobeTab wardrobeTab = new WardrobeTab(this);
    final SettingsTab settingsTab = new SettingsTab(this);
    final Versions versionsUi = new Versions(this);

    static final Path ROOT = Path.of("run");
    /** Built-in Azure app so users just click "Add account" — no Azure setup needed. */
    static final String DEFAULT_CLIENT_ID = "44b9663a-ccbc-48b4-8957-19ebb919a0aa";

    /** This build's version (keep in step with the installer --app-version). */
    static final String VERSION = "2.3";
    /** GitHub "owner/repo" to auto-update from. Empty = auto-update off until set. */
    static final String UPDATE_REPO = "gavygavgames/reality-client";
    String clientId() {
        String c = config.azureClientId;
        return (c == null || c.isBlank()) ? DEFAULT_CLIENT_ID : c.trim();
    }

    final Config config = Config.load();
    final List<String> onlineCache = new ArrayList<>(); // versions fetched from Mojang

    JFrame frame;
    JLabel avatar;
    JTextArea log;
    final StringBuilder logBuffer = new StringBuilder();  // console output waiting to be shown
    Timer logFlushTimer;                      // batches appends so the game can't flood the UI
    static final int LOG_MAX_CHARS = 200_000;             // cap the log pane so it never grows unbounded
    JProgressBar progress;
    // profile pickers on the content/worlds/logs tabs, all synced to the active profile
    JComboBox<String> contentProfileBox, worldProfileBox, logProfileBox;
    boolean syncingProfileBox = false;   // guards the pickers during programmatic refill

    // multi-instance: which accounts/profiles are currently in-game
    final Set<String> accountsInUse = new HashSet<>();
    final Set<String> profilesRunning = ConcurrentHashMap.newKeySet();
    /** Live launch threads by profile name, so Stop can cancel a launch still downloading. */
    final Map<String, Thread> launchThreads = new ConcurrentHashMap<>();
    /** Cache of loaded profile banner images, keyed by file path (so paint isn't reloading from disk). */
    final Map<String, BufferedImage> bannerCache = new ConcurrentHashMap<>();
    /** Banner paths that failed to load, so we don't retry them from disk on every repaint. */
    final Set<String> bannerMisses = ConcurrentHashMap.newKeySet();
    /** Lazy tab construction: builders for tabs not yet created, and the set already built. */
    final Map<String, Supplier<JComponent>> cardBuilders = new HashMap<>();
    final Set<String> builtCards = new HashSet<>();
    int launchingCount = 0;
    JButton updateBtn;              // hidden until an update is found
    Updater.Update pendingUpdate;   // the available update, when any
    JLabel runningLabel;

    CardLayout cardLayout;
    JPanel cards;
    final List<NavButton> navButtons = new ArrayList<>();
    final Deque<String> navHistory = new ArrayDeque<>();
    String currentCard = "home";
    JButton backButton;
    JLabel crumbLabel;

    public static void launch() {
        Thread.ofPlatform().daemon().name("warm-up").start(Theme::warmUp);      // while the window is being made
        SwingUtilities.invokeLater(() -> new LauncherGui().build());
    }

    /** Modern flat dark theme (FlatLaf) tuned to our palette + rounded corners. */
    void setupTheme() {
        try {
            if (light) com.formdev.flatlaf.FlatLightLaf.setup(); else com.formdev.flatlaf.FlatDarkLaf.setup();   // install first...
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

    void build() {
        applyColors(config.colorTheme, config.accentColor);
        Launcher.javaOverride = config.javaPath;     // Java override from Settings
        applyFontTheme(config.theme);                 // Pixel-Art theme (or default) fonts
        try { ImageIO.scanForPlugins(); } catch (Exception ignored) { }  // register WebP reader for mod icons
        setupTheme();
        frame = new JFrame("Reality Client");
        frame.setIconImage(brandImage());
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { if (okToClose()) closeEverything(() -> { }); }
        });
        // Bigger default window (clamped to the screen so it still fits small laptops).
        Dimension scr = Toolkit.getDefaultToolkit().getScreenSize();
        frame.setSize(Math.min(1180, scr.width - 80), Math.min(760, scr.height - 80));
        frame.setMinimumSize(new Dimension(780, 520));
        frame.setLocationRelativeTo(null);
        frame.getContentPane().setBackground(BG);

        fillWindow();
        redirectConsoleToLog();
        frame.setVisible(true);

        showCard("home");
        wardrobeTab.refreshAvatar();
        startBackgroundWork();
    }

    /** Fills the window with the sidebar, the screens and the bar at the bottom, in the colours and fonts of now. */
    private void fillWindow() {
        cardLayout = new CardLayout();
        cards = new JPanel(cardLayout);
        // Build only the Home card now; the rest build the first time they're opened (faster startup).
        cards.add(pad(homeTab.buildHomeCard()), "home");
        builtCards.add("home");
        cardBuilders.put("profiles", profilesTab::buildProfilesTab);
        cardBuilders.put("mods",     contentTab::buildModsTab);
        cardBuilders.put("wardrobe", wardrobeTab::buildWardrobeTab);
        cardBuilders.put("worlds",   worldsTab::buildWorldsTab);
        cardBuilders.put("screenshots", screenshotsTab::build);
        cardBuilders.put("logs",     logsTab::buildLogsTab);
        cardBuilders.put("server",   serversTab::buildServerCard);
        cardBuilders.put("settings", settingsTab::buildSettingsTab);

        JPanel main = new JPanel(new BorderLayout());
        main.setBackground(BG);
        main.add(buildTopBar(), BorderLayout.NORTH);
        main.add(cards, BorderLayout.CENTER);
        main.add(buildPlayBar(), BorderLayout.SOUTH);

        frame.add(buildSidebar(), BorderLayout.WEST);
        frame.add(main, BorderLayout.CENTER);
    }

    /** Shows new colours and fonts right away by building the window again. */
    void restyle() {
        String card = currentCard, said = log.getText(), step = progress.getString();
        applyColors(config.colorTheme, config.accentColor);
        applyFontTheme(config.theme);
        setupTheme();
        frame.getContentPane().removeAll();
        frame.getContentPane().setBackground(BG);
        SwingUtilities.updateComponentTreeUI(frame);
        navButtons.clear();
        builtCards.clear();
        serversTab.serverLogs.values().forEach(serversTab::style);
        fillWindow();
        log.setText(said);
        gameRunner.updateLaunchUI();
        if (launchingCount > 0) progress.setString(step);
        if (pendingUpdate != null) { updateBtn.setText("Update to " + pendingUpdate.version()); updateBtn.setVisible(true); }
        showCard(card, false);
        wardrobeTab.refreshAvatar();
        accountsUi.refreshAccount();
        frame.revalidate();
        frame.repaint();
    }

    private void startBackgroundWork() {

        accountsUi.refreshAccount();
        versionsUi.loadVersions();
        String startCard = System.getenv("RC_CARD");
        if (startCard != null && !startCard.isBlank()) showCard(startCard);
        maybeScreenshot();
        checkForUpdate();
        // One shared copy of packs/shaders/schematics/screenshots for every profile.
        new Thread(() -> {
            SharedFolders.linkAll(config);
            SwingUtilities.invokeLater(contentTab::refreshMods);
        }, "share-folders").start();
        new Thread(() -> { Fabric.saveMissingProfiles(config); FastStart.dropOldFile(); }, "save-fabric").start();
        if (config.backupWorlds) backupAllWorlds();
        new Thread(() -> RealityModUpdates.refresh(ProfileWizard.REALITY_MODS_DIR), "reality-mod-updates").start();
    }

    /** On startup, check GitHub Releases; if a newer build exists, reveal the Update button. */
    void checkForUpdate() {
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

    /** Quietly backs up worlds that changed since their last backup, so Play rarely has to wait for one. */
    private void backupAllWorlds() {
        Thread t = new Thread(() -> {
            for (Config.Profile p : List.copyOf(config.profiles)) {
                if (profilesRunning.contains(p.name)) continue;
                try { WorldBackups.backupChanged(ROOT.resolve(p.gameDir), false); } catch (InterruptedException e) { return; }
            }
        }, "world-backups");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    interface LastStep { void run() throws Exception; }

    /** Closes games and servers so their worlds save, runs the last step, then quits the launcher. */
    void closeEverything(LastStep last) {
        JDialog wait = new JDialog(frame, "Reality Client", false);
        wait.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        JLabel text = new JLabel("Saving and closing your games and servers…");
        text.setBorder(new EmptyBorder(24, 28, 24, 28));
        wait.add(text);
        wait.pack();
        wait.setLocationRelativeTo(frame);
        if (!profilesRunning.isEmpty() || !serversTab.busyServers().isEmpty()) wait.setVisible(true);
        frame.setEnabled(false);
        new Thread(() -> {
            launchThreads.forEach((name, t) -> { if (!Launcher.isRunning(name)) t.interrupt(); });   // still downloading
            Thread servers = Thread.ofVirtual().start(ServerHost::stopAll);
            Launcher.stopAll();
            try { servers.join(); } catch (InterruptedException ignored) { }
            try {
                last.run();
                SwingUtilities.invokeAndWait(() -> { wait.dispose(); frame.setVisible(false); });
                System.exit(0);
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> { wait.dispose(); frame.setEnabled(true); info("Update failed: " + ex.getMessage()); });
            }
        }, "close-everything").start();
    }

    /** Closing the launcher closes every game and server it started, so ask first if there are any. */
    boolean okToClose() {
        List<String> open = new ArrayList<>(profilesRunning);
        for (String s : serversTab.busyServers()) open.add("Server: " + s);
        if (open.isEmpty()) return true;
        Object[] options = {"Close everything", "Cancel"};
        Object answer = ask("Do you really want to close Reality Client?\n"
                + "It will close all your running instances:\n\n• " + String.join("\n• ", open)
                + "\n\nWorlds are saved first, which can take a moment.",
                JOptionPane.WARNING_MESSAGE, "Close Reality Client?", options, options[1]);
        return options[0].equals(answer);
    }

    /** Download the update's installer and run it, then quit so it can replace the app. */
    void doUpdate(Updater.Update u) {
        if (!confirm("Update Reality Client to " + u.version() + " now?")) return;
        log.append("\nDownloading update " + u.version() + "…\n");
        new Thread(() -> {
            try {
                Path exe = Updater.downloadInstaller(u.exeUrl());
                SwingUtilities.invokeLater(() -> {
                    if (!okToClose()) return;
                    closeEverything(() -> new ProcessBuilder(exe.toAbsolutePath().toString()).start());
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> info("Update failed: " + ex.getMessage()));
            }
        }, "update-download").start();
    }

    /** If RC_SHOT is set, paint the window to that PNG (works even on a locked screen). */
    void maybeScreenshot() {
        String path = System.getenv("RC_SHOT");
        if (path == null || path.isBlank()) return;
        Timer t = new Timer(1100, e -> {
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

    JComponent pad(JComponent c) {
        c.setBorder(new EmptyBorder(18, 20, 14, 20));
        return c;
    }

    /** The app icon image: reality-content/icon.png if present, else a drawn fallback. */
    Image brandImage() {
        try {
            File f = new File("reality-content/icon.png");
            if (f.exists()) { BufferedImage b = ImageIO.read(f); if (b != null) return b; }
        } catch (Exception ignored) { }
        return makeAppIcon(64);
    }

    /** Loads a PNG scaled square, or null if the file isn't there. */
    ImageIcon loadScaledIcon(String path, int size) {
        try {
            File f = new File(path);
            if (!f.exists()) return null;
            BufferedImage b = ImageIO.read(f);
            if (b == null) return null;
            return new ImageIcon(b.getScaledInstance(size, size, Image.SCALE_SMOOTH));
        } catch (Exception e) { return null; }
    }

    /** A rounded gradient tile with centered white letters (e.g. "CU" for custom mods). */
    BufferedImage makeLetterTile(String letters, int s, Color col) {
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
    BufferedImage makeAppIcon(int s) {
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

    JComponent buildSidebar() {
        JPanel side = new JPanel();
        side.setBackground(SIDEBAR);
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(new EmptyBorder(18, 10, 12, 10));
        side.setPreferredSize(new Dimension(196, 10));

        ImageIcon logoIcon = loadScaledIcon("reality-content/logo.png", 30);
        JLabel logo = logoIcon != null
                ? new JLabel("Reality Client", logoIcon, SwingConstants.LEFT)
                : new JLabel("<html><span style='color:" + hex(ACCENT) + "'>❖</span> Reality <b>Client</b></html>");
        logo.setIconTextGap(8);
        logo.setForeground(TEXT);
        int size = 17, room = 196 - 20 - 6 - 30 - 8 - 6;       // sidebar without its edges, the picture and a bit of air
        do logo.setFont(font(DISPLAY_FAMILY, Font.BOLD, --size));
        while (size > 11 && logo.getFontMetrics(logo.getFont()).stringWidth("Reality Client") > room);     // some fonts are wide
        logo.setAlignmentX(Component.LEFT_ALIGNMENT);
        logo.setBorder(new EmptyBorder(4, 6, 18, 0));
        side.add(logo);

        for (String card : List.of("home", "profiles", "mods", "wardrobe", "worlds", "screenshots", "logs", "server", "settings")) {
            if (!card.equals("home")) side.add(Box.createVerticalStrut(4));
            side.add(navButton(card.equals("server") ? "Server" : cardTitle(card), card));
        }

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
        homeTab.playAccountLabel = muted("Sign in");
        chip.add(homeTab.playAccountLabel, BorderLayout.CENTER);
        JLabel caret = new JLabel(new GlyphIcon("chevron", 12));   // hints this switches accounts
        caret.setForeground(MUTED);
        chip.add(caret, BorderLayout.EAST);
        chip.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (config.accounts.isEmpty()) {
                    accountsUi.onSignIn();
                } else {
                    accountsUi.showAccountMenu(chip);
                }
            }
        });
        side.add(chip);
        return side;
    }

    JButton navButton(String text, String card) {
        NavButton b = new NavButton(text);
        b.setActionCommand(card);
        b.setNavIcon(new GlyphIcon(card, 18), navColor(card));
        b.setIconTextGap(12);
        b.addActionListener(e -> showCard(card));
        navButtons.add(b);
        return b;
    }

    /** A cheerful per-tab icon colour. */
    static Color navColor(String card) {
        return switch (card) {
            case "home"     -> new Color(0x4CAF50);  // green
            case "profiles" -> new Color(0x3B82F6);  // blue
            case "mods"     -> new Color(0xF97316);  // orange
            case "wardrobe" -> new Color(0xEC4899);  // pink
            case "worlds"   -> new Color(0x06B6D4);  // cyan
            case "screenshots" -> new Color(0x8BC34A);  // lime
            case "logs"     -> new Color(0xA855F7);  // purple
            case "server"   -> new Color(0x14B8A6);  // teal
            case "settings" -> new Color(0xF5B301);  // amber
            default          -> ACCENT;
        };
    }

    /** A slim top bar: a Back button (history-aware) + the current page name. */
    JComponent buildTopBar() {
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
        backButton.addMouseListener(new MouseAdapter() {
            public void mouseEntered(MouseEvent e) { if (backButton.isEnabled()) backButton.setBackground(SELHOVER); }
            public void mouseExited(MouseEvent e)  { backButton.setBackground(SEL); }
        });

        crumbLabel = new JLabel("Play");
        crumbLabel.setForeground(MUTED);
        crumbLabel.setFont(font(DISPLAY_FAMILY, Font.BOLD, 13));

        bar.add(backButton, BorderLayout.WEST);
        bar.add(crumbLabel, BorderLayout.CENTER);
        updateBackButton();
        return bar;
    }

    static String cardTitle(String card) {
        switch (card) {
            case "home":     return "Play";
            case "profiles": return "Profiles";
            case "mods":     return "Content";
            case "wardrobe": return "Wardrobe";
            case "worlds":   return "Worlds";
            case "screenshots": return "Screenshots";
            case "logs":     return "Logs";
            case "server":   return "Host Server";
            case "settings": return "Settings";
            default:         return card;
        }
    }

    void updateBackButton() {
        if (backButton != null) {
            boolean can = !navHistory.isEmpty();
            backButton.setEnabled(can);
            backButton.setForeground(can ? TEXT : new Color(MUTED.getRed(), MUTED.getGreen(), MUTED.getBlue(), 110));
            // when enabled it reads as a pill; when there's nowhere to go, it blends into the bar
            backButton.setContentAreaFilled(can);
            backButton.setBackground(can ? SEL : BG);
            backButton.setCursor(Cursor.getPredefinedCursor(can ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
        }
        if (crumbLabel != null) crumbLabel.setText(cardTitle(currentCard));
    }

    void goBack() {
        if (navHistory.isEmpty()) return;
        showCard(navHistory.pop(), false);
    }

    void showCard(String card) { showCard(card, true); }

    /** Build a tab the first time it's opened (lazy construction for faster startup). */
    void ensureCardBuilt(String card) {
        if (builtCards.contains(card)) return;
        Supplier<JComponent> builder = cardBuilders.get(card);
        if (builder == null) return;
        cards.add(pad(builder.get()), card);
        builtCards.add(card);
    }

    void showCard(String card, boolean record) {
        if (record && !card.equals(currentCard)) {
            navHistory.push(currentCard);
            if (navHistory.size() > 50) navHistory.removeLast();
        }
        currentCard = card;
        ensureCardBuilt(card);
        cardLayout.show(cards, card);
        for (NavButton b : navButtons) b.setActive(b.getActionCommand().equals(card));
        if (card.equals("profiles") || card.equals("home")) profilesTab.refreshProfiles();
        if (card.equals("mods")) contentTab.refreshMods();
        if (card.equals("worlds")) worldsTab.refreshWorlds();
        if (card.equals("screenshots")) screenshotsTab.refresh();
        if (card.equals("logs")) logsTab.refreshLogs();
        if (card.equals("server")) { if (serversTab.serverCardLayout != null) serversTab.serverCardLayout.show(serversTab.serverCards, "list"); serversTab.refreshServers(); }
        updateBackButton();
    }

    // =============================================================== play bar

    JComponent buildPlayBar() {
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

    /** A small rounded badge/pill with centered text (type labels, etc.). */
    JComponent badge(String text, Color bg, Color fg) {
        JLabel l = new JLabel(text) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g);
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
    JButton iconGhost(Icon icon, String tip) {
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

    JComboBox<String> makeProfileBox(Runnable onChange) {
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
                profilesTab.refreshProfiles();     // keep Home/Profiles and the other pickers in sync
                onChange.run();
            }
        });
        return box;
    }

    JComponent profilePicker(JComboBox<String> box) {
        JPanel p = clear(new FlowLayout(FlowLayout.LEFT, 8, 0));
        p.add(muted("Profile"));
        p.add(box);
        return p;
    }

    void fillProfileBox(JComboBox<String> box) {
        syncingProfileBox = true;
        box.removeAllItems();
        for (Config.Profile p : config.profiles) box.addItem(p.name);
        box.setSelectedItem(config.selectedProfile);
        syncingProfileBox = false;
    }

    /** Native Windows Explorer "open" dialog. Returns the picked files, or empty if cancelled. */
    File[] pickFilesNative(String title, boolean multi, String... exts) {
        FileDialog fd = new FileDialog(frame, title, FileDialog.LOAD);
        if (exts != null && exts.length > 0) {
            // NOTE: do NOT call fd.setFile("*.png;*.gif") — the native Windows dialog
            // treats that as a literal name pattern and hides every file (only folders show).
            // FilenameFilter is honoured on macOS/Linux and ignored on Windows, so on Windows
            // all files show and we validate the extension after the pick instead.
            final Set<String> set = new HashSet<>();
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
    File pickFileNative(String title, String... exts) {
        File[] f = pickFilesNative(title, false, exts);
        return f.length == 0 ? null : f[0];
    }

    /**
     * Save a picked static image to dest as a real PNG. A .png source is copied byte-for-byte;
     * anything else (webp, jpg, bmp…) is re-encoded from the already-decoded image so Minecraft
     * — which only reads PNG — gets valid pixels, not raw bytes under a .png name.
     */
    void writeStaticPng(File src, BufferedImage img, Path dest) throws IOException {
        if (src.getName().toLowerCase().endsWith(".png")) {
            Files.copy(src.toPath(), dest, StandardCopyOption.REPLACE_EXISTING);
        } else {
            ImageIO.write(img, "png", dest.toFile());
        }
    }

    /** Open an arbitrary folder (creating it first) in the system file manager. */
    void openFolderPath(Path dir) {
        try {
            Files.createDirectories(dir);
            Path abs = dir.toAbsolutePath().normalize();
            if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
                // Straight to File Explorer (Desktop.open can do nothing on some Windows setups).
                new ProcessBuilder("explorer.exe", abs.toString()).start();
            } else {
                Desktop.getDesktop().open(abs.toFile());
            }
        } catch (Exception ex) {
            info("Couldn't open that folder: " + ex.getMessage());
        }
    }

    // ========================================================= CONTENT tabs
    //  Shaders, Texture Packs, Worlds and Logs — each works on the active
    //  profile's game folder (run/<gameDir>/{shaderpacks,resourcepacks,saves,logs}).

    /** The active profile's game directory (where mods/worlds/packs/logs live). */
    Path gameDir() { return ROOT.resolve(config.selected().gameDir); }

    /** Open one of the active profile's sub-folders in the system file manager. */
    void openSub(String sub) {
        openFolderPath(gameDir().resolve(sub));
    }

    // -------------------------------------- shared helper: copy pack archives

    void copyPacks(File[] files, String sub) {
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

    // -------------------------------------------------- content tab helpers

    /** A rounded card in the panel colour, with an outline when border isn't null. */
    JPanel roundCard(Color border) {
        JPanel card = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = smooth(g);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                if (border != null) outline(g2, this, border, 1.5f, 14);
                g2.dispose();
            }
        };
        card.setOpaque(false);
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        return card;
    }

    /** The most memory a game or server may get: what this computer has, minus 2 GB for everything else. */
    static final int MAX_RAM_GB = maxRamGb();
    private static int maxRamGb() {
        try {
            long bytes = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
            return (int) Math.max(2, Math.min(32, Math.round(bytes / (double) (1L << 30)) - 2));
        } catch (Throwable unknown) { return 16; }
    }

    static JSlider ramSlider(int gb) { return new JSlider(1, MAX_RAM_GB, Math.max(1, Math.min(MAX_RAM_GB, gb))); }

    static long modMs(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (Exception e) { return 0; }
    }

    static void onType(JTextField field, Runnable changed) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { changed.run(); }
            public void removeUpdate(DocumentEvent e) { changed.run(); }
            public void changedUpdate(DocumentEvent e) { }
        });
    }

    /** Sorts files by date. Every date is read once, not again for each comparison. */
    static void newestFirst(List<Path> files) {
        Map<Path, Long> time = new HashMap<>();
        for (Path f : files) time.put(f, modMs(f));
        files.sort(Comparator.comparing(time::get, Comparator.reverseOrder()));
    }

    static String ago(Path p) {
        long t = modMs(p);
        if (t <= 0) return "unknown";
        return new SimpleDateFormat("MMM d, yyyy").format(new java.util.Date(t));
    }

    static String humanSize(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format("%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format("%.1f MB", m);
        return String.format("%.2f GB", m / 1024.0);
    }

    static long dirSize(Path p) {
        try {
            if (Files.isRegularFile(p)) return Files.size(p);
            try (Stream<Path> s = Files.walk(p)) {
                return s.filter(Files::isRegularFile).mapToLong(f -> {
                    try { return Files.size(f); } catch (Exception e) { return 0L; }
                }).sum();
            }
        } catch (Exception e) { return 0L; }
    }

    static void deleteRecursively(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            IOException failed = null;
            for (Path x : s.sorted(Comparator.reverseOrder()).toList()) {
                try { Files.deleteIfExists(x); } catch (IOException e) { if (failed == null) failed = e; }
            }
            if (failed != null) throw new IOException("a file is in use. Close Minecraft and try again", failed);
        }
    }

    // ---- little UI helpers ----

    JLabel muted(String t) { JLabel l = new JLabel(t); l.setForeground(MUTED); return l; }

    JPanel row() {
        JPanel p = clear(new FlowLayout(FlowLayout.LEFT, 8, 4));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        return p;
    }

    JLabel heading(String title, String sub) {
        JLabel l = label("<html><b style='font-size:20px'>" + title
                + "</b> &nbsp; <font color='" + hex(MUTED) + "' style='font-size:13px'>" + sub + "</font></html>", TEXT, font(DISPLAY_FAMILY, Font.PLAIN, 15));
        return l;
    }

    JButton bigButton(String t) {
        RoundButton b = new RoundButton(t, ACCENT);
        b.setFont(font(DISPLAY_FAMILY, Font.BOLD, 21));
        b.setPreferredSize(new Dimension(190, 56));
        return b;
    }

    JButton smallButton(String t) {
        RoundButton b = new RoundButton(t, FIELD);
        b.setForeground(TEXT);
        b.setFont(font(UI_FAMILY, Font.BOLD, 15));
        b.setPreferredSize(new Dimension(b.getPreferredSize().width, 40));
        return b;
    }

    /** Show a dialog that always sits on top (so it can't hide behind a fullscreen game and freeze the UI). */
    void showTop(JOptionPane pane, String title) {
        JDialog d = pane.createDialog(frame, title);
        d.setAlwaysOnTop(true);
        d.toFront();
        d.setVisible(true);
        d.dispose();
    }

    /** Asks something with its own buttons. Returns the one that was pressed, or something else when it was closed. */
    Object ask(Object body, int type, String title, Object[] buttons, Object first) {
        JOptionPane pane = new JOptionPane(body, type, JOptionPane.DEFAULT_OPTION, null, buttons, first);
        showTop(pane, title);
        return pane.getValue();
    }

    void showRunning() {
        int n = profilesRunning.size();
        if (runningLabel != null) runningLabel.setText(n == 0 ? "No running instances" : n + (n == 1 ? " running instance" : " running instances"));
    }

    interface Work { String run() throws Exception; }

    /** Runs something slow in the background, then does "after" and shows what the work returned. */
    void work(String name, Work w, Runnable after) {
        new Thread(() -> {
            String msg;
            try { msg = w.run(); } catch (Exception ex) { msg = "That didn't work: " + ex.getMessage() + "."; }
            String done = msg;
            SwingUtilities.invokeLater(() -> { after.run(); info(done); });
        }, name).start();
    }

    void info(String msg) {
        showTop(new JOptionPane(msg, JOptionPane.INFORMATION_MESSAGE), "Reality Client");
    }
    boolean confirm(String msg) {
        JOptionPane pane = new JOptionPane(msg, JOptionPane.QUESTION_MESSAGE, JOptionPane.YES_NO_OPTION);
        showTop(pane, "Confirm");
        Object v = pane.getValue();
        return v instanceof Integer && (Integer) v == JOptionPane.YES_OPTION;
    }

    // --------------------------------------------------- console -> log pane

    void redirectConsoleToLog() {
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
        logFlushTimer = new Timer(120, e -> flushLog());
        logFlushTimer.start();
    }

    /** Append all buffered console output at once and keep the pane bounded. Runs on the EDT. */
    void flushLog() {
        if (log == null) return;
        String chunk;
        synchronized (logBuffer) {
            if (logBuffer.length() == 0) return;
            chunk = logBuffer.toString();
            logBuffer.setLength(0);
        }
        log.append(chunk);
        Document doc = log.getDocument();
        int over = doc.getLength() - LOG_MAX_CHARS;
        if (over > 0) {
            try { doc.remove(0, over); } catch (BadLocationException ignored) { }
        }
        log.setCaretPosition(log.getDocument().getLength());
    }
}
