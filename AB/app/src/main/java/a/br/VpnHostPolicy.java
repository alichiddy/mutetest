package a.br;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Builds the safe, domain-based routing plan used by A B's per-tab VPN controls.
 *
 * AndroidX WebView proxy overrides are process-wide, not per-WebView. Therefore this
 * policy gives VPN routing priority whenever a host has been learned from any VPN tab. This
 * intentionally means a shared host cannot be independently routed by two tabs.
 */
final class VpnHostPolicy {
    static final int NONE = 0;
    static final int ONLY_LOCAL = 1;

    static final List<String> VPN_SEEDS = Collections.unmodifiableList(Arrays.asList(
        "claude.ai", "*.claude.ai",
        "anthropic.com", "*.anthropic.com",
        "claude.com", "*.claude.com"
    ));

    static final class Plan {
        final int mode;
        final List<String> rules;
        final Set<String> conflicts;

        Plan(int mode, List<String> rules, Set<String> conflicts) {
            this.mode = mode;
            this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
            this.conflicts = Collections.unmodifiableSet(new TreeSet<>(conflicts));
        }

        boolean needsProxy() { return mode != NONE && !rules.isEmpty(); }
    }

    private VpnHostPolicy() {}

    static Plan build(String currentId, boolean currentLocal,
                      Set<String> localIds, Set<String> liveLocalIds,
                      Map<String, ? extends Set<String>> hostsByTab) {
        if (localIds == null || localIds.isEmpty()) {
            return new Plan(NONE, Collections.emptyList(), Collections.emptySet());
        }

        Set<String> local = new TreeSet<>();
        if (hostsByTab != null) {
            if (currentLocal && currentId != null) {
                Set<String> currentHosts = hostsByTab.get(currentId);
                if (currentHosts != null) for (String host : currentHosts) addHost(local, host);
            } else {
                for (String id : liveLocalIds == null ? Collections.<String>emptySet() : liveLocalIds) {
                    Set<String> hosts = hostsByTab.get(id);
                    if (hosts != null) for (String host : hosts) addHost(local, host);
                }
            }
        }

        Set<String> vpn = new TreeSet<>(VPN_SEEDS);
        if (hostsByTab != null) {
            for (Map.Entry<String, ? extends Set<String>> entry : hostsByTab.entrySet()) {
                if (localIds.contains(entry.getKey())) continue;
                Set<String> hosts = entry.getValue();
                if (hosts != null) for (String host : hosts) addHost(vpn, host);
            }
        }

        Set<String> conflicts = new TreeSet<>();
        for (String host : local) {
            if (matchesAny(host, vpn)) conflicts.add(host);
        }

        // Conservative allow-list: only known Local hosts can leave the VPN.
        // Unknown hosts default to the VPN until learned, avoiding accidental leaks.
        Set<String> onlyLocal = new TreeSet<>();
        for (String host : local) {
            if (!matchesAny(host, vpn)) onlyLocal.add(host);
        }
        if (onlyLocal.isEmpty()) {
            return new Plan(NONE, Collections.emptyList(), conflicts);
        }
        ArrayList<String> rules = new ArrayList<>(onlyLocal);
        if (rules.size() > 600) rules = new ArrayList<>(rules.subList(0, 600));
        return new Plan(ONLY_LOCAL, rules, conflicts);
    }

    static String normalize(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.length() > 253 || h.equals("localhost") ||
            h.equals("127.0.0.1") || h.indexOf('/') >= 0 || h.indexOf(':') >= 0 ||
            h.indexOf(' ') >= 0) return "";
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty()) return "";
        return h.matches("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?") ? h : "";
    }

    private static void addHost(Set<String> out, String raw) {
        String host = normalize(raw);
        if (!host.isEmpty()) out.add(host);
    }

    private static boolean matchesAny(String host, Set<String> patterns) {
        for (String pattern : patterns) {
            if (pattern.startsWith("*.")) {
                String suffix = pattern.substring(1);
                if (host.endsWith(suffix) && host.length() > suffix.length()) return true;
            } else if (host.equals(pattern)) {
                return true;
            }
        }
        return false;
    }

    static Map<String, Set<String>> copyHosts(Map<String, ? extends Set<String>> input) {
        Map<String, Set<String>> copy = new HashMap<>();
        if (input != null) {
            for (Map.Entry<String, ? extends Set<String>> e : input.entrySet()) {
                copy.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
            }
        }
        return copy;
    }
}
