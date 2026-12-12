package a.b;

import android.app.KeyguardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Runs an automation: its blocks one after another, skipping blocks whose "only if" is not met. */
final class Engine {
    private Engine() { }

    static volatile boolean running = false, stop = false;
    /** Seconds the "Try again in ... minutes" box waits for an answer (see MainActivity.ASK_MINUTES_SECS) before it uses the suggested minutes. */
    static final int ASK_MINUTES_WAIT = 75;
    private static final Object LK = new Object();
    private static final java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
    private static PowerManager.WakeLock wl;

    /**
     * Automations that run together (same time, or queued while one runs, or due within "Run together" minutes) form ONE group:
     * the phone is woken / unlocked once, the state it had at the start is remembered for the whole group, and the clean-up blocks
     * (Wi-Fi off, data off, VPN off, lock) run once, after the LAST automation of the group. The alarm block comes first of those.
     */
    private static final class Chain {
        boolean init, wifi0, data0, locked0, inUse0, wasFg, vpn0;
        boolean sent, failed, alarmed;
        final StringBuilder failNames = new StringBuilder();
        final java.util.ArrayList<Flows.Step> held = new java.util.ArrayList<>();
        final java.util.HashSet<String> ran = new java.util.HashSet<>();
        Run last;
    }

    private static final class Run {
        Flows.Flow f;
        Chain ch;
        boolean manual, wifi0, data0, locked0, inUse0, wasFg;
        boolean sent, userStop, flowStop;
        boolean postponed;   // "Try again in N minutes": not a failure, not a cancel
        int retryMin;
        long retryAt;
        String err = "";
        final StringBuilder ok = new StringBuilder(), bad = new StringBuilder();
        int stopAt;
    }

    static void start(Context c, String fid, boolean manual) { start(c, fid, manual, false); }

    /** Automations started by the "Run ALL" button: they run as if you tapped "Run now" on each (no "ask first" box, app lock does not block them). */
    private static final java.util.HashSet<String> runAllIds = new java.util.HashSet<>();

    private static boolean inRunAll(String fid) {
        synchronized (LK) { return fid != null && runAllIds.contains(fid); }
    }

    /**
     * "Run ALL automations now": every id is started one after another in ONE group (the phone is woken / unlocked once, Wi-Fi / VPN /
     * lock clean-up runs once at the end). Nothing is asked: the "Sending to ... 5 seconds" box is skipped. If an automation is already
     * running, the rest simply wait behind it.
     */
    static void startAll(Context c, java.util.List<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        final java.util.LinkedHashSet<String> uniq = new java.util.LinkedHashSet<>(ids);   // each automation once, in the order given
        synchronized (LK) { runAllIds.addAll(uniq); }
        Dbg.d("flow: RUN ALL " + uniq.size() + " automations, no questions");
        for (String id : uniq) start(c, id, true);   // manual = true: it is YOUR tap, so the schedule of each automation is left alone
    }

