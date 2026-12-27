package a.b;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.webkit.MimeTypeMap;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.view.inputmethod.EditorInfoCompat;
import androidx.core.view.inputmethod.InputConnectionCompat;
import androidx.core.view.inputmethod.InputContentInfoCompat;

import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A WebView that tells the keyboard "I accept pictures and files" (EditorInfo content mime types).
 * Without this a keyboard (LeanType A clipboard, Gboard...) can only paste TEXT into a web page: for a screenshot it
 * pastes nothing, or just the label "[Screenshot]". With it the keyboard hands over the file (commitContent); we read it,
 * turn it into a File inside the page and give it to the chat box exactly like a real paste / upload.
 */
public class PasteWebView extends WebView {
    static final long MAX_BYTES = 30L * 1024 * 1024;
    private static final int CHUNK = 3 * 131072;   // multiple of 3 so every base64 piece decodes on its own
    private static int seq = 0;

    // Runs inside the page. Order: the page's own <input type=file> (most reliable), then a paste event, then a drop.
    static final String PASTE_JS = "(function(){if(window.__arPasteBegin)return;var P={};"
            + "window.__arPasteBegin=function(id,n,m){P[id]={n:n,m:m,p:[]};return 1};"
            + "window.__arPasteChunk=function(id,s){var q=P[id];if(!q)return 0;var b=atob(s),u=new Uint8Array(b.length);"
            + "for(var i=0;i<b.length;i++)u[i]=b.charCodeAt(i);q.p.push(u);return 1};"
            + "function ok(acc,n,m){if(!acc)return true;return acc.split(',').some(function(a){a=a.trim().toLowerCase();"
            + "if(!a)return false;if(a[0]==='.')return n.toLowerCase().slice(-a.length)===a;"
            + "if(a.slice(-2)==='/*')return m.toLowerCase().indexOf(a.slice(0,-1))===0;return a===m.toLowerCase()||a==='*/*'})}"
            + "window.__arPasteEnd=function(id){var q=P[id];delete P[id];if(!q)return 'lost';"
            + "var f,dt;try{f=new File(q.p,q.n,{type:q.m});dt=new DataTransfer();dt.items.add(f)}catch(e){return 'nofile:'+e}"
            + "var ins=[].slice.call(document.querySelectorAll('input[type=file]')).filter(function(i){return !i.disabled&&ok(i.accept,q.n,q.m)});"
            + "if(ins.length){try{var inp=ins[0];inp.files=dt.files;inp.dispatchEvent(new Event('input',{bubbles:true}));"
            + "inp.dispatchEvent(new Event('change',{bubbles:true}));return 'input'}catch(e){}}"
            + "var el=document.activeElement;if(!el||el===document.body)el=document.querySelector('[contenteditable=true],textarea')||document.body;"
            + "try{var ev=new ClipboardEvent('paste',{clipboardData:dt,bubbles:true,cancelable:true,composed:true});el.dispatchEvent(ev);"
            + "if(ev.defaultPrevented)return 'paste'}catch(e){}"
            + "try{var t=(el.closest&&(el.closest('form')||el.closest('main')))||document.body;"
            + "['dragenter','dragover','drop'].forEach(function(n){t.dispatchEvent(new DragEvent(n,{dataTransfer:dt,bubbles:true,cancelable:true}))});return 'drop'}catch(e){}"
            + "return 'none'};})();";

