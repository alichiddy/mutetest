package a.b;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Page menu > "Capture page as image / HTML...".
 *
 *  Image: the page (or the panel of it that scrolls, e.g. a chat) is scrolled from top to bottom, a real screenshot of
 *         every screen is taken (PixelCopy: exactly what you see, fonts and pictures included) and the parts are stitched.
 *         A very long page becomes several images, or one shrunk image: your choice.
 *  HTML:  assets/shot.js builds ONE self-contained .html file that looks like the page does now (no scripts, no passwords);
 *         ShotNet downloads the pictures and fonts (with the session cookies) and embeds them.
 *  "Both" makes the two from the same moment, shows both sizes, and sends / saves the one you pick (or the smaller).
 */
final class Shot {
    private Shot() { }

    private static final String[] FLOATS = {"smart", "hide", "keep"};
    private static final int[] SCALES = {100, 75, 50, 35};
    private static final int[] MAXLEN = {20000, 50000, 100000};
    private static final int[] WAITS = {150, 300, 800};
    private static final String[] FMT_NAME = {"PNG", "JPEG", "WebP"};

    private static String script;

    // =====================================================================
    // settings
    // =====================================================================

    static final class Opt {
        int what = 2;        // 0 image only, 1 HTML only, 2 both
        int area = 0;        // 0 whole page, 1 only what is on screen
        int fmt = 1;         // 0 PNG, 1 JPEG, 2 WebP
        int quality = 80;    // JPEG / WebP
        int scale = 0;       // index in SCALES
        int longMode = 0;    // 0 several images, 1 shrink into one
        int maxLen = 1;      // index in MAXLEN
        int floats = 0;      // 0 smart, 1 hide, 2 keep
        boolean crop = true; // capture only the scrolling panel
        int wait = 1;        // index in WAITS
        int himg = 0;        // 0 embed, 1 embed smaller, 2 links
        boolean hfonts = true;

        static Opt load(Context c) {
            SharedPreferences p = c.getSharedPreferences("shot", Context.MODE_PRIVATE);
            Opt o = new Opt();
            o.what = clamp(p.getInt("what", o.what), 0, 2);
            o.area = clamp(p.getInt("area", o.area), 0, 1);
            o.fmt = clamp(p.getInt("fmt", o.fmt), 0, 2);
            o.quality = clamp(p.getInt("quality", o.quality), 30, 100);
            o.scale = clamp(p.getInt("scale", o.scale), 0, SCALES.length - 1);
            o.longMode = clamp(p.getInt("longMode", o.longMode), 0, 1);
            o.maxLen = clamp(p.getInt("maxLen", o.maxLen), 0, MAXLEN.length - 1);
            o.floats = clamp(p.getInt("floats", o.floats), 0, 2);
            o.crop = p.getBoolean("crop", o.crop);
            o.wait = clamp(p.getInt("wait", o.wait), 0, WAITS.length - 1);
            o.himg = clamp(p.getInt("himg", o.himg), 0, 2);
            o.hfonts = p.getBoolean("hfonts", o.hfonts);
            return o;
        }

        void save(Context c) {
            c.getSharedPreferences("shot", Context.MODE_PRIVATE).edit()
                    .putInt("what", what).putInt("area", area).putInt("fmt", fmt).putInt("quality", quality)
                    .putInt("scale", scale).putInt("longMode", longMode).putInt("maxLen", maxLen).putInt("floats", floats)
                    .putBoolean("crop", crop).putInt("wait", wait).putInt("himg", himg).putBoolean("hfonts", hfonts).apply();
        }
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static int dp(Context c, int v) { return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f); }

    private static void toast(Context c, String m) { Toast.makeText(c, m, Toast.LENGTH_LONG).show(); }

    // =====================================================================
    // the options dialog
    // =====================================================================

