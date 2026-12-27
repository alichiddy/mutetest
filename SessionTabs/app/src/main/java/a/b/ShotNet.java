package a.b;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Second half of "Capture as HTML": shot.js gives the page as HTML with placeholders for every picture and font.
 * Here (on a background thread) each one is downloaded with the session's cookies (so pictures that need a login
 * still come), optionally made smaller, and written into the HTML as a data: address.
 */
final class ShotNet {
    private ShotNet() { }

    interface Cookies { String get(String url); }

    interface Prog {
        void msg(String s);
        boolean stop();
    }

    static final class Out {
        String html;
        int pictures, picturesFailed, fonts, fontsFailed;
        long picBytes, fontBytes;
    }

    private static final class Res {
        String url, kind;
        int w;
        boolean done;          // already inside the HTML (blob: pictures read by the page itself)
        String data;           // data: address once downloaded
        long size;
    }

    private static final class Got {
        byte[] b;
        String type;
        Got(byte[] b, String type) { this.b = b; this.type = type; }
    }

    static final int IMG_KEEP = 0, IMG_SMALL = 1, IMG_LINK = 2;
    private static final long MAX_IMG = 8L * 1024 * 1024;
    private static final long MAX_FONT = 2L * 1024 * 1024;
    private static final long BUDGET_IMG = 80L * 1024 * 1024;
    private static final long BUDGET_FONT = 8L * 1024 * 1024;

    static Out build(String html, JSONObject meta, int imgMode, boolean fonts, String ua, String page, Cookies ck, Prog pg) throws Exception {
        JSONArray ra = meta.getJSONArray("res");
        final ArrayList<Res> res = new ArrayList<>();
        for (int i = 0; i < ra.length(); i++) {
            JSONObject o = ra.getJSONObject(i);
            Res r = new Res();
            r.url = o.getString("u");
            r.kind = o.optString("k", "img");
            r.w = o.optInt("w", 0);
            r.done = "done".equals(o.optString("blob", ""));
            res.add(r);
        }

        // ---- fonts: faces the page could read itself + faces inside style sheets the page was not allowed to read
        ArrayList<String> faces = new ArrayList<>();
        if (fonts) {
            JSONArray fa = meta.optJSONArray("faces");
            if (fa != null) for (int i = 0; i < fa.length(); i++) faces.add(fa.getString(i));
            JSONArray sh = meta.optJSONArray("sheets");
            JSONArray ua2 = meta.optJSONArray("used");
            Set<String> used = new HashSet<>();
            if (ua2 != null) for (int i = 0; i < ua2.length(); i++) used.add(ua2.getString(i));
            String chars = meta.optString("chars", "");
            if (sh != null) {
                for (int i = 0; i < sh.length() && !pg.stop(); i++) {
                    String su = sh.getString(i);
                    pg.msg("Reading style sheet " + (i + 1) + "/" + sh.length());
                    try {
                        Got g = get(su, page, ua, "text/css,*/*;q=0.1", ck, 1500000L);
                        String css = new String(g.b, StandardCharsets.UTF_8);
                        for (String[] f : ShotPlan.faceBlocks(css, su, used, chars)) {
                            Res r = new Res();
                            r.url = f[1]; r.kind = "font";
                            res.add(r);
                            faces.add(ShotPlan.faceCss(f, "@@C" + (res.size() - 1) + "@@"));
                        }
                    } catch (Exception e) {
                        Dbg.d("capture: style sheet failed " + Dbg.url(su) + " " + e);
                    }
                }
            }
        }

        // ---- which downloads are really needed
        Set<Integer> need = new HashSet<>();
        ShotPlan.tokenIds(html, need);
        Set<Integer> faceIds = new HashSet<>();
        for (String f : faces) ShotPlan.tokenIds(f, faceIds);
        final ArrayList<Res> todo = new ArrayList<>();
        for (int id : need) {
            if (id >= res.size()) continue;
            Res r = res.get(id);
            if (r.done || "font".equals(r.kind)) continue;
            if (imgMode != IMG_LINK) todo.add(r);
        }
        for (int id : faceIds) {
            if (id >= res.size()) continue;
            Res r = res.get(id);
            if (!r.done) todo.add(r);
        }

        // ---- download (5 at a time)
        final Out out = new Out();
        final AtomicInteger finished = new AtomicInteger();
        final long[] spentImg = {0}, spentFont = {0};
        final int total = todo.size();
        final String fua = ua, fpage = page;
        final Cookies fck = ck;
        final int fmode = imgMode;
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            for (final Res r : todo) {
                pool.execute(() -> {
                    try {
                        if (pg.stop()) return;
                        boolean font = "font".equals(r.kind);
                        Got g = get(r.url, fpage, fua, font ? "*/*" : "image/avif,image/webp,image/apng,image/*,*/*;q=0.8", fck, font ? MAX_FONT : MAX_IMG);
                        String type = mimeOf(g, r.url, font);
                        g.type = type;
                        if (!font && fmode == IMG_SMALL) g = shrink(g, r.w);
                        synchronized (spentImg) {
                            long cap = font ? BUDGET_FONT : BUDGET_IMG;
                            long now = font ? spentFont[0] : spentImg[0];
                            if (now + g.b.length > cap) return;       // over budget: keep the online address instead
                            if (font) spentFont[0] += g.b.length; else spentImg[0] += g.b.length;
                        }
                        r.size = g.b.length;
                        r.data = "data:" + g.type + ";base64," + java.util.Base64.getEncoder().encodeToString(g.b);
                    } catch (Throwable e) {
                        Dbg.d("capture: download failed " + Dbg.url(r.url) + " " + e);
                    } finally {
                        int n = finished.incrementAndGet();
                        pg.msg("Embedding pictures and fonts " + n + "/" + total);
                    }
                });
            }
        } finally {
            pool.shutdown();
        }
        while (!pool.awaitTermination(300, TimeUnit.MILLISECONDS)) {
            if (pg.stop()) { pool.shutdownNow(); break; }
        }
        if (pg.stop()) throw new IOException("stopped");

