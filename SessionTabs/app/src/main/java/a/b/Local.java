package a.b;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.Executor;

/**
 * Local internet: a session marked "Local" goes out WITHOUT the VPN while the rest of AB stays on it.
 *
 * How: a second tiny app ("AB Local Helper", package a.b.helper) runs a small proxy. The VPN app is told to leave
 * the helper alone, so what goes through the helper uses the normal internet. AB points the WebView at that proxy.
 *
 * Android gives a WebView only ONE proxy setting for the whole app (not one per page), so AB decides site by site,
 * following the page that is on screen (the site lists are learned by {@link LocalHosts} while you browse):
 *  - nothing Local is open: no proxy at all (the helper is let go, it uses no memory);
 *  - the page on screen is Local: everything goes through the helper EXCEPT the sites that VPN sessions use;
 *  - the page on screen is a VPN one, a Local page waits in the background: ONLY the sites of that Local page go
 *    through the helper.
 * If the helper cannot be reached, the proxy is switched off (the page loads through the VPN) and a message says why.
 *
 * Everything here runs on the main thread, except {@link #learn} (any thread) and {@link #open} (background threads).
 */
final class Local {
    private Local() { }

    /** Raise together with versionCode in helper/build.gradle and VERSION in the helper's ProxyService whenever the helper changes. */
    static final int HELPER_VERSION = 1;
    static final String HELPER_PKG = "a.b.helper";
    private static final String HELPER_SVC = "a.b.helper.ProxyService";
    private static final int MSG_INFO = 1, MSG_INFO_REPLY = 2;
    private static final long WAIT_MS = 4000, IDLE_MS = 8000, SAVE_MS = 5000, GATE_MS = 6000;

    /** Whoever owns the pages (MainActivity) says what is on screen and what waits in the background. */
    interface Source { Want want(); }

    static final class Want {
        String curId;                                          // the session whose page is on screen (null: none)
        boolean curLocal;                                      // ... and it is a Local one
        final HashSet<String> allLocal = new HashSet<>();      // every session marked Local
        final HashSet<String> liveLocal = new HashSet<>();     // Local sessions that have a page loaded (on screen or waiting)
    }

    /** What the helper said (or why it could not be reached). */
    static final class Report {
        boolean installed;      // the helper app is on the phone
        boolean answered;       // it answered just now
        boolean abVpn;          // AB itself goes through a VPN
        int ver;                // helper version
        int helperVpn = -1;     // 1 = the helper goes through the VPN, 0 = it goes out directly, -1 = unknown
        int port;
        long served;
        int active;
        String err = "";
    }

    interface Done { void got(Report r); }

    private static final class Plan {
        int kind;                                              // 0 = no proxy, 1 = everything except the list, 2 = only the list
        ArrayList<String> rules = new ArrayList<>();
        String sig = "N";
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final Executor ON_UI = new Executor() {
        @Override public void execute(Runnable r) { UI.post(r); }
    };
    private static final LocalHosts HOSTS = new LocalHosts();

    private static volatile Context app;
    private static Source src;
    private static boolean loaded;
    private static boolean forceNone;

    // the connection to the helper
    private static ServiceConnection conn;                     // not null while bound (or binding)
    private static Messenger toHelper;
    private static Messenger replyTo;
    private static volatile int helperPort;                    // 0 = not known
    private static int helperVer, helperVpn = -1, helperActive;
    private static long helperServed;
    private static String problem = "";
    private static Done infoWaiter;
    private static boolean forceHelper;                        // Settings > Check: bind the helper even if no proxy is wanted
    private static boolean wantRound;                          // a helper answer should move the state machine on

    // the proxy setting the WebView has now ("N" = none)
    private static String applied = "N";

    // state machine
    private static boolean busy;
    private static int loops, stepId;
    private static final ArrayList<Runnable> waiters = new ArrayList<>();
    private static long lastToastAt;

    // ---------------------------------------------------------------- start / stop

