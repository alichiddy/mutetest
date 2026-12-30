package a.br;

import java.util.Locale;

/** Validates and scopes user-authored ABP network rules to one website. */
public final class SiteAdBlockRulePolicy {
    private SiteAdBlockRulePolicy() {}

    public static String compile(String hostOrUrl, String rawRule) {
        String host = WebsiteSettingsPolicy.normalizeHost(hostOrUrl);
        if (host == null || rawRule == null) return null;
        String rule = rawRule.trim();
        if (rule.length() < 4 || rule.length() > 1024) return null;
        if (rule.indexOf('\n') >= 0 || rule.indexOf('\r') >= 0) return null;
        if (rule.startsWith("!") || rule.startsWith("#")) return null;
        if (rule.contains("##") || rule.contains("#@#") || rule.contains("#$#")) return null;

        int optionsAt = rule.indexOf('$');
        String pattern = optionsAt < 0 ? rule : rule.substring(0, optionsAt).trim();
        if (pattern.length() < 3 || pattern.equals("@@")) return null;
        String options = optionsAt < 0 ? "" : rule.substring(optionsAt + 1).trim();
        if (optionsAt >= 0 && options.isEmpty()) return null;
        if (options.toLowerCase(Locale.ROOT).matches(".*(^|,)\\s*domain\\s*=.*")) return null;

        return optionsAt < 0
            ? rule + "$domain=" + host
            : pattern + "$" + options + ",domain=" + host;
    }

    public static boolean isValid(String hostOrUrl, String rawRule) {
        return compile(hostOrUrl, rawRule) != null;
    }
}
