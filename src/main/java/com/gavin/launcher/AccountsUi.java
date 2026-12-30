package com.gavin.launcher;

import com.google.gson.JsonObject;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.gavin.launcher.Theme.*;

/** Microsoft accounts: sign in/out, the account picker and player-head icons. */
final class AccountsUi {
    final LauncherGui app;
    AccountsUi(LauncherGui app) { this.app = app; }

    JLabel accountStatus;
    JButton signInOutButton;
    JComboBox<String> accountBox;
    JLabel accountPillAvatar, accountPillName;   // Dawn-style account picker pill
    boolean updatingAccounts = false;   // guards combo listeners during programmatic refill
    JDialog codeDialog;
    Config.Account pickResult;     // result of the account chooser dialog
    boolean pickAddRequested;      // chooser's "Add another account" was clicked

    // ------------------------------------------------- Microsoft sign-in

    /** Sidebar chip: open the Google-style account chooser to switch/add accounts. */
    void showAccountMenu(Component anchor) {
        Config.Account chosen = pickAccount("Choose an account", app.config.accounts);
        if (chosen != null) {
            app.config.activeAccount = chosen.name;
            app.config.save();
            refreshAccount();
        }
    }

    /**
     * A Google-style account chooser: a list of your accounts (click one to pick it)
     * plus "Add another account". Modal; returns the chosen account, or null if the
     * dialog was cancelled or "add" was picked (in which case the sign-in flow starts).
     */
    Config.Account pickAccount(String title, java.util.List<Config.Account> options) {
        pickResult = null;
        pickAddRequested = false;

        JDialog d = new JDialog(app.frame, title, true);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(20, 20, 18, 20));
        d.setContentPane(root);

        JLabel h = new JLabel(title);
        h.setForeground(TEXT);
        h.setFont(font(DISPLAY_FAMILY, Font.BOLD, 19));
        JLabel sub = app.muted("Pick which Microsoft account to use");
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
        Config.Account active = app.config.activeAcct();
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
        d.setLocationRelativeTo(app.frame);
        d.setAlwaysOnTop(true);   // never hide behind a fullscreen game (that froze the launcher)
        d.toFront();
        d.setVisible(true);   // blocks until a row is clicked or the dialog is closed