    static void init(Context c, Source s) {
        app = c.getApplicationContext();
        src = s;
        forceNone = false;
        if (!loaded) {
            loaded = true;
            try {
                HOSTS.load(app.getSharedPreferences("local", Context.MODE_PRIVATE).getString("hosts", ""));
            } catch (Throwable ignored) { }
        }
    }

    /** The Activity goes away: stop proxying and let the helper go. Only the Activity that registered last may do this. */
    static void release(Source who) {
        if (src != who) return;
        saveNow();
        src = null;
        forceNone = true;
        cancelRelease();
        sync(new Runnable() {
            @Override public void run() { if (src == null) dropConn(); }
        });
    }

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(HELPER_PKG, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean installed() { return app != null && installed(app); }

    private static boolean proxyOk() {
        try { return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE); } catch (Throwable e) { return false; }
    }

    private static boolean reverseOk() {
        try { return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS); } catch (Throwable e) { return false; }
    }

    /** True when the proxy can serve a Local download or picture right now. */
    static boolean ready() { return helperPort > 0; }

    // ---------------------------------------------------------------- the sites each session uses

    /** Any thread. Notes that this session uses this site (cheap: nothing happens when it is already known). */
    static void learn(String sid, String host) {
        boolean added;
        try { added = HOSTS.add(sid, host); } catch (Throwable e) { return; }
        if (!added) return;
        UI.removeCallbacks(saveTask);
        UI.postDelayed(saveTask, SAVE_MS);
        UI.removeCallbacks(resyncTask);
        UI.postDelayed(resyncTask, 1500);                      // the lists changed: look again, once things have calmed down
    }

    static void forget(String sid) {
        HOSTS.forget(sid);
        UI.removeCallbacks(saveTask);
        UI.postDelayed(saveTask, SAVE_MS);
    }

