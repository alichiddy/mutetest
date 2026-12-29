package a.br;

public final class SitePermissionKeyPolicy {
    private SitePermissionKeyPolicy() {}

    public static boolean belongsToHost(String preferenceKey,String host) {
        if (preferenceKey == null || host == null) return false;
        int first = preferenceKey.indexOf('|');
        int last = preferenceKey.lastIndexOf('|');
        if (first < 0 || last <= first + 1) return false;
        String origin = preferenceKey.substring(first + 1, last);
        String keyHost = WebsiteSettingsPolicy.normalizeHost(origin);
        String targetHost = WebsiteSettingsPolicy.normalizeHost(host);
        return keyHost != null && keyHost.equals(targetHost);
    }
}