        if (pickAddRequested) { onSignIn(); return null; }
        return pickResult;
    }

    /** One clickable row in the account chooser: avatar tile + name + subline. */
    JComponent accountRow(String name, String subline, boolean active, Runnable onClick) {
        JPanel card = new JPanel(new BorderLayout(12, 0));
        card.setBackground(active ? SEL : PANEL);
        card.setBorder(new EmptyBorder(10, 12, 10, 12));
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        boolean isAdd = subline != null && subline.startsWith("Sign in");
        String initial = name.isBlank() ? "?" : name.substring(0, 1).toUpperCase();
        JLabel tile = new JLabel(new ImageIcon(app.makeLetterTile(isAdd ? "+" : initial, 36,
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
        JLabel sb = app.muted(subline);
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

    void refreshAccount() {
        Config.Account a = app.config.activeAcct();
        boolean signed = a != null;
        if (accountStatus != null)
            accountStatus.setText(signed ? "   Active: " + a.name
                                         : "   Not signed in");
        if (signInOutButton != null)
            signInOutButton.setText("Add account");
        updatingAccounts = true;
        if (accountBox != null) {
            accountBox.removeAllItems();
            for (Config.Account acc : app.config.accounts) accountBox.addItem(acc.name);
            if (signed) accountBox.setSelectedItem(a.name);
            accountBox.setEnabled(!app.config.accounts.isEmpty());
        }
        updatingAccounts = false;
        if (app.homeTab.playAccountLabel != null)
            app.homeTab.playAccountLabel.setText(signed ? a.name + " · online" : "Sign in");
        // hero (Dawn-style account panel) — show the account's Minecraft head
        if (app.homeTab.heroName != null) app.homeTab.heroName.setText(signed ? a.name : "Not signed in");
        if (accountPillName != null) accountPillName.setText(signed ? a.name : "Not signed in");
        loadAccountHeads();
        updatingAccounts = true;
        if (app.homeTab.heroAccountBox != null) {
            app.homeTab.heroAccountBox.removeAllItems();
            for (Config.Account acc : app.config.accounts) app.homeTab.heroAccountBox.addItem(acc.name);
            app.homeTab.heroAccountBox.addItem("+ Sign in");
            if (signed) app.homeTab.heroAccountBox.setSelectedItem(a.name);
        }
        updatingAccounts = false;
        app.homeTab.updateWelcome();
    }

    /** Dawn-style account picker: avatar head + name + chevron; click opens the account menu. */
    JComponent buildAccountPill() {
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

    void showAccountMenu(JComponent anchor) {
        JPopupMenu menu = new JPopupMenu();
        for (Config.Account acc : app.config.accounts) {
            JMenuItem it = new JMenuItem(acc.name);
            if (acc.name.equals(app.config.activeAccount)) it.setFont(it.getFont().deriveFont(Font.BOLD));
            it.addActionListener(ev -> { app.config.activeAccount = acc.name; app.config.save(); refreshAccount(); });
            menu.add(it);
        }
        if (!app.config.accounts.isEmpty()) menu.addSeparator();
        JMenuItem add = new JMenuItem("Add account…");
        add.addActionListener(ev -> onSignIn());
        menu.add(add);
        if (!app.config.accounts.isEmpty()) {
            JMenuItem rm = new JMenuItem("Remove \"" + app.config.activeAccount + "\"");
            rm.addActionListener(ev -> onSignOut());
            menu.add(rm);
        }
        menu.show(anchor, 0, anchor.getHeight() + 2);
    }

    final java.util.Map<String, java.awt.image.BufferedImage> headImgCache = new java.util.concurrent.ConcurrentHashMap<>();

    /** Scale the 8×8 head crisply (nearest-neighbor) so it stays pixel-sharp like Minecraft. */
    ImageIcon scaledHead(java.awt.image.BufferedImage b, int size) {
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.drawImage(b, 0, 0, size, size, null);
        g.dispose();
        return new ImageIcon(out);
    }

    /** Crop a player's face (+ hat overlay) from their skin PNG into an 8×8 head image. */
    java.awt.image.BufferedImage renderHead(java.awt.image.BufferedImage skin) {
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
    /** Whole skins of the accounts, by uuid, once their head was loaded. */
    final java.util.Map<String, BufferedImage> fullSkin = new java.util.concurrent.ConcurrentHashMap<>();

    void forgetSkin(String uuid) { fullSkin.remove(uuid.replace("-", "")); headImgCache.remove(uuid.replace("-", "")); }

    BufferedImage activeSkin() {
        Config.Account a = app.config.activeAcct();
        return a == null || a.uuid == null ? null : fullSkin.get(a.uuid.replace("-", ""));
    }

    void loadAccountHeads() {
        JLabel[] labels = { app.homeTab.heroAvatar, accountPillAvatar, app.avatar };
        int[] sizes = { 72, 26, 36 };
        for (int i = 0; i < labels.length; i++)
            if (labels[i] != null) labels[i].setIcon(heroAvatarIcon(sizes[i]));
        boolean own = app.config.skinPath != null && !app.config.skinPath.isBlank();   // the picked avatar wins
        Config.Account a = app.config.activeAcct();
        if (a == null || a.uuid == null || a.uuid.isBlank()) return;
        String uuid = a.uuid.replace("-", "");
        Runnable apply = () -> {
            java.awt.image.BufferedImage b = headImgCache.get(uuid);
            if (b == null || own) return;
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
                con.setRequestProperty("User-Agent", "RealityClient/" + LauncherGui.VERSION);
                con.setConnectTimeout(8000); con.setReadTimeout(8000);
                con.setInstanceFollowRedirects(true);
                java.awt.image.BufferedImage skin;
                try (java.io.InputStream in = con.getInputStream()) { skin = ImageIO.read(in); }
                if (skin != null) { fullSkin.put(uuid, Gif.scaled(skin, skin.getWidth(), skin.getHeight())); headImgCache.put(uuid, renderHead(skin)); SwingUtilities.invokeLater(apply); }
            } catch (Exception ignored) { }   // offline / no skin → keep the fallback tile
        }, "account-head").start();
    }

    /** The hero avatar: your skin face if set, else a red tile with your initial. */
    ImageIcon heroAvatarIcon(int size) {
        ImageIcon skin = app.wardrobeTab.makeAvatar(app.config.skinPath, size);
        if (skin != null) return skin;
        Config.Account a = app.config.activeAcct();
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

    void onSignOut() {   // removes the active account
        Config.Account a = app.config.activeAcct();
        if (a == null) return;
        if (!app.confirm("Remove account \"" + a.name + "\"?")) return;
        app.config.accounts.remove(a);
        app.config.activeAccount = app.config.accounts.isEmpty() ? "" : app.config.accounts.get(0).name;
        app.config.save();
        refreshAccount();
    }

    void onSignIn() {     // adds a new account (uses the built-in app ID; no setup needed)
        if (app.settingsTab.clientIdField != null) {
            String typed = app.settingsTab.clientIdField.getText().trim();
            if (!typed.isEmpty()) { app.config.azureClientId = typed; app.config.save(); }
        }
        final String cid = app.clientId();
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
                app.config.putAccount(new Config.Account(signedIn.name, signedIn.uuid, signedIn.refreshToken));
                app.config.save();
                SwingUtilities.invokeLater(() -> { closeCodeDialog(); refreshAccount(); app.info("Signed in as " + signedIn.name + "!"); });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> { closeCodeDialog(); app.info("Sign-in failed: " + ex.getMessage()); });
            } finally {
                SwingUtilities.invokeLater(() -> signInOutButton.setEnabled(true));
            }
        }, "ms-signin").start();
    }

    void showCodeDialog(Auth.DeviceCode dc) {
        try { Desktop.getDesktop().browse(java.net.URI.create(dc.verificationUri)); } catch (Exception ignored) { }
        codeDialog = new JDialog(app.frame, "Sign in with Microsoft", false);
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
        JButton copy = app.smallButton("Copy code");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(dc.userCode), null));
        JButton open = app.smallButton("Open page");
        open.addActionListener(e -> {
            try { Desktop.getDesktop().browse(java.net.URI.create(dc.verificationUri)); } catch (Exception ignored) { }
        });
        btns.add(copy); btns.add(open);

        JLabel tip = app.muted("<html>Tip: already signed into Microsoft in your browser? Open the page in a<br>"
                + "private / incognito window to pick the email freely.</html>");
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel status = app.muted("Waiting for you to finish in the browser…");
        status.setAlignmentX(Component.LEFT_ALIGNMENT);

        p.add(l1); p.add(Box.createVerticalStrut(10)); p.add(code);
        p.add(Box.createVerticalStrut(10)); p.add(btns);
        p.add(Box.createVerticalStrut(14)); p.add(l3);
        p.add(Box.createVerticalStrut(10)); p.add(tip);
        p.add(Box.createVerticalStrut(12)); p.add(status);

        codeDialog.setContentPane(p);
        codeDialog.pack();
        codeDialog.setLocationRelativeTo(app.frame);
        codeDialog.setVisible(true);
    }

    void closeCodeDialog() {
        if (codeDialog != null) { codeDialog.dispose(); codeDialog = null; }
    }
}