    public PasteWebView(Context c) { super(c); }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        InputConnection ic = super.onCreateInputConnection(out);
        if (ic == null || out == null) return ic;
        try {
            EditorInfoCompat.setContentMimeTypes(out, new String[]{"image/*", "application/*", "text/*", "audio/*", "video/*"});
            return InputConnectionCompat.createWrapper(ic, out, (info, flags, opts) -> accept(info, flags));
        } catch (Throwable e) {
            Dbg.d("paste: could not announce content types: " + e);
            return ic;
        }
    }

    private boolean accept(final InputContentInfoCompat info, int flags) {
        try {
            if (Build.VERSION.SDK_INT >= 25 && (flags & InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0)
                info.requestPermission();
        } catch (Throwable e) {
            Dbg.d("paste: no permission for the clip: " + e);
            return false;
        }
        final Uri uri = info.getContentUri();
        final String mime0 = info.getDescription().getMimeTypeCount() > 0 ? info.getDescription().getMimeType(0) : "";
        Dbg.d("paste: keyboard sent " + mime0 + " " + Dbg.url(String.valueOf(uri)));
        new Thread(() -> {
            try { push(uri, mime0); }
            catch (Throwable e) { Dbg.d("paste failed: " + e); toast("Paste failed"); }
            finally { try { if (Build.VERSION.SDK_INT >= 25) info.releasePermission(); } catch (Throwable ignored) { } }
        }, "ar-paste").start();
        return true;
    }

    private void push(Uri uri, String mime0) throws Exception {
        Context c = getContext();
        String name = null;
        long size = -1;
        try (Cursor q = c.getContentResolver().query(uri, null, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int i = q.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) name = q.getString(i);
                int j = q.getColumnIndex(OpenableColumns.SIZE);
                if (j >= 0 && !q.isNull(j)) size = q.getLong(j);
            }
        } catch (Throwable ignored) { }
        if (size > MAX_BYTES) { toast("Too big to paste (max " + (MAX_BYTES >> 20) + " MB)"); return; }
        String mime = mime0 == null ? "" : mime0;
        if (mime.isEmpty() || mime.endsWith("/*")) {
            String t = c.getContentResolver().getType(uri);
            if (t != null && !t.isEmpty()) mime = t;
        }
        final String id = "p" + (++seq);
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("cannot open clip");
        try {
            byte[] buf = new byte[CHUNK];
            int n = fill(in, buf), total = 0;
            if (n <= 0) { toast("The clip is empty"); return; }
            if (mime.isEmpty() || mime.endsWith("/*") || mime.equals("application/octet-stream")) {
                String ext = MainActivity.sniffExt(java.util.Arrays.copyOf(buf, Math.min(n, 16)));
                String m = ext == null ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (m != null) mime = m;
            }
            if (mime.isEmpty() || mime.endsWith("/*")) mime = "application/octet-stream";
            if (name == null || name.isEmpty() || name.indexOf('.') < 0) {
                String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.toLowerCase(Locale.ROOT));
                String base = name == null || name.isEmpty()
                        ? "pasted-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date()) : name;
                name = ext == null ? base : base + "." + ext;
            }
            call("window.__arPasteBegin('" + id + "','" + js(name) + "','" + js(mime) + "')");
            while (n > 0) {
                total += n;
                if (total > MAX_BYTES) { toast("Too big to paste (max " + (MAX_BYTES >> 20) + " MB)"); return; }
                call("window.__arPasteChunk('" + id + "','" + android.util.Base64.encodeToString(buf, 0, n, android.util.Base64.NO_WRAP) + "')");
                n = fill(in, buf);
            }
            String r = call("window.__arPasteEnd('" + id + "')");
            Dbg.d("paste: " + name + " " + mime + " " + total + " bytes -> " + r);
            if (r.contains("input") || r.contains("paste") || r.contains("drop")) toast("Pasted: " + name);
            else toast("The page did not take the file (" + r + ")");
        } finally { try { in.close(); } catch (Throwable ignored) { } }
    }

    private static int fill(InputStream in, byte[] b) throws Exception {
        int n = 0;
        while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
        return n;
    }

    private static String js(String s) { return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " "); }

    /** Runs JavaScript on the main thread and waits for its result (one piece at a time, so memory stays small). */
    private String call(final String script) throws Exception {
        final CountDownLatch l = new CountDownLatch(1);
        final String[] res = {""};
        post(() -> {
            try {
                evaluateJavascript(PASTE_JS, null);
                evaluateJavascript(script, v -> { res[0] = v == null ? "" : v; l.countDown(); });
            } catch (Throwable e) { res[0] = "error " + e; l.countDown(); }
        });
        if (!l.await(15, TimeUnit.SECONDS)) throw new Exception("page did not answer");
        return res[0];
    }

    private void toast(final String m) { post(() -> Toast.makeText(getContext(), m, Toast.LENGTH_SHORT).show()); }
}
