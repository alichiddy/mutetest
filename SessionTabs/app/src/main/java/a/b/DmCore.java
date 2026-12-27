package a.b;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The download engine of the download manager (IDM style). Pure Java, no Android classes, so it can be tested on a PC.
 *
 * - A file is cut into up to 32 parts; every part has its own connection and writes into ONE pre-sized file at its own place
 *   (no joining step, no double disk space while downloading).
 * - A connection that finishes early takes half of the biggest part that is still running (dynamic split, like IDM).
 * - Every part remembers how far it got; the state is saved every 2 s while a download runs, so a stopped / failed /
 *   killed download resumes where it was.
 * - Smart resume: when the link no longer works (403 / 404 / 410 / a web page instead of the file) the engine first asks the
 *   ORIGINAL link again (it often redirects to a fresh signed link). If that fails the item waits in status LINK until
 *   Dm hands it a new link (the user opens the page again and taps the download; the size must match).
 * - Refused link (build L2c): when the site refuses the manager's own connection (403 / 401 ... while the browser engine is allowed),
 *   the engine asks the PAGE to fetch the same link (browser network stack + login) and takes the bytes from it (PageSink).
 * - Nothing runs while nothing downloads: no thread, no timer, no polling.
 */
final class DmCore {
    static final int QUEUED = 0, RUN = 1, PAUSED = 2, DONE = 3, FAILED = 4, LINK = 5, SAVING = 6;
    static final int MAX_CONN = 32;
    static final long MIN_PART = 512L * 1024;     // first cut: parts are at least this big
    static final long MIN_SPLIT = 256L * 1024;    // a running part is only split when both halves stay at least this big
    static final int BUF = 64 * 1024;
    static final int MAX_FAILS = 12;              // network failures in a row (no progress) before a part gives up
    static final String UA_DEFAULT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";

    interface Env {
        /** Cookies the browser has for this address (or null). May be called from any thread. */
        String cookie(Item it, String url);
        /** Something changed. structural = a status / the list changed (not only the numbers). May be called from any thread. */
        void changed(Item it, boolean structural);
        /** The file is complete in [file]: put it where the user finds it (Downloads). Returns where it is (a uri or a path). */
        String publish(Item it, File file) throws IOException;
        /** The user deleted a finished item together with its file. */
        void deleteSaved(Item it);
        void log(String s);
        /** Asks the page of the item's session to fetch [url] with the browser's own network stack and push the answer into [sink]
         *  (see PageSink). Returns false when no page can do it. May be called from any thread. */
        boolean pageFetch(Item it, String url, PageSink sink);
    }

    static final class Seg {
        long start;
        volatile long end;     // exclusive; becomes smaller when another connection takes the second half
        volatile long pos;     // next byte to write
        boolean owned;         // a worker is on it (guarded by Item.lock)
        Conn pre;              // an already open connection for this part (the first request)

        Seg(long start, long end) { this.start = start; this.end = end; this.pos = start; }
    }

    static final class Item {
        final Object lock = new Object();
        final ArrayList<Seg> segs = new ArrayList<>();
        String id;
        volatile String url = "";        // the link in use (the resolved one, after redirects)
        String origUrl = "";             // the link as it was handed over (asked again when [url] stops working)
        String referer = "";             // the page it came from
        String ua = UA_DEFAULT;
        String sessionId = "";           // the browser session it came from
        String name = "";
        String mime = "";
        int saveMode;                    // what to do when the name exists (the app's DL_ modes)
        volatile long size = -1;         // -1 = unknown
        volatile boolean ranges;         // the server can send parts
        volatile boolean browserish;     // the server wants the headers a browser sends (set when the plain request was refused and this worked)
        volatile boolean viaPage;        // this download comes through the page (one stream, no resume)
        String etag = "", lastMod = "";
        volatile int conn = 8;
        volatile int status = QUEUED;
        volatile String error = "";
        long created;
        long finished;
        String saved = "";               // where the finished file is (uri / path)
        volatile long speed;             // bytes per second (smoothed), only while running
        volatile int live;               // connections open right now

        long done() {
            synchronized (lock) {
                long d = 0;
                for (Seg s : segs) d += Math.max(0, Math.min(s.pos, s.end) - s.start);
                return d;
            }
        }

        /** 0..100, or -1 when the size is not known. */
        int percent() {
            if (status == DONE) return 100;
            long sz = size;
            if (sz <= 0) return -1;
            return (int) Math.min(100, done() * 100 / sz);
        }

        /** Snapshot of the parts for drawing: {start, end, pos, owned(0/1)}. */
        ArrayList<long[]> parts() {
            ArrayList<long[]> r = new ArrayList<>();
            synchronized (lock) {
                for (Seg s : segs) r.add(new long[]{s.start, s.end, Math.min(s.pos, s.end), s.owned ? 1 : 0});
            }
            return r;
        }

        boolean incomplete() { return status != DONE; }
    }

    /** What a link says about the file. */
    static final class Info {
        String finalUrl = "";
        long size = -1;
        boolean ranges;
        String etag = "", lastMod = "", mime = "", disp = "";
    }

    static final class Conn {
        HttpURLConnection h;
        InputStream in;
        int code;
        String finalUrl = "";
        long clen = -1, crStart = -1, crEnd = -1, crTotal = -1;
        String ctype = "", etag = "", lm = "", disp = "";
        boolean acceptBytes;
        Job job;

        void close() {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            try { if (h != null) h.disconnect(); } catch (Throwable ignored) { }
            if (job != null && h != null) job.conns.remove(h);
        }
    }

    static final class LinkGone extends IOException { LinkGone(String m) { super(m); } }
    static final class Busy extends IOException { Busy(String m) { super(m); } }
    static final class NoRanges extends IOException { NoRanges(String m) { super(m); } }
    static final class Changed extends IOException { Changed(String m) { super(m); } }

    static final class Job {
        final Item it;
        volatile boolean stop, userStop;
        volatile String fatal;
        volatile int fatalStatus = FAILED;
        final AtomicInteger alive = new AtomicInteger();
        final AtomicLong bytes = new AtomicLong();
        volatile long lastProgress = System.currentTimeMillis();
        volatile int target = 1;
        volatile int linkGen;
        volatile long reducedAt;
        volatile String lastError = "";
        volatile PageSink page;
        volatile boolean pageTried;
        volatile int refusedLogged;
        final Object refreshLock = new Object();
        final ConcurrentLinkedQueue<HttpURLConnection> conns = new ConcurrentLinkedQueue<>();
        RandomAccessFile raf;
        FileChannel ch;

        Job(Item it) { this.it = it; }

        void abort() {
            stop = true;
            for (HttpURLConnection h : conns) { try { h.disconnect(); } catch (Throwable ignored) { } }
            PageSink p = page;
            if (p != null) p.close();
        }
    }

