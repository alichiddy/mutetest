package a.b;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Local internet: which websites each session has used (learned by itself while you browse).
 * Android lets a WebView have only ONE proxy setting for the whole app, so AB decides site by site:
 *  - a site used by a VPN session always stays on the VPN (Claude is built in),
 *  - a site only used by Local sessions goes through the helper,
 *  - the Local page on screen always gets its own sites through the helper.
 * Plain Java (no Android classes) so it can be tested on a computer.
 */
final class LocalHosts {
    /** Sites that must always stay on the VPN, before AB has learned anything. */
    static final String[] SEED = {
            "claude.ai", "*.claude.ai", "anthropic.com", "*.anthropic.com", "claude.com", "*.claude.com"
    };
    private static final int MAX_PER_SESSION = 150;
    private static final int MAX_RULES = 600;
    private static final Pattern OK = Pattern.compile("^[a-z0-9]([a-z0-9._-]*[a-z0-9])?$");

    private final TreeMap<String, LinkedHashSet<String>> map = new TreeMap<>();

    /** A host name or IPv4 address in plain lower case, or "" when it is not usable (IPv6, localhost, odd text). */
    static String norm(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.length() > 100) return "";
        if (h.equals("localhost") || h.equals("127.0.0.1")) return "";
        if (!OK.matcher(h).matches()) return "";
        return h;
    }

    /** Remembers that this session used this site. True when it was new. */
    synchronized boolean add(String sid, String host) {
        if (sid == null || sid.isEmpty() || host == null) return false;
        LinkedHashSet<String> s = map.get(sid);
        if (s != null && s.contains(host)) return false;   // the usual case: no work at all
        String h = norm(host);
        if (h.isEmpty()) return false;
        if (s == null) { s = new LinkedHashSet<>(); map.put(sid, s); }
        if (s.size() >= MAX_PER_SESSION) return false;
        return s.add(h);
    }

    /** A copy of the sites of one session. */
    synchronized Set<String> of(String sid) {
        LinkedHashSet<String> s = sid == null ? null : map.get(sid);
        return s == null ? new HashSet<String>() : new HashSet<>(s);
    }

    synchronized void forget(String sid) {
        if (sid != null) map.remove(sid);
    }

    /** Sites of every session that is NOT a Local one (plus the built-in Claude sites if wanted). */
    private TreeSet<String> vpnSites(Set<String> localIds, boolean withSeed) {
        TreeSet<String> out = new TreeSet<>();
        if (withSeed) out.addAll(Arrays.asList(SEED));
        for (Map.Entry<String, LinkedHashSet<String>> e : map.entrySet()) {
            if (localIds.contains(e.getKey())) continue;
            out.addAll(e.getValue());
        }
        return out;
    }

    /**
     * Mode A (a Local page is on screen): everything goes through the helper EXCEPT this list, which stays on the VPN:
     * the sites of VPN sessions and Claude, but never the sites of the Local page on screen.
     */
    synchronized ArrayList<String> bypassFor(Set<String> localIds, Set<String> mine) {
        TreeSet<String> out = vpnSites(localIds, true);
        out.removeAll(mine);
        return cap(out);
    }

    /**
     * Mode B (a VPN page is on screen, a Local page waits in the background): ONLY this list goes through the helper:
     * the sites of the live Local sessions that no VPN session uses.
     */
    synchronized ArrayList<String> proxiedFor(Set<String> liveLocal, Set<String> localIds) {
        TreeSet<String> out = new TreeSet<>();
        for (String sid : liveLocal) {
            LinkedHashSet<String> s = map.get(sid);
            if (s != null) out.addAll(s);
        }
        out.removeAll(vpnSites(localIds, false));
        return cap(out);
    }

    private static ArrayList<String> cap(TreeSet<String> s) {
        ArrayList<String> l = new ArrayList<>(s);
        return l.size() > MAX_RULES ? new ArrayList<>(l.subList(0, MAX_RULES)) : l;
    }

    // ---- saving: one line per session, "id<TAB>site,site,site" ----

    synchronized String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, LinkedHashSet<String>> e : map.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            sb.append(e.getKey()).append('\t');
            boolean first = true;
            for (String h : e.getValue()) { if (!first) sb.append(','); sb.append(h); first = false; }
            sb.append('\n');
        }
        return sb.toString();
    }

    synchronized void load(String s) {
        map.clear();
        if (s == null) return;
        for (String line : s.split("\n")) {
            int t = line.indexOf('\t');
            if (t <= 0) continue;
            String sid = line.substring(0, t);
            LinkedHashSet<String> set = new LinkedHashSet<>();
            for (String h : line.substring(t + 1).split(",")) {
                String n = norm(h);
                if (!n.isEmpty() && set.size() < MAX_PER_SESSION) set.add(n);
            }
            if (!set.isEmpty()) map.put(sid, set);
        }
    }
}
