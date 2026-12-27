package a.b;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;

/** Automations ("flows"): a time + a list of blocks, each block can have an "only if" condition. Saved in flows.json. */
final class Flows {
    private Flows() { }

    static final class Step {
        String type;
        String cond = "";   // "" = always
        boolean not;        // run when the condition is FALSE
        int num;            // seconds, for blocks that need it
        String data = "";   // shortcut block: intent URI
        String label = "";  // shortcut block: name shown
        // send block: its own target. sid empty = use the automation's session / chat link / message
        String sid = "", sname = "", url = "", msg = "";
        int opt;            // VPN start block: 0 = keep going if it does not connect, 1 = stop (clean-up + alarm blocks still run)
        Step(String t) { type = t; num = defNum(t); }

        Step copy() {
            Step x = new Step(type);
            x.cond = cond; x.not = not; x.num = num; x.data = data; x.label = label;
            x.sid = sid; x.sname = sname; x.url = url; x.msg = msg; x.opt = opt;
            return x;
        }
    }

    static final class Flow {
        String id, name, sid, sname, url = "", msg;
        int h = 19, m = 0;
        boolean daily = true, on = false;
        final ArrayList<Step> steps = new ArrayList<>();
    }

    /** "20:00 daily" / "18:10 once, OFF" for lists. */
    static String when(Flow f) {
        return String.format(java.util.Locale.US, "%02d:%02d", f.h, f.m) + (f.daily ? " daily" : " once") + (f.on ? "" : ", OFF");
    }

    static final ArrayList<Flow> all = new ArrayList<>();
    private static boolean loaded = false;

    /** Chat link value meaning "the NEWEST chat of the session, looked up when the automation runs" (never frozen). */
    static final String LAST = "@last";

    static boolean isLast(String u) { return LAST.equals(u); }

    /** Chat link as shown to you. */
    static String urlText(String u, String newText) {
        return u == null || u.isEmpty() ? newText : isLast(u) ? "(always the LATEST chat of the session)" : u;
    }

    /**
     * LIVE session names: every automation (and send block) takes the session's CURRENT name from the saved session list.
     * An automation whose name was made from the session name ("<session> - limit", "<session> - continue") follows a rename;
     * a name you typed yourself is left alone. Saves only if something changed.
     */
    static synchronized boolean refreshNames(Context c) {
        load(c);
        boolean changed = false;
        for (Flow f : all) {
            String live = Store.liveName(c, f.sid, f.sname);
            String nn = f.name;
            if (f.sid != null && f.id.equals(Auto.limitFid(c, f.sid)) && f.name.endsWith(" - limit")) {
                nn = live + " - limit";   // limit automations: always "<session now> - limit"
            } else if (!live.equals(f.sname) && f.sname != null && !f.sname.isEmpty() && f.name.startsWith(f.sname)) {
                nn = live + f.name.substring(f.sname.length());
            }
            if (!nn.equals(f.name)) { f.name = nn; changed = true; }
            if (!live.equals(f.sname)) { f.sname = live; changed = true; }
            for (Step s : f.steps) {
                if (s.sid.isEmpty()) continue;
                String l2 = Store.liveName(c, s.sid, s.sname);
                if (!l2.equals(s.sname)) { s.sname = l2; changed = true; }
            }
        }
        if (changed) save(c);
        return changed;
    }

    static final String[][] TYPES = {
            {"wake", "Wake the screen"},
            {"unlock", "Unlock the phone (pattern)"},
            {"wifi_on", "Wi-Fi on"},
            {"wifi_off", "Wi-Fi off - clean-up"},
            {"data_on", "Mobile data on"},
            {"data_off", "Mobile data off - clean-up"},
            {"wait_net", "Wait for internet (seconds)"},
            {"wait", "Wait (seconds)"},
            {"ask", "Ask first with countdown (seconds)"},
            {"send", "Open the session and send the message"},
            {"shortcut", "Run an app shortcut / open an app"},
            {"vpn_on", "Start the VPN (open its app / shortcut, wait until connected)"},
            {"vpn_off", "Turn the VPN off (stops its app) - clean-up"},
            {"alarm", "Ring a loud alarm until you stop it - clean-up"},
            {"lock", "Lock the screen - clean-up"},
            {"stop", "Stop here (skip the rest; clean-up and alarm blocks still run)"},
    };