    /**
     * Bytes that a web page pushes to the engine (the "through the page" route). The page runs inside the browser engine, so it has the
     * login and the browser's own network stack: it can fetch a link that the manager's plain connection is refused. The page reads the
     * answer in pieces and gives every piece to push(); the engine reads them as an ordinary InputStream. Pure Java: the Android side only
     * has to call start / push / finish (the page calls them through a JavaScript bridge, find() gives it the sink from the secret id).
     */
    static final class PageSink extends InputStream {
        static final ConcurrentHashMap<String, PageSink> ALL = new ConcurrentHashMap<>();
        private static final byte[] EOF = new byte[0];
        private static final SecureRandom RND = new SecureRandom();
        final String id;
        private final LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>(24);   // full = the page waits for the engine
        private final Object startLock = new Object();
        private volatile boolean started, closed;
        volatile int status;                    // the HTTP status the page got (0 = the page failed before any answer)
        volatile long len = -1;                 // Content-Length the page saw (-1 = not known)
        volatile String ctype = "", disp = "", error = "";
        private byte[] cur = EOF;               // the engine side only
        private int pos;
        private boolean ended;

        PageSink() {
            byte[] b = new byte[12];
            RND.nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
            id = sb.toString();
            ALL.put(id, this);
        }

        static PageSink find(String id) { return id == null ? null : ALL.get(id); }

        // ---- the page's side (any thread) ----

        /** The answer's headers arrived. Returns false when the engine does not want the data (stopped): the page must stop. */
        boolean start(int status, long len, String ctype, String disp) {
            synchronized (startLock) {
                this.status = status;
                this.len = len;
                this.ctype = ctype == null ? "" : ctype;
                this.disp = disp == null ? "" : disp;
                started = true;
                startLock.notifyAll();
            }
            return !closed;
        }

        /** One piece of the body. Waits while the engine is behind. Returns false when the page must stop. */
        boolean push(byte[] b) {
            if (b == null || b.length == 0) return !closed;
            try {
                while (!closed) { if (q.offer(b, 500, TimeUnit.MILLISECONDS)) return true; }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return false;
        }

        /** The end: error empty = the whole body was sent. */
        void finish(String err) {
            if (err != null && !err.isEmpty()) error = err;
            try {
                while (!closed && !q.offer(EOF, 500, TimeUnit.MILLISECONDS)) { /* wait for room */ }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            synchronized (startLock) { started = true; startLock.notifyAll(); }   // a page that failed before any answer must not leave the engine waiting
        }

        // ---- the engine's side ----

        boolean awaitStart(long ms) {
            long end = System.currentTimeMillis() + ms;
            synchronized (startLock) {
                while (!started && !closed) {
                    long left = end - System.currentTimeMillis();
                    if (left <= 0) return false;
                    try { startLock.wait(left); } catch (InterruptedException e) { return false; }
                }
                return started;
            }
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : (one[0] & 0xff);
        }

        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (n == 0) return 0;
            if (ended) return -1;
            while (pos >= cur.length) {
                byte[] nx = null;
                long waited = 0;
                try {
                    while (nx == null) {
                        if (closed) throw new IOException("Stopped");
                        nx = q.poll(500, TimeUnit.MILLISECONDS);
                        if (nx == null && (waited += 500) >= 30000) throw new IOException("The page stopped sending data");
                    }
                } catch (InterruptedException e) { throw new IOException("Interrupted"); }
                if (nx == EOF) {
                    ended = true;
                    if (!error.isEmpty()) throw new IOException(error);
                    return -1;
                }
                cur = nx;
                pos = 0;
            }
            int k = Math.min(n, cur.length - pos);
            System.arraycopy(cur, pos, b, off, k);
            pos += k;
            return k;
        }

        @Override public void close() {
            closed = true;
            q.clear();
            ALL.remove(id);
            synchronized (startLock) { startLock.notifyAll(); }
        }
    }

    final File dir;
    final Env env;
    final ArrayList<Item> items = new ArrayList<>();
    private final HashMap<String, Job> jobs = new HashMap<>();
    volatile int maxActive = 3;
    volatile int defConn = 8;

    DmCore(File dir, Env env) {
        this.dir = dir;
        this.env = env;
        dir.mkdirs();
    }

    // =====================================================================
    // list + state on disk
    // =====================================================================

    File partFile(Item it) { return new File(dir, it.id + ".part"); }

    private File stateFile(Item it) { return new File(dir, it.id + ".dm"); }

    synchronized ArrayList<Item> snapshot() { return new ArrayList<>(items); }

    synchronized Item byId(String id) {
        for (Item it : items) if (it.id.equals(id)) return it;
        return null;
    }

    synchronized int activeCount() { return jobs.size(); }

    synchronized int unfinishedCount() {
        int n = 0;
        for (Item it : items) if (it.status == RUN || it.status == QUEUED || it.status == SAVING) n++;
        return n;
    }

    /** Reads the saved items. Anything that was running when the app died is shown as stopped (it never restarts by itself). */
    synchronized void load() {
        items.clear();
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (!f.getName().endsWith(".dm")) continue;
            try {
                Item it = readState(f);
                if (it == null) continue;
                if (it.status == RUN || it.status == QUEUED || it.status == SAVING) {
                    boolean allDone = it.size > 0 && it.done() >= it.size && partFile(it).exists();
                    it.status = PAUSED;
                    it.error = allDone ? "Finished downloading but not saved yet. Tap Resume to save it." : "Stopped. Tap Resume to go on.";
                }
                items.add(it);
            } catch (Throwable e) { env.log("dm: bad state file " + f.getName() + ": " + e); }
        }
        items.sort((a, b) -> Long.compare(b.created, a.created));
    }

