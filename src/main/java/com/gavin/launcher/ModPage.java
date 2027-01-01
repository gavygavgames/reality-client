package com.gavin.launcher;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.HyperlinkEvent;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.net.URI;

import static com.gavin.launcher.Theme.*;

/** The full page of one Modrinth project: pictures, the whole description and an Install button. */
final class ModPage {
    private ModPage() { }

    private static final int PICTURE_H = 190, MAX_PICTURES = 10;

    static void show(LauncherGui app, Window owner, Mods.Result r, JComponent install) {
        JDialog d = new JDialog(owner, r.title, Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(14, 16, 14, 16));
        root.setBackground(BG);
        d.setContentPane(root);

        JPanel head = new JPanel(new BorderLayout(14, 0));
        head.setOpaque(false);
        JLabel icon = new JLabel(app.modrinthBrowser.placeholderIcon(64));
        app.modrinthBrowser.loadModIcon(r.iconUrl, 64, icon);
        head.add(icon, BorderLayout.WEST);
        JLabel title = new JLabel("<html><b style='font-size:16px'>" + ModrinthBrowser.htmlEsc(r.title) + "</b><br>"
                + "<font color='" + hex(MUTED) + "'>by " + ModrinthBrowser.htmlEsc(r.author) + "  ·  "
                + String.format("%,d", r.downloads) + " downloads</font></html>");
        title.setForeground(TEXT);
        head.add(title, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 10));
        buttons.setOpaque(false);
        JButton web = app.smallButton("Open website");
        web.addActionListener(e -> browse(app, "https://modrinth.com/project/" + r.slug));
        buttons.add(web);
        buttons.add(install);
        head.add(buttons, BorderLayout.EAST);
        root.add(head, BorderLayout.NORTH);

