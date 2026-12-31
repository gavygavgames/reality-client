package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.util.List;

import static com.gavin.launcher.Theme.*;

/**
 * Server news on Home. It is docs/news.txt on the launcher's GitHub page: the first line is the title, the rest is the
 * text. Lines that start with # aren't shown, and without other lines there is no news.
 */
final class News {
    private News() { }

    private static final String URL = "https://raw.githubusercontent.com/" + LauncherGui.UPDATE_REPO + "/main/docs/news.txt";
    private static final int MOST_LINES = 6, LONGEST = 700;

    record Item(String title, String text) { String id() { return Integer.toHexString((title + text).hashCode()); } }

    /** The news in this file, or null when there is none. */
    static Item parse(String file) {
        List<String> lines = file.lines().map(l -> l.replace("﻿", "").strip()).filter(l -> !l.startsWith("#")).dropWhile(String::isEmpty).toList();
        if (lines.isEmpty()) return null;
        String text = String.join("\n", lines.stream().skip(1).limit(MOST_LINES).toList()).strip();
        return new Item(shorten(lines.get(0), 80), shorten(text, LONGEST));
    }

    private static String shorten(String s, int most) { return s.length() <= most ? s : s.substring(0, most - 1) + "…"; }

    /** Looks for news and puts it in this empty panel. Offline or without news it stays empty. */
    static void load(LauncherGui app, JPanel host) {
        Thread t = new Thread(() -> {
            try {
                Item news = parse(Launcher.getString(URL));
                if (news != null && !news.id().equals(app.config.hiddenNews)) SwingUtilities.invokeLater(() -> show(app, host, news));
            } catch (Exception offline) { }
        }, "server-news");
        t.setDaemon(true);
        t.start();
    }

    static void show(LauncherGui app, JPanel host, Item news) {
        JPanel card = app.homeTab.homeInfoCard("Server news");
        JLabel title = new JLabel();
        title.putClientProperty("html.disable", true);
        title.setText(news.title);
        title.setForeground(TEXT);
        title.setFont(font(DISPLAY_FAMILY, Font.BOLD, 15));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        JTextArea text = new JTextArea(news.text);
        text.setEditable(false);
        text.setFocusable(false);
        text.setOpaque(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBorder(null);
        text.setForeground(MUTED);
        text.setFont(font(UI_FAMILY, Font.PLAIN, 13));
        text.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(title);
        if (!news.text.isEmpty()) { card.add(Box.createVerticalStrut(4)); card.add(text); }

        JButton hide = app.smallButton("Hide");
        hide.setToolTipText("Until there is new news");
        hide.addActionListener(e -> {
            app.config.hiddenNews = news.id();
            app.config.save();
            host.removeAll();
            host.setVisible(false);
        });
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        right.setOpaque(false);
        right.add(hide);
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.add(card, BorderLayout.CENTER);
        row.add(right, BorderLayout.EAST);
        host.removeAll();
        host.add(row, BorderLayout.CENTER);
        host.setVisible(true);
        host.revalidate();
    }
}
