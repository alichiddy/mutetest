package a.b;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * All saved sessions + settings, kept as one JSON blob in SharedPreferences "s".
 * The OLD format ("tabs" = "profile|url" lines) is migrated automatically and
 * left untouched, so existing logins (profiles p1, p2, ...) survive the update.
 */
final class Store {

    static final class Tab {
        String id;      // WebView profile name: this IS the session (never change it)
        String name;
        String url;
        boolean main;   // holds the Google accounts
        boolean link;   // use Google accounts from the main session
        long lastUsed = 0;     // when the session was last used
        long lastLimit = 0;    // last limit end the user cleared (stale banners in the chat must not mark it again)
        long limitUntil = 0;   // Claude usage limit seen on this session: epoch ms when it ends
        long winStart = 0;     // first message of the running 5-hour window (epoch ms), 0 = none running
        int grp = 1;    // main: which MAIN it is (1, 2, 3, ...); linked: which MAIN it copies from
        String folder = "";    // folder name, "" = shown in the main window
        int color = 0;         // personal mark: 0 none, 1 red, 2 green, 3 blue
        int hl = 0;            // row highlight: 0 none, else the ARGB background color of the whole session row
        String info = "";      // your own note, shown in brackets in smaller text next to the session name
        int pin = 0;           // keep page alive + look always-visible: 0 auto (on for Qwen), 1 on, 2 off
        boolean desktop = false; // desktop (PC) mode: the session looks like Chrome on a PC, wide page
        boolean local = false;     // Local internet: this session goes out WITHOUT the VPN (needs the "AB Local Helper" app)
        boolean hideApi = false;   // hide the blue API button on this session's row (hold the session to change)
        long lastSync;  // not saved
        final ArrayList<String[]> chats = new ArrayList<>();   // recent Claude chats of this session, newest first: {url, title, time}
        Tab(String id, String name, String url) { this.id = id; this.name = name; this.url = url; }
    }

    static final String DEFAULT_HOME = "https://claude.ai";

    final ArrayList<Tab> tabs = new ArrayList<>();
    final ArrayList<String> pendingDel = new ArrayList<>();
    final ArrayList<String> folders = new ArrayList<>();   // folder names, in display order
    final ArrayList<String[]> marks = new ArrayList<>();   // bookmarks for the MAIN session: {name, url}
    final ArrayList<String[]> routes = new ArrayList<>();  // link rules: {website, session id} (a link to that website opens in that session)
    int counter = 0;
    boolean lock = false;
    boolean fast = false;   // Fast start: preload last session at app start
    // Limit time detection (Settings > Limit time detection)
    // Pop-up phrases, plain text. kind 0 = the pop-up has this text (any one of these), 1 = it must ALSO have this, 2 = it must NOT have this.
    // "*" inside a phrase means "anything here". Capitals and extra spaces do not matter.
    static final String DEF_LIMIT_RULES = "[{\"k\":0,\"t\":\"You hit your\"},{\"k\":0,\"t\":\"Upgrade to keep chatting\"},"
            + "{\"k\":0,\"t\":\"Your free messages return\"},{\"k\":0,\"t\":\"Keep chatting with Claude Pro\"}]";
    int limitMode = 0;          // 0 = the pop-up only (instant), 1 = page text only (scan), 2 = both
    int limitScanSec = 15;      // page text scan every X seconds, 0 = never
    String limitRules = DEF_LIMIT_RULES;   // JSON list of {k, t}: the phrases that identify a limit pop-up
    boolean hideApiAll = false;   // Settings: hide the API button on every session row
    boolean askRetry = true;      // Settings: the "Try again in..." button in the Ask-first box
    boolean showWin = true;       // Settings: on each session row, the time since the first message of the 5-hour window
    boolean quickLocal = false;   // Settings: a VPN / LOCAL button next to the 3 dots on every session page
    boolean unlimitedMain = true; // Settings: any number of MAIN sessions (OFF = only MAIN 1 and MAIN 2 can be made)
    int deskWidth = 1280;         // Settings: page width in desktop (PC) mode, in CSS pixels
    boolean stopBtns = true;      // Settings: "Stop loading" and "Stop and free RAM" in the page menu
    int keepAlive = 4;            // Settings: how many pages stay alive in the background (1..12; 4 = the old fixed number)
    String lastId = "";
    String recent = "";   // the last two sessions opened (most recent first), for Fast start
    int marksV = 0;
    final ArrayList<Tab> parked = new ArrayList<>();   // removed from the list, but their logins/data are kept

    ArrayList<Tab> all() {
        ArrayList<Tab> a = new ArrayList<>(tabs);
        a.addAll(parked);
        return a;
    }

