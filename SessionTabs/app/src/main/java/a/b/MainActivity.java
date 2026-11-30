package a.b;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.view.MotionEvent;
import java.net.URL;
import java.net.HttpURLConnection;
import java.io.InputStream;
import androidx.core.content.FileProvider;
import android.database.Cursor;
import android.content.ContentUris;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.WebBackForwardList;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.Profile;
import androidx.webkit.UserAgentMetadata;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.HashSet;
import java.util.Locale;

/**
 * Minimal multi-session browser.
 * - Every saved session has its own WebView Profile (own cookies/logins), kept until YOU delete it.
 * - Nothing loads at launch. Only the page you tap is alive (one WebView at a time).
 * - One "main" session holds the Google accounts; linked sessions copy them live.
 * - Settings > Make APK builds a signed clone of this app with your sessions inside.
 */
public class MainActivity extends Activity {

    private static final int REQ_PERM = 1, REQ_FILE = 2, REQ_KEY = 3, REQ_STORAGE = 4, REQ_NOTIF = 5, REQ_SC = 6, REQ_RESTORE = 7, REQ_OWNER = 8;
    private static final long RELOCK_MS = 2 * 60 * 1000L;
    private static final long SYNC_TICK_MS = 4 * 60 * 1000L;

    // Hosts whose cookies make up "being signed in to Google"
    private static final String[] MS_URLS = {
            "https://login.microsoftonline.com/", "https://login.live.com/",
            "https://account.live.com/", "https://account.microsoft.com/",
            "https://www.microsoft.com/", "https://www.office.com/",
            "https://outlook.live.com/", "https://outlook.office.com/",
            "https://outlook.office365.com/", "https://www.bing.com/"
    };
    private static final String[] GOOGLE_URLS = {
            "https://accounts.google.com/", "https://accounts.google.com/o/oauth2/",
            "https://accounts.google.com/signin/", "https://accounts.google.com/v3/signin/",
            "https://accounts.google.com/gsi/", "https://www.google.com/",
            "https://myaccount.google.com/", "https://accounts.youtube.com/",
            "https://www.youtube.com/", "https://mail.google.com/",
            "https://aistudio.google.com/", "https://gemini.google.com/"
    };
    /** Google first (unchanged), then Microsoft. */
    private static final String[] SYNC_URLS = new String[GOOGLE_URLS.length + MS_URLS.length];
    static {
        System.arraycopy(GOOGLE_URLS, 0, SYNC_URLS, 0, GOOGLE_URLS.length);
        System.arraycopy(MS_URLS, 0, SYNC_URLS, GOOGLE_URLS.length, MS_URLS.length);
    }

    // Injected into every page (and iframe): tells the app the real file name / type of downloads
    private static final String HOOK_JS = "(function(){if(window.__arHook)return;window.__arHook=1;"
            + "function L(m){try{ARB.log(String(m))}catch(e){}}"
            + "function note(a){try{if(a&&a.hasAttribute&&a.hasAttribute('download')&&window.ARB){"
            + "ARB.note(String(a.href),a.getAttribute('download')||'');pre(String(a.href))}}catch(e){}}"
            + "var oc=HTMLAnchorElement.prototype.click;"
            + "HTMLAnchorElement.prototype.click=function(){note(this);return oc.apply(this,arguments)};"
            + "window.addEventListener('click',function(e){var t=e.target;"
            + "note(t&&t.closest?t.closest('a[download]'):null)},true);"
            + "var cu=URL.createObjectURL,bm={},bk=[];"
            + "URL.createObjectURL=function(b){var u=cu.apply(this,arguments);"
            + "try{if(window.ARB)ARB.type(String(u),(b&&b.type)?String(b.type):'');"
            + "if(b&&b.size!==undefined){bm[u]=b;bk.push(u);if(bk.length>4)delete bm[bk.shift()]}}catch(e){}return u};"
            // blob:null/... belongs to a sandboxed iframe (AI Studio apps): only that frame can read it.
            // __arGet tries here first, then asks the child frames (postMessage) until the owner saves it.
            // a file made inside a child frame (blob:null/...) is read right when the link is clicked, in that frame
            + "var pm={};function pre(h){if(h.indexOf('blob:')!==0||pm[h])return;"
            + "if(h.indexOf('blob:null')!==0&&window.top===window)return;pm[h]=1;var b=bm[h];"
            + "if(!b){L('no blob ref in frame for '+h);return}L('pre-read '+(b.size||0)+' bytes in '+location.protocol+'//'+location.host);"
            + "var r=new FileReader();r.onloadend=function(){try{ARB.blob(h,String(r.result).split(',')[1]||'',b.type||'')}catch(e){L('blob err '+e)}};"
            + "r.readAsDataURL(b)}"
            + "function rd(b,m,n){var r=new FileReader();r.onloadend=function(){"
            + "try{ARB.save(String(r.result).split(',')[1]||'',(b&&b.type)||m,n)}catch(e){}};r.readAsDataURL(b)}"
            + "function relay(u,m,n){for(var i=0;i<window.frames.length;i++){"
            + "try{window.frames[i].postMessage({__ar:1,u:u,m:m,n:n},'*')}catch(e){}}}"
            + "function get(u,m,n){if(bm[u]){rd(bm[u],m,n);return}"
            + "try{var x=new XMLHttpRequest();x.open('GET',u,true);x.responseType='blob';"
            + "x.onload=function(){if(x.response)rd(x.response,m,n);else relay(u,m,n)};"
            + "x.onerror=function(){relay(u,m,n)};x.send()}catch(e){relay(u,m,n)}}"
            + "window.__arGet=get;"
            + "window.addEventListener('message',function(e){var d=e.data;"
            + "if(d&&d.__ar===1&&typeof d.u==='string'&&d.u.indexOf('blob:')===0&&e.source===window.parent)"
            + "get(d.u,d.m||'',d.n||'')});})();";

    // Pinned sessions (Qwen...): the page must never learn that you left, so it does not reset itself.
    private static final String VIS_JS = "(function(){if(window.__arVis)return;window.__arVis=1;try{var d=document;"
            + "function def(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v},configurable:true})}catch(e){}}"
            + "def(d,'hidden',false);def(d,'visibilityState','visible');def(d,'webkitHidden',false);def(d,'webkitVisibilityState','visible');"
            + "try{d.hasFocus=function(){return true}}catch(e){}"
            + "var stop=function(e){if(e.target===window||e.target===d)e.stopImmediatePropagation()};"
            + "['visibilitychange','webkitvisibilitychange','pagehide','freeze','blur'].forEach(function(n){"
            + "window.addEventListener(n,stop,true);d.addEventListener(n,stop,true)})}catch(e){}})();";

    private final ConcurrentHashMap<String, byte[]> dlData = new ConcurrentHashMap<>();   // blobs read inside child frames
    private final ConcurrentHashMap<String, String> dlNames = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dlTypes = new ConcurrentHashMap<>();

    private Store store;
    private Store.Tab cur;              // session whose page is loaded (null = none)
    private boolean profilesOk;

    private WebView web;
    private final java.util.HashMap<String, Integer> lastSync = new java.util.HashMap<>();
    private WebView popup;   // login popup (e.g. Sign in with Google), same session
    private CookieManager cookies;
    private FrameLayout holder;
    private LinearLayout sessionsView, bottomBar;
    private Button countBtn, pageBtn;
    private TextView nameLabel, hint;
    private EditText urlBar;
    private ListView list;
    private Rows rows;
    private LinearLayout lockView;

    private PermissionRequest pendingPerm;
    private ValueCallback<Uri[]> filePathCb;
    private String pendingLink;
    private Runnable ownerOk;   // what to run after the screen-lock check (cards)
    private String[] pendingDownload;

    private boolean locked = false, authBusy = false, inForeground = false;
    private long pausedAt = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable syncTick = new Runnable() {
        @Override public void run() {
            if (cur != null && web != null) {
                syncFromMain(cur, true);
                handler.postDelayed(this, SYNC_TICK_MS);
            }
        }
    };

