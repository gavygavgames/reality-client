package com.gavin.launcher;

import com.google.gson.JsonElement;

/** Checks a mod version against the version rules Fabric mods declare (">=0.9.2", "~26.2", "0.9.x", "<=1.11.4"). */
final class FabricVersion implements Comparable<FabricVersion> {
    private final int[] parts;       // -1 = wildcard ("x")
    private final String pre;        // text after "-", or null for a normal release

    private FabricVersion(int[] parts, String pre) { this.parts = parts; this.pre = pre; }

    /** Null when the text isn't a normal dotted version. */
    private static FabricVersion parse(String s) {
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        int dash = s.indexOf('-');
        String pre = dash >= 0 ? s.substring(dash + 1) : null;
        String[] core = (dash >= 0 ? s.substring(0, dash) : s).split("\\.", -1);
        int[] parts = new int[core.length];
        for (int i = 0; i < core.length; i++) {
            if (core[i].equalsIgnoreCase("x") || core[i].equals("*")) { parts[i] = -1; continue; }
            try { parts[i] = Integer.parseInt(core[i]); } catch (NumberFormatException e) { return null; }
        }
        return new FabricVersion(parts, pre);
    }

    private int part(int i) { return i < parts.length ? parts[i] : 0; }

    @Override public int compareTo(FabricVersion o) {
        for (int i = 0; i < Math.max(parts.length, o.parts.length); i++) {
            int c = Integer.compare(part(i), o.part(i));
            if (c != 0) return c;
        }
        if (pre == null || o.pre == null) return pre == null ? (o.pre == null ? 0 : 1) : -1;
        String[] a = pre.split("\\."), b = o.pre.split("\\.");
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            boolean an = a[i].matches("\\d{1,9}"), bn = b[i].matches("\\d{1,9}");
            int c = an && bn ? Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]))
                    : an != bn ? (an ? -1 : 1) : a[i].compareTo(b[i]);
            if (c != 0) return c;
        }
        return Integer.compare(a.length, b.length);
    }

    private boolean sameStart(FabricVersion o, int count) {
        for (int i = 0; i < count; i++) if (part(i) != o.part(i)) return false;
        return true;
    }

    /** Compares two versions; ones that aren't normal versions count as equal. */
    static int compare(String a, String b) {
        FabricVersion x = parse(a), y = parse(b);
        return x == null || y == null ? 0 : x.compareTo(y);
    }

    /** A rule is one string, or a list where any one may match. */
    static boolean matches(String version, JsonElement rule) {
        if (rule.isJsonArray()) {
            for (JsonElement e : rule.getAsJsonArray()) if (matches(version, e)) return true;
            return false;
        }
        for (String term : rule.getAsString().trim().split("\\s+")) if (!matchesTerm(version, term)) return false;
        return true;
    }

    private static boolean matchesTerm(String version, String term) {
        if (term.isEmpty() || term.equals("*")) return true;
        String op = "=";
        for (String o : new String[]{">=", "<=", ">", "<", "=", "~", "^"}) if (term.startsWith(o)) { op = o; break; }
        String text = term.startsWith(op) ? term.substring(op.length()) : term;
        FabricVersion v = parse(version), want = parse(text);
        if (v == null || want == null) return op.equals("=") && version.equals(text);
        for (int i = 0; i < want.parts.length; i++) if (want.parts[i] == -1) return v.sameStart(want, i);
        int c = v.compareTo(want);
        return switch (op) {
            case ">=" -> c >= 0;
            case "<=" -> c <= 0;
            case ">" -> c > 0;
            case "<" -> c < 0;
            case "~" -> c >= 0 && v.sameStart(want, 2);
            case "^" -> c >= 0 && v.sameStart(want, 1);
            default -> c == 0;
        };
    }
}
