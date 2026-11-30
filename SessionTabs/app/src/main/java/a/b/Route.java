package a.b;

import java.util.List;
import java.util.Locale;

/**
 * Link rules: "this website always opens in this session".
 * Pure logic (no Android classes). Rules are kept by Store ({domain, session id}) and saved in backups / Make APK.
 */
final class Route {
    private Route() { }

    /** "https://www.SnappFood.ir/path?x=1" or "snappfood.ir" -> "snappfood.ir". "" if it does not look like a website. */
    static String norm(String in) {
        if (in == null) return "";
        String s = in.trim().toLowerCase(Locale.ROOT);
        int k = s.indexOf("://");
        if (k >= 0) s = s.substring(k + 3);
        char[] cut = {'/', '?', '#'};
        for (char ch : cut) {
            int i = s.indexOf(ch);
            if (i >= 0) s = s.substring(0, i);
        }
        int at = s.lastIndexOf('@');
        if (at >= 0) s = s.substring(at + 1);
        int colon = s.indexOf(':');
        if (colon >= 0) s = s.substring(0, colon);
        while (s.startsWith(".")) s = s.substring(1);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("www.")) s = s.substring(4);
        if (s.indexOf('.') < 1 || s.contains("..")) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '-')) return "";
        }
        return s;
    }

    /**
     * The rule that covers this host, or null. "www." is ignored and a rule for snappfood.ir also covers
     * shop.snappfood.ir. If several rules match, the most specific (longest) one wins.
     */
    static String[] pick(List<String[]> rules, String host) {
        String h = norm(host);
        if (h.isEmpty()) return null;
        String[] best = null;
        for (String[] r : rules) {
            String d = r[0];
            if (h.equals(d) || h.endsWith("." + d)) {
                if (best == null || d.length() > best[0].length()) best = r;
            }
        }
        return best;
    }
}
