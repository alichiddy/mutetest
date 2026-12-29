package a.br;

import java.net.IDN;
import java.net.URI;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves browser website preferences independently of Android permission grants
 * and WebView session profiles. Values are strings so each setting can retain
 * its native representation (boolean, percentage, or user-agent text).
 */
public final class WebsiteSettingsPolicy {
    public enum Key {
        JAVASCRIPT,
        IMAGES,
        IMAGES_WIFI_ONLY,
        COOKIES,
        THIRD_PARTY_COOKIES,
        DESKTOP_SITE,
        TEXT_ZOOM,
        USER_AGENT,
        DESKTOP_USER_AGENT,
        GO_BACK_WITHOUT_RELOADING,
        POPUPS,
        PAGE_REDIRECTION,
        CLIPBOARD,
        EXTERNAL_APPS,
        CAMERA,
        MICROPHONE,
        LOCATION
    }

    private final EnumMap<Key, String> defaults = new EnumMap<>(Key.class);
    private final Map<String, EnumMap<Key, String>> sites = new LinkedHashMap<>();

    public synchronized void setDefault(Key key, String value) {
        if (key == null) throw new IllegalArgumentException("key is required");
        if (value == null) defaults.remove(key); else defaults.put(key, value);
    }

    public synchronized void setSite(String hostOrUrl, Key key, String value) {
        if (key == null) throw new IllegalArgumentException("key is required");
        String host = normalizeHost(hostOrUrl);
        if (host == null) throw new IllegalArgumentException("valid site host is required");
        if (value == null) {
            EnumMap<Key, String> rules = sites.get(host);
            if (rules != null) {
                rules.remove(key);
                if (rules.isEmpty()) sites.remove(host);
            }
        } else {
            sites.computeIfAbsent(host, ignored -> new EnumMap<>(Key.class)).put(key, value);
        }
    }

    /** Site override wins; absent override falls back to the global default. */
    public synchronized String resolve(String hostOrUrl, Key key, String fallback) {
        if (key == null) throw new IllegalArgumentException("key is required");
        String host = normalizeHost(hostOrUrl);
        if (host != null) {
            Map<Key, String> rules = sites.get(host);
            if (rules != null && rules.containsKey(key)) return rules.get(key);
        }
        return defaults.containsKey(key) ? defaults.get(key) : fallback;
    }

    public synchronized Map<Key, String> siteRules(String hostOrUrl) {
        String host = normalizeHost(hostOrUrl);
        if (host == null || !sites.containsKey(host)) return Collections.emptyMap();
        return Collections.unmodifiableMap(new EnumMap<>(sites.get(host)));
    }

    public synchronized Map<Key, String> defaultRules() {
        return Collections.unmodifiableMap(new EnumMap<>(defaults));
    }

    public synchronized void clearSite(String hostOrUrl) {
        String host = normalizeHost(hostOrUrl);
        if (host != null) sites.remove(host);
    }

    public static String normalizeHost(String hostOrUrl) {
        if (hostOrUrl == null) return null;
        String input = hostOrUrl.trim();
        if (input.isEmpty()) return null;
        try {
            URI uri = URI.create(input.contains("://") ? input : "https://" + input);
            String host = uri.getHost();
            if (host == null) return null;
            host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            return host.isEmpty() ? null : host;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