        JPanel pictures = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        pictures.setBackground(BG);
        JScrollPane strip = new JScrollPane(pictures, JScrollPane.VERTICAL_SCROLLBAR_NEVER, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        strip.setBorder(null);
        strip.getViewport().setBackground(BG);
        strip.setPreferredSize(new Dimension(10, PICTURE_H + 16));
        strip.getHorizontalScrollBar().setUnitIncrement(24);
        strip.setVisible(false);

        JEditorPane text = new JEditorPane("text/html", "<html><body>Loading…</body></html>");
        text.setEditable(false);
        text.setBackground(PANEL);
        text.setForeground(TEXT);
        text.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        text.setFont(font(UI_FAMILY, Font.PLAIN, 14));
        text.setBorder(new EmptyBorder(8, 14, 8, 14));
        text.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) browse(app, e.getURL().toString());
        });
        JScrollPane scroll = new JScrollPane(text);
        scroll.setBorder(BorderFactory.createLineBorder(LINE));
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        JPanel center = new JPanel(new BorderLayout(0, 10));
        center.setOpaque(false);
        center.add(strip, BorderLayout.NORTH);
        center.add(scroll, BorderLayout.CENTER);
        root.add(center, BorderLayout.CENTER);

        Thread load = new Thread(() -> {
            try {
                Mods.Page page = Mods.page(r.slug);
                SwingUtilities.invokeLater(() -> {
                    text.setText("<html><body>" + toHtml(page.body()) + "</body></html>");
                    text.setCaretPosition(0);
                    strip.setVisible(!page.pictures().isEmpty());
                    center.revalidate();
                });
                for (String url : page.pictures().stream().limit(MAX_PICTURES).toList()) {
                    if (Thread.interrupted()) return;
                    BufferedImage img;
                    try { img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(Launcher.getBytes(url))); }
                    catch (InterruptedException closed) { return; }
                    catch (Exception unreadable) { continue; }
                    if (img == null) continue;
                    Image small = img.getScaledInstance(-1, PICTURE_H, Image.SCALE_SMOOTH);
                    SwingUtilities.invokeLater(() -> { pictures.add(picture(d, img, small)); strip.revalidate(); strip.repaint(); });
                }
            } catch (InterruptedException closed) {
                // the window was closed before it loaded
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> text.setText("<html><body>Couldn't load this page. "
                        + ModrinthBrowser.htmlEsc(GameRunner.reason(ex)) + "</body></html>"));
            }
        }, "mod-page");
        load.start();
        d.setSize(860, 660);
        d.setLocationRelativeTo(owner);
        d.setVisible(true);
        load.interrupt();
        d.dispose();
    }

    private static JLabel picture(Window owner, BufferedImage full, Image small) {
        JLabel l = new JLabel(new ImageIcon(small));
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.setToolTipText("Click to see it bigger");
        l.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                Dimension scr = Toolkit.getDefaultToolkit().getScreenSize();
                double k = Math.min(1, Math.min((scr.width - 160) / (double) full.getWidth(), (scr.height - 200) / (double) full.getHeight()));
                JDialog big = new JDialog(owner, "Picture", Dialog.ModalityType.APPLICATION_MODAL);
                big.add(new JLabel(new ImageIcon(full.getScaledInstance((int) (full.getWidth() * k), -1, Image.SCALE_SMOOTH))));
                big.pack();
                big.setLocationRelativeTo(owner);
                big.setVisible(true);
                big.dispose();
            }
        });
        return l;
    }

    private static void browse(LauncherGui app, String url) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return;
        try { Desktop.getDesktop().browse(URI.create(url)); }
        catch (Exception ex) { app.info("Couldn't open your browser: " + ex.getMessage()); }
    }

    /** The simple parts of Modrinth's Markdown as HTML. HTML in the description is dropped, only its text stays. */
    static String toHtml(String md) {
        StringBuilder out = new StringBuilder();
        boolean list = false, code = false;
        String plain = md.replace("\r", "").replaceAll("(?s)<!--.*?-->", "").replaceAll("(?s)<(script|style|iframe)\\b.*?</\\1>", "")
                .replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("(?i)</(p|div|h\\d|li|summary|tr)>", "\n")
                .replaceAll("</?[a-zA-Z][^<>]*>", "");
        for (String line : plain.split("\n")) {
            String t = line.strip();
            if (t.startsWith("```")) { out.append(code ? "</pre>" : "<pre>"); code = !code; continue; }
            if (code) { out.append(ModrinthBrowser.htmlEsc(line)).append('\n'); continue; }
            boolean bullet = t.matches("[-*+] .*");
            if (list && !bullet) { out.append("</ul>"); list = false; }
            if (bullet) {
                if (!list) out.append("<ul>");
                list = true;
                out.append("<li>").append(inline(t.substring(2))).append("</li>");
            } else if (t.matches("#{1,6} .*")) {
                int n = Math.min(4, t.indexOf(' ') + 1);
                out.append("<h").append(n).append('>').append(inline(t.substring(t.indexOf(' ') + 1))).append("</h").append(n).append('>');
            } else if (t.matches("([-*_])\\1{2,}")) out.append("<hr>");
            else if (!t.isEmpty()) out.append("<p>").append(inline(t.startsWith("> ") ? t.substring(2) : t)).append("</p>");
        }
        if (list) out.append("</ul>");
        if (code) out.append("</pre>");
        return out.toString();
    }

    private static String inline(String s) {
        return ModrinthBrowser.htmlEsc(s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")).replace("\"", "&quot;")
                .replaceAll("!\\[[^\\]]*]\\([^)]*\\)", "")
                .replaceAll("\\[([^\\]]+)]\\((https?://[^)\\s]+)[^)]*\\)", "<a href=\"$2\">$1</a>")
                .replaceAll("\\[\\s*]\\([^)]*\\)", "")
                .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                .replaceAll("(?<![\\w*])\\*([^*]+)\\*(?![\\w*])", "<i>$1</i>")
                .replaceAll("`([^`]+)`", "<code>$1</code>");
    }
}
