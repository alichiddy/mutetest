package a.br;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executor;

/**
 * Domain-based Helper routing for A B tabs. WebView's proxy override is global to the
 * app process, so this class uses a conservative allow-list: only known Helper-tab
 * hosts use Helper. Unknown and conflicting hosts stay on A B's direct connection.
 * This is not true per-WebView isolation.
 */
final class VpnTabs {
    interface Source {
        Snapshot snapshot();
        void onHelperStatus(String status);
        void onHelperRouteReady();
    }

    static final class Snapshot {
        String currentId;
        boolean currentLocal;
        final Set<String> localIds = new HashSet<>();
        final Set<String> liveLocalIds = new HashSet<>();
    }

    private static final String HELPER_PACKAGE = "a.br.helper";
    private static final String HELPER_SERVICE = "a.br.helper.ProxyService";
    private static final int MSG_INFO = 1;
    private static final int MSG_INFO_REPLY = 2;
    private static final int HELPER_VERSION = 1;
    private static final String PREFS = "ab_vpn_hosts";
    private static final String KEY_HOSTS = "hosts";
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final Executor MAIN_EXECUTOR = command -> UI.post(command);
    private static final Map<String, LinkedHashSet<String>> HOSTS = new TreeMap<>();

    private static Context app;
    private static Source source;
    private static ServiceConnection connection;
    private static Messenger helper;
    private static Messenger replies;
    private static int helperPort;
    private static int helperVpn = -1;
    private static boolean asking;
    private static long lastHelperAskAt;
    private static int bindGeneration;
    private static boolean applied;
    private static boolean proxyPending;
    private static long proxyGeneration;
    private static String pendingSignature = "";
    private static String appliedSignature = "";
    private static long helperServed;
    private static int helperActive;
    private static String helperError = "";
    private static String helperHosts = "[]";
    private static String lastStatus = "";
    private static VpnHostPolicy.Plan lastPlan =
        new VpnHostPolicy.Plan(VpnHostPolicy.NONE, new ArrayList<>(), new HashSet<>());
    private static ConnectivityManager.NetworkCallback networkCallback;

    private VpnTabs() {}

    static void init(Context context, Source owner) {
        app = context.getApplicationContext();
        source = owner;
        loadHosts();
        watchNetwork();
        sync();
    }

