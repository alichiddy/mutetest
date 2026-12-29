package a.br;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Stable keys for manually marked resource filters. */
public final class BlockedResourcePolicy {
    private BlockedResourcePolicy() {}

    public static String canonicalize(String value) {
        if (value == null) return "";
        String input = value.trim();
        if (input.isEmpty()) return "";
        try {
            URI uri = new URI(input);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                int fragment = input.indexOf('#');
                return fragment >= 0 ? input.substring(0, fragment) : input;
            }
            String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(normalizedScheme) && !"https".equals(normalizedScheme)) {
                int fragment = input.indexOf('#');
                return fragment >= 0 ? input.substring(0, fragment) : input;
            }
            StringBuilder result = new StringBuilder(normalizedScheme).append("://");
            if (uri.getRawUserInfo() != null) result.append(uri.getRawUserInfo()).append('@');
            String normalizedHost = host.toLowerCase(Locale.ROOT);
            if (normalizedHost.indexOf(':') >= 0) result.append('[').append(normalizedHost).append(']');
            else result.append(normalizedHost);
            int port = uri.getPort();
            if (port >= 0 && !(port == 80 && "http".equals(normalizedScheme))
                    && !(port == 443 && "https".equals(normalizedScheme))) {
                result.append(':').append(port);
            }
            String path = uri.getRawPath();
            result.append(path == null || path.isEmpty() ? "/" : path);
            if (uri.getRawQuery() != null) result.append('?').append(uri.getRawQuery());
            return result.toString();
        } catch (URISyntaxException | IllegalArgumentException ignored) {
            int fragment = input.indexOf('#');
            return fragment >= 0 ? input.substring(0, fragment) : input;
        }
    }
}
