package a.br;

import java.util.Locale;

/** Builds an expiry Set-Cookie header preserving the original cookie identity. */
public final class SiteCookieDeletionPolicy {
    private SiteCookieDeletionPolicy() {}

    public static String expiredCookieHeader(String cookieInfo) {
        if (cookieInfo == null || cookieInfo.trim().isEmpty()) return null;
        String[] parts = cookieInfo.split(";");
        if (parts.length == 0) return null;
        String pair = parts[0].trim();
        int equals = pair.indexOf('=');
        if (equals <= 0) return null;
        String name = pair.substring(0, equals).trim();
        if (name.isEmpty()) return null;

        String domain = null;
        String path = "/";
        boolean secure = false;
        boolean httpOnly = false;
        boolean partitioned = false;
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            if (attribute.isEmpty()) continue;
            int split = attribute.indexOf('=');
            String key = (split < 0 ? attribute : attribute.substring(0, split)).trim()
                    .toLowerCase(Locale.ROOT);
            String value = split < 0 ? "" : attribute.substring(split + 1).trim();
            if ("domain".equals(key) && !value.isEmpty()) domain = value;
            else if ("path".equals(key) && !value.isEmpty()) path = value;
            else if ("secure".equals(key)) secure = true;
            else if ("httponly".equals(key)) httpOnly = true;
            else if ("partitioned".equals(key)) partitioned = true;
        }

        StringBuilder result = new StringBuilder(name)
                .append("=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                .append("; Path=").append(path);
        if (domain != null) result.append("; Domain=").append(domain);
        if (secure) result.append("; Secure");
        if (httpOnly) result.append("; HttpOnly");
        if (partitioned) result.append("; Partitioned");
        return result.toString();
    }
}