    static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h;
        } catch (Throwable e) {
            return "";
        }
    }

    private static final Runnable saveTask = new Runnable() {
        @Override public void run() { saveNow(); }
    };

    private static final Runnable resyncTask = new Runnable() {
        @Override public void run() { if (src != null) sync(null); }
    };

    private static void saveNow() {
        try {
            Context c = app;
            if (c == null) return;
            c.getSharedPreferences("local", Context.MODE_PRIVATE).edit().putString("hosts", HOSTS.serialize()).apply();
        } catch (Throwable ignored) { }
    }

    // ---------------------------------------------------------------- state machine

    /**
     * Makes the WebView's proxy setting match what is on screen now, then runs {@code after} (also when that fails).
     * Cheap when nothing needs to change: {@code after} then runs at once.
     */
    static void sync(Runnable after) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            final Runnable a = after;
            UI.post(new Runnable() { @Override public void run() { sync(a); } });
            return;
        }
        if (after != null) waiters.add(after);
        if (busy) return;                                      // the round that is running picks up the newest wishes by itself
        busy = true;
        loops = 0;
        round();
    }

    /** Runs {@code load} once the proxy setting fits the page about to load (never later than a few seconds), once. */
    static void gate(final Runnable load) {
        final boolean[] done = {false};
        final Runnable once = new Runnable() {
            @Override public void run() {
                if (done[0]) return;
                done[0] = true;
                try { load.run(); } catch (Throwable e) { Dbg.d("local: load failed " + e); }
            }
        };
        if (src == null) { once.run(); return; }
        sync(once);
        if (!done[0]) UI.postDelayed(once, GATE_MS);           // never leave a page blank if the helper stalls
    }

    /** One step of the state machine; whatever goes wrong, the waiting callers are always released (never stuck). */
    private static void round() {
        try {
            round0();
        } catch (Throwable e) {
            failToNone("internal error: " + e);
        }
    }

    private static void round0() {
        if (++loops > 8) { Dbg.d("local: too many rounds, stopping"); finish(); return; }
        final Plan p;
        try {
            p = plan();
        } catch (Throwable e) {
            failToNone("plan failed: " + e);
            return;
        }
        if (p.kind == 0) {
            if (!applied.equals("N")) { clearOverride(); return; }          // asynchronous: calls round() again
            if (forceHelper && helperPort == 0) { ensureHelper(); return; }  // Settings > Check wants the helper up for a moment
            scheduleRelease();                                              // nothing to proxy: let the helper go after a while
            finish();
            return;
        }
        cancelRelease();
        if (helperPort == 0) { ensureHelper(); return; }                    // asynchronous: calls round() again
        String sig = p.sig + "|" + helperPort;
        if (sig.equals(applied)) { finish(); return; }
        setOverride(p, sig);                                                // asynchronous: calls round() again
    }

    private static void finish() {
        busy = false;
        ArrayList<Runnable> w = new ArrayList<>(waiters);
        waiters.clear();
        for (Runnable r : w) {
            try { r.run(); } catch (Throwable e) { Dbg.d("local: waiter failed " + e); }
        }
    }

    private static Plan plan() {
        Plan p = new Plan();
        Source s = src;
        if (forceNone || s == null) return p;
        Want w = s.want();
        if (w == null) return p;
        boolean a = w.curLocal && w.curId != null;
        boolean b = !a && !w.liveLocal.isEmpty();
        if (!a && !b) return p;
        if (!proxyOk()) {
            warn("this WebView cannot use a proxy. Update \"Android System WebView\".");
            return p;
        }
        if (a) {
            p.kind = 1;
            p.rules = HOSTS.bypassFor(w.allLocal, HOSTS.of(w.curId));
        } else if (reverseOk()) {
            ArrayList<String> l = HOSTS.proxiedFor(w.liveLocal, w.allLocal);
            if (!l.isEmpty()) { p.kind = 2; p.rules = l; }
        }
        if (p.kind != 0) {
            StringBuilder sb = new StringBuilder(p.kind == 1 ? "A" : "B");
            for (String r : p.rules) sb.append(',').append(r);
            p.sig = sb.toString();
        }
        return p;
    }

    private static void setOverride(final Plan p, final String sig) {
        final int id = ++stepId;
        try {
            ProxyConfig.Builder b = new ProxyConfig.Builder();
            b.addProxyRule("socks5://127.0.0.1:" + helperPort);
            for (String r : p.rules) b.addBypassRule(r);
            if (p.kind == 2) b.setReverseBypassEnabled(true);
            ProxyController.getInstance().setProxyOverride(b.build(), ON_UI, new Runnable() {
                @Override public void run() {
                    if (id != stepId) return;
                    applied = sig;
                    Dbg.d("local: proxy " + (p.kind == 1 ? "A (all but " : "B (only ") + p.rules.size() + " sites) port " + helperPort);
                    if (busy) round();
                }
            });
        } catch (Throwable e) {
            failToNone("the WebView refused the proxy setting: " + e.getMessage());
            return;
        }
        UI.postDelayed(new Runnable() {
            @Override public void run() {
                if (id == stepId && busy) failToNone("the WebView did not apply the proxy setting in time");
            }
        }, WAIT_MS);
    }

    private static void clearOverride() {
        final int id = ++stepId;
        final Runnable done = new Runnable() {
            @Override public void run() {
                if (id != stepId) return;
                applied = "N";
                Dbg.d("local: proxy off");
                if (busy) round();
            }
        };
        try {
            if (proxyOk()) ProxyController.getInstance().clearProxyOverride(ON_UI, done);
            else UI.post(done);
        } catch (Throwable e) {
            Dbg.d("local: clear failed " + e);
            UI.post(done);
        }
        UI.postDelayed(new Runnable() {
            @Override public void run() {
                if (id == stepId && busy) { Dbg.d("local: clearing took too long"); done.run(); }
            }
        }, WAIT_MS);
    }

    /** Something went wrong: go back to the normal route (the VPN), let the helper go, say why (not too often). */
    private static void failToNone(String why) {
        problem = why;
        Dbg.d("local: " + why);
        warn(why);
        stepId++;                                              // forget every pending timer
        wantRound = false;
        forceHelper = false;
        try {
            if (!applied.equals("N") && proxyOk()) {
                ProxyController.getInstance().clearProxyOverride(ON_UI, new Runnable() {
                    @Override public void run() { }
                });
            }
        } catch (Throwable ignored) { }
        applied = "N";
        dropConn();
        Done d = infoWaiter;
        infoWaiter = null;
        if (d != null) { try { d.got(report()); } catch (Throwable ignored) { } }
        finish();
    }

    private static void warn(String s) {
        long now = SystemClock.elapsedRealtime();
        final Context c = app;
        if (c == null || (lastToastAt != 0 && now - lastToastAt < 30000)) return;
        lastToastAt = now;
        final String m = "Local internet: " + s;
        UI.post(new Runnable() {
            @Override public void run() {
                try { Toast.makeText(c, m, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
            }
        });
    }

    // ---------------------------------------------------------------- the helper

    private static void ensureHelper() {
        if (!installed()) {
            failToNone("the AB Local Helper app is not installed (Settings > Local internet helper).");
            return;
        }
        final int id = ++stepId;
        wantRound = true;
        if (conn == null) {
            conn = new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName n, IBinder b) {
                    toHelper = new Messenger(b);
                    askInfo();
                }
                @Override public void onServiceDisconnected(ComponentName n) { helperGone("the helper stopped"); }
                @Override public void onBindingDied(ComponentName n) { helperGone("the helper stopped"); }
                @Override public void onNullBinding(ComponentName n) { helperGone("the helper refused the connection"); }
            };
            boolean ok = false;
            try {
                Intent i = new Intent().setComponent(new ComponentName(HELPER_PKG, HELPER_SVC));
                ok = app.bindService(i, conn, Context.BIND_AUTO_CREATE);
            } catch (Throwable e) {
                problem = String.valueOf(e);
            }
            if (!ok) {
                dropConn();
                failToNone("could not start the AB Local Helper" + (problem.isEmpty() ? "" : " (" + problem + ")"));
                return;
            }
        } else if (toHelper != null) {
            askInfo();
        }
        UI.postDelayed(new Runnable() {
            @Override public void run() {
                if (id == stepId && busy && helperPort == 0) failToNone("the AB Local Helper did not answer");
            }
        }, WAIT_MS);
    }

    private static Messenger replyMessenger() {
        if (replyTo == null) {
            replyTo = new Messenger(new Handler(Looper.getMainLooper(), new Handler.Callback() {
                @Override public boolean handleMessage(Message m) { return onReply(m); }
            }));
        }
        return replyTo;
    }

    private static void askInfo() {
        try {
            Message m = Message.obtain(null, MSG_INFO);
            m.replyTo = replyMessenger();
            toHelper.send(m);
        } catch (Throwable e) {
            helperGone("could not talk to the helper: " + e);
        }
    }

    private static boolean onReply(Message m) {
        if (m.what != MSG_INFO_REPLY) return false;
        if (conn == null) return true;                         // an answer that came after we let the helper go
        Bundle b = m.getData();
        helperPort = m.arg1;
        helperVpn = m.arg2;
        if (b != null) {
            helperVer = b.getInt("ver");
            helperServed = b.getLong("served");
            helperActive = b.getInt("active");
            String e = b.getString("err", "");
            if (helperPort <= 0) problem = e.isEmpty() ? "the helper could not open its port" : e;
        }
        boolean forward = wantRound;
        wantRound = false;
        forceHelper = false;
        if (helperPort <= 0) {
            failToNone("the helper could not open its port");
            return true;
        }
        Done d = infoWaiter;
        infoWaiter = null;
        if (d != null) { try { d.got(report()); } catch (Throwable ignored) { } }
        if (forward && busy) round();
        return true;
    }

    private static void helperGone(String why) {
        Dbg.d("local: " + why);
        problem = why;
        dropConn();                                            // the next round binds again, which starts the helper afresh
        if (!applied.equals("N") && !busy) sync(null);         // the proxy setting points to nothing now: look again
    }

    private static void dropConn() {
        ServiceConnection c = conn;
        conn = null;
        toHelper = null;
        helperPort = 0;
        if (c != null && app != null) {
            try { app.unbindService(c); } catch (Throwable ignored) { }
        }
    }

    private static final Runnable releaseTask = new Runnable() {
        @Override public void run() {
            if (busy || !applied.equals("N")) return;          // used again meanwhile
            if (conn != null) { Dbg.d("local: helper released (idle)"); dropConn(); }
        }
    };

    private static void scheduleRelease() {
        UI.removeCallbacks(releaseTask);
        if (conn != null) UI.postDelayed(releaseTask, IDLE_MS);
    }

    private static void cancelRelease() { UI.removeCallbacks(releaseTask); }

    // ---------------------------------------------------------------- Settings > Local internet helper

    /** Asks the helper how it is (starts it for a moment if needed). */
    static void check(final Done d) {
        if (app == null) return;
        if (!installed()) { d.got(report()); return; }
        infoWaiter = d;
        UI.postDelayed(new Runnable() {
            @Override public void run() {
                if (infoWaiter != d) return;
                infoWaiter = null;
                Report r = report();
                r.answered = false;
                if (r.err.isEmpty()) r.err = "no answer";
                d.got(r);
            }
        }, 5000);
        if (toHelper != null) { askInfo(); return; }           // already running: ask again for fresh numbers
        forceHelper = true;
        sync(null);
    }

    private static boolean abInVpn() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable e) {
            return false;
        }
    }

    private static Report report() {
        Report r = new Report();
        r.installed = installed();
        r.abVpn = abInVpn();
        r.answered = helperPort > 0;
        r.ver = helperVer;
        r.helperVpn = helperVpn;
        r.port = helperPort;
        r.served = helperServed;
        r.active = helperActive;
        r.err = problem;
        return r;
    }

    /** Plain words for the Settings window. */
    static String describe(Report r) {
        if (!r.installed) {
            return "The AB Local Helper app is NOT installed on this phone.\n\n"
                    + "Tap \"Save helper app\", then open the saved file (AB-Local-Helper.apk) in your Downloads to install it.";
        }
        if (!r.answered) {
            return "The helper is installed but did not answer" + (r.err.isEmpty() ? "." : ":\n" + r.err)
                    + "\n\nTry \"Check now\" again. If it keeps failing, open the app \"AB Local Helper\" once and check again.";
        }
        StringBuilder sb = new StringBuilder("The helper answered (version " + r.ver + ").\n\n");
        if (r.ver != HELPER_VERSION) sb.append("It is an old version. Tap \"Save helper app\" and install it again.\n\n");
        if (!r.abVpn) {
            sb.append("No VPN is running right now, so everything already goes out directly.");
        } else if (r.helperVpn == 0) {
            sb.append("READY: the helper is outside the VPN. Local sessions use your normal internet.");
        } else if (r.helperVpn == 1) {
            sb.append("NOT READY: the helper still goes through the VPN.\n\nOpen your VPN app, add \"AB Local Helper\" to the apps that skip the VPN, reconnect the VPN, then check again.");
        } else {
            sb.append("Could not tell whether the helper is inside the VPN.");
        }
        sb.append("\n\nConnections served so far: ").append(r.served);
        return sb.toString();
    }

    /** The helper app file that travels inside AB (so no download is needed). */
    static byte[] helperApk(Context c) throws IOException {
        try (InputStream in = c.getAssets().open("helper.apk")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    /** One line for the bug report. */
    static String statusShort(Context c) {
        String mode = applied.equals("N") ? "off" : applied.startsWith("A") ? "all but VPN sites" : "only Local sites";
        return "helper " + (installed(c) ? "installed" : "NOT installed") + ", proxy " + mode
                + (helperPort > 0 ? ", port " + helperPort : "") + (problem.isEmpty() ? "" : ", last problem: " + problem);
    }

    // ---------------------------------------------------------------- AB's own downloads for a Local session

    /** Background threads: a connection that goes through the helper when {@code local}. Names are still looked up by AB itself (through the VPN's DNS). */
    static HttpURLConnection open(URL u, boolean local) throws IOException {
        if (!local) return (HttpURLConnection) u.openConnection();
        int p = helperPort;
        if (p <= 0) throw new IOException("the Local helper is not running");
        return (HttpURLConnection) u.openConnection(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", p)));
    }
}
