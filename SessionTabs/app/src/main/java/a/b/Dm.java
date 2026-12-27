package a.b;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The download manager (IDM style): multi-part downloads (up to 32 connections), a window with the progress of every file,
 * open / share finished files in the same window, resume, and smart resume with a new link when the old one expired.
 * The engine is DmCore (pure Java). This class is the Android side: storage, notification, service, window.
 * Nothing runs while nothing downloads: the service stops, the window ticks only while it is open.
 */
final class Dm {
    private static Dm inst;
    static volatile String lastNav = "";
    static volatile long lastNavAt;

    static synchronized Dm get(Context c) {
        if (inst == null) inst = new Dm(c.getApplicationContext());
        return inst;
    }

    /** The main page tells the manager the address the user last tapped (before redirects): used to ask for a fresh link later. */
    static void noteNav(String url) {
        lastNav = url == null ? "" : url;
        lastNavAt = SystemClock.elapsedRealtime();
    }

    /** Number of downloads running now, without creating the manager. */
    static int activeNow() {
        Dm d = inst;
        return d == null ? 0 : d.core.activeCount();
    }

    /** Closes the window and forgets the main screen (the Activity is going away). */
    static void detach() {
        Dm d = inst;
        if (d != null) {
            d.closeWindow();
            d.host = null;
        }
    }

    /** What the manager needs from the main screen. */
    interface Host {
        /** Opens the session on that page (empty page = just the session). */
        void openPage(String sessionId, String pageUrl);

        String currentSession();

        /** Asks the open page of [sessionId] to fetch [url] and push the answer into [sink]; false = no page can. Called on the UI thread. */
        boolean pageFetch(String sessionId, String pageUrl, String url, DmCore.PageSink sink);
    }

    private static final int[] CONN_VALUES = {1, 2, 4, 8, 16, 24, 32};
    private static final int C_BLUE = 0xFF1565C0, C_GREEN = 0xFF43A047, C_GRAY = 0xFFE0E0E0;

    private final Context app;
    final DmCore core;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SharedPreferences pf;
    private final HashMap<String, Integer> seen = new HashMap<>();
    private final HashSet<String> noted = new HashSet<>();
    private Host host;
    private String awaitId;
    private long awaitAt;
    private boolean svcOn, stopPending;
    private long lastNote;
    private Win win;

    private Dm(Context c) {
        app = c;
        pf = c.getSharedPreferences("dm", Context.MODE_PRIVATE);
        File dir = null;
        try { dir = c.getExternalFilesDir("dm"); } catch (Throwable ignored) { }
        if (dir == null) dir = new File(c.getFilesDir(), "dm");
        core = new DmCore(dir, new DmCore.Env() {
            @Override public String cookie(DmCore.Item it, String url) { return cookieFor(it.sessionId, url); }
            @Override public void changed(DmCore.Item it, boolean structural) { onChanged(it, structural); }
            @Override public String publish(DmCore.Item it, File file) throws IOException { return Dm.this.publish(it, file); }
            @Override public void deleteSaved(DmCore.Item it) { Dm.this.deleteSaved(it); }
            @Override public void log(String s) { Dbg.d(s); }
            @Override public boolean pageFetch(DmCore.Item it, String url, DmCore.PageSink sink) { return Dm.this.pageFetch(it, url, sink); }
        });
        core.defConn = pf.getInt("conn", 8);
        core.maxActive = pf.getInt("max", 3);
        core.load();
        for (DmCore.Item it : core.snapshot()) seen.put(it.id, it.status);
    }

    void setHost(Host h) { host = h; }

    boolean enabled() { return pf.getBoolean("on", true); }

    /** True once (the first time): the caller asks for the notification permission then. */
    boolean firstTime() {
        if (pf.getBoolean("asked", false)) return false;
        pf.edit().putBoolean("asked", true).apply();
        return true;
    }

    String summary() {
        int n = core.unfinishedCount();
        return (enabled() ? "ON" : "OFF (Android's own)") + ", " + core.defConn + " connections"
                + (n > 0 ? ", " + n + " running" : "");
    }

    // =====================================================================
    // cookies, saving, service, notifications
    // =====================================================================

    private String cookieNow(String sessionId, String url) {
        try {
            if (sessionId != null && !sessionId.isEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                Profile p = ProfileStore.getInstance().getProfile(sessionId);
                if (p != null) return p.getCookieManager().getCookie(url);
            }
        } catch (Throwable ignored) { }
        try { return CookieManager.getInstance().getCookie(url); } catch (Throwable e) { return null; }
    }

    /** The browser's cookie jar wants the main thread: the engine thread waits for it (at most 3 s). */
    private String cookieFor(final String sessionId, final String url) {
        if (Looper.myLooper() == Looper.getMainLooper()) return cookieNow(sessionId, url);
        final String[] out = new String[1];
        final CountDownLatch l = new CountDownLatch(1);
        ui.post(() -> {
            try { out[0] = cookieNow(sessionId, url); } catch (Throwable ignored) { }
            l.countDown();
        });
        try { l.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return out[0];
    }

    /** The engine asks the page of the item's session to fetch a link (the site refused the manager's own connection). Waits at most 5 s for the answer "asked". */
    private boolean pageFetch(final DmCore.Item it, final String url, final DmCore.PageSink sink) {
        final Host h = host;
        if (h == null) return false;
        final boolean[] ok = new boolean[1];
        final CountDownLatch l = new CountDownLatch(1);
        ui.post(() -> {
            try { ok[0] = h.pageFetch(it.sessionId, it.referer, url, sink); } catch (Throwable e) { Dbg.d("dm: page fetch failed " + e); }
            l.countDown();
        });
        try { l.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return ok[0];
    }

    private static String mimeFromName(String name) {
        int d = name == null ? -1 : name.lastIndexOf('.');
        if (d > 0) {
            String g = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(d + 1).toLowerCase(Locale.ROOT));
            if (g != null) return g;
        }
        return "application/octet-stream";
    }

    /**
     * The MIME type to hand to MediaStore for a file called [name]. When the MIME type does not match the extension,
     * Android treats the whole name as the base name, so a second "Name.zip" becomes "Name.zip (1)". When it matches,
     * Android puts the number before the extension: "Name (1).zip". A known extension gets its own MIME type,
     * an unknown one gets application/octet-stream (Android then keeps the name as it is).
     */
    static String storeMime(String name, String mime) {
        int d = name == null ? -1 : name.lastIndexOf('.');
        if (d > 0 && d < name.length() - 1) {
            String g = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(d + 1).toLowerCase(Locale.ROOT));
            return g != null ? g : "application/octet-stream";
        }
        return mime;
    }