        for (Res r : todo) {
            if ("font".equals(r.kind)) {
                if (r.data != null) { out.fonts++; out.fontBytes += r.size; } else out.fontsFailed++;
            } else {
                if (r.data != null) { out.pictures++; out.picBytes += r.size; } else out.picturesFailed++;
            }
        }

        // ---- write everything into the HTML
        pg.msg("Writing the HTML file");
        final ArrayList<Res> fres = res;
        ShotPlan.Rep rep = (kind, id) -> {
            if (id < 0 || id >= fres.size()) return "";
            Res r = fres.get(id);
            String v = r.data != null ? r.data : r.url;
            return kind == 'A' ? ShotPlan.attrEsc(v) : ShotPlan.cssUrlEsc(v);
        };
        StringBuilder fc = new StringBuilder();
        for (String f : faces) {
            Set<Integer> ids = new HashSet<>();
            ShotPlan.tokenIds(f, ids);
            boolean ok = true;
            for (int id : ids) if (id < res.size() && !res.get(id).done && res.get(id).data == null) ok = false;
            if (!ok) continue;                                    // a font that could not be downloaded is left out
            fc.append(ShotPlan.replaceTokens(f, rep)).append('\n');
        }
        String body = html.replace("@@FONTS@@", fonts ? fc.toString() : "");
        out.html = ShotPlan.replaceTokens(body, rep);
        return out;
    }

    // ------------------------------------------------------------------ download

    private static Got get(String url, String page, String ua, String accept, Cookies ck, long max) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            if (!cur.startsWith("http://") && !cur.startsWith("https://")) throw new IOException("not http");
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", accept);
                if (page != null && page.startsWith("http")) c.setRequestProperty("Referer", page);
                String cookie = null;
                try { cookie = ck == null ? null : ck.get(cur); } catch (Throwable ignored) { }
                if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new IOException("redirect without target");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code >= 400) throw new IOException("HTTP " + code);
                long len = c.getContentLengthLong();
                if (len > max) throw new IOException("too big");
                ByteArrayOutputStream bo = new ByteArrayOutputStream(len > 0 ? (int) len : 16384);
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    long tot = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        tot += n;
                        if (tot > max) throw new IOException("too big");
                        bo.write(buf, 0, n);
                    }
                }
                String t = c.getContentType();
                return new Got(bo.toByteArray(), t == null ? "" : t.split(";")[0].trim().toLowerCase(Locale.ROOT));
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    /** Servers often say application/octet-stream: look at the first bytes, then at the file name. */
    private static String mimeOf(Got g, String url, boolean font) {
        String t = g.type == null ? "" : g.type;
        byte[] b = g.b;
        if (b.length > 12) {
            if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
            if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return "image/jpeg";
            if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return "image/gif";
            if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
            if (b[0] == 'w' && b[1] == 'O' && b[2] == 'F' && b[3] == '2') return "font/woff2";
            if (b[0] == 'w' && b[1] == 'O' && b[2] == 'F' && b[3] == 'F') return "font/woff";
            if (b[0] == 'O' && b[1] == 'T' && b[2] == 'T' && b[3] == 'O') return "font/otf";
            if (b[0] == 0 && b[1] == 1 && b[2] == 0 && b[3] == 0) return "font/ttf";
            String head = new String(b, 0, Math.min(b.length, 200), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            if (head.contains("<svg")) return "image/svg+xml";
        }
        boolean weak = t.isEmpty() || t.startsWith("application/octet-stream") || t.startsWith("text/plain") || t.startsWith("binary/");
        if (!weak) return t;
        String u = url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q > 0) u = u.substring(0, q);
        if (u.endsWith(".png")) return "image/png";
        if (u.endsWith(".jpg") || u.endsWith(".jpeg")) return "image/jpeg";
        if (u.endsWith(".gif")) return "image/gif";
        if (u.endsWith(".webp")) return "image/webp";
        if (u.endsWith(".svg")) return "image/svg+xml";
        if (u.endsWith(".avif")) return "image/avif";
        if (u.endsWith(".woff2")) return "font/woff2";
        if (u.endsWith(".woff")) return "font/woff";
        if (u.endsWith(".otf")) return "font/otf";
        if (u.endsWith(".ttf")) return "font/ttf";
        return font ? "font/woff2" : "image/png";
    }

    /** "Embed pictures smaller": at most about twice the width they have on the page, JPEG 72 (PNG when it has see-through parts). */
    private static Got shrink(Got g, int cssW) {
        String t = g.type;
        if (!(t.equals("image/jpeg") || t.equals("image/png") || t.equals("image/webp"))) return g;
        try {
            BitmapFactory.Options bo = new BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(g.b, 0, g.b.length, bo);
            if (bo.outWidth <= 0 || bo.outHeight <= 0) return g;
            int target = cssW > 0 ? Math.min(1400, Math.max(80, cssW * 2)) : 1000;
            if (bo.outWidth <= target && g.b.length < 40000) return g;
            int sample = 1;
            while (bo.outWidth / (sample * 2) >= target) sample *= 2;
            bo.inJustDecodeBounds = false;
            bo.inSampleSize = sample;
            Bitmap bm = BitmapFactory.decodeByteArray(g.b, 0, g.b.length, bo);
            if (bm == null) return g;
            if (bm.getWidth() > target) {
                int hh = Math.max(1, (int) Math.round(bm.getHeight() * (double) target / bm.getWidth()));
                Bitmap sc = Bitmap.createScaledBitmap(bm, target, hh, true);
                if (sc != bm) bm.recycle();
                bm = sc;
            }
            boolean alpha = bm.hasAlpha() && !t.equals("image/jpeg");
            ByteArrayOutputStream o2 = new ByteArrayOutputStream();
            bm.compress(alpha ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 72, o2);
            bm.recycle();
            if (o2.size() > 0 && o2.size() < g.b.length) return new Got(o2.toByteArray(), alpha ? "image/png" : "image/jpeg");
        } catch (Throwable e) {
            Dbg.d("capture: shrink failed " + e);
        }
        return g;
    }

}