    static final String[][] CONDS = {
            {"screen_on", "the screen is on"},
            {"locked", "the phone is locked"},
            {"in_use", "the phone is in use (on and unlocked)"},
            {"wifi_on", "Wi-Fi is switched on"},
            {"wifi_up", "Wi-Fi has internet"},
            {"data_on", "mobile data is on"},
            {"net_up", "there is internet"},
            {"s_wifi", "Wi-Fi was on when this started"},
            {"s_data", "mobile data was on when this started"},
            {"s_locked", "the phone was off or locked when this started"},
            {"s_use", "the phone was in use when this started"},
            {"vpn_up", "the VPN is connected"},
            {"s_vpn", "the VPN was already connected when this started"},
            {"failed", "a message was NOT sent (something failed so far)"},
            {"sent_ok", "a message was sent so far"},
    };

    /**
     * Clean-up blocks (undo what the automation switched on, or warn you). They do not run in the middle: they are held until the
     * LAST automation of a group that runs together has finished, so the phone is unlocked once and locked once.
     */
    static boolean isEnd(String t) {
        return t.equals("lock") || t.equals("wifi_off") || t.equals("data_off") || t.equals("vpn_off") || t.equals("alarm");
    }

    /** A new block with the settings that make sense for its kind (alarm: only if something was not sent; VPN off: only if we turned it on). */
    static Step newStep(String type) {
        Step s = new Step(type);
        if (type.equals("alarm")) { s.cond = "failed"; s.not = false; }
        if (type.equals("vpn_off")) { s.cond = "s_vpn"; s.not = true; }
        if (type.equals("vpn_on")) { s.cond = "vpn_up"; s.not = true; }
        return s;
    }

    static boolean hasNum(String t) {
        return t.equals("wait_net") || t.equals("wait") || t.equals("ask") || t.equals("vpn_on") || t.equals("alarm");
    }

    static int defNum(String t) {
        return t.equals("wait_net") ? 10 : t.equals("ask") ? 5 : t.equals("wait") ? 5 : t.equals("vpn_on") ? 40 : t.equals("alarm") ? 120 : 0;
    }

    static String typeLabel(String t) {
        for (String[] x : TYPES) if (x[0].equals(t)) return x[1];
        return t;
    }

    static String condLabel(String c) {
        for (String[] x : CONDS) if (x[0].equals(c)) return x[1];
        return c;
    }

    static String condText(Step s) {
        if (s.cond.isEmpty()) return "(always)";
        return (s.not ? "NOT " : "") + condLabel(s.cond);
    }

    static String label(Step s) {
        String t = typeLabel(s.type);
        if (s.type.equals("vpn_on")) {
            t = "Start the VPN: " + (s.label.isEmpty() ? "(no app chosen)" : s.label) + ", wait up to " + s.num + " s"
                    + (s.opt == 1 ? ", stop if it does not connect" : "");
        } else if (s.type.equals("vpn_off")) {
            t = "Turn the VPN off" + (s.label.isEmpty() ? " (the app of the start block)" : ": " + s.label);
        } else if (s.type.equals("alarm")) {
            t = "Ring a loud alarm (max " + s.num + " s)";
        } else if (hasNum(s.type)) t = t.replace("(seconds)", "").replace("seconds", "").trim() + " " + s.num + " s";
        if (s.type.equals("send") && s.num > 0) t += " (+" + s.num + (s.num == 1 ? " retry)" : " retries)");
        if (s.type.equals("send") && !s.sid.isEmpty()) {
            t += " -> " + s.sname + (s.url.isEmpty() ? " (new chat)" : isLast(s.url) ? " (latest chat)" : " (chat)");
            if (!s.msg.isEmpty()) t += ": " + (s.msg.length() > 20 ? s.msg.substring(0, 20) + "..." : s.msg);
        }
        if (s.type.equals("shortcut")) t += ": " + (s.label.isEmpty() ? "(none chosen)" : s.label);
        return t + (s.cond.isEmpty() ? "" : "  -  only if " + condText(s));
    }