    // =====================================================================
    // lifecycle
    // =====================================================================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Dbg.init(this);
        inst = this;
        final Thread.UncaughtExceptionHandler prevHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            try {
                String[] st = android.util.Log.getStackTraceString(ex).split("\n");
                StringBuilder sb = new StringBuilder("CRASH in " + th.getName() + ": ");
                for (int i = 0; i < Math.min(st.length, 8); i++) sb.append(st[i].trim()).append(" | ");
                Dbg.d(sb.toString());
            } catch (Throwable ignored) { }
            if (prevHandler != null) prevHandler.uncaughtException(th, ex);
        });
        store = new Store(this);
        Backup.applyPending(this, store);             // staged backup: restore BEFORE any WebView
        Bake.applyBakedIfFresh(this, store);          // fresh clone: restore sessions BEFORE any WebView
        profilesOk = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        int restoredCookies = Backup.applyCookies(this, store, profilesOk);
        if (restoredCookies > 0) Toast.makeText(this, "Restored " + restoredCookies + " cookies (logins).", Toast.LENGTH_LONG).show();
        Dbg.d("onCreate recreatedBySystem=" + (b != null) + " sessions=" + store.tabs.size()
                + " profilesOk=" + profilesOk + " lock=" + store.lock);

        buildUi();
        applyStatusBar();
        if (!profilesOk) {
            Toast.makeText(this, "Update 'Android System WebView' / Chrome: per-session logins unsupported.",
                    Toast.LENGTH_LONG).show();
        }
        retryPendingDeletes();

        Uri d = getIntent() != null ? getIntent().getData() : null;
        if (d != null) pendingLink = d.toString();

        showSessions();
        Auto.schedule(this);   // re-arm (alarms are lost after force-stop / reboot)
        if (store.lock && deviceSecure()) {
            showLock();
        } else {
            runPendingLink();
        }
        handler.post(this::preload);
        if (getIntent() != null && getIntent().getBooleanExtra("eng", false)) {
            getIntent().removeExtra("eng");
            engWindow(true);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        Uri d = i.getData();
        Dbg.d("onNewIntent link=" + (d != null ? Dbg.url(d.toString()) : "none"));
        if (i.getBooleanExtra("eng", false)) { i.removeExtra("eng"); engWindow(true); return; }
        if (d != null) {
            pendingLink = d.toString();
            if (!locked) runPendingLink();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        inForeground = false;
        fg = false;
        if (cur != null && web != null) { cur.lastUsed = System.currentTimeMillis(); store.save(); }
        handler.removeCallbacks(limitTick);
        Dbg.d("onPause web=" + (web != null));
        pausedAt = SystemClock.elapsedRealtime();
        if (cur != null && web != null) {
            String u = web.getUrl();
            if (u != null) cur.url = u;
        }
        store.save();
        saveWebState(cur);
        if (cookies != null) cookies.flush();
        if (cur != null && web != null) claudeCookies("pause", cur);
        if (web != null) web.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        Dbg.d("onStop");
    }

    @Override
    protected void onDestroy() {
        Dbg.d("onDestroy isFinishing=" + isFinishing());
        if (inst == this) inst = null;
        // Release everything this Activity owns. Before, the page, the hidden pages and the handler
        // callbacks (syncTick, limitTick) survived here and kept eating RAM next to the new Activity.
        destroying = true;
        try { handler.removeCallbacksAndMessages(null); } catch (Throwable ignored) { }
        try { autoH.removeCallbacksAndMessages(null); } catch (Throwable ignored) { }
        try { destroyWeb("activity-destroyed"); } catch (Throwable e) { Dbg.d("onDestroy destroyWeb failed: " + e); }
        try { dropHidden(false); } catch (Throwable e) { Dbg.d("onDestroy dropHidden failed: " + e); }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        fg = true;
        handler.removeCallbacks(limitTick);
        handler.postDelayed(limitTick, 6000);
        Dbg.d("onResume web=" + (web != null) + " locked=" + locked);
        if (web != null) web.onResume();
        keepAlive();
        if (store.fast && !locked && web == null && hidden.isEmpty()) handler.postDelayed(this::preload, 600);
        if (store.lock && deviceSecure() && !locked && pausedAt > 0
                && SystemClock.elapsedRealtime() - pausedAt > RELOCK_MS) {
            showLock();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Dbg.d("onTrimMemory level=" + level + " foreground=" + inForeground);
        // Android is short of RAM and we are in the background: drop the page, keep the session
        // speed first: keep pages alive; only drop when Android is about to kill us
        // RUNNING_CRITICAL (15) also arrives while we are in the foreground, often every few seconds.
        // Then only drop hidden pages that are finished and have had a chance to be used; never kill one
        // that is still loading (that threw away the preload and left half-loaded logins).
        if (level >= TRIM_MEMORY_COMPLETE) dropHidden(false);
        else if (level == TRIM_MEMORY_RUNNING_CRITICAL) dropHidden(true);
        if (level >= TRIM_MEMORY_COMPLETE && !inForeground && web != null && !pinned(cur)) {
            // keep the page while a file picker / permission dialog is open, or the upload is lost
            if (filePathCb != null || pendingPerm != null || sendCb != null) { Dbg.d("trim skipped: picker/permission open"); return; }
            closePage("trim-memory");
        }
    }

    @Override
    public void onBackPressed() {
        Dbg.d("BACK pressed: " + backState());
        if (popup != null && popup.getVisibility() == View.VISIBLE) { Dbg.d("BACK -> closing popup"); closePopup(); return; }
        if (locked) { Dbg.d("BACK -> locked, moving app to background"); moveTaskToBack(true); return; }
        if (sessionsView.getVisibility() == View.VISIBLE) {
            if (!openFolder.isEmpty()) { Dbg.d("BACK -> leaving folder"); openFolder = ""; refreshList(); return; }
            if (web != null) { Dbg.d("BACK -> sessions list, returning to page"); showPage(); }
            else { Dbg.d("BACK -> sessions list, no page: leaving app"); super.onBackPressed(); }
        } else if (web != null && web.canGoBack()) {
            Dbg.d("BACK -> web.goBack()");
            web.goBack();
        } else {
            Dbg.d("BACK -> no history in this page, showing sessions list");
            showSessions();
        }
    }

    private String backState() {
        StringBuilder sb = new StringBuilder();
        sb.append("sessionsList=").append(sessionsView.getVisibility() == View.VISIBLE ? "visible" : "hidden");
        sb.append(" locked=").append(locked).append(" urlBarFocus=").append(urlBar.hasFocus());
        if (web == null) {
            sb.append(" page=none");
        } else {
            try {
                WebBackForwardList l = web.copyBackForwardList();
                int idx = l.getCurrentIndex();
                sb.append(" canGoBack=").append(web.canGoBack()).append(" history=").append(idx).append('/')
                        .append(l.getSize() - 1).append(" url=").append(Dbg.url(web.getUrl()));
                if (idx > 0) sb.append(" prev=").append(Dbg.url(l.getItemAtIndex(idx - 1).getUrl()));
            } catch (Throwable e) {
                sb.append(" (history unreadable: ").append(e).append(')');
            }
        }
        return sb.toString();
    }

    // =====================================================================
    // UI
    // =====================================================================

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void buildUi() {
        final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

        FrameLayout outer = new FrameLayout(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        holder = new FrameLayout(this);
        root.addView(holder, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        // ---- sessions screen ----
        sessionsView = new LinearLayout(this);
        sessionsView.setOrientation(LinearLayout.VERTICAL);
        sessionsView.setBackgroundColor(Color.WHITE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setPadding(dp(6), dp(6), dp(6), 0);
        Button nb = button("+ New session");
        nb.setOnClickListener(v -> newSession());
        pageBtn = button("Back to page");
        pageBtn.setOnClickListener(v -> showPage());
        Button sb = button("Settings");
        sb.setOnClickListener(v -> showSettings());
        head.addView(nb, new LinearLayout.LayoutParams(0, WRAP, 1f));
        head.addView(pageBtn, new LinearLayout.LayoutParams(0, WRAP, 1f));
        head.addView(sb, new LinearLayout.LayoutParams(0, WRAP, 1f));
        sessionsView.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));

        hint = new TextView(this);
        hint.setTextSize(12);
        hint.setTextColor(0xFF666666);
        hint.setPadding(dp(14), dp(6), dp(14), dp(6));
        sessionsView.addView(hint, new LinearLayout.LayoutParams(MATCH, WRAP));

        list = new ListView(this);
        rows = new Rows();
        list.setAdapter(rows);
        list.setOnTouchListener((v, e) -> gripTouch(e));
        list.setOnItemClickListener((p, v, pos, id) -> {
            if (pos < 0 || pos >= rows.items.size()) return;
            Object it = rows.items.get(pos);
            if (it instanceof Store.Tab) openTab((Store.Tab) it, null);
            else if (it == ROW_BACK) { openFolder = ""; refreshList(); }
            else if (it == ROW_NEWF) askText("New folder", "", s -> { if (store.addFolder(s) != null) refreshList(); });
            else if (it instanceof String) { openFolder = (String) it; refreshList(); list.setSelection(0); }
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            if (pos < 0 || pos >= rows.items.size()) return true;
            Object it = rows.items.get(pos);
            if (it instanceof Store.Tab) tabOptions((Store.Tab) it);
            else if (it instanceof String) folderOptions((String) it);
            return true;
        });
        sessionsView.addView(list, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        holder.addView(sessionsView, new FrameLayout.LayoutParams(MATCH, MATCH));

        // ---- bottom bar (tabs + address) ----
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(0xFFF1F3F4);

        // one slim row: [tabs] [ session name / address ] [menu]; buttons are as tall as the middle block
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(4), dp(12), dp(4));

        countBtn = button("1");
        countBtn.setMinWidth(dp(56));
        countBtn.setMinimumWidth(dp(56));
        countBtn.setMinHeight(0);
        countBtn.setMinimumHeight(0);
        countBtn.setPadding(dp(14), 0, dp(14), 0);
        countBtn.setOnClickListener(v -> showSessions());
        bar.addView(countBtn, new LinearLayout.LayoutParams(WRAP, MATCH));

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);

        nameLabel = new TextView(this);
        nameLabel.setTextSize(12);
        nameLabel.setMaxLines(2);   // name + your info; a second line only when it is long
        nameLabel.setEllipsize(TextUtils.TruncateAt.END);
        nameLabel.setPadding(dp(8), 0, dp(8), 0);
        mid.addView(nameLabel, new LinearLayout.LayoutParams(MATCH, WRAP));

        urlBar = new EditText(this);
        urlBar.setSingleLine(true);
        urlBar.setSelectAllOnFocus(true);
        urlBar.setTextSize(14);
        urlBar.setMinHeight(0);
        urlBar.setMinimumHeight(0);
        urlBar.setPadding(dp(8), dp(2), dp(8), dp(6));
        urlBar.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlBar.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        urlBar.setOnFocusChangeListener((v, has) -> {   // typing: a long address wraps onto more lines (the bar grows); otherwise one slim line
            urlBar.setSingleLine(!has);
            if (has) urlBar.setMaxLines(8);
        });
        urlBar.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_GO || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                go(urlBar.getText().toString());
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
                urlBar.clearFocus();                  // the address goes back to one slim line
                if (web != null) web.requestFocus();
                return true;
            }
            return false;
        });
        mid.addView(urlBar, new LinearLayout.LayoutParams(MATCH, WRAP));
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        midLp.setMargins(dp(8), 0, dp(8), 0);
        bar.addView(mid, midLp);

        Button menu = button("\u22EE");
        menu.setMinWidth(dp(56));
        menu.setMinimumWidth(dp(56));
        menu.setMinHeight(0);
        menu.setMinimumHeight(0);
        menu.setPadding(dp(14), 0, dp(14), 0);
        menu.setOnClickListener(v -> pageMenu());
        bar.addView(menu, new LinearLayout.LayoutParams(WRAP, MATCH));

        bottomBar.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        root.addView(bottomBar, new LinearLayout.LayoutParams(MATCH, WRAP));
        bottomBar.setVisibility(View.GONE);

        outer.addView(root, new FrameLayout.LayoutParams(MATCH, MATCH));

        // ---- lock overlay ----
        lockView = new LinearLayout(this);
        lockView.setOrientation(LinearLayout.VERTICAL);
        lockView.setGravity(Gravity.CENTER);
        lockView.setBackgroundColor(Color.WHITE);
        lockView.setClickable(true);
        TextView lt = new TextView(this);
        lt.setText("AB is locked");
        lt.setTextSize(20);
        lt.setGravity(Gravity.CENTER);
        lockView.addView(lt, new LinearLayout.LayoutParams(WRAP, WRAP));
        Button ub = button("Unlock");
        ub.setOnClickListener(v -> authenticate());
        lockView.addView(ub, new LinearLayout.LayoutParams(WRAP, WRAP));
        lockView.setVisibility(View.GONE);
        outer.addView(lockView, new FrameLayout.LayoutParams(MATCH, MATCH));

        setContentView(outer);
    }

    private boolean dragging = false;
    private int dragPos = -1;
    private int GRIP_DP_W() { return dp(56); }
    private final Runnable dragScroll = new Runnable() {
        @Override public void run() {
            if (!dragging) return;
            if (dragY < dp(70)) list.smoothScrollBy(-dp(18), 0);
            else if (dragY > list.getHeight() - dp(70)) list.smoothScrollBy(dp(18), 0);
            handler.postDelayed(this, 30);
        }
    };
    private float dragY;

    /** Touch on the right-hand grip (the three lines) drags that session up or down. */
    private boolean gripTouch(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            if (e.getX() < list.getWidth() - GRIP_DP_W()) return false;
            int pos = list.pointToPosition((int) e.getX(), (int) e.getY());
            if (pos == ListView.INVALID_POSITION || pos >= rows.items.size() || !(rows.items.get(pos) instanceof Store.Tab)) return false;
            dragging = true; dragPos = pos; dragY = e.getY();
            list.requestDisallowInterceptTouchEvent(true);
            rows.notifyDataSetChanged();
            handler.post(dragScroll);
            return true;
        }
        if (!dragging) return false;
        if (a == MotionEvent.ACTION_MOVE) {
            dragY = e.getY();
            int pos = list.pointToPosition(list.getWidth() / 2, (int) Math.max(0, Math.min(e.getY(), list.getHeight() - 1)));
            if (pos != ListView.INVALID_POSITION && pos != dragPos && pos < rows.items.size()
                    && dragPos < rows.items.size() && rows.items.get(pos) instanceof Store.Tab
                    && rows.items.get(dragPos) instanceof Store.Tab) {
                Store.Tab t = (Store.Tab) rows.items.get(dragPos);
                int ti = store.tabs.indexOf(rows.items.get(pos));
                if (ti >= 0) {
                    store.tabs.remove(t);
                    store.tabs.add(ti, t);
                    dragPos = pos;
                    rows.notifyDataSetChanged();
                }
            }
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            dragging = false; dragPos = -1;
            handler.removeCallbacks(dragScroll);
            store.save();
            rows.notifyDataSetChanged();
            return true;
        }
        return true;
    }

    private String openFolder = "";   // "" = main window, else the folder being shown
    private static final Object ROW_BACK = new Object(), ROW_NEWF = new Object();
    private static final int[] DOT_COLORS = {0xFF9E9E9E, 0xFFE53935, 0xFF43A047, 0xFF1E88E5};
    private static final String FOLDER_ICON = "\uD83D\uDCC1";
    // row highlight palette (0 = none). Soft colors, so the dark text stays easy to read.
    private static final int[] HL_COLORS = {0, 0xFFFFCDD2, 0xFFFFE0B2, 0xFFFFF59D, 0xFFC8E6C9,
            0xFFB2DFDB, 0xFFBBDEFB, 0xFFE1BEE7, 0xFFF8BBD0, 0xFFE0E0E0};

    private static boolean isDarkColor(int c) {
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) < 140;
    }

    private final class Rows extends BaseAdapter {
        final ArrayList<Object> items = new ArrayList<>();   // Store.Tab, String (folder name), ROW_BACK, ROW_NEWF
        final java.util.HashMap<String, String> autoSig = new java.util.HashMap<>();   // session id -> automations last written on its row (log only)
        { rebuild(); }

        void rebuild() {
            items.clear();
            if (store == null) return;
            if (!openFolder.isEmpty() && !store.hasFolder(openFolder)) openFolder = "";
            if (openFolder.isEmpty()) {
                items.addAll(store.folders);
                items.add(ROW_NEWF);
                for (Store.Tab t : store.tabs) if (t.folder.isEmpty() || !store.hasFolder(t.folder)) items.add(t);
            } else {
                items.add(ROW_BACK);
                for (Store.Tab t : store.tabs) if (t.folder.equals(openFolder)) items.add(t);
            }
        }

        @Override public void notifyDataSetChanged() { rebuild(); super.notifyDataSetChanged(); }
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        private View simpleRow(String text, int color, String count) {
            LinearLayout r = new LinearLayout(MainActivity.this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(16), dp(14), dp(16), dp(14));
            TextView tv = new TextView(MainActivity.this);
            tv.setTextSize(17);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(color);
            tv.setText(text);
            r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (count != null) {
                TextView c = new TextView(MainActivity.this);
                c.setTextSize(14);
                c.setTextColor(0xFF666666);
                c.setText(count);
                r.addView(c);
            }
            return r;
        }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Object it = items.get(i);
            if (it == ROW_BACK) {
                View v = simpleRow("\u2190  " + FOLDER_ICON + " " + openFolder, 0xFF1565C0, null);
                v.setBackgroundColor(0xFFF1F3F4);
                return v;
            }
            if (it == ROW_NEWF) return simpleRow("+  New folder", 0xFF1565C0, null);
            if (it instanceof String) {
                String f = (String) it;
                int n = store.folderCount(f);
                return simpleRow(FOLDER_ICON + "  " + f, 0xFF111111, n + (n == 1 ? " session  \u203A" : " sessions  \u203A"));
            }
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(4), dp(12), dp(8), dp(12));
            final Store.Tab t = (Store.Tab) it;
            final boolean hlOn = t.hl != 0;                    // row highlight color chosen (hold a session > Highlight color)
            final boolean hlDark = hlOn && isDarkColor(t.hl);  // a dark custom color: switch the texts to light
            final int cTitle = hlDark ? 0xFFFFFFFF : 0xFF111111;
            final int cSub = hlDark ? 0xFFDDDDDD : 0xFF666666;
            final int cIcon = hlDark ? 0xFFEEEEEE : 0xFF555555;
            final int cGrip = hlDark ? 0xFFCCCCCC : 0xFF888888;

            TextView title = new TextView(MainActivity.this);
            title.setTextSize(17);
            title.setTextColor(cTitle);
            android.text.SpannableStringBuilder tb = new android.text.SpannableStringBuilder(
                    (t == cur && web != null ? "\u25CF " : "") + (t.main ? "\u2605" + t.grp + " " : "") + t.name);
            tb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, tb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);   // the name is bold
            if (!t.info.isEmpty()) {   // your own info: in brackets, next to the name, smaller than the name, not bold
                int from = tb.length();
                tb.append("  (").append(t.info).append(")");
                tb.setSpan(new android.text.style.AbsoluteSizeSpan(13, true), from, tb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                tb.setSpan(new android.text.style.ForegroundColorSpan(hlDark ? 0xFFD0D0D0 : 0xFF555555), from, tb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            title.setText(tb);
            row.addView(title);

            TextView sub = new TextView(MainActivity.this);
            sub.setTextSize(12);
            sub.setTextColor(cSub);
            String host = Uri.parse(t.url).getHost();
            StringBuilder sb = new StringBuilder(host != null ? host : t.url);
            if (t.main) sb.append("  \u00B7  MAIN " + t.grp + " (Google accounts)");
            else if (t.link) sb.append("  \u00B7  linked to MAIN " + t.grp);
            if (t.lastUsed > 0) sb.append("  \u00B7  used ").append(usedText(t.lastUsed));
            sub.setText(sb.toString());
            row.addView(sub);

            // AUTOMATIONS of this session, written on the row itself, each with its time: "Auto" = the one the limit option makes,
            // "Manual" = made by you. Blue/green = ON, grey + "off" = switched off.
            final ArrayList<Flows.Flow> man = Flows.forSession(MainActivity.this, t.id);
            final String limFid = Auto.limitFid(MainActivity.this, t.id);
            StringBuilder sig = new StringBuilder();
            for (Flows.Flow mf : man)
                sig.append(mf.id.equals(limFid) ? 'A' : 'M').append(mf.h).append(':').append(mf.m).append(mf.on ? '+' : '-').append(' ');
            String prevSig = autoSig.get(t.id);
            if (!sig.toString().equals(prevSig == null ? "" : prevSig)) {   // bug report: what the row found, only when it changes
                autoSig.put(t.id, sig.toString());
                Dbg.d("row automations: " + t.name + " = " + (sig.length() == 0 ? "none" : sig.toString().trim()));
            }
            if (!man.isEmpty()) {
                final int cAuto = hlDark ? 0xFFA5D6A7 : 0xFF2E7D32, cMan = hlDark ? 0xFF90CAF9 : 0xFF1565C0, cOff = hlDark ? 0xFFBBBBBB : 0xFF888888;
                android.text.SpannableStringBuilder ab = new android.text.SpannableStringBuilder();
                for (int mi = 0; mi < man.size() && mi <= 4; mi++) {
                    if (ab.length() > 0) ab.append("     ");
                    int from2 = ab.length();
                    int tone;
                    if (mi == 4) {   // more than 4: the rest is counted
                        ab.append("+" + (man.size() - 4) + " more");
                        tone = cOff;
                    } else {
                        Flows.Flow mf = man.get(mi);
                        boolean isAuto = mf.id.equals(limFid);
                        ab.append("\u23F0 " + (isAuto ? "Auto " : "Manual ") + String.format(java.util.Locale.US, "%02d:%02d", mf.h, mf.m) + (mf.on ? "" : " off"));
                        tone = !mf.on ? cOff : isAuto ? cAuto : cMan;
                    }
                    ab.setSpan(new android.text.style.ForegroundColorSpan(tone), from2, ab.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ab.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), from2, ab.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                TextView autoLine = new TextView(MainActivity.this);
                autoLine.setTextSize(12);
                autoLine.setText(ab);
                autoLine.setPadding(0, dp(2), 0, 0);
                row.addView(autoLine);
            }

            LinearLayout outer = new LinearLayout(MainActivity.this);
            outer.setOrientation(LinearLayout.HORIZONTAL);
            outer.setGravity(Gravity.CENTER_VERTICAL);
            TextView dot = new TextView(MainActivity.this);   // personal mark: tap = none > red > green > blue
            dot.setText(t.color == 0 ? "\u25CB" : "\u25CF");
            dot.setTextSize(24);
            dot.setTextColor(DOT_COLORS[t.color]);
            if (t.color != 0) dot.setShadowLayer(dp(10), 0, 0, DOT_COLORS[t.color]);   // glow
            dot.setGravity(Gravity.CENTER);
            dot.setContentDescription("Color mark");
            dot.setOnClickListener(v -> { t.color = (t.color + 1) % 4; store.save(); rows.notifyDataSetChanged(); });
            outer.addView(dot, new LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.MATCH_PARENT));
            outer.addView(row, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            int am = Auto.mark(MainActivity.this, t.id);
            if (t.limitUntil > 0 || am != Auto.M_NONE) {   // far right: limit end time + automation mark; stay until the session is tapped
                LinearLayout right = new LinearLayout(MainActivity.this);
                right.setOrientation(LinearLayout.VERTICAL);
                right.setGravity(Gravity.CENTER);
                if (t.limitUntil > 0) {
                    boolean active = t.limitUntil > System.currentTimeMillis();
                    TextView lt = new TextView(MainActivity.this);
                    lt.setText((active ? "\u23F3 " : "\u2705 ") + limitText(t.limitUntil));
                    lt.setTextSize(13);
                    lt.setTypeface(Typeface.DEFAULT_BOLD);
                    lt.setTextColor(active ? 0xFFC25E00 : 0xFF2E7D32);
                    lt.setGravity(Gravity.CENTER);
                    right.addView(lt);
                }
                if (am != Auto.M_NONE) {   // automation: created / sent / not sent
                    TextView mt = new TextView(MainActivity.this);
                    mt.setText(am == Auto.M_CREATED ? "\u2705 Auto" : am == Auto.M_SENT ? "\uD83D\uDC4D\uD83C\uDFFB Sent" : "\uD83D\uDC4E\uD83C\uDFFB Not sent");
                    mt.setTextSize(13);
                    mt.setTypeface(Typeface.DEFAULT_BOLD);
                    mt.setTextColor(am == Auto.M_FAILED ? 0xFFC62828 : 0xFF2E7D32);
                    mt.setGravity(Gravity.CENTER);
                    right.addView(mt);
                }
                outer.addView(right, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            final Store.Tab rt = t;
            if (!store.hideApiAll && !t.hideApi) {   // Settings: hide on all sessions / hold a session: hide on this one
                TextView apiBtn = new TextView(MainActivity.this);   // API chat of this session (own screen, uses the API key)
                apiBtn.setText("API");
                apiBtn.setTextSize(13);
                apiBtn.setTypeface(Typeface.DEFAULT_BOLD);
                apiBtn.setTextColor(0xFF1565C0);
                apiBtn.setGravity(Gravity.CENTER);
                apiBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
                android.graphics.drawable.GradientDrawable apiBg = new android.graphics.drawable.GradientDrawable();
                apiBg.setColor(0xFFE8F0FE);
                apiBg.setStroke(dp(1), 0xFF1565C0);
                apiBg.setCornerRadius(dp(8));
                apiBtn.setBackground(apiBg);
                apiBtn.setContentDescription("Open API chat for this session");
                apiBtn.setOnClickListener(v -> openApi(rt));
                LinearLayout.LayoutParams apiLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                apiLp.setMargins(dp(4), 0, dp(4), 0);
                outer.addView(apiBtn, apiLp);
            }
            TextView edit = new TextView(MainActivity.this);   // one tap = rename (no need to hold the session)
            edit.setText("\u270E");
            edit.setTextSize(22);
            edit.setTextColor(cIcon);
            edit.setGravity(Gravity.CENTER);
            edit.setPadding(dp(10), 0, dp(10), 0);
            edit.setContentDescription("Rename session");
            edit.setOnClickListener(v -> editNameInfo(rt));   // name + info (two fields)
            outer.addView(edit, new LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.MATCH_PARENT));
            TextView grip = new TextView(MainActivity.this);   // drag here to reorder
            grip.setText("\u2261");
            grip.setTextSize(26);
            grip.setTextColor(cGrip);
            grip.setGravity(Gravity.CENTER);
            grip.setPadding(dp(8), 0, dp(8), 0);
            outer.addView(grip, new LinearLayout.LayoutParams(GRIP_DP_W(), LinearLayout.LayoutParams.MATCH_PARENT));
            if (hlOn) outer.setBackgroundColor(t.hl);   // your highlight color for the whole row
            if (dragging && i == dragPos)
                outer.setBackgroundColor(hlOn ? androidx.core.graphics.ColorUtils.blendARGB(t.hl, 0xFF33AAFF, 0.3f) : 0x2233AAFF);
            return outer;
        }
    }

    private void refreshList() {
        rows.notifyDataSetChanged();
        countBtn.setText(String.valueOf(store.tabs.size()));
        hint.setText(store.tabs.isEmpty()
                ? "No sessions yet. Tap \"+ New session\"."
                : "Tap = open  \u00B7  dot = color  \u00B7  \u270E = rename  \u00B7  Hold = options  \u00B7  Drag \u2261 = move");
        pageBtn.setVisibility(web != null ? View.VISIBLE : View.GONE);
    }

    /** Microphone / camera request from a page (main page or chat popup). */
    private void askMedia(final PermissionRequest r) {
        runOnUiThread(() -> {
            ArrayList<String> grant = new ArrayList<>();
            ArrayList<String> need = new ArrayList<>();
            for (String res : r.getResources()) {
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                    grant.add(res);
                    if (!has(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO);
                } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                    grant.add(res);
                    if (!has(Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA);
                }
            }
            Dbg.d("media request " + java.util.Arrays.toString(r.getResources()) + " from " + Dbg.url(String.valueOf(r.getOrigin()))
                    + " androidNeeds=" + need);
            if (grant.isEmpty()) { r.deny(); return; }
            if (need.isEmpty()) { r.grant(grant.toArray(new String[0])); return; }
            if (pendingPerm != null) { try { pendingPerm.deny(); } catch (Throwable ignored) { } }
            pendingPerm = r;
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
        });
    }

    /** Android says no to the microphone/camera (also what happens after "Don't ask again"): send the user to the switch. */
    private void showPermHelp(boolean mic) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle(mic ? "Microphone is off for this app" : "Camera is off for this app")
                    .setMessage("Android is blocking it (it was refused once, or \"Don't ask again\" was chosen). "
                            + "Open App settings > Permissions > " + (mic ? "Microphone" : "Camera")
                            + " > Allow, come back and try again.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open settings", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", getPackageName(), null)));
                        } catch (Throwable e) { Dbg.d("open app settings failed: " + e); }
                    }).show();
        } catch (Throwable e) { Dbg.d("perm help failed: " + e); }
    }

    /** File / photo upload (main page or chat popup). */
    private boolean chooseFile(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams p) {
        if (filePathCb != null) filePathCb.onReceiveValue(null);
        filePathCb = cb;
        try {
            boolean multi = p.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
            Intent in = new Intent(Intent.ACTION_GET_CONTENT);
            in.addCategory(Intent.CATEGORY_OPENABLE);
            in.setType("*/*");   // no long MIME list: some pickers grey out files because of it
            if (multi) in.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            Dbg.d("file chooser opened multi=" + multi + " accept=" + java.util.Arrays.toString(p.getAcceptTypes()));
            startActivityForResult(in, REQ_FILE);
        } catch (Exception e) {
            Dbg.d("file chooser failed: " + e);
            filePathCb = null;
            return false;
        }
        return true;
    }

    private void showSessions() {
        if (cur != null && web != null && web.getVisibility() == View.VISIBLE) { cur.lastUsed = System.currentTimeMillis(); store.save(); }
        if (popup != null && pinned(cur)) popup.setVisibility(View.GONE);   // keep the chat, just get it out of the way
        else closePopup();   // popup sits on top of the list and would hide it and the bar
        refreshList();
        sessionsView.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.GONE);
        if (web != null) web.setVisibility(View.GONE);
        hideKeyboard();
    }

    /** Above the address: the session name (bold) and your info in brackets, smaller, same as in the session list. */
    private void updateNameLabel() {
        if (nameLabel == null || cur == null) return;
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder((cur.main ? "\u2605 " : "") + cur.name);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (cur.info != null && !cur.info.isEmpty()) {
            int from = sb.length();
            sb.append("  (").append(cur.info).append(")");
            sb.setSpan(new android.text.style.AbsoluteSizeSpan(11, true), from, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.ForegroundColorSpan(0xFF555555), from, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        nameLabel.setText(sb);
    }

    private void showPage() {
        if (web == null || cur == null) { showSessions(); return; }
        sessionsView.setVisibility(View.GONE);
        bottomBar.setVisibility(View.VISIBLE);
        web.setVisibility(View.VISIBLE);
        updateNameLabel();
        countBtn.setText(String.valueOf(store.tabs.size()));
        if (popup != null) { popup.setVisibility(View.VISIBLE); popup.requestFocus(); }
        else web.requestFocus();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && urlBar != null) imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
    }

    // =====================================================================
    // sessions: create / rename / main / link / delete
    // =====================================================================

    private void askText(String title, String initial, final TextCallback cb) {
        final EditText e = Ui.wrap(new EditText(this));   // long text goes on to the next line, the box grows
        e.setText(initial);
        e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle(title).setView(Ui.scroll(this, Ui.frame(this, e)))
                .setPositiveButton("OK", (d, w) -> cb.ok(e.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    private interface TextCallback { void ok(String s); }

    private void newSession() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText nameE = Ui.wrap(new EditText(this));
        nameE.setHint("Session name");
        nameE.setText("Session " + (store.counter + 1));
        nameE.setSelectAllOnFocus(true);
        final EditText urlE = Ui.wrap(new EditText(this));
        urlE.setHint("Link");
        urlE.setText(store.home);
        urlE.setSelectAllOnFocus(true);
        box.addView(nameE);
        box.addView(urlE);
        final android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        final android.widget.RadioButton rNone = new android.widget.RadioButton(this);
        rNone.setText("Not linked (unlink)"); rNone.setId(100);
        rg.addView(rNone);
        final int[] ids = {101, 102};
        for (int g = 1; g <= 2; g++) {
            android.widget.RadioButton r = new android.widget.RadioButton(this);
            boolean ok = store.main(g) != null;
            r.setText("Link to MAIN " + g + (ok ? "" : " (not set)"));
            r.setId(ids[g - 1]);
            r.setEnabled(ok);
            rg.addView(r);
        }
        rg.check(100);
        box.addView(rg);
        new AlertDialog.Builder(this).setTitle("New session").setView(Ui.scroll(this, box))
                .setPositiveButton("Open", (d, w) -> {
                    String n = nameE.getText().toString().trim();
                    String u = urlE.getText().toString().trim();
                    if (u.isEmpty()) u = store.home;
                    else if (!u.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) u = "https://" + u;
                    Store.Tab t = store.create(n);
                    if (n.isEmpty()) t.name = "Session " + store.counter;
                    t.url = u;
                    int c = rg.getCheckedRadioButtonId();
                    t.link = c != 100;
                    if (t.link) t.grp = c == 101 ? 1 : 2;
                    store.save();
                    refreshList();
                    openTab(t, null);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void moveToFolder(final Store.Tab t) {
        final ArrayList<String> names = new ArrayList<>();
        names.add("Main window (no folder)" + (t.folder.isEmpty() ? "  \u2713" : ""));
        for (String f : store.folders) names.add(FOLDER_ICON + " " + f + (f.equals(t.folder) ? "  \u2713" : ""));
        names.add("+ New folder...");
        new AlertDialog.Builder(this).setTitle("Move \"" + t.name + "\" to")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    if (w == 0) { t.folder = ""; store.save(); refreshList(); }
                    else if (w <= store.folders.size()) { t.folder = store.folders.get(w - 1); store.save(); refreshList(); }
                    else askText("New folder", "", s -> {
                        String f = store.addFolder(s);
                        if (f != null) { t.folder = f; store.save(); refreshList(); }
                    });
                }).show();
    }

    private void folderOptions(final String f) {
        String[] items = {"Rename folder", "Delete folder (sessions go back to the main window)"};
        new AlertDialog.Builder(this).setTitle(f).setItems(items, (d, w) -> {
            if (w == 0) {
                askText("Rename folder", f, s -> {
                    if (s.isEmpty() || s.equals(f)) return;
                    for (String x : store.folders) if (!x.equals(f) && x.equalsIgnoreCase(s)) {
                        Toast.makeText(this, "A folder with that name already exists.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    store.renameFolder(f, s);
                    if (openFolder.equals(f)) openFolder = s;
                    refreshList();
                });
            } else {
                new AlertDialog.Builder(this).setTitle("Delete folder \"" + f + "\"?")
                        .setMessage("The sessions inside are NOT deleted. They go back to the main window.")
                        .setPositiveButton("Delete folder", (d2, w2) -> {
                            store.deleteFolder(f);
                            if (openFolder.equals(f)) openFolder = "";
                            refreshList();
                        })
                        .setNegativeButton("Cancel", null).show();
            }
        }).show();
    }

    private void tabOptions(final Store.Tab t) {
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        labels.add("API chat (model, effort, files, voice)...");
        acts.add(() -> openApi(t));
        labels.add("API button on this session's row: " + (store.hideApiAll ? "HIDDEN (all sessions, see Settings)" : t.hideApi ? "HIDDEN  (tap to show)" : "SHOWN  (tap to hide)"));
        acts.add(() -> {
            if (store.hideApiAll) {
                Toast.makeText(this, "The API button is hidden on ALL sessions. Show it again in Settings first.", Toast.LENGTH_LONG).show();
                return;
            }
            t.hideApi = !t.hideApi;
            store.save();
            refreshList();
            Toast.makeText(this, t.hideApi ? "API button hidden on this session. It is still in the hold menu: \"API chat...\"" : "API button shown", Toast.LENGTH_LONG).show();
        });
        labels.add("Rename / info");
        acts.add(() -> editNameInfo(t));
        labels.add("Highlight color of this row: " + (t.hl == 0 ? "none" : String.format(java.util.Locale.US, "#%06X", t.hl & 0xFFFFFF)));
        acts.add(() -> pickHighlight(t));
        labels.add("Move to folder...");
        acts.add(() -> moveToFolder(t));
        labels.add("Automate this chat...");
        acts.add(() -> automateTab(t));
        labels.add("Remove from list (keep its logins)");
        acts.add(() -> parkTab(t));
        labels.add(t.limitUntil > 0 ? "Edit limit time" : "Set limit time");
        acts.add(() -> {
            java.util.Calendar c0 = java.util.Calendar.getInstance();
            if (t.limitUntil > 0) c0.setTimeInMillis(t.limitUntil);
            new android.app.TimePickerDialog(this, (v, h, m) -> {
                java.util.Calendar c = java.util.Calendar.getInstance();
                c.set(java.util.Calendar.HOUR_OF_DAY, h); c.set(java.util.Calendar.MINUTE, m);
                c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
                if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(java.util.Calendar.DAY_OF_YEAR, 1);
                t.limitUntil = c.getTimeInMillis();
                store.save(); refreshList();
                autoOnLimit(t, t.url, false);
            }, c0.get(java.util.Calendar.HOUR_OF_DAY), c0.get(java.util.Calendar.MINUTE), true).show();
        });
        if (t.limitUntil > 0) {
            labels.add("Clear limit mark (" + limitText(t.limitUntil) + ")");
            acts.add(() -> { t.lastLimit = t.limitUntil; t.limitUntil = 0; Auto.cancelForLimit(this, t.id); store.save(); refreshList(); });
        }
        labels.add("Automation when the limit is set: " + (Auto.limitAuto(this, t.id) ? "ON" : "OFF"));
        acts.add(() -> {
            boolean on = !Auto.limitAuto(this, t.id);
            Auto.setLimitAuto(this, t.id, on);
            if (on) {
                askNotif();
                if (t.limitUntil > System.currentTimeMillis()) autoOnLimit(t, t.url, false);
                else Toast.makeText(this, "ON: an automation is created as soon as this session gets a limit time.", Toast.LENGTH_LONG).show();
            } else {
                Auto.cancelForLimit(this, t.id);
                Toast.makeText(this, "OFF", Toast.LENGTH_SHORT).show();
            }
            refreshList();
        });
        labels.add("Keep page alive, never reload (page never sees you leave): " + (pinned(t) ? "ON" : "OFF"));
        acts.add(() -> {
            t.pin = pinned(t) ? 2 : 1;
            store.save();
            dropHidden(t.id);   // an old hidden page was made without the new setting: open it fresh
            Toast.makeText(this, t.pin == 1 ? "ON: open this session once more to apply" : "OFF", Toast.LENGTH_LONG).show();
            refreshList();
        });
        if (t.main) {
            labels.add("Remove main flag");
            acts.add(() -> { t.main = false; store.save(); refreshList(); });
        } else {
            for (int g = 1; g <= 2; g++) {
                final int gg = g;
                labels.add("Set as MAIN " + g + " (holds up to 10 Google accounts)");
                acts.add(() -> {
                    for (Store.Tab o : store.tabs) if (o.main && o.grp == gg) o.main = false;
                    if (t.link) clearGoogleCookies(t);   // drop the accounts it copied from the other MAIN (local only)
                    lastSync.remove(t.id);
                    t.main = true;
                    t.grp = gg;
                    t.link = false;
                    store.save();
                    refreshList();
                    Toast.makeText(this, "Sign in to your Google accounts in this session. Linked sessions copy them.",
                            Toast.LENGTH_LONG).show();
                });
            }
            for (int g = 1; g <= 2; g++) {
                final int gg = g;
                if (store.main(g) == null || (t.link && t.grp == g)) continue;
                labels.add("Link Google accounts to MAIN " + g);
                acts.add(() -> {
                    if (t.link) clearGoogleCookies(t);   // switching source: drop the old accounts first
                    t.link = true; t.grp = gg;
                    lastSync.remove(t.id);
                    store.save(); refreshList();
                });
            }
            if (t.link) {
                labels.add("Unlink from main");
                acts.add(() -> { clearGoogleCookies(t); lastSync.remove(t.id); t.link = false; store.save(); refreshList(); });
            }
        }
        if (profilesOk) {
            labels.add("Copy Microsoft accounts to another session...");
            acts.add(() -> pickMicrosoftTarget(t));
        }
        labels.add("Delete session (erases its logins)");
        acts.add(() -> confirmDelete(t));
        new AlertDialog.Builder(this).setTitle(t.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    /** Pencil on a row (and hold > Rename / info): the name, and under it your info (shown in brackets, smaller, next to the name). */
    private void editNameInfo(final Store.Tab t) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText nameE = Ui.wrap(new EditText(this));
        nameE.setHint("Session name");
        nameE.setText(t.name);
        nameE.setSelectAllOnFocus(true);
        box.addView(nameE);
        final EditText infoE = Ui.wrap(new EditText(this));
        infoE.setHint("Info (shown in brackets, optional)");
        infoE.setText(t.info);
        infoE.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        box.addView(infoE);
        new AlertDialog.Builder(this).setTitle("Edit session").setView(Ui.scroll(this, box))
                .setPositiveButton("OK", (d, w) -> {
                    String n = nameE.getText().toString().replaceAll("\\s*[\\r\\n]+\\s*", " ").trim();   // a name / info is one piece of text: line breaks become spaces
                    String val = infoE.getText().toString().replaceAll("\\s*[\\r\\n]+\\s*", " ").trim();
                    if (val.length() >= 2 && val.startsWith("(") && val.endsWith(")")) val = val.substring(1, val.length() - 1).trim();   // the brackets are added for you
                    if (!n.isEmpty()) t.name = n;   // an empty name keeps the old one
                    t.info = val;                    // empty info = removed
                    store.save();
                    Flows.refreshNames(this);
                    refreshList();
                    updateNameLabel();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Hold a session > Highlight color: a palette (first circle = none) and "Custom color..." (#RRGGBB). */
    private void pickHighlight(final Store.Tab t) {
        final AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        for (int r = 0; r < 2; r++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER);
            for (int k = 0; k < 5; k++) {
                final int col = HL_COLORS[r * 5 + k];
                final boolean sel = col == t.hl;
                TextView sw = new TextView(this);
                sw.setGravity(Gravity.CENTER);
                sw.setTextSize(18);
                sw.setTextColor(0xFF333333);
                sw.setText(col == 0 ? "\u2715" : sel ? "\u2713" : "");
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                g.setColor(col == 0 ? 0xFFFFFFFF : col);
                g.setStroke(dp(sel ? 3 : 1), sel ? 0xFF1565C0 : 0xFF999999);
                sw.setBackground(g);
                sw.setContentDescription(col == 0 ? "No highlight" : "Highlight color");
                sw.setOnClickListener(v -> {
                    t.hl = col;
                    store.save();
                    refreshList();
                    if (dlg[0] != null) dlg[0].dismiss();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
                lp.setMargins(dp(3), dp(4), dp(3), dp(4));
                line.addView(sw, lp);
            }
            box.addView(line);
        }
        dlg[0] = new AlertDialog.Builder(this).setTitle("Highlight color: " + t.name).setView(box)
                .setNeutralButton("Custom color...", (d, w) -> askText("Color: #RRGGBB (for example #FFCC00)",
                        t.hl == 0 ? "" : String.format(java.util.Locale.US, "#%06X", t.hl & 0xFFFFFF), s -> {
                    if (s.isEmpty()) return;
                    try {
                        t.hl = Color.parseColor(s.matches("[0-9a-fA-F]{6}") ? "#" + s : s) | 0xFF000000;
                        store.save();
                        refreshList();
                    } catch (IllegalArgumentException e) {
                        Toast.makeText(this, "Not a valid color. Use #RRGGBB, for example #FFCC00.", Toast.LENGTH_LONG).show();
                    }
                }))
                .setNegativeButton("Cancel", null).show();
    }

    /** Takes the session out of the list but keeps its saved logins/data; put it back from Settings. */
    private void parkTab(Store.Tab t) {
        dropHidden(t.id);
        if (t == cur) closePage("park");
        store.tabs.remove(t);
        store.parked.add(t);
        store.save();
        refreshList();
        Toast.makeText(this, "\"" + t.name + "\" removed from the list. Logins kept. Put it back: Settings > Removed sessions.", Toast.LENGTH_LONG).show();
    }

    private void showParked() {
        if (store.parked.isEmpty()) { Toast.makeText(this, "No removed sessions.", Toast.LENGTH_SHORT).show(); return; }
        final String[] names = new String[store.parked.size()];
        for (int i = 0; i < names.length; i++) names[i] = store.parked.get(i).name;
        new AlertDialog.Builder(this).setTitle("Put back in the list")
                .setItems(names, (d, w) -> {
                    Store.Tab t = store.parked.remove(w);
                    if (t.main && store.main(t.grp) != null) t.main = false;   // that MAIN slot is taken now
                    store.tabs.add(t);
                    store.save();
                    refreshList();
                }).setNegativeButton("Close", null).show();
    }

    private void confirmDelete(final Store.Tab t) {
        new AlertDialog.Builder(this)
                .setTitle("Delete \"" + t.name + "\"?")
                .setMessage("Its logins and data are erased. This cannot be undone.")
                .setPositiveButton("Delete", (d, w) -> deleteTab(t))
                .setNegativeButton("Cancel", null).show();
    }

    private void deleteTab(Store.Tab t) {
        dropHidden(t.id);
        if (t == cur) closePage("delete");
        store.tabs.remove(t);
        stateFile(t.id).delete();
        Dbg.d("deleted session " + t.id);
        if (!deleteProfileNow(t.id)) store.pendingDel.add(t.id);
        store.save();
        refreshList();
    }

    private boolean deleteProfileNow(String id) {
        if (!profilesOk) return true;
        try {
            ProfileStore.getInstance().deleteProfile(id);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void retryPendingDeletes() {
        if (store.pendingDel.isEmpty()) return;
        ArrayList<String> left = new ArrayList<>();
        for (String id : store.pendingDel) if (!deleteProfileNow(id)) left.add(id);
        store.pendingDel.clear();
        store.pendingDel.addAll(left);
        store.save();
    }

    // =====================================================================
    // the page
    // =====================================================================

    private boolean has(String perm) { return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    /** Hide the "Android WebView" brand in client hints (Google sign-in checks it). */
    private void chromeBrands(WebSettings ws) {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return;
            String ua = ws.getUserAgentString();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/(\\d+)\\.([\\d.]+)").matcher(ua);
            if (!m.find()) return;
            String major = m.group(1), full = m.group(1) + "." + m.group(2);
            java.util.List<UserAgentMetadata.BrandVersion> b = new java.util.ArrayList<>();
            b.add(new UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(full).build());
            b.add(new UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(major).setFullVersion(full).build());
            b.add(new UserAgentMetadata.BrandVersion.Builder().setBrand("Not.A/Brand").setMajorVersion("99").setFullVersion("99.0.0.0").build());
            WebSettingsCompat.setUserAgentMetadata(ws, new UserAgentMetadata.Builder()
                    .setBrandVersionList(b).setPlatform("Android").setMobile(true).build());
        } catch (Throwable e) { Dbg.d("brands failed: " + e); }
    }

    /** Opens Android app links correctly. WebView cannot navigate intent:// URLs itself. */
    private void openExternalUrl(WebView source, String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return;
        if (rawUrl.startsWith("intent://")) {
            String fallback = null;
            try {
                Intent intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME);
                fallback = intent.getStringExtra("browser_fallback_url");
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(intent);
                Dbg.d("external intent launched package=" + intent.getPackage());
                return;
            } catch (Throwable e) {
                Dbg.d("external intent failed: " + e.getClass().getSimpleName());
            }
            // Google sign-in/device-verification links provide a normal HTTPS fallback.
            if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                try {
                    Dbg.d("intent fallback " + Dbg.url(fallback));
                    source.loadUrl(fallback);
                    return;
                } catch (Throwable e) { Dbg.d("intent fallback failed: " + e); }
            }
            Toast.makeText(this, "This link needs an app that is not available.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)));
        } catch (Throwable e) {
            Dbg.d("external link failed " + e.getClass().getSimpleName() + " " + Dbg.url(rawUrl));
        }
    }

    private void closePopup() {
        if (popup == null) return;
        try { if (cookies != null) cookies.flush(); } catch (Throwable ignored) { }
        holder.removeView(popup);
        popup.destroy();
        popup = null;
    }

    private void destroyWeb(String reason) {
        Dbg.d("destroyWeb reason=" + reason + " page=" + (web != null) + (web != null ? " " + backState() : ""));
        handler.removeCallbacks(syncTick);
        WebView keepPopup = null;
        if (popup != null && web != null && cur != null && pinned(cur) && !Engine.running
                && ("switch".equals(reason) || "preload".equals(reason))) {
            keepPopup = popup;   // the chat window of a pinned session survives switching away
            try { if (cookies != null) cookies.flush(); } catch (Throwable ignored) { }
            holder.removeView(popup);
            try { popup.onPause(); } catch (Throwable ignored) { }
            popup = null;
        } else {
            closePopup();
        }
        pendingPerm = null;
        if (filePathCb != null) { filePathCb.onReceiveValue(null); filePathCb = null; }
        if (web != null) {
            if (!"render-gone".equals(reason)) {
                try {
                    String u = web.getUrl();
                    if (u != null && cur != null) cur.url = u;
                } catch (Exception ignored) { }
                saveWebState(cur);   // keeps the back history for when you open the session again
                if (cookies != null) cookies.flush();
            }
            holder.removeView(web);
            if (("switch".equals(reason) || "preload".equals(reason)) && !Engine.running && cur != null) {   // keep it alive, hidden: reopening is instant
                if ("switch".equals(reason)) { try { web.onPause(); } catch (Throwable ignored) { } }
                Hid h = new Hid();
                h.web = web; h.popup = keepPopup; keepPopup = null; h.cookies = cookies; h.pinned = pinned(cur);
                hidden.put(cur.id, h);
                while (hidden.size() > MAX_HIDDEN) {
                    String victim = null;
                    for (java.util.Map.Entry<String, Hid> en : hidden.entrySet()) {
                        if (!en.getValue().pinned) { victim = en.getKey(); break; }
                    }
                    if (victim == null) break;   // only pinned pages left: keep them
                    Hid old = hidden.remove(victim);
                    try { old.web.destroy(); } catch (Throwable ignored) { }
                    if (old.popup != null) { try { old.popup.destroy(); } catch (Throwable ignored) { } }
                }
            } else {
                web.destroy();            // frees RAM; the session's data stays on disk
            }
            if (keepPopup != null) { try { keepPopup.destroy(); } catch (Throwable ignored) { } }
            web = null;
        }
        cookies = null;
    }

    /** Unload the page but KEEP the session. */
    private void closePage(String why) {
        destroyWeb(why);
        cur = null;
        store.save();
        showSessions();
    }

    private void openTab(Store.Tab t, String urlOverride) {
        if (t == cur && web != null && urlOverride == null) { showPage(); return; }
        Dbg.d("openTab " + t.id + " (" + t.name + ") main=" + t.main + " link=" + t.link);
        Hid kept = hidden.remove(t.id);
        destroyWeb("switch");
        cur = t;
        if (!preloading && urlOverride == null) {
            store.touch(t.id);
            if (t.limitUntil > 0 && t.limitUntil <= System.currentTimeMillis()) { t.lastLimit = t.limitUntil; t.limitUntil = 0; store.save(); }
            int mk = Auto.mark(this, t.id);
            if (mk == Auto.M_SENT || mk == Auto.M_FAILED) Auto.setMark(this, t.id, Auto.M_NONE);   // result seen
        }
        tapAt = SystemClock.elapsedRealtime(); tapId = t.id; tStart = tVis = tFin = false;
        if (kept != null) {
            if (urlOverride == null) {
                web = kept.web; cookies = kept.cookies;
                holder.addView(web, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                web.onResume();
                if (kept.popup != null) {
                    popup = kept.popup;
                    holder.addView(popup, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                    try { popup.onResume(); } catch (Throwable ignored) { }
                    Dbg.d("popup restored for " + t.id);
                }
                syncLater(t);
                String ku = web.getUrl();
                if (ku != null) t.url = ku;
                urlBar.setText(t.url);
                if (t.link && !t.main) handler.postDelayed(syncTick, SYNC_TICK_MS);
                claudeCookies("from-memory", t);
                Dbg.d("TIMING " + t.id + " from memory, instant (+" + (SystemClock.elapsedRealtime() - tapAt) + " ms) url=" + Dbg.url(t.url));
                showPage();
                return;
            }
            try { kept.web.destroy(); } catch (Throwable ignored) { }
            if (kept.popup != null) { try { kept.popup.destroy(); } catch (Throwable ignored) { } }
        }

        web = new WebView(this);
        if (profilesOk) {
            // must be called before any other call on this WebView
            Profile p = ProfileStore.getInstance().getOrCreateProfile(t.id);
            WebViewCompat.setProfile(web, t.id);
            cookies = p.getCookieManager();
        } else {
            cookies = CookieManager.getInstance();
        }
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);   // needed by many login flows
        claudeCookies("open", t);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);        // use the disk cache whenever the site allows it
        try { web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); } catch (Throwable ignored) { }
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);    // voice-mode audio replies
        s.setAllowFileAccess(false);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // look like Chrome, not a WebView (helps Google sign-in pages)
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replace("Version/4.0 ", ""));
        chromeBrands(s);
        try {   // do not announce our package name to websites (Google checks this header)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, new HashSet<String>());
            }
        } catch (Throwable ignored) { }

        web.addJavascriptInterface(new Bridge(), "ARB");
        try {   // run in every frame before the page's own scripts
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, HOOK_JS, new HashSet<String>(Arrays.asList("*")));
            }
        } catch (Throwable e) {
            Dbg.d("document-start script failed: " + e);
        }
        try {   // pinned session: the site never learns that the page was hidden / you left
            if (pinned(t) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, VIS_JS, new HashSet<String>(Arrays.asList("*")));
                Dbg.d("pinned " + t.id + ": page stays alive and always looks visible");
            }
        } catch (Throwable e) { Dbg.d("visibility script failed: " + e); }

        final Store.Tab mine = t;
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageCommitVisible(WebView v, String u) {
                if (mine.id.equals(tapId) && !tVis) { tVis = true; Dbg.d("TIMING " + mine.id + " page visible +" + (SystemClock.elapsedRealtime() - tapAt) + " ms" + (preloading ? " (preload)" : "")); }
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap f) {
                if (mine.id.equals(tapId) && !tStart) { tStart = true; Dbg.d("TIMING " + mine.id + " page started +" + (SystemClock.elapsedRealtime() - tapAt) + " ms" + (preloading ? " (preload)" : "")); }
                Dbg.d("page started " + Dbg.url(u) + (inForeground ? "" : " (app in background)"));
                if (u != null && (u.contains("claude.ai/logout") || u.contains("claude.ai/login"))) claudeCookies("before " + Dbg.url(u), mine);
                onUrl(mine, u);
            }
            @Override public void onPageFinished(WebView v, String u) {
                if (mine.id.equals(tapId) && !tFin) { tFin = true; Dbg.d("TIMING " + mine.id + " page finished +" + (SystemClock.elapsedRealtime() - tapAt) + " ms" + (preloading ? " (preload)" : "")); }
                Dbg.d("page finished " + Dbg.url(u));
                v.evaluateJavascript(HOOK_JS, null);   // fallback if the document-start script is unsupported
                onUrl(mine, u);
            }
            @Override public void doUpdateVisitedHistory(WebView v, String u, boolean isReload) {
                try {
                    WebBackForwardList l = v.copyBackForwardList();
                    Dbg.d("history update " + Dbg.url(u) + " idx=" + l.getCurrentIndex() + "/" + (l.getSize() - 1)
                            + (isReload ? " reload" : ""));
                } catch (Throwable ignored) { }
                onUrl(mine, u);
            }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, android.webkit.WebResourceResponse e) {
                try {   // tells "cookie lost" from "server rejected the login": only auth-type errors on claude.ai
                    int code = e.getStatusCode();
                    String ru = r.getUrl().toString();
                    if ((code == 401 || code == 403) && ru.contains("claude.ai/")) {
                        Dbg.d("http " + code + " " + mine.id + " " + (r.isForMainFrame() ? "main " : "") + Dbg.url(ru)
                                + (inForeground ? "" : " (app in background)"));
                    }
                } catch (Throwable ignored) { }
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Dbg.d("RENDER PROCESS GONE crashed=" + d.didCrash() + " (killed by Android = low memory)");
                if (v != web) { dropHiddenView(v); return true; }
                if (v == web) {
                    destroyWeb("render-gone");
                    cur = null;
                    store.save();
                    showSessions();
                    Toast.makeText(MainActivity.this,
                            "The page was closed (probably low memory). Tap the session to reopen it.",
                            Toast.LENGTH_LONG).show();
                }
                return true;   // we handled it: the app itself keeps running
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                // A logout you did not ask for: nobody can tap "log out" while the app is in the background
                // or while the page is a hidden/preloaded one, so such a navigation is the page's own doing. Refuse it.
                try {
                    if (r.isForMainFrame() && (!inForeground || v != web)) {
                        Uri lu = r.getUrl();
                        String lh = lu.getHost(), lp = lu.getPath();
                        if (lh != null && lh.equals("claude.ai") && lp != null && lp.startsWith("/logout")) {
                            Dbg.d("BLOCKED logout of " + mine.id + " (" + (inForeground ? "hidden page" : "app in background") + ") " + Dbg.url(u));
                            claudeCookies("blocked-logout", mine);
                            return true;
                        }
                    }
                } catch (Throwable ignored) { }
                if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:")
                        || u.startsWith("blob:") || u.startsWith("data:") || u.startsWith("javascript:")) {
                    return false;
                }
                openExternalUrl(v, u);   // intent://, mailto:, tel:, and other app links
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onReceivedTitle(WebView v, String title) {
                if (v == web && cur != null) store.noteTitle(cur, v.getUrl(), title);
            }
            @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, Message msg) {
                try {
                    closePopup();
                    final WebView pw = new WebView(MainActivity.this);
                    if (profilesOk) WebViewCompat.setProfile(pw, mine.id);
                    CookieManager cm = profilesOk ? ProfileStore.getInstance().getOrCreateProfile(mine.id).getCookieManager()
                            : CookieManager.getInstance();
                    cm.setAcceptThirdPartyCookies(pw, true);
                    WebSettings ps = pw.getSettings();
                    ps.setJavaScriptEnabled(true);
                    ps.setDomStorageEnabled(true);
                    ps.setSupportMultipleWindows(false);
                    ps.setUserAgentString(ps.getUserAgentString().replace("; wv", "").replace("Version/4.0 ", ""));
                    chromeBrands(ps);
                    try {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(ps, new HashSet<String>());
                    } catch (Throwable ignored) { }
                    ps.setMediaPlaybackRequiresUserGesture(false);
                    ps.setAllowFileAccess(false);
                    try {   // a pinned session's chat window must not learn that you left either
                        if (pinned(mine) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                            WebViewCompat.addDocumentStartJavaScript(pw, VIS_JS, new HashSet<String>(Arrays.asList("*")));
                    } catch (Throwable ignored) { }
                    pw.setWebViewClient(new WebViewClient() {
                        @Override public void onPageStarted(WebView w, String u, Bitmap f) { Dbg.d("popup page started " + Dbg.url(u)); }
                        @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                            String u = r.getUrl().toString();
                            if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:")
                                    || u.startsWith("blob:") || u.startsWith("data:") || u.startsWith("javascript:"))
                                return false;
                            openExternalUrl(w, u);
                            return true;
                        }
                    });
                    pw.setDownloadListener((du, dua, dcd, dmime, dlen) -> download(du, dua, dcd, dmime));
                    pw.setWebChromeClient(new WebChromeClient() {
                        @Override public void onCloseWindow(WebView w) { Dbg.d("popup closed by page"); closePopup(); }
                        // without these the chat window could never use the microphone: Android's default is "deny"
                        @Override public void onPermissionRequest(final PermissionRequest r) { askMedia(r); }
                        @Override public boolean onShowFileChooser(WebView v2, ValueCallback<Uri[]> cb, FileChooserParams fp) { return chooseFile(cb, fp); }
                    });
                    popup = pw;
                    holder.addView(pw, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                    WebView.WebViewTransport tr = (WebView.WebViewTransport) msg.obj;
                    tr.setWebView(pw);
                    msg.sendToTarget();
                    Dbg.d("popup opened");
                    return true;
                } catch (Throwable e) { Dbg.d("popup failed: " + e); return false; }
            }
            @Override public void onCloseWindow(WebView w) { closePopup(); }
            // microphone + camera (voice messages, voice mode, camera input)
            @Override public void onPermissionRequest(final PermissionRequest r) { askMedia(r); }

            // file / photo upload
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) { return chooseFile(cb, p); }
        });

        web.setDownloadListener((du, dua, dcd, dmime, dlen) -> download(du, dua, dcd, dmime));

        holder.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        syncLater(t);
        boolean restored = false;
        Bundle st = loadWebState(t.id);
        if (st != null) {
            try {
                WebBackForwardList rl = web.restoreState(st);
                restored = rl != null && rl.getSize() > 0;
            } catch (Throwable e) {
                Dbg.d("restoreState failed: " + e);
            }
        }
        String target = urlOverride != null ? urlOverride : t.url;
        if (urlOverride != null || !restored) {
            t.url = target;
            web.loadUrl(target);
        }
        Dbg.d("opened " + t.id + " historyRestored=" + restored + " url=" + Dbg.url(target));
        urlBar.setText(target);
        if (t.link && !t.main) handler.postDelayed(syncTick, SYNC_TICK_MS);
        showPage();
    }

    /** Cookie manager of a session (never logs or returns values to the log). */
    private CookieManager cmFor(Store.Tab t) {
        try {
            if (profilesOk && t != null) return ProfileStore.getInstance().getOrCreateProfile(t.id).getCookieManager();
            return CookieManager.getInstance();
        } catch (Throwable e) { return null; }
    }

    /** Bug-report aid: does this session still hold a Claude login? Logs only a count and yes/no, never values. */
    private void claudeCookies(String where, Store.Tab t) {
        try {
            CookieManager cm = cmFor(t);
            if (cm == null) return;
            String ck = cm.getCookie("https://claude.ai/");
            int n = 0; boolean sk = false;
            if (ck != null && !ck.isEmpty()) {
                for (String kv : ck.split(";\\s*")) {
                    int i = kv.indexOf('=');
                    if (i <= 0) continue;
                    n++;
                    if (kv.substring(0, i).equals("sessionKey")) sk = true;
                }
            }
            Dbg.d("claude cookies [" + where + "] " + (t != null ? t.id : "?") + " count=" + n + " sessionKey=" + (sk ? "yes" : "NO"));
        } catch (Throwable e) { Dbg.d("claude cookies check failed: " + e); }
    }

    private void onUrl(Store.Tab t, String u) {
        if (u == null || t != cur) return;
        t.url = u;
        store.noteChat(t, u);
        if (!urlBar.hasFocus()) urlBar.setText(u);
    }

    private void go(String in) {
        in = in.trim();
        if (in.isEmpty() || web == null) return;
        String u;
        if (in.startsWith("http://") || in.startsWith("https://")) u = in;
        else if (in.contains(" ") || !in.contains(".")) u = "https://www.google.com/search?q=" + Uri.encode(in);
        else u = "https://" + in;
        web.loadUrl(u);
    }

    private void pageMenu() {
        if (cur == null) return;
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        if (!cur.main && web != null) { labels.add("New chat"); acts.add(() -> { if (web != null) web.loadUrl("https://claude.ai/new"); }); }
        if (cur.main) { labels.add("Bookmarks"); acts.add(this::showBookmarks); }
        if (web != null && web.canGoForward()) { labels.add("Forward"); acts.add(() -> { if (web != null) web.goForward(); }); }
        labels.add("Reload");
        acts.add(() -> { if (web != null) web.reload(); });
        labels.add("Rename this session");
        acts.add(() -> askText("Rename session", cur.name, s -> {
            if (!s.isEmpty() && cur != null) { cur.name = s; store.save(); Flows.refreshNames(this); updateNameLabel(); }
        }));
        labels.add("Automate this chat...");
        acts.add(this::automateHere);
        if (web != null) {
            String rh = web.getUrl() == null ? "" : Route.norm(Uri.parse(web.getUrl()).getHost());
            if (!rh.isEmpty()) { labels.add("Always open " + rh + " in this session"); acts.add(this::routeHere); }
            labels.add("Fill card...");
            acts.add(this::fillCardNow);
            labels.add("Fill one-time code (from clipboard)");
            acts.add(this::fillOtpNow);
        }
        labels.add("Copy bug report");
        acts.add(this::copyBugReport);
        labels.add("Close page (keeps the session)");
        acts.add(() -> closePage("menu"));
        new AlertDialog.Builder(this).setTitle(cur.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    // ---------- bookmarks (main session only) ----------

    private void showBookmarks() {
        if (cur == null || web == null) return;
        final int n = store.marks.size();
        String[] labels = new String[n + 2];
        for (int i = 0; i < n; i++) labels[i] = store.marks.get(i)[0];
        labels[n] = "+ Add this page";
        labels[n + 1] = "- Remove a bookmark...";
        new AlertDialog.Builder(this).setTitle("Bookmarks").setItems(labels, (d, w) -> {
            if (w < n) {
                Dbg.d("bookmark opened: " + Dbg.url(store.marks.get(w)[1]));
                go(store.marks.get(w)[1]);
            } else if (w == n) {
                addBookmark();
            } else {
                removeBookmark();
            }
        }).show();
    }

    private void addBookmark() {
        if (web == null) return;
        final String u = web.getUrl();
        if (u == null) return;
        String t = web.getTitle();
        askText("Bookmark name", t != null && !t.isEmpty() ? t : Uri.parse(u).getHost(), s -> {
            if (s.isEmpty()) return;
            store.marks.add(new String[]{s, u});
            store.save();
            Toast.makeText(this, "Bookmark added", Toast.LENGTH_SHORT).show();
        });
    }

    private void removeBookmark() {
        if (store.marks.isEmpty()) return;
        String[] labels = new String[store.marks.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = store.marks.get(i)[0];
        new AlertDialog.Builder(this).setTitle("Tap a bookmark to remove it").setItems(labels, (d, w) -> {
            String name = store.marks.get(w)[0];
            store.marks.remove(w);
            store.save();
            Toast.makeText(this, "Removed " + name, Toast.LENGTH_SHORT).show();
        }).setNegativeButton("Cancel", null).show();
    }

    // ---------- bug report ----------

    private void copyBugReport() {
        String r = Dbg.report(this, store, cur != null ? cur.id : "none", web != null, 200);
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("AB bug report", r));
            Toast.makeText(this, "Bug report copied. Paste it in a chat with Claude.", Toast.LENGTH_LONG).show();
        } catch (Throwable e) {
            Toast.makeText(this, "Could not copy: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- keep each page's back history while it is unloaded ----------

    private File stateFile(String id) { return new File(getFilesDir(), "ws_" + id + ".bin"); }

    private void saveWebState(Store.Tab t) {
        if (web == null || t == null) return;
        Parcel p = Parcel.obtain();
        try {
            Bundle st = new Bundle();
            WebBackForwardList l = web.saveState(st);
            if (l == null || l.getSize() == 0) return;
            p.writeBundle(st);
            byte[] b = p.marshall();
            if (b.length > 4 * 1024 * 1024) return;
            try (FileOutputStream o = new FileOutputStream(stateFile(t.id))) { o.write(b); }
        } catch (Throwable e) {
            Dbg.d("saveState failed: " + e);
        } finally {
            p.recycle();
        }
    }

    private Bundle loadWebState(String id) {
        File f = stateFile(id);
        if (!f.exists()) return null;
        Parcel p = Parcel.obtain();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = Bake.readAll(in);
            p.unmarshall(b, 0, b.length);
            p.setDataPosition(0);
            return p.readBundle(getClassLoader());
        } catch (Throwable e) {
            Dbg.d("loadState failed: " + e);
            return null;
        } finally {
            p.recycle();
        }
    }

    private void runPendingLink() {
        final String link = pendingLink;
        pendingLink = null;
        if (link == null) return;
        Store.Tab rule = store.routeFor(link);   // link rules: this website has its own session
        if (rule != null) { openLinkIn(rule, link); return; }
        if (web != null && cur != null) { showPage(); web.loadUrl(link); return; }
        if (store.tabs.isEmpty()) {
            Toast.makeText(this, "Create a session first, then open the link again.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[store.tabs.size()];
        for (int i = 0; i < names.length; i++) names[i] = store.tabs.get(i).name;
        new AlertDialog.Builder(this).setTitle("Open link in which session?")
                .setItems(names, (d, w) -> openTab(store.tabs.get(w), link))
                .setNegativeButton("Cancel", null).show();
    }

    // =====================================================================
    // Google accounts: main session -> linked sessions
    // =====================================================================

    /** Google pages need the copied cookies first; other pages load first and sync right after. */
    private void syncLater(final Store.Tab t) {
        String h = Uri.parse(t.url == null ? "" : t.url).getHost();
        if (h != null && (h.contains("google.") || h.contains("microsoft") || h.contains("live.com") || h.contains("office.com"))) syncFromMain(t, false);
        else handler.post(() -> { if (cur == t) syncFromMain(t, false); });
    }

    // Microsoft sites whose cookies make up "being signed in" (wider than MS_URLS, used only by "Copy Microsoft accounts")
    private static final String[] MS_COPY_URLS = {
            "https://login.microsoftonline.com/", "https://login.microsoft.com/", "https://login.windows.net/",
            "https://login.live.com/", "https://account.live.com/", "https://signup.live.com/",
            "https://live.com/", "https://www.live.com/", "https://account.microsoft.com/",
            "https://microsoft.com/", "https://www.microsoft.com/", "https://microsoft365.com/", "https://www.microsoft365.com/",
            "https://office.com/", "https://www.office.com/", "https://m365.cloud.microsoft/",
            "https://outlook.live.com/", "https://outlook.office.com/", "https://outlook.office365.com/",
            "https://onedrive.live.com/", "https://teams.microsoft.com/", "https://copilot.microsoft.com/",
            "https://portal.azure.com/", "https://azure.microsoft.com/", "https://www.msn.com/",
            "https://www.bing.com/", "https://www.xbox.com/", "https://aadcdn.msauth.net/"
    };

    /** Deletes the cookies of these sites from a session (used before a copy, so the result is exactly the source's logins). */
    private void clearCookiesFor(Store.Tab t, String[] urls) {
        try {
            CookieManager c = ProfileStore.getInstance().getOrCreateProfile(t.id).getCookieManager();
            for (String u : urls) {
                String ck = c.getCookie(u);
                if (ck == null) continue;
                String hh = Uri.parse(u).getHost();
                for (String kv : ck.split(";\\s*")) {
                    int i = kv.indexOf('=');
                    if (i <= 0) continue;
                    String n = kv.substring(0, i);
                    c.setCookie(u, n + "=; Path=/; Max-Age=0");
                    if (hh == null) continue;
                    c.setCookie(u, n + "=; Path=/; Domain=" + hh + "; Max-Age=0");
                    c.setCookie(u, n + "=; Path=/; Domain=." + hh + "; Max-Age=0");
                    String[] pp = hh.split("\\.");
                    if (pp.length >= 2) c.setCookie(u, n + "=; Path=/; Domain=." + pp[pp.length - 2] + "." + pp[pp.length - 1] + "; Max-Age=0");
                }
            }
            c.flush();
        } catch (Throwable e) { Dbg.d("clear cookies failed: " + e); }
    }

    /** Copies the Microsoft logins of one session into another (replacing the target's Microsoft logins). Returns the count. */
    private int copyMicrosoftCookies(Store.Tab from, Store.Tab to) {
        if (!profilesOk || from == null || to == null || from.id.equals(to.id)) return -1;
        try {
            ProfileStore ps = ProfileStore.getInstance();
            CookieManager src = ps.getOrCreateProfile(from.id).getCookieManager();
            String[] got = new String[MS_COPY_URLS.length];
            int total = 0;
            for (int i = 0; i < MS_COPY_URLS.length; i++) {
                String ck = src.getCookie(MS_COPY_URLS[i]);
                got[i] = ck == null ? "" : ck;
                if (!got[i].isEmpty()) total++;
            }
            if (total == 0) return 0;   // nothing to copy: leave the target untouched
            clearCookiesFor(to, MS_COPY_URLS);
            CookieManager dst = ps.getOrCreateProfile(to.id).getCookieManager();
            dst.setAcceptCookie(true);
            int copied = 0;
            for (int i = 0; i < MS_COPY_URLS.length; i++) {
                if (got[i].isEmpty()) continue;
                for (String kv : got[i].split(";\\s*")) {
                    if (kv.indexOf('=') <= 0) continue;
                    dst.setCookie(MS_COPY_URLS[i], kv + "; Path=/; Secure; SameSite=None; Max-Age=31536000");
                    copied++;
                }
            }
            dst.flush();
            Dbg.d("microsoft copy: " + copied + " cookies " + from.id + " -> " + to.id);
            return copied;
        } catch (Throwable e) {
            Dbg.d("microsoft copy failed: " + e);
            return -1;
        }
    }

    /** Hold menu: pick the session that receives the Microsoft accounts of t. */
    private void pickMicrosoftTarget(Store.Tab t) {
        final ArrayList<Store.Tab> targets = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        for (Store.Tab o : store.tabs) {
            if (o.id.equals(t.id)) continue;
            targets.add(o);
            names.add((o.main ? "\u2605 " : "") + o.name);
        }
        if (targets.isEmpty()) { Toast.makeText(this, "No other session", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(this).setTitle("Copy Microsoft accounts of \"" + t.name + "\" to...")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    final Store.Tab to = targets.get(w);
                    new AlertDialog.Builder(this).setTitle("Replace Microsoft logins in \"" + to.name + "\"?")
                            .setMessage("The Microsoft accounts signed in to \"" + to.name + "\" are replaced by the ones of \""
                                    + t.name + "\". Its other logins (Google, Claude...) stay as they are, and \"" + t.name + "\" is not changed.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Copy", (d2, w2) -> {
                                int n = copyMicrosoftCookies(t, to);
                                if (n > 0) {
                                    lastSync.remove(to.id);
                                    Toast.makeText(this, "Copied " + n + " Microsoft cookies. Open \"" + to.name + "\" (reload it if it is already open).", Toast.LENGTH_LONG).show();
                                } else if (n == 0) Toast.makeText(this, "No Microsoft login found in \"" + t.name + "\". Nothing was changed.", Toast.LENGTH_LONG).show();
                                else Toast.makeText(this, "Could not copy (see bug report).", Toast.LENGTH_LONG).show();
                            }).show();
                }).setNegativeButton("Cancel", null).show();
    }

    /** Deletes the Google cookies copied into this session (used when its MAIN changes). */
    private void clearGoogleCookies(Store.Tab t) {
        try {
            CookieManager c = ProfileStore.getInstance().getOrCreateProfile(t.id).getCookieManager();
            for (String u : SYNC_URLS) {
                String ck = c.getCookie(u);
                if (ck == null) continue;
                for (String kv : ck.split(";\\s*")) {
                    int i = kv.indexOf('=');
                    if (i <= 0) continue;
                    String n = kv.substring(0, i);
                    c.setCookie(u, n + "=; Path=/; Max-Age=0");
                    c.setCookie(u, n + "=; Path=/; Domain=.google.com; Max-Age=0");
                    try {
                        String hh = Uri.parse(u).getHost();
                        if (hh != null && !hh.contains("google.")) {
                            String[] pp = hh.split("\\.");
                            if (pp.length >= 2) c.setCookie(u, n + "=; Path=/; Domain=." + pp[pp.length - 2] + "." + pp[pp.length - 1] + "; Max-Age=0");
                        }
                    } catch (Throwable ignored) { }
                }
            }
            c.flush();
        } catch (Throwable e) { Dbg.d("clear google cookies failed: " + e); }
    }

    /** Cookie domain that Google/YouTube login cookies really use, or null for other sites (Microsoft: unchanged). */
    private static String sharedDomain(String url) {
        try {
            String h = Uri.parse(url).getHost();
            if (h == null) return null;
            if (h.equals("google.com") || h.endsWith(".google.com")) return ".google.com";
            if (h.equals("youtube.com") || h.endsWith(".youtube.com")) return ".youtube.com";
        } catch (Throwable ignored) { }
        return null;
    }

    /** Google login cookies that are domain cookies (sent to every *.google.com host, incl. aistudio + API hosts). */
    private static boolean isDomainCookie(String n) {
        if (n.startsWith("__Host-")) return false;          // must stay host-only
        if (n.equals("__Secure-OSID")) return false;
        if (n.startsWith("__Secure-")) return true;         // __Secure-1PSID, -3PSID, -1PAPISID, -3PAPISID, -1PSIDTS ...
        switch (n) {
            case "SID": case "HSID": case "SSID": case "APISID": case "SAPISID":
            case "SIDCC": case "NID": case "AEC": case "SOCS": case "CONSENT":
                return true;
            default:
                return false;
        }
    }

    /** Copies the Google cookies of the MAIN session into this (linked) session. Best effort. */
    private void syncFromMain(Store.Tab t, boolean force) {
        if (!profilesOk || t == null || !t.link || t.main) return;
        Store.Tab m = store.main(t.grp);
        if (m == null || m.id.equals(t.id)) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && t.lastSync != 0 && now - t.lastSync < 20000) return;
        t.lastSync = now;
        try {
            long t0 = SystemClock.elapsedRealtime();
            ProfileStore ps = ProfileStore.getInstance();
            CookieManager src = ps.getOrCreateProfile(m.id).getCookieManager();
            StringBuilder all = new StringBuilder();
            ArrayList<String> got = new ArrayList<>();
            for (String u : SYNC_URLS) {
                String ck = src.getCookie(u);
                got.add(ck == null ? "" : ck);
                all.append(ck).append('|');
            }
            Integer h = all.toString().hashCode();
            if (h.equals(lastSync.get(t.id))) { Dbg.d("google link: unchanged, skipped"); return; }   // saves ~0.7 s per tab open
            CookieManager dst = ps.getOrCreateProfile(t.id).getCookieManager();
            int copied = 0;
            java.util.HashSet<String> seenDomain = new java.util.HashSet<>();
            for (int i = 0; i < SYNC_URLS.length; i++) {
                String u = SYNC_URLS[i], ck = got.get(i);
                if (ck.isEmpty()) continue;
                String dom = sharedDomain(u);
                for (String kv : ck.split(";\\s*")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    if (dom != null && isDomainCookie(kv.substring(0, eq))) {
                        // getCookie() drops the Domain attribute. Without it the copy is host-only (e.g. only
                        // accounts.google.com) and aistudio / gemini / clients6 APIs never see the login.
                        if (!seenDomain.add(dom + "|" + kv)) continue;
                        dst.setCookie(u, kv + "; Domain=" + dom + "; Path=/; Secure; SameSite=None; Max-Age=31536000");
                    } else {
                        dst.setCookie(u, kv + "; Path=/; Secure; SameSite=None; Max-Age=31536000");
                    }
                    copied++;
                }
            }
            dst.flush();
            lastSync.put(t.id, h);
            Dbg.d("google link: " + copied + " cookies main->" + t.id + " " + (SystemClock.elapsedRealtime() - t0) + "ms");
        } catch (Throwable e) {
            Dbg.d("google link failed: " + e);
        }
    }

    // =====================================================================
    // settings + Make APK
    // =====================================================================

    private static final String[] ICON_LABELS = { "Auto (best contrast)", "Dark", "Light" };
    private static final String[] BAR_NAMES = { "System default", "White", "Light gray", "Black", "Dark gray", "Blue", "Custom hex..." };
    private static final int[] BAR_COLORS = { 0, 0xFFFFFFFF, 0xFFE0E0E0, 0xFF000000, 0xFF303030, 0xFF1F6FEB, -1 };

    /** Status bar background + clock/icon shade, both user-defined (Android only lets apps pick dark or light icons). */
    private void applyStatusBar() {
        try {
            android.view.Window w = getWindow();
            int c = store.statusColor;
            if (c != 0) {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
                w.setStatusBarColor(c | 0xFF000000);
            }
            boolean darkIcons;
            if (store.statusIcons == 1) darkIcons = true;
            else if (store.statusIcons == 2) darkIcons = false;
            else if (c != 0) {
                double lum = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
                darkIcons = lum > 0.6;
            } else return;   // untouched system default
            View dv = w.getDecorView();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController ic = w.getInsetsController();
                if (ic != null) ic.setSystemBarsAppearance(darkIcons ? android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS : 0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            } else {
                int f = dv.getSystemUiVisibility();
                dv.setSystemUiVisibility(darkIcons ? (f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR));
            }
        } catch (Throwable t) { Dbg.d("status bar: " + t); }
    }

    private void askStatusBar() {
        new AlertDialog.Builder(this).setTitle("Status bar")
                .setItems(new String[] { "Background color...", "Clock/icons: " + ICON_LABELS[store.statusIcons] }, (d, w) -> {
                    if (w == 0) {
                        new AlertDialog.Builder(this).setTitle("Status bar color").setItems(BAR_NAMES, (d2, k) -> {
                            if (BAR_COLORS[k] == -1) {
                                askText("Color (hex, e.g. FFF3B0)", store.statusColor == 0 ? "" : String.format("%06X", store.statusColor & 0xFFFFFF), s -> {
                                    try {
                                        String h = s.trim().replace("#", "");
                                        if (h.length() != 6) throw new NumberFormatException();
                                        store.statusColor = 0xFF000000 | Integer.parseInt(h, 16);
                                        store.save(); applyStatusBar();
                                    } catch (NumberFormatException e) {
                                        Toast.makeText(this, "Use 6 hex digits, e.g. 1F6FEB", Toast.LENGTH_LONG).show();
                                    }
                                });
                            } else {
                                store.statusColor = BAR_COLORS[k];
                                store.save();
                                if (store.statusColor == 0) Toast.makeText(this, "Restart the app to restore the system color.", Toast.LENGTH_SHORT).show();
                                applyStatusBar();
                            }
                        }).setNegativeButton("Cancel", null).show();
                    } else {
                        new AlertDialog.Builder(this).setTitle("Clock/icons").setSingleChoiceItems(ICON_LABELS, store.statusIcons, (d2, k) -> {
                            store.statusIcons = k; store.save(); applyStatusBar(); d2.dismiss();
                        }).setNegativeButton("Cancel", null).show();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void showSettings() {
        Flows.load(this);
        final String[] items = {
                "Copy bug report (last 200 lines)",
                "Make APK (clone with my sessions)...",
                "Fingerprint / screen lock: " + (store.lock ? "ON" : "OFF"),
                "Home page for new sessions:\n" + store.home,
                "Downloads: " + DL_LABELS[store.dlMode],
                "Check session storage",
                "Automations: " + Flows.all.size(),
                "Fast start (uses more RAM): " + (store.fast ? "ON" : "OFF"),
                "Restore from backup...",
                "Google Security code (offline)",
                "Removed sessions (put back)",
                "Status bar color: " + (store.statusColor == 0 ? "system default" : String.format("#%06X", store.statusColor & 0xFFFFFF))
                        + "\nClock/icons: " + ICON_LABELS[store.statusIcons],
                "Readable backup for Claude (JSON + text)...",
                "API button on the session list: " + (store.hideApiAll ? "HIDDEN on all sessions" : "shown  (hold a session to hide only that one)"),
                "Link rules (website \u2192 session): " + store.routes.size(),
                "Cards (encrypted, fingerprint needed): " + Vault.count(this)
        };
        new AlertDialog.Builder(this).setTitle("Settings").setItems(items, (d, w) -> {
            if (w == 0) copyBugReport();
            else if (w == 1) askMakeApk();
            else if (w == 2) toggleLock();
            else if (w == 3) askText("Home page", store.home, s -> {
                if (!s.isEmpty()) {
                    store.home = (s.startsWith("http://") || s.startsWith("https://")) ? s : "https://" + s;
                    store.save();
                }
            });
            else if (w == 4) new AlertDialog.Builder(this).setTitle("Downloads")
                    .setSingleChoiceItems(DL_LABELS, store.dlMode, (d2, k) -> {
                        store.dlMode = k;
                        store.save();
                        d2.dismiss();
                        Toast.makeText(this, "Downloads: " + DL_LABELS[k], Toast.LENGTH_SHORT).show();
                    }).setNegativeButton("Cancel", null).show();
            else if (w == 6) showFlows();
            else if (w == 8) askRestore();
            else if (w == 9) openSecurityCode();
            else if (w == 10) showParked();
            else if (w == 11) askStatusBar();
            else if (w == 12) askReadable();
            else if (w == 13) {
                store.hideApiAll = !store.hideApiAll;
                store.save();
                refreshList();
                Toast.makeText(this, store.hideApiAll
                        ? "API button hidden on all sessions. Hold a session > \"API chat...\" still opens it."
                        : "API button shown again (except sessions you hid one by one).", Toast.LENGTH_LONG).show();
            }
            else if (w == 14) showRoutes();
            else if (w == 15) showCards();
            else if (w == 7) {
                store.fast = !store.fast;
                store.save();
                keepAlive();
                if (store.fast) preload(); else dropHidden(false);
                Toast.makeText(this, "Fast start: " + (store.fast ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
            }
            else new AlertDialog.Builder(this).setTitle("Session storage")
                    .setMessage(Bake.describe(this, store)).setPositiveButton("OK", null).show();
        }).show();
    }


    /** Opens Google's offline Security code screen (native gms activity). */
    private void openSecurityCode() {
        final String comp = "com.google.android.gms/.auth.account.otp.OtpActivity";
        try {
            Intent in = new Intent().setClassName("com.google.android.gms", "com.google.android.gms.auth.account.otp.OtpActivity");
            in.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(in);
        } catch (Throwable e) {
            new Thread(() -> {
                String o = Sh.waitReady(3000) ? Sh.run("am start -n " + comp) : "Shizuku not ready";
                Dbg.d("security code: " + o);
                runOnUiThread(() -> Toast.makeText(this, o.contains("Error") || o.contains("not ready") ? "Could not open: " + o : "Opening...", Toast.LENGTH_LONG).show());
            }).start();
        }
    }

    // ---------------- hidden pages (switching back is instant; all dropped when RAM is short) ----------------
    private static final int MAX_HIDDEN = 4;
    private long tapAt;
    private String tapId = "";
    private boolean tStart, tVis, tFin, preloading;
    private static final long HIDDEN_GRACE_MS = 30000;
    private static final class Hid { WebView web; WebView popup; CookieManager cookies; boolean pinned; final long since = SystemClock.elapsedRealtime(); }
    private final java.util.LinkedHashMap<String, Hid> hidden = new java.util.LinkedHashMap<>();
    private boolean destroying;

    /** Pinned = its page is never unloaded for RAM and never sees you leave (Qwen forgets the chat otherwise). */
    private static boolean pinned(Store.Tab t) {
        if (t == null) return false;
        if (t.pin == 1) return true;
        if (t.pin == 2) return false;
        return t.url != null && t.url.toLowerCase(Locale.ROOT).contains("qwen");
    }

    /** @param gentle true: keep pages that are still loading or were hidden less than 30 s ago. */
    private void dropHidden(boolean gentle) {
        long now = SystemClock.elapsedRealtime();
        int dropped = 0, kept = 0;
        for (java.util.Iterator<Hid> it = hidden.values().iterator(); it.hasNext(); ) {
            Hid h = it.next();
            if (h.pinned && !destroying) { kept++; continue; }   // pinned pages stay, whatever the RAM
            if (gentle) {
                boolean busy = false;
                try { busy = h.web.getProgress() < 100; } catch (Throwable ignored) { }
                if (busy || now - h.since < HIDDEN_GRACE_MS) { kept++; continue; }
            }
            try { if (h.cookies != null) h.cookies.flush(); } catch (Throwable ignored) { }   // save logins before the page goes
            try { h.web.destroy(); } catch (Throwable ignored) { }
            if (h.popup != null) { try { h.popup.destroy(); } catch (Throwable ignored) { } }
            it.remove();
            dropped++;
        }
        if (dropped > 0 || kept > 0) Dbg.d("dropped " + dropped + " hidden page(s)" + (kept > 0 ? ", kept " + kept + " (loading or new)" : ""));
    }

    private void dropHidden(String id) {
        Hid h = hidden.remove(id);
        if (h != null) {
            try { h.web.destroy(); } catch (Throwable ignored) { }
            if (h.popup != null) { try { h.popup.destroy(); } catch (Throwable ignored) { } }
        }
    }

    private void dropHiddenView(WebView v) {
        for (java.util.Iterator<Hid> it = hidden.values().iterator(); it.hasNext(); ) {
            Hid h = it.next();
            if (h.web == v) { it.remove(); try { v.destroy(); } catch (Throwable ignored) { } }
        }
    }

    private void askNotif() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !has("android.permission.POST_NOTIFICATIONS"))
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
    }

    // ---------------- Automations (flows): editor ----------------
    static volatile MainActivity inst;     // used by Engine
    static volatile boolean fg;
    private final android.os.Handler autoH = new android.os.Handler(android.os.Looper.getMainLooper());

    private void showFlows() {
        askNotif();
        Flows.load(this);
        Flows.refreshNames(this);
        final ArrayList<String> it = new ArrayList<>();
        final ArrayList<Runnable> act = new ArrayList<>();
        it.add("Change ALL automations: message + last / new chat...");
        act.add(this::bulkFlows);
        for (final Flows.Flow f : Flows.all) {
            it.add(f.name + "\n" + String.format(java.util.Locale.US, "%02d:%02d", f.h, f.m) + (f.daily ? " daily" : " once")
                    + "  -  " + (f.on ? "ON" : "OFF"));
            act.add(() -> editFlow(f));
        }
        it.add("+ New automation");
        act.add(() -> pickSession(null, null));
        it.add("Phone unlock pattern: " + (Auto.pat(this).isEmpty() ? "not set" : "set"));
        act.add(() -> askText("Pattern dots 1-9 (1 2 3 / 4 5 6 / 7 8 9). Empty = none", "", s -> {
            boolean ok = s.isEmpty() || (s.matches("[1-9]{2,9}") && s.chars().distinct().count() == s.length());
            if (ok) Auto.p(this).edit().putString("pat", s).apply();
            else Toast.makeText(this, "Digits 1-9, no repeats.", Toast.LENGTH_LONG).show();
            showFlows();
        }));
        it.add("Shizuku: " + (Sh.granted() ? "ready" : Sh.running() ? "running, tap to allow AB" : "not running"));
        act.add(() -> {
            if (Sh.granted()) Toast.makeText(this, "Shizuku is ready.", Toast.LENGTH_SHORT).show();
            else if (Sh.running()) Sh.request(100);
            else Toast.makeText(this, "Start Shizuku first (Wireless debugging).", Toast.LENGTH_LONG).show();
        });
        new AlertDialog.Builder(this).setTitle("Automations")
                .setItems(it.toArray(new String[0]), (d, w) -> act.get(w).run())
                .setNegativeButton("Close", null).show();
    }

    /** f == null: choose the session for a NEW automation. Otherwise change the session of f. */
    /** Dropdown of the session's recent chats (newest first), new chat, or a typed link. */
    private void pickChat(String sid, final String current, final TextCallback cb) {
        Store.Tab t = store.byId(sid);
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<String> urls = new ArrayList<>();
        names.add("New chat each time"); urls.add("");
        names.add("LATEST chat (always the newest one, looked up when it runs)" + (Flows.isLast(current) ? "  \u2713" : "")); urls.add(Flows.LAST);
        if (t != null) for (String[] c : t.chats) {
            long ms = 0; try { ms = Long.parseLong(c[2]); } catch (Exception ignored) { }
            String nm = c[1].isEmpty() ? c[0].substring(c[0].lastIndexOf('/') + 1) : c[1];
            names.add(nm + (ms > 0 ? "  \u00B7  " + usedText(ms) : "") + (c[0].equals(current) ? "  \u2713" : ""));
            urls.add(c[0]);
        }
        names.add("Type a link...");
        new AlertDialog.Builder(this).setTitle("Chat to continue")
                .setItems(names.toArray(new String[0]), (d, k) -> {
                    if (k == names.size() - 1) askText("Chat link to continue (empty = new chat)", current, v -> cb.ok(v.trim()));
                    else cb.ok(urls.get(k));
                }).setNegativeButton("Cancel", null).show();
    }

    /** Multi-line text box (a message can have several lines). Empty OK = empty string. */
    private void askMessage(String title, String initial, final TextCallback cb) {
        final EditText e = Ui.multi(new EditText(this), 3);   // Enter = new line; grows with the text
        e.setText(initial);
        e.setSelection(e.getText().length());
        new AlertDialog.Builder(this).setTitle(title).setView(Ui.scroll(this, Ui.frame(this, e)))
                .setPositiveButton("OK", (d, w) -> cb.ok(e.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    private static String oneLine(String m) {
        String x = m.replace("\n", "  \u21B5  ");
        return x.length() > 70 ? x.substring(0, 70) + "..." : x;
    }

    /** Automations > "Change ALL": your two messages + one tap to put them on every automation. */
    private void bulkFlows() {
        Flows.load(this);
        final ArrayList<String> l = new ArrayList<>();
        final ArrayList<Runnable> a = new ArrayList<>();
        l.add("ALL  >  LAST chat of each session\n" + oneLine(Auto.msgLast(this)));
        a.add(() -> confirmBulk(1));
        l.add("ALL  >  NEW chat\n" + oneLine(Auto.msgNew(this)));
        a.add(() -> confirmBulk(2));
        l.add("Only the messages (each automation keeps its own chat)");
        a.add(() -> confirmBulk(3));
        l.add("Edit the LAST chat message:\n" + oneLine(Auto.msgLast(this)));
        a.add(() -> askMessage("Message for the LAST chat (empty = \"" + Auto.LAST_MSG + "\")", Auto.msgLast(this), v -> { Auto.setMsgLast(this, v); bulkFlows(); }));
        l.add("Edit the NEW chat message:\n" + oneLine(Auto.msgNew(this)));
        a.add(() -> askMessage("Message for a NEW chat (empty = the original one)", Auto.msgNew(this), v -> { Auto.setMsgNew(this, v); bulkFlows(); }));
        new AlertDialog.Builder(this).setTitle("Change ALL automations")
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Back", (d, w) -> showFlows()).show();
    }

    private void confirmBulk(final int mode) {
        final int n = Flows.all.size();
        if (n == 0) {
            Toast.makeText(this, "No automations yet. Your two messages are saved and used for new ones.", Toast.LENGTH_LONG).show();
            bulkFlows();
            return;
        }
        String what = mode == 1 ? "continue the LAST chat of their session with:\n" + Auto.msgLast(this)
                : mode == 2 ? "open a NEW chat with:\n" + Auto.msgNew(this)
                : "keep their own chat; last-chat ones get:\n" + Auto.msgLast(this) + "\n\nnew-chat ones get:\n" + Auto.msgNew(this);
        new AlertDialog.Builder(this).setTitle("Change " + n + (n == 1 ? " automation?" : " automations?"))
                .setMessage("All of them will " + what + "\n\nTime, ON/OFF, repeat and the other blocks stay as they are. "
                        + "Then edit any single automation to make it different.")
                .setPositiveButton("Change all", (d, w) -> {
                    String r = Flows.applyAll(this, mode, store);
                    Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                    showFlows();
                })
                .setNegativeButton("Cancel", (d, w) -> bulkFlows()).show();
    }

    private void pickSession(final Flows.Flow f, final Runnable again) {
        final int n = store.tabs.size();
        String[] names = new String[n];
        for (int i = 0; i < n; i++) names[i] = store.tabs.get(i).name;
        new AlertDialog.Builder(this).setTitle("Session").setItems(names, (d, k) -> {
            Store.Tab t = store.tabs.get(k);
            if (f == null) { editFlow(Flows.create(this, t.id, t.name, "")); }
            else { f.sid = t.id; f.sname = t.name; again.run(); }
        }).setNegativeButton("Cancel", null).show();
    }

    /** Page menu: automate the chat that is open (its link is kept, so the message goes to THIS chat). */
    private void automateHere() {
        if (cur == null) return;
        automateFor(cur, web != null ? web.getUrl() : cur.url);
    }

    /** Session list (hold a session): automate its last chat. */
    private void automateTab(Store.Tab t) { automateFor(t, Flows.LAST); }

    /** New automation; if the session has a running limit it starts at the moment the limit ends. */
    private Flows.Flow newFlowFor(Store.Tab t, String url, long lim) {
        Flows.Flow f = Flows.create(this, t.id, t.name, url);
        if (lim > 0) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(lim);
            f.h = c.get(java.util.Calendar.HOUR_OF_DAY);
            f.m = c.get(java.util.Calendar.MINUTE);
            f.daily = false;
            Flows.save(this);
            Auto.scheduleOne(this, f);
        }
        return f;
    }

    private void automateFor(final Store.Tab t, String u) {
        final String url = Flows.isLast(u) ? Flows.LAST : (u != null && u.contains("claude.ai/chat/")) ? u.split("[?#]")[0] : "";
        final long lim = t.limitUntil > System.currentTimeMillis() ? t.limitUntil : 0;
        Flows.load(this);
        askNotif();
        final Flows.Flow same = Flows.find(t.id, url);
        if (Flows.all.isEmpty()) { editFlow(newFlowFor(t, url, lim)); return; }
        final ArrayList<String> l = new ArrayList<>();
        final ArrayList<Runnable> a = new ArrayList<>();
        l.add((Flows.isLast(url) ? "New automation for the LATEST chat" : "New automation for this chat") + (lim > 0 ? " at " + limitText(lim) + " (limit ends)" : ""));
        a.add(() -> editFlow(same != null ? same : newFlowFor(t, url, lim)));
        for (final Flows.Flow f : Flows.all) {
            l.add("Add this chat to: " + f.name + "  [" + Flows.when(f) + "]");
            a.add(() -> {
                Flows.Step st = new Flows.Step("send");
                st.sid = t.id; st.sname = t.name; st.url = url;
                st.msg = url.isEmpty() ? Auto.msgNew(this) : Auto.msgLast(this);
                int at = f.steps.size();
                for (int i = 0; i < f.steps.size(); i++) if (f.steps.get(i).type.equals("send")) at = i + 1;
                f.steps.add(at, st);
                Flows.save(this);
                Toast.makeText(this, "Added after the last send block.", Toast.LENGTH_SHORT).show();
                editFlow(f);
            });
        }
        new AlertDialog.Builder(this).setTitle("Automate this chat")
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Cancel", null).show();
    }

    private void editFlow(final Flows.Flow f) {
        Flows.refreshNames(this);
        final ArrayList<String> it = new ArrayList<>();
        final ArrayList<Runnable> act = new ArrayList<>();
        final Runnable again = () -> { Flows.save(this); Auto.scheduleOne(this, f); editFlow(f); };
        it.add("Name: " + f.name);
        act.add(() -> askText("Name", f.name, s -> { if (!s.isEmpty()) f.name = s; again.run(); }));
        it.add("Enabled: " + (f.on ? "ON" : "OFF"));
        act.add(() -> { f.on = !f.on; again.run(); });
        StringBuilder others = new StringBuilder();
        for (Flows.Flow o : Flows.all) if (o != f && o.on) others.append(others.length() > 0 ? ", " : "").append(String.format(java.util.Locale.US, "%02d:%02d", o.h, o.m));
        it.add(String.format(java.util.Locale.US, "Time: %02d:%02d", f.h, f.m) + (others.length() > 0 ? "   (others ON: " + others + ")" : ""));
        act.add(() -> new android.app.TimePickerDialog(this, (v, h, m) -> { f.h = h; f.m = m; again.run(); }, f.h, f.m, true).show());
        it.add("Repeat: " + (f.daily ? "every day" : "one time"));
        act.add(() -> { f.daily = !f.daily; again.run(); });
        it.add("Session: " + f.sname);
        act.add(() -> pickSession(f, again));
        it.add("Chat link: " + Flows.urlText(f.url, "(new chat each time)"));
        act.add(() -> pickChat(f.sid, f.url, u -> { f.url = u; again.run(); }));
        it.add("Message: " + f.msg);
        act.add(() -> askMessage("Message", f.msg, s -> { if (!s.isEmpty()) f.msg = s; again.run(); }));
        for (int i = 0; i < f.steps.size(); i++) {
            final int idx = i;
            it.add((i + 1) + ". " + Flows.label(f.steps.get(i)));
            act.add(() -> editStep(f, idx, again));
        }
        it.add("+ Add block");
        act.add(() -> {
            String[] l = new String[Flows.TYPES.length];
            for (int i = 0; i < l.length; i++) l[i] = Flows.TYPES[i][1];
            new AlertDialog.Builder(this).setTitle("Add block").setItems(l, (d, k) -> {
                f.steps.add(new Flows.Step(Flows.TYPES[k][0]));
                again.run();
            }).setNegativeButton("Cancel", (d, k) -> editFlow(f)).show();
        });
        it.add("Reset blocks to my default");
        act.add(() -> { Flows.applyDefault(this, f); again.run(); });
        it.add("Save these blocks as the default for new automations");
        act.add(() -> {
            Flows.saveTemplate(this, f);
            Toast.makeText(this, "Saved. New automations start with these blocks.", Toast.LENGTH_LONG).show();
            editFlow(f);
        });
        it.add("Run now (test)");
        act.add(() -> {
            Flows.save(this);
            Toast.makeText(this, "Running: " + f.name, Toast.LENGTH_SHORT).show();
            Engine.start(this, f.id, true);
        });
        it.add("Delete this automation");
        act.add(() -> new AlertDialog.Builder(this).setTitle("Delete \"" + f.name + "\"?")
                .setPositiveButton("Delete", (d, w) -> { Flows.remove(this, f); showFlows(); })
                .setNegativeButton("Cancel", (d, w) -> editFlow(f)).show());
        new AlertDialog.Builder(this).setTitle(f.name)
                .setItems(it.toArray(new String[0]), (d, w) -> act.get(w).run())
                .setPositiveButton("Done", (d, w) -> { Flows.save(this); Auto.scheduleOne(this, f); })
                .show();
    }

    private void editStep(final Flows.Flow f, final int idx, final Runnable again) {
        final Flows.Step s = f.steps.get(idx);
        final ArrayList<String> l = new ArrayList<>();
        final ArrayList<Runnable> a = new ArrayList<>();
        if (Flows.hasNum(s.type)) {
            l.add("Seconds: " + s.num);
            a.add(() -> askText("Seconds", String.valueOf(s.num), v -> {
                try { s.num = Math.max(1, Math.min(600, Integer.parseInt(v.trim()))); } catch (Exception ignored) { }
                again.run();
            }));
        }
        if (s.type.equals("send")) {
            l.add("Session: " + (s.sid.isEmpty() ? "same as the automation (" + f.sname + ")" : s.sname));
            a.add(() -> pickStepSession(s, again));
            l.add("Chat link: " + (s.sid.isEmpty() ? "(the automation's link)" : Flows.urlText(s.url, "(new chat)")));
            a.add(() -> {
                if (s.sid.isEmpty()) { Toast.makeText(this, "Choose a session for this block first.", Toast.LENGTH_LONG).show(); again.run(); }
                else pickChat(s.sid, s.url, u -> { s.url = u; again.run(); });
            });
            l.add("Message: " + (s.msg.isEmpty() ? "(the automation's: " + f.msg + ")" : s.msg));
            a.add(() -> askMessage("Message (empty = the automation's)", s.msg, v -> { s.msg = v.trim(); again.run(); }));
        }
        if (s.type.equals("shortcut")) {
            l.add("Choose shortcut / app: " + (s.label.isEmpty() ? "(none)" : s.label));
            a.add(() -> pickShortcut(s, again));
        }
        l.add("Only if: " + Flows.condText(s));
        a.add(() -> pickCond(s, again));
        if (f.steps.size() > 1) {
            l.add("Move to step number...");
            a.add(() -> {
                final int n = f.steps.size();
                String[] pos = new String[n];
                for (int i = 0; i < n; i++) {
                    pos[i] = "Step " + (i + 1) + (i == idx ? "  (now here)" : "  -  " + Flows.label(f.steps.get(i)));
                }
                new AlertDialog.Builder(this).setTitle("Move to which step number?").setItems(pos, (d, k) -> {
                    if (k != idx) { Flows.Step mv = f.steps.remove(idx); f.steps.add(k, mv); }
                    again.run();
                }).setNegativeButton("Cancel", (d, k) -> again.run()).show();
            });
        }
        l.add("Delete block");
        a.add(() -> { f.steps.remove(idx); again.run(); });
        new AlertDialog.Builder(this).setTitle((idx + 1) + ". " + Flows.typeLabel(s.type))
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Back", (d, w) -> editFlow(f)).show();
    }

    private void pickStepSession(final Flows.Step st, final Runnable again) {
        final int n = store.tabs.size();
        String[] names = new String[n + 1];
        names[0] = "(same as the automation)";
        for (int i = 0; i < n; i++) names[i + 1] = store.tabs.get(i).name;
        new AlertDialog.Builder(this).setTitle("Session for this block").setItems(names, (d, k) -> {
            if (k == 0) { st.sid = ""; st.sname = ""; st.url = ""; }
            else { Store.Tab t = store.tabs.get(k - 1); st.sid = t.id; st.sname = t.name; }
            again.run();
        }).setNegativeButton("Cancel", (d, k) -> again.run()).show();
    }

    private Flows.Step scStep;
    private Runnable scAgain;

    /** Lists the shortcuts apps offer (the same list Tasker / Automate show) and all launchable apps. */
    private void pickShortcut(final Flows.Step st, final Runnable again) {
        final PackageManager pm = getPackageManager();
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<android.content.ComponentName> cns = new ArrayList<>();
        final ArrayList<Boolean> isSc = new ArrayList<>();
        try {
            java.util.List<android.content.pm.ResolveInfo> sc = pm.queryIntentActivities(new Intent(Intent.ACTION_CREATE_SHORTCUT), 0);
            for (android.content.pm.ResolveInfo ri : sc) {
                names.add("Shortcut: " + ri.activityInfo.applicationInfo.loadLabel(pm) + " / " + ri.loadLabel(pm));
                cns.add(new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                isSc.add(true);
            }
            Intent li = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(li, 0);
            java.util.Collections.sort(apps, (x, y) -> x.loadLabel(pm).toString().compareToIgnoreCase(y.loadLabel(pm).toString()));
            for (android.content.pm.ResolveInfo ri : apps) {
                names.add("Open app: " + ri.loadLabel(pm));
                cns.add(new android.content.ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                isSc.add(false);
            }
        } catch (Throwable e) { Dbg.d("shortcut list failed: " + e); }
        new AlertDialog.Builder(this).setTitle("Shortcut or app")
                .setItems(names.toArray(new String[0]), (d, k) -> {
                    android.content.ComponentName cn = cns.get(k);
                    if (isSc.get(k)) {
                        scStep = st; scAgain = again;
                        try { startActivityForResult(new Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(cn), REQ_SC); }
                        catch (Throwable e) { Toast.makeText(this, "Could not open it.", Toast.LENGTH_LONG).show(); again.run(); }
                    } else {
                        st.data = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                                .setComponent(cn).toUri(Intent.URI_INTENT_SCHEME);
                        st.label = names.get(k).replace("Open app: ", "Open ");
                        again.run();
                    }
                }).setNegativeButton("Cancel", (d, k) -> again.run()).show();
    }

    private void pickCond(final Flows.Step s, final Runnable again) {
        final ArrayList<String> l = new ArrayList<>();
        l.add("(always)");
        for (String[] c : Flows.CONDS) { l.add("only if " + c[1]); l.add("only if NOT " + c[1]); }
        new AlertDialog.Builder(this).setTitle("Run this block")
                .setItems(l.toArray(new String[0]), (d, k) -> {
                    if (k == 0) { s.cond = ""; s.not = false; }
                    else { s.cond = Flows.CONDS[(k - 1) / 2][0]; s.not = (k - 1) % 2 == 1; }
                    again.run();
                }).setNegativeButton("Cancel", (d, k) -> again.run()).show();
    }

    // ---------------- Automations: what the engine asks this screen to do ----------------

    private static final String SEND_JS = "(function(){try{"
            + "var p=location.pathname;"
            + "if(p.indexOf('/login')==0)return 'login';"
            + "var chat=CHATMODE;"
            + "var ed=document.querySelector('div.ProseMirror[contenteditable=\"true\"]')"
            + "||document.querySelector('div[contenteditable=\"true\"]')||document.querySelector('textarea');"
            + "if(window.__arClicked){"
            + "if(!chat)return p.indexOf('/chat/')==0?'sent':'clicked';"
            + "var t0=ed?((ed.value!==undefined?ed.value:ed.innerText)||''):'';"
            + "return t0.trim()?'clicked':'sent';}"
            + "if(chat){if(p.indexOf('/chat/')!=0)return 'wait';}"
            + "else if(p.indexOf('/new')!=0&&p!=='/')return 'wait';"
            + "if(!ed)return 'wait';"
            + "var txt=(ed.value!==undefined?ed.value:ed.innerText)||'';"
            + "if(!txt.trim()){"
            + "if((window.__arTyped||0)>=3)return 'empty';"
            + "if(window.__arAt&&Date.now()-window.__arAt<10000)return 'typed';"
            + "window.__arTyped=(window.__arTyped||0)+1;window.__arAt=Date.now();ed.focus();"
            + "if(ed.tagName!='TEXTAREA')document.execCommand('selectAll',false,null);"
            + "if(ed.tagName=='TEXTAREA'){var st=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;"
            + "st.call(ed,MSG);ed.dispatchEvent(new Event('input',{bubbles:true}));}"
            + "else{document.execCommand('insertText',false,MSG);}"
            + "return 'typed';}"
            + "var b=null,bs=document.querySelectorAll('button');"
            + "for(var i=0;i<bs.length;i++){var l=(bs[i].getAttribute('aria-label')||'')+' '+(bs[i].getAttribute('data-testid')||'');"
            + "if(/send|submit/i.test(l)&&!bs[i].disabled){b=bs[i];break;}}"
            + "if(!b){var c=ed;for(var k=0;k<5&&c.parentElement;k++)c=c.parentElement;"
            + "var er=ed.getBoundingClientRect(),best=-1,cb=c.querySelectorAll('button');"
            + "for(var j=0;j<cb.length;j++){var r=cb[j].getBoundingClientRect();"
            + "if(!cb[j].disabled&&r.width>0&&r.top>=er.top-10&&r.left>best){best=r.left;b=cb[j];}}}"
            + "if(b){b.click();window.__arClicked=true;return 'clicked';}"
            + "var n=[];for(var m=0;m<bs.length;m++)n.push((bs[m].getAttribute('aria-label')||'?').slice(0,20)+(bs[m].disabled?'(d)':''));"
            + "return 'nobtn:'+n.join('|');"
            + "}catch(e){return 'err '+e;}})()";

    private java.util.function.Consumer<String> sendCb;
    private java.util.function.Consumer<Boolean> askCb;
    private AlertDialog askDlg;
    private boolean sendWasFg;
    private int sendTries;

    void engWindow(boolean on) {
        try {
            setShowWhenLocked(on);
            setTurnScreenOn(on);
            if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) { }
    }

    /** "Sending to: name" with a countdown. OK or timeout = go on, Cancel = stop everything. */
    void engAsk(final String name, final int secs, java.util.function.Consumer<Boolean> cb) {
        if (askCb != null) { cb.accept(true); return; }
        engWindow(true);
        askCb = cb;
        final int[] left = { secs };
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle("AB automation")
                .setMessage("Sending to: " + name + "\nStarting in " + secs + " s")
                .setCancelable(false)
                .setPositiveButton("OK", (d, w) -> askDone(true))
                .setNegativeButton("Cancel", (d, w) -> askDone(false)).create();
        askDlg = dlg;
        dlg.show();
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (askDlg != dlg) return;
            left[0]--;
            if (left[0] <= 0) { askDone(true); return; }
            dlg.setMessage("Sending to: " + name + "\nStarting in " + left[0] + " s");
            autoH.postDelayed(tick[0], 1000);
        };
        autoH.postDelayed(tick[0], 1000);
    }

    private void askDone(boolean ok) {
        java.util.function.Consumer<Boolean> cb = askCb;
        AlertDialog d = askDlg;
        askCb = null;
        askDlg = null;
        if (d != null) { try { d.dismiss(); } catch (Throwable ignored) { } }
        if (cb != null) cb.accept(ok);
    }

    /** Open the session on the chat link (or a new chat), type the message, press send, close the page. */
    void engSend(final Flows.Flow f, final boolean wasFg, final boolean manual, java.util.function.Consumer<String> cb) {
        final Store.Tab t = store.byId(f.sid);
        if (t == null) { cb.accept("FAILED: the session no longer exists"); return; }
        if (store.lock && deviceSecure() && !manual) { cb.accept("FAILED: the app lock is ON"); return; }
        if (sendCb != null) { cb.accept("FAILED: already sending"); return; }
        f.sname = t.name;
        dropHidden(false);
        engWindow(true);
        sendCb = cb;
        sendWasFg = wasFg;
        sendTries = 0;
        final boolean chat = f.url != null && f.url.contains("/chat/");
        Dbg.d("flow: send " + f.name + " session=" + t.id + (chat ? " continue " + Dbg.url(f.url) : " new chat"));
        openTab(t, chat ? f.url : "https://claude.ai/new");
        final String script = SEND_JS.replace("MSG", org.json.JSONObject.quote(f.msg))
                .replace("CHATMODE", chat ? "true" : "false");
        final Runnable[] poll = new Runnable[1];
        final String[] last = { "" };
        poll[0] = () -> {
            if (sendCb == null) return;
            if (web == null || cur != t) { sendDone("FAILED: page gone"); return; }
            sendTries++;
            web.evaluateJavascript(script, r -> {
                if (sendCb == null) return;
                String res = r == null ? "" : r.replace("\"", "");
                if (!res.equals(last[0])) { last[0] = res; Dbg.d("flow: try " + sendTries + " -> " + res); }
                if (res.equals("sent")) {
                    autoH.postDelayed(() -> sendDone("sent"), 5000);
                } else if (res.equals("login")) {
                    sendDone("FAILED: session is logged out");
                } else if (res.equals("empty")) {
                    sendDone("FAILED: could not put text in the box (limit reached?)");
                } else if (sendTries >= 75) {
                    sendDone("FAILED: not sent, last=" + res);
                } else {
                    autoH.postDelayed(poll[0], 2000);
                }
            });
        };
        autoH.postDelayed(poll[0], 6000);
    }

    private void sendDone(String why) {
        java.util.function.Consumer<String> cb = sendCb;
        if (cb == null) return;
        sendCb = null;
        autoH.removeCallbacksAndMessages(null);
        Dbg.d("flow: send end " + why);
        if (web != null) closePage("flow " + why);
        if (!sendWasFg) moveTaskToBack(true);
        engWindow(false);
        cb.accept(why);
    }

    /** Stop button / timeout: release whatever the engine is waiting for. */
    void engAbort() {
        if (askCb != null) askDone(false);
        if (sendCb != null) sendDone("STOPPED by you");
    }

    private void toggleLock() {
        if (!store.lock && !deviceSecure()) {
            Toast.makeText(this, "Set a screen lock or fingerprint in the phone's Settings first.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        store.lock = !store.lock;
        store.save();
        Toast.makeText(this, "Lock " + (store.lock ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
    }

    private void askRestore() {
        new AlertDialog.Builder(this).setTitle("Restore from backup")
                .setMessage("Replaces EVERYTHING in this app (sessions, logins, bookmarks, settings, automations) "
                        + "with the backup file. The app closes; open it again afterwards.")
                .setPositiveButton("Choose file", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                    try { startActivityForResult(i, REQ_RESTORE); }
                    catch (Exception e) { Toast.makeText(this, "No file picker found.", Toast.LENGTH_LONG).show(); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void doRestore(final Uri u) {
        dropHidden(false);
        if (cur != null || web != null) closePage("restore");
        final AlertDialog wait = new AlertDialog.Builder(this)
                .setTitle("Restore").setMessage("Please wait...").setCancelable(false).show();
        new Thread(() -> {
            String err = null;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                Backup.stage(this, in);
            } catch (Throwable e) {
                err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
            final String er = err;
            runOnUiThread(() -> {
                try { wait.dismiss(); } catch (Exception ignored) { }
                if (er != null) {
                    new AlertDialog.Builder(this).setTitle("Restore failed").setMessage(er).setPositiveButton("OK", null).show();
                } else {
                    new AlertDialog.Builder(this).setTitle("Restore").setCancelable(false)
                            .setMessage("Backup ready. The app will close now; open it again to finish. "
                                    + "Then start Shizuku and allow it again if you use it.")
                            .setPositiveButton("Close app", (d, w) -> { finishAffinity(); android.os.Process.killProcess(android.os.Process.myPid()); })
                            .show();
                }
            });
        }).start();
    }

    /** Opens the API chat screen of this session (its own Activity; the web page is untouched). */
    private void openApi(Store.Tab t) {
        try {
            Intent i = new Intent(this, ApiActivity.class);
            i.putExtra("sid", t.id).putExtra("name", t.name).putExtra("url", t.url == null ? "" : t.url);
            startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(this, "Cannot open API chat: " + e.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    private void askReadable() {
        new AlertDialog.Builder(this).setTitle("Readable backup")
                .setMessage("Saves 2 files in Downloads: a .json with everything (sessions, folders, bookmarks, automations, "
                        + "which Claude / ChatGPT account each session is signed in to, the list of cookies) and a short .txt summary. "
                        + "It cannot restore anything: it is only to read.\n\n"
                        + "SAFE: cookie names only, no cookie values, no unlock pattern. This is the one to send to Claude.\n\n"
                        + "FULL: also the cookie values and the unlock pattern = your live logins. Keep it private, never upload it.\n\n"
                        + "To read the accounts, each signed-in Claude / ChatGPT session is opened invisibly for a few seconds "
                        + "(can take a minute). Any open page is closed.")
                .setPositiveButton("Safe", (d, w) -> makeReadable(false))
                .setNeutralButton("Full (private)", (d, w) -> makeReadable(true))
                .setNegativeButton("Cancel", null).show();
    }

    private void makeReadable(final boolean full) {
        Dbg.d("readable backup start full=" + full);
        dropHidden(false);
        if (cur != null || web != null) closePage("readable");
        if (profilesOk) {   // push cookies to disk first
            for (Store.Tab t : store.all()) {
                try {
                    Profile p = ProfileStore.getInstance().getProfile(t.id);
                    if (p != null) p.getCookieManager().flush();
                } catch (Throwable ignored) { }
            }
        }
        store.save();
        Flows.load(this);
        final AlertDialog wait = new AlertDialog.Builder(this)
                .setTitle("Readable backup").setMessage("Starting...").setCancelable(false).show();
        Report.run(this, store, profilesOk, full,
                s -> { try { wait.setMessage(s); } catch (Throwable ignored) { } },
                (where, err) -> {
                    try { wait.dismiss(); } catch (Exception ignored) { }
                    Dbg.d("readable backup end " + (err == null ? "ok" : "failed: " + err));
                    new AlertDialog.Builder(this).setTitle(err == null ? "Readable backup saved" : "Readable backup failed")
                            .setMessage(err == null
                                    ? where + "\n\n" + (full
                                            ? "This is the FULL one: it contains your logins. Do not send it to anyone."
                                            : "Send the .json file to Claude.")
                                    : err)
                            .setPositiveButton("OK", null).show();
                });
    }

    private void askMakeApk() {
        new AlertDialog.Builder(this)
                .setTitle("Make APK")
                .setMessage("Builds a signed copy of this app in Downloads, with your sessions, names and settings inside. "
                        + "WITH logins it also carries cookies, automations and everything else, restored on first start. "
                        + "It installs over the old app as an update, or on another phone as a fresh install.\n\n"
                        + "WITH logins: everyone who has the APK file gets your logged-in accounts. Keep it private.\n\n"
                        + "Any open page is closed while building.")
                .setPositiveButton("With logins", (d, w) -> makeApk(true))
                .setNeutralButton("Without logins", (d, w) -> makeApk(false))
                .setNegativeButton("Cancel", null).show();
    }

    private void makeApk(final boolean withLogins) {
        Dbg.d("makeApk start withLogins=" + withLogins);
        dropHidden(false);
        if (cur != null || web != null) closePage("makeapk");
        if (profilesOk) {   // push cookies to disk before copying
            for (Store.Tab t : store.tabs) {
                try {
                    Profile p = ProfileStore.getInstance().getProfile(t.id);
                    if (p != null) p.getCookieManager().flush();
                } catch (Throwable ignored) { }
            }
        }
        store.save();
        Flows.load(this);
        final String json = store.exportJson(true);
        final String cookieJson = withLogins ? Backup.collectCookies(store, profilesOk) : "{}";
        final AlertDialog wait = new AlertDialog.Builder(this)
                .setTitle("Making APK").setMessage("Please wait, this can take a minute...")
                .setCancelable(false).show();
        new Thread(() -> {
            String msg;
            try {
                File zip = null;
                String note = "";
                if (withLogins) {
                    Thread.sleep(1500);   // let WebView finish writing to disk
                    zip = Backup.buildZip(this, store, cookieJson);
                    note = "\n\n" + Bake.note;
                }
                msg = Cloner.make(this, json, zip) + note;
            } catch (Throwable e) {
                msg = "Failed: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            final String m = msg;
            Dbg.d("makeApk result: " + (m.length() > 150 ? m.substring(0, 150) : m));
            runOnUiThread(() -> {
                try { wait.dismiss(); } catch (Exception ignored) { }
                new AlertDialog.Builder(this).setTitle("Make APK").setMessage(m)
                        .setPositiveButton("OK", null).show();
            });
        }).start();
    }

    // =====================================================================
    // link rules: which website opens in which session
    // =====================================================================

    /** Opens a link in this session: the open page is reused, a kept-alive page is brought back, otherwise it loads fresh. */
    private void openLinkIn(Store.Tab t, String link) {
        Dbg.d("link rule -> " + t.id + " (" + t.name + ") " + Dbg.url(link));
        Toast.makeText(this, "Opened in " + t.name + " (link rule)", Toast.LENGTH_SHORT).show();
        if (t == cur && web != null) { showPage(); web.loadUrl(link); return; }
        if (hidden.containsKey(t.id)) {
            openTab(t, null);
            if (web != null && cur == t) web.loadUrl(link);
            return;
        }
        openTab(t, link);
    }

    private void showRoutes() {
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> acts = new ArrayList<>();
        for (final String[] r : new ArrayList<>(store.routes)) {
            Store.Tab t = store.byId(r[1]);
            labels.add(r[0] + "   \u2192   " + (t == null ? "(session removed)" : t.name));
            acts.add(() -> routeEdit(r));
        }
        labels.add("+ Add a website");
        acts.add(this::routeAdd);
        labels.add("Make AB the default browser (so links from other apps come here)...");
        acts.add(() -> {
            try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
            catch (Throwable e) { Toast.makeText(this, "Open Android Settings > Apps > Default apps > Browser app.", Toast.LENGTH_LONG).show(); }
        });
        new AlertDialog.Builder(this).setTitle("Link rules: website \u2192 session")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Close", null).show();
    }

    private void routeAdd() {
        askText("Website (like snappfood.ir)", "", s -> {
            final String dom = Route.norm(s);
            if (dom.isEmpty()) {
                Toast.makeText(this, "That does not look like a website. Type it like snappfood.ir", Toast.LENGTH_LONG).show();
                return;
            }
            routePickSession(dom);
        });
    }

    private void routePickSession(final String domain) {
        if (store.tabs.isEmpty()) { Toast.makeText(this, "Create a session first.", Toast.LENGTH_LONG).show(); return; }
        String[] names = new String[store.tabs.size()];
        for (int i = 0; i < names.length; i++) names[i] = store.tabs.get(i).name;
        new AlertDialog.Builder(this).setTitle(domain + " always opens in...")
                .setItems(names, (d, w) -> {
                    store.setRoute(domain, store.tabs.get(w).id);
                    Toast.makeText(this, domain + "  \u2192  " + store.tabs.get(w).name, Toast.LENGTH_LONG).show();
                    showRoutes();
                }).setNegativeButton("Cancel", null).show();
    }

    private void routeEdit(final String[] r) {
        final String dom = r[0];
        new AlertDialog.Builder(this).setTitle(dom)
                .setItems(new String[]{"Change session...", "Delete this rule"}, (d, w) -> {
                    if (w == 0) routePickSession(dom);
                    else { store.removeRoute(dom); showRoutes(); }
                }).setNegativeButton("Cancel", null).show();
    }

    /** Page menu: the website of the open page always opens in the session you are in now. */
    private void routeHere() {
        if (web == null || cur == null) return;
        String h = Route.norm(Uri.parse(web.getUrl() == null ? "" : web.getUrl()).getHost());
        if (h.isEmpty()) return;
        store.setRoute(h, cur.id);
        Toast.makeText(this, h + " will always open in " + cur.name, Toast.LENGTH_LONG).show();
    }

    // =====================================================================
    // cards + one-time code: filled only when you ask, after fingerprint / screen lock
    // =====================================================================

    /** Asks for the fingerprint / screen lock, then runs ok. Without a screen lock the card features stay off. */
    private void confirmOwner(final String why, final Runnable ok) {
        if (!deviceSecure()) {
            Toast.makeText(this, "Set a screen lock (PIN, pattern or fingerprint) first: cards need it.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                BiometricPrompt.Builder b = new BiometricPrompt.Builder(this).setTitle(why);
                if (Build.VERSION.SDK_INT >= 30) {
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                } else if (Build.VERSION.SDK_INT >= 29) {
                    b.setDeviceCredentialAllowed(true);
                } else {
                    b.setNegativeButton("Use PIN / pattern", getMainExecutor(), (dlg, which) -> ownerFallback(why, ok));
                }
                b.build().authenticate(new CancellationSignal(), getMainExecutor(),
                        new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                                ok.run();
                            }
                            @Override public void onAuthenticationError(int code, CharSequence msg) {
                                if (Build.VERSION.SDK_INT < 29 && code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                        && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                                    ownerFallback(why, ok);
                                }
                            }
                        });
                return;
            } catch (Throwable e) {
                Dbg.d("owner prompt failed: " + e);
            }
        }
        ownerFallback(why, ok);
    }

    private void ownerFallback(String why, Runnable ok) {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            Intent i = km.createConfirmDeviceCredentialIntent(why, null);
            if (i == null) {
                Toast.makeText(this, "Set a screen lock first.", Toast.LENGTH_LONG).show();
                return;
            }
            ownerOk = ok;
            startActivityForResult(i, REQ_OWNER);
        } catch (Throwable e) {
            Toast.makeText(this, "Could not ask for your screen lock.", Toast.LENGTH_LONG).show();
        }
    }

    /** Settings > Cards. The list never shows a full number or a CVV2, and the screen cannot be captured. */
    private void showCards() {
        confirmOwner("Saved cards", () -> {
            final ArrayList<Vault.Card> cs = Vault.load(this);
            if (cs == null) {
                new AlertDialog.Builder(this).setTitle("Saved cards cannot be read")
                        .setMessage("The key that protects them is gone (for example the screen lock was removed). Delete them and add the cards again.")
                        .setPositiveButton("Delete saved cards", (d, w) -> {
                            Vault.wipe(this);
                            Toast.makeText(this, "Saved cards deleted.", Toast.LENGTH_SHORT).show();
                        }).setNegativeButton("Cancel", null).show();
                return;
            }
            final String[] labels = new String[cs.size() + 1];
            for (int i = 0; i < cs.size(); i++) labels[i] = cs.get(i).title();
            labels[cs.size()] = "+ Add a card";
            AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Cards (encrypted on this phone)")
                    .setItems(labels, (d, w) -> {
                        if (w < cs.size()) cardDelete(cs, w);
                        else addCard(cs);
                    }).setNegativeButton("Close", null).create();
            dlg.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            dlg.show();
        });
    }

    private void cardDelete(final ArrayList<Vault.Card> cs, final int idx) {
        new AlertDialog.Builder(this).setTitle("Delete " + cs.get(idx).title() + " ?")
                .setPositiveButton("Delete", (d, w) -> {
                    cs.remove(idx);
                    if (cs.isEmpty()) {
                        Vault.wipe(this);
                        Toast.makeText(this, "Card deleted.", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, Vault.save(this, cs) ? "Card deleted." : "Could not save.", Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private EditText cardField(LinearLayout box, String hint, int type, int max) {
        EditText e = new EditText(this);
        e.setHint(hint);
        if ((type & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) Ui.wrap(e, type);   // a name: wraps onto more lines
        else { e.setInputType(type); e.setSingleLine(true); }                                      // numbers: one line
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        box.addView(e);
        return e;
    }

    private void addCard(final ArrayList<Vault.Card> cs) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText eLabel = cardField(box, "Name (optional), like Mellat", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 30);
        final EditText eNum = cardField(box, "Card number", InputType.TYPE_CLASS_NUMBER, 23);
        final EditText eMm = cardField(box, "Expiry month (MM)", InputType.TYPE_CLASS_NUMBER, 2);
        final EditText eYy = cardField(box, "Expiry year (YY), like 04", InputType.TYPE_CLASS_NUMBER, 4);
        final EditText eCvv = cardField(box, "CVV2", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD, 4);
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Add a card").setView(box)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dlg.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dlg.show();
        // our own click listener, so a wrong value keeps the dialog open
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Vault.Card k = new Vault.Card();
            k.label = eLabel.getText().toString();
            k.number = eNum.getText().toString();
            k.mm = eMm.getText().toString();
            k.yy = eYy.getText().toString();
            k.cvv = eCvv.getText().toString();
            Vault.tidy(k);
            String bad = Vault.problem(k);
            if (!bad.isEmpty()) { Toast.makeText(this, bad, Toast.LENGTH_LONG).show(); return; }
            cs.add(k);
            if (Vault.save(this, cs)) {
                dlg.dismiss();
                Toast.makeText(this, "Card saved (encrypted).", Toast.LENGTH_SHORT).show();
            } else {
                cs.remove(k);
                Toast.makeText(this, "Could not save the card on this phone.", Toast.LENGTH_LONG).show();
            }
        });
    }

    /** Page menu > Fill card: fingerprint / screen lock, then the card goes into the TOP page only (https only). */
    private void fillCardNow() {
        if (web == null || cur == null) { toast("Open the payment page first."); return; }
        final String url = web.getUrl() == null ? "" : web.getUrl();
        final String host = Uri.parse(url).getHost();
        if (!url.startsWith("https://") || host == null) {
            Toast.makeText(this, "Cards are only filled on secure (https) pages.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Vault.count(this) == 0) {
            Toast.makeText(this, "No card saved yet. Add one here first.", Toast.LENGTH_LONG).show();
            showCards();
            return;
        }
        confirmOwner("Fill card on " + host, () -> {
            final ArrayList<Vault.Card> cs = Vault.load(this);
            if (cs == null || cs.isEmpty()) {
                Toast.makeText(this, "Saved cards cannot be read. Open Settings > Cards.", Toast.LENGTH_LONG).show();
                return;
            }
            if (cs.size() == 1) { doFill(cs.get(0), host); return; }
            final String[] labels = new String[cs.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = cs.get(i).title();
            AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Fill which card on " + host + " ?")
                    .setItems(labels, (d, w) -> doFill(cs.get(w), host)).setNegativeButton("Cancel", null).create();
            dlg.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            dlg.show();
        });
    }

    private void doFill(Vault.Card k, String host) {
        if (web == null || cur == null) return;
        String now = web.getUrl() == null ? "" : web.getUrl();
        String h2 = Uri.parse(now).getHost();
        if (h2 == null || !h2.equals(host)) {   // the page moved on while you were confirming: never fill a different site
            Toast.makeText(this, "The page changed. Tap Fill card again.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            web.evaluateJavascript(Fill.cardScript(this, k), r -> {
                String res = r == null ? "" : r.replace("\"", "").trim();
                Dbg.d("card fill: " + (res.isEmpty() ? "nothing found" : res));   // which fields only, never a value
                boolean cap = res.contains("captcha");
                String fields = res.replace(", captcha", "").replace("captcha", "").trim();
                String msg;
                if (res.equals("insecure")) msg = "Not filled: the page is not secure (https).";
                else if (res.startsWith("error")) msg = "Could not fill this page.";
                else if (fields.isEmpty()) msg = cap ? "No card fields found, only the picture-code box. Type that one yourself."
                        : "No card fields found on this page. (Fields inside another frame are never filled, for safety.)";
                else msg = "Filled: " + fields + (cap ? ". Type the picture code yourself." : ".");
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        } catch (Throwable e) {
            Toast.makeText(this, "Could not fill: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Page menu > Fill one-time code: reads the code you COPIED (SMS "copy code" button, or your bank app) and puts it into the
     * code box. Nothing is read from SMS or from the bank app, and the copied code is cleared after it is used.
     */
    private void fillOtpNow() {
        if (web == null || cur == null) { toast("Open the payment page first."); return; }
        String url = web.getUrl() == null ? "" : web.getUrl();
        if (!url.startsWith("https://")) {
            Toast.makeText(this, "Codes are only filled on secure (https) pages.", Toast.LENGTH_LONG).show();
            return;
        }
        final ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData cd = cm == null ? null : cm.getPrimaryClip();
        if (cd == null || cd.getItemCount() == 0) {
            Toast.makeText(this, "Copy the code first (the SMS or your bank app has a copy button).", Toast.LENGTH_LONG).show();
            return;
        }
        long ts = 0;
        try { ts = cm.getPrimaryClipDescription().getTimestamp(); } catch (Throwable ignored) { }
        if (ts > 0 && System.currentTimeMillis() - ts > 5 * 60 * 1000L) {
            Toast.makeText(this, "The copied text is older than 5 minutes. Copy the newest code.", Toast.LENGTH_LONG).show();
            return;
        }
        CharSequence t = cd.getItemAt(0).coerceToText(this);
        final String code = Fill.code(t == null ? "" : t.toString());
        if (code.isEmpty()) {
            Toast.makeText(this, "No single code found in the copied text. Copy just the digits.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            web.evaluateJavascript(Fill.otpScript(this, code), r -> {
                String res = r == null ? "" : r.replace("\"", "").trim();
                Dbg.d("one-time code fill: " + (res.isEmpty() ? "no box found" : res));   // never the code
                if (res.startsWith("code")) {
                    if (Build.VERSION.SDK_INT >= 28) { try { cm.clearPrimaryClip(); } catch (Throwable ignored) { } }
                    Toast.makeText(this, "Code filled" + (res.contains("second") ? " (in the second-password box)" : "")
                            + ". Check it, then submit.", Toast.LENGTH_LONG).show();
                } else if (res.equals("insecure")) {
                    Toast.makeText(this, "Not filled: the page is not secure (https).", Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "No one-time-code box found on this page.", Toast.LENGTH_LONG).show();
                }
            });
        } catch (Throwable e) {
            Toast.makeText(this, "Could not fill: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // =====================================================================
    // lock (fingerprint, falls back to the phone's PIN / pattern)
    // =====================================================================

    private boolean deviceSecure() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    private void showLock() {
        Dbg.d("lock shown");
        locked = true;
        lockView.setVisibility(View.VISIBLE);
        hideKeyboard();
        lockView.post(this::authenticate);
    }

    private void unlock() {
        Dbg.d("unlocked");
        locked = false;
        authBusy = false;
        lockView.setVisibility(View.GONE);
        runPendingLink();
        preload();
    }

    // ---------------- usage-limit detection (reads the open Claude page) ----------------
    private final Runnable limitTick = new Runnable() {
        @Override public void run() {
            scanLimit();
            handler.postDelayed(this, 45000);
        }
    };

    private String limitText(long ms) {
        java.text.DateFormat tf = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT);
        String s = tf.format(new java.util.Date(ms));
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        b.setTimeInMillis(ms);
        if (a.get(java.util.Calendar.DAY_OF_YEAR) != b.get(java.util.Calendar.DAY_OF_YEAR)) s += " (tomorrow)";
        return s;
    }

    private String usedText(long ms) {
        String s = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(new java.util.Date(ms));
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        b.setTimeInMillis(ms);
        if (a.get(java.util.Calendar.YEAR) != b.get(java.util.Calendar.YEAR) || a.get(java.util.Calendar.DAY_OF_YEAR) != b.get(java.util.Calendar.DAY_OF_YEAR))
            s = new java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(new java.util.Date(ms)) + ", " + s;
        return s;
    }

    void refreshUi() { if (rows != null) refreshList(); }

    /** The "automation at limit" option: when this session gets a limit time, create the automation for the moment it ends. */
    private void autoOnLimit(Store.Tab t, String chatUrl, boolean quiet) {
        if (!Auto.limitAuto(this, t.id) || t.limitUntil <= System.currentTimeMillis()) return;
        Flows.Flow f = Auto.createForLimit(this, t, chatUrl, t.limitUntil);
        askNotif();
        if (!quiet && f != null)
            Toast.makeText(this, "Automation created for " + String.format(java.util.Locale.US, "%02d:%02d", f.h, f.m), Toast.LENGTH_LONG).show();
    }

    private void scanLimit() {
        final Store.Tab t = cur;
        if (web == null || t == null || !inForeground) return;
        String h = Uri.parse(web.getUrl() == null ? "" : web.getUrl()).getHost();
        if (h == null || !h.contains("claude.ai")) return;
        final String js = "(function(){try{var t=(document.body&&document.body.innerText)||'';t=t.slice(-5000);"
                + "var o=[];t.split('\\n').forEach(function(l){l=l.trim();if(l.length>3&&l.length<170&&/limit|out of|usage/i.test(l)&&/reset|until|try again|again at|available/i.test(l))o.push(l);});"
                + "return o.slice(-4).join(' | ');}catch(e){return '';}})()";
        web.evaluateJavascript(js, v -> {
            if (v == null || v.length() < 5 || cur != t) return;
            String s = v.substring(1, v.length() - 1).replace("\\n", " ").replace("\\u003C", "<");
            long until = parseLimit(s);
            if (until <= 0) return;
            if (t.lastLimit > 0 && until > t.lastLimit) {   // an old banner in the chat history, same clock time as the limit just cleared
                long r = (until - t.lastLimit) % 86400000L;
                if (r < 120000 || 86400000L - r < 120000) return;
            }
            if (Math.abs(until - t.limitUntil) > 90000) {
                t.limitUntil = until;
                store.save();
                refreshList();
                Dbg.d("limit seen on " + t.name + " until " + limitText(until) + " from: " + s);
                autoOnLimit(t, web != null ? web.getUrl() : t.url, false);
            }
        });
    }

    /** Finds "resets 7pm", "until 3:30 PM", "in 2 hours 10 minutes", "at 19:00" in the text; returns epoch ms or 0. */
    private static long parseLimit(String s) {
        String x = s.toLowerCase(java.util.Locale.US);
        long now = System.currentTimeMillis();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)").matcher(x);
        int hh = -1, mm = 0;
        if (m.find()) {
            hh = Integer.parseInt(m.group(1)) % 12;
            if (m.group(3).equals("pm")) hh += 12;
            if (m.group(2) != null) mm = Integer.parseInt(m.group(2));
        } else {
            m = java.util.regex.Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").matcher(x);
            if (m.find()) { hh = Integer.parseInt(m.group(1)); mm = Integer.parseInt(m.group(2)); }
        }
        if (hh >= 0) {
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.set(java.util.Calendar.HOUR_OF_DAY, hh); c.set(java.util.Calendar.MINUTE, mm);
            c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() <= now) c.add(java.util.Calendar.DAY_OF_YEAR, 1);
            return c.getTimeInMillis();
        }
        m = java.util.regex.Pattern.compile("in\\s+(?:(\\d+)\\s*(?:hours?|hrs?|h)\\b)?\\s*(?:and\\s*)?(?:(\\d+)\\s*(?:minutes?|mins?|m)\\b)?").matcher(x);
        while (m.find()) {
            long hrs = m.group(1) != null ? Long.parseLong(m.group(1)) : 0, mi = m.group(2) != null ? Long.parseLong(m.group(2)) : 0;
            if (hrs + mi > 0) return now + (hrs * 60 + mi) * 60000L;
        }
        return 0;
    }

    /** Fast start also keeps the process alive, so Android does not kill the loaded pages. */
    private void keepAlive() {
        try {
            Intent k = new Intent(this, Keep.class);
            if (store.fast) startForegroundService(k); else stopService(k);
        } catch (Throwable e) { Dbg.d("keepAlive failed: " + e); }
    }

    /** Fast start (option): load the last two used sessions in the background so tapping one is instant. */
    private void preload() {
        if (!store.fast || locked || web != null || !hidden.isEmpty() || Engine.running || store.tabs.isEmpty()) return;
        if (pendingLink != null || popup != null) return;
        ArrayList<Store.Tab> list = new ArrayList<>();
        for (String id : store.recent.split(",")) {
            Store.Tab x = store.byId(id);
            if (x != null && !list.contains(x)) list.add(x);
        }
        if (list.isEmpty()) list.add(store.tabs.get(0));
        int want = 2;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(android.content.Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            double free = mi.totalMem > 0 ? (double) mi.availMem / mi.totalMem : 1.0;
            if (mi.lowMemory || free < 0.08) want = 0;       // too tight: a preload would only be dropped again
            else if (free < 0.20) want = 1;                  // tight: preload only the newest session
            Dbg.d("fast start: free RAM " + (mi.availMem >> 20) + " of " + (mi.totalMem >> 20) + " MB, preloading " + want);
        } catch (Throwable ignored) { }
        if (want == 0) return;
        preloading = true;
        try {
            for (int i = Math.min(list.size(), want) - 1; i >= 0; i--) {   // oldest first: the newest stays
                Store.Tab t = list.get(i);
                Dbg.d("fast start: preloading " + t.id);
                openTab(t, null);
                destroyWeb("preload");
                cur = null;
            }
            showSessions();
        } catch (Throwable e) { Dbg.d("preload failed: " + e); }
        finally { preloading = false; }
    }

    private void authenticate() {
        if (!locked || authBusy) return;
        if (Build.VERSION.SDK_INT >= 28) {
            authBusy = true;
            try {
                BiometricPrompt.Builder b = new BiometricPrompt.Builder(this).setTitle("Unlock AB");
                if (Build.VERSION.SDK_INT >= 30) {
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                } else if (Build.VERSION.SDK_INT >= 29) {
                    b.setDeviceCredentialAllowed(true);
                } else {
                    b.setNegativeButton("Use PIN / pattern", getMainExecutor(), (dlg, which) -> {
                        authBusy = false;
                        keyguardFallback();
                    });
                }
                b.build().authenticate(new CancellationSignal(), getMainExecutor(),
                        new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                                unlock();
                            }
                            @Override public void onAuthenticationError(int code, CharSequence msg) {
                                authBusy = false;
                                if (Build.VERSION.SDK_INT < 29 && code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                        && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                                    keyguardFallback();
                                }
                            }
                        });
            } catch (Throwable e) {
                authBusy = false;
                keyguardFallback();
            }
        } else {
            keyguardFallback();
        }
    }

    private void keyguardFallback() {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            Intent i = km.createConfirmDeviceCredentialIntent("Unlock AB", null);
            if (i != null) { authBusy = true; startActivityForResult(i, REQ_KEY); }
            else unlock();   // no lock screen set: nothing to ask
        } catch (Throwable e) {
            authBusy = false;
        }
    }

    // =====================================================================
    // results: permissions, file chooser, lock
    // =====================================================================

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == REQ_STORAGE) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && pendingDownload != null) {
                String[] d = pendingDownload;
                pendingDownload = null;
                download(d[0], d[1], d[2], d[3]);
            }
            return;
        }
        if (code == REQ_NOTIF) return;
        if (pendingPerm == null) return;
        ArrayList<String> ok = new ArrayList<>();
        for (String r : pendingPerm.getResources()) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && has(Manifest.permission.RECORD_AUDIO)) ok.add(r);
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && has(Manifest.permission.CAMERA)) ok.add(r);
        }
        boolean wantMic = false;
        for (String r : pendingPerm.getResources()) if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) wantMic = true;
        Dbg.d("media permission result: granted=" + ok);
        if (ok.isEmpty()) { pendingPerm.deny(); showPermHelp(wantMic); }
        else pendingPerm.grant(ok.toArray(new String[0]));
        pendingPerm = null;
    }

    @Override
    protected void onActivityResult(int rq, int rs, Intent data) {
        super.onActivityResult(rq, rs, data);
        if (rq == REQ_RESTORE) {
            if (rs == RESULT_OK && data != null && data.getData() != null) doRestore(data.getData());
            return;
        }
        if (rq == REQ_OWNER) {
            Runnable r = ownerOk;
            ownerOk = null;
            if (rs == RESULT_OK && r != null) r.run();
            return;
        }
        if (rq == REQ_KEY) {
            authBusy = false;
            if (rs == RESULT_OK) unlock();
            return;
        }
        if (rq == REQ_SC) {
            Flows.Step st = scStep;
            Runnable ag = scAgain;
            scStep = null; scAgain = null;
            if (st != null && rs == RESULT_OK && data != null) {
                Intent si = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
                String nm = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME);
                if (si != null) {
                    st.data = si.toUri(Intent.URI_INTENT_SCHEME);
                    st.label = nm != null && !nm.isEmpty() ? nm : "shortcut";
                } else Toast.makeText(this, "That app gave no shortcut.", Toast.LENGTH_LONG).show();
            }
            if (ag != null) ag.run();
            return;
        }
        if (rq == REQ_FILE && filePathCb != null) {
            Uri[] res = null;
            if (rs == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    res = new Uri[n];
                    for (int i = 0; i < n; i++) res[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) res = new Uri[]{data.getData()};
            }
            Dbg.d("file chooser result rs=" + rs + " files=" + (res == null ? 0 : res.length));
            filePathCb.onReceiveValue(res);
            filePathCb = null;
        }
    }

    // =====================================================================
    // downloads
    // =====================================================================

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
    }

    private void toast(final String m) {
        runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show());
    }

    /** Receives blob: files read by JavaScript and saves them to Downloads. */
    private class Bridge {
        @JavascriptInterface
        public void note(String href, String name) {
            if (href == null) return;
            if (dlNames.size() > 60) dlNames.clear();
            dlNames.put(href, name == null ? "" : name);
        }

        @JavascriptInterface
        public void type(String href, String type) {
            if (href == null) return;
            if (dlTypes.size() > 60) dlTypes.clear();
            dlTypes.put(href, type == null ? "" : type);
        }

        @JavascriptInterface
        public void log(String m) {
            if (m == null) return;
            Dbg.d("js: " + (m.length() > 200 ? m.substring(0, 200) : m));
        }

        @JavascriptInterface
        public void blob(String href, String b64, String mime) {
            try {
                byte[] by = Base64.decode(b64, Base64.DEFAULT);
                if (href == null || by.length == 0 || by.length > 100 * 1024 * 1024) return;
                if (dlData.size() > 2) dlData.clear();
                dlData.put(href, by);
                Dbg.d("blob pre-read arrived " + by.length + " bytes");
            } catch (Exception e) { Dbg.d("blob pre-read failed " + e); }
        }

        @JavascriptInterface
        public void save(String b64, String mime, String name) {
            try {
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                if (bytes.length == 0 || bytes.length > 100 * 1024 * 1024) return;
                lastSaveAt = SystemClock.elapsedRealtime();
                saveBytes(bytes, mime, name, saveMode);
            } catch (Exception ignored) { }
        }
    }

    private static String fromContentDisposition(String cd) {
        if (cd == null || cd.isEmpty()) return null;
        Matcher m = Pattern.compile("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find()) {
            String n = Uri.decode(m.group(2).trim().replace("\"", ""));
            if (!n.isEmpty()) return n;
        }
        m = Pattern.compile("filename\\s*=\\s*(?:\"([^\"]+)\"|([^;]+))", Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find()) {
            String n = (m.group(1) != null ? m.group(1) : m.group(2)).trim();
            if (!n.isEmpty()) return n;
        }
        return null;
    }

    private static String sniffExt(byte[] b) {
        if (b == null || b.length < 4) return null;
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "pdf";
        if ((b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if ((b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) return "jpg";
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return "gif";
        if (b.length > 11 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
        if (b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) return "zip";
        return null;
    }

    /** Safe file name with a proper extension (from the mime type, or the file's first bytes). */
    private static String finalName(String name, String mime, byte[] head) {
        if (name == null) name = "";
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        boolean bin = name.toLowerCase(Locale.ROOT).endsWith(".bin");
        String base = bin ? name.substring(0, name.length() - 4) : name;
        int dot = base.lastIndexOf('.');
        boolean noExt = dot < 0 || dot == base.length() - 1;
        if (base.isEmpty() || base.matches("[0-9a-fA-F-]{12,}|[0-9]+")) {   // blob ids / bare numbers
            base = "download-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
            noExt = true;
        }
        if (noExt && base.endsWith(".")) base = base.substring(0, base.length() - 1);
        if (noExt || bin) {
            String ext = null;
            if (mime != null && !mime.isEmpty() && !mime.toLowerCase(Locale.ROOT).startsWith("application/octet-stream")) {
                ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.split(";")[0].trim().toLowerCase(Locale.ROOT));
            }
            if (ext == null) ext = sniffExt(head);
            if (ext != null) return base + "." + ext;
            return bin ? base + ".bin" : base;
        }
        return base;
    }

    private static final int DL_ASK = 0, DL_REPLACE = 1, DL_NORMAL = 2, DL_RENAME = 3, DL_SHARE = 4;
    private static final String[] DL_LABELS = {"ask each time", "replace same name", "normal (keep both)", "rename each time", "send to another app"};
    private volatile int saveMode = DL_NORMAL;
    private volatile long lastSaveAt = 0;
    private interface ModeCb { void go(int mode, String name); }

    private void download(final String url, final String agent, String cd, String mime) {
        String hint = dlNames.get(url);
        String bt = dlTypes.get(url);
        if ((mime == null || mime.isEmpty() || mime.toLowerCase(Locale.ROOT).startsWith("application/octet-stream"))
                && bt != null && !bt.isEmpty()) mime = bt;
        String name = hint != null && !hint.trim().isEmpty() ? hint.trim() : fromContentDisposition(cd);
        if (name == null) name = URLUtil.guessFileName(url, cd, mime);
        name = finalName(name, mime, null);
        Dbg.d("download " + Dbg.url(url) + " page-name=" + hint + " mime=" + mime + " -> " + name);
        final String fm = mime;
        chooseMode(name, (mode, nm) -> startDownload(url, agent, fm, finalName(nm, fm, null), mode));
    }

    /** Replace / normal / rename / send to another app: asks, or uses the mode chosen in Settings. */
    private void chooseMode(final String name, final ModeCb cb) {
        int m = store.dlMode;
        if (m == DL_RENAME) { askText("Save as", name, s -> { if (!s.isEmpty()) cb.go(DL_NORMAL, s); }); return; }
        if (m != DL_ASK) { cb.go(m, name); return; }
        String[] items = {"Replace if same name", "Download normally (keep both)", "Rename...", "Send to another app"};
        new AlertDialog.Builder(this).setTitle(name).setItems(items, (d, w) -> {
            if (w == 0) cb.go(DL_REPLACE, name);
            else if (w == 1) cb.go(DL_NORMAL, name);
            else if (w == 2) askText("Save as", name, s -> { if (!s.isEmpty()) cb.go(DL_NORMAL, s); });
            else cb.go(DL_SHARE, name);
        }).setNegativeButton("Cancel", null).show();
    }

    /** The frame that owns the blob reads it when you tap the link; here we wait for it, then save. */
    private void waitFrameBlob(final String url, final String mime, final String name, final int mode, final int tries) {
        final byte[] pre = dlData.remove(url);
        if (pre != null) {
            lastSaveAt = SystemClock.elapsedRealtime();
            new Thread(() -> saveBytes(pre, mime, name, mode)).start();
            return;
        }
        if (tries < 24) {
            handler.postDelayed(() -> waitFrameBlob(url, mime, name, mode, tries + 1), 250);
            return;
        }
        Dbg.d("blob pre-read never arrived: asking the frames");
        askPageForBlob(url, mime, name);
    }

    /** Last resort: ask the page (and, through it, its child frames) to read the blob and hand it over. */
    private void askPageForBlob(String url, String mime, String name) {
        if (web == null) return;
        final long t0 = SystemClock.elapsedRealtime();
        web.evaluateJavascript("(function(){if(window.__arGet)window.__arGet('" + url + "','"
                + esc(mime) + "','" + esc(name) + "')})()", null);
        handler.postDelayed(() -> { if (lastSaveAt < t0) toast("Download failed: the page did not give the file"); }, 30000);
    }

    private void startDownload(String url, String agent, String mime, String name, int mode) {
        try {
            if (url.startsWith("blob:")) {
                if (web == null || url.contains("'") || url.contains("\\")) return;
                saveMode = mode;
                toast("Downloading " + name);
                if (url.startsWith("blob:null") || dlData.containsKey(url)) {   // made inside a sandboxed child frame
                    waitFrameBlob(url, mime, name, mode, 0);
                } else {
                    askPageForBlob(url, mime, name);
                }
            } else if (url.startsWith("data:")) {
                int c = url.indexOf(',');
                if (c < 0) return;
                String head = url.substring(5, c);
                String payload = url.substring(c + 1);
                byte[] bytes = head.endsWith(";base64")
                        ? Base64.decode(payload, Base64.DEFAULT)
                        : Uri.decode(payload).getBytes(StandardCharsets.UTF_8);
                saveBytes(bytes, mime, name, mode);
            } else if (mode == DL_SHARE) {
                fetchAndShare(url, agent, mime, name, cookies != null ? cookies.getCookie(url) : null);
            } else {
                if (Build.VERSION.SDK_INT < 29 && !has(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    pendingDownload = new String[]{url, agent, "", mime};
                    requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
                    return;
                }
                if (mode == DL_REPLACE) deleteExisting(name);
                DownloadManager.Request rq = new DownloadManager.Request(Uri.parse(url));
                if (mime != null && !mime.isEmpty()) rq.setMimeType(mime);
                rq.addRequestHeader("User-Agent", agent);
                String ck = cookies != null ? cookies.getCookie(url) : null;
                if (ck != null) rq.addRequestHeader("Cookie", ck);
                rq.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                rq.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(rq);
                toast("Downloading " + name);
            }
        } catch (Exception e) {
            toast("Download failed");
        }
    }

    /** Deletes a file of this name in Downloads (only files this app saved are visible to it). */
    private void deleteExisting(String name) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                try (Cursor c = getContentResolver().query(base, new String[]{MediaStore.Downloads._ID},
                        MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + " LIKE ?",
                        new String[]{name, "Download%"}, null)) {
                    while (c != null && c.moveToNext()) {
                        try { getContentResolver().delete(ContentUris.withAppendedId(base, c.getLong(0)), null, null); }
                        catch (Exception ignored) { }
                    }
                }
            } else {
                new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name).delete();
            }
        } catch (Throwable e) { Dbg.d("replace: delete failed " + e); }
    }

    // ---- send to another app (it does its own replace / rename) ----
    private File cacheFile(String name) {
        File dir = new File(getCacheDir(), "dl");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File o : old) o.delete();
        return new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
    }

    private void shareFile(final File f, String mime) {
        if (mime == null || mime.isEmpty() || mime.toLowerCase(Locale.ROOT).startsWith("application/octet-stream")) {
            String n = f.getName();
            int d = n.lastIndexOf('.');
            String g = d > 0 ? MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(d + 1).toLowerCase(Locale.ROOT)) : null;
            mime = g != null ? g : "*/*";
        }
        final String mt = mime;
        runOnUiThread(() -> {
            try {
                Uri u = FileProvider.getUriForFile(this, "a.b.files", f);
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType(mt);
                i.putExtra(Intent.EXTRA_STREAM, u);
                i.setClipData(ClipData.newRawUri(f.getName(), u));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Send " + f.getName() + " to"));
            } catch (Exception e) { toast("No app to send to"); }
        });
    }

    private void shareBytes(byte[] bytes, String mime, String name) {
        try {
            File f = cacheFile(name);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
            shareFile(f, mime);
        } catch (Exception e) { toast("Send failed"); }
    }

    private void fetchAndShare(final String url, final String agent, final String mime, final String name, final String ck) {
        toast("Fetching " + name);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", agent);
                if (ck != null) c.setRequestProperty("Cookie", ck);
                File f = cacheFile(name);
                try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(f)) {
                    byte[] buf = new byte[32768];
                    long tot = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        tot += n;
                        if (tot > 200L * 1024 * 1024) throw new java.io.IOException("too big");
                        o.write(buf, 0, n);
                    }
                }
                shareFile(f, mime);
            } catch (Exception e) { toast("Fetch failed"); }
        }).start();
    }

    private void saveBytes(byte[] bytes, String mime, String name) { saveBytes(bytes, mime, name, DL_NORMAL); }

    private void saveBytes(byte[] bytes, String mime, String name, int mode) {
        name = finalName(name, mime, bytes);
        if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
        if (mode == DL_SHARE) { shareBytes(bytes, mime, name); return; }
        if (mode == DL_REPLACE) deleteExisting(name);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(bytes); }
            } else {
                File f = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name);
                if (mode != DL_REPLACE) {
                    int dot = name.lastIndexOf('.');
                    String b0 = dot > 0 ? name.substring(0, dot) : name, e0 = dot > 0 ? name.substring(dot) : "";
                    for (int k = 1; f.exists() && k < 1000; k++) f = new File(f.getParentFile(), b0 + " (" + k + ")" + e0);
                }
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
            }
            toast("Saved to Downloads: " + name);
        } catch (Exception e) {
            toast("Save failed");
        }
    }
}