    void saveState(Item it) {
        try {
            Properties p = new Properties();
            synchronized (it.lock) {
                p.setProperty("id", it.id);
                p.setProperty("url", it.url);
                p.setProperty("orig", it.origUrl);
                p.setProperty("ref", it.referer);
                p.setProperty("ua", it.ua);
                p.setProperty("sid", it.sessionId);
                p.setProperty("name", it.name);
                p.setProperty("mime", it.mime == null ? "" : it.mime);
                p.setProperty("mode", String.valueOf(it.saveMode));
                p.setProperty("size", String.valueOf(it.size));
                p.setProperty("ranges", it.ranges ? "1" : "0");
                p.setProperty("etag", it.etag);
                p.setProperty("lm", it.lastMod);
                p.setProperty("conn", String.valueOf(it.conn));
                p.setProperty("status", String.valueOf(it.status));
                p.setProperty("err", it.error == null ? "" : it.error);
                p.setProperty("created", String.valueOf(it.created));
                p.setProperty("fin", String.valueOf(it.finished));
                p.setProperty("saved", it.saved);
                StringBuilder sb = new StringBuilder();
                for (Seg s : it.segs) {
                    if (sb.length() > 0) sb.append(',');
                    sb.append(s.start).append(':').append(s.end).append(':').append(Math.min(s.pos, s.end));
                }
                p.setProperty("segs", sb.toString());
            }
            File tmp = new File(dir, it.id + ".dm.tmp");
            try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                p.store(w, null);
            }
            File dst = stateFile(it);
            if (!tmp.renameTo(dst)) { dst.delete(); tmp.renameTo(dst); }
        } catch (Throwable e) { env.log("dm: save state failed " + e); }
    }

    private Item readState(File f) throws IOException {
        Properties p = new Properties();
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) { p.load(r); }
        String id = p.getProperty("id", "");
        if (id.isEmpty()) return null;
        Item it = new Item();
        it.id = id;
        it.url = p.getProperty("url", "");
        it.origUrl = p.getProperty("orig", "");
        it.referer = p.getProperty("ref", "");
        it.ua = p.getProperty("ua", UA_DEFAULT);
        it.sessionId = p.getProperty("sid", "");
        it.name = p.getProperty("name", "file");
        it.mime = p.getProperty("mime", "");
        it.saveMode = num(p.getProperty("mode"), 0);
        it.size = lnum(p.getProperty("size"), -1);
        it.ranges = "1".equals(p.getProperty("ranges"));
        it.etag = p.getProperty("etag", "");
        it.lastMod = p.getProperty("lm", "");
        it.conn = Math.max(1, Math.min(MAX_CONN, num(p.getProperty("conn"), 8)));
        it.status = num(p.getProperty("status"), PAUSED);
        it.error = p.getProperty("err", "");
        it.created = lnum(p.getProperty("created"), System.currentTimeMillis());
        it.finished = lnum(p.getProperty("fin"), 0);
        it.saved = p.getProperty("saved", "");
        String sg = p.getProperty("segs", "");
        if (!sg.isEmpty()) {
            for (String one : sg.split(",")) {
                String[] a = one.split(":");
                if (a.length != 3) continue;
                Seg s = new Seg(Long.parseLong(a[0]), Long.parseLong(a[1]));
                s.pos = Math.max(s.start, Math.min(s.end, Long.parseLong(a[2])));
                it.segs.add(s);
            }
        }
        return it;
    }

    private static int num(String s, int d) { try { return Integer.parseInt(s.trim()); } catch (Throwable e) { return d; } }

    private static long lnum(String s, long d) { try { return Long.parseLong(s.trim()); } catch (Throwable e) { return d; } }

    // =====================================================================
    // commands from the app
    // =====================================================================

    /** A new download. It starts at once if fewer than maxActive run, else it waits in the queue. */
    Item add(String url, String origUrl, String ua, String referer, String sessionId, String name, String mime, int saveMode) {
        Item it = new Item();
        it.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1295), 36);
        it.url = url;
        it.origUrl = origUrl == null || origUrl.isEmpty() ? url : origUrl;
        it.referer = referer == null ? "" : referer;
        it.ua = ua == null || ua.isEmpty() ? UA_DEFAULT : ua;
        it.sessionId = sessionId == null ? "" : sessionId;
        it.name = name;
        it.mime = mime == null ? "" : mime;
        it.saveMode = saveMode;
        it.conn = Math.max(1, Math.min(MAX_CONN, defConn));
        it.created = System.currentTimeMillis();
        it.status = QUEUED;
        synchronized (this) { items.add(0, it); }
        saveState(it);
        env.changed(it, true);
        pump();
        return it;
    }

    /** A file the page made itself (blob / data). The app has already saved it: it is only listed here, as finished. */
    Item addSaved(String name, String mime, long size, String saved, String referer, String sessionId) {
        Item it = new Item();
        it.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1295), 36);
        it.referer = referer == null ? "" : referer;
        it.sessionId = sessionId == null ? "" : sessionId;
        it.name = name == null || name.isEmpty() ? "file" : name;
        it.mime = mime == null ? "" : mime;
        it.size = size;
        it.saved = saved == null ? "" : saved;
        it.created = System.currentTimeMillis();
        it.finished = it.created;
        it.status = DONE;
        synchronized (this) { items.add(0, it); }
        saveState(it);
        env.changed(it, true);
        return it;
    }

    synchronized void pump() {
        int act = jobs.size();
        for (Item it : items) {
            if (act >= maxActive) break;
            if (it.status == QUEUED && !jobs.containsKey(it.id)) { startJob(it); act++; }
        }
    }

    private void startJob(Item it) {
        final Job j = new Job(it);
        jobs.put(it.id, j);
        it.status = RUN;
        it.error = "";
        Thread t = new Thread(() -> runJob(j), "dm-job");
        t.setDaemon(true);
        t.start();
    }

    synchronized void pause(Item it) {
        Job j = jobs.get(it.id);
        if (j != null) {
            j.userStop = true;
            j.abort();
        }
        if (it.status == RUN || it.status == QUEUED || it.status == SAVING && j == null) {
            it.status = PAUSED;
            it.error = "";
        }
        env.changed(it, true);
    }

    synchronized void pauseAll() {
        for (Item it : new ArrayList<>(items)) if (it.status == RUN || it.status == QUEUED) pause(it);
    }

    /** Resume / retry a paused, failed or link-less item. */
    synchronized void resume(Item it) {
        if (it.status == PAUSED || it.status == FAILED || it.status == LINK) {
            it.status = QUEUED;
            it.error = "";
            saveState(it);
            env.changed(it, true);
            pump();
        }
    }

    /** Start again from byte 0 (the old part file is thrown away). */
    synchronized void restart(Item it) {
        pause(it);
        synchronized (it.lock) { it.segs.clear(); }
        it.size = -1;
        it.ranges = false;
        it.etag = "";
        it.lastMod = "";
        partFile(it).delete();
        it.status = QUEUED;
        it.error = "";
        saveState(it);
        env.changed(it, true);
        pump();
    }

    synchronized void remove(Item it, boolean withFile) {
        Job j = jobs.get(it.id);
        if (j != null) { j.userStop = true; j.abort(); }
        items.remove(it);
        stateFile(it).delete();
        partFile(it).delete();
        if (withFile && it.status == DONE) { try { env.deleteSaved(it); } catch (Throwable ignored) { } }
        env.changed(it, true);
    }

    void setConn(Item it, int n) {
        it.conn = Math.max(1, Math.min(MAX_CONN, n));
        saveState(it);
        env.changed(it, true);
    }

    /** Gives the item a new link (smart resume) and queues it. The caller has checked the file with probe(). */
    synchronized void setLink(Item it, Info info, String newOrigUrl, String ua, String referer) { setLink(it, info, newOrigUrl, ua, referer, null); }

    /** Same, and the item now uses the login of [sessionId] (the session the new link came from). */
    synchronized void setLink(Item it, Info info, String newOrigUrl, String ua, String referer, String sessionId) {
        if (sessionId != null && !sessionId.isEmpty()) it.sessionId = sessionId;
        it.url = info.finalUrl.isEmpty() ? newOrigUrl : info.finalUrl;
        it.origUrl = newOrigUrl;
        if (ua != null && !ua.isEmpty()) it.ua = ua;
        if (referer != null && !referer.isEmpty()) it.referer = referer;
        if (!info.etag.isEmpty() || !info.lastMod.isEmpty()) { it.etag = info.etag; it.lastMod = info.lastMod; }
        if (info.ranges) it.ranges = true;
        if (it.size < 0 && info.size > 0) it.size = info.size;
        it.status = QUEUED;
        it.error = "";
        saveState(it);
        env.changed(it, true);
        pump();
    }

    // =====================================================================
    // looking at a link
    // =====================================================================

    /** Asks the server about a link without downloading it (a request for the first byte). Throws when the link does not work. */
    Info probe(String url, String ua, String referer) throws IOException { return probe(url, ua, referer, ""); }

    /** Same, with the login of one session: every session has its own cookies, so a link of a logged-in site only works with the right one. */
    Info probe(String url, String ua, String referer, String sessionId) throws IOException {
        Item tmp = new Item();
        tmp.id = "probe";
        tmp.url = url;
        tmp.ua = ua == null || ua.isEmpty() ? UA_DEFAULT : ua;
        tmp.referer = referer == null ? "" : referer;
        tmp.sessionId = sessionId == null ? "" : sessionId;
        Conn c = connect(null, tmp, url, 0, -1, true, false);
        try {
            checkStatus(c);
            Info i = new Info();
            i.finalUrl = c.finalUrl;
            if (c.code == 206) { i.ranges = true; i.size = c.crTotal; }
            else { i.size = c.clen; i.ranges = c.acceptBytes; }
            i.etag = c.etag;
            i.lastMod = c.lm;
            i.mime = c.ctype;
            i.disp = c.disp;
            return i;
        } finally { c.close(); }
    }

    // =====================================================================
    // one download
    // =====================================================================

    private void runJob(Job j) {
        final Item it = j.it;
        int result = FAILED;
        String err = "";
        try {
            boolean allDone = prepare(j);
            if (!j.userStop && !allDone) work(j);
            if (!j.userStop) {          // (a stop caused by an error is handled here too: j.fatal says why)
                if (j.fatal != null) { result = j.fatalStatus; err = j.fatal; }
                else if (unfinished(it) == 0) { complete(j); result = DONE; }
                else { result = FAILED; err = j.lastError.isEmpty() ? "Stopped" : j.lastError; }
            }
        } catch (LinkGone e) {
            result = LINK;
            err = refusedText(e.getMessage());
        } catch (Changed e) {
            result = FAILED;
            err = e.getMessage();
        } catch (Throwable e) {
            result = FAILED;
            err = e.getMessage() == null ? e.toString() : e.getMessage();
        } finally {
            closeFile(j);
            synchronized (it.lock) { for (Seg s : it.segs) { if (s.pre != null) s.pre.close(); s.pre = null; } }
            synchronized (this) {
                jobs.remove(it.id);
                if (it.status == RUN || it.status == SAVING) {   // the user may have paused / queued it again meanwhile
                    if (j.userStop) { it.status = PAUSED; it.error = ""; }
                    else { it.status = result; it.error = result == DONE ? "" : err; }
                    if (it.status == DONE) it.finished = System.currentTimeMillis();
                }
            }
            it.speed = 0;
            it.live = 0;
            saveState(it);
            env.changed(it, true);
            pump();
        }
    }

    private void closeFile(Job j) {
        try { if (j.ch != null) j.ch.close(); } catch (Throwable ignored) { }
        try { if (j.raf != null) j.raf.close(); } catch (Throwable ignored) { }
        j.ch = null;
        j.raf = null;
    }

    private long unfinished(Item it) {
        long n = 0;
        synchronized (it.lock) { for (Seg s : it.segs) if (s.pos < s.end) n++; }
        return n;
    }

    /** First request: finds out size / resume support, cuts the file into parts, or checks that the old parts can go on. Returns true when everything was already downloaded. */
    private boolean prepare(Job j) throws IOException {
        final Item it = j.it;
        File part = partFile(it);
        boolean have;
        synchronized (it.lock) { have = it.size >= 0 && !it.segs.isEmpty() && part.exists() && part.length() == it.size; }
        if (have && unfinished(it) == 0) return true;      // everything is there, only the saving is left
        boolean fresh = !have || !it.ranges;               // a download that cannot be continued starts again
        if (fresh) {
            synchronized (it.lock) { it.segs.clear(); }
            part.delete();
            freshStart(j, part);
            return false;
        }
        j.raf = new RandomAccessFile(part, "rw");
        j.ch = j.raf.getChannel();
        Seg first = firstUnfinished(it);
        Conn c;
        try {
            c = openResume(j, first);
        } catch (LinkGone e) {
            if (!refreshLink(j)) throw e;
            c = openResume(j, first);
        }
        first.pre = c;
        j.target = Math.max(1, Math.min(it.conn, MAX_CONN));
        return false;
    }

    private Seg firstUnfinished(Item it) {
        synchronized (it.lock) { for (Seg s : it.segs) if (s.pos < s.end) return s; }
        return null;
    }

    private Conn openResume(Job j, Seg first) throws IOException {
        Item it = j.it;
        Conn c = connect(j, it, it.url, first.pos, first.end - 1, true, true);
        try {
            checkStatus(c);
            validate(it, c, first.pos, true);
        } catch (IOException e) { c.close(); throw e; }
        return c;
    }

    private void freshStart(Job j, File part) throws IOException {
        final Item it = j.it;
        Conn c = null;
        if (it.viaPage) c = openViaPage(j, "this file needed the page before");     // the plain connection was refused before: do not ask it again
        if (c == null) {
            c = connect(j, it, it.url, 0, -1, true, false);
            if (isRefusal(c.code)) c = recoverFirst(j, c);                         // a second try, then the page; or LinkGone
        }
        try {
            if (c.code == 416) {                       // nothing to send: an empty file
                c.close();
                it.size = 0;
                it.ranges = false;
                try (RandomAccessFile r = new RandomAccessFile(part, "rw")) { r.setLength(0); }
                return;
            }
            checkStatus(c);
            long total;
            boolean rng;
            if (c.code == 206) {
                if (c.crStart != 0) throw new IOException("The server answered with the wrong part");
                total = c.crTotal;
                rng = true;
            } else {
                total = c.clen;
                rng = false;
                if (c.acceptBytes && total > 1) {       // "200" to a range request: some servers still do parts. Ask for the last byte to know.
                    Conn t = null;
                    try {
                        t = connect(j, it, c.finalUrl, total - 1, -1, true, false);
                        rng = t.code == 206 && t.crStart == total - 1;
                    } catch (IOException ignored) {
                        rng = false;
                    } finally { if (t != null) t.close(); }
                }
            }
            it.etag = c.etag;
            it.lastMod = c.lm;
            it.size = total;
            it.ranges = rng && total > 0;
            if (!c.finalUrl.isEmpty()) it.url = c.finalUrl;
            if (total > 0) {
                long free = dir.getUsableSpace();
                if (free > 0 && free < total + 20L * 1024 * 1024) throw new IOException("Not enough free space (" + fmtSize(total) + " needed, " + fmtSize(free) + " free)");
            }
            j.raf = new RandomAccessFile(part, "rw");
            j.ch = j.raf.getChannel();
            if (total > 0) j.raf.setLength(total);
            synchronized (it.lock) {
                if (it.ranges) {
                    int n = (int) Math.max(1, Math.min(Math.min(it.conn, MAX_CONN), total / MIN_PART));
                    long chunk = total / n;
                    for (int i = 0; i < n; i++) {
                        long a = i * chunk;
                        long b = i == n - 1 ? total : a + chunk;
                        it.segs.add(new Seg(a, b));
                    }
                    j.target = n;
                } else {
                    it.segs.add(new Seg(0, total > 0 ? total : Long.MAX_VALUE));
                    j.target = 1;
                }
                it.segs.get(0).pre = c;
            }
            saveState(it);
            env.changed(it, true);
        } catch (IOException e) { c.close(); throw e; }
    }

    private void work(Job j) throws IOException {
        final Item it = j.it;
        if (j.ch == null) {
            j.raf = new RandomAccessFile(partFile(it), "rw");
            j.ch = j.raf.getChannel();
        }
        long lastSave = System.currentTimeMillis();
        long lastTick = lastSave, lastBytes = 0;
        double sp = 0;
        int spawned = 0;
        int open;
        synchronized (it.lock) { open = 0; for (Seg s : it.segs) if (s.pos < s.end) open++; }
        int first = Math.max(1, Math.min(j.target, Math.max(open, 1)));
        for (int i = 0; i < first; i++) { spawn(j); spawned++; }
        while (true) {
            try { Thread.sleep(250); } catch (InterruptedException e) { j.abort(); }
            long now = System.currentTimeMillis();
            it.live = j.alive.get();
            if (now - lastTick >= 1000) {
                long b = j.bytes.get();
                double inst = (b - lastBytes) * 1000.0 / (now - lastTick);
                sp = sp == 0 ? inst : sp * 0.6 + inst * 0.4;
                it.speed = (long) sp;
                lastBytes = b;
                lastTick = now;
                env.changed(it, false);
            }
            if (now - lastSave >= 2000) {
                saveProgress(j);
                lastSave = now;
            }
            int a = j.alive.get();
            if (j.stop) {
                long t0 = System.currentTimeMillis();
                while (j.alive.get() > 0 && System.currentTimeMillis() - t0 < 5000) { try { Thread.sleep(50); } catch (InterruptedException ignored) { } }
                break;
            }
            long unf = unfinished(it);
            if (a == 0) {
                if (unf == 0) break;
                if (j.fatal != null) break;
                if (spawned < 200) { spawn(j); spawned++; continue; }   // a part was let go by a connection that gave up: somebody takes it
                j.fatal = j.lastError.isEmpty() ? "Stopped" : j.lastError;
                break;
            }
            if (a < j.target && hasUnowned(it)) { spawn(j); spawned++; }
        }
        saveProgress(j);
    }

    private void saveProgress(Job j) {
        try {
            if (j.ch != null && j.ch.isOpen()) j.ch.force(false);
        } catch (Throwable ignored) { }
        saveState(j.it);
    }

    private boolean hasUnowned(Item it) {
        synchronized (it.lock) { for (Seg s : it.segs) if (!s.owned && s.pos < s.end) return true; }
        return false;
    }

    private void spawn(final Job j) {
        j.alive.incrementAndGet();
        Thread t = new Thread(() -> {
            try { workerLoop(j); } finally { j.alive.decrementAndGet(); }
        }, "dm-w");
        t.setDaemon(true);
        t.start();
    }

    private void workerLoop(Job j) {
        while (!j.stop) {
            Seg s = acquire(j.it);
            if (s == null) return;
            boolean again = true;
            try {
                runSeg(j, s);
            } catch (Busy e) {
                j.lastError = e.getMessage();
                again = false;
            } catch (NoRanges | Changed e) {
                j.lastError = e.getMessage();
                if (j.fatal == null) { j.fatal = e.getMessage(); j.fatalStatus = FAILED; }
                j.abort();
                again = false;
            } catch (LinkGone e) {
                j.lastError = e.getMessage();
                if (j.fatal == null) { j.fatal = refusedText(e.getMessage()); j.fatalStatus = LINK; }
                j.abort();
                again = false;
            } catch (Throwable e) {
                j.lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                if (!j.stop && j.fatal == null) { j.fatal = j.lastError; j.fatalStatus = FAILED; }
                j.abort();
                again = false;
            } finally {
                release(j.it, s);
            }
            if (!again) return;
        }
    }

    /** Takes a part nobody works on, or else cuts the biggest running part in two and takes the second half. */
    private Seg acquire(Item it) {
        synchronized (it.lock) {
            for (Seg s : it.segs) if (!s.owned && s.pos < s.end) { s.owned = true; return s; }
            if (!it.ranges) return null;
            Seg best = null;
            long bestRem = 0;
            for (Seg s : it.segs) {
                if (!s.owned) continue;
                long rem = s.end - s.pos;
                if (rem > bestRem) { best = s; bestRem = rem; }
            }
            if (best == null || bestRem < 2 * MIN_SPLIT || best.end == Long.MAX_VALUE) return null;
            long mid = best.pos + bestRem / 2;
            Seg n = new Seg(mid, best.end);
            n.owned = true;
            best.end = mid;
            it.segs.add(it.segs.indexOf(best) + 1, n);
            return n;
        }
    }

    private void release(Item it, Seg s) {
        synchronized (it.lock) {
            s.owned = false;
            s.pre = null;
            for (int i = 0; i + 1 < it.segs.size(); ) {   // glue finished neighbours together: the list stays short
                Seg a = it.segs.get(i), b = it.segs.get(i + 1);
                if (!a.owned && !b.owned && a.pos >= a.end && b.pos >= b.end && a.end == b.start) {
                    a.end = b.end;
                    a.pos = a.end;
                    it.segs.remove(i + 1);
                } else i++;
            }
        }
    }

    private void sleepStop(Job j, long ms) {
        long t0 = System.currentTimeMillis();
        while (!j.stop && System.currentTimeMillis() - t0 < ms) {
            try { Thread.sleep(Math.min(200, ms)); } catch (InterruptedException ignored) { }
        }
    }

    private void runSeg(Job j, Seg s) throws IOException {
        final Item it = j.it;
        int fails = 0, busy = 0;
        while (!j.stop) {
            if (s.pos >= s.end) return;
            long before = s.pos;
            int gen = j.linkGen;
            Conn c = s.pre;
            s.pre = null;
            try {
                if (c == null) {
                    long from;
                    if (it.ranges) from = s.pos;
                    else { s.pos = 0; from = 0; }
                    c = connect(j, it, it.url, from, it.ranges ? s.end - 1 : -1, it.ranges, it.ranges && from > 0);
                    checkStatus(c);
                    validate(it, c, from, false);
                }
                pumpData(j, s, c);
                return;
            } catch (LinkGone e) {
                if (c != null) c.close();
                if (j.alive.get() > 1 && System.currentTimeMillis() - j.lastProgress < 8000) {
                    reduceTarget(j);       // the other connections still work: the server limits connections, the link is fine
                    throw new Busy("The server refuses more connections");
                }
                if (!handleExpired(j, gen)) throw e;
            } catch (Busy e) {
                if (c != null) c.close();
                if (j.alive.get() > 1) { reduceTarget(j); throw e; }
                if (++busy > 6) throw new IOException(e.getMessage());
                sleepStop(j, 3000L * busy);
            } catch (NoRanges | Changed e) {
                if (c != null) c.close();
                throw e;
            } catch (IOException e) {
                if (c != null) c.close();
                if (j.stop) return;
                if (it.viaPage) throw e;      // the page's stream cannot be opened again from the middle
                j.lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                if (s.pos > before) fails = 0;
                if (++fails > MAX_FAILS) throw e;
                sleepStop(j, Math.min(30000L, 1000L << Math.min(fails, 5)));
            } finally {
                if (c != null) c.close();
            }
        }
    }

    private void reduceTarget(Job j) {
        long now = System.currentTimeMillis();
        if (now - j.reducedAt < 5000) return;
        j.reducedAt = now;
        j.target = Math.max(1, j.target / 2);
    }

    private boolean handleExpired(Job j, int gen) {
        synchronized (j.refreshLock) {
            if (j.linkGen != gen) return true;            // another connection already got a fresh link
            if (refreshLink(j)) { j.linkGen++; return true; }
            return false;
        }
    }

    /** Asks the original link again: it often redirects to a new signed address. */
    private boolean refreshLink(Job j) {
        Item it = j.it;
        String o = it.origUrl;
        if (o == null || o.isEmpty()) return false;
        Seg f = firstUnfinished(it);
        long from = f == null ? 0 : f.pos;
        try {
            Conn c = connect(j, it, o, from, -1, true, from > 0);
            try {
                checkStatus(c);
                validate(it, c, from, true);
                it.url = c.finalUrl.isEmpty() ? o : c.finalUrl;
                env.log("dm: link refreshed for " + it.name);
                return true;
            } finally { c.close(); }
        } catch (IOException e) {
            env.log("dm: link refresh failed: " + e.getMessage());
            return false;
        }
    }

    private void pumpData(Job j, Seg s, Conn c) throws IOException {
        byte[] buf = new byte[BUF];
        InputStream in = c.in;
        FileChannel ch = j.ch;
        while (!j.stop) {
            long rem = s.end - s.pos;
            if (rem <= 0) return;
            int want = (int) Math.min(buf.length, rem);
            int n = in.read(buf, 0, want);
            if (n < 0) {
                if (s.end == Long.MAX_VALUE) { s.end = s.pos; return; }   // size unknown: the end of the stream is the end of the file
                if (s.pos < s.end) throw new IOException("The connection closed early");
                return;
            }
            long lim = s.end - s.pos;                                      // the end may have been cut while we were reading
            int w = (int) Math.min(n, lim);
            if (w <= 0) return;
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, w);
            long at = s.pos;
            while (bb.hasRemaining()) at += ch.write(bb, at);
            s.pos += w;
            j.bytes.addAndGet(w);
            j.lastProgress = System.currentTimeMillis();
            if (w < n) return;
        }
    }

    private void complete(Job j) throws IOException {
        final Item it = j.it;
        if (j.ch != null) { try { j.ch.force(true); } catch (Throwable ignored) { } }
        closeFile(j);
        File part = partFile(it);
        if (it.size < 0) {
            long d = 0;
            synchronized (it.lock) { for (Seg s : it.segs) d += Math.max(0, s.pos - s.start); }
            it.size = d;
        }
        if (!part.exists() && it.size == 0) { try { new FileOutputStream(part).close(); } catch (Throwable ignored) { } }
        if (part.length() != it.size) throw new IOException("The file has the wrong size (" + part.length() + " of " + it.size + " bytes)");
        it.status = SAVING;
        it.speed = 0;
        env.changed(it, true);
        try {
            it.saved = env.publish(it, part);
        } catch (IOException e) {
            throw new IOException("Could not save to Downloads: " + e.getMessage());
        }
        part.delete();
        it.finished = System.currentTimeMillis();
        it.status = DONE;
    }

    // =====================================================================
    // HTTP
    // =====================================================================

    // ---------------------------------------------------------------------
    // a refused link: what the server said, a second try, and the page route
    // ---------------------------------------------------------------------

    /** Statuses that mean "this request is not accepted" (the engine used to call all of them "link expired"). */
    static boolean isRefusal(int code) { return code == 400 || code == 401 || code == 403 || code == 404 || code == 410; }

    /** The text of an item that ended in status LINK. 401 / 403 = the site refuses this client; the others = the link is really gone. */
    static String refusedText(String d) {
        if (d == null) d = "";
        if (d.startsWith("HTTP 401") || d.startsWith("HTTP 403"))
            return "The site refused the manager (" + d + "). The page may still be allowed: tap \"New link\", then tap the download on the page.";
        return "The link has expired (" + d + "). Get a new link from the page.";
    }

    private static String clip(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }

    private static String oneLine(String s) {
        StringBuilder b = new StringBuilder();
        boolean sp = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) { sp = b.length() > 0; continue; }
            if (sp) { b.append(' '); sp = false; }
            b.append(ch == '"' ? '\'' : ch);
        }
        return b.toString();
    }

    /** A few words of a refused answer (the title of a check page, or the "message" of a JSON error). Reads at most 2 KB. */
    private static String errorBody(Conn c) {
        try {
            InputStream es = c.h == null ? null : c.h.getErrorStream();
            if (es == null) return "";
            byte[] buf = new byte[2048];
            int n = 0, r;
            while (n < buf.length && (r = es.read(buf, n, buf.length - n)) > 0) n += r;
            String t = new String(buf, 0, n, StandardCharsets.UTF_8);
            String lo = t.toLowerCase(Locale.ROOT);
            int a = lo.indexOf("<title>");
            if (a >= 0) {
                int e = lo.indexOf("</title>", a);
                if (e > a) return clip(oneLine(t.substring(a + 7, e)), 60);
            }
            int m = t.indexOf("\"message\"");
            if (m >= 0) {
                int colon = t.indexOf(':', m);
                int q1 = colon < 0 ? -1 : t.indexOf('"', colon + 1);
                int q2 = q1 < 0 ? -1 : t.indexOf('"', q1 + 1);
                if (q2 > q1) return clip(oneLine(t.substring(q1 + 1, q2)), 80);
            }
            return t.trim().startsWith("<") ? "" : clip(oneLine(t), 60);
        } catch (Throwable e) { return ""; }
    }

    /** One line about a refused answer, for the log and for the message: the status, who answered, and a few words of the page. */
    private static String describe(Conn c) {
        StringBuilder b = new StringBuilder("HTTP ").append(c.code);
        try {
            HttpURLConnection h = c.h;
            if (h != null) {
                String sv = h.getHeaderField("Server");
                if (sv != null && !sv.isEmpty()) b.append(", server ").append(clip(sv, 24));
                String mit = h.getHeaderField("cf-mitigated");
                if (mit != null && !mit.isEmpty()) b.append(", cf-mitigated ").append(clip(mit, 16));
                else if (h.getHeaderField("CF-RAY") != null) b.append(", via Cloudflare");
            }
            if (c.ctype != null && !c.ctype.isEmpty()) b.append(", ").append(clip(c.ctype.split(";")[0].trim(), 40));
            String body = errorBody(c);
            if (!body.isEmpty()) b.append(", \"").append(body).append('"');
        } catch (Throwable ignored) { }
        return b.toString();
    }

    /** True when the link is on the same site as the page it came from (only then can that page fetch it). */
    private static boolean sameSite(Item it) {
        try {
            if (it.referer == null || it.referer.isEmpty() || it.url == null || it.url.isEmpty()) return false;
            String a = new URL(it.referer).getHost(), b = new URL(it.url).getHost();
            if (a == null || b == null) return false;
            a = a.toLowerCase(Locale.ROOT);
            b = b.toLowerCase(Locale.ROOT);
            if (a.startsWith("www.")) a = a.substring(4);
            if (b.startsWith("www.")) b = b.substring(4);
            return a.equals(b);
        } catch (Throwable e) { return false; }
    }

    /** The headers a browser sends when it follows a download link (some sites refuse a request that lacks them). */
    private static void addBrowserHeaders(HttpURLConnection h, String url, Item it) {
        h.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
        String lt = Locale.getDefault().toLanguageTag();
        if (lt == null || lt.isEmpty() || lt.equals("und")) lt = "en-US";
        h.setRequestProperty("Accept-Language", lt + ",en;q=0.8");
        h.setRequestProperty("Upgrade-Insecure-Requests", "1");
        String site = "none";
        try {
            if (it.referer != null && !it.referer.isEmpty())
                site = new URL(it.referer).getHost().equalsIgnoreCase(new URL(url).getHost()) ? "same-origin" : "cross-site";
        } catch (Throwable ignored) { }
        h.setRequestProperty("Sec-Fetch-Site", site);
        h.setRequestProperty("Sec-Fetch-Mode", "navigate");
        h.setRequestProperty("Sec-Fetch-User", "?1");
        h.setRequestProperty("Sec-Fetch-Dest", "document");
    }

    /**
     * The very first request of a new download was refused (400 / 401 / 403 / 404 / 410). Before the item gives up:
     * (1) 400 / 403 only: the same request the way a browser sends it (no Range header, browser headers);
     * (2) the page itself fetches the link (browser network stack and login). Returns an open answer, or throws LinkGone.
     */
    private Conn recoverFirst(Job j, Conn refused) throws IOException {
        final Item it = j.it;
        String why = describe(refused);           // reads the refused answer, so before close()
        refused.close();
        env.log("dm: first request refused: " + why);
        if (refused.code == 400 || refused.code == 403) {
            try {
                it.browserish = true;
                Conn c2 = connect(j, it, it.url, 0, -1, false, false);
                if (c2.code == 200 || c2.code == 206) {
                    env.log("dm: the second try (browser headers, no Range) was accepted");
                    return c2;
                }
                env.log("dm: second try refused too: " + describe(c2));
                c2.close();
            } catch (IOException e) { env.log("dm: second try failed: " + e.getMessage()); }
            it.browserish = false;
        }
        Conn p = openViaPage(j, why);
        if (p != null) return p;
        throw new LinkGone(why);
    }

    /** Asks the page to fetch the item's link (see PageSink). Returns the answer as an open connection, or null (the reason is in the log). */
    private Conn openViaPage(Job j, String why) {
        final Item it = j.it;
        if (j.stop || j.pageTried) return null;
        j.pageTried = true;
        if (!sameSite(it)) { env.log("dm: no page route: the link is not on the page's site"); return null; }
        PageSink sink = new PageSink();
        j.page = sink;
        boolean asked;
        try { asked = env.pageFetch(it, it.url, sink); } catch (Throwable e) { asked = false; }
        if (!asked) { env.log("dm: no page route: that page is not open"); sink.close(); return null; }
        env.log("dm: trying through the page (" + why + ")");
        if (!sink.awaitStart(40000) || j.stop) { env.log("dm: the page did not answer"); sink.close(); return null; }
        if (sink.status < 200 || sink.status >= 300) {
            env.log("dm: the page got " + (sink.status == 0 ? "no answer" : "HTTP " + sink.status) + (sink.error.isEmpty() ? "" : " (" + clip(sink.error, 80) + ")"));
            sink.close();
            return null;
        }
        Conn c = new Conn();
        c.code = 200;
        c.finalUrl = it.url;
        c.clen = sink.len;
        c.ctype = sink.ctype;
        c.disp = sink.disp;
        c.in = sink;
        c.job = j;
        if (looksLikeWebPage(it, c)) { env.log("dm: the page route gave a web page, not the file"); sink.close(); return null; }
        it.viaPage = true;
        env.log("dm: through the page: " + it.name + (sink.len > 0 ? ", " + fmtSize(sink.len) : ", size not known"));
        return c;
    }

    /** Opens a request, following redirects by hand (with the cookies the browser has for every address on the way). */
    Conn connect(Job j, Item it, String url, long from, long to, boolean forceRange, boolean ifRange) throws IOException {
        String cur = url;
        StringBuilder jar = new StringBuilder();
        for (int hop = 0; hop < 10; hop++) {
            HttpURLConnection h = (HttpURLConnection) new URL(cur).openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setUseCaches(false);
            h.setRequestProperty("User-Agent", it.ua);
            h.setRequestProperty("Accept", "*/*");
            h.setRequestProperty("Accept-Encoding", "identity");
            if (it.browserish) addBrowserHeaders(h, cur, it);
            if (it.referer != null && !it.referer.isEmpty()) h.setRequestProperty("Referer", it.referer);
            String ck = null;
            try { ck = env.cookie(it, cur); } catch (Throwable ignored) { }
            String all = (ck == null ? "" : ck) + (jar.length() > 0 ? (ck == null || ck.isEmpty() ? "" : "; ") + jar : "");
            if (!all.isEmpty()) h.setRequestProperty("Cookie", all);
            if (forceRange || from > 0 || to >= 0) h.setRequestProperty("Range", "bytes=" + from + "-" + (to >= 0 ? String.valueOf(to) : ""));
            if (ifRange && from > 0) {
                String v = it.etag != null && !it.etag.isEmpty() && !it.etag.startsWith("W/") ? it.etag : it.lastMod;
                if (v != null && !v.isEmpty()) h.setRequestProperty("If-Range", v);
            }
            if (j != null) j.conns.add(h);
            int code;
            try {
                code = h.getResponseCode();
            } catch (IOException e) {
                if (j != null) j.conns.remove(h);
                try { h.disconnect(); } catch (Throwable ignored) { }
                throw e;
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = h.getHeaderField("Location");
                java.util.List<String> sc = h.getHeaderFields().get("Set-Cookie");
                if (sc != null) {
                    for (String one : sc) {
                        int semi = one.indexOf(';');
                        String nv = semi > 0 ? one.substring(0, semi) : one;
                        if (nv.indexOf('=') > 0) { if (jar.length() > 0) jar.append("; "); jar.append(nv.trim()); }
                    }
                }
                if (j != null) j.conns.remove(h);
                try { h.disconnect(); } catch (Throwable ignored) { }
                if (loc == null || loc.isEmpty()) throw new IOException("Redirect without an address");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            Conn c = new Conn();
            c.h = h;
            c.job = j;
            c.code = code;
            c.finalUrl = cur;
            c.ctype = nz(h.getHeaderField("Content-Type"));
            c.etag = nz(h.getHeaderField("ETag"));
            c.lm = nz(h.getHeaderField("Last-Modified"));
            c.disp = nz(h.getHeaderField("Content-Disposition"));
            c.clen = lnum(h.getHeaderField("Content-Length"), -1);
            String ar = h.getHeaderField("Accept-Ranges");
            c.acceptBytes = ar != null && ar.toLowerCase(Locale.ROOT).contains("bytes");
            String cr = h.getHeaderField("Content-Range");
            if (cr != null) parseRange(cr, c);
            if (code == 200 || code == 206) {
                try {
                    c.in = h.getInputStream();
                } catch (IOException e) { c.close(); throw e; }
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private static String nz(String s) { return s == null ? "" : s; }

    /** "bytes 100-199/1000" (the total may be "*"). */
    private static void parseRange(String cr, Conn c) {
        try {
            String s = cr.trim();
            if (s.toLowerCase(Locale.ROOT).startsWith("bytes")) s = s.substring(5).trim();
            int sl = s.indexOf('/');
            String rng = sl >= 0 ? s.substring(0, sl) : s;
            String tot = sl >= 0 ? s.substring(sl + 1).trim() : "*";
            int dash = rng.indexOf('-');
            if (dash > 0) {
                c.crStart = Long.parseLong(rng.substring(0, dash).trim());
                c.crEnd = Long.parseLong(rng.substring(dash + 1).trim());
            }
            c.crTotal = tot.equals("*") ? -1 : Long.parseLong(tot);
        } catch (Throwable ignored) { }
    }

    private void checkStatus(Conn c) throws IOException {
        int s = c.code;
        if (s == 200 || s == 206) return;
        if (isRefusal(s)) {
            String d = describe(c);                 // read before the connection is closed
            c.close();
            Job jb = c.job;
            if (jb == null || jb.refusedLogged++ < 3) env.log("dm: refused: " + d);
            throw new LinkGone(d);
        }
        c.close();
        if (s == 429 || s == 503) throw new Busy("HTTP " + s + " (the server is busy)");
        if (s == 416) throw new Changed("The file on the server changed (its size is different now). Restart the download.");
        throw new IOException("HTTP " + s);
    }

    /** The answer must really be the part (or the file) we ask for. */
    private void validate(Item it, Conn c, long from, boolean checkHtml) throws IOException {
        if (checkHtml && looksLikeWebPage(it, c)) { c.close(); throw new LinkGone("the link now gives a web page"); }
        if (c.code == 206) {
            if (c.crStart != from) { c.close(); throw new IOException("The server answered with the wrong part"); }
            if (it.size > 0 && c.crTotal > 0 && c.crTotal != it.size) { c.close(); throw new Changed("The file on the server changed (" + c.crTotal + " bytes now, " + it.size + " bytes before). Restart the download."); }
            return;
        }
        // 200: the whole file again
        if (from > 0) {
            c.close();
            throw new Changed("The server did not continue the old file (it changed, or it does not allow resume). Restart the download.");
        }
        if (it.size > 0 && c.clen > 0 && c.clen != it.size) { c.close(); throw new Changed("The file on the server changed (" + c.clen + " bytes now, " + it.size + " bytes before). Restart the download."); }
    }

    private static boolean looksLikeWebPage(Item it, Conn c) {
        String ct = c.ctype == null ? "" : c.ctype.toLowerCase(Locale.ROOT);
        if (!ct.startsWith("text/html") && !ct.startsWith("application/xhtml")) return false;
        String m = it.mime == null ? "" : it.mime.toLowerCase(Locale.ROOT);
        String n = it.name == null ? "" : it.name.toLowerCase(Locale.ROOT);
        return !(m.startsWith("text/html") || n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".xhtml"));
    }

    // =====================================================================
    // text helpers
    // =====================================================================

    static String fmtSize(long b) {
        if (b < 0) return "?";
        if (b < 1024) return b + " B";
        double v = b / 1024.0;
        String[] u = {"KB", "MB", "GB", "TB"};
        int k = 0;
        while (v >= 1024 && k < u.length - 1) { v /= 1024; k++; }
        return (v >= 100 ? String.format(Locale.US, "%.0f", v) : v >= 10 ? String.format(Locale.US, "%.1f", v) : String.format(Locale.US, "%.2f", v)) + " " + u[k];
    }

    static String fmtSpeed(long bps) { return fmtSize(bps) + "/s"; }

    static String fmtEta(long sec) {
        if (sec < 0) return "";
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s) : String.format(Locale.US, "%02d:%02d", m, s);
    }

    /** The same name without a " (1)" copy number and in lower case: used to find an unfinished download of the same file. */
    static String baseName(String n) {
        if (n == null) return "";
        String s = n.trim().toLowerCase(Locale.ROOT);
        int dot = s.lastIndexOf('.');
        String b = dot > 0 ? s.substring(0, dot) : s, e = dot > 0 ? s.substring(dot) : "";
        b = b.replaceAll("\\s*\\(\\d+\\)$", "");
        return b + e;
    }
}