    static void release(Source owner) {
        if (source != owner) return;
        source = null;
        UI.removeCallbacks(syncTask);
        clearProxy();
        releaseHelper();
        if (networkCallback != null && app != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            } catch (Throwable ignored) { }
            networkCallback = null;
        }
    }

    static boolean isRoutingActive() { return applied && helperPort > 0 && helperVpn == 1; }
    static boolean isVpnActive() { return helperPort > 0 && helperVpn == 1; }
    static boolean isHostRouted(String rawHost) {
        String host = VpnHostPolicy.normalize(rawHost);
        if (host.isEmpty() || lastPlan == null || !isRoutingActive()) return false;
        for (String rule : lastPlan.rules) {
            if (rule.startsWith("*.")) {
                String suffix = rule.substring(1);
                if (host.endsWith(suffix) && host.length() > suffix.length()) return true;
            } else if (host.equals(rule)) return true;
        }
        return false;
    }

    static String diagnosticSummary() {
        StringBuilder out = new StringBuilder();
        out.append("Helper proxy: ").append(applied ? "applied" : (proxyPending ? "pending" : "not applied"))
            .append("; Helper tunnel: ").append(helperVpn == 1 ? "detected" : "not detected")
            .append("; SOCKS port: ").append(helperPort)
            .append("; proxied connections: ").append(helperServed)
            .append("; active connections: ").append(helperActive);
        if (helperError != null && !helperError.isEmpty()) out.append("; last SOCKS error: ").append(helperError);
        out.append("\nHelper proxied destinations (host=connections): ").append(helperHosts);
        if (lastPlan != null) {
            out.append("\nHelper host rules: ").append(lastPlan.rules);
            if (!lastPlan.conflicts.isEmpty()) out.append("\nShared/default-route hosts: ").append(lastPlan.conflicts);
        }
        return out.toString();
    }

    static boolean helperInstalled(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getPackageManager().getPackageInfo(HELPER_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0));
            } else {
                context.getPackageManager().getPackageInfo(HELPER_PACKAGE, 0);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void learn(String tabId, String rawHost) {
        if (tabId == null || tabId.isEmpty()) return;
        String host = VpnHostPolicy.normalize(rawHost);
        if (host.isEmpty()) return;
        synchronized (HOSTS) {
            LinkedHashSet<String> set = HOSTS.computeIfAbsent(tabId, k -> new LinkedHashSet<>());
            if (set.contains(host) || set.size() >= 200) return;
            set.add(host);
            saveHostsLocked();
        }
        UI.removeCallbacks(syncTask);
        UI.postDelayed(syncTask, 350);
    }

    static void forget(String tabId) {
        synchronized (HOSTS) {
            HOSTS.remove(tabId);
            saveHostsLocked();
        }
        sync();
    }

    static boolean hasConflict(String tabId, Snapshot snapshot) {
        if (tabId == null || snapshot == null) return false;
        Set<String> directHosts = new HashSet<>();
        synchronized (HOSTS) {
            for (Map.Entry<String, LinkedHashSet<String>> e : HOSTS.entrySet()) {
                if (!snapshot.localIds.contains(e.getKey())) directHosts.addAll(e.getValue());
            }
            Set<String> mine = HOSTS.get(tabId);
            if (mine != null) {
                for (String host : mine) {
                    for (String p : directHosts) {
                        if (p.startsWith("*.")) {
                            String suffix = p.substring(1);
                            if (host.endsWith(suffix) && host.length() > suffix.length()) return true;
                        } else if (host.equals(p)) return true;
                    }
                }
            }
        }
        return false;
    }

    static void sync() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            UI.post(VpnTabs::sync);
            return;
        }
        if (app == null || source == null) return;
        Snapshot snapshot;
        try { snapshot = source.snapshot(); }
        catch (Throwable e) { setStatus("Helper routing: could not read tab state."); clearProxy(); return; }
        if (snapshot == null || snapshot.localIds.isEmpty()) {
            setStatus("Helper routing is off. All tabs use the default network route.");
            releaseHelper();
            clearProxy();
            return;
        }
        if (vpnActive()) {
            setStatus("A B Browser is still inside your network app's tunnel. Exclude A B Browser (a.br) and keep A B Helper (a.br.helper) included. Helper routing is not active yet.");
            releaseHelper();
            clearProxy();
            UI.removeCallbacks(syncTask);
            UI.postDelayed(syncTask,16000L);
            return;
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE_REVERSE_BYPASS)) {
            setStatus("This Android System WebView does not support safe Helper routing. Traffic remains on the default network route.");
            clearProxy();
            return;
        }

        Map<String, Set<String>> hostCopy = new HashMap<>();
        synchronized (HOSTS) {
            for (Map.Entry<String, LinkedHashSet<String>> e : HOSTS.entrySet()) {
                hostCopy.put(e.getKey(), new HashSet<>(e.getValue()));
            }
        }
        lastPlan = VpnHostPolicy.build(snapshot.currentId, snapshot.currentLocal,
            snapshot.localIds, snapshot.liveLocalIds, hostCopy);

        if (!lastPlan.needsProxy()) {
            setStatus(lastPlan.conflicts.isEmpty()
                ? "No known Helper-only domains yet. Unknown domains stay on the default network route."
                : "All known Helper domains are also used by regular tabs. They remain on the default route.");
            clearProxy();
            return;
        }
        if (!helperInstalled(app)) {
            setStatus("A B Helper is not installed. Helper routing is unavailable; traffic stays on the default route.");
            clearProxy();
            return;
        }
        if (helperPort > 0 && helperVpn == 1) {
            if (!asking && SystemClock.elapsedRealtime() - lastHelperAskAt > 30000L) askHelper();
            applyPlan(lastPlan);
            return;
        }
        ensureHelper();
    }

    private static final Runnable syncTask = VpnTabs::sync;

    private static void watchNetwork() {
        if (networkCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) { UI.post(VpnTabs::sync); }
                @Override public void onLost(Network network) { UI.post(VpnTabs::sync); }
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    UI.post(VpnTabs::sync);
                }
            };
            if (Build.VERSION.SDK_INT >= 24) cm.registerDefaultNetworkCallback(networkCallback);
            else cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), networkCallback);
        } catch (Throwable ignored) { networkCallback = null; }
    }

    private static boolean vpnActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignored) { return false; }
    }

    private static void ensureHelper() {
        if (connection != null) {
            if (helper != null && !asking) askHelper();
            else setStatus("Starting A B Helper. Helper routing stays off until its tunnel connection is verified.");
            return;
        }
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (connection != this) return;
                bindGeneration++;
                helper = new Messenger(binder);
                askHelper();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                if (connection == this) helperFailed("A B Helper disconnected. Traffic has returned to the default network route.");
            }
            @Override public void onBindingDied(ComponentName name) {
                if (connection == this) helperFailed("A B Helper stopped. Traffic has returned to the default network route.");
            }
            @Override public void onNullBinding(ComponentName name) {
                if (connection == this) helperFailed("A B Helper refused the connection. Traffic remains on the default network route.");
            }
        };
        try {
            boolean ok = app.bindService(new android.content.Intent().setComponent(
                new ComponentName(HELPER_PACKAGE, HELPER_SERVICE)), connection, Context.BIND_AUTO_CREATE);
            if (!ok) helperFailed("Could not start A B Helper. Traffic remains on the default network route.");
            else {
                final int generation = ++bindGeneration;
                setStatus("Connecting to A B Helper…");
                UI.postDelayed(() -> {
                    if (connection != null && helper == null && generation == bindGeneration)
                        helperFailed("A B Helper did not start. Open the Helper app once; traffic remains on the default network route.");
                }, 10000L);
            }
        } catch (Throwable e) {
            helperFailed("Could not connect to A B Helper. Traffic remains on the default network route.");
        }
    }

    private static void askHelper() {
        if (helper == null || asking) return;
        long now = SystemClock.elapsedRealtime();
        if (lastHelperAskAt != 0 && now - lastHelperAskAt < 15000L) {
            UI.removeCallbacks(syncTask);
            UI.postDelayed(syncTask,16000L-(now-lastHelperAskAt));
            return;
        }
        lastHelperAskAt = now;
        asking = true;
        if (replies == null) {
            replies = new Messenger(new Handler(Looper.getMainLooper(), msg -> {
                if (msg.what != MSG_INFO_REPLY) return false;
                asking = false;
                helperPort = msg.arg1;
                helperVpn = msg.arg2;
                android.os.Bundle b = msg.getData();
                int version = b == null ? 0 : b.getInt("ver", 0);
                helperServed = b == null ? 0 : b.getLong("served", 0);
                helperActive = b == null ? 0 : b.getInt("active", 0);
                helperError = b == null ? "" : b.getString("err", "");
                helperHosts = b == null ? "[]" : b.getString("hosts", "[]");
                if (helperPort <= 0 || version != HELPER_VERSION) {
                    helperFailed("A B Helper did not start correctly. Traffic remains on the default network route.");
                } else if (helperVpn != 1) {
                    helperPort = 0;
                    clearProxy();
                    setStatus("A B Helper is not inside your network app's tunnel. Keep A B Helper (a.br.helper) included, and set A B Browser (a.br) to bypass that tunnel. Helper routing is not active yet.");
                    UI.removeCallbacks(syncTask);
                    UI.postDelayed(syncTask,16000L);
                } else {
                    sync();
                }
                return true;
            }));
        }
        try {
            Message m = Message.obtain(null, MSG_INFO);
            m.replyTo = replies;
            helper.send(m);
            UI.postDelayed(() -> {
                if (asking) {
                    asking = false;
                    helperFailed("A B Helper did not answer. Traffic remains on the default network route.");
                }
            }, 10000);
        } catch (RemoteException e) {
            asking = false;
            helperFailed("Could not talk to A B Helper. Traffic remains on the default network route.");
        }
    }

    private static void applyPlan(VpnHostPolicy.Plan plan) {
        if (helperPort <= 0 || helperVpn != 1 || plan == null || !plan.needsProxy()) {
            clearProxy();
            return;
        }
        StringBuilder signature = new StringBuilder().append(helperPort);
        for (String host : plan.rules) signature.append('|').append(host);
        String sig = signature.toString();
        if (applied && sig.equals(appliedSignature)) {
            setStatus(statusFor(plan));
            return;
        }
        if (proxyPending && sig.equals(pendingSignature)) return;
        final long generation = ++proxyGeneration;
        proxyPending = true;
        pendingSignature = sig;
        try {
            ProxyConfig.Builder builder = new ProxyConfig.Builder();
            builder.addProxyRule("socks5://127.0.0.1:" + helperPort);
            for (String rule : plan.rules) builder.addBypassRule(rule);
            // Reverse bypass means ONLY the known Helper host allow-list uses A B Helper.
            builder.setReverseBypassEnabled(true);
            ProxyController.getInstance().setProxyOverride(builder.build(), MAIN_EXECUTOR, () -> {
                if (generation != proxyGeneration) return;
                proxyPending = false;
                pendingSignature = "";
                applied = true;
                appliedSignature = sig;
                setStatus(statusFor(plan));
                Source owner = source;
                if (owner != null) {
                    try { owner.onHelperRouteReady(); } catch (Throwable ignored) { }
                }
            });
            UI.postDelayed(() -> {
                if (generation == proxyGeneration && proxyPending) {
                    clearProxy();
                    setStatus("WebView did not confirm the Helper connection. Traffic remains on the default network route.");
                }
            }, 8000L);
        } catch (Throwable e) {
            proxyPending = false;
            pendingSignature = "";
            clearProxy();
            setStatus("WebView rejected the Helper connection. Traffic remains on the default network route.");
        }
    }

    private static String statusFor(VpnHostPolicy.Plan plan) {
        if (!plan.conflicts.isEmpty()) {
            return "Helper routing active for known unique domains. " + plan.conflicts.size() +
                " shared/default-route domain(s) stay direct.";
        }
        return "Best-effort Helper routing active for known domains. This is not strict per-tab isolation; unknown domains use A B's direct connection until learned.";
    }

    private static void clearProxy() {
        final boolean hadOverride = applied || proxyPending;
        if (!hadOverride) return;
        final long generation = ++proxyGeneration;
        proxyPending = false;
        pendingSignature = "";
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                final boolean[] confirmed = {false};
                ProxyController.getInstance().clearProxyOverride(MAIN_EXECUTOR, () -> {
                    if (generation != proxyGeneration) return;
                    confirmed[0] = true;
                    applied = false;
                    appliedSignature = "";
                });
                UI.postDelayed(() -> {
                    if (generation == proxyGeneration && hadOverride && !confirmed[0]) {
                        proxyGeneration++;
                        applied = false;
                        appliedSignature = "";
                        stopHelperNow();
                        setStatus("WebView did not confirm Helper shutdown. The Helper was stopped; reload the page before using the default route again.");
                    }
                }, 5000L);
            } else {
                applied = false;
                appliedSignature = "";
                stopHelperNow();
            }
        } catch (Throwable ignored) {
            applied = false;
            appliedSignature = "";
            stopHelperNow();
        }
    }

    private static void stopHelperNow() {
        releaseHelper();
        if (app != null) {
            try {
                app.stopService(new android.content.Intent().setComponent(
                    new ComponentName(HELPER_PACKAGE, HELPER_SERVICE)));
            } catch (Throwable ignored) { }
        }
    }

    private static void helperFailed(String message) {
        helperPort = 0;
        helperVpn = -1;
        asking = false;
        clearProxy();
        releaseHelper();
        setStatus(message);
    }

    private static void releaseHelper() {
        ServiceConnection c = connection;
        connection = null;
        helper = null;
        helperPort = 0;
        helperVpn = -1;
        asking = false;
        lastHelperAskAt = 0;
        if (c != null && app != null) {
            try { app.unbindService(c); } catch (Throwable ignored) { }
        }
    }

    private static void setStatus(String status) {
        if (status == null || status.equals(lastStatus)) return;
        lastStatus = status;
        Source s = source;
        if (s != null) {
            try { s.onHelperStatus(status); } catch (Throwable ignored) { }
        }
    }

    static String exportHosts() {
        synchronized (HOSTS) {
            try {
                org.json.JSONObject root = new org.json.JSONObject();
                for (Map.Entry<String, LinkedHashSet<String>> e : HOSTS.entrySet()) {
                    org.json.JSONArray values = new org.json.JSONArray();
                    for (String host : e.getValue()) values.put(host);
                    root.put(e.getKey(), values);
                }
                return root.toString();
            } catch (Throwable ignored) { return "{}"; }
        }
    }

    static void importHosts(String raw) {
        synchronized (HOSTS) {
            HOSTS.clear();
            try {
                org.json.JSONObject root = new org.json.JSONObject(raw == null ? "{}" : raw);
                java.util.Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    org.json.JSONArray array = root.optJSONArray(id);
                    if (array == null) continue;
                    LinkedHashSet<String> values = new LinkedHashSet<>();
                    for (int i = 0; i < array.length() && values.size() < 200; i++) {
                        String host = VpnHostPolicy.normalize(array.optString(i));
                        if (!host.isEmpty()) values.add(host);
                    }
                    if (!values.isEmpty()) HOSTS.put(id, values);
                }
            } catch (Throwable ignored) { }
            saveHostsLocked();
        }
        sync();
    }

    private static void loadHosts() {
        synchronized (HOSTS) {
            HOSTS.clear();
            try {
                String raw = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HOSTS, "");
                if (raw == null || raw.isEmpty()) return;
                org.json.JSONObject root = new org.json.JSONObject(raw);
                java.util.Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    org.json.JSONArray array = root.optJSONArray(id);
                    if (array == null) continue;
                    LinkedHashSet<String> values = new LinkedHashSet<>();
                    for (int i=0;i<array.length() && values.size()<200;i++) {
                        String host = VpnHostPolicy.normalize(array.optString(i));
                        if (!host.isEmpty()) values.add(host);
                    }
                    if (!values.isEmpty()) HOSTS.put(id, values);
                }
            } catch (Throwable ignored) { }
        }
    }

    private static void saveHostsLocked() {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            for (Map.Entry<String, LinkedHashSet<String>> e : HOSTS.entrySet()) {
                org.json.JSONArray array = new org.json.JSONArray();
                for (String host : e.getValue()) array.put(host);
                root.put(e.getKey(), array);
            }
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_HOSTS, root.toString()).apply();
        } catch (Throwable ignored) { }
    }
}