    static JSONObject stepJson(Step s) throws org.json.JSONException {
        return new JSONObject().put("t", s.type).put("c", s.cond).put("n", s.not).put("v", s.num).put("d", s.data).put("l", s.label)
                .put("si", s.sid).put("sn", s.sname).put("u", s.url).put("m", s.msg).put("o", s.opt);
    }

    static Step stepFrom(JSONObject sj) {
        Step s = new Step(sj.optString("t", "wait"));
        s.cond = sj.optString("c", "");
        s.not = sj.optBoolean("n", false);
        s.num = sj.optInt("v", s.num);
        s.data = sj.optString("d", "");
        s.label = sj.optString("l", "");
        s.sid = sj.optString("si", "");
        s.sname = sj.optString("sn", "");
        s.url = sj.optString("u", "");
        s.msg = sj.optString("m", "");
        s.opt = sj.optInt("o", 0);
        return s;
    }

    static int num(Flow f) {
        try { return Integer.parseInt(f.id); } catch (Exception e) { return 0; }
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "flows.json"); }

    static synchronized void load(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            File f = file(c);
            if (!f.exists()) return;
            byte[] b = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int o = 0;
                while (o < b.length) { int k = in.read(b, o, b.length - o); if (k < 0) break; o += k; }
            }
            JSONArray a = new JSONArray(new String(b, "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.getJSONObject(i);
                Flow f2 = new Flow();
                f2.id = j.getString("id");
                f2.name = j.optString("name", "Automation");
                f2.sid = j.optString("sid", "");
                f2.sname = j.optString("sname", "");
                f2.url = j.optString("url", "");
                f2.msg = j.optString("msg", Auto.DEF_MSG);
                f2.h = j.optInt("h", 19);
                f2.m = j.optInt("m", 0);
                f2.daily = j.optBoolean("daily", true);
                f2.on = j.optBoolean("on", false);
                JSONArray st = j.optJSONArray("steps");
                if (st != null) for (int k = 0; k < st.length(); k++) f2.steps.add(stepFrom(st.getJSONObject(k)));
                all.add(f2);
            }
        } catch (Throwable e) { Dbg.d("flows load failed: " + e); }
    }

    static synchronized void save(Context c) {
        try {
            JSONArray a = new JSONArray();
            for (Flow f : all) {
                JSONObject j = new JSONObject();
                j.put("id", f.id).put("name", f.name).put("sid", f.sid).put("sname", f.sname).put("url", f.url)
                        .put("msg", f.msg).put("h", f.h).put("m", f.m).put("daily", f.daily).put("on", f.on);
                JSONArray st = new JSONArray();
                for (Step s : f.steps) st.put(stepJson(s));
                j.put("steps", st);
                a.put(j);
            }
            File tmp = new File(c.getFilesDir(), "flows.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(a.toString().getBytes("UTF-8")); }
            if (!tmp.renameTo(file(c))) { file(c).delete(); tmp.renameTo(file(c)); }
        } catch (Throwable e) { Dbg.d("flows save failed: " + e); }
        try {   // the session rows show their automations: redraw them whenever an automation changes
            final MainActivity a = MainActivity.inst;
            if (a != null) a.runOnUiThread(a::refreshUi);
        } catch (Throwable ignored) { }
    }

    static synchronized Flow byId(String id) {
        if (id == null) return null;
        for (Flow f : all) if (f.id.equals(id)) return f;
        return null;
    }

    /** What one send block sends: its own session / chat / message, or the automation's. */
    static Flow target(Flow f, Step s) {
        Flow t = new Flow();
        boolean own = !s.sid.isEmpty();
        t.id = f.id;
        t.name = f.name;
        t.sid = own ? s.sid : f.sid;
        t.sname = own ? s.sname : f.sname;
        t.url = own ? s.url : f.url;
        t.msg = s.msg.isEmpty() ? f.msg : s.msg;
        return t;
    }

    static synchronized Flow find(String sid, String url) {
        for (Flow f : all) if (f.sid.equals(sid) && f.url.equals(url)) return f;
        return null;
    }

    /**
     * True if this automation belongs to the session: it is the automation's own session (the "Session:" line of its editor),
     * or one of its send blocks has that session as its own target.
     */
    static boolean involves(Flow f, String sid) {
        if (sid == null || sid.isEmpty()) return false;
        if (sid.equals(f.sid)) return true;
        for (Step s : f.steps) if (s.type.equals("send") && sid.equals(s.sid)) return true;
        return false;
    }

    /**
     * Every automation of this session, earliest time first: the one the "Automation when the limit is set" option makes
     * (the caller shows it as "Auto") and the ones you made yourself (shown as "Manual"). Shown on the session row.
     */
    static synchronized ArrayList<Flow> forSession(Context c, String sid) {
        load(c);
        ArrayList<Flow> r = new ArrayList<>();
        for (Flow f : all) if (involves(f, sid)) r.add(f);
        java.util.Collections.sort(r, (x, y) -> (x.h * 60 + x.m) - (y.h * 60 + y.m));
        return r;
    }

    /** The usual night routine: unlock, get internet, ask if you are using the phone, send, undo what we changed. */
    static void defaultSteps(Flow f) {
        f.steps.clear();
        add(f, "wake", "screen_on", true, 0);
        add(f, "unlock", "locked", false, 0);
        add(f, "wifi_on", "wifi_on", true, 0);
        add(f, "wait_net", "", false, 10);
        add(f, "data_on", "net_up", true, 0);
        add(f, "wait_net", "net_up", true, 10);
        add(f, "stop", "net_up", true, 0);
        add(f, "ask", "s_use", false, 5);
        add(f, "send", "", false, 0);
        add(f, "wifi_off", "s_wifi", true, 0);
        add(f, "data_off", "s_data", true, 0);
        add(f, "lock", "s_locked", false, 0);
    }

    /** Saves this automation's blocks as the starting blocks of every new automation (kept in the backed-up auto prefs). */
    static void saveTemplate(Context c, Flow f) {
        try {
            JSONArray st = new JSONArray();
            for (Step s : f.steps) st.put(stepJson(s));
            Auto.p(c).edit().putString("tpl", st.toString()).apply();
        } catch (Throwable e) { Dbg.d("template save failed: " + e); }
    }

    /** Blocks from the saved template; the factory routine if none was saved. */
    static void applyDefault(Context c, Flow f) {
        String s = Auto.p(c).getString("tpl", "");
        if (s.isEmpty()) { defaultSteps(f); return; }
        try {
            JSONArray st = new JSONArray(s);
            ArrayList<Step> n = new ArrayList<>();
            for (int k = 0; k < st.length(); k++) n.add(stepFrom(st.getJSONObject(k)));
            f.steps.clear();
            f.steps.addAll(n);
        } catch (Throwable e) { Dbg.d("template load failed: " + e); defaultSteps(f); }
    }

    private static void add(Flow f, String t, String c, boolean not, int num) {
        Step s = new Step(t);
        s.cond = c;
        s.not = not && !c.isEmpty();
        if (num > 0) s.num = num;
        f.steps.add(s);
    }

    static synchronized Flow create(Context c, String sid, String sname, String url) {
        int max = 0;
        for (Flow x : all) max = Math.max(max, num(x));
        Flow f = new Flow();
        f.id = String.valueOf(max + 1);
        f.sid = sid;
        f.sname = sname;
        f.url = url;
        f.name = sname + (url.isEmpty() ? "" : " - continue");
        f.msg = url.isEmpty() ? Auto.msgNew(c) : Auto.msgLast(c);   // your two messages (Automations > Change ALL)
        applyDefault(c, f);
        all.add(f);
        save(c);
        return f;
    }

    /**
     * The chat link a send should use after a bulk change.
     * mode 1 = LAST chat: the live marker (the newest chat is looked up each time the automation runs, so a chat you open
     * later is used; a link saved today would go stale). mode 2 = new chat. mode 3 = keep what it has.
     */
    private static String wantUrl(int mode, String cur) {
        if (mode == 2) return "";                       // new chat
        if (mode == 3) return cur == null ? "" : cur;   // messages only: the chat stays
        return LAST;                                    // newest chat, read when it runs
    }

    /**
     * Sets chat + message of EVERY automation (and of the send blocks that have their own session) in one go.
     * mode 1 = last chat of each session, 2 = new chat, 3 = messages only (each keeps its own chat).
     * A last-chat send gets your "last chat" message, a new-chat send gets your "new chat" message.
     * Time, ON/OFF, repeat and the other blocks are not touched. Returns a short report.
     */
    static synchronized String applyAll(Context c, int mode, Store st) {
        load(c);
        final String ml = Auto.msgLast(c), mn = Auto.msgNew(c);
        int n = 0, noChat = 0;
        for (Flow f : all) {
            String u = wantUrl(mode, f.url);
            if (mode == 1 && Store.liveLastChat(c, f.sid).isEmpty()) noChat++;
            f.url = u;
            f.msg = u.isEmpty() ? mn : ml;
            for (Step s : f.steps) {
                if (!s.type.equals("send")) continue;
                if (s.sid.isEmpty()) { s.msg = ""; continue; }   // uses the automation's chat + message
                String u2 = wantUrl(mode, s.url);
                if (mode == 1 && Store.liveLastChat(c, s.sid).isEmpty()) noChat++;
                s.url = u2;
                s.msg = u2.isEmpty() ? mn : ml;
            }
            n++;
        }
        save(c);
        Dbg.d("flow: bulk change mode=" + mode + " automations=" + n + " noSavedChat=" + noChat);
        return n + (n == 1 ? " automation" : " automations") + " changed"
                + (noChat > 0 ? ". " + noChat + " have no saved chat yet: they open a new chat until one is saved" : "");
    }

    // ---------------------------------------------------------------- blocks for ALL automations

    /** Where a block goes: 0 = very start, 1 = right before the first send block, 2 = right after the last send block, 3 = very end, 4 = step number. */
    static final String[] POS = {"At the very START", "Right BEFORE the first send block", "Right AFTER the last send block",
            "At the very END", "At step number..."};

    static int posIndex(Flow f, int pos, int numAt) {
        int n = f.steps.size(), first = -1, last = -1;
        for (int i = 0; i < n; i++) if (f.steps.get(i).type.equals("send")) { if (first < 0) first = i; last = i; }
        switch (pos) {
            case 0: return 0;
            case 1: return first < 0 ? n : first;
            case 2: return last < 0 ? n : last + 1;
            case 4: return Math.max(0, Math.min(n, numAt - 1));
            default: return n;
        }
    }

    /** The place that suits a kind of block, so the usual choice needs no thinking. */
    static int defPos(String type) {
        switch (type) {
            case "vpn_on": return 1;
            case "vpn_off": return 2;
            case "alarm": case "lock": case "wifi_off": case "data_off": case "stop": return 3;
            default: return 1;
        }
    }

    private static boolean sameBlock(Step a, Step b) {
        if (!a.type.equals(b.type)) return false;
        if (a.type.equals("shortcut")) return a.data.equals(b.data);
        return true;
    }

    private static boolean has(java.util.List<Step> l, Step d) {
        for (Step x : l) if (sameBlock(x, d)) return true;
        return false;
    }

    /** Adds the block to EVERY automation (skips those that already have this kind of block) and, if wanted, to the default for new ones. */
    static synchronized String addBlockAll(Context c, Step d, int pos, int numAt, boolean alsoDefault) {
        load(c);
        int added = 0, had = 0;
        for (Flow f : all) {
            if (has(f.steps, d)) { had++; continue; }
            f.steps.add(posIndex(f, pos, numAt), d.copy());
            added++;
        }
        boolean tpl = false;
        if (alsoDefault) {
            Flow t = new Flow();
            applyDefault(c, t);
            if (!has(t.steps, d)) { t.steps.add(posIndex(t, pos, numAt), d.copy()); saveTemplate(c, t); tpl = true; }
        }
        save(c);
        Dbg.d("flow: block " + d.type + " added to " + added + " automations, had " + had + ", default=" + tpl);
        return "Added to " + added + (added == 1 ? " automation" : " automations") + (had > 0 ? ", " + had + " already had it" : "")
                + (alsoDefault ? (tpl ? ". New automations will start with it too" : ". The default for new ones already has it") : "");
    }

    private static int copyInto(java.util.List<Step> l, Step d) {
        int n = 0;
        for (Step x : l) {
            if (!x.type.equals(d.type)) continue;
            x.cond = d.cond; x.not = d.not; x.opt = d.opt;
            if (hasNum(x.type) || x.type.equals("send")) x.num = d.num;
            if (x.type.equals("vpn_on") || x.type.equals("vpn_off") || x.type.equals("shortcut")) { x.data = d.data; x.label = d.label; }
            n++;
        }
        return n;
    }

    /** Puts the settings of the block (seconds / tries, app, only-if, VPN option) on every block of its kind in every automation. */
    static synchronized String updateBlockAll(Context c, Step d, boolean alsoDefault) {
        load(c);
        int n = 0;
        for (Flow f : all) n += copyInto(f.steps, d);
        if (alsoDefault) {
            Flow t = new Flow();
            applyDefault(c, t);
            if (copyInto(t.steps, d) > 0) saveTemplate(c, t);
        }
        save(c);
        Dbg.d("flow: block " + d.type + " changed in " + n + " places");
        return n + (n == 1 ? " block" : " blocks") + " changed";
    }

    private static int removeFrom(java.util.List<Step> l, String type) {
        int n = 0;
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).type.equals(type)) { l.remove(i); n++; }
        return n;
    }

    /** Removes every block of this kind from every automation (and from the default for new ones). */
    static synchronized String removeBlockAll(Context c, String type, boolean alsoDefault) {
        load(c);
        int n = 0;
        for (Flow f : all) n += removeFrom(f.steps, type);
        if (alsoDefault) {
            Flow t = new Flow();
            applyDefault(c, t);
            if (removeFrom(t.steps, type) > 0) saveTemplate(c, t);
        }
        save(c);
        Dbg.d("flow: block " + type + " removed: " + n);
        return n + (n == 1 ? " block" : " blocks") + " removed";
    }

    /** A copy of an automation (OFF, so it does not run by surprise). */
    static synchronized Flow duplicate(Context c, Flow o) {
        int max = 0;
        for (Flow x : all) max = Math.max(max, num(x));
        Flow f = new Flow();
        f.id = String.valueOf(max + 1);
        f.name = o.name + " (copy)";
        f.sid = o.sid; f.sname = o.sname; f.url = o.url; f.msg = o.msg;
        f.h = o.h; f.m = o.m; f.daily = o.daily; f.on = false;
        for (Step s : o.steps) f.steps.add(s.copy());
        all.add(f);
        save(c);
        return f;
    }

    /** Switch every automation ON or OFF and re-arm / clear the alarms. */
    static synchronized int setAllOn(Context c, boolean on) {
        load(c);
        int n = 0;
        for (Flow f : all) if (f.on != on) { f.on = on; n++; }
        save(c);
        for (Flow f : new ArrayList<>(all)) Auto.scheduleOne(c, f);
        return n;
    }

    static synchronized void remove(Context c, Flow f) {
        Auto.cancelAlarm(c, f);
        all.remove(f);
        save(c);
    }
}
