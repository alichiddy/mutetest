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
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintJob;
import android.print.PrintManager;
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

    private static final int REQ_PERM = 1, REQ_FILE = 2, REQ_KEY = 3, REQ_STORAGE = 4, REQ_NOTIF = 5, REQ_SC = 6, REQ_RESTORE = 7, REQ_OWNER = 8, REQ_PWRESTORE = 9;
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
            + "get(d.u,d.m||'',d.n||'')});"
            // window.print() does nothing in a WebView: hand it to the app (print dialog / save as PDF).
            // A window the page opens only to print it (window.open + write + print + close) is treated the same way.
            + "try{var P0=window.print;window.print=function(){try{ARB.print()}catch(e){try{P0.call(window)}catch(x){}}};"
            + "var O0=window.open;window.open=function(){var w=O0.apply(this,arguments);"
            + "try{if(w&&!w.__arP){w.__arP=1;w.print=function(){try{ARB.popPrint()}catch(e){}}}}catch(e){}return w}}catch(e){}"
            // Download through the page (build L2c): the download manager asks THIS page to fetch a link that the site refused to the
            // manager's own connection (the page has the login and the browser's own network stack). The answer is read in pieces and
            // handed to the app (ARB.bigStart / bigChunk / bigEnd); a false answer from the app means "stop". No size limit, no big strings.
            + "function big(id,u){var ab=null;try{ab=new AbortController()}catch(e){}"
            + "function end(m){try{ARB.bigEnd(id,String(m||''))}catch(x){}}"
            + "try{fetch(u,{credentials:'include',cache:'no-store',signal:ab?ab.signal:undefined}).then(function(r){"
            + "var len=-1;try{len=parseInt(r.headers.get('content-length')||'-1',10);if(isNaN(len)||r.headers.get('content-encoding'))len=-1}catch(e){}"
            + "var ok=true;try{ok=ARB.bigStart(id,r.status,String(len),String(r.headers.get('content-type')||''),String(r.headers.get('content-disposition')||''))}catch(e){}"
            + "if(!ok){if(ab)ab.abort();return}"
            + "if(!r.ok||!r.body){end(r.ok?'the page cannot stream this answer':'');return}"
            + "var rd=r.body.getReader();"
            + "function step(){return rd.read().then(function(x){if(x.done){end('');return}"
            + "var a=x.value,s='';for(var i=0;i<a.length;i+=8192)s+=String.fromCharCode.apply(null,a.subarray(i,i+8192));"
            + "var go=false;try{go=ARB.bigChunk(id,btoa(s))}catch(e){}"
            + "if(!go){if(ab)ab.abort();try{rd.cancel()}catch(e){}return}return step()})}"
            + "return step()}).catch(function(e){end(e)})}catch(e){end(e)}}"
            + "window.__arBig=big;"
            + "})();";

    // The chat window a site opens (popup): its own window.print() goes to the app too.
    private static final String POP_PRINT_JS = "(function(){if(window.__arPr)return;window.__arPr=1;var P0=window.print;"
            + "window.print=function(){try{ARP.print()}catch(e){try{P0.call(window)}catch(x){}}}})();";

    // Pinned sessions (Qwen...): the page must never learn that you left, so it does not reset itself.
    private static final String VIS_JS = "(function(){if(window.__arVis)return;window.__arVis=1;try{var d=document;"
            + "function def(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v},configurable:true})}catch(e){}}"
            + "def(d,'hidden',false);def(d,'visibilityState','visible');def(d,'webkitHidden',false);def(d,'webkitVisibilityState','visible');"
            + "try{d.hasFocus=function(){return true}}catch(e){}"
            + "var stop=function(e){if(e.target===window||e.target===d)e.stopImmediatePropagation()};"
            + "['visibilitychange','webkitvisibilitychange','pagehide','freeze','blur'].forEach(function(n){"
            + "window.addEventListener(n,stop,true);d.addEventListener(n,stop,true)})}catch(e){}})();";


    // Message sent: a small script in the Claude page tells the app that a chat message was accepted (it never reads the text).
    // Used for "time since the first message" (5-hour window). Three independent signals, the first one wins, the others are ignored:
    //  fetch = the page's own request to .../completion was accepted by the server (HTTP ok)
    //  xhr   = the same, if the page ever sends it with XMLHttpRequest
    //  screen = Claude's "Stop response" button appeared right after YOUR touch / key (safety net if the address ever changes)
    private static final String SENT_JS = "(function(){try{if(window.__arSent||window.top!==window||!/(^|\\.)claude\\.ai$/.test(location.hostname))return;window.__arSent=1;"
            + "var lastAt=0;"
            + "function tell(how){var n=Date.now();if(n-lastAt<4000)return;lastAt=n;try{ARB.log('5-hour clock: message seen by '+how)}catch(e){}try{ARB.sent()}catch(e){}}"
            + "var RE=/\\/(retry_)?completion(\\?|#|$)/;"
            + "function isSend(u,m){return m==='POST'&&RE.test(String(u||''))}"
            + "var f=window.fetch;"
            + "if(f){window.fetch=function(a,b){var p=f.apply(this,arguments);try{"
            + "var u=typeof a==='string'?a:((a&&a.url)||String(a||''));var m=String((b&&b.method)||(a&&a.method)||'GET').toUpperCase();"
            + "if(isSend(u,m)){p.then(function(r){try{if(r&&r.ok)tell('fetch')}catch(e){}},function(){})}"
            + "}catch(e){}return p}}"
            + "try{var X=window.XMLHttpRequest;if(X&&X.prototype){var xo=X.prototype.open,xs=X.prototype.send;"
            + "X.prototype.open=function(m,u){try{this.__arSend=isSend(u,String(m||'GET').toUpperCase())}catch(e){}return xo.apply(this,arguments)};"
            + "X.prototype.send=function(){try{if(this.__arSend){var x=this;x.addEventListener('readystatechange',function(){try{if(x.readyState===2&&x.status>=200&&x.status<300)tell('xhr')}catch(e){}})}}catch(e){}return xs.apply(this,arguments)}}}catch(e){}"
            + "var g=0,was=false;"
            + "function touch(e){try{var t=e&&e.target;if(t&&t.closest&&t.closest('a[href]'))return}catch(x){}g=Date.now()}"
            + "['pointerdown','touchstart','mousedown','click','keydown','beforeinput'].forEach(function(n){try{window.addEventListener(n,touch,true)}catch(e){}});"
            + "function stopBtn(){try{var bs=document.querySelectorAll('button[aria-label]');for(var i=0;i<bs.length;i++){var l=bs[i].getAttribute('aria-label')||'';"
            + "if(/stop/i.test(l)&&!/record|dictat|voice|listen|audio|speak|read|aloud|mic/i.test(l))return true}}catch(e){}return false}"
            + "setInterval(function(){try{var on=stopBtn();if(on&&!was&&Date.now()-g<15000)tell('screen');was=on}catch(e){}},1000);"
            + "}catch(e){}})();";

    // Usage-limit pop-up: a MutationObserver in the Claude page reports the moment a limit pop-up appears ("You hit your 5-hour message
    // limit. It resets at 7:20 PM" / "Your free messages return at 5:40 PM"). It looks ONLY inside pop-ups / overlays, and only at those
    // that fit the phrases of Settings > Limit time detection > Pop-up phrases (read live through ARB.lcfg(): no reload needed).
    private static final String LIMIT_JS = "(function(){try{if(window.__arLim||window.top!==window||!/(^|\\.)claude\\.ai$/.test(location.hostname))return;window.__arLim=1;var T=/\\d{1,2}(:\\d{2}"
            + ")?\\s*(am|pm)|\\b\\d{1,2}:\\d{2}\\b|\\bin\\s+\\d+\\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes)\\b/i,R=/reset|return|until|try again|again|available|resume|back at/i,C=/\\d{1,2}"
            + "(:\\d{2})?\\s*(am|pm)|\\b\\d{1,2}:\\d{2}\\b/i;var DLG='[role=dialog],[role=alertdialog],[aria-modal=true],[data-radix-popper-content-wrapper],[class*=modal],[class*=Modal]';"
            + "var q=[],tm=0,last='',lastAt=0,cfg={mode:0},raw=null,A=[],B=[],N=[],polling=false,found=false;function nz(s){return String(s).toLowerCase().replace(/[\\u2018\\u2019]/g,\"'\").replace(/\\s+/g,' ').trim()}"
            + "function mk(a){var o=[];(a||[]).forEach(function(p){p=nz(p);if(!p)return;try{o.push(new RegExp(p.replace(/[.+?^${}()|[\\]\\\\]/g,'\\\\$&').replace(/\\*/g,'.*?')))}"
            + "catch(e){}});return o}function conf(){try{var r=ARB.lcfg();if(r===raw)return;raw=r;cfg=JSON.parse(r);A=mk(cfg.any);B=mk(cfg.also);N=mk(cfg.not)}"
            + "catch(e){}}function fits(t){t=nz(t);if(!A.length)return false;if(!A.some(function(x){return x.test(t)}))return false;if(!B.every(function(x){return x.test(t)}"
            + "))return false;return !N.some(function(x){return x.test(t)})}function fixed(el,d){try{if(getComputedStyle(el).position==='fixed')return true}"
            + "catch(e){}if(d<3&&el.children)for(var i=0;i<el.children.length&&i<4;i++)if(fixed(el.children[i],d+1))return true;return false}function overlays(el){var o=[];"
            + "try{var c=el.closest&&el.closest(DLG);if(c)o.push(c);else{if(el.matches&&el.matches(DLG))o.push(el);[].slice.call(el.querySelectorAll(DLG)).forEach(function(d){o.push(d)}"
            + ");if(!o.length&&fixed(el,0))o.push(el);if(!o.length){var a=el.parentElement,k=0;while(a&&k<14){var fx=false;try{fx=getComputedStyle(a).position==='fixed'}"
            + "catch(x){}if(fx){o.push(a);break}a=a.parentElement;k++}}}}catch(e){}return o}function lineOf(t){var ls=t.split('\\n').map(function(l){return l.trim()}"
            + ").filter(Boolean),i;for(i=0;i<ls.length;i++)if(R.test(ls[i])&&T.test(ls[i]))return ls[i];for(i=0;i<ls.length;i++)if(C.test(ls[i]))return ls[i];"
            + "return ''}function run(){tm=0;conf();var qq=q.splice(0);if(cfg.mode===1)return;var seen=[];qq.forEach(function(el){if(!el||!el.isConnected)return;"
            + "overlays(el).forEach(function(d){if(seen.indexOf(d)>=0)return;seen.push(d);var t='';try{t=(d.innerText||'').slice(0,3000)}catch(e){}if(!t||!fits(t))return;"
            + "var l=lineOf(t);if(!l)return;found=true;var n=Date.now();if(l===last&&(polling||n-lastAt<8000))return;last=l;lastAt=n;try{ARB.limit(l)}catch(e){}"
            + "})})}function add(el){if(el&&el.nodeType===1){q.push(el);if(q.length>60)q.shift()}else if(el&&el.parentElement)q.push(el.parentElement);if(!tm)tm=setTimeout(run,100)}"
            + "window.__arLimRun=function(){q.push(document.body);run()};function poll(){try{if(document.hidden||cfg.mode===1||!document.body)return;var b=document.body,i,d=document.querySelectorAll(DLG);"
            + "for(i=0;i<d.length&&i<30;i++){try{var r=d[i].getBoundingClientRect();if(r.width>40&&r.height>20)q.push(d[i])}catch(x){}}for(i=0;i<b.children.length&&i<40;"
            + "i++){var c=b.children[i];if(fixed(c,1))q.push(c)}polling=true;found=false;run();polling=false;if(!found)last=''}catch(e){polling=false}}setInterval(poll,3000);"
            + "window.__arLimPoll=poll;var mo=new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var m=ms[i];if(m.type==='childList'){for(var j=0;"
            + "j<m.addedNodes.length;j++)add(m.addedNodes[j])}else add(m.target)}});function go(){try{mo.observe(document.documentElement,{childList:true,subtree:true,characterData:true}"
            + ");setTimeout(window.__arLimRun,1500)}catch(e){}}if(document.documentElement)go();else document.addEventListener('DOMContentLoaded',go)}catch(e){}"
            + "})();";

    private final ConcurrentHashMap<String, byte[]> dlData = new ConcurrentHashMap<>();   // blobs read inside child frames
    private final ConcurrentHashMap<String, String> dlNames = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> dlTypes = new ConcurrentHashMap<>();

    private Store store;
    private Local.Source localSrc;                       // tells Local what is on screen
    private Button quickBtn;                             // VPN / LOCAL button next to the 3 dots
    private android.graphics.drawable.Drawable quickBg;  // its normal look
    private android.content.res.ColorStateList quickTx;
    private Store.Tab cur;              // session whose page is loaded (null = none)
    private boolean profilesOk;

    private WebView web;
    private final java.util.HashMap<String, Integer> lastSync = new java.util.HashMap<>();
    private WebView popup;   // login popup (e.g. Sign in with Google), same session
    private CookieManager cookies;
    private FrameLayout holder;
    private LinearLayout sessionsView, bottomBar;
    private Button countBtn, pageBtn, dmBtn;
    private TextView nameLabel, hint;
    private EditText urlBar;
    private ListView list;
    private Rows rows;
    private LinearLayout lockView;

    // ---- web sites whose security certificate is wrong (many university / government sites): ask, never decide silently ----
    private final java.util.HashSet<String> sslOk = new java.util.HashSet<>();   // hosts you chose to open anyway (until the app is closed)
    private String sslAsking = "";     // host of the question that is open now
    private boolean sslSkipped;        // another request of that host was refused while the question was open: reload after "Open anyway"
    private volatile String wantHost = "";   // host of the page being loaded (typed, tapped, redirected): only that one is ever asked about

    private static String hostOf(String u) {
        try { String h = Uri.parse(u == null ? "" : u).getHost(); return h == null ? "" : h.toLowerCase(java.util.Locale.US); }
        catch (Throwable e) { return ""; }
    }

    /** Sites that hold your logins: a wrong certificate there is never "open anyway" (that is how accounts get stolen). */
    private static boolean neverBypassSsl(String h) {
        String[] no = {"claude.ai", "claude.com", "anthropic.com", "google.com", "googleapis.com", "gstatic.com", "youtube.com",
                "microsoft.com", "live.com", "office.com", "microsoftonline.com", "openai.com", "chatgpt.com", "apple.com", "github.com"};
        for (String d : no) if (h.equals(d) || h.endsWith("." + d)) return true;
        return false;
    }

    // ---- printing ----
    private WebView printHold;          // a window the page closed right after asking to print: kept hidden until the print job is done
    private WebView printBusy;          // the window whose print job is running
    private volatile long popPrintAt;   // when a page last called print() on a window it opened itself

    // ---- passwords ----
    private boolean pwAsking, pwPendingOpen;   // a "Save password?" / "restore passwords" box is open
    private Button fillChip;
    private String chipHost = "";
    private final Runnable chipHide = this::hideFillChip;

    private PermissionRequest pendingPerm;
    private ValueCallback<Uri[]> filePathCb;
    private String pendingLink;
    private Runnable ownerOk;   // what to run after the screen-lock check (cards)
    private String[] pendingDownload;

    private boolean locked = false, authBusy = false, inForeground = false;
    private long pausedAt = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // keeps the "time since the first message" on the session rows fresh (once a minute, only while the app is in front)
    private final Runnable winTick = new Runnable() {
        @Override public void run() {
            if (store != null && store.showWin && rows != null && inForeground) {
                for (Store.Tab t : store.tabs) if (winRunning(t, System.currentTimeMillis())) { rows.notifyDataSetChanged(); break; }
            }
            handler.postDelayed(this, 30000);
        }
    };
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
        localSrc = this::localWant;
        Local.init(this, localSrc);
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
        handler.postDelayed(this::checkPendingPasswords, 1500);   // passwords that came with a restored backup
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
        if (getIntent() != null && getIntent().getBooleanExtra("dm", false)) {
            getIntent().removeExtra("dm");
            if (!locked) handler.post(this::openDm);
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        Uri d = i.getData();
        Dbg.d("onNewIntent link=" + (d != null ? Dbg.url(d.toString()) : "none"));
        if (i.getBooleanExtra("eng", false)) { i.removeExtra("eng"); engWindow(true); return; }
        if (i.getBooleanExtra("dm", false)) { i.removeExtra("dm"); if (!locked) openDm(); return; }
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
        handler.removeCallbacks(winTick);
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
        Dlg.reset();
        Dm.detach();   // closes the download window; downloads themselves keep running in their service
        // Release everything this Activity owns. Before, the page, the hidden pages and the handler
        // callbacks (syncTick, limitTick) survived here and kept eating RAM next to the new Activity.
        destroying = true;
        try { handler.removeCallbacksAndMessages(null); } catch (Throwable ignored) { }
        try { autoH.removeCallbacksAndMessages(null); } catch (Throwable ignored) { }
        try { destroyWeb("activity-destroyed"); } catch (Throwable e) { Dbg.d("onDestroy destroyWeb failed: " + e); }
        try { dropHidden(false); } catch (Throwable e) { Dbg.d("onDestroy dropHidden failed: " + e); }
        try { Local.release(localSrc); } catch (Throwable e) { Dbg.d("onDestroy local release failed: " + e); }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        fg = true;
        handler.removeCallbacks(limitTick);
        handler.postDelayed(limitTick, 6000);
        handler.removeCallbacks(winTick);
        handler.postDelayed(winTick, 1000);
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
            if (filePathCb != null || pendingPerm != null || sendCb != null || printBusy != null) { Dbg.d("trim skipped: picker/permission open"); return; }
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
        dmBtn = button("\u2193");   // download manager
        dmBtn.setTextSize(18);
        dmBtn.setOnClickListener(v -> openDm());
        head.addView(dmBtn, new LinearLayout.LayoutParams(WRAP, WRAP));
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

        quickBtn = button("VPN");
        quickBg = quickBtn.getBackground();
        quickTx = quickBtn.getTextColors();
        quickBtn.setMinWidth(dp(64));
        quickBtn.setMinimumWidth(dp(64));
        quickBtn.setMinHeight(0);
        quickBtn.setMinimumHeight(0);
        quickBtn.setPadding(dp(8), 0, dp(8), 0);
        quickBtn.setVisibility(View.GONE);
        quickBtn.setOnClickListener(v -> { if (cur != null) toggleLocal(cur); });
        bar.addView(quickBtn, new LinearLayout.LayoutParams(WRAP, MATCH));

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
            if (t.local) sb.append("  \u00B7  LOCAL internet (no VPN)");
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
            final long nowW = System.currentTimeMillis();
            final boolean winOn = store.showWin && winRunning(t, nowW);
            if (t.limitUntil > 0 || am != Auto.M_NONE || winOn) {   // far right: limit end time + automation mark + 5-hour timer; stay until the session is tapped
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
                if (winOn) {   // time since the first message of this 5-hour window + what is left: green, orange from 4 h, red from 4.5 h
                    long el = nowW - t.winStart;
                    int wc = el >= 270 * 60000L ? 0xFFC62828 : el >= 240 * 60000L ? 0xFFC25E00 : 0xFF2E7D32;
                    TextView wt = new TextView(MainActivity.this);
                    wt.setText("\u23F1 " + hm(el) + " / 5h");
                    wt.setTextSize(13);
                    wt.setTypeface(Typeface.DEFAULT_BOLD);
                    wt.setTextColor(wc);
                    wt.setGravity(Gravity.CENTER);
                    right.addView(wt);
                    TextView wl = new TextView(MainActivity.this);   // how long you can still talk, and when the window ends
                    wl.setText(hmUp(t.winStart + WIN_MS - nowW) + " left \u00B7 " + clockText(t.winStart + WIN_MS));
                    wl.setTextSize(11);
                    wl.setTextColor(wc);
                    wl.setGravity(Gravity.CENTER);
                    right.addView(wl);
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
            new Dlg(this)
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
        hideFillChip();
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
        updateQuickBtn();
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
        new Dlg(this).setTitle(title).setView(Ui.scroll(this, Ui.frame(this, e)))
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
        rNone.setText("Normal session (not linked)"); rNone.setId(100);
        rg.addView(rNone);
        // radio id 99 = make this session a NEW MAIN (it holds Google accounts); with "Unlimited MAIN sessions" OFF only MAIN 1 and 2 can be made
        if (store.unlimitedMain || store.nextFreeMain() <= 2) {
            android.widget.RadioButton rNew = new android.widget.RadioButton(this);
            rNew.setText("New MAIN " + store.nextFreeMain() + " (sign in to your Google accounts in it)");
            rNew.setId(99);
            rg.addView(rNew);
        }
        // radio id = 100 + the MAIN number; MAIN 1 and 2 always show, higher ones only when they exist
        final int topMain = Math.max(2, store.highestMain());
        for (int g = 1; g <= topMain; g++) {
            boolean ok = store.main(g) != null;
            if (g > 2 && !ok) continue;
            android.widget.RadioButton r = new android.widget.RadioButton(this);
            r.setText("Link to MAIN " + g + (ok ? "" : " (not set)"));
            r.setId(100 + g);
            r.setEnabled(ok);
            rg.addView(r);
        }
        rg.check(100);
        box.addView(rg);
        new Dlg(this).setTitle("New session").setView(Ui.scroll(this, box))
                .setPositiveButton("Open", (d, w) -> {
                    String n = nameE.getText().toString().trim();
                    String u = urlE.getText().toString().trim();
                    if (u.isEmpty()) u = store.home;
                    else if (!u.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) u = "https://" + u;
                    Store.Tab t = store.create(n);
                    if (n.isEmpty()) t.name = "Session " + store.counter;
                    t.url = u;
                    int c = rg.getCheckedRadioButtonId();
                    if (c == 99) {
                        t.main = true;
                        t.link = false;
                        t.grp = store.nextFreeMain();
                        Toast.makeText(this, "MAIN " + t.grp + ": sign in to your Google accounts in this session. Linked sessions copy them.",
                                Toast.LENGTH_LONG).show();
                    } else {
                        t.link = c != 100;
                        if (t.link) t.grp = Math.max(1, c - 100);
                    }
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
        new Dlg(this).setTitle("Move \"" + t.name + "\" to")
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
        new Dlg(this).screen("folder", () -> folderOptions(f)).setTitle(f).setItems(items, (d, w) -> {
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
                new Dlg(this).setTitle("Delete folder \"" + f + "\"?")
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
        labels.add("Local internet (no VPN): " + (t.local ? "ON (tap = back to the VPN)" : "OFF (tap = go without the VPN)"));
        acts.add(() -> toggleLocal(t));
        labels.add("Highlight color of this row: " + (t.hl == 0 ? "none" : String.format(java.util.Locale.US, "#%06X", t.hl & 0xFFFFFF)));
        acts.add(() -> pickHighlight(t));
        labels.add("Move to folder...");
        acts.add(() -> moveToFolder(t));
        labels.add("Automate this chat...");
        acts.add(() -> automateTab(t));
        labels.add("Remove from list (keep its logins)");
        acts.add(() -> parkTab(t));
        final boolean wr = winRunning(t, System.currentTimeMillis());   // the 5-hour timer: fix it if you sent the first message somewhere else
        labels.add(wr ? "5-hour timer: restart from now (started " + usedText(t.winStart) + ")" : "5-hour timer: start from now");
        acts.add(() -> { t.winStart = System.currentTimeMillis(); store.save(); refreshList(); toast("5-hour timer started."); });
        if (wr) {
            labels.add("5-hour timer: clear");
            acts.add(() -> { t.winStart = 0; store.save(); refreshList(); toast("5-hour timer cleared."); });
        }
        labels.add(t.limitUntil > 0 ? "Edit limit time" : "Set limit time");
        acts.add(() -> {
            java.util.Calendar c0 = java.util.Calendar.getInstance();
            if (t.limitUntil > 0) c0.setTimeInMillis(t.limitUntil);
            Dlg.timePicker(this, () -> tabOptions(t), (v, h, m) -> {
                java.util.Calendar c = java.util.Calendar.getInstance();
                c.set(java.util.Calendar.HOUR_OF_DAY, h); c.set(java.util.Calendar.MINUTE, m);
                c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
                if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(java.util.Calendar.DAY_OF_YEAR, 1);
                t.limitUntil = c.getTimeInMillis();
                store.save(); refreshList();
                autoOnLimit(t, t.url, false);
            }, c0.get(java.util.Calendar.HOUR_OF_DAY), c0.get(java.util.Calendar.MINUTE));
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
        labels.add("Desktop mode (looks like Chrome on a PC, wide page): " + (t.desktop ? "ON" : "OFF"));
        acts.add(() -> setDesktop(t, !t.desktop, false));
        if (t.main) {
            labels.add("Remove main flag");
            acts.add(() -> { t.main = false; store.save(); refreshList(); });
        } else {
            if (store.unlimitedMain) {
                // any number of MAIN sessions: one row opens a list (New MAIN n, or replace an existing one)
                labels.add("Set as MAIN... (each MAIN holds up to 10 Google accounts)");
                acts.add(() -> pickMainToSet(t));
                boolean canLink = false;
                for (int g : store.mainNumbers()) if (!(t.link && t.grp == g)) canLink = true;
                if (canLink) {
                    labels.add("Link Google accounts to a MAIN...");
                    acts.add(() -> pickMainToLink(t));
                }
            } else {
                for (int g = 1; g <= 2; g++) {
                    final int gg = g;
                    labels.add("Set as MAIN " + g + " (holds up to 10 Google accounts)");
                    acts.add(() -> setAsMain(t, gg));
                }
                for (int g : store.mainNumbers()) {
                    final int gg = g;
                    if (t.link && t.grp == g) continue;
                    labels.add("Link Google accounts to MAIN " + g);
                    acts.add(() -> linkToMain(t, gg));
                }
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
        new Dlg(this).screen("tab", () -> tabOptions(t)).setTitle(t.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    /** Makes session t the MAIN with number gg (a MAIN that had this number loses the flag). */
    private void setAsMain(final Store.Tab t, final int gg) {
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
    }

    /** Session t copies the Google accounts of MAIN gg. */
    private void linkToMain(final Store.Tab t, final int gg) {
        if (t.link) clearGoogleCookies(t);   // switching source: drop the old accounts first
        t.link = true;
        t.grp = gg;
        lastSync.remove(t.id);
        store.save();
        refreshList();
    }

    /** Hold a session > Set as MAIN...: a new MAIN number, or replace one that exists. */
    private void pickMainToSet(final Store.Tab t) {
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<Integer> nums = new ArrayList<>();
        int free = store.nextFreeMain();
        nums.add(free);
        names.add("New MAIN " + free);
        for (int g : store.mainNumbers()) {
            Store.Tab o = store.main(g);
            nums.add(g);
            names.add("MAIN " + g + " (replaces " + (o != null ? o.name : "") + ")");
        }
        new Dlg(this).setTitle("Set " + t.name + " as MAIN")
                .setItems(names.toArray(new String[0]), (d, w) -> setAsMain(t, nums.get(w)))
                .setNegativeButton("Cancel", null).show();
    }

    /** Hold a session > Link Google accounts to a MAIN...: pick one of the MAIN sessions. */
    private void pickMainToLink(final Store.Tab t) {
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<Integer> nums = new ArrayList<>();
        for (int g : store.mainNumbers()) {
            if (t.link && t.grp == g) continue;   // already linked to this one
            Store.Tab o = store.main(g);
            nums.add(g);
            names.add("MAIN " + g + (o != null ? ": " + o.name : ""));
        }
        if (nums.isEmpty()) return;
        new Dlg(this).setTitle("Link " + t.name + " to")
                .setItems(names.toArray(new String[0]), (d, w) -> linkToMain(t, nums.get(w)))
                .setNegativeButton("Cancel", null).show();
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
        new Dlg(this).setTitle("Edit session").setView(Ui.scroll(this, box))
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
        dlg[0] = new Dlg(this).setTitle("Highlight color: " + t.name).setView(box)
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
        new Dlg(this).setTitle("Put back in the list")
                .setItems(names, (d, w) -> {
                    Store.Tab t = store.parked.remove(w);
                    if (t.main && store.main(t.grp) != null) t.main = false;   // that MAIN slot is taken now
                    store.tabs.add(t);
                    store.save();
                    refreshList();
                }).setNegativeButton("Close", null).show();
    }

    private void confirmDelete(final Store.Tab t) {
        new Dlg(this)
                .setTitle("Delete \"" + t.name + "\"?")
                .setMessage("Its logins and data are erased. This cannot be undone.")
                .setPositiveButton("Delete", (d, w) -> deleteTab(t))
                .setNegativeButton("Cancel", null).show();
    }

    private void deleteTab(Store.Tab t) {
        dropHidden(t.id);
        if (t == cur) closePage("delete");
        store.tabs.remove(t);
        Local.forget(t.id); localSync();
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
    // Local internet (no VPN): a session goes out through the "AB Local Helper" app (see Local.java)
    // =====================================================================

    /** What Local needs to know: which page is on screen and which Local pages wait in the background. */
    private Local.Want localWant() {
        Local.Want w = new Local.Want();
        for (Store.Tab t : store.tabs) if (t.local) w.allLocal.add(t.id);
        if (cur != null && web != null) {
            w.curId = cur.id;
            w.curLocal = cur.local;
            if (cur.local) w.liveLocal.add(cur.id);
        }
        for (String id : hidden.keySet()) if (w.allLocal.contains(id)) w.liveLocal.add(id);
        return w;
    }

    /** The page on screen or the pages in the background changed: make the proxy fit (does nothing when Local is not used). */
    private void localSync() {
        if (destroying) return;
        try { Local.sync(null); } catch (Throwable e) { Dbg.d("local sync failed: " + e); }
    }

    /** Switches one session between the VPN and Local internet. */
    private void toggleLocal(final Store.Tab t) {
        if (!t.local && !Local.installed(this)) { askHelper(); return; }
        t.local = !t.local;
        store.save();
        refreshList();
        toast(t.local ? "LOCAL: this session now goes out without the VPN." : "VPN: this session uses the VPN again.");
        if (t == cur && web != null) {
            updateQuickBtn();
            final WebView w = web;
            Local.sync(() -> { try { if (w == web) w.reload(); } catch (Throwable e) { Dbg.d("reload after the switch failed: " + e); } });
        } else {
            dropHidden(t.id);     // a page kept in the background was made under the old route: open it fresh
            localSync();
        }
    }

    private void updateQuickBtn() {
        if (quickBtn == null) return;
        boolean show = store.quickLocal && cur != null;
        quickBtn.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        if (cur.local) {
            quickBtn.setText("LOCAL");
            quickBtn.setBackgroundColor(0xFF2E9E4F);
            quickBtn.setTextColor(Color.WHITE);
        } else {
            quickBtn.setText("VPN");
            if (quickBg != null) quickBtn.setBackground(quickBg);
            if (quickTx != null) quickBtn.setTextColor(quickTx);
        }
    }

    private void askHelper() {
        new Dlg(this).setTitle("Local internet needs the helper app")
                .setMessage("A small second app, \"AB Local Helper\", lets a session go out without the VPN while the rest of AB stays on it.\n\n"
                        + "Save it, open the saved file to install it, then add it to the apps your VPN app skips.")
                .setPositiveButton("Save helper app", (d, w) -> saveHelperApk())
                .setNeutralButton("How to set up", (d, w) -> localHowTo())
                .setNegativeButton("Cancel", null).show();
    }

    private void showLocalSettings() {
        final String[] items = {
                "Check now (is the helper ready?)",
                "Save helper app (then install it)",
                "How to set up (3 steps)"
        };
        new Dlg(this).screen("localset", this::showLocalSettings).setTitle("Local internet helper")
                .setItems(items, (d, w) -> {
                    if (w == 0) checkHelper();
                    else if (w == 1) saveHelperApk();
                    else localHowTo();
                }).show();
    }

    private void checkHelper() {
        toast("Asking the helper...");
        Local.check(r -> {
            if (destroying || isDestroyed()) return;
            new Dlg(this).setTitle("Local internet helper").setMessage(Local.describe(r)).setPositiveButton("OK", null).show();
        });
    }

    private void saveHelperApk() {
        new Thread(() -> {
            try {
                saveBytes(Local.helperApk(this), "application/vnd.android.package-archive", "AB-Local-Helper.apk", DL_REPLACE);
            } catch (Throwable e) {
                Dbg.d("save helper apk failed: " + e);
                toast("Could not save the helper app");
            }
        }, "ar-helperapk").start();
    }

    private void localHowTo() {
        new Dlg(this).setTitle("Local internet: set up once")
                .setMessage("1. Settings > Local internet helper > Save helper app. Open the saved file AB-Local-Helper.apk in your Downloads and install it.\n\n"
                        + "2. Open your VPN app and add \"AB Local Helper\" to the apps that skip the VPN. Then reconnect the VPN.\n\n"
                        + "3. Settings > Local internet helper > Check now. It must say READY.\n\n"
                        + "Then hold a session (or tap the 3 dots) > Local internet. Sites that your VPN sessions also use stay on the VPN.")
                .setPositiveButton("OK", null).show();
    }

    /** A download from a Local session: Android's download manager cannot use the helper, so AB fetches it itself (up to 64 MB). */
    private void localDownload(final String url, final String agent, final String mime, final String name, final int mode, final String ck) {
        toast("Downloading " + name);
        new Thread(() -> {
            try {
                HttpURLConnection c = Local.open(new URL(url), true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setInstanceFollowRedirects(true);
                if (agent != null) c.setRequestProperty("User-Agent", agent);
                if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
                int code = c.getResponseCode();
                if (code >= 400) throw new java.io.IOException("HTTP " + code);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[32768];
                    long tot = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        tot += n;
                        if (tot > 64L * 1024 * 1024) throw new java.io.IOException("too big");
                        bo.write(buf, 0, n);
                    }
                }
                saveBytes(bo.toByteArray(), mime, name, mode);
            } catch (Exception e) {
                Dbg.d("local download failed: " + e);
                toast(String.valueOf(e.getMessage()).contains("too big") ? "Local downloads are limited to 64 MB" : "Download failed");
            }
        }, "ar-localdl").start();
    }

    // =====================================================================
    // the page
    // =====================================================================

    private boolean has(String perm) { return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    /** Hide the "Android WebView" brand in client hints (Google sign-in checks it). */
    /** Passkeys: let the page use WebAuthn (navigator.credentials) through Android's Credential Manager.
     *  FOR_BROWSER = any website (needed for accounts.google.com). Whether the phone's passkey provider
     *  then accepts this app is decided by the provider (see README "Passkeys"). */
    private void enableWebAuthn(WebSettings ws) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                WebSettingsCompat.setWebAuthenticationSupport(ws, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER);
                Dbg.d("webauthn: support level " + WebSettingsCompat.getWebAuthenticationSupport(ws));
            } else {
                Dbg.d("webauthn: this WebView version has no WebAuthn support (update Android System WebView / Chrome)");
            }
        } catch (Throwable e) { Dbg.d("webauthn: setup failed: " + e); }
    }

    private void chromeBrands(WebSettings ws, boolean desktop) {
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
            UserAgentMetadata.Builder mb = new UserAgentMetadata.Builder().setBrandVersionList(b);
            if (desktop) {   // client hints of Chrome on a Windows PC (must agree with the desktop user-agent)
                mb.setPlatform("Windows").setPlatformVersion("10.0.0").setArchitecture("x86").setBitness(64)
                        .setModel("").setMobile(false).setFullVersion(full);
            } else {
                mb.setPlatform("Android").setMobile(true);
            }
            WebSettingsCompat.setUserAgentMetadata(ws, mb.build());
        } catch (Throwable e) { Dbg.d("brands failed: " + e); }
    }

    /** Who the page thinks we are: Chrome on the phone, or (desktop mode) Chrome on a Windows PC with a wide page. */
    private void applyIdentity(WebSettings s, boolean desktop) {
        String ua = s.getUserAgentString();
        if (desktop) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/(\\d+)").matcher(ua);
            String major = m.find() ? m.group(1) : "130";
            s.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                    + major + ".0.0.0 Safari/537.36");
            s.setUseWideViewPort(true);        // lay the page out wide, like a PC window
            s.setLoadWithOverviewMode(true);   // and show all of it; pinch to zoom in
        } else {
            // look like Chrome, not a WebView (helps Google sign-in pages)
            s.setUserAgentString(ua.replace("; wv", "").replace("Version/4.0 ", ""));
        }
        chromeBrands(s, desktop);
    }

    /** Document-start script for desktop mode: a PC-like navigator/screen, and a wide viewport that the page cannot undo. */
    private String deskJs() {
        int w = Math.max(600, Math.min(3000, store.deskWidth));
        return "(function(){if(window.__arDesk)return;window.__arDesk=1;try{"
                + "function def(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v},configurable:true})}catch(e){}}"
                + "def(Navigator.prototype,'platform','Win32');def(Navigator.prototype,'maxTouchPoints',0);"
                + "def(Screen.prototype,'width',1920);def(Screen.prototype,'height',1080);"
                + "def(Screen.prototype,'availWidth',1920);def(Screen.prototype,'availHeight',1040);"
                + "var W=" + w + ",armed=0;"
                + "function fix(){try{var h=document.head;if(!h)return;"
                + "var ms=document.querySelectorAll('meta[name=viewport]');"
                + "if(!ms.length){var m=document.createElement('meta');m.setAttribute('name','viewport');h.appendChild(m);ms=[m]}"
                + "var c='width='+W;for(var i=0;i<ms.length;i++){if(ms[i].getAttribute('content')!==c)ms[i].setAttribute('content',c)}}catch(e){}}"
                + "var mo=new MutationObserver(function(){fix();arm()});"
                + "function arm(){if(armed)return;if(document.head){armed=1;mo.disconnect();"
                + "mo.observe(document.head,{childList:true,subtree:true,attributes:true,attributeFilter:['content','name']})}}"
                + "if(document.documentElement)mo.observe(document.documentElement,{childList:true});"
                + "document.addEventListener('DOMContentLoaded',function(){fix();arm()});"
                + "fix();arm()}catch(e){}})();";
    }

    /** Desktop (PC) mode for one session. A page that is open is rebuilt with the new identity; its back history is kept. */
    private void setDesktop(final Store.Tab t, boolean on, boolean reopen) {
        t.desktop = on;
        store.save();
        dropHidden(t.id);   // an old hidden page was made with the old identity
        if (t == cur && web != null) {
            destroyWeb("desktop");
            if (reopen) openTab(t, t.url);   // load the same address again with the new identity (the back history is restored too)
        }
        Toast.makeText(this, on ? "Desktop mode ON: the page looks like Chrome on a PC. Pinch to zoom in."
                : "Desktop mode OFF", Toast.LENGTH_LONG).show();
        if (!reopen) refreshList();
    }

    /** Settings: how wide the page is laid out in desktop mode. */
    private void pickDeskWidth() {
        final int[] ws = {800, 980, 1280, 1440, 1920};
        String[] labels = new String[ws.length];
        int sel = 2;
        for (int i = 0; i < ws.length; i++) {
            labels[i] = ws[i] + " px" + (ws[i] == 980 ? " (like a phone's \"desktop site\")" : ws[i] == 1280 ? " (laptop, default)"
                    : ws[i] == 1920 ? " (big monitor, tiny text)" : "");
            if (ws[i] == store.deskWidth) sel = i;
        }
        new Dlg(this).setTitle("Desktop mode page width")
                .setSingleChoiceItems(labels, sel, (d2, k) -> {
                    store.deskWidth = ws[k];
                    store.save();
                    d2.dismiss();
                    Toast.makeText(this, "Desktop width " + ws[k] + " px. Applies the next time a desktop page opens.", Toast.LENGTH_LONG).show();
                    showSettings();
                }).setNegativeButton("Cancel", null).show();
    }

    /** Settings: how many pages stay alive in the background (the old fixed number was 4). */
    private void pickKeepAlive() {
        final int[] ns = {1, 2, 4, 6, 8, 12};
        String[] labels = new String[ns.length];
        int sel = 2;
        for (int i = 0; i < ns.length; i++) {
            labels[i] = ns[i] + (ns[i] == 1 ? " page" : " pages")
                    + (ns[i] == 4 ? " (default)" : ns[i] == 1 ? " (least RAM)" : ns[i] == 12 ? " (most RAM)" : "");
            if (ns[i] == store.keepAlive) sel = i;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));
        TextView t1 = new TextView(this);
        t1.setText("Pages kept alive in the background");
        t1.setTextSize(20);
        t1.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView t2 = new TextView(this);
        t2.setText("Each kept page uses roughly 100-300 MB of RAM, depending on the site. More pages = faster switching, "
                + "but Android may close AB when memory runs low. Pages pinned with \"Keep page alive, never reload\" are never dropped.");
        t2.setTextSize(13);
        t2.setPadding(0, dp(6), 0, 0);
        box.addView(t1);
        box.addView(t2);
        new Dlg(this).setCustomTitle(box)
                .setSingleChoiceItems(labels, sel, (d2, k) -> {
                    store.keepAlive = ns[k];
                    store.save();
                    d2.dismiss();
                    Toast.makeText(this, ns[k] + (ns[k] == 1 ? " page" : " pages") + " kept alive. A lower number takes effect the next time you switch sessions.", Toast.LENGTH_LONG).show();
                    showSettings();
                }).setNegativeButton("Cancel", null).show();
    }

    /** For the bug report: what an intent:// link asks for (extras: names and kinds only, never the values). */
    private static String describeIntent(Intent in) {
        StringBuilder sb = new StringBuilder();
        sb.append("action=").append(in.getAction()).append(" pkg=").append(in.getPackage())
                .append(" cmp=").append(in.getComponent() != null ? in.getComponent().flattenToShortString() : "null");
        Uri d = in.getData();
        sb.append(" data=").append(d == null ? "null" : Dbg.url(d.toString()));
        sb.append(" type=").append(in.getType()).append(" flags=0x").append(Integer.toHexString(in.getFlags()));
        try {
            Bundle ex = in.getExtras();
            if (ex != null) {
                sb.append(" extras=");
                for (String k : ex.keySet()) {
                    Object v = ex.get(k);
                    sb.append(k).append(':').append(v == null ? "null" : v.getClass().getSimpleName());
                    if (v instanceof String) sb.append('(').append(((String) v).length()).append(')');
                    sb.append(',');
                }
            }
        } catch (Throwable e) { sb.append(" extras=?"); }
        return sb.toString();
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
                Dbg.d("intent request: " + describeIntent(intent));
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
        hideFillChip();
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
                while (hidden.size() > maxHidden()) {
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
        localSync();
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
                localSync();
                Dbg.d("TIMING " + t.id + " from memory, instant (+" + (SystemClock.elapsedRealtime() - tapAt) + " ms) url=" + Dbg.url(t.url));
                showPage();
                return;
            }
            try { kept.web.destroy(); } catch (Throwable ignored) { }
            if (kept.popup != null) { try { kept.popup.destroy(); } catch (Throwable ignored) { } }
        }

        web = new PasteWebView(this);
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
        applyIdentity(s, t.desktop);   // look like Chrome (not a WebView); desktop mode: Chrome on a PC
        try {   // do not announce our package name to websites (Google checks this header)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, new HashSet<String>());
            }
        } catch (Throwable ignored) { }
        enableWebAuthn(s);   // passkeys (WebAuthn) through Android Credential Manager

        web.addJavascriptInterface(new Bridge(t), "ARB");
        try {   // run in every frame before the page's own scripts
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, HOOK_JS, new HashSet<String>(Arrays.asList("*")));
                WebViewCompat.addDocumentStartJavaScript(web, LIMIT_JS, new HashSet<String>(Arrays.asList("https://claude.ai", "https://*.claude.ai")));
                WebViewCompat.addDocumentStartJavaScript(web, SENT_JS, new HashSet<String>(Arrays.asList("https://claude.ai", "https://*.claude.ai")));
                String capJs = Pass.captureJs(this);
                if (!capJs.isEmpty()) WebViewCompat.addDocumentStartJavaScript(web, capJs, new HashSet<String>(Arrays.asList("*")));
            }
        } catch (Throwable e) {
            Dbg.d("document-start script failed: " + e);
        }
        try {   // desktop (PC) mode: PC-like navigator/screen and a wide viewport
            if (t.desktop && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, deskJs(), new HashSet<String>(Arrays.asList("*")));
                Dbg.d("desktop mode " + t.id + ": PC identity, width " + store.deskWidth);
            }
        } catch (Throwable e) { Dbg.d("desktop script failed: " + e); }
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
                v.evaluateJavascript(LIMIT_JS, null);  // same for the instant limit pop-up observer (it checks the host itself)
                v.evaluateJavascript(SENT_JS, null);   // same for the "message sent" watcher (it checks the host itself)
                String cj = Pass.captureJs(MainActivity.this);   // same for the login-form watcher (top page, https only)
                if (!cj.isEmpty()) v.evaluateJavascript(cj, null);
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
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                try {   // only notes which site the page itself is loading (any way it was started); returns null = load it normally
                    if (r != null) Local.learn(mine.id, r.getUrl().getHost());
                    if (r != null && r.isForMainFrame() && v == web) wantHost = hostOf(r.getUrl().toString());
                } catch (Throwable ignored) { }
                return null;
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, android.webkit.WebResourceError e) {
                try {   // the page itself could not load: say why. Before, this was silent (blank page, nothing in the log).
                    if (r == null || e == null || !r.isForMainFrame()) return;
                    String why = String.valueOf(e.getDescription());
                    Dbg.d("load error " + mine.id + " " + e.getErrorCode() + " " + why + " " + Dbg.url(r.getUrl().toString()));
                    if (why.contains("ERR_ABORTED")) return;   // Back pressed / another page opened: not an error
                    if (mine == cur && inForeground && v == web)
                        Toast.makeText(MainActivity.this, "Page did not load: " + why + "\n" + hostOf(r.getUrl().toString()), Toast.LENGTH_LONG).show();
                } catch (Throwable ignored) { }
            }
            @Override public void onReceivedSslError(final WebView v, final android.webkit.SslErrorHandler h, android.net.http.SslError err) {
                final String host = hostOf(err == null ? "" : err.getUrl());
                final int pe = err == null ? -1 : err.getPrimaryError();
                try {
                    Dbg.d("ssl error " + mine.id + " host=" + host + " primary=" + pe + " wanted=" + wantHost);
                    boolean thePage = !host.isEmpty() && (host.equals(wantHost) || host.equals(hostOf(v.getUrl())) || host.equals(hostOf(v.getOriginalUrl())));
                    if (host.isEmpty() || neverBypassSsl(host) || !thePage || mine != cur || v != web) { h.cancel(); return; }   // default behaviour
                    if (sslOk.contains(host)) { h.proceed(); return; }
                    if (host.equals(sslAsking)) { sslSkipped = true; h.cancel(); return; }   // the question is already open
                    String why;
                    switch (pe) {
                        case android.net.http.SslError.SSL_EXPIRED: why = "The certificate has expired."; break;
                        case android.net.http.SslError.SSL_IDMISMATCH: why = "The certificate was made for a different website name."; break;
                        case android.net.http.SslError.SSL_UNTRUSTED: why = "The certificate is not from an authority this phone trusts (often the server is missing its intermediate certificate)."; break;
                        case android.net.http.SslError.SSL_NOTYETVALID: why = "The certificate is not valid yet. Check that the date and time of this phone are right."; break;
                        case android.net.http.SslError.SSL_DATE_INVALID: why = "The certificate date is wrong. Check that the date and time of this phone are right."; break;
                        default: why = "The certificate is not valid.";
                    }
                    sslAsking = host;
                    sslSkipped = false;
                    new Dlg(MainActivity.this)
                            .setTitle("Security certificate problem")
                            .setMessage(host + "\n\n" + why + "\n\nOpen it anyway?\nWhat you type there (passwords, ID numbers) could be read by someone on the same network. Only do this for a site you know and trust.\n\nThe choice is kept until the app is closed.")
                            .setCancelable(false)
                            .setNegativeButton("Cancel", (d, w) -> { sslAsking = ""; h.cancel(); })
                            .setPositiveButton("Open anyway", (d, w) -> {
                                sslOk.add(host);
                                sslAsking = "";
                                h.proceed();
                                if (sslSkipped) handler.postDelayed(() -> { if (v == web) v.reload(); }, 500);   // parts of the page were refused meanwhile
                            })
                            .show();
                } catch (Throwable e) {
                    sslAsking = "";
                    Dbg.d("ssl handler failed: " + e);
                    try { h.cancel(); } catch (Throwable ignored) { }
                }
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                Dbg.d("RENDER PROCESS GONE crashed=" + d.didCrash() + " (killed by Android = low memory)");
                if (v != web) { dropHiddenView(v); return true; }
                if (v == web) {
                    destroyWeb("render-gone");
                    cur = null;
                    store.save();
                    localSync();
                    showSessions();
                    Toast.makeText(MainActivity.this,
                            "The page was closed (probably low memory). Tap the session to reopen it.",
                            Toast.LENGTH_LONG).show();
                }
                return true;   // we handled it: the app itself keeps running
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                try { if (r.isForMainFrame() && !r.isRedirect()) Dm.noteNav(u); } catch (Throwable ignored) { }   // download manager: the link the user tapped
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
                    final WebView pw = new PasteWebView(MainActivity.this);
                    if (profilesOk) WebViewCompat.setProfile(pw, mine.id);
                    CookieManager cm = profilesOk ? ProfileStore.getInstance().getOrCreateProfile(mine.id).getCookieManager()
                            : CookieManager.getInstance();
                    cm.setAcceptThirdPartyCookies(pw, true);
                    WebSettings ps = pw.getSettings();
                    ps.setJavaScriptEnabled(true);
                    ps.setDomStorageEnabled(true);
                    ps.setSupportMultipleWindows(false);
                    applyIdentity(ps, mine.desktop);   // the sign-in / sign-up window looks like the page: Chrome on the phone, or on a PC
                    try {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(ps, new HashSet<String>());
                    } catch (Throwable ignored) { }
                    enableWebAuthn(ps);
                    ps.setMediaPlaybackRequiresUserGesture(false);
                    ps.setAllowFileAccess(false);
                    try {   // desktop mode: the sign-in / sign-up window gets the same PC identity
                        if (mine.desktop && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                            WebViewCompat.addDocumentStartJavaScript(pw, deskJs(), new HashSet<String>(Arrays.asList("*")));
                    } catch (Throwable ignored) { }
                    try {   // a pinned session's chat window must not learn that you left either
                        if (pinned(mine) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                            WebViewCompat.addDocumentStartJavaScript(pw, VIS_JS, new HashSet<String>(Arrays.asList("*")));
                    } catch (Throwable ignored) { }
                    pw.setWebViewClient(new WebViewClient() {
                        @Override public void onPageStarted(WebView w, String u, Bitmap f) { Dbg.d("popup page started " + Dbg.url(u)); }
                        @Override public void onPageFinished(WebView w, String u) { w.evaluateJavascript(POP_PRINT_JS, null); }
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
                    attachImageMenu(pw);
                    pw.addJavascriptInterface(new PopBridge(pw), "ARP");
                    try {
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                            WebViewCompat.addDocumentStartJavaScript(pw, POP_PRINT_JS, new HashSet<String>(Arrays.asList("*")));
                    } catch (Throwable ignored) { }
                    pw.setWebChromeClient(new WebChromeClient() {
                        @Override public void onCloseWindow(WebView w) {
                            if (w == popup && SystemClock.elapsedRealtime() - popPrintAt < 20000) {
                                // the page printed and closed the window in the same breath: keep it (hidden) until it is printed
                                Dbg.d("popup asked to print, then to close: kept hidden until printed");
                                printHold = w;
                                popup = null;
                                w.setVisibility(View.INVISIBLE);
                                handler.postDelayed(MainActivity.this::printPopupNow, 700);
                                return;
                            }
                            Dbg.d("popup closed by page");
                            closePopup();
                        }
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
        attachImageMenu(web);

        holder.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        syncLater(t);
        final String target = urlOverride != null ? urlOverride : t.url;
        final boolean forced = urlOverride != null;
        final WebView page = web;
        Local.learn(t.id, Local.hostOf(target));          // the site this page is about to open is known before it loads
        Local.gate(() -> {                                 // waits a moment until the proxy fits this page (at once when Local is not used)
            boolean restored = false;
            Bundle st = loadWebState(mine.id);
            if (st != null) {
                try {
                    WebBackForwardList rl = page.restoreState(st);
                    restored = rl != null && rl.getSize() > 0;
                } catch (Throwable e) {
                    Dbg.d("restoreState failed: " + e);
                }
            }
            if (forced || !restored) {
                mine.url = target;
                page.loadUrl(target);
            }
            Dbg.d("opened " + mine.id + " historyRestored=" + restored + " url=" + Dbg.url(target));
        });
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
        if (fillChip != null && fillChip.getVisibility() == View.VISIBLE && !Pass.hostKey(u).equals(chipHost)) hideFillChip();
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
        if (store.stopBtns && web != null) {
            labels.add("Stop loading (the page stays)");
            acts.add(() -> {
                if (web != null) { web.stopLoading(); Toast.makeText(this, "Stopped", Toast.LENGTH_SHORT).show(); }
            });
            labels.add("Stop and free RAM (close this page, keep the session)");
            acts.add(() -> {
                if (web != null) { try { web.stopLoading(); } catch (Throwable ignored) { } }
                closePage("stop");   // the page is destroyed, not kept hidden: its RAM is released
            });
        }
        if (web != null) {
            final boolean dk = cur.desktop;
            labels.add("Desktop mode (like a PC): " + (dk ? "ON" : "OFF"));
            acts.add(() -> { if (cur != null) setDesktop(cur, !dk, true); });
        }
        if (!cur.main && web != null) { labels.add("New chat"); acts.add(() -> { if (web != null) web.loadUrl("https://claude.ai/new"); }); }
        if (cur.main) { labels.add("Bookmarks"); acts.add(this::showBookmarks); }
        if (web != null && web.canGoForward()) { labels.add("Forward"); acts.add(() -> { if (web != null) web.goForward(); }); }
        labels.add("Downloads (manager)");
        acts.add(this::openDm);
        labels.add("Reload");
        acts.add(() -> { if (web != null) web.reload(); });
        if (web != null) { labels.add("Print / Save as PDF  (\u0686\u0627\u067E)"); acts.add(this::printNow); }
        if (web != null) { labels.add("Capture page as image / HTML..."); acts.add(this::captureNow); }
        labels.add("Rename this session");
        acts.add(() -> askText("Rename session", cur.name, s -> {
            if (!s.isEmpty() && cur != null) { cur.name = s; store.save(); Flows.refreshNames(this); updateNameLabel(); }
        }));
        labels.add("Automate this chat...");
        acts.add(this::automateHere);
        if (web != null) {
            String rh = web.getUrl() == null ? "" : Route.norm(Uri.parse(web.getUrl()).getHost());
            if (!rh.isEmpty()) { labels.add("Always open " + rh + " in this session"); acts.add(this::routeHere); }
            labels.add("Read the limit time on screen now");
            acts.add(this::readLimitNow);
            labels.add("Scan the pop-up on screen (add its words to the limit detection)");
            acts.add(this::scanPopupNow);
            labels.add("Fill saved password...");
            acts.add(this::fillSavedPassword);
            labels.add("Fill card...");
            acts.add(this::fillCardNow);
            labels.add("Fill one-time code (from clipboard)");
            acts.add(this::fillOtpNow);
        }
        labels.add("Copy bug report");
        acts.add(this::copyBugReport);
        labels.add("Close page (keeps the session)");
        acts.add(() -> closePage("menu"));
        labels.add("Local internet (no VPN): " + (cur.local ? "ON (tap = back to the VPN)" : "OFF (tap = go without the VPN)"));
        acts.add(() -> { if (cur != null) toggleLocal(cur); });
        new Dlg(this).screen("page", this::pageMenu).setTitle(cur.name)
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
        new Dlg(this).screen("bookmarks", this::showBookmarks).setTitle("Bookmarks").setItems(labels, (d, w) -> {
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
        new Dlg(this).setTitle("Tap a bookmark to remove it").setItems(labels, (d, w) -> {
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

    /** Settings > Copy Shizuku bug report: the normal report + what Android itself logged about Google Play services, SMS and the SIM. */
    private void copyShizukuReport() {
        if (!Sh.granted()) {
            if (Sh.running()) {
                Sh.request(100);
                Toast.makeText(this, "Allow AB in the Shizuku box, then tap this again.", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "Start Shizuku first (Wireless debugging), then tap this again.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        Toast.makeText(this, "Collecting... a few seconds.", Toast.LENGTH_SHORT).show();
        final String head = Dbg.report(this, store, cur != null ? cur.id : "none", web != null, 100);
        new Thread(() -> {
            String r;
            try { r = head + Sh.deepReport(); }
            catch (Throwable e) { r = head + "\n---- Shizuku report failed: " + e + "\n"; }
            final String text = r;
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("AB Shizuku bug report", text));
                    Toast.makeText(this, "Shizuku bug report copied (phone numbers, e-mails and codes are hidden). Paste it in a chat with Claude.",
                            Toast.LENGTH_LONG).show();
                } catch (Throwable e) {
                    Toast.makeText(this, "Could not copy: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        }).start();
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
        new Dlg(this).setTitle("Open link in which session?")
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
        new Dlg(this).setTitle("Copy Microsoft accounts of \"" + t.name + "\" to...")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    final Store.Tab to = targets.get(w);
                    new Dlg(this).setTitle("Replace Microsoft logins in \"" + to.name + "\"?")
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
        new Dlg(this).screen("statusbar", this::askStatusBar).setTitle("Status bar")
                .setItems(new String[] { "Background color...", "Clock/icons: " + ICON_LABELS[store.statusIcons] }, (d, w) -> {
                    if (w == 0) askStatusColor();
                    else {
                        new Dlg(this).setTitle("Clock/icons").setSingleChoiceItems(ICON_LABELS, store.statusIcons, (d2, k) -> {
                            store.statusIcons = k; store.save(); applyStatusBar(); d2.dismiss();
                        }).setNegativeButton("Cancel", null).show();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void askStatusColor() {
        new Dlg(this).screen("statuscolor", this::askStatusColor).setTitle("Status bar color").setItems(BAR_NAMES, (d2, k) -> {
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
    }

    private void showSettings() {
        Flows.load(this);
        final String[] base = {
                "Copy bug report (last 200 lines)",
                "Make APK (clone with my sessions)...",
                "Fingerprint / screen lock: " + (store.lock ? "ON" : "OFF"),
                "Home page for new sessions:\n" + store.home,
                "Downloads: " + DL_LABELS[store.dlMode],
                "Download file names:\n" + dlSummary(),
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
                "Cards (encrypted, fingerprint needed): " + Vault.count(this),
                "Passwords: " + Pass.count(this),
                "Limit time detection: " + LIMIT_MODES[store.limitMode] + (store.limitMode == 0 ? "" : "  (scan " + (store.limitScanSec == 0 ? "off" : "every " + store.limitScanSec + " s") + ")"),
                "Ask-first box: \"Try again in...\" button: " + (store.askRetry ? "ON" : "OFF"),
                "Time since the first message (5-hour window) on the session list: " + (store.showWin ? "ON" : "OFF"),
                "VPN / LOCAL button next to the 3 dots on every session page: " + (store.quickLocal ? "ON" : "OFF"),   // row 21
                "Local internet helper (sessions without the VPN)...",                                                  // row 22
                "Unlimited MAIN sessions: " + (store.unlimitedMain ? "ON" : "OFF (only MAIN 1 and MAIN 2)"),            // row 23
                "Copy Shizuku bug report (Google Play services, SMS, SIM and similar problems)",                       // row 24
                "Desktop mode page width: " + store.deskWidth + " px",                                                  // row 25
                "Stop buttons in the page menu (Stop loading / Stop and free RAM): " + (store.stopBtns ? "ON" : "OFF"),  // row 26
                "Download manager (up to 32 parts, like IDM): " + Dm.get(this).summary(),                                // row 27
                "Pages kept alive in the background: " + store.keepAlive + (store.keepAlive == 4 ? "  (default)" : "")   // row 28
        };
        // display order: the Shizuku bug report sits right under the normal one; the other rows keep their place
        final int[] order = new int[base.length];
        order[0] = 0;
        order[1] = 24;
        for (int i = 1; i <= 23; i++) order[i + 1] = i;
        order[25] = 25;
        order[26] = 26;
        order[27] = 27;
        order[28] = 28;
        final String[] items = new String[base.length];
        for (int i = 0; i < items.length; i++) items[i] = base[order[i]];
        new Dlg(this).screen("settings", this::showSettings).setTitle("Settings").setItems(items, (d, w) -> {
            w = order[w];
            if (w == 23) {
                store.unlimitedMain = !store.unlimitedMain;
                store.save();
                Toast.makeText(this, store.unlimitedMain
                        ? "ON: hold a session > Set as MAIN... makes as many MAIN sessions as you want."
                        : "OFF: only MAIN 1 and MAIN 2 can be made (the MAIN sessions you already have keep working).", Toast.LENGTH_LONG).show();
                showSettings();
                return;
            }
            if (w == 24) { copyShizukuReport(); return; }
            if (w == 25) { pickDeskWidth(); return; }
            if (w == 26) { store.stopBtns = !store.stopBtns; store.save(); showSettings(); return; }
            if (w == 27) { openDm(); return; }
            if (w == 28) { pickKeepAlive(); return; }
            if (w == 5) { showDlNames(); return; }   // Download file names (new row under Downloads)
            if (w == 17) { showPasswords(); return; }   // Passwords (new row under Cards)
            if (w > 17) w--;
            if (w > 5) w--;                          // the rows below keep their old numbers
            if (w == 0) copyBugReport();
            else if (w == 1) askMakeApk();
            else if (w == 2) toggleLock();
            else if (w == 3) askText("Home page", store.home, s -> {
                if (!s.isEmpty()) {
                    store.home = (s.startsWith("http://") || s.startsWith("https://")) ? s : "https://" + s;
                    store.save();
                }
            });
            else if (w == 4) new Dlg(this).setTitle("Downloads")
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
            else if (w == 16) showLimitSettings();
            else if (w == 17) {
                store.askRetry = !store.askRetry;
                store.save();
                Toast.makeText(this, store.askRetry
                        ? "ON: the Ask-first box has OK, Try again in..., Cancel."
                        : "OFF: the Ask-first box has only OK and Cancel.", Toast.LENGTH_LONG).show();
                showSettings();
            }
            else if (w == 18) {
                store.showWin = !store.showWin;
                store.save();
                refreshList();
                Toast.makeText(this, store.showWin
                        ? "ON: each session shows the time since its first message (up to 5h)."
                        : "OFF: the 5-hour timer is hidden (it keeps counting in the background).", Toast.LENGTH_LONG).show();
                showSettings();
            }
            else if (w == 19) {
                store.quickLocal = !store.quickLocal;
                store.save();
                updateQuickBtn();
                Toast.makeText(this, store.quickLocal ? "ON: every session page has a VPN / LOCAL button next to the 3 dots." : "OFF: the VPN / LOCAL button is hidden.", Toast.LENGTH_LONG).show();
                showSettings();
            }
            else if (w == 20) showLocalSettings();
            else if (w == 7) {
                store.fast = !store.fast;
                store.save();
                keepAlive();
                if (store.fast) preload(); else dropHidden(false);
                Toast.makeText(this, "Fast start: " + (store.fast ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
            }
            else new Dlg(this).setTitle("Session storage")
                    .setMessage(Bake.describe(this, store)).setPositiveButton("OK", null).show();
        }).show();
    }


    private static final String[] LIMIT_MODES = {"Pop-up only", "Page text only", "Pop-up + page text"};

    /** Settings > Limit time detection: what is read, and how often. */
    private void showLimitSettings() {
        final String[] items = {
                "Read the limit time from:\n" + LIMIT_MODES[store.limitMode],
                "Page text scan every: " + (store.limitScanSec == 0 ? "never" : store.limitScanSec + " seconds")
                        + (store.limitMode == 0 ? "\n(not used while \"Pop-up only\")" : ""),
                "Pop-up phrases (which pop-ups count): " + limitRuleCount(),
                "Check the open page now (test)",
                "Reset these settings to factory"
        };
        new Dlg(this).screen("limitset", this::showLimitSettings).setTitle("Limit time detection").setItems(items, (d, w) -> {
            if (w == 0) {
                final String[] ml = {
                        "Pop-up only: the moment the \"You hit your 5-hour message limit ... resets at 7:20 PM\" window opens. Nothing else on the page is read.",
                        "Page text only: scan the whole page text every X seconds (the old way, slower).",
                        "Both"};
                new Dlg(this).setTitle("Read the limit time from")
                        .setSingleChoiceItems(ml, store.limitMode, (d2, k) -> {
                            store.limitMode = k; store.save(); d2.dismiss(); showLimitSettings();
                        }).setNegativeButton("Cancel", (d2, k) -> showLimitSettings()).show();
            } else if (w == 1) askText("Scan the page text every how many seconds? (0 = never, max 3600)", String.valueOf(store.limitScanSec), s -> {
                try {
                    store.limitScanSec = Math.max(0, Math.min(3600, Integer.parseInt(s.trim())));
                    store.save();
                } catch (Exception e) { Toast.makeText(this, "Type a number of seconds.", Toast.LENGTH_SHORT).show(); }
                showLimitSettings();
            });
            else if (w == 2) showLimitPhrases();
            else if (w == 3) { d.dismiss(); scanLimit(true); }
            else {
                store.limitMode = 0; store.limitScanSec = 15; store.limitRules = Store.DEF_LIMIT_RULES; store.save();
                showLimitSettings();
            }
        }).setNegativeButton("Close", null).show();
    }

    // ---------- page menu > Scan the pop-up on screen ----------

    // Finds the pop-up that is open now (the biggest visible dialog / overlay) and returns its text lines as a JSON list.
    private static final String POP_JS = "(function(){try{"
            + "var DLG='[role=dialog],[role=alertdialog],[aria-modal=true],[data-radix-popper-content-wrapper],[class*=modal],[class*=Modal]';"
            + "function vis(e){var r=e.getBoundingClientRect();return r.width>40&&r.height>20}"
            + "function tx(e){return (e.innerText||'').trim()}"
            + "var el=null,best=0;[].slice.call(document.querySelectorAll(DLG)).forEach(function(e){try{if(!vis(e))return;var n=tx(e).length;if(n>5&&n<6000&&n>best){best=n;el=e}}catch(x){}});"
            + "if(!el){var all=[].slice.call(document.body.querySelectorAll('*'),0,4000);for(var i=all.length-1;i>=0;i--){var e=all[i];try{"
            + "if(getComputedStyle(e).position==='fixed'&&vis(e)&&tx(e).length>10){var r=e.getBoundingClientRect();"
            + "if(r.width>innerWidth*0.5&&r.height>innerHeight*0.2){el=e;break}}}catch(x){}}}"
            + "if(!el)return JSON.stringify([]);"
            + "return JSON.stringify(tx(el).split('\\n').map(function(l){return l.trim()}).filter(function(l){return l.length>0&&l.length<=300}).slice(0,40))"
            + "}catch(e){return JSON.stringify([])}})()";

    private static String nz(String s) {
        return s.toLowerCase(Locale.ROOT).replace('\u2018', '\'').replace('\u2019', '\'').replaceAll("\\s+", " ").trim();
    }

    private static Pattern phrasePat(String p) {
        String n = nz(p == null ? "" : p);
        if (n.isEmpty()) return null;
        String[] parts = n.split("\\*", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) { if (i > 0) sb.append(".*?"); sb.append(Pattern.quote(parts[i])); }
        return Pattern.compile(sb.toString());
    }

    /** Would the current Pop-up phrases accept this pop-up text? (same rule as the page: one HAS, every ALSO, no WITHOUT) */
    private boolean limitFits(String text) {
        String t = nz(text);
        org.json.JSONArray r = limitRules();
        boolean any = false, anyHit = false;
        for (int i = 0; i < r.length(); i++) {
            org.json.JSONObject x = r.optJSONObject(i);
            if (x == null) continue;
            Pattern pt = phrasePat(x.optString("t", ""));
            if (pt == null) continue;
            boolean hit = pt.matcher(t).find();
            int k = x.optInt("k", 0);
            if (k == 0) { any = true; if (hit) anyHit = true; }
            else if (k == 1 && !hit) return false;
            else if (k == 2 && hit) return false;
        }
        return any && anyHit;
    }

    /** A line as a phrase that keeps working next time: clock times and "in 2 hours" become a star. */
    private static String phraseOf(String line) {
        String p = line.trim().replaceAll("(?i)\\d{1,2}(:\\d{2})?\\s*(am|pm)", "*")
                .replaceAll("\\b\\d{1,2}:\\d{2}\\b", "*")
                .replaceAll("(?i)\\bin\\s+\\d+\\s*(hours?|hrs?|h|minutes?|mins?|m)\\b(\\s+(and\\s+)?\\d+\\s*(minutes?|mins?|m)\\b)?", "in *")
                .replaceAll("\\*(\\s*\\*)+", "*").replaceAll("\\s+", " ");
        return p.trim();
    }

    /**
     * Page menu > "Read the limit time on screen now": one tap, no sub-menu, no waiting for the observer or the timed scan.
     * Does by hand what both automatic readers do: (1) the pop-up open on screen, judged by your Pop-up phrases (same rule as the
     * instant observer), then (2) the page text (same filter as the timed page scan). Works whatever "Read the limit time from" says.
     */
    private void readLimitNow() {
        final Store.Tab t = cur;
        if (web == null || t == null) return;
        web.evaluateJavascript(POP_JS, v -> {
            if (cur != t) return;
            final ArrayList<String> lines = new ArrayList<>();
            try {
                Object o = new org.json.JSONTokener(v == null ? "\"[]\"" : v).nextValue();
                org.json.JSONArray a = new org.json.JSONArray(String.valueOf(o));
                for (int i = 0; i < a.length(); i++) lines.add(a.getString(i));
            } catch (Throwable e) { Dbg.d("limit now: pop-up read failed: " + e); }
            StringBuilder all = new StringBuilder();
            long popUntil = 0;
            String popLine = "";
            for (String l : lines) {
                all.append(l).append('\n');
                if (popUntil <= 0 && parseLimit(l) > 0 && l.matches("(?is).*(\\d{1,2}:\\d{2}|\\d\\s*(am|pm)|\\bin\\s+\\d).*")) { popUntil = parseLimit(l); popLine = l; }
            }
            final boolean fits = !lines.isEmpty() && limitFits(all.toString());
            Dbg.d("limit now: pop-up lines=" + lines.size() + ", phrases match=" + fits + ", time=" + (popUntil > 0 ? limitText(popUntil) : "none"));
            if (fits && popUntil > 0) { setLimitNow(t, popUntil, popLine, "the pop-up", false); return; }
            final long popTime = popUntil;
            final String pageJs = "(function(){try{var t=(document.body&&document.body.innerText)||'';t=t.slice(-5000);"
                    + "var o=[];t.split('\\n').forEach(function(l){l=l.trim();if(l.length>3&&l.length<170&&/limit|out of|usage/i.test(l)&&/reset|until|try again|again at|available/i.test(l))o.push(l);});"
                    + "return o.slice(-4).join(' | ');}catch(e){return '';}})()";
            web.evaluateJavascript(pageJs, pv -> {
                if (cur != t) return;
                String s = "";
                try {
                    Object o = new org.json.JSONTokener(pv == null ? "\"\"" : pv).nextValue();
                    s = o == null || o == org.json.JSONObject.NULL ? "" : String.valueOf(o);
                } catch (Throwable e) { Dbg.d("limit now: page text read failed: " + e); }
                long pageUntil = parseLimit(s);
                if (pageUntil > 0) { setLimitNow(t, pageUntil, s, "the page text", true); return; }
                if (popTime > 0)
                    Toast.makeText(this, "A pop-up with the time " + limitText(popTime) + " is open, but its words are not in Pop-up phrases yet. Use \"Scan the pop-up on screen\" once to add them.", Toast.LENGTH_LONG).show();
                else
                    Toast.makeText(this, "No limit time on the screen right now.", Toast.LENGTH_LONG).show();
            });
        });
    }

    /** Sets the limit time of the session from a manual read (+ its automation if that option is ON) and tells what happened. */
    private void setLimitNow(final Store.Tab t, final long until, final String src, final String from, boolean guardOldBanner) {
        if (guardOldBanner && sameClockAsLastLimit(t, until)) {
            // The page text shows the same clock time as the limit that ended before. It can be an old message in the chat, but it can also
            // be a real new limit (limits that come back at the same time every day). You tapped "Read the limit time", so YOU decide.
            // Before, this just said "only an old limit message" and refused, and no automation was made.
            Dbg.d("limit read now on " + t.name + ": " + limitText(until) + " equals the last limit's clock time, asking");
            final String shown = src.length() > 160 ? src.substring(0, 160) + "..." : src;
            new Dlg(this)
                    .setTitle("Same time as the last limit")
                    .setMessage("The page says:\n\"" + shown + "\"\n\nThat is " + limitText(until) + ", exactly a day after the limit that ended "
                            + usedText(t.lastLimit) + ". It may be an old message in the chat.\n\nAre you limited right now?")
                    .setNegativeButton("No, ignore it", null)
                    .setPositiveButton("Yes, I am limited", (d, w) -> applyLimitNow(t, until, src, from))
                    .show();
            return;
        }
        applyLimitNow(t, until, src, from);
    }

    /** Marks the session as limited until "until" and, if its limit automation option is ON, makes the automation for that minute. */
    private void applyLimitNow(Store.Tab t, long until, String src, String from) {
        boolean same = Math.abs(until - t.limitUntil) <= 90000;
        t.limitUntil = until;
        t.winStart = 0;   // a limit ends the 5-hour window; the next message that gets through starts a new one
        store.save();
        refreshList();
        Dbg.d("limit read now on " + t.name + " from " + from + ": until " + limitText(until) + " | " + src);
        boolean auto = Auto.limitAuto(this, t.id);
        autoOnLimit(t, (cur == t && web != null) ? web.getUrl() : t.url, true);
        Toast.makeText(this, (same ? "Limit time already set: " : "Limit time set: ") + limitText(until) + " (from " + from + ")"
                + (auto ? "\nAutomation set for that time."
                        : "\nNo automation: \"Automation when the limit is set\" is OFF for this session (hold the session to switch it ON)."),
                Toast.LENGTH_LONG).show();
    }

    private void scanPopupNow() {
        if (web == null) return;
        web.evaluateJavascript(POP_JS, v -> {
            final ArrayList<String> lines = new ArrayList<>();
            try {
                Object o = new org.json.JSONTokener(v == null ? "\"[]\"" : v).nextValue();
                org.json.JSONArray a = new org.json.JSONArray(String.valueOf(o));
                for (int i = 0; i < a.length(); i++) lines.add(a.getString(i));
            } catch (Throwable e) { Dbg.d("pop-up scan failed: " + e); }
            if (lines.isEmpty()) {
                new Dlg(this).setTitle("No pop-up found").setMessage("Nothing like a pop-up is open on this page. Open the pop-up first, then scan again.")
                        .setPositiveButton("OK", null).show();
                return;
            }
            StringBuilder all = new StringBuilder();
            long until = 0;
            for (String l : lines) { all.append(l).append('\n'); if (until <= 0 && parseLimit(l) > 0 && l.matches("(?is).*(\\d{1,2}:\\d{2}|\\d\\s*(am|pm)|\\bin\\s+\\d).*")) until = parseLimit(l); }
            final boolean known = limitFits(all.toString());
            Dbg.d("pop-up scanned: " + lines.size() + " lines, detected now=" + known + ", time=" + (until > 0 ? limitText(until) : "none"));
            final ArrayList<String> cand = new ArrayList<>();
            final ArrayList<Boolean> on = new ArrayList<>();
            for (int i = 0; i < lines.size() && cand.size() < 20; i++) {
                String ph = phraseOf(lines.get(i));
                if (ph.length() < 4 || ph.length() > 160 || cand.contains(ph)) continue;
                boolean timeLine = !ph.equals(lines.get(i).trim()) && ph.contains("*");
                cand.add(ph);
                on.add(i == 0 || timeLine);   // the heading and the line with the time
            }
            String[] labels = cand.toArray(new String[0]);
            final boolean[] chk = new boolean[labels.length];
            for (int i = 0; i < chk.length; i++) chk[i] = on.get(i);
            new Dlg(this).setTitle((known ? "\u2705 Already detected" : "\u26A0 Not detected yet") + (until > 0 ? "  \u2022  time " + limitText(until) : "  \u2022  no time found"))
                    .setMultiChoiceItems(labels, chk, (d, k, c) -> chk[k] = c)
                    .setPositiveButton("Add checked to Pop-up phrases", (d, k) -> {
                        org.json.JSONArray r = limitRules();
                        ArrayList<String> have = new ArrayList<>();
                        for (int i = 0; i < r.length(); i++) if (r.optJSONObject(i) != null) have.add(nz(r.optJSONObject(i).optString("t", "")));
                        int added = 0;
                        for (int i = 0; i < chk.length; i++) {
                            if (!chk[i] || have.contains(nz(cand.get(i)))) continue;
                            try { r.put(new org.json.JSONObject().put("k", 0).put("t", cand.get(i))); added++; } catch (Throwable ignored) { }
                        }
                        store.limitRules = r.toString();
                        store.save();
                        Toast.makeText(this, added == 0 ? "Nothing new to add." : "Added " + added + " phrase(s).", Toast.LENGTH_SHORT).show();
                        showLimitPhrases();   // the merged list
                    }).setNegativeButton("Cancel", null).show();
        });
    }

    private org.json.JSONArray limitRules() {
        try { return new org.json.JSONArray(store.limitRules); } catch (Throwable e) { return new org.json.JSONArray(); }
    }

    private String limitRuleCount() {
        org.json.JSONArray r = limitRules();
        int a = 0, b = 0, c = 0;
        for (int i = 0; i < r.length(); i++) { int k = r.optJSONObject(i) == null ? 0 : r.optJSONObject(i).optInt("k", 0); if (k == 1) b++; else if (k == 2) c++; else a++; }
        return a + " has" + (b > 0 ? ", " + b + " also" : "") + (c > 0 ? ", " + c + " without" : "");
    }

    /** Pop-up phrases: plain words, add / change / remove. */
    private void showLimitPhrases() {
        final org.json.JSONArray r = limitRules();
        final ArrayList<String> items = new ArrayList<>();
        final ArrayList<Integer> idx = new ArrayList<>();
        items.add("How this works (tap to read)");
        idx.add(-1);
        for (int i = 0; i < r.length(); i++) {
            org.json.JSONObject x = r.optJSONObject(i);
            if (x == null) continue;
            int k = x.optInt("k", 0);
            items.add((k == 1 ? "ALSO has:   " : k == 2 ? "WITHOUT:   " : "HAS:   ") + x.optString("t", ""));
            idx.add(i);
        }
        items.add("+ Add:  the pop-up HAS this text");
        idx.add(-2);
        items.add("+ Add:  the pop-up must ALSO have this text");
        idx.add(-3);
        items.add("+ Add:  the pop-up must be WITHOUT this text");
        idx.add(-4);
        items.add("Back to the factory phrases");
        idx.add(-5);
        new Dlg(this).screen("limitphr", this::showLimitPhrases).setTitle("Pop-up phrases").setItems(items.toArray(new String[0]), (d, w) -> {
            final int i = idx.get(w);
            if (i == -1) new Dlg(this).setTitle("How this works").setMessage(
                    "A pop-up counts as a limit pop-up when:\n\n"
                  + "\u2022 it has at least ONE of the \"HAS\" phrases,\n"
                  + "\u2022 AND it has every \"ALSO has\" phrase,\n"
                  + "\u2022 AND it has none of the \"WITHOUT\" phrases.\n\n"
                  + "Type a phrase exactly as the pop-up shows it, a whole sentence or just a few words. Capital letters and extra spaces do not matter.\n\n"
                  + "A star * stands for anything. Example: You hit your * limit  matches \"You hit your 5-hour message limit\".\n\n"
                  + "Then the time is taken from the line that has the time (resets at 7:20 PM, return at 5:40 PM, in 2 hours...).\n\n"
                  + "To use only one pop-up, keep only its phrases.")
                    .setPositiveButton("OK", (d2, k) -> showLimitPhrases()).show();
            else if (i == -5) { store.limitRules = Store.DEF_LIMIT_RULES; store.save(); showLimitPhrases(); }
            else if (i <= -2) {
                final int kind = i == -2 ? 0 : i == -3 ? 1 : 2;
                askText(kind == 0 ? "The pop-up HAS this text (one is enough)" : kind == 1 ? "The pop-up must ALSO have this text" : "The pop-up must be WITHOUT this text", "", s -> {
                    if (!s.isEmpty()) {
                        try { r.put(new org.json.JSONObject().put("k", kind).put("t", s)); store.limitRules = r.toString(); store.save(); } catch (Throwable ignored) { }
                    }
                    showLimitPhrases();
                });
            } else new Dlg(this).setTitle(r.optJSONObject(i).optString("t", "")).setItems(new String[]{"Change the text", "Remove"}, (d2, k) -> {
                if (k == 0) askText("Change the text", r.optJSONObject(i).optString("t", ""), s -> {
                    try { if (!s.isEmpty()) { r.getJSONObject(i).put("t", s); store.limitRules = r.toString(); store.save(); } } catch (Throwable ignored) { }
                    showLimitPhrases();
                });
                else {
                    org.json.JSONArray n = new org.json.JSONArray();
                    for (int j = 0; j < r.length(); j++) if (j != i) n.put(r.optJSONObject(j));
                    store.limitRules = n.toString(); store.save();
                    showLimitPhrases();
                }
            }).setNegativeButton("Cancel", (d2, k) -> showLimitPhrases()).show();
        }).setNegativeButton("Back", (d, k) -> showLimitSettings()).show();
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
    /** How many hidden pages stay alive: Settings > "Pages kept alive in the background" (default 4). Pinned pages are never dropped. */
    private int maxHidden() { return Math.max(1, Math.min(12, store.keepAlive)); }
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
        localSync();
    }

    private void dropHidden(String id) {
        Hid h = hidden.remove(id);
        if (h != null) {
            try { h.web.destroy(); } catch (Throwable ignored) { }
            if (h.popup != null) { try { h.popup.destroy(); } catch (Throwable ignored) { } }
        }
        localSync();
    }

    private void dropHiddenView(WebView v) {
        for (java.util.Iterator<Hid> it = hidden.values().iterator(); it.hasNext(); ) {
            Hid h = it.next();
            if (h.web == v) { it.remove(); try { v.destroy(); } catch (Throwable ignored) { } }
        }
        localSync();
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
        final int runnable = flowsToRunAll().size();
        it.add("\u25B6  Run ALL automations now (" + runnable + ")\nOne after another, right now, no questions asked");
        act.add(this::runAllFlows);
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
        it.add("Run together: automations within " + Auto.batchMin(this) + " min of each other share ONE unlock and ONE clean-up");
        act.add(() -> askText("Minutes (0-10). Automations due within this time run as one group: the phone is unlocked once, "
                + "Wi-Fi / VPN / lock are undone only after the last one. 0 = same minute only.", String.valueOf(Auto.batchMin(this)), v -> {
            try { Auto.setBatchMin(this, Integer.parseInt(v.trim())); } catch (Exception e) { Toast.makeText(this, "A number from 0 to 10.", Toast.LENGTH_LONG).show(); }
            showFlows();
        }));
        it.add("Shizuku: " + (Sh.granted() ? "ready" : Sh.running() ? "running, tap to allow AB" : "not running"));
        act.add(() -> {
            if (Sh.granted()) Toast.makeText(this, "Shizuku is ready.", Toast.LENGTH_SHORT).show();
            else if (Sh.running()) Sh.request(100);
            else Toast.makeText(this, "Start Shizuku first (Wireless debugging).", Toast.LENGTH_LONG).show();
        });
        new Dlg(this).screen("flows", this::showFlows).setTitle("Automations")
                .setItems(it.toArray(new String[0]), (d, w) -> act.get(w).run())
                .setNegativeButton("Close", null).show();
    }

    /** Automations that send at least one message (one without a send block has nothing to run). OFF ones are included on purpose:
     *  a one-time automation switches itself OFF when it fires, also when the send failed (VPN down, verification page, ...). */
    private ArrayList<Flows.Flow> flowsToRunAll() {
        ArrayList<Flows.Flow> l = new ArrayList<>();
        for (Flows.Flow f : Flows.all) {
            for (Flows.Step s : f.steps) if (s.type.equals("send")) { l.add(f); break; }
        }
        return l;
    }

    /** Automations > "Run ALL": one confirmation, then every automation runs after the other with no "Sending to..." question. */
    private void runAllFlows() {
        Flows.load(this);
        Flows.refreshNames(this);
        final ArrayList<Flows.Flow> todo = flowsToRunAll();
        if (todo.isEmpty()) { Toast.makeText(this, "No automation has a send block.", Toast.LENGTH_LONG).show(); return; }
        final long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        for (Flows.Flow f : todo) {
            Store.Tab t = store.byId(f.sid);
            sb.append("\u2022 ").append(f.name).append(f.on ? "" : "  (OFF)");
            if (t != null && t.limitUntil > now) sb.append("  (limited until ").append(limitText(t.limitUntil)).append(")");
            sb.append('\n');
        }
        new Dlg(this).setTitle("Run ALL " + todo.size() + " automations now?")
                .setMessage("They run one after another, right now, without the \"Sending to ...\" question. "
                        + "OFF ones are included (an automation that already fired switches itself OFF, also when it failed).\n\n" + sb)
                .setPositiveButton("Run all " + todo.size(), (d, w) -> {
                    ArrayList<String> ids = new ArrayList<>();
                    for (Flows.Flow f : todo) ids.add(f.id);
                    Flows.save(this);
                    Toast.makeText(this, "Running " + ids.size() + " automations one after another.", Toast.LENGTH_LONG).show();
                    Engine.startAll(this, ids);
                })
                .setNegativeButton("Cancel", null).show();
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
        new Dlg(this).setTitle("Chat to continue")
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
        new Dlg(this).setTitle(title).setView(Ui.scroll(this, Ui.frame(this, e)))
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
        l.add("After sending in a NEW chat: delete that chat: " + (Auto.delNew(this) ? "ON" : "OFF")
                + "\n(only chats the automation just created; a chat you continue is never deleted)");
        a.add(() -> {
            Auto.setDelNew(this, !Auto.delNew(this));
            Toast.makeText(this, Auto.delNew(this)
                    ? "ON: a NEW chat made by an automation is deleted after its message was sent."
                    : "OFF: the chats stay.", Toast.LENGTH_LONG).show();
            bulkFlows();
        });
        l.add("Only the messages (each automation keeps its own chat)");
        a.add(() -> confirmBulk(3));
        l.add("BLOCKS in ALL automations: add / change / remove (VPN, alarm, wait, ...)");
        a.add(() -> { bbStep = null; bulkBlock(); });
        l.add("Turn ALL automations ON");
        a.add(() -> { int n = Flows.setAllOn(this, true); Toast.makeText(this, n + " switched ON", Toast.LENGTH_SHORT).show(); bulkFlows(); });
        l.add("Turn ALL automations OFF");
        a.add(() -> { int n = Flows.setAllOn(this, false); Toast.makeText(this, n + " switched OFF", Toast.LENGTH_SHORT).show(); bulkFlows(); });
        l.add("Edit the LAST chat message:\n" + oneLine(Auto.msgLast(this)));
        a.add(() -> askMessage("Message for the LAST chat (empty = \"" + Auto.LAST_MSG + "\")", Auto.msgLast(this), v -> { Auto.setMsgLast(this, v); bulkFlows(); }));
        l.add("Edit the NEW chat message:\n" + oneLine(Auto.msgNew(this)));
        a.add(() -> askMessage("Message for a NEW chat (empty = the original one)", Auto.msgNew(this), v -> { Auto.setMsgNew(this, v); bulkFlows(); }));
        new Dlg(this).screen("bulk", this::bulkFlows).setTitle("Change ALL automations")
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Back", (d, w) -> showFlows()).show();
    }

    // ---- blocks for ALL automations ----
    private Flows.Step bbStep;
    private int bbPos = 1, bbPosNum = 1;
    private boolean bbDefault = true;

    private static String numTitle(String type) {
        return type.equals("vpn_on") ? "Seconds to wait for the VPN" : type.equals("alarm") ? "Seconds the alarm rings at most" : "Seconds";
    }

    private void bulkBlockPickType() {
        String[] l = new String[Flows.TYPES.length];
        for (int i = 0; i < l.length; i++) l[i] = Flows.TYPES[i][1];
        new Dlg(this).setTitle("Which block?").setItems(l, (d, k) -> {
            bbStep = Flows.newStep(Flows.TYPES[k][0]);
            bbPos = Flows.defPos(bbStep.type);
            bulkBlock();
        }).setNegativeButton("Back", (d, k) -> { bbStep = null; bulkFlows(); }).show();
    }

    /** One screen to add / change / remove a kind of block in EVERY automation (and in the default for new ones). */
    private void bulkBlock() {
        if (bbStep == null) { bulkBlockPickType(); return; }
        final Flows.Step s = bbStep;
        final Runnable again = this::bulkBlock;
        final ArrayList<String> l = new ArrayList<>();
        final ArrayList<Runnable> a = new ArrayList<>();
        l.add("Block: " + Flows.label(s));
        a.add(this::bulkBlockPickType);
        if (Flows.hasNum(s.type)) {
            l.add(numTitle(s.type) + ": " + s.num);
            a.add(() -> askText(numTitle(s.type), String.valueOf(s.num), v -> {
                try { s.num = Math.max(1, Math.min(600, Integer.parseInt(v.trim()))); } catch (Exception ignored) { }
                again.run();
            }));
        }
        if (s.type.equals("send")) {
            l.add("Extra tries if a send fails: " + s.num);
            a.add(() -> askText("Extra tries (0-5)", String.valueOf(s.num), v -> {
                try { s.num = Math.max(0, Math.min(5, Integer.parseInt(v.trim()))); } catch (Exception ignored) { }
                again.run();
            }));
        }
        if (s.type.equals("vpn_on") || s.type.equals("vpn_off") || s.type.equals("shortcut")) {
            l.add((s.type.equals("shortcut") ? "App / shortcut: " : "VPN app / shortcut: ") + (s.label.isEmpty() ? "(none)" : s.label));
            a.add(() -> pickShortcut(s, again));
        }
        if (s.type.equals("vpn_on")) {
            l.add("If the VPN does not connect: " + (s.opt == 1 ? "STOP (clean-up + alarm still run)" : "keep going and try to send anyway"));
            a.add(() -> { s.opt = s.opt == 1 ? 0 : 1; again.run(); });
        }
        l.add("Only if: " + Flows.condText(s));
        a.add(() -> pickCond(s, again));
        if (!Flows.isEnd(s.type)) {
            l.add("Where: " + Flows.POS[bbPos] + (bbPos == 4 ? " " + bbPosNum : ""));
            a.add(() -> new Dlg(this).setTitle("Where in each automation?").setItems(Flows.POS, (d, k) -> {
                bbPos = k;
                if (k == 4) askText("Step number", String.valueOf(bbPosNum), v -> {
                    try { bbPosNum = Math.max(1, Integer.parseInt(v.trim())); } catch (Exception ignored) { }
                    again.run();
                });
                else again.run();
            }).setNegativeButton("Cancel", (d, k) -> again.run()).show());
        } else {
            l.add("Where: clean-up block - runs once after the LAST automation of a group");
            a.add(() -> { Toast.makeText(this, "Clean-up blocks wait for the end of the group, so the phone is not locked between two automations.", Toast.LENGTH_LONG).show(); again.run(); });
        }
        l.add("Also for NEW automations (the default): " + (bbDefault ? "YES" : "NO"));
        a.add(() -> { bbDefault = !bbDefault; again.run(); });
        final int n = Flows.all.size();
        final String nm = Flows.typeLabel(s.type);
        l.add("ADD it to ALL " + n + " automations");
        a.add(() -> new Dlg(this).setTitle("Add to " + n + (n == 1 ? " automation?" : " automations?"))
                .setMessage(Flows.label(s) + "\n\n" + (Flows.isEnd(s.type) ? "It is a clean-up block (runs at the end)." : Flows.POS[bbPos] + (bbPos == 4 ? " " + bbPosNum : "") + ".")
                        + "\nAutomations that already have this kind of block are skipped.")
                .setPositiveButton("Add", (d, w) -> {
                    Toast.makeText(this, Flows.addBlockAll(this, s, bbPos, bbPosNum, bbDefault), Toast.LENGTH_LONG).show();
                    again.run();
                }).setNegativeButton("Cancel", (d, w) -> again.run()).show());
        l.add("CHANGE every block of this kind in ALL automations to these settings");
        a.add(() -> new Dlg(this).setTitle("Change all \"" + nm + "\" blocks?")
                .setMessage("Seconds / tries, app, \"only if\" and the VPN option of every block of this kind become:\n\n" + Flows.label(s))
                .setPositiveButton("Change", (d, w) -> {
                    Toast.makeText(this, Flows.updateBlockAll(this, s, bbDefault), Toast.LENGTH_LONG).show();
                    again.run();
                }).setNegativeButton("Cancel", (d, w) -> again.run()).show());
        l.add("REMOVE this kind of block from ALL automations");
        a.add(() -> {
            if (s.type.equals("send")) { Toast.makeText(this, "The send block cannot be removed from all automations at once.", Toast.LENGTH_LONG).show(); again.run(); return; }
            new Dlg(this).setTitle("Remove all \"" + nm + "\" blocks?")
                    .setMessage("Every block of this kind is deleted from every automation" + (bbDefault ? " and from the default for new ones." : "."))
                    .setPositiveButton("Remove", (d, w) -> {
                        Toast.makeText(this, Flows.removeBlockAll(this, s.type, bbDefault), Toast.LENGTH_LONG).show();
                        again.run();
                    }).setNegativeButton("Cancel", (d, w) -> again.run()).show();
        });
        new Dlg(this).screen("bulkblock", this::bulkBlock).setTitle("Blocks in ALL automations")
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Back", (d, w) -> { bbStep = null; bulkFlows(); }).show();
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
        new Dlg(this).setTitle("Change " + n + (n == 1 ? " automation?" : " automations?"))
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
        new Dlg(this).setTitle("Session").setItems(names, (d, k) -> {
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
        new Dlg(this).screen("automate", () -> automateFor(t, u)).setTitle("Automate this chat")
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
        act.add(() -> Dlg.timePicker(this, () -> editFlow(f), (v, h, m) -> { f.h = h; f.m = m; again.run(); }, f.h, f.m));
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
            new Dlg(this).setTitle("Add block").setItems(l, (d, k) -> {
                f.steps.add(Flows.newStep(Flows.TYPES[k][0]));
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
        it.add("Duplicate this automation (the copy is OFF)");
        act.add(() -> { Flows.Flow cp = Flows.duplicate(this, f); Toast.makeText(this, "Copied. Edit the copy, then switch it ON.", Toast.LENGTH_LONG).show(); editFlow(cp); });
        it.add("Delete this automation");
        act.add(() -> new Dlg(this).setTitle("Delete \"" + f.name + "\"?")
                .setPositiveButton("Delete", (d, w) -> { Flows.remove(this, f); showFlows(); })
                .setNegativeButton("Cancel", (d, w) -> editFlow(f)).show());
        new Dlg(this).screen("flow", () -> editFlow(f)).setTitle(f.name)
                .setItems(it.toArray(new String[0]), (d, w) -> act.get(w).run())
                .setPositiveButton("Done", (d, w) -> { Flows.save(this); Auto.scheduleOne(this, f); })
                .show();
    }

    private void editStep(final Flows.Flow f, final int idx, final Runnable again) {
        final Flows.Step s = f.steps.get(idx);
        final ArrayList<String> l = new ArrayList<>();
        final ArrayList<Runnable> a = new ArrayList<>();
        if (Flows.hasNum(s.type)) {
            l.add(numTitle(s.type) + ": " + s.num);
            a.add(() -> askText(numTitle(s.type), String.valueOf(s.num), v -> {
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
            l.add("Extra tries if it fails: " + s.num + (s.num > 0 ? "  (8 s between tries)" : ""));
            a.add(() -> askText("Extra tries if the send fails (0-5)", String.valueOf(s.num), v -> {
                try { s.num = Math.max(0, Math.min(5, Integer.parseInt(v.trim()))); } catch (Exception ignored) { }
                again.run();
            }));
        }
        if (s.type.equals("shortcut") || s.type.equals("vpn_on") || s.type.equals("vpn_off")) {
            l.add((s.type.equals("shortcut") ? "Choose shortcut / app: " : "Choose the VPN app / shortcut: ")
                    + (s.label.isEmpty() ? (s.type.equals("vpn_off") ? "(the app of the VPN start block)" : "(none)") : s.label));
            a.add(() -> pickShortcut(s, again));
        }
        if (s.type.equals("vpn_off") && !s.label.isEmpty()) {
            l.add("Use the app of the VPN start block instead");
            a.add(() -> { s.data = ""; s.label = ""; again.run(); });
        }
        if (s.type.equals("vpn_on")) {
            l.add("If the VPN does not connect: " + (s.opt == 1 ? "STOP (clean-up + alarm blocks still run)" : "keep going and try to send anyway"));
            a.add(() -> { s.opt = s.opt == 1 ? 0 : 1; again.run(); });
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
                new Dlg(this).setTitle("Move to which step number?").setItems(pos, (d, k) -> {
                    if (k != idx) { Flows.Step mv = f.steps.remove(idx); f.steps.add(k, mv); }
                    again.run();
                }).setNegativeButton("Cancel", (d, k) -> again.run()).show();
            });
        }
        l.add("Delete block");
        a.add(() -> { f.steps.remove(idx); again.run(); });
        new Dlg(this).screen("step", () -> editStep(f, idx, again)).setTitle((idx + 1) + ". " + Flows.typeLabel(s.type))
                .setItems(l.toArray(new String[0]), (d, w) -> a.get(w).run())
                .setNegativeButton("Back", (d, w) -> editFlow(f)).show();
    }

    private void pickStepSession(final Flows.Step st, final Runnable again) {
        final int n = store.tabs.size();
        String[] names = new String[n + 1];
        names[0] = "(same as the automation)";
        for (int i = 0; i < n; i++) names[i + 1] = store.tabs.get(i).name;
        new Dlg(this).setTitle("Session for this block").setItems(names, (d, k) -> {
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
        new Dlg(this).setTitle("Shortcut or app")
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
        new Dlg(this).setTitle("Run this block")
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
    private java.util.function.Consumer<Integer> askCb;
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

    /**
     * "Sending to: name" with a countdown. OK or timeout = go on, Cancel = stop everything,
     * "Try again in..." = a second box asks how many minutes, then the automation runs again after that time.
     * The callback gets 0 (go on), -1 (cancel) or N > 0 (try again in N minutes).
     */
    void engAsk(final String name, final int secs, java.util.function.Consumer<Integer> cb) {
        if (askCb != null) { cb.accept(0); return; }
        engWindow(true);
        askCb = cb;
        askShow(name, secs);
    }

    private void askShow(final String name, final int secs) {
        final int[] left = { secs };
        final Dlg b = new Dlg(this);
        b.setTitle("AB automation")
                .setMessage("Sending to: " + name + "\nStarting in " + secs + " s")
                .setCancelable(false)
                .setPositiveButton("OK", (d, w) -> askDone(0));
        if (store.askRetry) b.setNeutralButton("Try again in\u2026", (d, w) -> askMinutes(name, secs));   // Settings: can be switched off
        final AlertDialog dlg = b.setNegativeButton("Cancel", (d, w) -> askDone(-1)).create();
        askDlg = dlg;
        dlg.show();
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (askDlg != dlg) return;   // answered, or the "how many minutes" box took over: this countdown is over
            left[0]--;
            if (left[0] <= 0) { askDone(0); return; }
            dlg.setMessage("Sending to: " + name + "\nStarting in " + left[0] + " s");
            autoH.postDelayed(tick[0], 1000);
        };
        autoH.postDelayed(tick[0], 1000);
    }

    /** Seconds the "how many minutes" box waits before it uses the minutes shown in it. Keep in step with Engine.ASK_MINUTES_WAIT. */
    private static final int ASK_MINUTES_SECS = 60;

    /** The second box: how many minutes until the automation tries again. Back = the first box again. */
    private void askMinutes(final String name, final int secs) {
        final int[] left = { ASK_MINUTES_SECS };
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(Auto.retryMinutes(this)));   // the minutes you used last time (10 the first time)
        e.setSelectAllOnFocus(true);
        final String base = "Minutes from now (1 to 1440). If you do not answer, it uses the minutes shown after ";
        final AlertDialog dlg = new Dlg(this).setTitle("Try again in how many minutes?")
                .setMessage(base + ASK_MINUTES_SECS + " s.")
                .setView(Ui.frame(this, e))
                .setCancelable(false)
                .setPositiveButton("Try again", null)   // set below: a wrong number must not close the box
                .setNegativeButton("Back", (d, w) -> askShow(name, secs)).create();
        askDlg = dlg;   // the first box's countdown stops here
        try { dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE); } catch (Throwable ignored) { }
        dlg.show();
        e.requestFocus();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int m = parseRetryMin(e.getText().toString());
            if (m <= 0) { Toast.makeText(this, "A number of minutes from 1 to 1440.", Toast.LENGTH_LONG).show(); return; }
            askDone(m);
        });
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (askDlg != dlg) return;
            left[0]--;
            if (left[0] <= 0) {
                int m = parseRetryMin(e.getText().toString());
                askDone(m > 0 ? m : Auto.retryMinutes(this));
                return;
            }
            dlg.setMessage(base + left[0] + " s.");
            autoH.postDelayed(tick[0], 1000);
        };
        autoH.postDelayed(tick[0], 1000);
    }

    /** Minutes from the box: 1 to 1440, or 0 if it is not a usable number. */
    private static int parseRetryMin(String t) {
        try {
            int m = Integer.parseInt(t.trim());
            return m >= 1 && m <= 1440 ? m : 0;
        } catch (Exception ex) { return 0; }
    }

    private void askDone(int answer) {
        java.util.function.Consumer<Integer> cb = askCb;
        AlertDialog d = askDlg;
        askCb = null;
        askDlg = null;
        if (d != null) { try { d.dismiss(); } catch (Throwable ignored) { } }
        if (answer > 0) Auto.setRetryMinutes(this, answer);   // offered again next time
        if (cb != null) cb.accept(answer);
    }

    /** The automation was put off ("try again"): give the screen back the way it was (the app goes behind what you were doing). */
    void engPostponed(boolean wasFg) {
        engWindow(false);
        if (!wasFg) moveTaskToBack(true);
    }

    /** Open the session on the chat link (or a new chat), type the message, press send, close the page. */
    void engSend(final Flows.Flow f, final boolean wasFg, final boolean manual, java.util.function.Consumer<String> cb) {
        // S10 begin
        if (Flows.isLast(f.url) && lastChatStart(f, wasFg, manual, cb)) return;
        // S10 end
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
        final boolean del = !chat && Auto.delNew(this);   // a NEW chat of this automation: delete it after sending (Automations > Change ALL)
        Dbg.d("flow: send " + f.name + " session=" + t.id + (chat ? " continue " + Dbg.url(f.url) : " new chat"));
        // S10 begin
        if (!lastChatThere(t, chat ? f.url : null))
        // S10 end
        openTab(t, chat ? f.url : "https://claude.ai/new");
        final String script = SEND_JS.replace("MSG", org.json.JSONObject.quote(f.msg))
                .replace("CHATMODE", chat ? "true" : "false");
        final Runnable[] poll = new Runnable[1];
        final String[] last = { "" };
        final long[] humanSince = { 0 };          // when the page first looked like "Verify you are human" (0 = it does not now)
        final boolean[] humanTold = { false };
        poll[0] = () -> {
            if (sendCb == null) return;
            if (web == null || cur != t) { sendDone("FAILED: page gone"); return; }
            sendTries++;
            web.evaluateJavascript(script, r -> {
                if (sendCb == null) return;
                String res = r == null ? "" : r.replace("\"", "");
                if (!res.equals(last[0])) { last[0] = res; Dbg.d("flow: try " + sendTries + " -> " + res); }
                if (res.equals("sent")) {
                    noteSent(t, "automation");
                    if (del) { delId = ""; delTab = null; autoH.postDelayed(() -> engDelete(t, 0), 5000); }
                    else autoH.postDelayed(() -> sendDone("sent"), 5000);
                } else if (res.equals("login")) {
                    sendDone("FAILED: session is logged out");
                } else if (res.equals("empty")) {
                    sendDone("FAILED: could not put text in the box (limit reached?)");
                } else if (res.equals("wait")) {
                    // No message box: the page is still loading, OR Claude / Cloudflare is asking "Verify you are human". Only a person can
                    // tick that box (this app never does it). So: look, tell you, and wait for you instead of giving up after 2.5 minutes.
                    web.evaluateJavascript(HUMAN_JS, hv -> {
                        if (sendCb == null) return;
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (hv != null && hv.contains("human")) {
                            if (humanSince[0] == 0) { humanSince[0] = now; Dbg.d("flow: human verification page on " + t.name + ", waiting for you to tick the box"); }
                            long waited = now - humanSince[0];
                            if (!humanTold[0] && waited >= 12000) { humanTold[0] = true; humanAsk(t); }   // a self-solving check ends before that
                            if (waited >= HUMAN_WAIT_MS) {
                                Auto.cancel(MainActivity.this, N_HUMAN);
                                sendDone("FAILED: Claude wants you to verify you are human - open this session, tick the box once, then run it again");
                                return;
                            }
                            sendTries = Math.min(sendTries, 30);   // waiting for you does not use up the normal tries
                            autoH.postDelayed(poll[0], 2000);
                        } else {
                            if (humanSince[0] != 0) {
                                Dbg.d("flow: human verification passed after " + (now - humanSince[0]) / 1000 + " s on " + t.name);
                                humanSince[0] = 0;
                                Auto.cancel(MainActivity.this, N_HUMAN);
                                sendTries = 0;   // a fresh set of tries for the real send
                            }
                            if (sendTries >= 75) sendDone("FAILED: not sent, last=" + res);
                            else autoH.postDelayed(poll[0], 2000);
                        }
                    });
                } else if (sendTries >= 75) {
                    sendDone("FAILED: not sent, last=" + res);
                } else {
                    autoH.postDelayed(poll[0], 2000);
                }
            });
        };
        autoH.postDelayed(poll[0], 6000);
    }

    // Only LOOKS: is this page Claude / Cloudflare asking "Verify you are human"? Used when an automation finds no message box,
    // so it can wait for YOU to tick the box instead of failing after 2.5 minutes. It never clicks anything.
    private static final String HUMAN_JS = "(function(){try{"
            + "var t=document.title||'';"
            + "if(/just a moment|verify you are human|attention required|security check/i.test(t))return 'human';"
            + "if(document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],.cf-turnstile,#challenge-form,#cf-challenge-running,#challenge-running'))return 'human';"
            + "var b=((document.body&&document.body.innerText)||'').slice(0,1500);"
            + "if(/verify(ing)? (that )?you are (a )?human|checking (if|that) the connection|performing security verification|review the security of your connection/i.test(b))return 'human';"
            + "return ''}catch(e){return ''}})()";
    private static final int N_HUMAN = 802;                       // notification id
    private static final long HUMAN_WAIT_MS = 4 * 60 * 1000L;     // how long an automation waits for you to tick the box

    // ---- delete the chat the automation just created (Claude page: waits until the answer is finished, then DELETE through the page's own login) ----
    private static final String DEL_JS = "(function(){try{"
            + "if(window.__arDel)return window.__arDel;"
            + "if(document.querySelector('button[aria-label*=\"stop\" i]'))return 'busy';"
            + "var m=location.pathname.match(/\\/chat\\/([0-9a-f-]{36})/i);if(!m)return 'nochat';var id=m[1];"
            + "window.__arDel='working';"
            + "(async function(){try{var r=await fetch('/api/organizations',{credentials:'include'});"
            + "if(!r.ok){window.__arDel='fail orgs '+r.status;return}"
            + "var os=await r.json(),last='none';"
            + "for(var i=0;i<os.length;i++){var d=await fetch('/api/organizations/'+os[i].uuid+'/chat_conversations/'+id,{method:'DELETE',credentials:'include'});"
            + "if(d.ok){window.__arDel='deleted';return}last=d.status}"
            + "window.__arDel='fail delete '+last}catch(e){window.__arDel='fail '+e}})();"
            + "return 'working';}catch(e){return 'fail '+e}})()";
    private String delId = "";
    private Store.Tab delTab;
    private String delLast = "";

    private void engDelete(final Store.Tab t, final int n) {
        if (sendCb == null) return;
        if (web == null || cur != t) { sendDone("sent (chat NOT deleted: page closed)"); return; }
        if (n == 0) {   // remember which chat this is: it must also leave the session's chat list afterwards
            Matcher m = Pattern.compile("/chat/([0-9a-fA-F-]{36})").matcher(String.valueOf(web.getUrl()));
            if (m.find()) { delId = m.group(1); delTab = t; }
            delLast = "";
        }
        web.evaluateJavascript(DEL_JS, r -> {
            if (sendCb == null) return;
            String res = r == null ? "" : r.replace("\"", "");
            if (!res.equals(delLast)) { delLast = res; Dbg.d("flow: delete chat -> " + res); }
            if (res.equals("deleted")) sendDone("sent (chat deleted)");
            else if (res.startsWith("fail") || res.equals("nochat")) { delTab = null; delId = ""; sendDone("sent (chat NOT deleted: " + res + ")"); }
            else if (n >= 45) { delTab = null; delId = ""; sendDone("sent (chat NOT deleted: no answer, last=" + res + ")"); }
            else autoH.postDelayed(() -> engDelete(t, n + 1), 2000);
        });
    }

    /** The chat is gone from Claude: take it out of the session's recent chats, so a "last chat" automation never opens it. */
    private void forgetChat(Store.Tab t, String id) {
        for (int i = t.chats.size() - 1; i >= 0; i--) if (t.chats.get(i)[0].contains(id)) t.chats.remove(i);
        if (t.url != null && t.url.contains(id)) t.url = store.home;
        store.save();
        Dbg.d("flow: chat " + id + " removed from the list of " + t.name);
    }

    private void sendDone(String why) {
        java.util.function.Consumer<String> cb = sendCb;
        if (cb == null) return;
        sendCb = null;
        autoH.removeCallbacksAndMessages(null);
        Auto.cancel(this, N_HUMAN);
        Dbg.d("flow: send end " + why);
        if (web != null) closePage("flow " + why);
        if (delTab != null && !delId.isEmpty() && why.equals("sent (chat deleted)")) forgetChat(delTab, delId);   // after the page closed (closing saves the page's address)
        delTab = null; delId = "";
        if (!sendWasFg) moveTaskToBack(true);
        engWindow(false);
        cb.accept(why);
    }

    /** The page shows "Verify you are human": tell you (notification, toast, short buzz). You tick the box; the automation goes on by itself. */
    private void humanAsk(Store.Tab t) {
        Dbg.d("flow: asking you to verify you are human on " + t.name);
        Auto.note(this, N_HUMAN, "Verify you are human: " + t.name,
                "Claude is showing its \"Verify you are human\" box. Tick it yourself; the automation goes on by itself right after.", 0);
        Toast.makeText(this, "Claude asks you to verify you are human.\nTick the box (" + t.name + "): the automation goes on by itself.", Toast.LENGTH_LONG).show();
        try {
            android.os.Vibrator vb = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vb != null) vb.vibrate(android.os.VibrationEffect.createOneShot(500, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Throwable ignored) { }
    }

    /** Stop button / timeout: release whatever the engine is waiting for. */
    void engAbort() {
        if (askCb != null) askDone(-1);
        if (sendCb != null) sendDone("STOPPED by you");
    }

    // S10 begin ---------------------------------------------------------------------------------------------------------------
    // "Send to the latest chat" the way Ali does it by hand: open a NEW chat page, press Back once (twice if it stayed on a New
    // chat page). That address is the real last chat of the session. The decisions live in LastChat.java (tested on a PC); this
    // block only holds the WebView and the timer. While it works sendCb is set, so the Stop button, the 6-minute timeout, the
    // memory trim and the "already sending" guard treat this stage like any other part of a send. Nothing stays alive afterwards.

    private boolean lcHanding;      // true only during the one synchronous engSend call that lcFinish makes (read by lastChatThere)
    private String lcProbe = "";    // the page's answer to "does this chat still exist": working, ok, missing, unknown or nochat
    private java.util.ArrayList<String[]> lcChats;   // the session's recent-chats list as it was before the search (the pages it passes get noted in it)

    /** Runs in the chat page: asks Claude (with the page's own login) whether this chat still exists. A JSON 404 on every account = missing; anything unclear = unknown. */
    private static final String LC_PROBE_JS = "(function(){try{"
            + "var m=location.pathname.match(/\\/chat\\/([0-9a-f-]{36})/i);if(!m)return 'nochat';"
            + "if(window.__arLc)return window.__arLc;"
            + "window.__arLc='working';"
            + "(async function(){try{"
            + "var r=await fetch('/api/organizations',{credentials:'include'});"
            + "if(!r.ok){window.__arLc='unknown';return}"
            + "var os=await r.json(),miss=0;"
            + "for(var i=0;i<os.length;i++){"
            + "var ac=new AbortController();"
            + "var d=await fetch('/api/organizations/'+os[i].uuid+'/chat_conversations/'+m[1],{credentials:'include',signal:ac.signal});"
            + "var st=d.status,ct=d.headers.get('content-type')||'';ac.abort();"
            + "if(st>=200&&st<300){window.__arLc='ok';return}"
            + "if(st==404&&/json/i.test(ct))miss++}"
            + "window.__arLc=(os.length>0&&miss==os.length)?'missing':'unknown'"
            + "}catch(e){window.__arLc='unknown'}})();"
            + "return 'working';"
            + "}catch(e){return 'unknown'}})()";

    /** The session's page as the Back search sees it. Nothing here may throw. */
    private final class LcPage implements LastChat.Page {
        @Override public String url() {
            try { return web == null ? null : web.getUrl(); } catch (Throwable e) { return null; }
        }
        @Override public int progress() {
            try { return web == null ? 0 : web.getProgress(); } catch (Throwable e) { return 0; }
        }
        @Override public int index() {
            try { return web == null ? -1 : web.copyBackForwardList().getCurrentIndex(); } catch (Throwable e) { return -1; }
        }
        @Override public int size() {
            try { return web == null ? -1 : web.copyBackForwardList().getSize(); } catch (Throwable e) { return -1; }
        }
        @Override public String itemUrl(int i) {
            try {
                android.webkit.WebHistoryItem h = web == null ? null : web.copyBackForwardList().getItemAtIndex(i);
                String u = h == null ? null : h.getUrl();
                return u == null ? "" : u;
            } catch (Throwable e) { return ""; }
        }
        @Override public void back(int steps) {
            try {
                if (web == null) return;
                if (steps <= 1) web.goBack(); else web.goBackOrForward(-steps);
            } catch (Throwable e) { Dbg.d("flow: last chat: Back failed " + e); }
        }
        @Override public String probe() {
            String res = lcProbe;   // the answer of the question asked on the previous tick
            try {
                if (web != null) web.evaluateJavascript(LC_PROBE_JS, r -> lcProbe = r == null ? "" : r.replace("\"", ""));
            } catch (Throwable e) { return "unknown"; }
            return res.equals("ok") || res.equals("missing") || res.equals("unknown") ? res : "";
        }
    }

    /**
     * First thing engSend does for a block aimed at "the latest chat" (Flows.LAST). Opens a New chat page and starts the Back search.
     * false = nothing was started here, engSend goes on by itself (it also answers the session-gone / app-lock / already-sending cases).
     */
    private boolean lastChatStart(final Flows.Flow f, final boolean wasFg, final boolean manual, final java.util.function.Consumer<String> cb) {
        final Store.Tab t = store.byId(f.sid);
        if (t == null || (store.lock && deviceSecure() && !manual) || sendCb != null) return false;
        f.sname = t.name;
        dropHidden(false);
        engWindow(true);
        sendCb = cb;
        sendWasFg = wasFg;
        sendTries = 0;
        lcProbe = "";
        lcChats = new java.util.ArrayList<>(t.chats);
        Dbg.d("flow: send " + f.name + " session=" + t.id + " latest chat: looking for the real one");
        openTab(t, LastChat.NEW_URL);
        final LastChat.Run run = new LastChat.Run(new LcPage(), SystemClock.elapsedRealtime(), s -> Dbg.d("flow: last chat: " + s));
        autoH.postDelayed(() -> lcTick(t, f, wasFg, manual, cb, run), 400);
        return true;
    }

    /** Every 300 ms while the search runs: nothing is scheduled any more once it is done or stopped. */
    private void lcTick(final Store.Tab t, final Flows.Flow f, final boolean wasFg, final boolean manual,
                        final java.util.function.Consumer<String> cb, final LastChat.Run run) {
        if (sendCb != cb) return;   // stopped meanwhile (Stop button, timeout): nothing left to do
        if (web == null || cur != t) { lcRestore(t); sendDone("FAILED: page gone"); return; }
        int r;
        try { r = run.tick(SystemClock.elapsedRealtime()); }
        catch (Throwable e) { Dbg.d("flow: last chat: error " + e); r = LastChat.Run.DONE; }   // run.chat is "" then: the saved list answers
        if (r == LastChat.Run.DONE) { lcFinish(t, f, wasFg, manual, cb, run.chat, run.gone); return; }
        autoH.postDelayed(() -> lcTick(t, f, wasFg, manual, cb, run), 300);
    }

    /** The Back search passed pages and the app noted every chat among them in the session's list: put the list back as it was. */
    private void lcRestore(Store.Tab t) {
        if (lcChats == null) return;
        t.chats.clear();
        t.chats.addAll(lcChats);
        lcChats = null;
        store.save();
    }

    /**
     * The search is over: found = the real last chat, or "" (then the chat the app saw last, else a new chat). Sends through engSend as before.
     * gone = a chat Claude says no longer exists (taken out of the list, so the fallback cannot pick it either).
     */
    private void lcFinish(final Store.Tab t, final Flows.Flow f, final boolean wasFg, final boolean manual,
                          final java.util.function.Consumer<String> cb, String found, String gone) {
        lcRestore(t);
        String goneId = gone == null ? "" : LastChat.idOf(gone);
        if (!goneId.isEmpty()) forgetChat(t, goneId);
        String url = found == null ? "" : found;
        if (!url.isEmpty()) store.noteChat(t, url);   // the real last chat goes first in the list
        if (url.isEmpty()) {
            url = Store.liveLastChat(this, t.id);
            Dbg.d("flow: last chat: none in history -> " + (url.isEmpty() ? "new chat" : "saved list " + LastChat.id8(url)));
        }
        Flows.Flow g = new Flows.Flow();   // a copy: the saved automation keeps its "latest chat" marker
        g.id = f.id;
        g.name = f.name;
        g.sid = f.sid;
        g.sname = f.sname;
        g.url = url;
        g.msg = f.msg;
        if (url.isEmpty() && Auto.msgLast(this).equals(f.msg)) g.msg = Auto.msgNew(this);   // no chat anywhere: a new chat gets the new-chat message
        Dbg.d("flow: latest chat of " + f.sname + " -> " + (url.isEmpty() ? "none saved, new chat" : Dbg.url(url)));
        sendCb = null;
        lcHanding = true;
        try { engSend(g, wasFg, manual, cb); }
        catch (Throwable e) {
            Dbg.d("flow: last chat: hand-over failed " + e);
            if (sendCb == null) sendCb = cb;
            sendDone("FAILED: last chat: " + e);
        }
        finally { lcHanding = false; }
    }

    /** engSend asks before it opens its address: true = the open page is already there (the Back search landed on it), do not load it again. */
    private boolean lastChatThere(Store.Tab t, String url) {
        if (!lcHanding || web == null || cur != t) return false;
        String now = web.getUrl();
        boolean same = url == null ? LastChat.isNewPage(now)
                : !Store.chatUrl(url).isEmpty() && Store.chatUrl(url).equals(Store.chatUrl(now));
        Dbg.d("flow: last chat: page is " + (same ? "already on " : "not on ") + (url == null ? "the New chat page" : "chat " + LastChat.id8(url))
                + (same ? ", not loaded again" : ", opening it"));
        return same;
    }
    // S10 end ------------------------------------------------------------------------------------------------------------------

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
        new Dlg(this).setTitle("Restore from backup")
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
        final AlertDialog wait = new Dlg(this)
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
                    new Dlg(this).setTitle("Restore failed").setMessage(er).setPositiveButton("OK", null).show();
                } else {
                    new Dlg(this).setTitle("Restore").setCancelable(false)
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
        new Dlg(this).setTitle("Readable backup")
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
        final AlertDialog wait = new Dlg(this)
                .setTitle("Readable backup").setMessage("Starting...").setCancelable(false).show();
        Report.run(this, store, profilesOk, full,
                s -> { try { wait.setMessage(s); } catch (Throwable ignored) { } },
                (where, err) -> {
                    try { wait.dismiss(); } catch (Exception ignored) { }
                    Dbg.d("readable backup end " + (err == null ? "ok" : "failed: " + err));
                    new Dlg(this).setTitle(err == null ? "Readable backup saved" : "Readable backup failed")
                            .setMessage(err == null
                                    ? where + "\n\n" + (full
                                            ? "This is the FULL one: it contains your logins. Do not send it to anyone."
                                            : "Send the .json file to Claude.")
                                    : err)
                            .setPositiveButton("OK", null).show();
                });
    }

    private void askMakeApk() {
        new Dlg(this)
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
        final AlertDialog wait = new Dlg(this)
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
                new Dlg(this).setTitle("Make APK").setMessage(m)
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
        new Dlg(this).screen("routes", this::showRoutes).setTitle("Link rules: website \u2192 session")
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
        new Dlg(this).setTitle(domain + " always opens in...")
                .setItems(names, (d, w) -> {
                    store.setRoute(domain, store.tabs.get(w).id);
                    Toast.makeText(this, domain + "  \u2192  " + store.tabs.get(w).name, Toast.LENGTH_LONG).show();
                    showRoutes();
                }).setNegativeButton("Cancel", null).show();
    }

    private void routeEdit(final String[] r) {
        final String dom = r[0];
        new Dlg(this).screen("routeedit", () -> routeEdit(r)).setTitle(dom)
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
            Toast.makeText(this, "Set a screen lock (PIN, pattern or fingerprint) first: cards and passwords need it.", Toast.LENGTH_LONG).show();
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
                new Dlg(this).setTitle("Saved cards cannot be read")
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
            AlertDialog dlg = new Dlg(this).setTitle("Cards (encrypted on this phone)")
                    .setItems(labels, (d, w) -> {
                        if (w < cs.size()) cardDelete(cs, w);
                        else addCard(cs);
                    }).setNegativeButton("Close", null).create();
            dlg.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            dlg.show();
        });
    }

    private void cardDelete(final ArrayList<Vault.Card> cs, final int idx) {
        new Dlg(this).setTitle("Delete " + cs.get(idx).title() + " ?")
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
        final AlertDialog dlg = new Dlg(this).setTitle("Add a card").setView(box)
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
            AlertDialog dlg = new Dlg(this).setTitle("Fill which card on " + host + " ?")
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
        handler.postDelayed(this::checkPendingPasswords, 800);   // passwords of a restored backup wait for their password
    }

    // ---------------- usage-limit detection (reads the open Claude page) ----------------
    private final Runnable limitTick = new Runnable() {
        @Override public void run() {
            int sec = store == null ? 0 : store.limitScanSec;
            boolean on = store != null && store.limitMode != 0 && sec > 0;   // pop-up only = no page scan at all
            if (on) scanLimit(false);
            handler.postDelayed(this, on ? sec * 1000L : 5000L);   // idle check: a change in Settings starts it again within 5 s
        }
    };

    // ---------------- time since the first message (5-hour window) ----------------
    static final long WIN_MS = 5L * 3600000L;

    /**
     * Is a 5-hour window running on this session now? It ends 5 h after its first message, or when a limit is marked after that
     * message (a limit pop-up also resets winStart to 0, see applyLimit / setLimitNow). Only limitUntil is looked at here:
     * lastLimit can hold a time that was cleared early (a future time), which used to hide a perfectly good window.
     */
    private boolean winRunning(Store.Tab t, long now) {
        if (t.winStart <= 0 || now >= t.winStart + WIN_MS) return false;
        if (t.winStart > now + 120000L) return false;   // the start is in the future: the phone clock was changed, do not trust it
        return t.limitUntil <= t.winStart;
    }

    /**
     * A message was accepted by Claude on this session (src: "page-fetch" / "page-xhr" / "page-screen" = you typed it, "automation").
     * If no window is running, this is the FIRST message: the 5-hour clock starts now. Later messages never move it.
     */
    private void noteSent(Store.Tab t, String src) {
        if (t == null || store == null) return;
        long now = System.currentTimeMillis();
        if (winRunning(t, now)) {
            Dbg.d("window: message on " + t.name + " (" + src + "), clock already running since " + usedText(t.winStart));
            return;
        }
        if (t.limitUntil > now) {
            // Claude took a message, so a limit we believed was still on is over (it ended a few seconds early, or the time was read wrong).
            // The old code ignored the message here and the timer never started. The message is real: start the clock.
            Dbg.d("window: " + t.name + " had a limit mark until " + limitText(t.limitUntil) + " but a message was accepted: mark cleared");
            t.lastLimit = Math.max(t.lastLimit, t.limitUntil);
            t.limitUntil = 0;
        }
        t.winStart = now;
        store.save();
        Dbg.d("window: first message on " + t.name + " (" + src + "): the 5-hour clock starts, ends " + usedText(now + WIN_MS));
        if (rows != null) refreshList();
    }

    /** Minutes as "2h 35m" or "35m". */
    private static String fmtMin(long m) {
        m = Math.max(0, m);
        return m >= 60 ? (m / 60) + "h " + String.format(java.util.Locale.US, "%02d", m % 60) + "m" : m + "m";
    }

    /** Time that has passed, rounded down: "2h 35m" or "35m". */
    private static String hm(long ms) {
        return fmtMin(ms / 60000L);
    }

    /** Time that is left, rounded UP, so that "passed" + "left" always add up to 5h: "2h 25m" or "25m". */
    private static String hmUp(long ms) {
        return fmtMin((Math.max(0, ms) + 59999L) / 60000L);
    }

    /** Clock time only, in the phone's format ("7:20 PM" / "19:20"). */
    private static String clockText(long ms) {
        return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(ms));
    }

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

    /** @param force true = the "Check the open page now" test: ignores the mode and also looks for the pop-up, and says what it found. */
    private void scanLimit(final boolean force) {
        final Store.Tab t = cur;
        if (web == null || t == null || !inForeground) { if (force) Toast.makeText(this, "Open a Claude session first.", Toast.LENGTH_LONG).show(); return; }
        String h = Uri.parse(web.getUrl() == null ? "" : web.getUrl()).getHost();
        if (h == null || !h.contains("claude.ai")) { if (force) Toast.makeText(this, "This page is not claude.ai.", Toast.LENGTH_LONG).show(); return; }
        if (force) web.evaluateJavascript("window.__arLimRun&&window.__arLimRun()", null);
        final String js = "(function(){try{var t=(document.body&&document.body.innerText)||'';t=t.slice(-5000);"
                + "var o=[];t.split('\\n').forEach(function(l){l=l.trim();if(l.length>3&&l.length<170&&/limit|out of|usage/i.test(l)&&/reset|until|try again|again at|available/i.test(l))o.push(l);});"
                + "return o.slice(-4).join(' | ');}catch(e){return '';}})()";
        web.evaluateJavascript(js, v -> {
            if (v == null || v.length() < 5 || cur != t) { if (force) Toast.makeText(this, "No limit text on the page (the pop-up check ran too).", Toast.LENGTH_LONG).show(); return; }
            String s = v.substring(1, v.length() - 1).replace("\\n", " ").replace("\\u003C", "<");
            if (force && parseLimit(s) <= 0) Toast.makeText(this, "No limit time in the page text.", Toast.LENGTH_LONG).show();
            applyLimit(t, s, false);   // page text can be an old banner in the chat history: the guard stays on
        });
    }

    /** Text with the limit time (from the instant pop-up observer or the 45 s scan) -> limit time of the session + automation. */
    /** Text from a pop-up that is open on screen right now (instant observer): a live limit, so the old-banner guard is skipped. */
    private void applyLimit(final Store.Tab t, String s) { applyLimit(t, s, true); }

    private long ignoredLimitAt;   // the limit time the old-banner guard ignored last (logged once, not on every scan)

    /** True if "until" is the same clock time (+/- 2 min) as the limit that was cleared / ended before, a whole number of days later. */
    private static boolean sameClockAsLastLimit(Store.Tab t, long until) {
        if (t.lastLimit <= 0 || until <= t.lastLimit) return false;
        long r = (until - t.lastLimit) % 86400000L;
        return r < 120000 || 86400000L - r < 120000;
    }

    /**
     * @param fromPopup true = the text comes from a pop-up that is open on screen right now. That is a live limit, never an old banner
     *                  in the chat history, so the "old banner" guard is skipped. (Before, a real limit at the same clock time as the
     *                  previous one, 24 h later, was dropped here without a word and no automation was made.)
     */
    private void applyLimit(final Store.Tab t, String s, boolean fromPopup) {
        long until = parseLimit(s);
        if (until <= 0) return;
        if (!fromPopup && sameClockAsLastLimit(t, until)) {   // an old banner in the chat history, same clock time as the limit just cleared
            if (ignoredLimitAt != until) {
                ignoredLimitAt = until;
                Dbg.d("limit text on " + t.name + " ignored: " + limitText(until) + " is the same clock time as the limit that ended "
                        + usedText(t.lastLimit) + " (old banner in the chat?). Use page menu > Read the limit time on screen now to set it by hand.");
            }
            return;
        }
        if (Math.abs(until - t.limitUntil) > 90000) {
            t.limitUntil = until;
            t.winStart = 0;   // a limit ends the 5-hour window; the next message that gets through starts a new one
            store.save();
            refreshList();
            Dbg.d("limit seen on " + t.name + " until " + limitText(until) + " from: " + s);
            autoOnLimit(t, web != null ? web.getUrl() : t.url, false);
        }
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
        if (rq == REQ_PWRESTORE) {
            if (rs == RESULT_OK && data != null && data.getData() != null) readPassFile(data.getData());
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
            final ValueCallback<Uri[]> cb = filePathCb;
            filePathCb = null;
            final ArrayList<Uri> picked = new ArrayList<>();
            if (rs == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) picked.add(data.getClipData().getItemAt(i).getUri());
                } else if (data.getData() != null) picked.add(data.getData());
            }
            Dbg.d("file chooser result rs=" + rs + " files=" + picked.size());
            if (picked.isEmpty()) { cb.onReceiveValue(null); return; }
            new Thread(() -> {   // read on a worker: screenshots can be big
                final ArrayList<Uri> out = new ArrayList<>();
                for (Uri u : picked) out.add(cleanCopy(u));
                runOnUiThread(() -> cb.onReceiveValue(out.toArray(new Uri[0])));
            }, "ar-pick").start();
        }
    }

    /**
     * A picked file (screenshot...) as a plain file in the app cache with its real name, a proper extension and the right size.
     * Some pickers return content links without a name / type / size, which the Claude upload then rejects ("Upload failed").
     * If anything goes wrong the original link is returned unchanged.
     */
    private Uri cleanCopy(Uri u) {
        try {
            if ("file".equals(u.getScheme())) return u;
            String name = null, mime = getContentResolver().getType(u);
            long size = -1;
            try (Cursor q = getContentResolver().query(u, null, null, null, null)) {
                if (q != null && q.moveToFirst()) {
                    int i = q.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (i >= 0) name = q.getString(i);
                    int j = q.getColumnIndex(android.provider.OpenableColumns.SIZE);
                    if (j >= 0 && !q.isNull(j)) size = q.getLong(j);
                }
            } catch (Throwable ignored) { }
            java.io.File dir = new java.io.File(getCacheDir(), "up");
            dir.mkdirs();
            long old = System.currentTimeMillis() - 3600000L;   // keep an hour: the page reads the file after we return
            java.io.File[] fs = dir.listFiles();
            if (fs != null) for (java.io.File f : fs) if (f.lastModified() < old) f.delete();
            java.io.File tmp = new java.io.File(dir, "tmp-" + System.nanoTime());
            byte[] head = new byte[16];
            int hn = 0;
            long total = 0;
            try (InputStream in = getContentResolver().openInputStream(u); java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp)) {
                if (in == null) return u;
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) {
                    if (hn < 16) { int c = Math.min(16 - hn, n); System.arraycopy(b, 0, head, hn, c); hn += c; }
                    fo.write(b, 0, n);
                    total += n;
                }
            }
            if (total == 0) { tmp.delete(); return u; }
            String fn = finalName(name, mime, java.util.Arrays.copyOf(head, hn));
            java.io.File dst = new java.io.File(dir, System.currentTimeMillis() + "-" + fn);
            if (!tmp.renameTo(dst)) { tmp.delete(); return u; }
            Dbg.d("file chooser: " + Dbg.url(String.valueOf(u)) + " type=" + mime + " name=" + name + " size=" + size + " -> " + fn + " " + total + " bytes");
            return Uri.fromFile(dst);
        } catch (Throwable e) {
            Dbg.d("file chooser copy failed, using the original link: " + e);
            return u;
        }
    }

    // =====================================================================
    // downloads
    // =====================================================================

    // ---- download manager (Dm.java + DmCore.java) ----
    private final Dm.Host dmHost = new Dm.Host() {
        @Override public void openPage(final String sid, final String pageUrl) {
            runOnUiThread(() -> {
                Store.Tab t = (sid == null || sid.isEmpty()) ? null : store.byId(sid);
                if (t == null) t = cur;
                if (t == null) { toast("Open the page where the file came from, then tap the download again."); return; }
                openTab(t, (pageUrl == null || pageUrl.isEmpty()) ? null : pageUrl);
            });
        }

        @Override public String currentSession() { return cur != null ? cur.id : ""; }

        /** The site refused the manager's own connection: let the page of that session fetch the link (it has the login and the browser's network stack). UI thread. */
        @Override public boolean pageFetch(String sid, String pageUrl, final String url, final DmCore.PageSink sink) {
            WebView w = null;
            if (cur != null && web != null && (sid == null || sid.isEmpty() || sid.equals(cur.id))) {
                w = web;
            } else if (sid != null && !sid.isEmpty()) {
                Hid h = hidden.get(sid);
                if (h != null) w = h.web;
            }
            if (w == null) return false;
            String wu = null;
            try { wu = w.getUrl(); } catch (Throwable ignored) { }
            if (wu == null || !pageHostMatches(wu, url)) return false;   // only a page of the same site may fetch the link
            final String js = "(function(){try{if(window.__arBig){window.__arBig('" + sink.id + "','" + esc(url) + "');return 1}}catch(e){}return 0})()";
            w.evaluateJavascript(js, v -> { if (v == null || !v.equals("1")) sink.finish("the page cannot fetch it (its script is not there)"); });
            return true;
        }
    };

    /** True when both addresses are on the same site (www. ignored). */
    private static boolean pageHostMatches(String a, String b) {
        try {
            String x = Uri.parse(a).getHost(), y = Uri.parse(b).getHost();
            if (x == null || y == null) return false;
            x = x.toLowerCase(Locale.ROOT);
            y = y.toLowerCase(Locale.ROOT);
            if (x.startsWith("www.")) x = x.substring(4);
            if (y.startsWith("www.")) y = y.substring(4);
            return x.equals(y);
        } catch (Throwable e) { return false; }
    }

    private Dm dm() {
        Dm d = Dm.get(this);
        d.setHost(dmHost);
        return d;
    }

    private void openDm() { dm().show(this); }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
    }

    private void toast(final String m) {
        runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show());
    }

    // =====================================================================
    // long-press on a picture: save it, send it to another app, copy its address
    // =====================================================================

    private void attachImageMenu(final WebView w) {
        w.setOnLongClickListener(v -> {
            try {
                WebView.HitTestResult h = w.getHitTestResult();
                int t = h.getType();
                String ex = h.getExtra();
                if ((t == WebView.HitTestResult.IMAGE_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)
                        && ex != null && !ex.isEmpty()) {
                    imageMenu(w, ex);
                    return true;
                }
            } catch (Throwable e) { Dbg.d("image menu failed: " + e); }
            return false;   // anything else: the normal long-press (select text...)
        });
    }

    private void imageMenu(final WebView w, final String url) {
        final boolean isHttp = url.startsWith("http://") || url.startsWith("https://");
        final ArrayList<String> labels = new ArrayList<>();
        labels.add("Save image");
        labels.add("Send image to another app");
        if (isHttp) labels.add("Copy image address");
        new Dlg(this).setTitle("Picture").setItems(labels.toArray(new String[0]), (d, k) -> {
            if (k == 0) saveImage(w, url, false);
            else if (k == 1) saveImage(w, url, true);
            else {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("image address", url));
                    toast("Image address copied");
                } catch (Throwable e) { toast("Could not copy"); }
            }
        }).setNegativeButton("Cancel", null).show();
    }

    /** Gets the picture the way the page sees it (cookies, referrer), then saves it like any download (Settings > Downloads / file names). */
    private void saveImage(WebView w, final String url, final boolean share) {
        final String ua = w.getSettings().getUserAgentString();
        final String page = w.getUrl();
        Dbg.d("save image " + (share ? "(send) " : "") + Dbg.url(url));
        try {
            if (url.startsWith("blob:")) {   // made by the page itself: the page hands it over (same path as a blob download)
                if (share) startDownload(url, ua, "", "image", DL_SHARE);
                else chooseMode("image", (mode, nm) -> startDownload(url, ua, "", nm, mode));
                return;
            }
            if (url.startsWith("data:")) {
                int c = url.indexOf(',');
                if (c < 0) { toast("Could not read the picture"); return; }
                String head = url.substring(5, c);
                String payload = url.substring(c + 1);
                byte[] bytes = head.endsWith(";base64")
                        ? Base64.decode(payload, Base64.DEFAULT)
                        : Uri.decode(payload).getBytes(StandardCharsets.UTF_8);
                deliverImage(bytes, head.split(";")[0], null, share);
                return;
            }
        } catch (Throwable e) { toast("Could not read the picture"); return; }
        if (!url.startsWith("http://") && !url.startsWith("https://")) { toast("Cannot save this kind of picture"); return; }
        final CookieManager cm = cmFor(cur);
        final String ck = cm == null ? null : cm.getCookie(url);
        toast("Getting the picture...");
        final boolean loc = cur != null && cur.local;
        new Thread(() -> {
            try {
                HttpURLConnection c = Local.open(new URL(url), loc);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
                if (ck != null) c.setRequestProperty("Cookie", ck);
                if (page != null && page.startsWith("http")) c.setRequestProperty("Referer", page);
                int code = c.getResponseCode();
                if (code >= 400) throw new java.io.IOException("HTTP " + code);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[32768];
                    long tot = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        tot += n;
                        if (tot > 60L * 1024 * 1024) throw new java.io.IOException("too big");
                        bo.write(buf, 0, n);
                    }
                }
                String hint = fromContentDisposition(c.getHeaderField("Content-Disposition"));
                if (hint == null) hint = Uri.parse(c.getURL().toString()).getLastPathSegment();
                deliverImage(bo.toByteArray(), c.getContentType(), hint, share);
            } catch (Exception e) {
                Dbg.d("save image failed: " + e.getClass().getSimpleName() + " " + e.getMessage());
                toast("Could not get the picture");
            }
        }, "ar-image").start();
    }

    /** Any thread. Checks that the bytes really are a picture, names it, and saves / sends it. */
    private void deliverImage(final byte[] bytes, String mime0, String hint, final boolean share) {
        if (bytes == null || bytes.length == 0) { toast("The picture is empty"); return; }
        String mime = mime0 == null ? "" : mime0.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (!mime.startsWith("image/") || mime.equals("image/*")) {
            String ext = sniffExt(bytes);
            mime = ext == null || ext.equals("pdf") || ext.equals("zip") ? ""
                    : String.valueOf(MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext));
        }
        if (mime.isEmpty() || mime.equals("null")) { toast("That is not a picture"); return; }
        final String m = mime;
        final String nm = finalName(imageBase(hint), m, bytes);
        if (share) { saveBytes(bytes, m, nm, DL_SHARE); return; }
        runOnUiThread(() -> {
            final String n2 = dlRename(nm);   // Settings > Download file names
            chooseMode(n2, (mode, n3) -> new Thread(() -> saveBytes(bytes, m, finalName(n3, m, bytes), mode)).start());
        });
    }

    /** A file name from the picture's link: a wrong extension (image.php) is dropped, the real one comes from the picture's type. */
    private static String imageBase(String hint) {
        String n = hint == null ? "" : hint.trim();
        try { n = Uri.decode(n); } catch (Throwable ignored) { }
        n = n.replaceAll("[\\\\/:*?\"<>|]", "_");
        int dot = n.lastIndexOf('.');
        if (dot > 0 && !n.substring(dot + 1).toLowerCase(Locale.ROOT).matches("jpe?g|png|gif|webp|bmp|svg|avif|heic|heif|ico|tiff?"))
            n = n.substring(0, dot);
        if (n.isEmpty() || n.matches("[0-9a-fA-F-]{12,}|[0-9]+"))
            n = "image-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        return n;
    }

    // =====================================================================
    // print / save as PDF (page menu, and window.print() of the page itself)
    // =====================================================================

    /** Page menu > Capture page as image / HTML...: see Shot.java. Works on whatever page is open (the chat window too, when it is on top). */
    private void captureNow() {
        WebView t = popup != null && popup.getVisibility() == View.VISIBLE ? popup : web;
        if (t == null) { toast("Open a page first."); return; }
        Shot.open(this, t, cookies, cur != null ? cur.name : "page");
    }

    /** Prints what you see: the chat window if one is open, otherwise the page. The system print box has "Save as PDF". */
    private void printNow() {
        WebView t = popup != null && popup.getVisibility() == View.VISIBLE ? popup : web;
        if (t == null) { toast("Open a page first."); return; }
        startPrint(t);
    }

    /** A page printed a window it opened itself (and maybe closed it already): print that window. */
    private void printPopupNow() {
        if (destroying) return;
        WebView t = printHold != null ? printHold : popup;
        if (t == null || t == printBusy) return;
        startPrint(t);
    }

    private void startPrint(final WebView t) {
        if (printBusy == t) return;
        try {
            PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
            if (pm == null) { toast("Printing is not available on this phone."); return; }
            String title = t.getTitle();
            String h = hostOf(t.getUrl());
            String base = title != null && !title.trim().isEmpty() ? title.trim() : (h.isEmpty() ? "page" : h);
            base = base.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (base.length() > 60) base = base.substring(0, 60);
            PrintDocumentAdapter ad = t.createPrintDocumentAdapter(base);
            final PrintJob job = pm.print(base, ad, new PrintAttributes.Builder().build());
            printBusy = t;
            Dbg.d("print started: " + (t == popup ? "chat window" : t == web ? "page" : "window the page had closed"));
            final int[] n = {0};
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    boolean done;
                    try { done = job.isCompleted() || job.isCancelled() || job.isFailed(); } catch (Throwable e) { done = true; }
                    if (!done && ++n[0] < 1800 && !destroying) { handler.postDelayed(this, 1000); return; }
                    printDone(t);
                }
            }, 1500);
        } catch (Throwable e) {
            Dbg.d("print failed: " + e);
            toast("Could not start printing: " + e.getMessage());
        }
    }

    private void printDone(WebView t) {
        if (printBusy == t) printBusy = null;
        if (t == printHold) printHold = null;
        if (t != web && t != popup) {   // a hidden window that only lived for this print
            try { holder.removeView(t); t.destroy(); } catch (Throwable ignored) { }
        }
        Dbg.d("print job finished");
    }

    /** Lets the chat window (popup) call window.print(). */
    private class PopBridge {
        private final WebView mine;
        PopBridge(WebView w) { mine = w; }

        @JavascriptInterface
        public void print() {
            runOnUiThread(() -> { if (mine == popup || mine == printHold) startPrint(mine); });
        }
    }

    // =====================================================================
    // passwords: offered when you log in, filled only when you ask, kept encrypted (Pass.java)
    // =====================================================================

    /** A login form was submitted in the top page: offer to save it (after a moment, so a wrong password can be noticed). */
    private void onLoginSeen(final Store.Tab t, final String user, final String pass) {
        if (t == null || t != cur || web == null || !inForeground || pwAsking || destroying) return;
        if (!Pass.offer(this)) return;
        final String url = web.getUrl();
        if (url == null || !url.startsWith("https://")) return;
        final String host = Pass.hostKey(url);
        if (host.isEmpty()) return;
        Pass.Data d = Pass.load(this);
        if (d == null || d.never.contains(host)) return;
        Pass.Entry old = Pass.find(d, host, user);
        if (old != null && old.pass.equals(pass)) return;   // already saved
        final boolean update = old != null;
        handler.postDelayed(() -> {
            if (t == cur && web != null && Pass.hostKey(String.valueOf(web.getUrl())).equals(host)) askSavePassword(host, user, pass, update);
        }, 1200);
    }

    private void askSavePassword(final String host, final String user, final String pass, final boolean update) {
        if (pwAsking || destroying || !inForeground) return;
        pwAsking = true;
        new Dlg(this).setTitle(update ? "Update saved password?" : "Save password?")
                .setMessage(host + "\n" + (user.isEmpty() ? "(no user name)" : user)
                        + "\n\nIt is kept on this phone" + (Pass.lockOn(this) && deviceSecure() ? ", and your fingerprint / screen lock is needed to see or use it." : "."))
                .setPositiveButton(update ? "Update" : "Save", (dd, w) -> { pwAsking = false; savePassword(host, user, pass); })
                .setNeutralButton("Never for this site", (dd, w) -> { pwAsking = false; neverSave(host); })
                .setNegativeButton("Not now", (dd, w) -> pwAsking = false)
                .setOnCancelListener(dd -> pwAsking = false)
                .show();
    }

    private void savePassword(String host, String user, String pass) {
        Pass.Data d = Pass.load(this);
        if (d == null) { toast("Saved passwords cannot be read. Open Settings > Passwords."); return; }
        Pass.Entry e = Pass.find(d, host, user);
        if (e == null) { e = new Pass.Entry(); e.id = Pass.newId(); e.host = host; e.user = user; d.list.add(e); }
        e.url = "https://" + host;
        e.pass = pass;
        e.t = System.currentTimeMillis();
        Pass.sort(d);
        Dbg.d("password saved for " + host);   // never the user name or the password
        toast(Pass.save(this, d) ? "Password saved (encrypted)." : "Could not save the password on this phone.");
    }

    private void neverSave(String host) {
        Pass.Data d = Pass.load(this);
        if (d == null) return;
        if (!d.never.contains(host)) d.never.add(host);
        Pass.save(this, d);
        toast("Passwords of " + host + " will not be offered for saving. (Settings > Passwords)");
    }

    /** A login box got the focus: if this site has a saved login, show a small button to fill it. */
    private void onLoginField(Store.Tab t) {
        if (t == null || t != cur || web == null || !inForeground || destroying) return;
        if (Pass.count(this) == 0) return;
        String url = web.getUrl();
        if (url == null || !url.startsWith("https://")) return;
        String host = Pass.hostKey(url);
        Pass.Data d = Pass.load(this);
        if (d == null) return;
        ArrayList<Pass.Entry> m = Pass.forHost(d, host);
        if (m.isEmpty()) return;
        String extra = m.size() > 1 ? "  (" + m.size() + ")" : (m.get(0).user.isEmpty() ? "" : "  (" + m.get(0).user + ")");
        showFillChip(host, "\uD83D\uDD11 Fill password" + extra);
    }

    private void showFillChip(String host, String text) {
        chipHost = host;
        if (fillChip == null) {
            fillChip = new Button(this);
            fillChip.setAllCaps(false);
            fillChip.setTextSize(13);
            fillChip.setTextColor(Color.WHITE);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xEE1F6FEB);
            bg.setCornerRadius(dp(22));
            fillChip.setBackground(bg);
            fillChip.setPadding(dp(16), 0, dp(16), 0);
            fillChip.setOnClickListener(v -> { hideFillChip(); fillSavedPassword(); });
        }
        fillChip.setText(text);
        holder.removeView(fillChip);   // always on top of the page
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(16);
        holder.addView(fillChip, lp);
        fillChip.setVisibility(View.VISIBLE);
        handler.removeCallbacks(chipHide);
        handler.postDelayed(chipHide, 15000);
    }

    private void hideFillChip() {
        handler.removeCallbacks(chipHide);
        if (fillChip != null) fillChip.setVisibility(View.GONE);
    }

    /** Fingerprint / screen lock before showing or filling passwords: only if the switch is ON and the phone has a lock. */
    private void passAuth(String why, Runnable ok) {
        if (!Pass.lockOn(this) || !deviceSecure()) { ok.run(); return; }
        confirmOwner(why, ok);
    }

    private void secure(AlertDialog dlg) {
        if (!Pass.lockOn(this)) return;   // switch OFF: screenshots allowed
        try { dlg.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); } catch (Throwable ignored) { }
    }

    /** Page menu > Fill saved password (and the small button): fingerprint / screen lock, then into the TOP page only (https only). */
    private void fillSavedPassword() {
        if (web == null || cur == null) { toast("Open the login page first."); return; }
        final String url = web.getUrl() == null ? "" : web.getUrl();
        final String host = Pass.hostKey(url);
        if (!url.startsWith("https://") || host.isEmpty()) {
            Toast.makeText(this, "Passwords are only filled on secure (https) pages.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Pass.count(this) == 0) {
            Toast.makeText(this, "No password saved yet. Add one here first.", Toast.LENGTH_LONG).show();
            showPasswords();
            return;
        }
        passAuth("Fill password on " + host, () -> {
            final Pass.Data d = Pass.load(this);
            if (d == null) { Toast.makeText(this, "Saved passwords cannot be read. Open Settings > Passwords.", Toast.LENGTH_LONG).show(); return; }
            final ArrayList<Pass.Entry> m = Pass.forHost(d, host);
            if (m.size() == 1) { doFillPass(m.get(0), host); return; }
            if (m.isEmpty()) { pickOtherPassword(d, host); return; }
            String[] labels = new String[m.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = m.get(i).user.isEmpty() ? "(no user name)" : m.get(i).user;
            AlertDialog dlg = new Dlg(this).setTitle("Fill which login on " + host + " ?")
                    .setItems(labels, (dd, w) -> doFillPass(m.get(w), host))
                    .setNeutralButton("Other sites...", (dd, w) -> pickOtherPassword(d, host))
                    .setNegativeButton("Cancel", null).create();
            secure(dlg);
            dlg.show();
        });
    }

    /** Nothing is saved for this exact site: you may pick a login saved for another site, but it is never done silently. */
    private void pickOtherPassword(final Pass.Data d, final String host) {
        if (d.list.isEmpty()) { toast("No password saved yet."); return; }
        Pass.sort(d);
        String[] labels = new String[d.list.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = d.list.get(i).title();
        AlertDialog dlg = new Dlg(this).setTitle("Nothing saved for " + host + ". Another site:")
                .setItems(labels, (dd, w) -> {
                    final Pass.Entry e = d.list.get(w);
                    new Dlg(this).setTitle("Different site")
                            .setMessage("This login was saved for " + e.host + ", but this page is " + host
                                    + ".\nOnly fill it if you trust this page.")
                            .setPositiveButton("Fill", (d3, k) -> doFillPass(e, host))
                            .setNegativeButton("Cancel", null).show();
                }).setNegativeButton("Cancel", null).create();
        secure(dlg);
        dlg.show();
    }

    private void doFillPass(Pass.Entry e, String host) {
        if (web == null || cur == null) return;
        String now = web.getUrl() == null ? "" : web.getUrl();
        if (!Pass.hostKey(now).equals(host)) {   // the page moved on while you were confirming: never fill a different site
            Toast.makeText(this, "The page changed. Tap Fill saved password again.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            web.evaluateJavascript(Pass.fillScript(this, e), r -> {
                String res = r == null ? "" : r.replace("\"", "").trim();
                Dbg.d("password fill: " + (res.isEmpty() ? "nothing found" : res));   // which boxes only, never a value
                String msg;
                if (res.equals("insecure")) msg = "Not filled: the page is not secure (https).";
                else if (res.startsWith("error")) msg = "Could not fill this page.";
                else if (res.isEmpty()) msg = "No login box found on this page. (Boxes inside another frame are never filled, for safety.)";
                else msg = "Filled: " + res + ". Check it, then log in yourself.";
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        } catch (Throwable ex) {
            Toast.makeText(this, "Could not fill: " + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- Settings > Passwords ----------

    private void showPasswords() {
        passAuth("Saved passwords", this::showPassList);
    }

    private void showPassList() {
        final Pass.Data d = Pass.load(this);
        if (d == null) {
            new Dlg(this).setTitle("Saved passwords cannot be read")
                    .setMessage("The key that protects them is gone (for example the screen lock was removed). "
                            + "Restore them from your backup file, or delete them and start again.")
                    .setPositiveButton("Restore from backup file...", (dd, w) -> askPassRestoreFile())
                    .setNeutralButton("Delete saved passwords", (dd, w) -> {
                        Pass.wipe(this);
                        Toast.makeText(this, "Saved passwords deleted.", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        Pass.sort(d);
        final int n = d.list.size();
        final String[] labels = new String[n + 5];
        labels[0] = "Offer to save passwords when I log in: " + (Pass.offer(this) ? "ON" : "OFF");
        labels[1] = "Ask fingerprint / screen lock to see or fill passwords: " + (Pass.lockOn(this) ? "ON" : "OFF");
        for (int i = 0; i < n; i++) labels[2 + i] = d.list.get(i).title();
        labels[n + 2] = "+ Add a password";
        labels[n + 3] = "Backup and restore...";
        labels[n + 4] = "Sites that are never saved: " + d.never.size();
        AlertDialog dlg = new Dlg(this).screen("passlist", this::showPassList)
                .setTitle("Passwords: " + n)
                .setItems(labels, (dd, w) -> {
                    if (w == 0) { Pass.setOffer(this, !Pass.offer(this)); showPassList(); }
                    else if (w == 1) { Pass.setLock(this, !Pass.lockOn(this)); showPassList(); }
                    else if (w <= n + 1) showPassEntry(d.list.get(w - 2));
                    else if (w == n + 2) editPass(null);
                    else if (w == n + 3) showPassBackup();
                    else showNeverList(d);
                }).setNegativeButton("Close", null).create();
        secure(dlg);
        dlg.show();
    }

    private void showPassEntry(final Pass.Entry e) {
        final String[] items = {"Show password", "Copy password", "Copy user name", "Edit...", "Delete"};
        AlertDialog dlg = new Dlg(this).setTitle(e.host + (e.user.isEmpty() ? "" : "\n" + e.user)).setItems(items, (dd, k) -> {
            if (k == 0) {
                AlertDialog s = new Dlg(this).setTitle(e.host)
                        .setMessage("User name:\n" + (e.user.isEmpty() ? "(none)" : e.user) + "\n\nPassword:\n" + e.pass)
                        .setPositiveButton("Close", (d2, w) -> showPassList())
                        .setNeutralButton("Copy password", (d2, w) -> { copySecret(e.pass); showPassList(); }).create();
                secure(s);
                s.show();
            }
            else if (k == 1) { copySecret(e.pass); showPassList(); }
            else if (k == 2) {
                try {
                    ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("user name", e.user));
                    toast("User name copied");
                } catch (Throwable ex) { toast("Could not copy"); }
                showPassList();
            }
            else if (k == 3) editPass(e);
            else new Dlg(this).setTitle("Delete the password of " + e.host + (e.user.isEmpty() ? "" : " (" + e.user + ")") + " ?")
                    .setPositiveButton("Delete", (d2, w) -> {
                        Pass.Data d = Pass.load(this);
                        if (d != null) {
                            for (int i = 0; i < d.list.size(); i++) if (d.list.get(i).id.equals(e.id)) { d.list.remove(i); break; }
                            toast(Pass.save(this, d) ? "Deleted." : "Could not save.");
                        }
                        showPassList();
                    }).setNegativeButton("Cancel", (d2, w) -> showPassList()).show();
        }).setNegativeButton("Back", (dd, w) -> showPassList()).create();
        secure(dlg);
        dlg.show();
    }

    /** Copies a secret; the clipboard is cleared after 60 s (only if it still holds that text). */
    private void copySecret(final String text) {
        try {
            final ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData cd = ClipData.newPlainText("password", text);
            if (Build.VERSION.SDK_INT >= 33) {
                android.os.PersistableBundle pb = new android.os.PersistableBundle();
                pb.putBoolean("android.content.extra.IS_SENSITIVE", true);
                cd.getDescription().setExtras(pb);
            }
            cm.setPrimaryClip(cd);
            toast("Password copied. It leaves the clipboard in 60 seconds.");
            handler.postDelayed(() -> {
                try {
                    ClipData now = cm.getPrimaryClip();
                    if (now != null && now.getItemCount() > 0 && text.contentEquals(String.valueOf(now.getItemAt(0).coerceToText(this)))
                            && Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                } catch (Throwable ignored) { }
            }, 60000);
        } catch (Throwable e) { toast("Could not copy"); }
    }

    /** Add (old == null) or change a saved login. A wrong value keeps the box open. */
    private void editPass(final Pass.Entry old) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText eSite = Ui.wrap(new EditText(this), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        eSite.setHint("Website, like example.com");
        final EditText eUser = Ui.wrap(new EditText(this), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        eUser.setHint("User name / e-mail / ID");
        final EditText ePass = new EditText(this);
        ePass.setHint("Password");
        ePass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final android.widget.CheckBox show = new android.widget.CheckBox(this);
        show.setText("Show password");
        show.setOnCheckedChangeListener((b, on) -> {
            ePass.setInputType(InputType.TYPE_CLASS_TEXT | (on ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            ePass.setSelection(ePass.getText().length());
        });
        if (old != null) { eSite.setText(old.host); eUser.setText(old.user); ePass.setText(old.pass); }
        else if (cur != null && web != null && web.getUrl() != null) eSite.setText(Pass.hostKey(web.getUrl()));
        box.addView(eSite);
        box.addView(eUser);
        box.addView(ePass);
        box.addView(show);
        final AlertDialog dlg = new Dlg(this).setTitle(old == null ? "Add a password" : "Change the password")
                .setView(Ui.scroll(this, box)).setPositiveButton("Save", null)
                .setNegativeButton("Cancel", (dd, w) -> showPassList()).create();
        secure(dlg);
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String h = Pass.hostKey(eSite.getText().toString());
            String u = eUser.getText().toString().trim();
            String p = ePass.getText().toString();
            if (h.isEmpty() || (h.indexOf('.') < 0 && !h.equals("localhost"))) { toast("Type the website, like example.com"); return; }
            if (p.isEmpty()) { toast("Type the password"); return; }
            Pass.Data d = Pass.load(this);
            if (d == null) { toast("Saved passwords cannot be read."); return; }
            Pass.Entry e = null;
            if (old != null) for (Pass.Entry x : d.list) if (x.id.equals(old.id)) { e = x; break; }
            Pass.Entry same = Pass.find(d, h, u);
            if (e == null) e = same;
            else if (same != null && same != e) d.list.remove(same);   // the edited one replaces another with the same site + user
            if (e == null) { e = new Pass.Entry(); e.id = Pass.newId(); d.list.add(e); }
            e.host = h; e.user = u; e.pass = p; e.url = "https://" + h; e.t = System.currentTimeMillis();
            Pass.sort(d);
            if (Pass.save(this, d)) { dlg.dismiss(); toast("Saved (encrypted)."); showPassList(); }
            else toast("Could not save on this phone.");
        });
    }

    private void showNeverList(final Pass.Data d) {
        if (d.never.isEmpty()) { toast("No site is on the \"never save\" list."); showPassList(); return; }
        final String[] labels = d.never.toArray(new String[0]);
        new Dlg(this).setTitle("Tap a site to offer saving there again").setItems(labels, (dd, w) -> {
            d.never.remove(labels[w]);
            Pass.save(this, d);
            showPassList();
        }).setNegativeButton("Back", (dd, w) -> showPassList()).show();
    }

    // ---------- backup and restore of the passwords ----------

    private void showPassBackup() {
        final String[] items = {
                "Save backup file: plain, readable (CSV)",
                "Save backup file: encrypted with a backup password",
                "Restore from a backup file...",
                "Backup password (optional): " + (Pass.hasBackupPw(this) ? "set (tap to change)" : "not set"),
                "Put passwords in Make APK / full backups: " + (Pass.inZip(this) ? "ON" : "OFF"),
                "Delete ALL saved passwords..."
        };
        new Dlg(this).screen("passbackup", this::showPassBackup).setTitle("Backup of the passwords").setItems(items, (dd, w) -> {
            if (w == 0) passBackupPlain();
            else if (w == 1) passBackupEncrypted();
            else if (w == 2) askPassRestoreFile();
            else if (w == 3) askBackupPw(this::showPassBackup);
            else if (w == 4) { Pass.setInZip(this, !Pass.inZip(this)); showPassBackup(); }
            else new Dlg(this).setTitle("Delete ALL saved passwords?")
                    .setMessage("This cannot be undone. Make a backup file first if you may need them.")
                    .setPositiveButton("Delete all", (d2, k) -> {
                        Pass.Data cur2 = Pass.load(this);
                        Pass.wipe(this);
                        if (cur2 != null && !cur2.never.isEmpty()) { Pass.Data keep = new Pass.Data(); keep.never.addAll(cur2.never); Pass.save(this, keep); }
                        Toast.makeText(this, "Saved passwords deleted.", Toast.LENGTH_SHORT).show();
                    }).setNegativeButton("Cancel", null).show();
        }).setNegativeButton("Back", (dd, w) -> showPassList()).show();
    }

    /** An optional password that locks backup files (and the passwords inside Make APK / full backups). Without it they are plain CSV. */
    private void askBackupPw(final Runnable then) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView info = new TextView(this);
        info.setText("Optional. With a backup password, encrypted backup files (and the passwords inside Make APK / full backups) can only be opened "
                + "with it. Without one, backups are plain readable files. If you set one, keep it somewhere safe: nobody can recover it.");
        info.setTextSize(13);
        box.addView(info);
        final EditText a = secretBox(box, "Backup password");
        final EditText b = secretBox(box, "Type it again");
        AlertDialog.Builder bd = new Dlg(this).setTitle(Pass.hasBackupPw(this) ? "Change the backup password" : "Set a backup password")
                .setView(Ui.scroll(this, box)).setPositiveButton("Save", null).setNegativeButton("Cancel", null);
        if (Pass.hasBackupPw(this)) bd.setNeutralButton("Remove it", (dd, w) -> {
            Pass.clearBackupPw(this);
            toast("Backup password removed. Backups inside Make APK / full backups are now plain.");
            if (then != null) then.run();
        });
        final AlertDialog dlg = bd.create();
        secure(dlg);
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String x = a.getText().toString();
            if (x.isEmpty()) { toast("Type a password, or press Cancel to use none."); return; }
            if (!x.equals(b.getText().toString())) { toast("The two do not match."); return; }
            if (!Pass.setBackupPw(this, x)) { toast("Could not keep the backup password on this phone."); return; }
            dlg.dismiss();
            toast("Backup password set.");
            if (then != null) then.run();
        });
    }

    private EditText secretBox(LinearLayout box, String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(e);
        return e;
    }

    private String passBackupName(String ext) {
        return "AB-passwords-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date()) + ext;
    }

    /** Plain CSV: no password at all. Anyone who opens the file can read the passwords (other browsers can import it too). */
    private void passBackupPlain() {
        final Pass.Data d = Pass.load(this);
        if (d == null || d.list.isEmpty()) { toast("No password is saved yet."); return; }
        new Thread(() -> {
            try {
                byte[] b = Pass.toCsv(d).getBytes(StandardCharsets.UTF_8);
                saveBytes(b, "text/csv", passBackupName(".csv"), DL_NORMAL);   // toast: Saved to Downloads: <name>
            } catch (Throwable e) {
                Dbg.d("password backup failed: " + e.getClass().getSimpleName());
                toast("Backup failed");
            }
        }, "ar-pwbackup").start();
    }

    private void passBackupEncrypted() {
        if (Pass.count(this) == 0) { toast("No password is saved yet."); return; }
        if (!Pass.hasBackupPw(this)) { askBackupPw(this::passBackupEncrypted); return; }
        final String pw = Pass.getBackupPw(this);
        final Pass.Data d = Pass.load(this);
        if (pw == null || d == null) { toast("The backup password or the passwords cannot be read. Set the backup password again."); askBackupPw(this::passBackupEncrypted); return; }
        toast("Making the backup file...");
        new Thread(() -> {
            try {
                byte[] b = Pass.exportBytes(d, pw);
                saveBytes(b, "application/octet-stream", passBackupName(Pass.EXT), DL_NORMAL);
            } catch (Throwable e) {
                Dbg.d("password backup failed: " + e.getClass().getSimpleName());
                toast("Backup failed");
            }
        }, "ar-pwbackup").start();
    }

    private void askPassRestoreFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, REQ_PWRESTORE); }
        catch (Exception e) { Toast.makeText(this, "No file picker found.", Toast.LENGTH_LONG).show(); }
    }

    private void readPassFile(final Uri u) {
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(u)) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 8 * 1024 * 1024) throw new java.io.IOException("too big"); }
                final byte[] b = bo.toByteArray();
                runOnUiThread(() -> handlePassFile(b, null));
            } catch (Throwable e) { toast("Could not read that file"); }
        }, "ar-pwread").start();
    }

    /** Plain CSV / JSON: restored at once. Encrypted .abpw: asks for the backup password. fromFile != null = staged by a restored backup. */
    private void handlePassFile(final byte[] b, final File fromFile) {
        if (Pass.isEncrypted(b)) { pwPendingOpen = true; askPassFilePassword(b, fromFile); return; }
        new Thread(() -> {
            Pass.Data got = null;
            String err = null;
            try { got = Pass.fromPlain(b); }
            catch (IllegalArgumentException e) { err = e.getMessage(); }
            catch (Throwable e) { err = "Could not read that file."; }
            final Pass.Data g = got;
            final String er = err;
            runOnUiThread(() -> {
                if (g == null) {
                    Toast.makeText(this, er, Toast.LENGTH_LONG).show();
                    pwPendingOpen = false;
                    if (fromFile != null) fromFile.delete();   // a staged file that cannot be read would ask again at every start
                    return;
                }
                applyRestore(g, fromFile);
            });
        }, "ar-pwplain").start();
    }

    /** Adds what is missing, updates a password only if the backup's is newer, deletes nothing. UI thread. */
    private boolean applyRestore(Pass.Data got, File fromFile) {
        Pass.Data have = Pass.load(this);
        if (have == null) { Pass.wipe(this); have = new Pass.Data(); }   // the old key is gone: start clean
        int ch = Pass.merge(have, got);
        Pass.sort(have);
        if (!Pass.save(this, have)) { Toast.makeText(this, "Could not save the passwords on this phone.", Toast.LENGTH_LONG).show(); return false; }
        if (fromFile != null) fromFile.delete();
        pwPendingOpen = false;
        Dbg.d("passwords restored: " + ch + " added/updated of " + got.list.size());
        Toast.makeText(this, "Passwords restored: " + ch + " added or updated (" + got.list.size() + " in the file).", Toast.LENGTH_LONG).show();
        return true;
    }

    /** Encrypted backup: asks for the backup password. */
    private void askPassFilePassword(final byte[] b, final File fromFile) {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView info = new TextView(this);
        info.setText("This backup is encrypted. Type the backup password that was set when it was made.");
        info.setTextSize(13);
        box.addView(info);
        final EditText a = secretBox(box, "Backup password");
        AlertDialog.Builder bd = new Dlg(this).setTitle("Restore passwords").setView(Ui.scroll(this, box))
                .setPositiveButton("Restore", null)
                .setNegativeButton(fromFile != null ? "Later" : "Cancel", (dd, w) -> pwPendingOpen = false)
                .setOnCancelListener(dd -> pwPendingOpen = false);
        if (fromFile != null) bd.setNeutralButton("Discard", (dd, w) -> {
            pwPendingOpen = false;
            fromFile.delete();
            toast("The passwords of that backup were discarded.");
        });
        final AlertDialog dlg = bd.create();
        secure(dlg);
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final String pw = a.getText().toString();
            if (pw.isEmpty()) { toast("Type the backup password."); return; }
            final AlertDialog wait = new Dlg(this).setTitle("Restore passwords").setMessage("Please wait...").setCancelable(false).show();
            new Thread(() -> {
                Pass.Data in = null;
                String err = null;
                try { in = Pass.importBytes(b, pw); }
                catch (IllegalArgumentException e) { err = e.getMessage(); }
                catch (Throwable e) { err = "Wrong backup password (or the file is damaged)."; }
                final Pass.Data got = in;
                final String er = err;
                runOnUiThread(() -> {
                    try { wait.dismiss(); } catch (Exception ignored) { }
                    if (got == null) { Toast.makeText(this, er, Toast.LENGTH_LONG).show(); return; }
                    if (applyRestore(got, fromFile)) dlg.dismiss();
                });
            }, "ar-pwrestore").start();
        });
    }

    /** At app start: passwords that came with a restored backup / a clone. Plain ones are restored at once; encrypted ones wait for their password. */
    private void checkPendingPasswords() {
        if (destroying || locked || pwPendingOpen || !inForeground) return;
        File f = Pass.pendingCsv(this);
        if (!f.exists()) f = Pass.pendingFile(this);
        if (!f.exists()) return;
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            pwPendingOpen = true;
            handlePassFile(bo.toByteArray(), f);
        } catch (Throwable e) { Dbg.d("pending passwords unreadable: " + e.getClass().getSimpleName()); f.delete(); pwPendingOpen = false; }
    }

    /** Receives blob: files read by JavaScript and saves them to Downloads. */
    private class Bridge {
        private final Store.Tab owner;
        Bridge() { owner = null; }
        Bridge(Store.Tab t) { owner = t; }

        /** Live settings for the pop-up observer in the page. */
        @JavascriptInterface
        public String lcfg() {
            try {
                org.json.JSONObject o = new org.json.JSONObject().put("mode", store.limitMode);
                org.json.JSONArray any = new org.json.JSONArray(), also = new org.json.JSONArray(), not = new org.json.JSONArray();
                org.json.JSONArray r = new org.json.JSONArray(store.limitRules);
                for (int i = 0; i < r.length(); i++) {
                    org.json.JSONObject x = r.getJSONObject(i);
                    int k = x.optInt("k", 0);
                    (k == 1 ? also : k == 2 ? not : any).put(x.optString("t", ""));
                }
                return o.put("any", any).put("also", also).put("not", not).toString();
            } catch (Throwable e) { return "{\"mode\":1}"; }
        }

        /** The Claude page saw limit text (pop-up) right now. */
        @JavascriptInterface
        public void limit(String s) {
            if (s == null || s.length() < 5 || store.limitMode == 1) return;   // 1 = page text only: pop-up ignored
            final String txt = s.length() > 400 ? s.substring(0, 400) : s;
            runOnUiThread(() -> {
                final Store.Tab t = cur;
                if (t == null || web == null || !inForeground || (owner != null && owner != t)) return;
                Dbg.d("limit pop-up seen instantly: " + txt);
                applyLimit(t, txt);
            });
        }

        /** The page called window.print(). */
        @JavascriptInterface
        public void print() {
            final Store.Tab t = owner;
            runOnUiThread(() -> { if (t != null && t == cur && web != null && inForeground) printNow(); });
        }

        /** The page called print() on a window it opened itself (and probably closes that window right after). */
        @JavascriptInterface
        public void popPrint() {
            popPrintAt = SystemClock.elapsedRealtime();   // set at once: the page's next line (close) must already see it
            runOnUiThread(() -> handler.postDelayed(MainActivity.this::printPopupNow, 700));
        }

        /** A login form was submitted in the top page. Only this write-only call exists: nothing saved can be read from a page. */
        @JavascriptInterface
        public void pwSubmit(String user, String pass) {
            if (pass == null || pass.isEmpty() || pass.length() > 500) return;
            final String u = user == null ? "" : (user.length() > 200 ? user.substring(0, 200) : user);
            final String p = pass;
            final Store.Tab t = owner;
            runOnUiThread(() -> onLoginSeen(t, u, p));
        }

        /** A login box got the focus in the top page. */
        @JavascriptInterface
        public void pwField(String kind) {
            final Store.Tab t = owner;
            runOnUiThread(() -> onLoginField(t));
        }

        /** The Claude page sent a chat message (accepted by the server). */
        @JavascriptInterface
        public void sent() {
            final Store.Tab t = owner;
            if (t == null) return;
            runOnUiThread(() -> noteSent(t, "page"));
        }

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

        // ---- download through the page (build L2c): the page calls these while it fetches a file for the download manager ----
        // [id] is a secret random token made by the manager for this one transfer; a call with any other id does nothing.

        @JavascriptInterface
        public boolean bigStart(String id, int status, String len, String type, String disp) {
            DmCore.PageSink s = DmCore.PageSink.find(id);
            if (s == null) return false;
            long n = -1;
            try { n = Long.parseLong(len); } catch (Throwable ignored) { }
            return s.start(status, n, type, disp);
        }

        @JavascriptInterface
        public boolean bigChunk(String id, String b64) {
            DmCore.PageSink s = DmCore.PageSink.find(id);
            if (s == null || b64 == null) return false;
            try {
                return s.push(Base64.decode(b64, Base64.DEFAULT));
            } catch (Throwable e) {
                s.finish("the page sent a broken piece");
                return false;
            }
        }

        @JavascriptInterface
        public void bigEnd(String id, String err) {
            DmCore.PageSink s = DmCore.PageSink.find(id);
            if (s != null) s.finish(err);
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
                savePageFile(bytes, mime, name, saveMode);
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

    static String sniffExt(byte[] b) {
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
        name = dlRename(name);   // Settings > Download file names
        Dbg.d("download " + Dbg.url(url) + " page-name=" + hint + " mime=" + mime + " -> " + name);
        final String fm = mime;
        final String nm0 = name;
        final Runnable asNew = () -> chooseMode(nm0, (mode, nm) -> startDownload(url, agent, fm, finalName(nm, fm, null), mode));
        try {   // download manager, smart resume: a link for an unfinished file continues that file
            // (not for a LOCAL session while the helper runs: its downloads go through the helper, see startDownload; the manager cannot use it)
            if ((url.startsWith("http://") || url.startsWith("https://")) && Dm.get(this).enabled()
                    && !(cur != null && cur.local && Local.ready())
                    && dm().offerRefresh(this, url, agent, nm0, fm, web != null && web.getUrl() != null ? web.getUrl() : "", asNew)) return;
        } catch (Throwable e) { Dbg.d("dm offerRefresh failed: " + e); }
        asNew.run();
    }

    // ---- Settings > Download file names (the naming itself is in DlName.java) ----
    private static final String[] DL_PRESET_TPL = {
            "", "_{rev}_{original}", "_{rev}_{date}_{time}_{original}", "{date}_{time}_{original}", "{compact}_{original}",
            "{date}_{original}", "_{original}", "{session}_{date}_{time}_{original}", "{site}_{date}_{time}_{original}",
            "{original}_{date}_{time}", "{type}_{rev}_{original}", "_{rev4}_{original}"};
    private static final String[] DL_PRESET_NAME = {
            "Original name (off)", "Newest first in A-Z (recommended)", "Newest first in A-Z + readable date",
            "Date and time first (oldest first in A-Z)", "Compact date first", "Date only first", "Just a _ in front",
            "Session name + date", "Website + date", "Date at the end", "File type, then newest first",
            "Newest first, short 4-digit number"};

    /** What {session}, {sinfo}, {title}, {site}, {host} and {url} stand for. With sample=true (Settings preview) a missing page gets sample text. */
    private DlName.Ctx dlCtx(boolean sample) {
        DlName.Ctx c = new DlName.Ctx();
        Store.Tab t = cur != null ? cur : store.byId(store.lastId);   // no page open (Settings, session list): the session you used last
        if (t != null) {
            c.session = t.name == null ? "" : t.name;
            c.info = t.info == null ? "" : t.info;
        }
        boolean page = false;
        try {
            WebView v = popup != null ? popup : web;
            if (v != null) {
                String ti = v.getTitle();
                c.title = ti == null ? "" : ti;
                String u = v.getUrl();
                if (u != null) {
                    page = true;
                    c.url = u;
                    String h = Uri.parse(u).getHost();
                    if (h != null) { c.host = h; c.site = h.startsWith("www.") ? h.substring(4) : h; }
                }
            }
        } catch (Throwable ignored) { }
        if (sample && !page) { c.title = "Page title"; c.site = "claude.ai"; c.host = "www.claude.ai"; c.url = "https://claude.ai/chat/abc123"; }
        c.count = store.dlCount + 1;
        return c;
    }

    /** Applies the "Download file names" settings to a name that has its extension. Does nothing when they are off. */
    private String dlRename(String name) {
        try {
            DlName.Opts o = store.dlOpts();
            if (!o.active()) return name;
            String r = DlName.build(name, o, dlCtx(false));
            if (o.usesCounter()) { store.dlCount++; store.save(); }
            return r;
        } catch (Throwable e) { Dbg.d("download name failed " + e); return name; }
    }

    private String dlExample(DlName.Opts o) {
        try { return DlName.build("report.pdf", o, dlCtx(true)); } catch (Throwable e) { return "?"; }
    }

    private String dlSummary() {
        DlName.Opts o = store.dlOpts();
        return o.active() ? "report.pdf \u2192 " + dlExample(o) : "off (original names)";
    }

    private void showDlPresets() {
        String[] labels = new String[DL_PRESET_TPL.length];
        int sel = -1;
        for (int i = 0; i < labels.length; i++) {
            DlName.Opts t = store.dlOpts();
            t.tpl = DL_PRESET_TPL[i];
            labels[i] = DL_PRESET_NAME[i] + "\n" + dlExample(t);
            if (DL_PRESET_TPL[i].equals(store.dlTpl)) sel = i;
        }
        new Dlg(this).setTitle("Ready-made patterns").setSingleChoiceItems(labels, sel, (d, k) -> {
            store.dlTpl = DL_PRESET_TPL[k];
            store.save();
            d.dismiss();
            showDlNames();
        }).setNegativeButton("Cancel", (d, k) -> showDlNames()).show();
    }

    private void showDlNames() {
        final String[] items = {
                "Example:  report.pdf \u2192 " + dlExample(store.dlOpts()) + "\n(tap to see every placeholder)",
                "Ready-made patterns...",
                "My own pattern:\n" + (store.dlTpl.isEmpty() ? "(empty = original name)" : store.dlTpl),
                "Spaces: " + DlName.SPACE_LABELS[store.dlSpace],
                "Letters: " + DlName.CASE_LABELS[store.dlCase],
                "Replace emoji / odd characters with _: " + (store.dlClean ? "ON" : "OFF"),
                "Longest name: " + (store.dlMax == 0 ? "no limit" : store.dlMax + " characters"),
                "Reset: keep the original names"
        };
        new Dlg(this).screen("dlnames", this::showDlNames).setTitle("Download file names").setItems(items, (d, w) -> {
            if (w == 0) new Dlg(this).setTitle("Placeholders").setMessage(DlName.HELP)
                    .setPositiveButton("OK", (d2, k) -> showDlNames()).show();
            else if (w == 1) showDlPresets();
            else if (w == 2) askText("Pattern, for example _{rev}_{original}", store.dlTpl, s -> {
                store.dlTpl = s;
                store.save();
                showDlNames();
            });
            else if (w == 3) new Dlg(this).setTitle("Spaces")
                    .setSingleChoiceItems(DlName.SPACE_LABELS, store.dlSpace, (d2, k) -> {
                        store.dlSpace = k; store.save(); d2.dismiss(); showDlNames();
                    }).setNegativeButton("Cancel", (d2, k) -> showDlNames()).show();
            else if (w == 4) new Dlg(this).setTitle("Letters")
                    .setSingleChoiceItems(DlName.CASE_LABELS, store.dlCase, (d2, k) -> {
                        store.dlCase = k; store.save(); d2.dismiss(); showDlNames();
                    }).setNegativeButton("Cancel", (d2, k) -> showDlNames()).show();
            else if (w == 5) {
                store.dlClean = !store.dlClean;
                store.save();
                showDlNames();
            }
            else if (w == 6) {
                String[] ml = new String[DlName.MAX_VALUES.length];
                int sel = -1;
                for (int i = 0; i < ml.length; i++) {
                    ml[i] = DlName.MAX_VALUES[i] == 0 ? "no limit" : DlName.MAX_VALUES[i] + " characters";
                    if (DlName.MAX_VALUES[i] == store.dlMax) sel = i;
                }
                new Dlg(this).setTitle("Longest name (before the dot)")
                        .setSingleChoiceItems(ml, sel, (d2, k) -> {
                            store.dlMax = DlName.MAX_VALUES[k]; store.save(); d2.dismiss(); showDlNames();
                        }).setNegativeButton("Cancel", (d2, k) -> showDlNames()).show();
            }
            else {
                store.dlTpl = ""; store.dlSpace = 0; store.dlCase = 0; store.dlMax = 0; store.dlClean = false;
                store.save();
                Toast.makeText(this, "Download names: original names", Toast.LENGTH_SHORT).show();
                showDlNames();
            }
        }).setNegativeButton("Close", null).show();
    }

    /** Replace / normal / rename / send to another app: asks, or uses the mode chosen in Settings. */
    private void chooseMode(final String name, final ModeCb cb) {
        int m = store.dlMode;
        if (m == DL_RENAME) { askText("Save as", name, s -> { if (!s.isEmpty()) cb.go(DL_NORMAL, s); }); return; }
        if (m != DL_ASK) { cb.go(m, name); return; }
        String[] items = {"Replace if same name", "Download normally (keep both)", "Rename...", "Send to another app"};
        new Dlg(this).setTitle(name).setItems(items, (d, w) -> {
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
            new Thread(() -> savePageFile(pre, mime, name, mode)).start();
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
            Dbg.d("download path: " + (url.startsWith("blob:") ? "page file (blob)" : url.startsWith("data:") ? "page file (data)"
                    : mode == DL_SHARE ? "send to another app" : cur != null && cur.local && Local.ready() ? "local helper"
                    : Dm.get(this).enabled() ? "download manager" : "Android's downloader"));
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
                savePageFile(bytes, mime, name, mode);
            } else if (mode == DL_SHARE) {
                fetchAndShare(url, agent, mime, name, cookies != null ? cookies.getCookie(url) : null);
            } else {
                if (cur != null && cur.local && Local.ready()) { localDownload(url, agent, mime, name, mode, cookies != null ? cookies.getCookie(url) : null); return; }
                if ((url.startsWith("http://") || url.startsWith("https://")) && Dm.get(this).enabled()) {   // download manager (Dm.java)
                    try {
                        Dm d = dm();
                        if (d.firstTime()) askNotif();
                        d.addFromPage(this, url, agent, mime, name, mode, web != null && web.getUrl() != null ? web.getUrl() : "", cur != null ? cur.id : "");
                        return;
                    } catch (Throwable e) {
                        Dbg.d("download manager failed, using Android's: " + e);
                        toast("Download manager failed (" + e.getClass().getSimpleName() + "), using Android's downloader");
                    }
                }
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
        final boolean loc = cur != null && cur.local;
        new Thread(() -> {
            try {
                HttpURLConnection c = Local.open(new URL(url), loc);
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

    private void saveBytes(byte[] bytes, String mime, String name, int mode) { saveBytesAt(bytes, mime, name, mode); }

    /** A file the page made itself (blob / data): saved like any file, then also listed in the download manager as a finished entry. */
    private void savePageFile(byte[] bytes, String mime, String name, int mode) {
        String where = saveBytesAt(bytes, mime, name, mode);
        if (where == null) return;
        final String fw = where, fn = name == null ? "" : name, fm = mime == null ? "" : mime;
        final long sz = bytes.length;
        final String sid = cur != null ? cur.id : "";
        runOnUiThread(() -> {
            try {
                dm().addSaved(this, fn, fm, sz, fw, sid, web != null && web.getUrl() != null ? web.getUrl() : "");
            } catch (Throwable e) { Dbg.d("dm: listing the page file failed " + e); }
        });
    }

    /** Saves the bytes to Downloads. Returns where they went (a content:// address or a path), or null when nothing was saved. */
    private String saveBytesAt(byte[] bytes, String mime, String name, int mode) {
        name = finalName(name, mime, bytes);
        if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
        if (mode == DL_SHARE) { shareBytes(bytes, mime, name); return null; }
        if (mode == DL_REPLACE) deleteExisting(name);
        String where;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, Dm.storeMime(name, mime));   // matches the extension, so a copy is "Name (1).zip"
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(bytes); }
                where = u.toString();
            } else {
                File f = new File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name);
                if (mode != DL_REPLACE) {
                    int dot = name.lastIndexOf('.');
                    String b0 = dot > 0 ? name.substring(0, dot) : name, e0 = dot > 0 ? name.substring(dot) : "";
                    for (int k = 1; f.exists() && k < 1000; k++) f = new File(f.getParentFile(), b0 + " (" + k + ")" + e0);
                }
                try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
                where = f.getAbsolutePath();
            }
            toast("Saved to Downloads: " + name);
        } catch (Exception e) {
            toast("Save failed");
            return null;
        }
        return where;
    }
}
