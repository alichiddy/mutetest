package a.br;

import java.util.Locale;

/** Lightweight, site-scoped URL wildcard rules; no native filter engine or regex compilation. */
public final class SiteAdBlockRulesPolicy {
    private SiteAdBlockRulesPolicy() {}

    public static String normalizePattern(String value) {
        return value == null ? "" : value.trim();
    }

    public static boolean isValidPattern(String pattern) {
        return pattern != null && !pattern.isEmpty() && pattern.length() <= 512
                && !pattern.contains("\n") && !pattern.contains("\r");
    }

    /** Case-insensitive glob matching where '*' matches zero or more URL characters. */
    public static boolean matches(String pattern, String url) {
        if (!isValidPattern(pattern) || url == null || url.isEmpty()) return false;
        String p = pattern.toLowerCase(Locale.ROOT);
        String u = url.toLowerCase(Locale.ROOT);
        int pi = 0, ui = 0, star = -1, retry = -1;
        while (ui < u.length()) {
            if (pi < p.length() && p.charAt(pi) == u.charAt(ui)) {
                pi++; ui++;
            } else if (pi < p.length() && p.charAt(pi) == '*') {
                star = pi++;
                retry = ui;
            } else if (star >= 0) {
                pi = star + 1;
                ui = ++retry;
            } else {
                return false;
            }
        }
        while (pi < p.length() && p.charAt(pi) == '*') pi++;
        return pi == p.length();
    }
}
