package com.gavin.launcher;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static com.gavin.launcher.Theme.*;

/** The "Browse Modrinth" window for finding and installing mods. */
final class ModrinthBrowser {
    final LauncherGui app;
    ModrinthBrowser(LauncherGui app) { this.app = app; }

    // ------------------------------------------------- Modrinth browser + optimization pack

    static final String[] OPTIMIZATION_SLUGS = {
            "sodium", "lithium", "ferrite-core", "entityculling", "immediatelyfast", "modernfix"
    };

    void browseModrinth() {
        Config.Profile p = app.config.selected();
        JDialog d = new JDialog(app.frame, "Mod Catalog — " + p.version, true);
        d.setSize(940, 640);
        d.setLocationRelativeTo(app.frame);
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
        JButton go = app.smallButton("Search");
        JPanel searchWrap = new JPanel(new BorderLayout(8, 0));
        searchWrap.setOpaque(false);
        searchWrap.add(q, BorderLayout.CENTER);
        searchWrap.add(go, BorderLayout.EAST);

        JButton prev = app.smallButton("Prev");
        JButton next = app.smallButton("Next");
        JLabel pageLbl = app.muted("");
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
            results.add(app.muted("  Searching…"));
            results.revalidate(); results.repaint();
            new Thread(() -> {
                try {
                    List<Mods.Result> hits = Mods.search(query[0], category[0], environment[0], offset[0]);
                    int total = Mods.lastTotalHits;
                    SwingUtilities.invokeLater(() -> {
                        results.removeAll();
                        if (hits.isEmpty()) results.add(app.muted("  No results."));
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
                        results.removeAll(); results.add(app.muted("  Search failed: " + ex.getMessage()));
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

    JComponent filterHeader(String t) {
        JLabel l = new JLabel(t.toUpperCase());
        l.setForeground(ACCENT);
        l.setFont(font(DISPLAY_FAMILY, Font.BOLD, 12));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(new EmptyBorder(2, 0, 4, 0));
        return l;
    }

    JToggleButton filterChip(String text, boolean selected) {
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
    JComponent catalogRow(Mods.Result r, Config.Profile p) {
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
        JLabel sub = app.muted(descTxt);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel dl = app.muted((r.downloads > 0 ? String.format("%,d downloads", r.downloads) : "")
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
                    Path dir = LauncherGui.ROOT.resolve(p.gameDir).resolve("mods");
                    String f = Mods.installMod(r.slug, dir, p.version);
                    Mods.ensureDependencies(dir, p.version);
                    System.out.println("installed from Modrinth: " + f);
                    SwingUtilities.invokeLater(() -> { markDone.run(); app.contentTab.refreshMods(); });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        install.setText("Install"); install.setEnabled(true);
                        ep.removeAll(); ep.add(install); ep.revalidate(); ep.repaint();
                        app.info("Couldn't install " + r.title + ": " + ex.getMessage());
                    });
                }
            }, "modrinth-install").start();
        });
        ep.add(install);
        card.add(ep, BorderLayout.EAST);
        return card;
    }

    /** True if a mod matching this Modrinth slug is already in the profile's mods folder (enabled or disabled). */
    boolean catalogInstalled(String slug, Config.Profile p) {
        if (slug == null || slug.isBlank()) return false;
        try {
            Path mods = LauncherGui.ROOT.resolve(p.gameDir).resolve("mods");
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
    ImageIcon placeholderIcon(int s) {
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

    void loadModIcon(String url, int size, JLabel label) {
        if (url == null || url.isBlank()) return;
        String key = url + "@" + size;
        ImageIcon cached = app.contentTab.modIconCache.get(key);
        if (cached != null) { label.setIcon(cached); return; }   // already fetched — no network
        new Thread(() -> {
            try {
                java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URI(url).toURL().openConnection();
                con.setRequestProperty("User-Agent", "RealityClient/" + LauncherGui.VERSION);
                con.setConnectTimeout(7000);
                con.setReadTimeout(7000);
                con.setInstanceFollowRedirects(true);
                java.awt.image.BufferedImage img;
                try (java.io.InputStream in = con.getInputStream()) { img = ImageIO.read(in); }
                if (img != null) {
                    ImageIcon icon = new ImageIcon(img.getScaledInstance(size, size, Image.SCALE_SMOOTH));
                    app.contentTab.modIconCache.put(key, icon);
                    SwingUtilities.invokeLater(() -> label.setIcon(icon));
                }
            } catch (Exception ignored) { }   // webp/unreadable icons just keep the placeholder
        }, "mod-icon").start();
    }

    static String htmlEsc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
