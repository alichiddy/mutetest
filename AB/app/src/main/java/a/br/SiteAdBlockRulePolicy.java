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
        if (rule.indexOf('\\n') >= 0 || rule.indexOf('\\r') >= 0) return null;

        String cosmeticMarker = rule.contains("#@#") ? "#@#" : "##";
        int cosmeticAt = rule.indexOf(cosmeticMarker);
        if (cosmeticAt >= 0) {
            if (rule.indexOf(cosmeticMarker, cosmeticAt + cosmeticMarker.length()) >= 0) return null;
            String domain = rule.substring(0, cosmeticAt).trim();
            String selector = rule.substring(cosmeticAt + cosmeticMarker.length()).trim();
            if (selector.isEmpty() || selector.length() > 512 || selector.contains("##")) return null;
            if (!domain.isEmpty() && !host.equals(WebsiteSettingsPolicy.normalizeHost(domain))) return null;
            return host + cosmeticMarker + selector;
        }

        if (rule.startsWith("!") || rule.startsWith("#")) return null;
        int optionsAt = rule.indexOf('$');
        String pattern = optionsAt < 0 ? rule : rule.substring(0, optionsAt).trim();
        if (pattern.isEmpty() || pattern.equals("@@") || pattern.equals("||")) return null;
        String options = optionsAt < 0 ? "" : rule.substring(optionsAt + 1).trim();
        if (optionsAt >= 0 && options.isEmpty()) return null;
        if (options.toLowerCase(Locale.ROOT).matches(".*(^|,)\\\\s*domain\\\\s*=.*")) return null;

        return optionsAt < 0
            ? rule + "$domain=" + host
            : pattern + "$" + options + ",domain=" + host;
    }
    public static boolean isValid(String hostOrUrl, String rawRule) {
        return compile(hostOrUrl, rawRule) != null;
    }
}