    static void open(final Activity act, final WebView w, final CookieManager cm, final String sessionName) {
        if (w == null || w.getWidth() <= 0 || w.getHeight() <= 0) { toast(act, "Open a page first."); return; }
        String u = w.getUrl();
        if (u == null || u.isEmpty() || u.equals("about:blank")) { toast(act, "Open a page first."); return; }
        final Opt o = Opt.load(act);

        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 20), dp(act, 4), dp(act, 20), dp(act, 8));

        box.addView(heading(act, "Make"));
        final RadioGroup rgWhat = radios(act, box, new String[]{"Image only", "HTML file only",
                "Both: image and HTML, then compare the sizes and send the smaller one"}, o.what);
        box.addView(heading(act, "Area"));
        final RadioGroup rgArea = radios(act, box, new String[]{"Whole page (the app scrolls it for you)", "Only what is on the screen now"}, o.area);

        box.addView(heading(act, "IMAGE  -  format"));
        final RadioGroup rgFmt = radios(act, box, new String[]{"PNG  (sharpest, biggest file)", "JPEG  (small, good for photos and text)", "WebP  (smallest)"}, o.fmt);
        final TextView qLabel = new TextView(act);
        qLabel.setText("Quality (JPEG / WebP): " + o.quality);
        qLabel.setPadding(0, dp(act, 8), 0, 0);
        box.addView(qLabel);
        final SeekBar qBar = new SeekBar(act);
        qBar.setMax(70);
        qBar.setProgress(o.quality - 30);
        qBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { qLabel.setText("Quality (JPEG / WebP): " + (p + 30) + "   (PNG ignores this)"); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(qBar);
        box.addView(heading(act, "IMAGE  -  size"));
        final RadioGroup rgScale = radios(act, box, new String[]{"100%  (phone's real pixels, sharpest)", "75%", "50%", "35%  (tiny file)"}, o.scale);
        box.addView(heading(act, "IMAGE  -  when the page is very long"));
        final RadioGroup rgLong = radios(act, box, new String[]{"Split into several images (text stays readable)", "Shrink everything into one image"}, o.longMode);
        box.addView(heading(act, "IMAGE  -  longest page to capture"));
        final RadioGroup rgMax = radios(act, box, new String[]{"20,000 px", "50,000 px", "100,000 px"}, o.maxLen);
        box.addView(heading(act, "Floating bars (sticky header, chat box, cookie banner)"));
        final RadioGroup rgFloat = radios(act, box, new String[]{"Smart: top bar once at the top, bottom bar once at the end",
                "Hide them", "Keep them (they repeat in every part)"}, o.floats);
        final CheckBox cbCrop = new CheckBox(act);
        cbCrop.setText("When the page scrolls inside a panel (like a chat), capture only that panel");
        cbCrop.setChecked(o.crop);
        box.addView(cbCrop);
        box.addView(heading(act, "Wait after each scroll (slow pages that load pictures late)"));
        final RadioGroup rgWait = radios(act, box, new String[]{"Fast", "Normal", "Slow"}, o.wait);

        box.addView(heading(act, "HTML  -  pictures inside the file"));
        final RadioGroup rgImg = radios(act, box, new String[]{"Embed them as they are (works offline, same look)",
                "Embed them smaller (compressed, lighter file)", "Do not embed (links only: smallest, needs internet)"}, o.himg);
        final CheckBox cbFonts = new CheckBox(act);
        cbFonts.setText("Embed the page's web fonts (same look, bigger file)");
        cbFonts.setChecked(o.hfonts);
        box.addView(cbFonts);

        final TextView note = new TextView(act);
        note.setText("The HTML has no scripts, no hidden fields and never your passwords. It does contain everything you can read on the page, "
                + "like the image does.");
        note.setTextSize(12f);
        note.setPadding(0, dp(act, 12), 0, 0);
        box.addView(note);

        new Dlg(act).setTitle("Capture this page").setView(Ui.scroll(act, box))
                .setPositiveButton("Capture", (d, i) -> {
                    o.what = idx(rgWhat); o.area = idx(rgArea); o.fmt = idx(rgFmt); o.quality = qBar.getProgress() + 30;
                    o.scale = idx(rgScale); o.longMode = idx(rgLong); o.maxLen = idx(rgMax); o.floats = idx(rgFloat);
                    o.crop = cbCrop.isChecked(); o.wait = idx(rgWait); o.himg = idx(rgImg); o.hfonts = cbFonts.isChecked();
                    o.save(act);
                    new Run(act, w, cm, sessionName, o).start();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static TextView heading(Context c, String t) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(13f);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setTextColor(Color.parseColor("#555555"));
        v.setPadding(0, dp(c, 14), 0, dp(c, 2));
        return v;
    }

    private static RadioGroup radios(Context c, LinearLayout into, String[] labels, int sel) {
        RadioGroup g = new RadioGroup(c);
        g.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            RadioButton b = new RadioButton(c);
            b.setId(View.generateViewId());
            b.setText(labels[i]);
            g.addView(b);
            if (i == sel) b.setChecked(true);
        }
        into.addView(g);
        return g;
    }

    private static int idx(RadioGroup g) {
        View v = g.findViewById(g.getCheckedRadioButtonId());
        int i = v == null ? 0 : g.indexOfChild(v);
        return i < 0 ? 0 : i;
    }

    // =====================================================================
    // one capture
    // =====================================================================

    private static String script(Context c) {
        if (script != null) return script;
        try (InputStream in = c.getAssets().open("shot.js")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            script = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            Dbg.d("capture: shot.js missing " + e);
        }
        return script;
    }

    private static JSONObject obj(String r) {
        if (r == null || r.length() < 2 || r.equals("null")) return null;
        try { return new JSONObject(r); } catch (Throwable e) { return null; }
    }

    private static String unq(String r) {
        if (r == null || r.equals("null")) return "";
        try { return new JSONArray("[" + r + "]").getString(0); } catch (Throwable e) { return ""; }
    }

    private interface BmpCb { void ok(Bitmap b); }

    private static final class Run {
        final Activity act;
        final WebView w;
        final CookieManager cm;
        final String name;
        final Opt o;
        final Handler h = new Handler(Looper.getMainLooper());

        volatile boolean cancelled, failed;
        AlertDialog prog;
        TextView progMsg;
        ProgressBar progBar;
        File dir;
        String base;
        boolean sbWas;

        // image
        final List<File> imgs = Collections.synchronizedList(new ArrayList<File>());
        final Map<Integer, Bitmap> open = new HashMap<>();
        ExecutorService enc;
        ShotPlan plan;
        Paint paint;
        Bitmap.CompressFormat cf;
        String ext = ".jpg", imgMime = "image/jpeg";
        double ppc, stepCss, totalCss, realTotal, curY, prevSt = -1;
        int rl, rt, rr, rb, sliceN, maxBot, flushedUpTo, imgW, imgH;
        long imgBytes;
        String imgNote = "";

        // html
        File htmlFile;
        long htmlBytes;
        String htmlNote = "";

        Run(Activity act, WebView w, CookieManager cm, String name, Opt o) {
            this.act = act; this.w = w; this.cm = cm; this.name = name; this.o = o;
        }

        boolean alive() {
            return !cancelled && !failed && !act.isFinishing() && !act.isDestroyed();
        }

        void start() {
            dir = new File(act.getCacheDir(), "shots");
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete();
            dir.mkdirs();
            base = baseName();
            sbWas = w.isVerticalScrollBarEnabled();
            showProgress();
            Dbg.d("capture: start what=" + o.what + " area=" + o.area + " fmt=" + o.fmt + " scale=" + SCALES[o.scale] + " page=" + Dbg.url(w.getUrl()));
            if (o.what == 1) snapHtml(); else shotImage();
        }

        String baseName() {
            String t = w.getTitle();
            String host = "";
            try { host = Uri.parse(w.getUrl()).getHost(); } catch (Throwable ignored) { }
            String b = t != null && !t.trim().isEmpty() ? t.trim() : (host == null || host.isEmpty() ? "page" : host);
            b = b.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
            if (b.length() > 50) b = b.substring(0, 50).trim();
            if (b.isEmpty()) b = "page";
            return b + " - " + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        }

        // ---------------- progress ----------------

        void showProgress() {
            LinearLayout l = new LinearLayout(act);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setPadding(dp(act, 20), dp(act, 12), dp(act, 20), dp(act, 4));
            progMsg = new TextView(act);
            progMsg.setText("Starting...");
            l.addView(progMsg);
            progBar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
            progBar.setIndeterminate(true);
            l.addView(progBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView hint = new TextView(act);
            hint.setText("Do not touch the screen while the page scrolls.");
            hint.setTextSize(12f);
            hint.setPadding(0, dp(act, 10), 0, 0);
            l.addView(hint);
            prog = new AlertDialog.Builder(act).setTitle("Capturing the page").setView(l).setCancelable(false)
                    .setNegativeButton("Cancel", (d, i) -> cancel()).create();
            prog.show();
        }

        void setMsg(String m) {
            if (progMsg != null) progMsg.setText(m);
        }

        void setBar(int done, int total) {
            if (progBar == null) return;
            if (total <= 0) { progBar.setIndeterminate(true); return; }
            progBar.setIndeterminate(false);
            progBar.setMax(total);
            progBar.setProgress(Math.min(done, total));
        }

        void closeProgress() {
            try { if (prog != null && prog.isShowing()) prog.dismiss(); } catch (Throwable ignored) { }
            prog = null;
        }

        void restorePage() {
            try { w.setVerticalScrollBarEnabled(sbWas); } catch (Throwable ignored) { }
            try { w.evaluateJavascript("window.__arshot&&(__arshot.cancel&&__arshot.cancel(),__arshot.finish&&__arshot.finish(),__arshot.free&&__arshot.free())", null); } catch (Throwable ignored) { }
        }

        void releaseBitmaps() {
            for (Bitmap b : open.values()) { try { b.recycle(); } catch (Throwable ignored) { } }
            open.clear();
            if (enc != null) { try { enc.shutdownNow(); } catch (Throwable ignored) { } }
        }

        void cancel() {
            cancelled = true;
            restorePage();
            releaseBitmaps();
            toast(act, "Capture cancelled.");
        }

        void fail(String m) {
            if (failed) return;
            failed = true;
            Dbg.d("capture: FAILED " + m);
            closeProgress();
            restorePage();
            releaseBitmaps();
            if (!act.isFinishing() && !act.isDestroyed()) toast(act, m);
        }

        // ---------------- image ----------------

        void inject(final Runnable next) {
            String js = script(act);
            if (js == null) { fail("The capture script is missing from the app."); return; }
            w.evaluateJavascript(js, v -> { if (alive()) next.run(); });
        }

        void shotImage() {
            setMsg("Reading the page...");
            inject(() -> w.evaluateJavascript("__arshot.prep()", r -> {
                if (!alive()) return;
                JSONObject in = obj(r);
                if (in == null) { fail("Could not read this page. Wait until it has loaded and try again."); return; }
                beginImage(in);
            }));
        }

        void beginImage(JSONObject in) {
            final int vwPx = w.getWidth(), vhPx = w.getHeight();
            ppc = vwPx / Math.max(1.0, in.optDouble("vw", vwPx));
            String kind = in.optString("kind", "none");
            boolean whole = o.area == 0 && !kind.equals("none");
            int l = 0, t = 0, r = vwPx, b = vhPx;
            if (whole && kind.equals("inner") && o.crop) {
                l = clamp((int) Math.round(in.optDouble("x", 0) * ppc), 0, vwPx - 1);
                t = clamp((int) Math.round(in.optDouble("y", 0) * ppc), 0, vhPx - 1);
                r = clamp((int) Math.round((in.optDouble("x", 0) + in.optDouble("w", vwPx / ppc)) * ppc), l + 1, vwPx);
                b = clamp((int) Math.round((in.optDouble("y", 0) + in.optDouble("h", vhPx / ppc)) * ppc), t + 1, vhPx);
            }
            rl = l; rt = t; rr = r; rb = b;
            int rw = r - l, rh = b - t;
            stepCss = kind.equals("inner") ? rh / ppc : in.optDouble("view", vhPx / ppc);
            if (stepCss < 50) stepCss = Math.max(50, vhPx / ppc);
            realTotal = whole ? in.optDouble("total", rh / ppc) : rh / ppc;
            totalCss = Math.min(realTotal, MAXLEN[o.maxLen]);
            if (realTotal > MAXLEN[o.maxLen]) imgNote = "The page is longer than " + MAXLEN[o.maxLen] + " px: only the first part was captured.";
            if (in.optDouble("zoom", 1) > 1.05) toast(act, "The page is zoomed in. Zoom out first for a complete capture.");

            plan = ShotPlan.make(rw, totalCss * ppc, SCALES[o.scale] / 100.0, o.longMode == 0);
            paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            if (o.fmt == 0) { cf = Bitmap.CompressFormat.PNG; ext = ".png"; imgMime = "image/png"; }
            else if (o.fmt == 2) { cf = Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP; ext = ".webp"; imgMime = "image/webp"; }
            else { cf = Bitmap.CompressFormat.JPEG; ext = ".jpg"; imgMime = "image/jpeg"; }
            enc = Executors.newSingleThreadExecutor();
            try { w.setVerticalScrollBarEnabled(false); } catch (Throwable ignored) { }
            Dbg.d("capture: kind=" + kind + " region=" + rw + "x" + rh + " ppc=" + ppc + " total=" + realTotal + "css plan=" + plan.outW + "x" + plan.totalOutH + " parts=" + plan.parts);

            if (!whole) {
                setMsg("Taking the screenshot...");
                grab(rl, rt, rr, rb, bmp -> {
                    if (!alive()) { bmp.recycle(); return; }
                    place(bmp, 0);
                    if (failed) return;
                    finishImage();
                });
                return;
            }
            curY = 0;
            sliceN = 0;
            nextSlice();
        }

        void nextSlice() {
            if (!alive()) return;
            final boolean first = sliceN == 0;
            final boolean last = curY + stepCss >= totalCss - 1;
            w.evaluateJavascript("__arshot.scroll(" + curY + ",'" + FLOATS[o.floats] + "'," + first + "," + last + ")", r -> {
                if (!alive()) return;
                JSONObject s = obj(r);
                if (s == null) { fail("The page stopped answering."); return; }
                final double st = s.optDouble("st", curY);
                double tot = s.optDouble("total", realTotal);
                if (tot > realTotal) {
                    realTotal = tot;
                    totalCss = Math.min(realTotal, MAXLEN[o.maxLen]);
                    if (realTotal > MAXLEN[o.maxLen]) imgNote = "The page is longer than " + MAXLEN[o.maxLen] + " px: only the first part was captured.";
                }
                h.postDelayed(() -> {
                    if (!alive()) return;
                    grab(rl, rt, rr, rb, bmp -> {
                        if (!alive()) { bmp.recycle(); return; }
                        place(bmp, st);
                        if (failed) return;
                        sliceN++;
                        int est = Math.max(1, (int) Math.ceil(totalCss / stepCss));
                        setMsg("Capturing part " + sliceN + " of about " + est);
                        setBar(sliceN, est);
                        boolean atEnd = st + stepCss >= totalCss - 1
                                || (sliceN > 1 && Math.abs(st - prevSt) < 0.5)
                                || sliceN >= 500;
                        if (atEnd) { finishImage(); return; }
                        prevSt = st;
                        curY = st + stepCss;
                        nextSlice();
                    });
                }, WAITS[o.wait]);
            });
        }

        /** One real screenshot of the area (rl..rr, rt..rb) of the page view. */
        void grab(final int l, final int t, final int r, final int b, final BmpCb cb) {
            final Bitmap bmp;
            try {
                bmp = Bitmap.createBitmap(r - l, b - t, Bitmap.Config.ARGB_8888);
            } catch (Throwable e) {
                fail("Not enough memory for the screenshot.");
                return;
            }
            final Runnable fallback = () -> {
                try {
                    Canvas c = new Canvas(bmp);
                    c.translate(-l, -t);
                    w.draw(c);
                    cb.ok(bmp);
                } catch (Throwable e) {
                    bmp.recycle();
                    fail("Could not take the screenshot: " + e.getMessage());
                }
            };
            try {
                int[] loc = new int[2];
                w.getLocationInWindow(loc);
                Rect src = new Rect(loc[0] + l, loc[1] + t, loc[0] + r, loc[1] + b);
                PixelCopy.request(act.getWindow(), src, bmp, res -> {
                    if (res == PixelCopy.SUCCESS) cb.ok(bmp); else fallback.run();
                }, h);
            } catch (Throwable e) {
                Dbg.d("capture: PixelCopy not usable, drawing instead: " + e);
                fallback.run();
            }
        }

        /** Puts one screenshot (taken at scroll position stCss) into the output image(s). */
        void place(Bitmap src, double stCss) {
            int top = plan.top(stCss, ppc), bot = plan.bottom(stCss, ppc, src.getHeight());
            int k0 = plan.split ? top / plan.partH : 0;
            for (int k = flushedUpTo; k < k0; k++) flushPart(k);
            flushedUpTo = Math.max(flushedUpTo, k0);
            int k1 = plan.split ? (bot - 1) / plan.partH : 0;
            for (int k = Math.max(k0, flushedUpTo); k <= k1; k++) {
                Bitmap pb = open.get(k);
                if (pb == null) {
                    try {
                        pb = Bitmap.createBitmap(plan.outW, plan.partHeight(k), Bitmap.Config.ARGB_8888);
                    } catch (Throwable e) {
                        src.recycle();
                        fail("Not enough memory for this size. Choose a smaller image size or split long pages.");
                        return;
                    }
                    pb.eraseColor(Color.WHITE);
                    open.put(k, pb);
                }
                new Canvas(pb).drawBitmap(src, null, new Rect(0, top - k * plan.partH, plan.outW, bot - k * plan.partH), paint);
            }
            maxBot = Math.max(maxBot, bot);
            src.recycle();
        }

        /** A finished part goes to a background thread that writes the file. */
        void flushPart(final int k) {
            Bitmap b = open.remove(k);
            if (b == null) return;
            int hh = b.getHeight();
            if (maxBot > 0) hh = Math.min(hh, Math.max(1, maxBot - k * plan.partH));
            if (hh < b.getHeight()) {
                try {
                    Bitmap c = Bitmap.createBitmap(b, 0, 0, b.getWidth(), hh);
                    b.recycle();
                    b = c;
                } catch (Throwable ignored) { }
            }
            imgW = b.getWidth();
            imgH += b.getHeight();
            final Bitmap fb = b;
            final File f = new File(dir, base + ((plan.parts > 1 || k > 0) ? "-" + (k + 1) : "") + ext);
            final int q = o.quality;
            try {
                enc.execute(() -> {
                    boolean ok = false;
                    try (FileOutputStream fo = new FileOutputStream(f)) {
                        ok = fb.compress(cf, q, fo);
                    } catch (Throwable e) {
                        Dbg.d("capture: encode failed " + e);
                    } finally {
                        fb.recycle();
                    }
                    if (ok) imgs.add(f); else f.delete();
                });
            } catch (Throwable e) {      // cancelled while a part was being handed over
                fb.recycle();
            }
        }

        void finishImage() {
            try { w.setVerticalScrollBarEnabled(sbWas); } catch (Throwable ignored) { }
            w.evaluateJavascript("__arshot.finish()", null);
            ArrayList<Integer> ks = new ArrayList<>(open.keySet());
            Collections.sort(ks);
            for (int k : ks) flushPart(k);
            enc.shutdown();
            setMsg("Saving the image...");
            setBar(0, 0);
            new Thread(() -> {
                try { enc.awaitTermination(180, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
                h.post(this::imageSaved);
            }).start();
        }

        void imageSaved() {
            if (!alive()) return;
            ArrayList<File> list;
            synchronized (imgs) { list = new ArrayList<>(imgs); }
            if (list.isEmpty()) { fail("Could not save the image (not enough memory?). Try a smaller size."); return; }
            Collections.sort(list, (a, b) -> a.getName().length() != b.getName().length()
                    ? a.getName().length() - b.getName().length() : a.getName().compareTo(b.getName()));
            imgs.clear();
            imgs.addAll(list);
            imgBytes = 0;
            for (File f : list) imgBytes += f.length();
            Dbg.d("capture: image done files=" + list.size() + " bytes=" + imgBytes + " " + imgW + "x" + imgH);
            if (o.what == 2) snapHtml(); else finishAll();
        }

        // ---------------- HTML ----------------

        void snapHtml() {
            setMsg("Reading the page for the HTML file...");
            setBar(0, 0);
            inject(() -> {
                String opts = "{\"floats\":\"" + FLOATS[o.floats] + "\"}";
                w.evaluateJavascript("__arshot.snap(" + JSONObject.quote(opts) + ")", r -> poll(0));
            });
        }

        void poll(final int n) {
            if (!alive()) return;
            w.evaluateJavascript("__arshot.status()", r -> {
                if (!alive()) return;
                JSONObject s = obj(r);
                String st = s == null ? "error" : s.optString("state", "error");
                if (st.equals("working")) {
                    if (n > 1000) { fail("The HTML capture took too long."); return; }
                    String ph = s.optString("phase", "");
                    int done = s.optInt("done", 0);
                    setMsg(ph.equals("blobs") ? "Reading pictures from the page " + done + "/" + s.optInt("total", 0)
                            : ph.equals("fonts") ? "Collecting fonts..." : "Reading the page styles: " + done + " elements");
                    h.postDelayed(() -> poll(n + 1), 250);
                } else if (st.equals("done")) {
                    pullHtml(s.optInt("len", 0));
                } else {
                    String m = s == null ? "the page did not answer" : s.optString("msg", "");
                    if (m.length() > 300) m = m.substring(0, 300);
                    fail("The HTML capture failed: " + m);
                }
            });
        }

        void pullHtml(int len) {
            setMsg("Receiving the page...");
            pull(0, len, new StringBuilder(len + 16));
        }

        void pull(final int i, final int len, final StringBuilder sb) {
            final int N = 200000;
            if (!alive()) return;
            if (i * N >= len) {
                w.evaluateJavascript("__arshot.meta()", r -> {
                    if (!alive()) return;
                    JSONObject meta = obj(r);
                    w.evaluateJavascript("__arshot.free()", null);
                    if (meta == null) { fail("Could not read the page data for the HTML file."); return; }
                    buildHtml(sb.toString(), meta);
                });
                return;
            }
            w.evaluateJavascript("__arshot.chunk(" + i + "," + N + ")", r -> {
                sb.append(unq(r));
                pull(i + 1, len, sb);
            });
        }

        void buildHtml(final String raw, final JSONObject meta) {
            setMsg("Embedding pictures and fonts...");
            final String ua = w.getSettings().getUserAgentString();
            final String page = w.getUrl();
            final CookieManager cmf = cm;
            new Thread(() -> {
                try {
                    ShotNet.Out out = ShotNet.build(raw, meta, o.himg, o.hfonts, ua, page,
                            url -> cmf == null ? null : cmf.getCookie(url),
                            new ShotNet.Prog() {
                                @Override public void msg(final String s) { h.post(() -> { if (alive()) setMsg(s); }); }
                                @Override public boolean stop() { return cancelled || failed; }
                            });
                    File f = new File(dir, base + ".html");
                    try (FileOutputStream fo = new FileOutputStream(f)) {
                        fo.write(out.html.getBytes(StandardCharsets.UTF_8));
                    }
                    final File ff = f;
                    final ShotNet.Out fo2 = out;
                    h.post(() -> htmlDone(ff, fo2, meta));
                } catch (Throwable e) {
                    if (cancelled) return;
                    h.post(() -> fail("Could not build the HTML file: " + e));
                }
            }).start();
        }

        void htmlDone(File f, ShotNet.Out out, JSONObject meta) {
            if (!alive()) return;
            htmlFile = f;
            htmlBytes = f.length();
            StringBuilder n = new StringBuilder();
            n.append(meta.optInt("elements", 0)).append(" elements");
            if (out.pictures > 0) n.append(", ").append(out.pictures).append(" pictures");
            if (out.fonts > 0) n.append(", ").append(out.fonts).append(" fonts");
            if (out.picturesFailed > 0) n.append(" (").append(out.picturesFailed).append(" pictures could not be downloaded and stay as links)");
            if (meta.optBoolean("truncated", false)) n.append(". The page was too big: the end is missing");
            htmlNote = n.toString();
            Dbg.d("capture: html done bytes=" + htmlBytes + " " + htmlNote);
            finishAll();
        }

        // ---------------- result ----------------

        void finishAll() {
            if (!alive()) return;
            closeProgress();
            restorePage();
            showResult();
        }

        void showResult() {
            final boolean hasImg = !imgs.isEmpty(), hasHtml = htmlFile != null;
            final ArrayList<File> imgList = new ArrayList<>(imgs);
            final LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(act, 20), dp(act, 8), dp(act, 20), dp(act, 4));

            StringBuilder sum = new StringBuilder();
            if (hasImg) {
                sum.append("Image (").append(FMT_NAME[o.fmt]).append(o.fmt == 0 ? "" : " " + o.quality + "%").append(", ").append(SCALES[o.scale]).append("%):  ")
                        .append(fmtSize(imgBytes)).append("\n      ").append(imgList.size() == 1 ? "1 file" : imgList.size() + " files")
                        .append(",  ").append(imgW).append(" x ").append(imgH).append(" px");
                if (!imgNote.isEmpty()) sum.append("\n      ").append(imgNote);
            }
            if (hasHtml) {
                if (sum.length() > 0) sum.append("\n\n");
                sum.append("HTML:  ").append(fmtSize(htmlBytes)).append("\n      ").append(htmlNote);
            }
            final boolean htmlSmaller = hasImg && hasHtml ? htmlBytes < imgBytes : hasHtml;
            if (hasImg && hasHtml) {
                long small = Math.min(imgBytes, htmlBytes), big = Math.max(imgBytes, htmlBytes);
                int pct = big <= 0 ? 0 : (int) Math.round(100.0 - 100.0 * small / big);
                sum.append("\n\nSmaller:  ").append(htmlSmaller ? "HTML" : "Image").append("   (").append(pct).append("% smaller than the ")
                        .append(htmlSmaller ? "image" : "HTML").append(")");
            }
            TextView tv = new TextView(act);
            tv.setText(sum.toString());
            tv.setTextSize(15f);
            tv.setPadding(0, 0, 0, dp(act, 12));
            box.addView(tv);

            final AlertDialog[] dlg = new AlertDialog[1];
            final Runnable sendImg = () -> share(act, imgList, imgList.size() > 1 ? "image/*" : imgMime);
            final Runnable sendHtml = () -> share(act, java.util.Collections.singletonList(htmlFile), "text/html");

            if (hasImg && hasHtml) {
                box.addView(btn("Send the smaller one  (" + (htmlSmaller ? "HTML" : "image") + ")", htmlSmaller ? sendHtml : sendImg));
                box.addView(btn("Save both to Downloads", () -> {
                    int n = 0;
                    for (File f : imgList) if (saveToDownloads(act, f, imgMime)) n++;
                    if (saveToDownloads(act, htmlFile, "text/html")) n++;
                    toast(act, n == imgList.size() + 1 ? "Saved to Downloads." : "Some files could not be saved.");
                }));
                box.addView(row(btn("Send image", sendImg), btn("Send HTML", sendHtml)));
                box.addView(row(btn("Save image", () -> saveList(act, imgList, imgMime)), btn("Save HTML", () -> saveList(act, java.util.Collections.singletonList(htmlFile), "text/html"))));
                box.addView(row(btn("View image", () -> view(act, imgList.get(0), imgMime)), btn("View HTML", () -> view(act, htmlFile, "text/html"))));
            } else if (hasImg) {
                box.addView(btn("Send image", sendImg));
                box.addView(row(btn("Save to Downloads", () -> saveList(act, imgList, imgMime)), btn("View image", () -> view(act, imgList.get(0), imgMime))));
            } else if (hasHtml) {
                box.addView(btn("Send HTML", sendHtml));
                box.addView(row(btn("Save to Downloads", () -> saveList(act, java.util.Collections.singletonList(htmlFile), "text/html")), btn("View HTML", () -> view(act, htmlFile, "text/html"))));
            }
            box.addView(btn("Capture again with other settings...", () -> {
                if (dlg[0] != null) dlg[0].dismiss();
                open(act, w, cm, name);
            }));

            dlg[0] = new Dlg(act).setTitle("Capture ready").setView(Ui.scroll(act, box)).setNegativeButton("Close", null).create();
            dlg[0].show();
        }

        Button btn(String label, final Runnable r) {
            Button b = new Button(act);
            b.setText(label);
            b.setAllCaps(false);
            b.setOnClickListener(v -> r.run());
            return b;
        }

        LinearLayout row(Button a, Button b) {
            LinearLayout l = new LinearLayout(act);
            l.setOrientation(LinearLayout.HORIZONTAL);
            l.setGravity(Gravity.CENTER);
            l.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            l.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return l;
        }
    }

    // =====================================================================
    // send / save / view
    // =====================================================================

    static String fmtSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024L * 1024) return String.format(Locale.US, "%.0f KB", b / 1024.0);
        return String.format(Locale.US, "%.2f MB", b / 1048576.0);
    }

    static void saveList(Activity a, List<File> files, String mime) {
        int n = 0;
        for (File f : files) if (saveToDownloads(a, f, mime)) n++;
        if (n == files.size()) toast(a, n == 1 ? "Saved to Downloads: " + files.get(0).getName() : "Saved " + n + " files to Downloads.");
        else toast(a, "Could not save to Downloads.");
    }

    static void share(Activity a, List<File> files, String mime) {
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            for (File f : files) uris.add(FileProvider.getUriForFile(a, "a.b.files", f));
            Intent i;
            if (uris.size() == 1) {
                i = new Intent(Intent.ACTION_SEND);
                i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            } else {
                i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            }
            i.setType(mime);
            ClipData cd = ClipData.newRawUri(files.get(0).getName(), uris.get(0));
            for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
            i.setClipData(cd);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "Send " + files.get(0).getName() + " to"));
        } catch (Throwable e) {
            toast(a, "No app to send to.");
        }
    }

    static void view(Activity a, File f, String mime) {
        try {
            Uri u = FileProvider.getUriForFile(a, "a.b.files", f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, mime);
            i.setClipData(ClipData.newRawUri(f.getName(), u));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        } catch (Throwable e) {
            toast(a, "No app can open this file. Use Send or Save instead.");
        }
    }

    /** Copies a capture file into the phone's Downloads (same places the app's other downloads go to). */
    static boolean saveToDownloads(Context c, File f, String mime) {
        try {
            String name = f.getName();
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return false;
                try (OutputStream o = c.getContentResolver().openOutputStream(u); InputStream in = new FileInputStream(f)) {
                    copy(in, o);
                }
            } else {
                File dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) return false;
                dir.mkdirs();
                try (OutputStream o = new FileOutputStream(new File(dir, name)); InputStream in = new FileInputStream(f)) {
                    copy(in, o);
                }
            }
            return true;
        } catch (Throwable e) {
            Dbg.d("capture: save failed " + e);
            return false;
        }
    }

    private static void copy(InputStream in, OutputStream o) throws java.io.IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
    }
}