    /** Claude chat link without query/fragment, or "" if the page is not a chat. */
    static String chatUrl(String u) {
        if (u == null) return "";
        int q = u.indexOf('?'); if (q >= 0) u = u.substring(0, q);
        q = u.indexOf('#'); if (q >= 0) u = u.substring(0, q);
        return u.matches("https://claude\\.ai/chat/[^/]+") ? u : "";
    }

    /** This chat was just used: it goes first in the session's list (keeps the last 15). */
    void noteChat(Tab t, String u) {
        u = chatUrl(u);
        if (t == null || u.isEmpty()) return;
        if (!t.chats.isEmpty() && t.chats.get(0)[0].equals(u)) return;
        String title = "";
        for (int i = 0; i < t.chats.size(); i++) if (t.chats.get(i)[0].equals(u)) { title = t.chats.get(i)[1]; t.chats.remove(i); break; }
        t.chats.add(0, new String[]{u, title, String.valueOf(System.currentTimeMillis())});
        while (t.chats.size() > 15) t.chats.remove(t.chats.size() - 1);
        save();
    }

    void noteTitle(Tab t, String u, String title) {
        u = chatUrl(u);
        if (t == null || u.isEmpty() || title == null) return;
        title = title.replaceAll("\\s*[-\u2013|]\\s*Claude\\s*$", "").trim();
        if (title.isEmpty() || title.equalsIgnoreCase("Claude")) return;
        for (String[] c : t.chats) if (c[0].equals(u)) { if (!c[1].equals(title)) { c[1] = title; save(); } return; }
    }