    /** retry = this is a "try again in N minutes" run: the normal daily / once alarm was already handled when the first run started. */
    static void start(Context c, String fid, boolean manual, boolean retry) {
        final Context app = c.getApplicationContext();
        Dbg.init(app);
        Flows.load(app);
        final Flows.Flow f = Flows.byId(fid);
        if (f == null) { Dbg.d("flow: unknown id " + fid); return; }
        if (!manual && !retry) Auto.afterRun(app, f);
        synchronized (LK) {
            if (running) {
                if (!queue.contains(fid)) queue.add(fid);
                Dbg.d("flow: busy, queued " + f.name);
                return;
            }
            running = true;
            stop = false;
            queue.clear();
        }
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ar:flow");
            wl.acquire(30 * 60 * 1000L);
        } catch (Throwable ignored) { }
        final boolean man = manual;
        new Thread(() -> loop(app, fid, man)).start();
    }

    static void requestStop() {
        stop = true;
        synchronized (LK) { queue.clear(); runAllIds.clear(); }
        final MainActivity a = MainActivity.inst;
        if (a != null) a.runOnUiThread(a::engAbort);
    }

    private static void loop(Context c, String first, boolean manual) {
        String id = first;
        boolean man = manual;
        Chain ch = new Chain();
        while (true) {
            while (id != null) {
                Flows.Flow f = Flows.byId(id);
                if (f != null) {
                    try { runOne(c, f, man, ch); }
                    catch (Throwable e) {
                        Dbg.d("flow: error " + e);
                        if (f.sid != null && f.id.equals(Auto.limitFid(c, f.sid))) Auto.setMark(c, f.sid, Auto.M_FAILED);
                    }
                }
                synchronized (LK) { id = stop ? null : queue.poll(); }
                if (id == null && !stop && !man) id = waitPending(c, ch);   // another automation is due within a minute or so: keep the phone ready for it
                man = inRunAll(id);   // started by the "Run ALL" button = started by you; anything else that was queued is a scheduled one
            }
            try { finishChain(c, ch); } catch (Throwable e) { Dbg.d("flow: clean-up error " + e); }
            Auto.cancel(c, Auto.N_RUN);
            ch = new Chain();
            synchronized (LK) {
                id = stop ? null : queue.poll();
                if (id == null) { running = false; queue.clear(); runAllIds.clear(); }
            }
            if (id == null) break;
        }
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ groups: who else is coming?
    private static long nextTrigger(Flows.Flow o, long now) {
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.set(java.util.Calendar.HOUR_OF_DAY, o.h);
        t.set(java.util.Calendar.MINUTE, o.m);
        t.set(java.util.Calendar.SECOND, 0);
        t.set(java.util.Calendar.MILLISECOND, 0);
        if (t.getTimeInMillis() < now - 20000L) t.add(java.util.Calendar.DAY_OF_YEAR, 1);   // a few seconds late is still "now"
        return t.getTimeInMillis();
    }

    /** An automation that is ON, has not run in this group, and is due within the "Run together" window (Automations screen). */
    private static Flows.Flow pendingSoon(Context c, Chain ch) {
        long now = System.currentTimeMillis();
        long win = (Auto.batchMin(c) * 60L + 5) * 1000L;
        Flows.Flow best = null;
        long bestT = Long.MAX_VALUE;
        for (Flows.Flow o : new java.util.ArrayList<>(Flows.all)) {
            if (!o.on || ch.ran.contains(o.id)) continue;
            long t = nextTrigger(o, now);
            if (t - now <= win && t < bestT) { best = o; bestT = t; }
        }
        return best;
    }

    private static boolean moreComing(Context c, Chain ch, boolean manual) {
        synchronized (LK) { if (!queue.isEmpty()) return true; }
        return !manual && pendingSoon(c, ch) != null;
    }

    /** Waits (phone stays unlocked, Wi-Fi / VPN stay on) until the next automation of the group fires. Returns its id, or null. */
    private static String waitPending(Context c, Chain ch) {
        Flows.Flow p = pendingSoon(c, ch);
        if (p == null) return null;
        long t = nextTrigger(p, System.currentTimeMillis());
        long until = t + 75000L;
        Dbg.d("flow: waiting for the next automation " + p.name + " at " + String.format(java.util.Locale.US, "%02d:%02d", p.h, p.m));
        Auto.note(c, Auto.N_RUN, "Next automation soon: " + p.name,
                "At " + String.format(java.util.Locale.US, "%02d:%02d", p.h, p.m) + ". The phone stays ready, no second unlock.", 1);
        while (!stop && System.currentTimeMillis() < until) {
            String q;
            synchronized (LK) { q = queue.poll(); }
            if (q != null) return q;
            if (!p.on && System.currentTimeMillis() > t + 3000L) break;   // switched off meanwhile (a fired one-time automation is queued within milliseconds)
            sleepMs(500);
        }
        String q;
        synchronized (LK) { q = stop ? null : queue.poll(); }
        return q;
    }

    /** After the LAST automation of a group: the clean-up blocks, once. Alarm first; lock last; nothing is undone if the alarm rang. */
    private static void finishChain(Context c, Chain ch) {
        Run r = ch.last;
        if (r == null || stop || ch.held.isEmpty()) return;
        Dbg.d("flow: clean-up of the group: " + ch.held.size() + " blocks");
        java.util.ArrayList<Flows.Step> order = new java.util.ArrayList<>();
        for (Flows.Step x : ch.held) if (x.type.equals("alarm")) order.add(x);
        for (Flows.Step x : ch.held) if (!x.type.equals("alarm") && !x.type.equals("lock")) order.add(x);
        for (Flows.Step x : ch.held) if (x.type.equals("lock")) order.add(x);
        java.util.HashSet<String> done = new java.util.HashSet<>();
        for (Flows.Step x : order) {
            if (stop) break;
            if (ch.alarmed && !x.type.equals("alarm")) { Dbg.d("flow: alarm rang, so not undone: " + x.type); continue; }   // you need the internet / screen to resend
            String key = x.type + "|" + x.data;
            if (done.contains(key)) continue;
            if (!cond(c, r, x)) { Dbg.d("flow: skip clean-up " + x.type); continue; }
            done.add(key);
            Auto.note(c, Auto.N_RUN, "Clean-up", Flows.label(x), 1);
            Dbg.d("flow: clean-up " + x.type);
            try { exec(c, r, x, -1); } catch (Throwable e) { Dbg.d("flow: clean-up block error " + e); }
        }
    }

    private static void runOne(Context c, Flows.Flow f, boolean manual, Chain ch) {
        Flows.refreshNames(c);   // LIVE session names: the notifications below show the session's name as it is NOW
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        Run r = new Run();
        r.f = f;
        r.ch = ch;
        r.manual = manual;
        ch.last = r;
        ch.ran.add(f.id);
        if (!ch.init) {   // the state of the phone when the GROUP started (the 2nd automation must not think the unlocked phone was "in use")
            boolean on0 = pm != null && pm.isInteractive();
            boolean kl0 = km != null && km.isKeyguardLocked();
            ch.init = true;
            ch.wifi0 = wifiOn(c);
            ch.data0 = dataOn(c);
            ch.locked0 = !on0 || kl0;
            ch.inUse0 = on0 && !kl0;
            ch.wasFg = MainActivity.fg;
            ch.vpn0 = vpnUp(c);
        }
        r.wifi0 = ch.wifi0;
        r.data0 = ch.data0;
        r.locked0 = ch.locked0;
        r.inUse0 = ch.inUse0;
        r.wasFg = ch.wasFg;
        boolean on = pm != null && pm.isInteractive();
        boolean kl = km != null && km.isKeyguardLocked();
        Dbg.d("flow: shizuku granted=" + Sh.granted() + " running=" + Sh.running());
        Dbg.d("flow: start " + f.name + " wifi0=" + r.wifi0 + " data0=" + r.data0 + " locked0=" + r.locked0
                + " inUse0=" + r.inUse0 + " appFg=" + r.wasFg + " vpn0=" + ch.vpn0 + (ch.ran.size() > 1 ? " (same group as the one before)" : ""));
        int n = f.steps.size();
        int i;
        for (i = 0; i < n && !stop; i++) {
            Flows.Step s = f.steps.get(i);
            if (Flows.isEnd(s.type)) { ch.held.add(s); continue; }   // clean-up / alarm: after the last automation of the group
            if (!cond(c, r, s)) { Dbg.d("flow: skip " + (i + 1) + " " + s.type); continue; }
            Auto.note(c, Auto.N_RUN, f.name, (i + 1) + "/" + n + ": " + Flows.label(s), 1);
            Dbg.d("flow: block " + (i + 1) + " " + s.type);
            boolean go;
            try { go = exec(c, r, s, i); }
            catch (Throwable e) { Dbg.d("flow: block error " + e); go = true; }
            if (!go) break;
        }
        if (r.flowStop || r.postponed) for (int j = i + 1; j < n; j++) if (Flows.isEnd(f.steps.get(j).type)) ch.held.add(f.steps.get(j));   // "stop" skips the work, not the clean-up / alarm
        if (stop) r.userStop = true;
        ch.sent |= r.sent;
        if (r.bad.length() > 0 || r.flowStop) ch.failed = true;
        if (r.bad.length() > 0) ch.failNames.append(ch.failNames.length() > 0 ? "\n" : "").append(r.bad);
        Auto.cancel(c, Auto.N_RUN);
        int nid = 900 + Flows.num(f);
        if (r.postponed) {
            Auto.note(c, nid, "Will try again: " + f.name, "You chose to try again in " + r.retryMin + " min, at "
                    + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(r.retryAt))
                    + ". Nothing was sent yet.", 0);
        } else if (r.userStop) {
            Auto.note(c, nid, "Stopped: " + f.name, "You stopped it. "
                    + (r.ok.length() > 0 ? "Already sent to: " + r.ok : "Nothing was sent.") + "\nTap OK to remove this.", 2);
        } else {
            StringBuilder sb = new StringBuilder();
            if (r.ok.length() > 0) sb.append("Sent to: ").append(r.ok);
            if (r.bad.length() > 0) sb.append(sb.length() > 0 ? "\n" : "").append("Not sent: ").append(r.bad);
            if (sb.length() == 0) sb.append(r.flowStop ? "Not sent: no internet" : "No send block ran.");
            if (r.flowStop && r.bad.length() == 0) sb.append("\nStopped at block ").append(r.stopAt);
            String title = r.bad.length() == 0 && r.ok.length() > 0 ? "Sent: " + f.name
                    : r.ok.length() > 0 ? "Partly sent: " + f.name : "Not sent: " + f.name;
            Auto.note(c, nid, title, sb.toString(), 0);
        }
        if (f.sid != null && f.id.equals(Auto.limitFid(c, f.sid)))   // automation made by the limit option: mark the session sent / not sent
            Auto.setMark(c, f.sid, r.postponed ? Auto.M_CREATED : r.sent && r.bad.length() == 0 && !r.userStop ? Auto.M_SENT : Auto.M_FAILED);
        Dbg.d("flow: end " + f.name + " ok=[" + r.ok + "] bad=[" + r.bad + "] userStop=" + r.userStop + " postponed=" + r.postponed);
    }

    // ------------------------------------------------------------------ conditions
    private static boolean cond(Context c, Run r, Flows.Step s) {
        if (s.cond.isEmpty()) return true;
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        boolean on = pm != null && pm.isInteractive();
        boolean kl = km != null && km.isKeyguardLocked();
        boolean v;
        switch (s.cond) {
            case "screen_on": v = on; break;
            case "locked": v = kl; break;
            case "in_use": v = on && !kl; break;
            case "wifi_on": v = wifiOn(c); break;
            case "wifi_up": v = wifiUp(c); break;
            case "data_on": v = dataOn(c); break;
            case "net_up": v = netUp(c); break;
            case "s_wifi": v = r.wifi0; break;
            case "s_data": v = r.data0; break;
            case "s_locked": v = r.locked0; break;
            case "s_use": v = r.inUse0; break;
            case "vpn_up": v = vpnUp(c); break;
            case "s_vpn": v = r.ch != null && r.ch.vpn0; break;
            case "failed": v = r.bad.length() > 0 || r.flowStop || (r.ch != null && r.ch.failed); break;
            case "sent_ok": v = r.sent || (r.ch != null && r.ch.sent); break;
            default: v = true;
        }
        return s.not ? !v : v;
    }

    private static boolean wifiOn(Context c) {
        try {
            WifiManager w = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            return w != null && w.isWifiEnabled();
        } catch (Throwable e) { return false; }
    }

    private static boolean dataOn(Context c) {
        try { return Settings.Global.getInt(c.getContentResolver(), "mobile_data", 1) == 1; }
        catch (Throwable e) { return false; }
    }

    private static boolean net(Context c, boolean wifiOnly) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) continue;
                if (!wifiOnly || nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** A VPN network exists (Android marks it with the VPN transport). */
    private static boolean vpnUp(Context c) { return vpn(c, false); }

    /** ... and it has internet through it. */
    private static boolean vpnOk(Context c) { return vpn(c, true); }

    private static boolean vpn(Context c, boolean validated) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || !nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                if (!validated || nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean wifiUp(Context c) { return net(c, true); }
    private static boolean netUp(Context c) { return net(c, false); }

    // ------------------------------------------------------------------ blocks
    private static void sleepMs(long ms) {
        long end = SystemClock.elapsedRealtime() + ms;
        while (!stop && SystemClock.elapsedRealtime() < end) {
            try { Thread.sleep(Math.min(300, Math.max(1, end - SystemClock.elapsedRealtime()))); }
            catch (InterruptedException e) { return; }
        }
    }

    private static String sh(String cmd) {
        if (!Sh.granted()) Sh.waitReady(6000);
        return Sh.run(cmd);
    }

    private static boolean screenOn(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    private static void wake(Context c) {
        if (!screenOn(c)) { sh("input keyevent 224"); sleepMs(900); }
    }

    private static boolean exec(Context c, Run r, Flows.Step s, int idx) {
        switch (s.type) {
            case "wake":
                wake(c);
                break;
            case "unlock": {
                wake(c);
                KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
                if (km != null && km.isKeyguardLocked()) {
                    String pt = Auto.pat(c);
                    if (pt.isEmpty()) Dbg.d("flow: phone is locked but no pattern is saved");
                    else { sh(Auto.unlockCmd(c, pt)); sleepMs(500); }
                }
                break;
            }
            case "wifi_on":
                Dbg.d("flow: wifi on " + sh("svc wifi enable"));
                sleepMs(1500);
                break;
            case "wifi_off":
                Dbg.d("flow: wifi off " + sh("svc wifi disable"));
                sleepMs(1000);
                break;
            case "data_on":
                Dbg.d("flow: data on " + sh("svc data enable"));
                sleepMs(1500);
                break;
            case "data_off":
                Dbg.d("flow: data off " + sh("svc data disable"));
                sleepMs(1000);
                break;
            case "wait_net": {
                long end = SystemClock.elapsedRealtime() + s.num * 1000L;
                while (!stop && !netUp(c) && SystemClock.elapsedRealtime() < end) sleepMs(1000);
                boolean up = netUp(c);
                Dbg.d("flow: internet=" + up);
                if (up) sleepMs(1500);
                break;
            }
            case "wait":
                sleepMs(s.num * 1000L);
                break;
            case "ask": {
                if (inRunAll(r.f.id)) { Dbg.d("flow: Run ALL, the question is skipped for " + r.f.name); break; }
                if (!ensureUi(c)) { Dbg.d("flow: no screen for the question, continuing"); break; }
                final MainActivity a = MainActivity.inst;
                if (a == null) break;
                final CountDownLatch l = new CountDownLatch(1);
                final int[] ans = { 0 };   // 0 = go on, -1 = cancel, N > 0 = try again in N minutes
                StringBuilder names = new StringBuilder();
                for (int k = idx + 1; k < r.f.steps.size(); k++) {
                    Flows.Step ns = r.f.steps.get(k);
                    if (ns.type.equals("send")) {
                        String x = Flows.target(r.f, ns).sname;
                        if (names.indexOf(x) < 0) names.append(names.length() > 0 ? ", " : "").append(x);
                    }
                }
                final String nm = names.length() > 0 ? names.toString() : r.f.sname;
                final int secs = s.num;
                a.runOnUiThread(() -> a.engAsk(nm, secs, v -> { ans[0] = v; l.countDown(); }));
                await(l, secs + 40 + ASK_MINUTES_WAIT);   // the "how many minutes" box has its own countdown, so allow for it
                if (ans[0] > 0) {   // Try again: stop the work now, run this automation (and the ones queued behind it) again later
                    r.postponed = true;
                    r.retryMin = ans[0];
                    r.retryAt = Auto.scheduleRetry(c, r.f, ans[0]);
                    String qid;
                    synchronized (LK) { qid = queue.poll(); }
                    while (qid != null) {   // the automations that were waiting behind this one are due now too: same delay
                        Flows.Flow qf = Flows.byId(qid);
                        if (qf != null) Auto.scheduleRetry(c, qf, ans[0]);
                        synchronized (LK) { qid = queue.poll(); }
                    }
                    Dbg.d("flow: try again in " + ans[0] + " min: " + r.f.name);
                    final boolean wasFg = r.wasFg;
                    a.runOnUiThread(() -> a.engPostponed(wasFg));
                    return false;
                }
                if (ans[0] < 0) { r.userStop = true; stop = true; synchronized (LK) { queue.clear(); } return false; }
                break;
            }
            case "send": {
                final Flows.Flow tg = Flows.target(r.f, s);
                if (Flows.isLast(tg.url)) {   // "latest chat": looked up NOW, when it runs (not when the automation was made)
                    String u = Store.liveLastChat(c, tg.sid);
                    tg.url = u;
                    if (u.isEmpty() && tg.msg.equals(Auto.msgLast(c))) tg.msg = Auto.msgNew(c);   // no chat saved: new chat gets the new-chat message
                    Dbg.d("flow: latest chat of " + tg.sname + " -> " + (u.isEmpty() ? "none saved, new chat" : Dbg.url(u)));
                }
                boolean more = moreComing(c, r.ch, r.manual);   // another automation of the group is coming: AB stays in front
                for (int k = idx + 1; k < r.f.steps.size(); k++) if (r.f.steps.get(k).type.equals("send")) more = true;
                String res = "FAILED: no answer";
                for (int attempt = 0; attempt <= s.num && !stop; attempt++) {   // s.num = extra tries
                    if (attempt > 0) {
                        Dbg.d("flow: retry " + attempt + " of " + s.num + " for " + tg.sname + " after: " + res);
                        Auto.note(c, Auto.N_RUN, r.f.name, "Retry " + attempt + "/" + s.num + ": " + tg.sname, 1);
                        sleepMs(8000);
                        if (stop) break;
                    }
                    res = sendOnce(c, r, tg, more);
                    if (res.startsWith("sent") || res.contains("logged out") || res.contains("verify you are human")) break;   // neither gets better by trying again at once
                }
                if (res.startsWith("sent")) {
                    r.sent = true;
                    r.ok.append(r.ok.length() > 0 ? ", " : "").append(tg.sname);
                } else if (!stop) {
                    r.bad.append(r.bad.length() > 0 ? "\n" : "").append(tg.sname).append(" - ").append(res.replace("FAILED: ", ""));
                }
                break;
            }
            case "shortcut": {
                if (s.data.isEmpty()) { Dbg.d("flow: no shortcut chosen"); break; }
                launch(c, s);
                sleepMs(2500);
                break;
            }
            case "vpn_on": {
                if (vpnOk(c)) { Dbg.d("flow: VPN is already connected"); break; }
                if (s.data.isEmpty()) {
                    Dbg.d("flow: VPN block has no app / shortcut chosen");
                    if (s.opt == 1) { stopHere(r, idx, "no VPN app chosen"); return false; }
                    break;
                }
                launch(c, s);
                long end = SystemClock.elapsedRealtime() + s.num * 1000L;
                while (!stop && !vpnOk(c) && SystemClock.elapsedRealtime() < end) sleepMs(1000);
                boolean up = vpnUp(c), ok = vpnOk(c);
                Dbg.d("flow: VPN connected=" + up + " internet through it=" + ok);
                if (up) { sleepMs(ok ? 2000 : 500); break; }
                if (s.opt == 1) { stopHere(r, idx, "the VPN did not connect"); return false; }
                break;
            }
            case "vpn_off": {
                String uri = s.data;
                if (uri.isEmpty() && r.f != null) for (Flows.Step x : r.f.steps) if (x.type.equals("vpn_on") && !x.data.isEmpty()) { uri = x.data; break; }
                if (uri.isEmpty()) for (Flows.Flow o : new java.util.ArrayList<>(Flows.all)) {
                    for (Flows.Step x : o.steps) if (x.type.equals("vpn_on") && !x.data.isEmpty()) { uri = x.data; break; }
                    if (!uri.isEmpty()) break;
                }
                String pkg = pkgOf(uri);
                if (pkg.isEmpty()) { Dbg.d("flow: VPN off: no VPN app known (choose one in the VPN block)"); break; }
                Dbg.d("flow: VPN off " + pkg + " -> " + sh("am force-stop " + pkg));
                sleepMs(1500);
                break;
            }
            case "alarm": {
                Chain ch = r.ch;
                String names = ch != null && ch.failNames.length() > 0 ? ch.failNames.toString()
                        : r.bad.length() > 0 ? r.bad.toString() : "A message was not sent.";
                wake(c);
                Alarm.ring(c, "AB: message NOT sent", names, s.num);
                if (ch != null) ch.alarmed = true;
                break;
            }
            case "lock":
                sh("input keyevent 26");
                sleepMs(1000);
                break;
            case "stop": {
                String why = s.cond.equals("net_up") && s.not ? "no internet" : s.cond.equals("vpn_up") && s.not ? "no VPN"
                        : "stopped at block " + (idx + 1);
                stopHere(r, idx, why);
                return false;
            }
            default:
                break;
        }
        return !stop;
    }

    /** "Stop here": the rest of the work is skipped (what would have been sent is listed as not sent); clean-up / alarm blocks still run. */
    private static void stopHere(Run r, int idx, String why) {
        r.flowStop = true;
        r.stopAt = idx + 1;
        for (int k = idx + 1; k < r.f.steps.size(); k++) {
            Flows.Step ns = r.f.steps.get(k);
            if (!ns.type.equals("send")) continue;
            r.bad.append(r.bad.length() > 0 ? "\n" : "").append(Flows.target(r.f, ns).sname).append(" - ").append(why);
        }
        Dbg.d("flow: stop at block " + (idx + 1) + ": " + why);
    }

    /** Opens the app / shortcut of a block (Shizuku first, a plain start if Shizuku is not there). */
    private static void launch(Context c, Flows.Step s) {
        if (Sh.granted() || Sh.waitReady(5000)) {
            String q = s.data.replace("'", "'\\''");
            Dbg.d("flow: open " + s.label + " -> " + Sh.run("am start --user 0 '" + q + "'"));
        } else {
            try {
                Intent si = Intent.parseUri(s.data, Intent.URI_INTENT_SCHEME);
                si.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(si);
            } catch (Throwable ex) { Dbg.d("flow: open failed " + ex); }
        }
    }

    /** Package of the app inside a saved intent link ("" if none / not a plain package name). */
    private static String pkgOf(String uri) {
        if (uri == null || uri.isEmpty()) return "";
        try {
            Intent i = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME);
            ComponentName cn = i.getComponent();
            String p = cn != null ? cn.getPackageName() : i.getPackage();
            return p != null && p.matches("[A-Za-z0-9_.]+") ? p : "";
        } catch (Throwable e) { return ""; }
    }

    /** One try of one send: open AB, open the session, type, press send. Returns "sent" or "FAILED: why". */
    private static String sendOnce(Context c, Run r, final Flows.Flow tg, boolean more) {
        if (!ensureUi(c)) {
            return "FAILED: " + (Sh.granted() ? "could not open AB"
                    : Sh.running() ? "Shizuku is running but AB is not allowed - open Automations and tap the Shizuku line to allow AB"
                    : "Shizuku is not running - start Shizuku");
        }
        final MainActivity a = MainActivity.inst;
        if (a == null) return "FAILED: AB is not open";
        final CountDownLatch l = new CountDownLatch(1);
        final String[] out = { "FAILED: no answer" };
        final boolean keepFront = r.wasFg || more, man = r.manual;
        a.runOnUiThread(() -> a.engSend(tg, keepFront, man, v -> { out[0] = v; l.countDown(); }));
        if (!await(l, 360)) { a.runOnUiThread(a::engAbort); out[0] = "FAILED: timed out"; }
        return out[0];
    }

    private static boolean await(CountDownLatch l, int sec) {
        try { return l.await(sec, TimeUnit.SECONDS); } catch (InterruptedException e) { return false; }
    }

    /** Bring AR to the front (over the lock screen) and wait until it is really visible. */
    private static boolean ensureUi(Context c) {
        if (MainActivity.inst != null && MainActivity.fg) return true;
        if (Sh.granted() || Sh.waitReady(5000)) {
            Dbg.d("flow: open AR " + Sh.run("am start -n a.b/a.b.MainActivity --ez eng true"));
        } else {
            try {
                Intent i = new Intent(c, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                i.putExtra("eng", true);
                c.startActivity(i);
            } catch (Throwable e) { Dbg.d("flow: direct start failed " + e); }
        }
        long end = SystemClock.elapsedRealtime() + 25000;
        while (!stop && SystemClock.elapsedRealtime() < end) {
            if (MainActivity.inst != null && MainActivity.fg) { sleepMs(800); return true; }
            sleepMs(300);
        }
        return MainActivity.inst != null && MainActivity.fg;
    }
}
