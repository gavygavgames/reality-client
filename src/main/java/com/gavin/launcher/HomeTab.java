package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The Home screen: welcome banner, the big play card and quick info cards. */
final class HomeTab {
    final LauncherGui app;
    HomeTab(LauncherGui app) { this.app = app; }

    JPanel homeProfileHost;
    JComponent homeRoot;                 // Home screen root (paints the main-menu background image)
    JLabel playCardName, playCardSub;   // big "Selected profile" play card on Home
    JComponent playCard;                 // the card itself (repainted when its banner changes)
    JLabel homeWelcome;
    JLabel heroName;
    JLabel heroAvatar;
    JComboBox<String> heroAccountBox;
    JLabel playAccountLabel;

    // =============================================================== Home card

    JComponent buildHomeCard() {
        JPanel root = new JPanel(new BorderLayout(0, 12)) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                java.awt.image.BufferedImage bg = app.profilesTab.stillImage(app.config.menuBackground);
                if (bg != null) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    double scl = Math.max(getWidth() / (double) bg.getWidth(), getHeight() / (double) bg.getHeight());
                    int bw = (int) (bg.getWidth() * scl), bh = (int) (bg.getHeight() * scl);
                    g2.drawImage(bg, (getWidth() - bw) / 2, (getHeight() - bh) / 2, bw, bh, null);
                    g2.setColor(new Color(BG.getRed(), BG.getGreen(), BG.getBlue(), 175));   // dark scrim so cards/text stay readable
                    g2.fillRect(0, 0, getWidth(), getHeight());
                    g2.dispose();
                }
            }
        };
        root.setOpaque(false);
        homeRoot = root;

        // ---- account hero (avatar + username + account switcher) ----
        GradientPanel hero = new GradientPanel(HERO1, HERO2);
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
        heroMid.add(app.accountsUi.buildAccountPill());
        heroMid.add(Box.createVerticalStrut(8));
        app.updateBtn = app.smallButton("Update available");
        app.updateBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        app.updateBtn.setMaximumSize(new Dimension(190, 32));
        app.updateBtn.setVisible(false);   // only appears when there's an update
        app.updateBtn.addActionListener(e -> { if (app.pendingUpdate != null) app.doUpdate(app.pendingUpdate); });
        heroMid.add(app.updateBtn);
        hero.add(heroMid, BorderLayout.CENTER);

        ImageIcon heroLogoIcon = app.loadScaledIcon("reality-content/logo.png", 64);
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
        JPanel news = new JPanel(new BorderLayout());
        news.setOpaque(false);
        news.setBorder(new EmptyBorder(12, 0, 0, 0));
        news.setAlignmentX(Component.LEFT_ALIGNMENT);
        news.setVisible(false);
        topStack.add(news);
        News.load(app, news);
        root.add(topStack, BorderLayout.NORTH);

        // ---- profile rows ----
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        JLabel yourProfiles = app.muted("Your profiles");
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

        JButton javaTab = app.smallButton("Java");
        JButton bedrockTab = app.smallButton("Bedrock");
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
        JButton manageBtn = app.smallButton("Manage All Profiles");
        JButton addModsBtn = app.smallButton("Add Mods");
        manageBtn.addActionListener(e -> app.showCard("profiles"));
        addModsBtn.addActionListener(e -> app.showCard("mods"));
        app.runningLabel = app.muted("No running instances");
        app.runningLabel.setBorder(new EmptyBorder(0, 10, 0, 0));
        actionBar.add(manageBtn);
        actionBar.add(addModsBtn);
        actionBar.add(app.runningLabel);
        south.add(actionBar, BorderLayout.NORTH);

        app.log = new JTextArea();
        app.log.setEditable(false);
        app.log.setBackground(PANEL);
        app.log.setForeground(TEXT);
        app.log.setCaretColor(TEXT);
        app.log.setFont(font(Font.MONOSPACED, Font.PLAIN, 12));
        app.log.setBorder(new EmptyBorder(8, 10, 8, 10));
        app.log.setText("Welcome to Reality Client.\n");
        // Log panel removed from Home (the Logs tab covers logs). The JTextArea stays in memory
        // so progress messages written via log.append / redirected stdout still have a sink.
        root.add(south, BorderLayout.SOUTH);
        return root;
    }

    /** A rounded info card for the Home side column, with an accent title; add body after. */
    JPanel homeInfoCard(String title) {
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
    JComponent statLine(String k, String v) {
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
    JComponent bedrockRow(String title, String family) {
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
            try { Bedrock.launch(family); app.log.append("Launching Bedrock (" + title + ")…\n"); }
            catch (Exception ex) { app.info("Couldn't launch Bedrock: " + ex.getMessage()); }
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
    void updateWelcome() {
        if (homeWelcome == null) return;
        homeWelcome.setText(app.config.selectedProfile == null || app.config.selectedProfile.isBlank()
                ? "" : "Playing " + app.config.selectedProfile);
        updatePlayCard();
    }

    /** The big "Selected profile" card on Home: profile name, specs, and a large Play button. */
    JComponent buildPlayCard() {
        JPanel card = new JPanel(new BorderLayout(16, 0)) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(PANEL);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 16, 16);
                // selected profile's background photo (cover-fit, clipped, with a dark overlay for text)
                Config.Profile sp = app.config.selected();
                java.awt.image.BufferedImage banner = sp == null ? null : app.profilesTab.bannerFor(sp.bannerPath);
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

        JButton play = app.bigButton("Play");
        play.addActionListener(e -> app.gameRunner.onPlay());
        JPanel east = new JPanel(new GridBagLayout());
        east.setOpaque(false);
        east.add(play);
        card.add(east, BorderLayout.EAST);
        playCard = card;

        updatePlayCard();
        return card;
    }

    void updatePlayCard() {
        if (playCard != null) playCard.repaint();   // refresh the background photo
        if (playCardName == null) return;
        Config.Profile p = app.config.selected();
        if (p == null) { playCardName.setText("No profile"); playCardSub.setText(""); return; }
        playCardName.setText(p.name);
        String loader = "fabric".equalsIgnoreCase(p.loader) ? "Fabric" : "Vanilla";
        String sub = p.version + " · " + loader + " · " + Math.max(1, p.ramMb / 1024) + " GB";
        int mods = countMods(p);
        if (mods > 0) sub += " · " + mods + (mods == 1 ? " mod" : " mods");
        playCardSub.setText(sub);
    }

    /** Count enabled .jar mods in a profile's mods folder (0 if none / not Fabric). */
    int countMods(Config.Profile p) {
        try {
            Path mods = LauncherGui.ROOT.resolve(p.gameDir).resolve("mods");
            if (!Files.isDirectory(mods)) return 0;
            try (Stream<Path> s = Files.list(mods)) {
                return (int) s.filter(f -> f.getFileName().toString().toLowerCase().endsWith(".jar")).count();
            }
        } catch (Exception e) { return 0; }
    }
}
