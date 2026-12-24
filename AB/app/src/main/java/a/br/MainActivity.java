package a.br;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.*;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends Activity {
    private WebView web;
    private EditText address;
    private ProgressBar progress;
    private TextView status;
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private static class Session {
        final Uri uri; final OutputStream out;
        Session(Uri u, OutputStream o) { uri=u; out=o; }
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this); root.setOrientation(1);
        LinearLayout row=new LinearLayout(this); row.setPadding(6,6,6,2);
        address=new EditText(this); address.setSingleLine(true); address.setTextSize(14);
        address.setHint("Search or enter website address"); address.setImeOptions(EditorInfo.IME_ACTION_GO);
        row.addView(address,new LinearLayout.LayoutParams(0,dp(46),1));
        Button go=btn("Go"); row.addView(go,new LinearLayout.LayoutParams(dp(58),dp(46))); root.addView(row);
        LinearLayout nav=new LinearLayout(this);
        Button back=btn("‹"), forward=btn("›"), reload=btn("↻"), downloads=btn("↓");
        for(Button x:new Button[]{back,forward,reload,downloads}) nav.addView(x,new LinearLayout.LayoutParams(0,dp(40),1));
        root.addView(nav);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); progress.setMax(100); root.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        web=new WebView(this); root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        status=new TextView(this); status.setTextSize(11); status.setPadding(8,3,8,3); status.setText("Ready"); root.addView(status);
        setContentView(root);
        go.setOnClickListener(v->navigate(address.getText().toString()));
        address.setOnEditorActionListener((v,a,e)->{if(a==EditorInfo.IME_ACTION_GO){navigate(address.getText().toString());return true;}return false;});
        back.setOnClickListener(v->{if(web.canGoBack())web.goBack();});
        forward.setOnClickListener(v->{if(web.canGoForward())web.goForward();});
        reload.setOnClickListener(v->web.reload());
        downloads.setOnClickListener(v->{try{startActivity(new android.content.Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));}catch(Exception ex){toast("Files are saved in Downloads");}});
        setupWeb();
        if(b!=null)web.restoreState(b); else web.loadUrl("https://www.google.com/");
    }

    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private Button btn(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setPadding(0,0,0,0);return b;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void navigate(String raw){
        String s=raw==null?"":raw.trim(); if(s.isEmpty())return;
        if(!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")&&!s.startsWith("about:")){
            s=s.contains(".")&&!s.contains(" ")?"https://"+s:"https://www.google.com/search?q="+Uri.encode(s);
        }
        String scheme=Uri.parse(s).getScheme();
        if(!"http".equalsIgnoreCase(scheme)&&!"https".equalsIgnoreCase(scheme)){toast("Only HTTP and HTTPS pages are supported");return;}
        web.loadUrl(s);
    }

    private void setupWeb(){
        WebSettings s=web.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false); s.setSupportMultipleWindows(false);
        if(Build.VERSION.SDK_INT>=26)s.setSafeBrowsingEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView v,int p){progress.setProgress(p);progress.setVisibility(p>=100?View.GONE:View.VISIBLE);}
            @Override public void onReceivedTitle(WebView v,String t){if(t!=null)setTitle(t+" — A B");}
        });
        web.setWebViewClient(new WebViewClient(){
            @Override public void onPageFinished(WebView v,String url){address.setText(url);status.setText("Loaded · Blob downloads enabled");}
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                String scheme=r.getUrl().getScheme();return !("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme));
            }
        });
        web.setDownloadListener((url,ua,cd,mime,len)->httpDownload(url,ua,cd,mime));
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)){
            WebViewCompat.addWebMessageListener(web,"ABBridge",java.util.Collections.singleton("*"),(v,msg,origin,main,reply)->{
                if(origin==null)return;
                String scheme=origin.getScheme();
                boolean webOrigin="https".equalsIgnoreCase(scheme)||"http".equalsIgnoreCase(scheme);
                boolean opaqueSubframe=!main&&"null".equals(origin.toString());
                if(!webOrigin&&!opaqueSubframe)return;
                receive(msg.getData());
            });
                    installBlobHook();
        }else status.setText("Update Android System WebView to enable Blob downloads");
    }

    private void installBlobHook(){
        if(!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))return;
        String js="(function(){if(window.__abHook)return;window.__abHook=true;"+
        "function send(o){if(window.ABBridge)window.ABBridge.postMessage(JSON.stringify(o));}"+
        "async function save(a){var id=Date.now().toString(36)+Math.random().toString(36).slice(2);try{"+
        "var r=await fetch(a.href);if(!r.ok)throw Error('Blob read failed');var b=await r.blob();"+
        "send({type:'start',id:id,name:a.getAttribute('download')||'download',mime:b.type||'application/octet-stream',size:b.size});"+
        "for(var p=0;p<b.size;p+=32768){var z=new Uint8Array(await b.slice(p,Math.min(p+32768,b.size)).arrayBuffer()),q='';"+
        "for(var i=0;i<z.length;i++)q+=String.fromCharCode(z[i]);send({type:'chunk',id:id,data:btoa(q)});await new Promise(ok=>setTimeout(ok,0));}"+
        "send({type:'finish',id:id});}catch(e){send({type:'error',id:id,message:String(e)});}}"+
        "document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a'):null;"+
        "if(a&&a.href&&a.href.indexOf('blob:')===0){e.preventDefault();e.stopImmediatePropagation();save(a);}},true);})();";
        if(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)){
            WebViewCompat.addDocumentStartJavaScript(web,js,java.util.Collections.singleton("*"));
        }else web.evaluateJavascript(js,null);
    }

    private void receive(String raw){
        try{
            JSONObject j=new JSONObject(raw);String type=j.optString("type"),id=j.optString("id");
            if(id.isEmpty()||id.length()>100)return;
            if("start".equals(type)){
                long size=j.optLong("size",-1);if(size<0||size>2L*1024*1024*1024)throw new IllegalArgumentException("File exceeds 2 GB limit");
                String name=safe(j.optString("name","download")),mime=j.optString("mime","application/octet-stream");
                if(mime.length()>150||mime.contains("\n"))mime="application/octet-stream";
                Uri uri=createTarget(name,mime);if(uri==null)throw new IOException("Cannot create download file");OutputStream out="file".equals(uri.getScheme())?new FileOutputStream(new File(uri.getPath())):getContentResolver().openOutputStream(uri,"w");
                if(out==null)throw new IOException("Cannot open destination");sessions.put(id,new Session(uri,out));status.setText("Receiving "+name+"…");
            }else if("chunk".equals(type)){
                Session x=sessions.get(id);if(x==null)return;String data=j.optString("data","");
                if(data.length()>70000)throw new IllegalArgumentException("Chunk too large");
                x.out.write(android.util.Base64.decode(data,android.util.Base64.DEFAULT));
            }else if("finish".equals(type)){
                Session x=sessions.remove(id);if(x==null)return;x.out.flush();x.out.close();
                if(Build.VERSION.SDK_INT>=29){ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.IS_PENDING,0);getContentResolver().update(x.uri,v,null,null);}
                status.setText("Blob download saved");toast("Download saved");
            }else if("error".equals(type))discard(id);
        }catch(Exception e){status.setText("Download error: "+e.getMessage());}
    }

    private Uri createTarget(String name,String mime)throws Exception{
        if(Build.VERSION.SDK_INT>=29){
            ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.DISPLAY_NAME,name);v.put(MediaStore.MediaColumns.MIME_TYPE,mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/A B");v.put(MediaStore.MediaColumns.IS_PENDING,1);
            Uri u=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);if(u==null)throw new IOException("Cannot create file");return u;
        }
        File d=getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);if(d==null)throw new IOException("Storage unavailable");
        if(!d.exists()&&!d.mkdirs())throw new IOException("Cannot create folder");return Uri.fromFile(new File(d,System.currentTimeMillis()+"-"+name));
    }
    private String safe(String n){
        n=(n==null?"download":n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim());
        while(n.startsWith("."))n=n.substring(1);if(n.isEmpty())n="download";return n.length()>150?n.substring(0,150):n;
    }
    private void discard(String id){
        Session x=sessions.remove(id);if(x==null)return;try{x.out.close();}catch(Exception ignored){}
        try{getContentResolver().delete(x.uri,null,null);}catch(Exception ignored){}
    }
    private void httpDownload(String url,String ua,String cd,String mime){
        try{
            DownloadManager.Request r=new DownloadManager.Request(Uri.parse(url));r.setTitle("A B download");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setMimeType(mime==null?"application/octet-stream":mime);if(ua!=null)r.addRequestHeader("User-Agent",ua);
            String c=CookieManager.getInstance().getCookie(url);if(c!=null)r.addRequestHeader("Cookie",c);
            String name=safe(android.webkit.URLUtil.guessFileName(url,cd,mime));
            if(Build.VERSION.SDK_INT>=29)r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,"A-B-"+name);
            else r.setDestinationInExternalFilesDir(this,Environment.DIRECTORY_DOWNLOADS,name);
            ((DownloadManager)getSystemService(DOWNLOAD_SERVICE)).enqueue(r);toast("Download started");
        }catch(Exception e){toast("Download failed: "+e.getMessage());}
    }
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);if(web!=null)web.saveState(b);}
    @Override protected void onDestroy(){for(String id:sessions.keySet())discard(id);if(web!=null){web.stopLoading();web.destroy();web=null;}super.onDestroy();}
}
