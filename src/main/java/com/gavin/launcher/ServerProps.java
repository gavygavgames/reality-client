package com.gavin.launcher;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;

/** A simple page for the settings in server.properties most people change. Everything else in the file stays. */
final class ServerProps {
    private ServerProps() { }

    /** Key, label, default, and what it may be: "text", "yes", "min-max", or choices split by commas. */
    private static final String[][] KNOWN = {
            {"motd", "Text in the server list", "A Minecraft Server", "text"},
            {"gamemode", "Game mode for new players", "survival", "survival,creative,adventure,spectator"},
            {"difficulty", "Difficulty", "easy", "peaceful,easy,normal,hard"},
            {"max-players", "Most players at once", "20", "1-1000"},
            {"view-distance", "View distance (chunks)", "10", "3-32"},
            {"simulation-distance", "Simulation distance (chunks)", "10", "3-32"},
            {"white-list", "Only let whitelisted players in", "false", "yes"},
            {"hardcore", "Hardcore", "false", "yes"},
            {"allow-flight", "Allow flying (some mods need this)", "false", "yes"},
            {"spawn-protection", "Protected blocks around spawn", "16", "0-1000"},
            {"level-seed", "World seed (only for a new world)", "", "text"},
    };

    static Properties load(Path dir) throws IOException {
        Properties p = new Properties();
        Path f = dir.resolve("server.properties");
        if (Files.exists(f)) try (var in = Files.newInputStream(f)) { p.load(in); }
        return p;
    }

    static void save(Path dir, Properties p) throws IOException {
        Files.createDirectories(dir);
        Path tmp = dir.resolve("server.properties.tmp");
        try (var out = Files.newOutputStream(tmp)) { p.store(out, "Reality Client hosted server"); }
        Files.move(tmp, dir.resolve("server.properties"), StandardCopyOption.REPLACE_EXISTING);
    }

    /** The world folder this server uses. */
    static Path world(Path dir) {
        String name = "world";
        try { name = load(dir).getProperty("level-name", "world").trim(); } catch (IOException ignored) { }
        Path home = dir.normalize(), w = home.resolve(name.isEmpty() ? "world" : name).normalize();
        return w.startsWith(home) && !w.equals(home) ? w : home.resolve("world");
    }

    static void edit(LauncherGui app, String server, Path dir, boolean running) {
        Map<String, Supplier<String>> values = new LinkedHashMap<>();
        JPanel all = new JPanel(new BorderLayout(0, 10));
        try { all.add(form(load(dir), values), BorderLayout.CENTER); }
        catch (IOException ex) { app.info("Couldn't read the settings: " + ex.getMessage()); return; }
        if (running) all.add(new JLabel("Changes start working after you restart the server."), BorderLayout.SOUTH);
        Object[] options = {"Save", "Cancel"};
        JOptionPane pane = new JOptionPane(all, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[0]);
        app.showTop(pane, "Settings of " + server);
        if (!options[0].equals(pane.getValue())) return;
        try { put(dir, values); } catch (IOException ex) { app.info("Couldn't save the settings: " + ex.getMessage()); }
    }

    static void put(Path dir, Map<String, Supplier<String>> values) throws IOException {
        Properties p = load(dir);
        values.forEach((k, v) -> p.setProperty(k, v.get()));
        save(dir, p);
    }

    /** One field per setting this server has; values gets a way to read each field. */
    static JPanel form(Properties p, Map<String, Supplier<String>> values) {
        boolean started = p.size() > 5;      // a server fills the file in the first time it runs
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 10);
        c.anchor = GridBagConstraints.WEST;
        for (String[] k : KNOWN) {
            if (started && !p.containsKey(k[0])) continue;       // this Minecraft version doesn't have it
            String now = p.getProperty(k[0], k[2]), kind = k[3];
            JComponent field;
            if (kind.equals("text")) {
                JTextField t = new JTextField(now, 24);
                field = t;
                values.put(k[0], t::getText);
            } else if (kind.equals("yes")) {
                JCheckBox b = new JCheckBox("", Boolean.parseBoolean(now));
                field = b;
                values.put(k[0], () -> String.valueOf(b.isSelected()));
            } else if (kind.contains(",")) {
                JComboBox<String> b = new JComboBox<>(kind.split(","));
                b.setSelectedItem(now);
                field = b;
                values.put(k[0], () -> String.valueOf(b.getSelectedItem()));
            } else {
                int min = Integer.parseInt(kind.split("-")[0]), max = Integer.parseInt(kind.split("-")[1]), n;
                try { n = Integer.parseInt(now.trim()); } catch (NumberFormatException bad) { n = Integer.parseInt(k[2]); }
                JSpinner s = new JSpinner(new SpinnerNumberModel(Math.max(min, Math.min(max, n)), min, max, 1));
                field = s;
                values.put(k[0], () -> String.valueOf(s.getValue()));
            }
            c.gridx = 0;
            form.add(new JLabel(k[1]), c);
            c.gridx = 1;
            form.add(field, c);
        }
        return form;
    }
}