    // ---- LIVE reads: straight from the saved session list, nothing cached, safe from any thread and without the app open ----
    // Automations use these when they RUN, so a renamed session / a newer chat is always picked up.
    private static JSONObject rawTab(Context c, String sid) {
        if (sid == null || sid.isEmpty()) return null;
        try {
            String j = c.getApplicationContext().getSharedPreferences("s", Context.MODE_PRIVATE).getString("tabsV2", null);
            if (j == null) return null;
            JSONObject o = new JSONObject(j);
            String[] lists = {"tabs", "parked"};
            for (String key : lists) {
                JSONArray a = o.optJSONArray(key);
                if (a == null) continue;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject t = a.optJSONObject(i);
                    if (t != null && sid.equals(t.optString("id"))) return t;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** The session's CURRENT name (what you see on its row now). Falls back to the given text if the session is not found. */
    static String liveName(Context c, String sid, String fallback) {
        JSONObject t = rawTab(c, sid);
        String n = t == null ? "" : t.optString("name", "");
        return n.isEmpty() ? (fallback == null ? "" : fallback) : n;
    }

    /** The newest Claude chat link of the session right now, or "" if it has none. */
    static String liveLastChat(Context c, String sid) {
        JSONObject t = rawTab(c, sid);
        if (t == null) return "";
        JSONArray ca = t.optJSONArray("chats");   // newest first
        if (ca != null) for (int i = 0; i < ca.length(); i++) {
            JSONArray ch = ca.optJSONArray(i);
            String u = ch == null ? "" : chatUrl(ch.optString(0));
            if (!u.isEmpty()) return u;
        }
        return chatUrl(t.optString("url", ""));   // no list yet: the page the session was last on, if it is a chat
    }

    void touch(String id) {
        lastId = id;
        java.util.ArrayList<String> l = new java.util.ArrayList<>();
        l.add(id);
        for (Tab q : tabs) if (q.id.equals(id)) q.lastUsed = System.currentTimeMillis();
        for (String x : recent.split(",")) if (!x.isEmpty() && !x.equals(id) && l.size() < 2) l.add(x);
        String n = android.text.TextUtils.join(",", l);
        if (!n.equals(recent)) { recent = n; save(); }
    }
    int dlMode = 0;   // 0 ask, 1 replace, 2 normal, 3 rename, 4 other app
    // Settings > Download file names (see DlName)
    String dlTpl = "";   // name pattern, "" = keep the original name
    int dlSpace = 0, dlCase = 0, dlMax = 0;   // spaces: 0 keep/1 _/2 -/3 remove; letters: 0 keep/1 lower/2 UPPER; longest name, 0 = no limit
    boolean dlClean = false;   // replace emoji / odd characters with _
    long dlCount = 0;   // counter used by {n}

    DlName.Opts dlOpts() {
        DlName.Opts o = new DlName.Opts();
        o.tpl = dlTpl; o.space = dlSpace; o.letters = dlCase; o.max = dlMax; o.clean = dlClean;
        return o;
    }
    String home = DEFAULT_HOME;
    int statusColor = 0;   // 0 = system default, else ARGB of the status bar background
    int statusIcons = 0;   // clock/icons: 0 auto (by contrast), 1 dark, 2 light

    private final SharedPreferences p;

    Store(Context c) {
        p = c.getSharedPreferences("s", Context.MODE_PRIVATE);
        load();
    }

    /** True only on a brand-new install (nothing saved yet, not even the old format). */
    boolean isFresh() {
        return !p.contains("tabsV2") && !p.contains("tabs");
    }

    boolean hasFolder(String f) {
        for (String x : folders) if (x.equals(f)) return true;
        return false;
    }

    /** Adds a folder (or returns the existing one with the same name). Returns null for an empty name. */
    String addFolder(String name) {
        if (name == null) return null;
        name = name.trim();
        if (name.isEmpty()) return null;
        for (String x : folders) if (x.equalsIgnoreCase(name)) return x;
        folders.add(name);
        save();
        return name;
    }

    int folderCount(String f) {
        int n = 0;
        for (Tab t : tabs) if (t.folder.equals(f)) n++;
        return n;
    }

    void renameFolder(String from, String to) {
        for (int i = 0; i < folders.size(); i++) if (folders.get(i).equals(from)) folders.set(i, to);
        for (Tab t : all()) if (t.folder.equals(from)) t.folder = to;
        save();
    }

    void deleteFolder(String f) {
        folders.remove(f);
        for (Tab t : all()) if (t.folder.equals(f)) t.folder = "";
        save();
    }

    Tab byId(String id) {
        for (Tab t : tabs) if (t.id.equals(id)) return t;
        return null;
    }

    // ---- link rules ----

    /** The session a link must open in (a link rule whose session still exists), or null = no rule, use the normal behaviour. */
    Tab routeFor(String url) {
        String host = null;
        try { host = android.net.Uri.parse(url == null ? "" : url).getHost(); } catch (Throwable ignored) { }
        if (host == null) return null;
        ArrayList<String[]> live = new ArrayList<>();
        for (String[] r : routes) if (byId(r[1]) != null) live.add(r);
        String[] r = Route.pick(live, host);
        return r == null ? null : byId(r[1]);
    }

    /** Adds the rule, or changes the session of the rule that already exists for this website. */
    void setRoute(String domain, String sid) {
        for (String[] r : routes) if (r[0].equals(domain)) { r[1] = sid; save(); return; }
        routes.add(new String[]{domain, sid});
        save();
    }

    void removeRoute(String domain) {
        for (int i = routes.size() - 1; i >= 0; i--) if (routes.get(i)[0].equals(domain)) routes.remove(i);
        save();
    }

    Tab main() {
        for (Tab t : tabs) if (t.main) return t;
        return null;
    }

    Tab main(int g) {
        for (Tab t : tabs) if (t.main && t.grp == g) return t;
        return null;
    }

    /** The numbers of all MAIN sessions that exist, smallest first. */
    ArrayList<Integer> mainNumbers() {
        ArrayList<Integer> r = new ArrayList<>();
        for (Tab t : tabs) if (t.main && !r.contains(t.grp)) r.add(t.grp);
        java.util.Collections.sort(r);
        return r;
    }

    /** The smallest MAIN number nobody uses yet. */
    int nextFreeMain() {
        int g = 1;
        while (main(g) != null) g++;
        return g;
    }

    /** The biggest MAIN number in use (0 = none). */
    int highestMain() {
        int h = 0;
        for (Tab t : tabs) if (t.main && t.grp > h) h = t.grp;
        return h;
    }

    Tab create(String name) {
        Tab t = new Tab("p" + (++counter), name, home);
        t.link = false;   // the New session dialog decides
        tabs.add(t);
        return t;
    }

    void save() {
        p.edit().putString("tabsV2", exportJson(false)).apply();
    }

    static void defaultMarks(ArrayList<String[]> m) {
        m.clear();
        m.add(new String[]{"Gmail", "https://mail.google.com/"});
        m.add(new String[]{"Add Google account", "https://accounts.google.com/AddSession"});
        m.add(new String[]{"My Google account", "https://myaccount.google.com/"});
        m.add(new String[]{"2-Step / backup codes", "https://myaccount.google.com/signinoptions/two-step-verification"});
        m.add(new String[]{"YouTube", "https://www.youtube.com/"});
        m.add(new String[]{"Claude", "https://claude.ai/"});
    }

    private void load() {
        defaultMarks(marks);
        String j = p.getString("tabsV2", null);
        if (j != null) {
            importJson(j);
            return;
        }
        // migrate the old format
        counter = p.getInt("n", 0);
        String s = p.getString("tabs", "");
        for (String line : s.split("\n")) {
            int k = line.indexOf('|');
            if (k > 0) {
                String id = line.substring(0, k);
                tabs.add(new Tab(id, "Session " + id.replaceAll("[^0-9]", ""), line.substring(k + 1)));
                try {
                    int num = Integer.parseInt(id.replaceAll("[^0-9]", ""));
                    if (num > counter) counter = num;
                } catch (Exception ignored) { }
            }
        }
        if (!tabs.isEmpty()) save();
    }

    private static JSONObject tabJson(Tab t) throws org.json.JSONException {
        JSONObject j = new JSONObject();
        j.put("id", t.id);
        j.put("name", t.name);
        j.put("url", t.url);
        j.put("main", t.main);
        j.put("link", t.link);
        j.put("grp", t.grp);
        j.put("folder", t.folder);
        j.put("color", t.color);
        j.put("hl", t.hl);
        j.put("info", t.info);
        j.put("pin", t.pin);
        j.put("desk", t.desktop);
        j.put("local", t.local);
        j.put("hideApi", t.hideApi);
        j.put("lim", t.limitUntil);
        j.put("lim0", t.lastLimit);
        j.put("win", t.winStart);
        j.put("used", t.lastUsed);
        JSONArray ca = new JSONArray();
        for (String[] c : t.chats) ca.put(new JSONArray().put(c[0]).put(c[1]).put(c[2]));
        j.put("chats", ca);
        return j;
    }

    private Tab tabFrom(JSONObject j) throws org.json.JSONException {
        Tab t = new Tab(j.getString("id"), j.optString("name", "Session"), j.optString("url", home));
        t.main = j.optBoolean("main", false);
        t.link = j.optBoolean("link", false);
        t.grp = Math.max(1, j.optInt("grp", 1));
        t.folder = j.optString("folder", "");
        t.color = Math.max(0, Math.min(3, j.optInt("color", 0)));
        t.hl = j.optInt("hl", 0);
        t.info = j.optString("info", "");
        t.pin = Math.max(0, Math.min(2, j.optInt("pin", 0)));
        t.desktop = j.optBoolean("desk", false);
        t.local = j.optBoolean("local", false);
        t.hideApi = j.optBoolean("hideApi", false);
        t.limitUntil = j.optLong("lim", 0);
        t.lastLimit = j.optLong("lim0", 0);
        t.winStart = j.optLong("win", 0);
        t.lastUsed = j.optLong("used", 0);
        JSONArray ca = j.optJSONArray("chats");
        if (ca != null) for (int i = 0; i < ca.length(); i++) {
            JSONArray c = ca.optJSONArray(i);
            if (c != null) t.chats.add(new String[]{c.optString(0), c.optString(1), c.optString(2)});
        }
        try {
            int num = Integer.parseInt(t.id.replaceAll("[^0-9]", ""));
            if (num > counter) counter = num;
        } catch (Exception ignored) { }
        return t;
    }

    String exportJson(boolean forApk) {
        try {
            JSONObject o = new JSONObject();
            o.put("format", 2);
            o.put("counter", counter);
            o.put("lock", lock);
            o.put("fast", fast);
            o.put("limitMode", limitMode);
            o.put("limitScanSec", limitScanSec);
            o.put("limitRules", limitRules);
            o.put("hideApiAll", hideApiAll);
            o.put("askRetry", askRetry);
            o.put("showWin", showWin);
            o.put("quickLocal", quickLocal);
            o.put("unlimitedMain", unlimitedMain);
            o.put("deskWidth", deskWidth);
            o.put("stopBtns", stopBtns);
            o.put("keepAlive", keepAlive);
            o.put("lastId", lastId);
            o.put("recent", recent);
            o.put("marksV", marksV);
            o.put("dlMode", dlMode);
            o.put("dlTpl", dlTpl);
            o.put("dlSpace", dlSpace);
            o.put("dlCase", dlCase);
            o.put("dlMax", dlMax);
            o.put("dlClean", dlClean);
            o.put("dlCount", dlCount);
            o.put("home", home);
            o.put("statusColor", statusColor);
            o.put("statusIcons", statusIcons);
            JSONArray a = new JSONArray();
            for (Tab t : tabs) a.put(tabJson(t));
            o.put("tabs", a);
            JSONArray fa = new JSONArray();
            for (String f : folders) fa.put(f);
            o.put("folders", fa);
            JSONArray pk = new JSONArray();
            for (Tab t : parked) pk.put(tabJson(t));
            o.put("parked", pk);
            JSONArray mk = new JSONArray();
            for (String[] m : marks) {
                JSONObject j = new JSONObject();
                j.put("n", m[0]);
                j.put("u", m[1]);
                mk.put(j);
            }
            o.put("marks", mk);
            JSONArray ra = new JSONArray();
            for (String[] r : routes) ra.put(new JSONObject().put("d", r[0]).put("s", r[1]));
            o.put("routes", ra);
            if (!forApk) {
                JSONArray d = new JSONArray();
                for (String s : pendingDel) d.put(s);
                o.put("del", d);
            }
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    boolean importJson(String s) {
        try {
            JSONObject o = new JSONObject(s);
            tabs.clear();
            pendingDel.clear();
            counter = o.optInt("counter", 0);
            lock = o.optBoolean("lock", false);
            fast = o.optBoolean("fast", false);
            limitMode = Math.max(0, Math.min(2, o.optInt("limitMode", 0)));
            limitScanSec = Math.max(0, Math.min(3600, o.optInt("limitScanSec", 15)));
            limitRules = o.optString("limitRules", DEF_LIMIT_RULES);
            if (limitRules.trim().isEmpty()) limitRules = DEF_LIMIT_RULES;
            hideApiAll = o.optBoolean("hideApiAll", false);
            askRetry = o.optBoolean("askRetry", true);
            showWin = o.optBoolean("showWin", true);
            quickLocal = o.optBoolean("quickLocal", false);
            unlimitedMain = o.optBoolean("unlimitedMain", true);
            deskWidth = Math.max(600, Math.min(3000, o.optInt("deskWidth", 1280)));
            stopBtns = o.optBoolean("stopBtns", true);
            keepAlive = Math.max(1, Math.min(12, o.optInt("keepAlive", 4)));
            lastId = o.optString("lastId", "");
            recent = o.optString("recent", "");
            dlMode = Math.max(0, Math.min(4, o.optInt("dlMode", 0)));
            dlTpl = o.optString("dlTpl", "");
            dlSpace = Math.max(0, Math.min(3, o.optInt("dlSpace", 0)));
            dlCase = Math.max(0, Math.min(2, o.optInt("dlCase", 0)));
            dlMax = Math.max(0, Math.min(255, o.optInt("dlMax", 0)));
            dlClean = o.optBoolean("dlClean", false);
            dlCount = Math.max(0L, o.optLong("dlCount", 0));
            home = o.optString("home", DEFAULT_HOME);
            statusColor = o.optInt("statusColor", 0);
            statusIcons = Math.max(0, Math.min(2, o.optInt("statusIcons", 0)));
            JSONArray a = o.optJSONArray("tabs");
            if (a != null) for (int i = 0; i < a.length(); i++) tabs.add(tabFrom(a.getJSONObject(i)));
            folders.clear();
            JSONArray fa = o.optJSONArray("folders");
            if (fa != null) for (int i = 0; i < fa.length(); i++) {
                String f = fa.optString(i, "");
                if (!f.isEmpty() && !hasFolder(f)) folders.add(f);
            }
            parked.clear();
            JSONArray pk = o.optJSONArray("parked");
            if (pk != null) for (int i = 0; i < pk.length(); i++) parked.add(tabFrom(pk.getJSONObject(i)));
            JSONArray mk = o.optJSONArray("marks");
            if (mk == null) {
                defaultMarks(marks);
            } else {
                marks.clear();
                for (int i = 0; i < mk.length(); i++) {
                    JSONObject j = mk.getJSONObject(i);
                    marks.add(new String[]{j.optString("n", "Link"), j.optString("u", "https://")});
                }
            }
            if (o.optInt("marksV", 0) < 1) {   // one time: add the 2-Step / backup codes bookmark to existing lists
                boolean has = false;
                for (String[] m : marks) if (m[1].contains("two-step-verification")) has = true;
                if (!has) marks.add(Math.min(3, marks.size()), new String[]{"2-Step / backup codes", "https://myaccount.google.com/signinoptions/two-step-verification"});
            }
            marksV = 1;
            routes.clear();
            JSONArray ra = o.optJSONArray("routes");
            if (ra != null) for (int i = 0; i < ra.length(); i++) {
                JSONObject j = ra.optJSONObject(i);
                if (j == null) continue;
                String dom = Route.norm(j.optString("d", "")), sid = j.optString("s", "");
                if (!dom.isEmpty() && !sid.isEmpty()) routes.add(new String[]{dom, sid});
            }
            JSONArray d = o.optJSONArray("del");
            if (d != null) for (int i = 0; i < d.length(); i++) pendingDel.add(d.getString(i));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