    private String mimeOf(DmCore.Item it) {
        String m = it.mime == null ? "" : it.mime.split(";")[0].trim();
        if (m.isEmpty() || m.toLowerCase(Locale.ROOT).startsWith("application/octet-stream")) return mimeFromName(it.name);
        return m;
    }

    /** The finished file is copied from the manager's folder into Downloads. */
    private String publish(DmCore.Item it, File src) throws IOException {
        String name = it.name;
        String mime = mimeOf(it);
        if (it.saveMode == 1) deleteExisting(name);   // "replace same name"
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = app.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, storeMime(name, mime));   // matches the extension, so a copy is "Name (1).zip"
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new IOException("Android refused to create the file");
            try (InputStream in = new FileInputStream(src); OutputStream o = cr.openOutputStream(u)) {
                if (o == null) throw new IOException("cannot open the new file");
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            } catch (IOException e) {
                try { cr.delete(u, null, null); } catch (Throwable ignored) { }
                throw e;
            }
            try {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(u, done, null, null);
            } catch (Throwable e) { Dbg.d("dm: pending flag failed " + e); }
            try (Cursor c = cr.query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String real = c.getString(0);
                    if (real != null && !real.isEmpty()) it.name = real;   // Android adds " (1)" when the name exists
                }
            } catch (Throwable ignored) { }
            return u.toString();
        }
        File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        boolean can = app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        if (!can || (!dir.exists() && !dir.mkdirs())) dir = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) throw new IOException("no folder to save in");
        File f = new File(dir, name);
        if (it.saveMode != 1) {
            int dot = name.lastIndexOf('.');
            String b0 = dot > 0 ? name.substring(0, dot) : name, e0 = dot > 0 ? name.substring(dot) : "";
            for (int k = 1; f.exists() && k < 1000; k++) f = new File(dir, b0 + " (" + k + ")" + e0);
        }
        try (InputStream in = new FileInputStream(src); OutputStream o = new java.io.FileOutputStream(f)) {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        it.name = f.getName();
        return f.getAbsolutePath();
    }

    /** Deletes a file of this name in Downloads (only files this app saved are visible to it). */
    private void deleteExisting(String name) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                ContentResolver cr = app.getContentResolver();
                try (Cursor c = cr.query(base, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                        new String[]{name, "Download%"}, null)) {
                    while (c != null && c.moveToNext()) {
                        try { cr.delete(android.content.ContentUris.withAppendedId(base, c.getLong(0)), null, null); } catch (Exception ignored) { }
                    }
                }
            } else {
                new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name).delete();
            }
        } catch (Throwable e) { Dbg.d("dm: replace delete failed " + e); }
    }

    private void deleteSaved(DmCore.Item it) {
        try {
            if (it.saved.startsWith("content:")) app.getContentResolver().delete(Uri.parse(it.saved), null, null);
            else if (!it.saved.isEmpty()) new File(it.saved).delete();
        } catch (Throwable e) { Dbg.d("dm: delete file failed " + e); }
    }

    private Uri savedUri(DmCore.Item it) {
        try {
            if (it.saved.startsWith("content:")) {
                Uri u = Uri.parse(it.saved);
                try (Cursor c = app.getContentResolver().query(u, new String[]{MediaStore.MediaColumns._ID}, null, null, null)) {
                    if (c == null || !c.moveToFirst()) return null;
                }
                return u;
            }
            File f = new File(it.saved);
            if (!f.exists()) return null;
            return FileProvider.getUriForFile(app, "a.b.files", f);
        } catch (Throwable e) { return null; }
    }

    private PendingIntent openIntent() {
        Intent i = new Intent(app, MainActivity.class);
        i.putExtra("dm", true);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(app, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void ensureChannels() {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel("dm") == null) {
            NotificationChannel c = new NotificationChannel("dm", "Downloads", NotificationManager.IMPORTANCE_LOW);
            c.setShowBadge(false);
            nm.createNotificationChannel(c);
        }
        if (nm.getNotificationChannel("dm_done") == null) {
            NotificationChannel c = new NotificationChannel("dm_done", "Download finished", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(c);
        }
    }

    /** The notification of the service: files running, percent, speed. Never throws. */
    Notification buildProgress() {
        int act = 0, pct = 0;
        boolean known = false;
        long done = 0, total = 0, speed = 0;
        String first = "";
        try {
            ensureChannels();
            for (DmCore.Item x : core.snapshot()) {
                if (x.status != DmCore.RUN && x.status != DmCore.SAVING) continue;
                act++;
                speed += x.speed;
                if (x.size > 0) { done += x.done(); total += x.size; }
                if (first.isEmpty()) first = x.name;
            }
            if (total > 0) { known = true; pct = (int) Math.min(100, done * 100 / total); }
        } catch (Throwable e) { Dbg.d("dm: notification data failed " + e); }
        Notification.Builder b = new Notification.Builder(app, "dm");
        b.setSmallIcon(android.R.drawable.stat_sys_download);
        b.setContentTitle(act <= 1 ? (first.isEmpty() ? "Downloading" : first) : act + " downloads");
        b.setContentText(known ? pct + "%   " + DmCore.fmtSpeed(speed) : (speed > 0 ? DmCore.fmtSpeed(speed) : "Starting..."));
        b.setOngoing(true);
        b.setOnlyAlertOnce(true);
        b.setProgress(100, pct, !known);
        try { b.setContentIntent(openIntent()); } catch (Throwable ignored) { }
        return b.build();
    }

    private void notifyEnd(DmCore.Item it, String title) {
        if (win != null) return;
        try {
            ensureChannels();
            Notification.Builder b = new Notification.Builder(app, "dm_done");
            b.setSmallIcon(it.status == DmCore.DONE ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_notify_error);
            b.setContentTitle(title);
            b.setContentText(it.name);
            b.setAutoCancel(true);
            b.setContentIntent(openIntent());
            ((NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE)).notify(1000 + (it.id.hashCode() & 0xFFFF), b.build());
        } catch (Throwable e) { Dbg.d("dm: end notification failed " + e); }
    }

    /** The engine says something changed (any thread). */
    private void onChanged(final DmCore.Item it, final boolean structural) {
        ui.post(() -> {
            try {
                if (structural) {
                    Integer prev = seen.put(it.id, it.status);
                    if (prev != null && prev != it.status) {
                        if (it.status == DmCore.DONE && noted.add(it.id)) notifyEnd(it, "Download complete");
                        else if ((it.status == DmCore.FAILED || it.status == DmCore.LINK)
                                && (prev == DmCore.RUN || prev == DmCore.SAVING)) notifyEnd(it, it.status == DmCore.LINK ? "Needs a new link" : "Download stopped");
                    }
                    syncService();
                    if (win != null) win.update();
                } else {
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastNote >= 1000 && svcOn && DmService.up) {
                        lastNote = now;
                        ((NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE)).notify(DmService.ID, buildProgress());
                    }
                }
            } catch (Throwable e) { Dbg.d("dm: changed failed " + e); }
        });
    }

    /** The foreground service lives only while something downloads. */
    private void syncService() {
        boolean need = core.unfinishedCount() > 0;
        if (need && !svcOn) {
            try {
                Intent i = new Intent(app, DmService.class);
                app.startForegroundService(i);
                svcOn = true;
            } catch (Throwable e) { Dbg.d("dm: service start failed " + e); }
        } else if (!need && svcOn && !stopPending) {
            stopPending = true;
            stopSoon(0);
        }
    }

    private void stopSoon(final int tries) {
        ui.postDelayed(() -> {
            if (core.unfinishedCount() > 0 || !svcOn) { stopPending = false; return; }
            if (!DmService.up && tries < 8) { stopSoon(tries + 1); return; }   // never stop a service that has not started yet
            try { app.stopService(new Intent(app, DmService.class)); } catch (Throwable ignored) { }
            svcOn = false;
            stopPending = false;
        }, 1500);
    }

    // =====================================================================
    // adding downloads, smart resume
    // =====================================================================

    /** A download handed over by a page. */
    void addFromPage(Activity a, String url, String agent, String mime, String name, int mode, String pageUrl, String sessionId) {
        String orig = url;
        long age = SystemClock.elapsedRealtime() - lastNavAt;
        String ln = lastNav;
        if (!ln.isEmpty() && age < 12000 && !ln.equals(url) && (ln.startsWith("http://") || ln.startsWith("https://"))) orig = ln;
        core.add(url, orig, agent, pageUrl, sessionId, name, mime, mode);
        try {
            Toast.makeText(a, "Downloading " + name, Toast.LENGTH_SHORT).show();
            if (pf.getBoolean("open", true)) show(a);
        } catch (Throwable e) { Dbg.d("dm: window failed " + e); }   // the download is already running: never fall back to Android's (it would download twice)
    }

    /** A file the page made itself (blob / data): the app has already saved it, so it is only listed here, as finished. */
    void addSaved(final Activity a, String name, String mime, long size, String saved, String sessionId, String pageUrl) {
        if (!pf.getBoolean("blobs", true) || saved == null || saved.isEmpty()) return;
        String real = name;
        try {
            if (saved.startsWith("content:")) {
                try (Cursor c = app.getContentResolver().query(Uri.parse(saved), new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        String r = c.getString(0);
                        if (r != null && !r.isEmpty()) real = r;   // the name Android really gave (it adds " (1)" when the name exists)
                    }
                }
            } else {
                real = new File(saved).getName();
            }
        } catch (Throwable ignored) { }
        core.addSaved(real, mime, size, saved, pageUrl, sessionId);
        ui.post(() -> {
            try { if (pf.getBoolean("open", true)) show(a); } catch (Throwable e) { Dbg.d("dm: window failed " + e); }
        });
    }

    /**
     * Smart resume. Returns true when the manager takes over (a link the user brought for an unfinished file, or a file with the
     * same name as an unfinished one); [asNew] then runs only if the user says "download as new".
     */
    boolean offerRefresh(final Activity a, final String url, final String agent, final String name, final String mime,
                         final String pageUrl, final Runnable asNew) {
        DmCore.Item target = null;
        boolean explicit = false;
        if (awaitId != null && SystemClock.elapsedRealtime() - awaitAt < 30 * 60 * 1000L) {
            target = core.byId(awaitId);
            explicit = target != null && target.status != DmCore.DONE;
            if (!explicit) target = null;
        }
        awaitId = null;
        if (target == null) {
            String bn = DmCore.baseName(name);
            for (DmCore.Item x : core.snapshot()) {
                if ((x.status == DmCore.PAUSED || x.status == DmCore.FAILED || x.status == DmCore.LINK)
                        && DmCore.baseName(x.name).equals(bn)) { target = x; break; }
            }
        }
        if (target == null) return false;
        final DmCore.Item t = target;
        final boolean ex = explicit;
        String cs = host != null ? host.currentSession() : "";
        final String sid = cs == null || cs.isEmpty() ? t.sessionId : cs;   // the new link comes from the page on screen: use ITS login
        if (win != null) win.update();
        new Thread(() -> {
            DmCore.Info info = null;
            String err = null;
            try { info = core.probe(url, agent, pageUrl, sid); }
            catch (Throwable e) { err = e.getMessage() == null ? e.toString() : e.getMessage(); }
            final DmCore.Info fi = info;
            final String fe = err;
            ui.post(() -> decide(a, t, ex, sid, url, agent, pageUrl, fi, fe, asNew));
        }, "dm-probe").start();
        return true;
    }

    private void decide(final Activity a, final DmCore.Item t, final boolean explicit, final String sid, final String url, final String agent,
                        final String pageUrl, final DmCore.Info info, String err, final Runnable asNew) {
        if (a.isFinishing()) return;
        if (info == null) {
            boolean refused = err != null && (err.startsWith("HTTP 401") || err.startsWith("HTTP 403"));
            if (refused && explicit && t.done() == 0 && t.status != DmCore.DONE && t.status != DmCore.RUN) {
                // The site refuses the manager's own connection (a check page / login wall), but the page you are on is allowed:
                // start the file again with this link; the engine then asks the page to fetch it.
                core.setLink(t, new DmCore.Info(), url, agent, pageUrl, sid);
                Toast.makeText(a, "The site refuses the manager's own connection (" + err + "). Trying through the page...", Toast.LENGTH_LONG).show();
                if (pf.getBoolean("open", true)) show(a);
                return;
            }
            Toast.makeText(a, "The new link does not work: " + err, Toast.LENGTH_LONG).show();
            if (explicit) { awaitId = t.id; awaitAt = SystemClock.elapsedRealtime(); }   // keep waiting: try another link
            else if (asNew != null) asNew.run();
            return;
        }
        if (t.size > 0 && info.size > 0 && info.size != t.size) {
            AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("A different file?")
                    .setMessage(t.name + " was " + DmCore.fmtSize(t.size) + " (" + t.size + " bytes). This link gives "
                            + DmCore.fmtSize(info.size) + " (" + info.size + " bytes), so it cannot continue the old download.")
                    .setNegativeButton("Cancel", (d, w) -> { if (explicit) { awaitId = t.id; awaitAt = SystemClock.elapsedRealtime(); } });
            if (asNew != null) b.setPositiveButton("Download as new", (d, w) -> asNew.run());
            b.show();
            return;
        }
        if (explicit || asNew == null) { resumeWith(a, t, url, agent, pageUrl, info, sid); return; }
        int pc = t.percent();
        new AlertDialog.Builder(a).setTitle("Unfinished download")
                .setMessage(t.name + " is not finished" + (pc >= 0 ? " (" + pc + "%)" : "") + ". Continue it with this link?")
                .setPositiveButton("Continue it", (d, w) -> resumeWith(a, t, url, agent, pageUrl, info, sid))
                .setNegativeButton("Download as new", (d, w) -> asNew.run())
                .show();
    }

    private void resumeWith(Activity a, DmCore.Item t, String url, String agent, String pageUrl, DmCore.Info info, String sid) {
        core.setLink(t, info, url, agent, pageUrl, sid);
        Toast.makeText(a, "Continuing " + t.name + " with the new link", Toast.LENGTH_LONG).show();
        if (pf.getBoolean("open", true)) show(a);
    }

    /** "Get a new link": open the page again; the next download the user taps continues this file. */
    private void getNewLink(Activity a, DmCore.Item it) {
        awaitId = it.id;
        awaitAt = SystemClock.elapsedRealtime();
        closeWindow();
        Toast.makeText(a, "Tap the download link again on the page. " + it.name + " continues with it.", Toast.LENGTH_LONG).show();
        if (host != null) host.openPage(it.sessionId, it.referer);
    }

    // =====================================================================
    // helpers for dialogs
    // =====================================================================

    private int dp(int v) { return (int) (v * app.getResources().getDisplayMetrics().density + 0.5f); }

    private interface Cb { void go(String s); }

    private void ask(Activity a, String title, String initial, final Cb cb) {
        final EditText e = Ui.wrap(new EditText(a), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setText(initial);
        e.setSelection(e.getText().length());
        new AlertDialog.Builder(a).setTitle(title).setView(Ui.frame(a, e))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (d, w) -> cb.go(e.getText().toString().trim()))
                .show();
    }

    private void confirm(Activity a, String title, String msg, String yes, final Runnable ok) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(msg)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(yes, (d, w) -> ok.run())
                .show();
    }

    private String clipLink(Activity a) {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cd = cm.getPrimaryClip();
            if (cd != null && cd.getItemCount() > 0) {
                CharSequence t = cd.getItemAt(0).coerceToText(a);
                if (t != null) {
                    String s = t.toString().trim();
                    if (s.startsWith("http://") || s.startsWith("https://")) return s;
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private void pickConn(Activity a, final DmCore.Item it) {
        String[] labels = new String[CONN_VALUES.length];
        int cur = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = CONN_VALUES[i] + (CONN_VALUES[i] == 1 ? " connection" : " connections");
            if (CONN_VALUES[i] == it.conn) cur = i;
        }
        new AlertDialog.Builder(a).setTitle("Connections for " + it.name).setSingleChoiceItems(labels, cur, (d, w) -> {
            core.setConn(it, CONN_VALUES[w]);
            if (it.status == DmCore.RUN) { core.pause(it); core.resume(it); }   // starts again with the new number, nothing is lost
            d.dismiss();
        }).setNegativeButton("Cancel", null).show();
    }

    private void pickDefaultConn(Activity a) {
        String[] labels = new String[CONN_VALUES.length];
        int cur = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = CONN_VALUES[i] + (CONN_VALUES[i] == 1 ? " connection" : " connections") + (CONN_VALUES[i] == 8 ? "  (like IDM)" : "");
            if (CONN_VALUES[i] == core.defConn) cur = i;
        }
        new AlertDialog.Builder(a).setTitle("Connections for new downloads").setSingleChoiceItems(labels, cur, (d, w) -> {
            core.defConn = CONN_VALUES[w];
            pf.edit().putInt("conn", CONN_VALUES[w]).apply();
            d.dismiss();
            if (win != null) win.update();
        }).setNegativeButton("Cancel", null).show();
    }

    private void pickMax(Activity a) {
        final String[] labels = {"1", "2", "3", "4", "5", "6"};
        new AlertDialog.Builder(a).setTitle("Downloads at the same time").setSingleChoiceItems(labels, Math.max(0, Math.min(5, core.maxActive - 1)), (d, w) -> {
            core.maxActive = w + 1;
            pf.edit().putInt("max", w + 1).apply();
            core.pump();
            d.dismiss();
        }).setNegativeButton("Cancel", null).show();
    }

    private void addLink(final Activity a) {
        ask(a, "Download this link", clipLink(a), s -> {
            if (!(s.startsWith("http://") || s.startsWith("https://"))) {
                Toast.makeText(a, "Type or paste a link that starts with http:// or https://", Toast.LENGTH_LONG).show();
                return;
            }
            final String sid = host != null ? host.currentSession() : "";
            Toast.makeText(a, "Checking the link...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                DmCore.Info info = null;
                String err = null;
                try { info = core.probe(s, null, "", sid); }
                catch (Throwable e) { err = e.getMessage() == null ? e.toString() : e.getMessage(); }
                final DmCore.Info fi = info;
                final String fe = err;
                ui.post(() -> {
                    if (fi == null) { Toast.makeText(a, "The link does not work: " + fe, Toast.LENGTH_LONG).show(); return; }
                    String nm = URLUtil.guessFileName(fi.finalUrl.isEmpty() ? s : fi.finalUrl, fi.disp, fi.mime);
                    core.add(s, s, null, "", sid, nm, fi.mime, 2);
                    if (win != null) win.update();
                });
            }, "dm-probe").start();
        });
    }

    private void pasteNewLink(final Activity a, final DmCore.Item it) {
        ask(a, "New link for " + it.name, clipLink(a), s -> {
            if (!(s.startsWith("http://") || s.startsWith("https://"))) {
                Toast.makeText(a, "Type or paste a link that starts with http:// or https://", Toast.LENGTH_LONG).show();
                return;
            }
            Toast.makeText(a, "Checking the link...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                DmCore.Info info = null;
                String err = null;
                try { info = core.probe(s, it.ua, it.referer, it.sessionId); }
                catch (Throwable e) { err = e.getMessage() == null ? e.toString() : e.getMessage(); }
                final DmCore.Info fi = info;
                final String fe = err;
                ui.post(() -> decide(a, it, true, it.sessionId, s, it.ua, it.referer, fi, fe, null));
            }, "dm-probe").start();
        });
    }

    private void openFile(Activity a, DmCore.Item it) {
        Uri u = savedUri(it);
        if (u == null) {
            Toast.makeText(a, "The file is not there any more (moved or deleted).", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, mimeOf(it));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(a, "No app can open this file. Use Share...", Toast.LENGTH_LONG).show();
        }
    }

    private void shareFile(Activity a, DmCore.Item it) {
        Uri u = savedUri(it);
        if (u == null) {
            Toast.makeText(a, "The file is not there any more (moved or deleted).", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mimeOf(it));
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.setClipData(ClipData.newRawUri(it.name, u));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "Send " + it.name + " to"));
        } catch (Throwable e) {
            Toast.makeText(a, "No app to send to", Toast.LENGTH_SHORT).show();
        }
    }

    private void openDownloadsApp(Activity a) {
        try { a.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)); }
        catch (Throwable e) { Toast.makeText(a, "No Downloads app found", Toast.LENGTH_SHORT).show(); }
    }

    private void details(Activity a, DmCore.Item it) {
        String st;
        switch (it.status) {
            case DmCore.RUN: st = "downloading"; break;
            case DmCore.QUEUED: st = "waiting in the queue"; break;
            case DmCore.PAUSED: st = "paused"; break;
            case DmCore.DONE: st = "finished"; break;
            case DmCore.LINK: st = "needs a new link"; break;
            case DmCore.SAVING: st = "saving to Downloads"; break;
            default: st = "stopped"; break;
        }
        StringBuilder b = new StringBuilder();
        b.append("Status: ").append(st).append('\n');
        if (!it.error.isEmpty()) b.append("Message: ").append(it.error).append('\n');
        b.append("Size: ").append(it.size > 0 ? DmCore.fmtSize(it.size) + " (" + it.size + " bytes)" : "not known").append('\n');
        b.append("Downloaded: ").append(DmCore.fmtSize(it.status == DmCore.DONE ? it.size : it.done())).append('\n');
        if (it.url.isEmpty()) {
            b.append("Made by the page itself (not a link): no connections, no resume.\n");
        } else {
            b.append("Connections: ").append(it.conn).append(it.ranges ? "" : "  (this server sends the file in one piece)").append('\n');
            b.append("Resume: ").append(it.ranges ? "supported" : "not supported by this server").append('\n');
            if (it.viaPage) b.append("Route: through the page (the site refused the manager's own connection)\n");
            else if (it.browserish) b.append("Route: own connection, with the headers of a browser\n");
            b.append("Link: ").append(it.url).append('\n');
        }
        if (!it.origUrl.equals(it.url)) b.append("First link: ").append(it.origUrl).append('\n');
        if (!it.referer.isEmpty()) b.append("Page: ").append(it.referer).append('\n');
        if (!it.saved.isEmpty()) b.append("Saved: ").append(it.saved).append('\n');
        new AlertDialog.Builder(a).setTitle(it.name).setMessage(b.toString()).setPositiveButton("Close", null).show();
    }

    private void copyLink(Activity a, DmCore.Item it) {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("link", it.url));
            Toast.makeText(a, "Link copied", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) { Toast.makeText(a, "Could not copy", Toast.LENGTH_SHORT).show(); }
    }

    private void rowMenu(final Activity a, final DmCore.Item it) {
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        if (it.status == DmCore.DONE) {
            if (BuildInA.canBuild(it.name)) {
                labels.add("Build in A");
                acts.add(() -> buildInA(a, it));
            }
            labels.add("Open");
            acts.add(() -> openFile(a, it));
            labels.add("Share...");
            acts.add(() -> shareFile(a, it));
            labels.add("Open the Downloads app");
            acts.add(() -> openDownloadsApp(a));
        } else {
            if (it.status == DmCore.RUN || it.status == DmCore.QUEUED) { labels.add("Pause"); acts.add(() -> core.pause(it)); }
            else if (it.status == DmCore.PAUSED || it.status == DmCore.FAILED) { labels.add("Resume"); acts.add(() -> core.resume(it)); }
            labels.add("Get a new link from the page (smart resume)");
            acts.add(() -> getNewLink(a, it));
            labels.add("Paste a new link...");
            acts.add(() -> pasteNewLink(a, it));
            labels.add("Connections: " + it.conn + "  (change)");
            acts.add(() -> pickConn(a, it));
            labels.add("Download again from zero");
            acts.add(() -> confirm(a, "Download again?", it.name + " starts again from the beginning. What was downloaded is thrown away.", "Start again", () -> core.restart(it)));
        }
        if (!it.url.isEmpty()) {
            labels.add("Copy link");
            acts.add(() -> copyLink(a, it));
        }
        labels.add("Details");
        acts.add(() -> details(a, it));
        if (it.status == DmCore.DONE) {
            labels.add("Remove from the list (file stays)");
            acts.add(() -> core.remove(it, false));
            labels.add("Delete the file too");
            acts.add(() -> confirm(a, "Delete the file?", it.name + " is deleted from Downloads and from this list.", "Delete", () -> core.remove(it, true)));
        } else {
            labels.add("Remove (what was downloaded is deleted)");
            acts.add(() -> confirm(a, "Remove it?", it.name + " is removed and the part that was downloaded is deleted.", "Remove", () -> core.remove(it, false)));
        }
        new AlertDialog.Builder(a).setTitle(it.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Close", null).show();
    }

    /** "Build in A": the finished zip goes to A, which builds it like its own GitHub build (see BuildInA). A says the rest. */
    private void buildInA(Activity a, DmCore.Item it) {
        Uri u = savedUri(it);
        if (u == null) {
            Toast.makeText(a, "The file is not in Downloads any more.", Toast.LENGTH_LONG).show();
            return;
        }
        String why = BuildInA.start(a, u, it.name, BuildInA.pathOf(app, it.saved, it.name));
        if (!why.isEmpty()) Toast.makeText(a, why, Toast.LENGTH_LONG).show();
    }

    private void primary(Activity a, DmCore.Item it) {
        if (it.status == DmCore.RUN || it.status == DmCore.QUEUED) core.pause(it);
        else if (it.status == DmCore.PAUSED || it.status == DmCore.FAILED) core.resume(it);
        else if (it.status == DmCore.LINK) getNewLink(a, it);
        else if (it.status == DmCore.DONE) openFile(a, it);
    }

    private void windowMenu(final Activity a) {
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        labels.add("Pause all");
        acts.add(core::pauseAll);
        labels.add("Resume all");
        acts.add(() -> { for (DmCore.Item x : core.snapshot()) if (x.status == DmCore.PAUSED || x.status == DmCore.FAILED) core.resume(x); });
        labels.add("Clear the finished list (files stay)");
        acts.add(() -> { for (DmCore.Item x : core.snapshot()) if (x.status == DmCore.DONE) core.remove(x, false); });
        labels.add("Connections for new downloads: " + core.defConn);
        acts.add(() -> pickDefaultConn(a));
        labels.add("Downloads at the same time: " + core.maxActive);
        acts.add(() -> pickMax(a));
        labels.add("Open this window when a download starts: " + (pf.getBoolean("open", true) ? "ON" : "OFF"));
        acts.add(() -> { pf.edit().putBoolean("open", !pf.getBoolean("open", true)).apply(); windowMenu(a); });
        labels.add("List files made by the page (blob / data) here: " + (pf.getBoolean("blobs", true) ? "ON" : "OFF"));
        acts.add(() -> { pf.edit().putBoolean("blobs", !pf.getBoolean("blobs", true)).apply(); windowMenu(a); });
        labels.add("Use this download manager: " + (enabled() ? "ON" : "OFF (Android's own)"));
        acts.add(() -> { pf.edit().putBoolean("on", !enabled()).apply(); windowMenu(a); });
        labels.add("Open the Downloads app");
        acts.add(() -> openDownloadsApp(a));
        new AlertDialog.Builder(a).setTitle("Download manager")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Close", null).show();
    }

    /** Settings row: the same menu without opening the window first. */
    void settingsMenu(Activity a) { windowMenu(a); }

    // =====================================================================
    // the window
    // =====================================================================

    void show(Activity a) {
        if (a == null || a.isFinishing()) return;
        closeWindow();
        win = new Win(a);
        win.show();
    }

    void closeWindow() {
        Win w = win;
        win = null;
        if (w != null) w.close();
    }

    /** Draws the parts of a file: grey = not yet, green = done, blue tick = where a connection is working now. */
    private static final class PartsBar extends View {
        private long size;
        private ArrayList<long[]> parts = new ArrayList<>();
        private int status;
        private final Paint p = new Paint();

        PartsBar(Context c) { super(c); }

        void set(long size, ArrayList<long[]> parts, int status) {
            this.size = size;
            this.parts = parts;
            this.status = status;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setColor(C_GRAY);
            c.drawRect(0, 0, w, h, p);
            if (status == DmCore.DONE) {
                p.setColor(C_GREEN);
                c.drawRect(0, 0, w, h, p);
                return;
            }
            if (size <= 0) return;
            for (long[] s : parts) {
                float x0 = (float) (s[0] * (double) w / size);
                float x1 = (float) (s[2] * (double) w / size);
                if (x1 > x0) {
                    p.setColor(C_GREEN);
                    c.drawRect(x0, 0, Math.max(x1, x0 + 1), h, p);
                }
                if (s[3] == 1 && s[2] < s[1]) {
                    p.setColor(C_BLUE);
                    c.drawRect(x1, 0, x1 + 4, h, p);
                }
            }
            p.setColor(Color.WHITE);
            for (long[] s : parts) {
                float x0 = (float) (s[0] * (double) w / size);
                if (s[0] > 0) c.drawRect(x0, 0, x0 + 1, h, p);
            }
        }
    }

    private final class Row {
        final String id;
        final LinearLayout v;
        final TextView name, info, sub;
        final PartsBar bar;
        final Button main, build;

        Row(String id, LinearLayout v, TextView name, TextView info, TextView sub, PartsBar bar, Button main, Button build) {
            this.id = id;
            this.v = v;
            this.name = name;
            this.info = info;
            this.sub = sub;
            this.bar = bar;
            this.main = main;
            this.build = build;
        }
    }

    private final class Win {
        final Activity act;
        final Dialog dlg;
        final LinearLayout list;
        final TextView summary, waitBar, empty;
        final TextView[] tabs = new TextView[3];
        final LinkedHashMap<String, Row> rows = new LinkedHashMap<>();
        int tab;
        String sig = "";
        boolean open = true;
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!open) return;
                update();
                ui.postDelayed(this, 500);
            }
        };

        Win(final Activity a) {
            act = a;
            final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
            dlg = new Dialog(a, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
            LinearLayout root = new LinearLayout(a);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Color.WHITE);

            LinearLayout top = new LinearLayout(a);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPadding(dp(14), dp(8), dp(6), dp(4));
            TextView title = tv(a, 20, 0xFF111111, true);
            title.setText("Downloads");
            top.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
            Button add = btn(a, "+ Link");
            add.setOnClickListener(v -> addLink(a));
            Button menu = btn(a, "\u22EE");
            menu.setOnClickListener(v -> windowMenu(a));
            Button close = btn(a, "Close");
            close.setOnClickListener(v -> dlg.dismiss());
            top.addView(add);
            top.addView(menu);
            top.addView(close);
            root.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

            waitBar = tv(a, 13, 0xFF5D4037, false);
            waitBar.setBackgroundColor(0xFFFFE0B2);
            waitBar.setPadding(dp(14), dp(8), dp(14), dp(8));
            waitBar.setVisibility(View.GONE);
            waitBar.setOnClickListener(v -> { awaitId = null; update(); });
            root.addView(waitBar, new LinearLayout.LayoutParams(MATCH, WRAP));

            LinearLayout tr = new LinearLayout(a);
            tr.setOrientation(LinearLayout.HORIZONTAL);
            String[] tn = {"All", "Unfinished", "Finished"};
            for (int i = 0; i < 3; i++) {
                final int k = i;
                TextView t = tv(a, 14, 0xFF555555, false);
                t.setText(tn[i]);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(10), 0, dp(10));
                t.setOnClickListener(v -> { tab = k; update(); });
                tabs[i] = t;
                tr.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));
            }
            root.addView(tr, new LinearLayout.LayoutParams(MATCH, WRAP));

            summary = tv(a, 12, 0xFF666666, false);
            summary.setPadding(dp(14), dp(6), dp(14), dp(6));
            root.addView(summary, new LinearLayout.LayoutParams(MATCH, WRAP));

            ScrollView sv = new ScrollView(a);
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            list = new LinearLayout(a);
            list.setOrientation(LinearLayout.VERTICAL);
            box.addView(list, new LinearLayout.LayoutParams(MATCH, WRAP));
            empty = tv(a, 14, 0xFF777777, false);
            empty.setPadding(dp(18), dp(30), dp(18), dp(30));
            empty.setText("Nothing here yet. Tap a download link on any page, or tap \"+ Link\" and paste one.");
            box.addView(empty, new LinearLayout.LayoutParams(MATCH, WRAP));
            sv.addView(box);
            root.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1f));

            dlg.setContentView(root);
            dlg.setOnDismissListener(d -> {
                open = false;
                ui.removeCallbacks(tick);
                if (win == Win.this) win = null;
            });
        }

        void show() {
            dlg.show();
            Window w = dlg.getWindow();
            if (w != null) w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            update();
            ui.postDelayed(tick, 500);
        }

        void close() {
            open = false;
            ui.removeCallbacks(tick);
            try { dlg.dismiss(); } catch (Throwable ignored) { }
        }

        private boolean visible(DmCore.Item x) {
            if (tab == 1) return x.status != DmCore.DONE;
            if (tab == 2) return x.status == DmCore.DONE;
            return true;
        }

        void update() {
            if (!open) return;
            try {
                ArrayList<DmCore.Item> all = core.snapshot();
                StringBuilder sg = new StringBuilder();
                sg.append(tab).append('|');
                for (DmCore.Item x : all) if (visible(x)) sg.append(x.id).append(':').append(x.status).append(';');
                String s = sg.toString();
                if (!s.equals(sig)) {
                    sig = s;
                    rebuild(all);
                }
                long speed = 0;
                int running = 0;
                HashMap<String, DmCore.Item> byId = new HashMap<>();
                for (DmCore.Item x : all) {
                    byId.put(x.id, x);
                    if (x.status == DmCore.RUN) { running++; speed += x.speed; }
                }
                for (Row r : rows.values()) {
                    DmCore.Item x = byId.get(r.id);
                    if (x != null) fill(r, x);
                }
                summary.setText((running == 0 ? "Nothing is downloading" : running + (running == 1 ? " download" : " downloads") + "  \u00B7  " + DmCore.fmtSpeed(speed))
                        + "  \u00B7  new ones use " + core.defConn + " connections");
                for (int i = 0; i < 3; i++) {
                    tabs[i].setTypeface(null, i == tab ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                    tabs[i].setTextColor(i == tab ? C_BLUE : 0xFF555555);
                    tabs[i].setBackgroundColor(i == tab ? 0xFFE3F2FD : Color.WHITE);
                }
                empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                DmCore.Item w = awaitId == null ? null : core.byId(awaitId);
                if (w != null) {
                    waitBar.setText("Waiting for a new link for " + w.name + ". Open the download link on the page and tap it. (Tap here to cancel)");
                    waitBar.setVisibility(View.VISIBLE);
                } else waitBar.setVisibility(View.GONE);
            } catch (Throwable e) { Dbg.d("dm: window update failed " + e); }
        }

        private void rebuild(ArrayList<DmCore.Item> all) {
            list.removeAllViews();
            rows.clear();
            for (DmCore.Item x : all) {
                if (!visible(x)) continue;
                Row r = makeRow(x);
                rows.put(x.id, r);
                list.addView(r.v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                View line = new View(act);
                line.setBackgroundColor(0xFFE0E0E0);
                list.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }

        private Row makeRow(final DmCore.Item it) {
            final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
            LinearLayout v = new LinearLayout(act);
            v.setOrientation(LinearLayout.VERTICAL);
            v.setPadding(dp(14), dp(10), dp(14), dp(8));
            TextView name = tv(act, 16, 0xFF111111, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            TextView info = tv(act, 12.5f, 0xFF444444, false);
            PartsBar bar = new PartsBar(act);
            TextView sub = tv(act, 11.5f, 0xFF777777, false);
            v.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));
            v.addView(info, new LinearLayout.LayoutParams(MATCH, WRAP));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(MATCH, dp(10));
            bp.topMargin = dp(5);
            bp.bottomMargin = dp(4);
            v.addView(bar, bp);
            v.addView(sub, new LinearLayout.LayoutParams(MATCH, WRAP));
            LinearLayout bt = new LinearLayout(act);
            bt.setOrientation(LinearLayout.HORIZONTAL);
            bt.setGravity(Gravity.END);
            Button main = btn(act, "");
            main.setOnClickListener(x -> primary(act, it));
            Button more = btn(act, "More...");
            more.setOnClickListener(x -> rowMenu(act, it));
            Button build = btn(act, "Build in A");
            build.setOnClickListener(x -> buildInA(act, it));
            build.setVisibility(View.GONE);
            bt.addView(build);
            bt.addView(main);
            bt.addView(more);
            v.addView(bt, new LinearLayout.LayoutParams(MATCH, WRAP));
            v.setOnClickListener(x -> {
                if (it.status == DmCore.DONE) openFile(act, it);
                else rowMenu(act, it);
            });
            return new Row(it.id, v, name, info, sub, bar, main, build);
        }

        private void fill(Row r, DmCore.Item it) {
            r.name.setText(it.name);
            long sz = it.size;
            long dn = it.status == DmCore.DONE ? sz : it.done();
            int pct = it.percent();
            String sizeTxt = sz > 0 ? DmCore.fmtSize(dn) + " of " + DmCore.fmtSize(sz) : (dn > 0 ? DmCore.fmtSize(dn) : "");
            String info, sub = "", mainTxt;
            int subColor = 0xFF777777;
            boolean mainOn = true;
            if (it.status == DmCore.RUN) {
                StringBuilder b = new StringBuilder();
                if (pct >= 0) b.append(pct).append('%');
                if (!sizeTxt.isEmpty()) b.append(b.length() > 0 ? "  \u00B7  " : "").append(sizeTxt);
                if (it.speed > 0) b.append("  \u00B7  ").append(DmCore.fmtSpeed(it.speed));
                if (it.speed > 0 && sz > 0) b.append("  \u00B7  ").append(DmCore.fmtEta((sz - dn) / it.speed)).append(" left");
                info = b.length() == 0 ? "Starting..." : b.toString();
                sub = it.live + (it.live == 1 ? " connection" : " connections") + " open  \u00B7  up to " + it.conn;
                mainTxt = "Pause";
            } else if (it.status == DmCore.QUEUED) {
                info = "Waiting in the queue";
                mainTxt = "Pause";
            } else if (it.status == DmCore.SAVING) {
                info = "Saving to Downloads...";
                mainTxt = "Saving...";
                mainOn = false;
            } else if (it.status == DmCore.PAUSED) {
                info = "Paused" + (pct >= 0 ? "  \u00B7  " + pct + "%" : "") + (sizeTxt.isEmpty() ? "" : "  \u00B7  " + sizeTxt);
                sub = it.error;
                mainTxt = "Resume";
            } else if (it.status == DmCore.FAILED) {
                info = "Stopped" + (pct >= 0 ? "  \u00B7  " + pct + "%" : "") + (sizeTxt.isEmpty() ? "" : "  \u00B7  " + sizeTxt);
                sub = it.error;
                subColor = 0xFFC62828;
                mainTxt = "Resume";
            } else if (it.status == DmCore.LINK) {
                info = "Needs a new link" + (pct >= 0 ? "  \u00B7  " + pct + "% is kept" : "") + (sizeTxt.isEmpty() ? "" : "  \u00B7  " + sizeTxt);
                sub = it.error != null && it.error.startsWith("The site refused") ? it.error
                        : "The link expired. Tap \"New link\": the page opens, tap the download again, and this file continues where it stopped.";
                subColor = 0xFFE65100;
                mainTxt = "New link";
            } else {
                String when = "";
                try {
                    if (it.finished > 0) when = "  \u00B7  " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new java.util.Date(it.finished));
                } catch (Throwable ignored) { }
                info = DmCore.fmtSize(sz) + when;
                sub = "Saved in Downloads";
                mainTxt = "Open";
            }
            r.info.setText(info);
            r.sub.setText(sub);
            r.sub.setTextColor(subColor);
            r.sub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
            r.main.setText(mainTxt);
            r.main.setEnabled(mainOn);
            r.build.setVisibility(it.status == DmCore.DONE && BuildInA.canBuild(it.name) ? View.VISIBLE : View.GONE);
            r.bar.set(sz, it.parts(), it.status);
        }
    }

    private TextView tv(Context c, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    private Button btn(Context c, String text) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextSize(13);
        b.setPadding(dp(12), dp(7), dp(12), dp(7));
        return b;
    }
}
