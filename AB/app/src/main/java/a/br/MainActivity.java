package a.br;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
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
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.CookieManagerCompat;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends Activity {
    private WebView web;
    private boolean websiteNetworkCallbackRegistered;
    private final ConnectivityManager.NetworkCallback websiteNetworkCallback=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network network){refreshWebsiteSettingsForNetwork();}
        @Override public void onLost(Network network){refreshWebsiteSettingsForNetwork();}
        @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities capabilities){refreshWebsiteSettingsForNetwork();}
        @Override public void onUnavailable(){refreshWebsiteSettingsForNetwork();}
    };
    private EditText address;
    private ProgressBar progress;
    private android.widget.FrameLayout progressContainer;
    private TextView cancelLoadingButton;
    private TextView status;
    private LinearLayout addressRow, nav, toolbar, rootLayout;
    private android.widget.HorizontalScrollView tabScroll;
    private boolean standaloneMode;
    private boolean multiProfileSupported;
    private boolean toolbarBottom;
    private LinearLayout readingControlsOverlay;
    private ImageButton readingScreenButton;
    private TextView readingPlayButton, readingDirectionButton, readingSettingsButton, readingCloseButton;
    private android.widget.SeekBar readingSpeedBar;
    private android.graphics.drawable.GradientDrawable readingControlsBackground;
    private int readingControlsOpacity=ReadingControlsPolicy.DEFAULT_OPACITY;
    private int readingControlsWidthDp=ReadingControlsPolicy.DEFAULT_WIDTH_DP;
    private int readingControlsButtonsPerRow=ReadingControlsPolicy.DEFAULT_BUTTONS_PER_ROW;
    private int readingControlsButtonMask=ReadingControlsPolicy.DEFAULT_BUTTON_MASK;
    private int readingControlsSliderPosition=ReadingControlsPolicy.SLIDER_INLINE;
    private float readingSpeedMin=ReadingControlsPolicy.MIN_SPEED,readingSpeedMax=ReadingControlsPolicy.MAX_SPEED;
    private final java.util.ArrayList<View> readingControlButtons=new java.util.ArrayList<>();
    private int fullScreenMode=0;
    private boolean compactToolbar=false;
    private static final String KEY_FULLSCREEN_MODE="fullscreen_mode";
    private static final String KEY_COMPACT_TOOLBAR="compact_toolbar";
    private static final String KEY_READING_CONTROLS_OPACITY="reading_controls_opacity";
    private static final String KEY_READING_CONTROLS_WIDTH="reading_controls_width_dp";
    private static final String KEY_READING_CONTROLS_BUTTONS_PER_ROW="reading_controls_buttons_per_row";
    private static final String KEY_READING_CONTROLS_BUTTON_MASK="reading_controls_button_mask";
    private static final String KEY_READING_CONTROLS_SLIDER_POSITION="reading_controls_slider_position";
    private static final String KEY_READING_SPEED_MIN="reading_speed_min";
    private static final String KEY_READING_SPEED_MAX="reading_speed_max";
    private LinearLayout mergedRow;
    private Button controlsToggle;
    private boolean buttonsHidden=false;
    private static final int REQUEST_FILE_CHOOSER=7103;
    private android.webkit.ValueCallback<Uri[]> pendingFileCallback;
    private Uri pendingCameraUri;
    private File pendingCameraFile;
    private android.webkit.PermissionRequest pendingWebPermissionRequest;
    private String[] pendingRuntimePermissions;
    private String pendingWebPermissionOrigin, pendingWebPermissionTabId, pendingWebPermissionScope;
    private String[] pendingWebPermissionKinds;
    private android.webkit.GeolocationPermissions.Callback pendingGeoCallback;
    private String pendingGeoOrigin, pendingGeoTabId, pendingGeoScope;
    private static final String SITE_PERMISSION_PREFS="ab_site_permissions";
    private static final String SSL_EXCEPTION_PREFS="ab_ssl_exceptions";
    private static final int REQUEST_WEB_LOCATION_PERMISSION=7105;
    private static final int REQUEST_WEB_MEDIA_PERMISSION=7104;
    private View fullscreenCustomView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private FrameLayout fullscreenContainer;
    private TextView floatingClock;
    private LinearLayout passwordSuggestionsBar, passwordSuggestionsRow;
    private WebView passwordSuggestionWeb;
    private String passwordSuggestionOrigin;
    private org.json.JSONArray passwordSuggestionEntries=new org.json.JSONArray();
    private Button goButton;
    private boolean keyboardVisible;
    private String defaultWebViewUserAgent;
    private androidx.webkit.UserAgentMetadata defaultUserAgentMetadata;
    private boolean userAgentMetadataCaptured;
    private final java.util.ArrayList<String> youtubeNetworkIssues=new java.util.ArrayList<>();
    private final java.util.ArrayDeque<String> browserDiagnostics=new java.util.ArrayDeque<>();
    private static final String KEY_BROWSER_DIAGNOSTICS="browser_diagnostics_200";
    private final android.app.AlertDialog[] menuDialogHolder=new android.app.AlertDialog[1];
    private static final String KEY_TOOL_ORDER="tool_order";
    private final java.util.ArrayList<String> toolOrder=new java.util.ArrayList<>();
    private final android.os.Handler clockHandler=new android.os.Handler();
    private final Runnable clockTick=new Runnable(){@Override public void run(){updateFloatingClock();clockHandler.postDelayed(this,1000);}};
    private int navigationWidthDp=180;
    private int textZoom=100;
    private static final String KEY_TEXT_ZOOM="text_zoom_percent";
    private static final String KEY_CLOCK_VISIBLE="floating_clock_visible";
    private static final String KEY_CLOCK_SHOW_SECONDS="floating_clock_show_seconds";
    private static final String KEY_CLOCK_24_HOUR="floating_clock_24_hour";
    private static final String KEY_CLOCK_12_NO_AM_PM="floating_clock_12_no_am_pm";
    private static final String KEY_LOCAL_TAB_COLOR="local_tab_color";
    private int localTabColor=0xFFB7E3FF;
    private static final String KEY_CLOCK_X="floating_clock_x";
    private static final String KEY_CLOCK_Y="floating_clock_y";
    private static final String KEY_TOGGLE_X="floating_toggle_x";
    private static final String KEY_TOGGLE_Y="floating_toggle_y";
    private static final String KEY_NAV_WIDTH="navigation_width_dp";
    private final android.os.Handler scrollHandler=new android.os.Handler();
    private final Runnable scrollTask=new Runnable(){@Override public void run(){
        Tab t=getSelectedTab();
        if(t!=null&&t.autoScrollEnabled&&!t.autoScrollTouchActive&&t.view!=null){
            float speed=ReadingControlsPolicy.sanitizeSpeed(t.autoScrollSpeed,readingSpeedMin,readingSpeedMax);t.autoScrollSpeed=speed;
            float delta=t.autoScrollReverse?-speed:speed;
            String js="(function(d){function find(e){while(e&&e!==document.body&&e!==document.documentElement){if(e.scrollHeight>e.clientHeight+1){var o=getComputedStyle(e).overflowY;if(o===\u0027auto\u0027||o===\u0027scroll\u0027)return e;}e=e.parentElement;}return null;}var e=find(document.elementFromPoint(innerWidth/2,innerHeight/2))||find(document.activeElement);if(e)e.scrollBy({top:d,left:0,behavior:\u0027auto\u0027});else{var r=document.scrollingElement||document.documentElement||document.body;if(r)r.scrollTop+=d;}})("+delta+");";
            t.view.evaluateJavascript(js,null);scrollHandler.postDelayed(this,40);
        }
    }};
    private Tab getSelectedTab(){return tabs.isEmpty()||selectedTab<0||selectedTab>=tabs.size()?null:tabs.get(selectedTab);}

    private void reloadHelperTabIfNeeded(Tab tab) {
        if (isFinishing() || tab == null || !tab.local || tab.view == null || !VpnTabs.isRoutingActive()) return;
        String url = tab.view.getUrl();
        String host = url == null ? null : Uri.parse(url).getHost();
        if (url == null || url.isEmpty() || url.startsWith("about:") || isHomePageUrl(url)
            || host == null || !VpnTabs.isHostRouted(host) || url.equals(tab.helperReloadedUrl)) return;
        tab.helperReloadedUrl = url;
        recordBrowserEvent(tab.view, "HELPER_ROUTE_READY_RELOAD " + url);
        tab.view.postDelayed(() -> {
            if (!isFinishing() && tab.local && tab.view != null && url.equals(tab.view.getUrl())
                && VpnTabs.isHostRouted(host)) tab.view.reload();
        }, 250L);
    }
    private void updateAutoScrollScheduler(){
        scrollHandler.removeCallbacks(scrollTask);Tab t=getSelectedTab();
        if(t!=null&&t.autoScrollEnabled&&!t.autoScrollTouchActive&&t.view!=null)scrollHandler.post(scrollTask);
    }
    private float lastWebTouchX,lastWebTouchY;
    private WebView lastWebTouchView;
    private void onWebTouchForReadingControls(WebView view,android.view.MotionEvent event){
        Tab t=findTab(view);if(t==null)return;
        if(event.getAction()==android.view.MotionEvent.ACTION_DOWN){
            float scale=Math.max(0.1f,view.getScale()*getResources().getDisplayMetrics().density);
            lastWebTouchX=event.getX()/scale;lastWebTouchY=event.getY()/scale;lastWebTouchView=view;
            t.autoScrollTouchActive=true;if(t==getSelectedTab())scrollHandler.removeCallbacks(scrollTask);
        }else if(event.getAction()==android.view.MotionEvent.ACTION_UP||event.getAction()==android.view.MotionEvent.ACTION_CANCEL){
            t.autoScrollTouchActive=false;if(t==getSelectedTab())updateAutoScrollScheduler();
        }
    }
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private static class Session {
        final Uri uri; final OutputStream out;
        Session(Uri u, OutputStream o) { uri=u; out=o; }
    }

    private android.widget.FrameLayout tabHost;
    private android.widget.LinearLayout tabsRow;
    private final java.util.ArrayList<Tab> tabs = new java.util.ArrayList<>();
    private final java.util.ArrayList<HistoryEntry> history = new java.util.ArrayList<>();
    private final java.util.ArrayList<HistoryEntry> bookmarks = new java.util.ArrayList<>();
    private final java.util.ArrayList<String> bookmarkFolders = new java.util.ArrayList<>();
    private int selectedTab = 0;
    private String lastVpnStatus = "";
    private VpnTabs.Source vpnSource;
    private static final int REQUEST_INSTALL_HELPER = 7102;
    private static final int REQUEST_IMPORT_BOOKMARKS = 7203;
    private static final int REQUEST_EXPORT_BOOKMARKS = 7204;
    private static final int REQUEST_EXPORT_BACKUP = 7205;
    private static final int REQUEST_IMPORT_BACKUP = 7206;
    private boolean suppressPersistState;
    private static final String PREFS = "ab_browser_state";
    private static final String KEY_TABS = "tabs";
    private static final String KEY_SELECTED = "selected";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_BOOKMARKS = "bookmarks";
    private static final String KEY_BLOCKED_RESOURCES = "blocked_resources";
    private static final String KEY_SITE_AD_RULES_PREFIX = "site_ad_rules.";
    private static final String KEY_SAVED_PAGES = "saved_pages";
    private static final String KEY_ORIENTATION = "orientation_mode";
    private final java.util.Set<String> blockedResources=java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private volatile boolean blockedResourcesLoaded;
    private final ConcurrentHashMap<String, java.util.List<String>> siteAdBlockRulesCache = new ConcurrentHashMap<>();
    private static final String KEY_BOOKMARK_FOLDERS = "bookmark_folders";
    private static final String KEY_HOME_COLUMNS = "home_columns";
    private static final String KEY_HOME_ICON_SIZE = "home_icon_size";
    private static final String KEY_HOME_SHOW_LOGO = "home_show_logo";
    private static final String KEY_HOME_SHOW_SEARCH = "home_show_search";
    private static final String KEY_HOME_SHOW_FAVORITES = "home_show_favorites";
    private static final String KEY_HOME_TILE_HEIGHT = "home_tile_height";
    private static final String KEY_HOME_CORNER_RADIUS = "home_corner_radius";
    private static final String KEY_HOME_BORDER_WIDTH = "home_border_width";
    private static final String KEY_HOME_BORDER_OPACITY = "home_border_opacity";
    private static final String KEY_HOME_ICON_STYLE = "home_icon_style";
    private static final String KEY_HOME_ICON_COLOR = "home_icon_color";
    private static final String KEY_HOME_BACKGROUND_COLOR = "home_background_color";
    private static final String KEY_HOME_BACKGROUND_URL = "home_background_url";
    private static final String KEY_HOME_LOGO_TEXT = "home_logo_text";
    private static final String HOME_URL = "about:home";
    private int homeColumns=4, homeIconSizeDp=48, homeTileHeightDp=112, homeCornerRadiusDp=14, homeBorderWidthDp=1, homeBorderOpacity=55;
    private boolean homeShowLogo=true, homeShowSearch=true, homeShowFavorites=true;
    private int orientationMode=0;
    private android.speech.tts.TextToSpeech textToSpeech;
    private boolean textToSpeechReady=false,readAloudPlaying=false,readAloudPendingStart=false;
    private String readAloudText="";
    private java.util.ArrayList<String> readAloudChunks=new java.util.ArrayList<>();
    private int readAloudChunkIndex=0;
    private float readAloudRate=1.0f,readAloudPitch=1.0f;
    private TextView readAloudStatus;
    private Button readAloudPlayButton;
    private String homeIconStyle="rounded", homeIconColor="#E8EEF4", homeBackgroundColor="#F4F6F8", homeBackgroundUrl="", homeLogoText="A B Browser";
    private static final String KEY_TOOLBAR_BOTTOM = "toolbar_bottom";
    private static final int MAX_TABS = 20;
    private static final int MAX_HISTORY = 300;

    private static class Tab {
        WebView view;
        String id = java.util.UUID.randomUUID().toString();
        boolean local;
        String helperReloadedUrl = "";
        boolean sharedSession = true; // old tabs keep the existing Default profile
        String url = "https://www.google.com/";
        String title = "New tab";
        int scrollY;
        boolean restoreScroll;
        boolean readingControlsVisible, autoScrollEnabled, autoScrollReverse, keepScreenOn, autoScrollTouchActive;
        boolean loadImages=true, nightMode;
        float autoScrollSpeed=ReadingControlsPolicy.DEFAULT_SPEED;
        int readingControlsX=-1, readingControlsY=-1;
        Tab(WebView v) { view = v; }
    }
    private static class HistoryEntry {
        String url, title, folder="", iconUrl="";
        long time;
        HistoryEntry(String u, String t, long when) { this(u,t,when,"",""); }
        HistoryEntry(String u, String t, long when, String f) { this(u,t,when,f,""); }
        HistoryEntry(String u, String t, long when, String f, String icon) {
            url=u; title=t; time=when; folder=f==null?"":f; iconUrl=icon==null?"":icon;
        }
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        loadBlockedResources();
        loadBrowserDiagnostics();
        multiProfileSupported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        standaloneMode = getIntent().getBooleanExtra("ab_pwa_standalone", false);
        toolbarBottom = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_TOOLBAR_BOTTOM, false);
        fullScreenMode=getSharedPreferences(PREFS,MODE_PRIVATE).getInt(KEY_FULLSCREEN_MODE,0);
        if(fullScreenMode==1||fullScreenMode==2||fullScreenMode==3||fullScreenMode<0||fullScreenMode>4)fullScreenMode=0;
        buttonsHidden=(fullScreenMode==4);
        compactToolbar=getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(KEY_COMPACT_TOOLBAR,false);
        navigationWidthDp=getSharedPreferences(PREFS,MODE_PRIVATE).getInt(KEY_NAV_WIDTH,180);
        localTabColor=getSharedPreferences(PREFS,MODE_PRIVATE).getInt(KEY_LOCAL_TAB_COLOR,0xFFB7E3FF);
        textZoom=getSharedPreferences(PREFS,MODE_PRIVATE).getInt(KEY_TEXT_ZOOM,100);
        android.content.SharedPreferences homePrefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        readingControlsOpacity=ReadingControlsPolicy.sanitizeOpacity(homePrefs.getInt(KEY_READING_CONTROLS_OPACITY,ReadingControlsPolicy.DEFAULT_OPACITY));
        readingControlsWidthDp=ReadingControlsPolicy.sanitizeWidth(homePrefs.getInt(KEY_READING_CONTROLS_WIDTH,ReadingControlsPolicy.DEFAULT_WIDTH_DP));
        readingControlsButtonsPerRow=ReadingControlsPolicy.sanitizeButtonsPerRow(homePrefs.getInt(KEY_READING_CONTROLS_BUTTONS_PER_ROW,ReadingControlsPolicy.DEFAULT_BUTTONS_PER_ROW));
        readingControlsButtonMask=ReadingControlsPolicy.sanitizeButtonMask(homePrefs.getInt(KEY_READING_CONTROLS_BUTTON_MASK,ReadingControlsPolicy.DEFAULT_BUTTON_MASK));
        readingControlsSliderPosition=ReadingControlsPolicy.sanitizeSliderPosition(homePrefs.getInt(KEY_READING_CONTROLS_SLIDER_POSITION,ReadingControlsPolicy.SLIDER_INLINE));
        readingSpeedMin=homePrefs.getFloat(KEY_READING_SPEED_MIN,ReadingControlsPolicy.MIN_SPEED);
        readingSpeedMax=homePrefs.getFloat(KEY_READING_SPEED_MAX,ReadingControlsPolicy.MAX_SPEED);
        float[] readingSpeedRange=ReadingControlsPolicy.sanitizeSpeedRange(readingSpeedMin,readingSpeedMax);readingSpeedMin=readingSpeedRange[0];readingSpeedMax=readingSpeedRange[1];
        loadToolOrder();
        homeColumns=homePrefs.getInt(KEY_HOME_COLUMNS,4);
        homeIconSizeDp=homePrefs.getInt(KEY_HOME_ICON_SIZE,48);
        homeShowLogo=homePrefs.getBoolean(KEY_HOME_SHOW_LOGO,true);
        homeShowSearch=homePrefs.getBoolean(KEY_HOME_SHOW_SEARCH,true);
        homeShowFavorites=homePrefs.getBoolean(KEY_HOME_SHOW_FAVORITES,true);
        homeTileHeightDp=homePrefs.getInt(KEY_HOME_TILE_HEIGHT,112);
        homeCornerRadiusDp=homePrefs.getInt(KEY_HOME_CORNER_RADIUS,14);
        homeBorderWidthDp=homePrefs.getInt(KEY_HOME_BORDER_WIDTH,1);
        homeBorderOpacity=homePrefs.getInt(KEY_HOME_BORDER_OPACITY,55);
        homeIconStyle=homePrefs.getString(KEY_HOME_ICON_STYLE,"rounded");
        homeIconColor=normalizeHomeColor(homePrefs.getString(KEY_HOME_ICON_COLOR,"#E8EEF4"),"#E8EEF4");
        homeBackgroundColor=normalizeHomeColor(homePrefs.getString(KEY_HOME_BACKGROUND_COLOR,"#F4F6F8"),"#F4F6F8");
        homeBackgroundUrl=normalizeHomeBackgroundUrl(homePrefs.getString(KEY_HOME_BACKGROUND_URL,""));
        homeLogoText=homePrefs.getString(KEY_HOME_LOGO_TEXT,"A B Browser");
        orientationMode=Math.max(0,Math.min(2,homePrefs.getInt(KEY_ORIENTATION,0)));
        if(orientationMode==1)setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        else if(orientationMode==2)setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        buildLayout();
        if (standaloneMode) {
            addressRow.setVisibility(View.GONE);
            tabScroll.setVisibility(View.GONE);
            nav.setVisibility(View.GONE);
            progress.setVisibility(View.GONE);
            progressContainer.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
            String pwaUrl = getIntent().getStringExtra("ab_pwa_url");
            String pwaTitle = getIntent().getStringExtra("ab_pwa_title");
            if (pwaTitle != null) setTitle(pwaTitle);
            if (pwaUrl == null || !(pwaUrl.startsWith("https://") || pwaUrl.startsWith("http://")))
                pwaUrl = "https://www.google.com/";
            createTab(pwaUrl, true);
            return;
        }
        loadSavedState();
        if (tabs.isEmpty()) createTab(HOME_URL, true);
        else {
            selectedTab=Math.max(0,Math.min(selectedTab,tabs.size()-1));
            // Restore only the previously selected tab. Other tabs stay saved and
            // create their WebViews only when the user switches to them.
            showSelectedTab();
        }
        vpnSource = new VpnTabs.Source() {
            @Override public VpnTabs.Snapshot snapshot() { return buildVpnSnapshot(); }
            @Override public void onHelperStatus(String message) {
                if (!message.equals(lastVpnStatus) && !isFinishing()) {
                    lastVpnStatus = message;
                    refreshTabs();
                }
            }
            @Override public void onHelperRouteReady() {
                if (!isFinishing()) reloadHelperTabIfNeeded(getSelectedTab());
            }
        };
        VpnTabs.init(this, vpnSource);
        for (Tab t : tabs) VpnTabs.learn(t.id, Uri.parse(t.url).getHost());
        VpnTabs.sync();
        String incomingUrl = getIncomingWebUrl(getIntent());
        if (incomingUrl != null) createTab(incomingUrl, true);
        else if(isHtmlIntent(getIntent())) openHtmlIntent(getIntent());
        refreshTabs();
    }

    private boolean isHtmlIntent(android.content.Intent intent) {
        if(intent==null||!android.content.Intent.ACTION_VIEW.equals(intent.getAction()))return false;
        Uri u=intent.getData(); if(u==null)return false;
        String type=getContentResolver().getType(u);
        String name=u.getLastPathSegment();
        return (type!=null&&type.toLowerCase(java.util.Locale.ROOT).contains("html")) || (name!=null&&name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(html|htm)$"));
    }

    private void openHtmlIntent(android.content.Intent intent) {
        Uri uri=intent.getData(); if(uri==null)return;
        try(InputStream in=getContentResolver().openInputStream(uri)){
            if(in==null)throw new IOException("Cannot read HTML file");
            ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int n; long total=0;
            while((n=in.read(buf))!=-1){total+=n;if(total>8L*1024*1024)throw new IOException("HTML file is larger than 8 MB");out.write(buf,0,n);}
            String html=new String(out.toByteArray(),java.nio.charset.StandardCharsets.UTF_8);
            String base="https://appassets.androidplatform.net/";
            if(tabs.isEmpty())createTab("about:blank",false); else createTab("about:blank",false);
            if(web!=null){web.loadDataWithBaseURL(base,html,"text/html","UTF-8",null);setTitle(uri.getLastPathSegment()+" — A B");}
        }catch(Exception e){toast("Cannot open HTML file: "+e.getMessage());}
    }

    private String getIncomingWebUrl(android.content.Intent intent) {
        if (intent == null || !android.content.Intent.ACTION_VIEW.equals(intent.getAction())) return null;
        Uri uri = intent.getData();
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return null;
        return uri.toString();
    }

    private void buildLayout() {
        rootLayout=new LinearLayout(this); rootLayout.setOrientation(1); LinearLayout root=rootLayout;
        toolbar=new LinearLayout(this); toolbar.setOrientation(1);
        addressRow=new LinearLayout(this); addressRow.setPadding(6,5,6,2);
        address=new EditText(this); address.setSingleLine(true); address.setTextSize(14);
        address.setImeOptions(EditorInfo.IME_ACTION_GO|EditorInfo.IME_FLAG_NO_EXTRACT_UI|EditorInfo.IME_FLAG_NO_FULLSCREEN);
        address.setSelectAllOnFocus(true);
        address.setHint("Search or enter website address");
        addressRow.addView(address,new LinearLayout.LayoutParams(0,dp(46),1));
        goButton=btn("Go");
        toolbar.addView(addressRow);
        tabScroll=new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabsRow=new LinearLayout(this); tabsRow.setOrientation(0); tabsRow.setPadding(4,0,4,2);
        tabScroll.addView(tabsRow); toolbar.addView(tabScroll,new LinearLayout.LayoutParams(-1,dp(42)));
        nav=new LinearLayout(this);
        android.widget.ImageButton home=iconButton(android.R.drawable.ic_menu_view,"Home");
        android.widget.ImageButton back=iconButton(android.R.drawable.ic_media_previous,"Back");
        android.widget.ImageButton forward=iconButton(android.R.drawable.ic_media_next,"Forward");
        android.widget.ImageButton reload=iconButton(android.R.drawable.ic_popup_sync,"Reload");
        android.widget.ImageButton more=iconButton(android.R.drawable.ic_menu_more,"More tools");
        for(android.widget.ImageButton x:new android.widget.ImageButton[]{home,back,forward,reload,more})
            nav.addView(x,new LinearLayout.LayoutParams(0,dp(40),1));
        toolbar.addView(nav);
        more.setOnClickListener(v->showMainMenu(more));
        root.addView(toolbar);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        mergedRow=new LinearLayout(this); mergedRow.setOrientation(0);
        progressContainer=new android.widget.FrameLayout(this);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        android.widget.FrameLayout.LayoutParams progressLp=new android.widget.FrameLayout.LayoutParams(-1,dp(3),android.view.Gravity.CENTER_VERTICAL);
        progressContainer.addView(progress,progressLp);
        cancelLoadingButton=new TextView(this);cancelLoadingButton.setText("✕");cancelLoadingButton.setTextSize(18);
        cancelLoadingButton.setTextColor(0xFF263238);cancelLoadingButton.setGravity(android.view.Gravity.CENTER);
        cancelLoadingButton.setContentDescription("Cancel page loading");
        cancelLoadingButton.setBackgroundResource(android.R.drawable.btn_default);
        android.widget.FrameLayout.LayoutParams cancelLp=new android.widget.FrameLayout.LayoutParams(dp(42),-1,android.view.Gravity.END|android.view.Gravity.CENTER_VERTICAL);
        progressContainer.addView(cancelLoadingButton,cancelLp);
        cancelLoadingButton.setOnClickListener(v->cancelCurrentLoad());
        progressContainer.setVisibility(View.GONE);
        tabHost=new android.widget.FrameLayout(this);
        root.addView(tabHost,new LinearLayout.LayoutParams(-1,0,1));
        android.widget.FrameLayout.LayoutParams progressContainerLp=new android.widget.FrameLayout.LayoutParams(-1,dp(30),android.view.Gravity.TOP);
        tabHost.addView(progressContainer,progressContainerLp);
        controlsToggle=btn("☰");
        controlsToggle.setTextSize(20);
        controlsToggle.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xDD263238));
        controlsToggle.setTextColor(0xFFFFFFFF);
        android.widget.FrameLayout.LayoutParams toggleParams=new android.widget.FrameLayout.LayoutParams(dp(48),dp(48),android.view.Gravity.BOTTOM|android.view.Gravity.END);
        toggleParams.setMargins(0,0,dp(16),dp(16));
        tabHost.addView(controlsToggle,toggleParams);
        installMovableOverlay(controlsToggle,KEY_TOGGLE_X,KEY_TOGGLE_Y,()->showBrowserButtons(),false);
        buildReadingControlsOverlay();
        floatingClock=new TextView(this);
        floatingClock.setTextSize(13);floatingClock.setTextColor(0xFFFFFFFF);
        floatingClock.setTypeface(android.graphics.Typeface.MONOSPACE,android.graphics.Typeface.BOLD);
        floatingClock.setPadding(dp(10),dp(6),dp(10),dp(6));
        floatingClock.setBackground(new android.graphics.drawable.GradientDrawable(){ {setColor(0xCC202124);setCornerRadius(dp(18));setStroke(dp(1),0x66FFFFFF);} });
        floatingClock.setElevation(dp(8));
        android.widget.FrameLayout.LayoutParams clockParams=new android.widget.FrameLayout.LayoutParams(-2,-2,android.view.Gravity.TOP|android.view.Gravity.CENTER_HORIZONTAL);
        clockParams.setMargins(0,dp(80),0,0);
        tabHost.addView(floatingClock,clockParams);
        installMovableOverlay(floatingClock,KEY_CLOCK_X,KEY_CLOCK_Y,()->toggleClockSeconds(),true);
        initPasswordSuggestionsBar();
        floatingClock.setVisibility(getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(KEY_CLOCK_VISIBLE,false)?View.VISIBLE:View.GONE);
        updateFloatingClock();
        clockHandler.post(clockTick);
        status=new TextView(this); status.setTextSize(11); status.setPadding(8,3,8,3);
        status.setText(""); status.setVisibility(View.GONE); root.addView(status);
        setContentView(root);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        installKeyboardToolbarHandling();
        applyCompactToolbar();
        applyToolbarPosition();
        applyFullScreenMode();
        goButton.setOnClickListener(v->navigate(address.getText().toString()));
        address.setOnEditorActionListener((v,a,e)->{
            if(a==EditorInfo.IME_ACTION_GO){navigate(address.getText().toString());return true;}
            return false;
        });
        home.setOnClickListener(v->{Tab t=findTab(web);if(t!=null)renderHomePage(t);});
        back.setOnClickListener(v->{if(web!=null&&web.canGoBack())web.goBack();});
        forward.setOnClickListener(v->{if(web!=null&&web.canGoForward())web.goForward();});
        reload.setOnClickListener(v->{Tab t=findTab(web);if(t!=null&&isHomePageUrl(t.url))renderHomePage(t);else if(web!=null)web.reload();});
    }

    private boolean isHomePageUrl(String url){
        if(HOME_URL.equalsIgnoreCase(url))return true;
        try{return "ab.home".equalsIgnoreCase(Uri.parse(url).getHost());}catch(Exception ignored){return false;}
    }

    private void prepareWebViewForUrl(WebView view,String url){
        if(view==null||url==null)return;
        applyUserAgentForUrl(view,url);
        applyWebsiteSettings(view,url);
    }

    private void loadUrlWithWebsiteSettings(WebView view,String url){
        if(view==null||url==null)return;
        prepareWebViewForUrl(view,url);
        view.loadUrl(url);
    }

    private void loadTabUrl(Tab tab,String url){
        if(tab==null||tab.view==null)return;
        if(isHomePageUrl(url))renderHomePage(tab);
        else loadUrlWithWebsiteSettings(tab.view,url);
    }

    private String websiteSettingKey(String host,WebsiteSettingsPolicy.Key key){
        String normalized=WebsiteSettingsPolicy.normalizeHost(host);
        return normalized==null?null:"website.site."+normalized+"."+key.name().toLowerCase(java.util.Locale.ROOT);
    }

    private String websiteSetting(String host,WebsiteSettingsPolicy.Key key,String fallback){
        android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        String siteKey=websiteSettingKey(host,key);
        if(siteKey!=null&&prefs.contains(siteKey))return prefs.getString(siteKey,fallback);
        return prefs.getString("website.default."+key.name().toLowerCase(java.util.Locale.ROOT),fallback);
    }

    private void saveWebsiteSetting(String host,WebsiteSettingsPolicy.Key key,String value){
        String siteKey=websiteSettingKey(host,key);
        if(siteKey!=null)getSharedPreferences(PREFS,MODE_PRIVATE).edit().putString(siteKey,value).apply();
    }

    private boolean isWifiConnected(){
        try{
            android.net.ConnectivityManager manager=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if(manager==null)return false;
            android.net.Network active=manager.getActiveNetwork();
            if(active==null)return false;
            android.net.NetworkCapabilities caps=manager.getNetworkCapabilities(active);
            return caps!=null&&caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        }catch(Exception ignored){return false;}
    }

    private void registerWebsiteNetworkCallback(){
        if(websiteNetworkCallbackRegistered)return;
        try{
            ConnectivityManager manager=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if(manager==null)return;
            if(Build.VERSION.SDK_INT>=24)manager.registerDefaultNetworkCallback(websiteNetworkCallback);
            else manager.registerNetworkCallback(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),websiteNetworkCallback);
            websiteNetworkCallbackRegistered=true;
        }catch(Exception ignored){}
    }

    private void unregisterWebsiteNetworkCallback(){
        if(!websiteNetworkCallbackRegistered)return;
        try{
            ConnectivityManager manager=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if(manager!=null)manager.unregisterNetworkCallback(websiteNetworkCallback);
        }catch(Exception ignored){}
        websiteNetworkCallbackRegistered=false;
    }

    private void refreshWebsiteSettingsForNetwork(){
        runOnUiThread(()->{
            if(isFinishing()||isDestroyed())return;
            for(Tab tab:tabs){
                if(tab.view==null)continue;
                String url=tab.view.getUrl();
                if(url!=null)applyWebsiteSettings(tab.view,url);
            }
        });
    }

    private void applyWebsiteSettings(WebView view,String url){
        if(view==null||url==null)return;
        String host=Uri.parse(url).getHost();
        WebSettings settings=view.getSettings();
        settings.setJavaScriptEnabled(Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.JAVASCRIPT,"true")));
        boolean imagesEnabled=Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.IMAGES,"true"));
        boolean imagesWifiOnly=Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY,"false"));
        settings.setLoadsImagesAutomatically(imagesEnabled&&(!imagesWifiOnly||isWifiConnected()));
        boolean desktopSite=Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.DESKTOP_SITE,"false"));
        String customUa=websiteSetting(host,desktopSite?WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT:WebsiteSettingsPolicy.Key.USER_AGENT,"");
        if(customUa!=null&&!customUa.trim().isEmpty()){
            settings.setUserAgentString(customUa.trim());
            applyUserAgentClientHints(settings,customUa.trim(),WebsiteSettingsPolicy.isMobileUserAgent(customUa));
        }
        else if(desktopSite){
            String mobile=defaultWebViewUserAgent==null?WebSettings.getDefaultUserAgent(this):defaultWebViewUserAgent;
            settings.setUserAgentString(mobile.replace("Mobile ","").replace("Android ","X11; Linux x86_64 "));
        }
        if(desktopSite&&(customUa==null||customUa.trim().isEmpty()))
            applyUserAgentClientHints(settings,settings.getUserAgentString(),false);
        settings.setUseWideViewPort(desktopSite);
        settings.setLoadWithOverviewMode(desktopSite);
        try{
            int zoom=Integer.parseInt(websiteSetting(host,WebsiteSettingsPolicy.Key.TEXT_ZOOM,String.valueOf(textZoom)));
            settings.setTextZoom(Math.max(50,Math.min(200,zoom)));
        }catch(Exception ignored){settings.setTextZoom(textZoom);}
        CookieManager cookies=cookieManagerFor(findTab(view));
        cookies.setAcceptThirdPartyCookies(view,Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.THIRD_PARTY_COOKIES,"true")));
    }

    /**
     * Via exposes this as a per-site opt-in. WebView's BFCache switch is per WebView,
     * so apply the current page's rule when it becomes active, not while preparing
     * the destination URL (which would incorrectly govern the page being left).
     */
    private void applyBackForwardCacheForSite(WebView view,String url){
        if(view==null||url==null||!WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE))return;
        String host=Uri.parse(url).getHost();
        boolean enabled=Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING,"false"));
        try{
            androidx.webkit.WebSettingsCompat.setBackForwardCacheEnabled(view.getSettings(),enabled);
            recordBrowserEvent(view,"BACK_FORWARD_CACHE "+(enabled?"enabled":"disabled")+" for "+host);
        }catch(Throwable e){
            recordBrowserEvent(view,"BACK_FORWARD_CACHE setting unavailable "+e.getClass().getSimpleName());
        }
    }

    private void applyUserAgentClientHints(WebSettings settings,String userAgent,boolean mobile){
        if(settings==null||defaultUserAgentMetadata==null||
                !WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA))return;
        try{
            androidx.webkit.UserAgentMetadata metadata=new androidx.webkit.UserAgentMetadata.Builder(defaultUserAgentMetadata)
                .setMobile(mobile)
                .setPlatform(WebsiteSettingsPolicy.platformForUserAgent(userAgent))
                .setPlatformVersion("")
                .setModel("")
                .setArchitecture(WebsiteSettingsPolicy.architectureForUserAgent(userAgent))
                .setBitness(WebsiteSettingsPolicy.bitnessForUserAgent(userAgent))
                .setWow64(false)
                .build();
            androidx.webkit.WebSettingsCompat.setUserAgentMetadata(settings,metadata);
        }catch(Throwable e){
            recordBrowserEvent("DESKTOP_UA_METADATA_APPLY_FAILED "+e.getClass().getSimpleName()+": "+e.getMessage());
        }
    }

    /**
     * Deletes only cookies visible to this site's URL in the active WebView profile.
     * Cookie attributes are retained so cookies with distinct paths/domains are
     * expired independently instead of clearing the entire browser cookie jar.
     */
    private void clearCookiesForSite(WebView view,String url){
        if(view==null||url==null||!WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)){
            toast("This WebView does not support detailed per-site cookie removal");return;
        }
        CookieManager manager=cookieManagerFor(findTab(view));
        final java.util.List<String> cookieInfo;
        try{
            cookieInfo=CookieManagerCompat.getCookieInfo(manager,url);
        }catch(Throwable e){
            recordBrowserEvent(view,"SITE_COOKIE_INFO_UNAVAILABLE "+e.getClass().getSimpleName());
            toast("Could not read cookies for this site");return;
        }
        java.util.ArrayList<String> removals=new java.util.ArrayList<>();
        for(String cookie:cookieInfo){
            String expired=SiteCookieDeletionPolicy.expiredCookieHeader(cookie);
            if(expired!=null)removals.add(expired);
        }
        if(removals.isEmpty()){
            toast("No cookies found for this site");return;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Clear cookies for this site?")
            .setMessage("Remove "+removals.size()+" cookies visible to "+Uri.parse(url).getHost()+" in this tab's session?")
            .setPositiveButton("Clear",(dialog,which)->{
                final String pageUrl=url;
                final java.util.concurrent.atomic.AtomicInteger remaining=new java.util.concurrent.atomic.AtomicInteger(removals.size());
                final java.util.concurrent.atomic.AtomicInteger removed=new java.util.concurrent.atomic.AtomicInteger();
                for(String header:removals){
                    String targetUrl=pageUrl;
                    if(header.contains("; Secure")&&"http".equalsIgnoreCase(Uri.parse(targetUrl).getScheme()))
                        targetUrl=Uri.parse(targetUrl).buildUpon().scheme("https").build().toString();
                    try{
                        manager.setCookie(targetUrl,header,success->{
                            if(Boolean.TRUE.equals(success))removed.incrementAndGet();
                            if(remaining.decrementAndGet()==0){
                                manager.flush();
                                runOnUiThread(()->{
                                    recordBrowserEvent(view,"SITE_COOKIES_CLEARED "+removed.get()+"/"+removals.size());
                                    toast("Removed "+removed.get()+" of "+removals.size()+" cookies for "+Uri.parse(pageUrl).getHost());
                                });
                            }
                        });
                    }catch(Throwable e){
                        if(remaining.decrementAndGet()==0){
                            manager.flush();
                            runOnUiThread(()->toast("Removed "+removed.get()+" of "+removals.size()+" cookies"));
                        }
                    }
                }
            }).setNegativeButton("Cancel",null).show();
    }

    /**
     * WebView cancels HTTP authentication challenges by default. Prompt explicitly
     * and pass credentials only to the challenged origin; do not log or persist them.
     */
    /**
     * Delegate mutual-TLS identity selection to Android's system KeyChain UI.
     * Private-key retrieval runs off the UI thread because it may block on IPC.
     */
    private void chooseClientCertificate(WebView source,android.webkit.ClientCertRequest request,String host){
        if(request==null)return;
        if(isFinishing()||isDestroyed()){request.cancel();return;}
        try{
            android.security.KeyChain.choosePrivateKeyAlias(this,alias->{
                if(alias==null){
                    runOnUiThread(()->request.cancel());
                    return;
                }
                new Thread(()->{
                    java.security.PrivateKey privateKey=null;
                    java.security.cert.X509Certificate[] chain=null;
                    try{
                        privateKey=android.security.KeyChain.getPrivateKey(getApplicationContext(),alias);
                        chain=android.security.KeyChain.getCertificateChain(getApplicationContext(),alias);
                    }catch(Throwable e){
                        recordBrowserEvent(source,"CLIENT_CERT_KEYCHAIN_ERROR "+e.getClass().getSimpleName());
                    }
                    final java.security.PrivateKey selectedKey=privateKey;
                    final java.security.cert.X509Certificate[] selectedChain=chain;
                    runOnUiThread(()->{
                        if(isFinishing()||isDestroyed()||selectedKey==null||selectedChain==null||selectedChain.length==0){
                            request.cancel();
                            recordBrowserEvent(source,"CLIENT_CERT_CANCELLED "+host);
                        }else{
                            try{
                                request.proceed(selectedKey,selectedChain);
                                recordBrowserEvent(source,"CLIENT_CERT_PROCEEDED "+host);
                            }catch(Throwable e){
                                request.cancel();
                                recordBrowserEvent(source,"CLIENT_CERT_PROCEED_ERROR "+e.getClass().getSimpleName());
                            }
                        }
                    });
                },"AB-Client-Cert").start();
            },request.getKeyTypes(),request.getPrincipals(),host,request.getPort(),null);
        }catch(Throwable e){
            request.cancel();
            recordBrowserEvent(source,"CLIENT_CERT_CHOOSER_ERROR "+e.getClass().getSimpleName());
        }
    }

    private void showHttpAuthPrompt(WebView view,android.webkit.HttpAuthHandler handler,String host,String realm){
        if(handler==null)return;
        if(isFinishing()||isDestroyed()){handler.cancel();return;}
        // Reuse credentials already stored in WebView's HTTP-auth database when
        // Android says they remain valid for this host and realm.
        if(handler.useHttpAuthUsernamePassword()&&view!=null&&host!=null){
            try{
                String[] saved=view.getHttpAuthUsernamePassword(host,realm);
                if(saved!=null&&saved.length>=2){
                    handler.proceed(saved[0],saved[1]);
                    recordBrowserEvent(view,"HTTP_AUTH_REUSED_STORED_CREDENTIAL "+host);
                    return;
                }
            }catch(Throwable e){
                recordBrowserEvent(view,"HTTP_AUTH_STORED_CREDENTIAL_ERROR "+e.getClass().getSimpleName());
            }
        }
        EditText username=new EditText(this);
        username.setSingleLine(true);
        username.setHint("Username");
        username.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        EditText password=new EditText(this);
        password.setSingleLine(true);
        password.setHint("Password");
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20),dp(8),dp(20),dp(4));
        fields.addView(username,new LinearLayout.LayoutParams(-1,-2));
        fields.addView(password,new LinearLayout.LayoutParams(-1,-2));
        String message=(host==null?"This server":host)+" requires HTTP authentication."
            +(realm==null||realm.isEmpty()?"":"\nRealm: "+realm)
            +"\nCredentials are used for this authentication challenge and are not saved by A B.";
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle("Authentication required").setMessage(message).setView(fields)
            .setPositiveButton("Sign in",(d,w)->{
                recordBrowserEvent(view,"HTTP_AUTH_PROCEED "+host+" realm="+(realm==null?"":realm));
                handler.proceed(username.getText().toString(),password.getText().toString());
            })
            .setNegativeButton("Cancel",(d,w)->{
                recordBrowserEvent(view,"HTTP_AUTH_CANCEL "+host);
                handler.cancel();
            }).setOnCancelListener(d->handler.cancel()).create();
        dialog.show();
    }

    private void showWebsiteSettings(){
        Tab tab=getSelectedTab();
        String url=tab==null||tab.view==null?null:tab.view.getUrl();
        String host=url==null?null:Uri.parse(url).getHost();
        if(host==null||host.isEmpty()){toast("Open a website first");return;}
        final String site=host;
        String[] choices={"JavaScript","Images","Images on Wi-Fi only","Third-party cookies","Desktop site","Custom user-agent","Desktop user-agent","Text size","Pop-ups","Cross-site redirects","Go back without reloading","Clipboard access","Open external apps","Camera","Microphone","Location","Ad blocking","Site-specific ad-block rules","Clear this site's cookies","Reset this site's settings"};
        new android.app.AlertDialog.Builder(this).setTitle("Website settings · "+site).setItems(choices,(dialog,which)->{
            if(which==16){
                boolean enabled=Boolean.parseBoolean(websiteSetting(site,WebsiteSettingsPolicy.Key.AD_BLOCKING,"true"));
                saveWebsiteSetting(site,WebsiteSettingsPolicy.Key.AD_BLOCKING,String.valueOf(!enabled));
                tab.view.reload();
                toast(!enabled?"Ad blocking enabled for "+site:"Ad blocking disabled for "+site);
                return;
            }
            if(which==17){
                showSiteAdBlockRules(site,tab.view);
                return;
            }
            if(which==18){
                clearCookiesForSite(tab.view,tab.view.getUrl());
                return;
            }
            if(which==19){
                android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
                String sitePrefix="website.site."+WebsiteSettingsPolicy.normalizeHost(site)+".";
                java.util.Set<String> keys=prefs.getAll().keySet();
                android.content.SharedPreferences.Editor edit=prefs.edit();
                for(String key:keys)if(key.startsWith(sitePrefix))edit.remove(key);
                edit.remove(KEY_SITE_AD_RULES_PREFIX+WebsiteSettingsPolicy.normalizeHost(site));
                siteAdBlockRulesCache.remove(WebsiteSettingsPolicy.normalizeHost(site));
                edit.apply();
                android.content.SharedPreferences permissionPrefs=getSharedPreferences(SITE_PERMISSION_PREFS,MODE_PRIVATE);
                android.content.SharedPreferences.Editor permissionEdit=permissionPrefs.edit();
                for(String key:permissionPrefs.getAll().keySet())
                    if(SitePermissionKeyPolicy.belongsToHost(key,site))permissionEdit.remove(key);
                permissionEdit.apply();
                android.content.SharedPreferences sslPrefs=getSharedPreferences(SSL_EXCEPTION_PREFS,MODE_PRIVATE);
                android.content.SharedPreferences.Editor sslEdit=sslPrefs.edit();
                for(String key:sslPrefs.getAll().keySet())
                    if(SitePermissionKeyPolicy.belongsToHost(key,site))sslEdit.remove(key);
                sslEdit.apply();
                applyUserAgentForUrl(tab.view,tab.view.getUrl());applyWebsiteSettings(tab.view,tab.view.getUrl());
                tab.view.reload();toast("Website settings and saved permissions reset");return;
            }
            if(which==5||which==6){
                WebsiteSettingsPolicy.Key uaKey=which==5?WebsiteSettingsPolicy.Key.USER_AGENT:WebsiteSettingsPolicy.Key.DESKTOP_USER_AGENT;
                android.widget.EditText field=new android.widget.EditText(this);
                field.setSingleLine(false);field.setMinLines(2);field.setText(websiteSetting(site,uaKey,""));
                String uaTitle=which==5?"User-agent for ":"Desktop user-agent for ";
                new android.app.AlertDialog.Builder(this).setTitle(uaTitle+site).setMessage("Leave empty to use the browser's default user-agent for this mode.").setView(field)
                    .setPositiveButton("Save",(d,w)->{saveWebsiteSetting(site,uaKey,field.getText().toString().trim());applyUserAgentForUrl(tab.view,tab.view.getUrl());applyWebsiteSettings(tab.view,tab.view.getUrl());tab.view.reload();})
                    .setNegativeButton("Cancel",null).show();return;
            }
            if(which==4){
                boolean desktop=Boolean.parseBoolean(websiteSetting(site,WebsiteSettingsPolicy.Key.DESKTOP_SITE,"false"));
                saveWebsiteSetting(site,WebsiteSettingsPolicy.Key.DESKTOP_SITE,String.valueOf(!desktop));
                applyUserAgentForUrl(tab.view,tab.view.getUrl());applyWebsiteSettings(tab.view,tab.view.getUrl());tab.view.reload();
                toast(!desktop?"Desktop site enabled for "+site:"Desktop site disabled for "+site);return;
            }
            if(which==8){
                boolean enabled=Boolean.parseBoolean(websiteSetting(site,WebsiteSettingsPolicy.Key.POPUPS,"true"));
                saveWebsiteSetting(site,WebsiteSettingsPolicy.Key.POPUPS,String.valueOf(!enabled));
                toast(choices[which]+(!enabled?" allowed for ":" blocked for ")+site);return;
            }
            if(which==9){
                showWebsitePermissionMode(site,WebsiteSettingsPolicy.Key.PAGE_REDIRECTION,choices[which]);return;
            }
            if(which==10){
                if(!WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)){
                    toast("This WebView version does not support cached back navigation");return;
                }
                boolean enabled=Boolean.parseBoolean(websiteSetting(site,WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING,"false"));
                saveWebsiteSetting(site,WebsiteSettingsPolicy.Key.GO_BACK_WITHOUT_RELOADING,String.valueOf(!enabled));
                applyBackForwardCacheForSite(tab.view,tab.view.getUrl());
                toast(!enabled?"Back without reloading enabled for "+site:"Back without reloading disabled for "+site);return;
            }
            if(which>=11&&which<=15){
                WebsiteSettingsPolicy.Key policyKey=which==11?WebsiteSettingsPolicy.Key.CLIPBOARD:
                    which==12?WebsiteSettingsPolicy.Key.EXTERNAL_APPS:
                    which==13?WebsiteSettingsPolicy.Key.CAMERA:
                    which==14?WebsiteSettingsPolicy.Key.MICROPHONE:WebsiteSettingsPolicy.Key.LOCATION;
                showWebsitePermissionMode(site,policyKey,choices[which]);return;
            }
            if(which==2){
                boolean wifiOnly=Boolean.parseBoolean(websiteSetting(site,WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY,"false"));
                saveWebsiteSetting(site,WebsiteSettingsPolicy.Key.IMAGES_WIFI_ONLY,String.valueOf(!wifiOnly));
                applyWebsiteSettings(tab.view,tab.view.getUrl());tab.view.reload();
                toast(!wifiOnly?"Images restricted to Wi-Fi for "+site:"Images allowed on all connections for "+site);return;
            }
            WebsiteSettingsPolicy.Key key=which==0?WebsiteSettingsPolicy.Key.JAVASCRIPT:which==1?WebsiteSettingsPolicy.Key.IMAGES:which==3?WebsiteSettingsPolicy.Key.THIRD_PARTY_COOKIES:WebsiteSettingsPolicy.Key.TEXT_ZOOM;
            if(which==7){
                final String[] sizes={"50%","75%","90%","100%","110%","125%","150%","175%","200%"};
                String current=websiteSetting(site,key,String.valueOf(textZoom));int selected=4;
                try{selected=Math.max(0,Math.min(sizes.length-1,java.util.Arrays.asList(sizes).indexOf(Integer.parseInt(current)+"%")));}catch(Exception ignored){}
                new android.app.AlertDialog.Builder(this).setTitle("Text size for "+site).setSingleChoiceItems(sizes,selected,(d,index)->{
                    saveWebsiteSetting(site,key,sizes[index].replace("%",""));applyWebsiteSettings(tab.view,tab.view.getUrl());tab.view.reload();d.dismiss();
                }).setNegativeButton("Cancel",null).show();return;
            }
            boolean enabled=Boolean.parseBoolean(websiteSetting(site,key,"true"));
            saveWebsiteSetting(site,key,String.valueOf(!enabled));
            applyWebsiteSettings(tab.view,tab.view.getUrl());tab.view.reload();
            toast(choices[which]+(!enabled?" enabled for ":" blocked for ")+site);
        }).setNegativeButton("Close",null).show();
    }

    private void showWebsitePermissionMode(String site,WebsiteSettingsPolicy.Key key,String title){
        String current=websitePermissionMode(site,key);
        String[] modes={"Ask when no saved decision","Allow","Block"};
        int selected="allow".equals(current)?1:"block".equals(current)?2:0;
        new android.app.AlertDialog.Builder(this).setTitle(title+" · "+site)
            .setSingleChoiceItems(modes,selected,(dialog,which)->{
                String mode=which==1?"allow":which==2?"block":"ask";
                saveWebsiteSetting(site,key,mode);
                toast(title+" set to "+modes[which].toLowerCase(java.util.Locale.ROOT)+" for "+site);
                dialog.dismiss();
            }).setNegativeButton("Cancel",null).show();
    }

    private String websitePermissionMode(String host,WebsiteSettingsPolicy.Key key){
        String value=websiteSetting(host,key,"ask");
        // Migrate the former redirect toggle: true meant ask, false meant block.
        if(key==WebsiteSettingsPolicy.Key.PAGE_REDIRECTION){
            if("false".equalsIgnoreCase(value))return "block";
            if("true".equalsIgnoreCase(value))return "ask";
        }
        if("allow".equalsIgnoreCase(value))return "allow";
        if("block".equalsIgnoreCase(value))return "block";
        return "ask";
    }

    private String escapeHomeHtml(String value){
        if(value==null)return "";
        return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace(String.valueOf((char)34),"&quot;").replace("'","&#39;");
    }

    private String normalizeHomeColor(String value,String fallback){
        if(value==null)return fallback;
        String color=value.trim().toUpperCase(java.util.Locale.ROOT);
        return color.matches("#[0-9A-F]{6}")?color:fallback;
    }

    private String normalizeHomeBackgroundUrl(String value){
        if(value==null||value.trim().isEmpty())return "";
        String url=value.trim();Uri uri=Uri.parse(url);String scheme=uri.getScheme();
        if(!"http".equalsIgnoreCase(scheme)&&!"https".equalsIgnoreCase(scheme))return "";
        return url.replace("\\","%5C").replace("\"","%22").replace("'","%27").replace(")","%29");
    }

    private java.io.File faviconFileForUrl(String pageUrl){
        try{
            Uri uri=Uri.parse(pageUrl);String host=uri.getHost();
            if(host==null||host.isEmpty())return null;
            host=host.toLowerCase(java.util.Locale.ROOT);
            String key=host.replaceAll("[^a-z0-9.-]","_")+"-"+Integer.toHexString(host.hashCode());
            return new java.io.File(new java.io.File(getFilesDir(),"favicons"),key+".png");
        }catch(Exception e){return null;}
    }

    private void cacheFavoriteIcon(String pageUrl,android.graphics.Bitmap icon){
        Uri uri=Uri.parse(pageUrl);String scheme=uri.getScheme();
        if(!"http".equalsIgnoreCase(scheme)&&!"https".equalsIgnoreCase(scheme))return;
        java.io.File target=faviconFileForUrl(pageUrl);if(target==null)return;
        android.graphics.Bitmap copy;
        try{copy=icon.copy(android.graphics.Bitmap.Config.ARGB_8888,false);}catch(Exception e){return;}
        if(copy==null)return;
        new Thread(()->{
            java.io.File temp=null;
            try{
                java.io.File dir=target.getParentFile();if(dir!=null&&!dir.exists()&&!dir.mkdirs())throw new java.io.IOException("Cannot create favicon cache");
                temp=new java.io.File(target.getAbsolutePath()+".tmp");
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(temp)){copy.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);out.flush();}
                if(target.exists())target.delete();
                if(!temp.renameTo(target))throw new java.io.IOException("Cannot save favicon");
            }catch(Exception ignored){if(temp!=null)temp.delete();}
            finally{if(!copy.isRecycled())copy.recycle();}
        }).start();
    }

    private String getCachedFaviconDataUrl(String pageUrl){
        java.io.File file=faviconFileForUrl(pageUrl);
        if(file==null||!file.isFile()||file.length()<=0||file.length()>512*1024)return "";
        try(java.io.FileInputStream in=new java.io.FileInputStream(file);java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            return "data:image/png;base64,"+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
        }catch(Exception e){return "";}
    }

    private void clearFavoriteIcons(){
        java.io.File dir=new java.io.File(getFilesDir(),"favicons");java.io.File[] files=dir.listFiles();int removed=0;
        if(files!=null)for(java.io.File f:files)if(f.isFile()&&f.delete())removed++;
        toast("Cleared "+removed+" cached favorite icons");
        Tab t=getSelectedTab();if(t!=null&&isHomePageUrl(t.url))renderHomePage(t);
    }

    private void addHomeLabel(LinearLayout form,String text){
        TextView label=new TextView(this);label.setText(text);label.setTextSize(13);label.setTextColor(0xFF536171);
        label.setPadding(0,dp(9),0,dp(2));form.addView(label);
    }

    private android.widget.CheckBox addHomeCheckBox(LinearLayout form,String text,boolean checked){
        android.widget.CheckBox box=new android.widget.CheckBox(this);box.setText(text);box.setChecked(checked);form.addView(box);return box;
    }

    private android.widget.Spinner addHomeSpinner(LinearLayout form,String label,String[] options,int selected){
        addHomeLabel(form,label);
        android.widget.Spinner spinner=new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0,Math.min(options.length-1,selected)));form.addView(spinner);return spinner;
    }

    private android.widget.EditText addHomeEditText(LinearLayout form,String label,String value,String hint,int inputType){
        addHomeLabel(form,label);android.widget.EditText edit=new android.widget.EditText(this);
        edit.setSingleLine(true);edit.setText(value);edit.setHint(hint);edit.setInputType(inputType);form.addView(edit);return edit;
    }

    private android.widget.SeekBar addHomeSlider(LinearLayout form,String label,int min,int max,int value){
        TextView valueLabel=new TextView(this);valueLabel.setText(label+": "+value);valueLabel.setTextSize(13);valueLabel.setTextColor(0xFF536171);
        valueLabel.setPadding(0,dp(9),0,0);form.addView(valueLabel);
        android.widget.SeekBar bar=new android.widget.SeekBar(this);bar.setMax(max-min);bar.setProgress(Math.max(0,Math.min(max-min,value-min)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar seek,int progress,boolean fromUser){valueLabel.setText(label+": "+(min+progress));}
            public void onStartTrackingTouch(android.widget.SeekBar seek){}
            public void onStopTrackingTouch(android.widget.SeekBar seek){}
        });
        form.addView(bar);return bar;
    }

    private void renderHomePage(Tab tab){
        if(tab==null||tab.view==null)return;
        tab.url=HOME_URL;tab.title="A B Home";
        String iconRadius="14px";
        if("circle".equals(homeIconStyle))iconRadius="50%";
        else if("square".equals(homeIconStyle)||"none".equals(homeIconStyle))iconRadius="0px";
        String iconBackground="none".equals(homeIconStyle)?"transparent":homeIconColor;
        String borderColor="rgba(120,135,150,"+(homeBorderOpacity/100.0f)+")";
        String bgImage=homeBackgroundUrl.isEmpty()?"":"background-image:linear-gradient(rgba(255,255,255,.28),rgba(255,255,255,.28)),url('"+homeBackgroundUrl+"');background-size:cover;background-position:center;background-attachment:fixed;";
        String logo=homeLogoText==null||homeLogoText.trim().isEmpty()?"A B Browser":homeLogoText.trim();
        StringBuilder html=new StringBuilder("<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'><title>A B Home</title><style>");
        html.append("body{margin:0;padding:20px;font-family:Arial,sans-serif;background-color:").append(homeBackgroundColor).append(";").append(bgImage).append("color:#20252b}");
        html.append("header{max-width:760px;margin:12px auto 22px;display:flex;align-items:center;justify-content:space-between}h1{font-size:22px;margin:0;display:")
            .append(homeShowLogo?"block":"none").append("}.tools a{margin-left:14px;color:#1769aa;text-decoration:none;font-size:14px}");
        html.append(".search{max-width:760px;margin:0 auto 26px;display:").append(homeShowSearch?"flex":"none")
            .append(";gap:8px}.search input{flex:1;min-width:0;padding:13px 15px;border:1px solid #d5dce3;border-radius:14px;font-size:16px;background:white}.search button{border:0;border-radius:14px;padding:0 16px;background:#1769aa;color:white}");
        html.append(".group{max-width:760px;margin:18px auto}.group h2{font-size:14px;font-weight:600;color:#687582;margin:0 0 12px}.grid{display:grid;grid-template-columns:repeat(")
            .append(homeColumns).append(",minmax(0,1fr));gap:12px}.tile{position:relative;min-width:0;min-height:").append(homeTileHeightDp)
            .append("px;background:rgba(255,255,255,.93);border:").append(homeBorderWidthDp).append("px solid ").append(borderColor)
            .append(";border-radius:").append(homeCornerRadiusDp).append("px;padding:12px 6px 10px;text-align:center;box-shadow:0 2px 6px #0000000a}");
        html.append(".tile>a{color:inherit;text-decoration:none}.icon{width:").append(homeIconSizeDp).append("px;height:").append(homeIconSizeDp)
            .append("px;margin:0 auto 8px;border-radius:").append(iconRadius).append(";background:").append(iconBackground)
            .append(";display:flex;align-items:center;justify-content:center;position:relative;overflow:hidden}.icon img{width:100%;height:100%;object-fit:contain;position:absolute;inset:0}");
        html.append(".initial{font-size:").append(Math.max(16,homeIconSizeDp/2)).append("px;font-weight:bold;color:#486175}.name{font-size:12px;line-height:1.35;overflow-wrap:anywhere;max-height:34px;overflow:hidden}");
        html.append(".edit{position:absolute;right:5px;top:3px;color:#7a8792;text-decoration:none;font-size:18px;padding:2px 5px}.add{display:block;max-width:760px;margin:20px auto;text-align:center;padding:13px;border:1px dashed #9aa8b5;border-radius:14px;color:#1769aa;text-decoration:none;background:#fff}@media(max-width:380px){body{padding:12px}.grid{gap:8px}.tile{padding:9px 3px}}</style></head><body>");
        html.append("<header><h1>").append(escapeHomeHtml(logo)).append("</h1><div class='tools'><a href='abhome://settings'>Home settings</a></div></header>");
        if(homeShowSearch)html.append("<form class='search' action='https://www.google.com/search'><input name='q' placeholder='Search or enter address' autocomplete='off'><button type='submit'>Search</button></form>");
        if(homeShowFavorites){
            if(bookmarks.isEmpty())html.append("<p style='text-align:center;color:#718096'>Your shortcuts will appear here. Add a bookmark to get started.</p>");
            else{
                String lastFolder=null;boolean groupOpen=false;
                for(HistoryEntry e:bookmarks){
                    String folder=e.folder==null?"":e.folder;
                    if(!folder.equals(lastFolder)){
                        if(groupOpen)html.append("</div></section>");
                        html.append("<section class='group'><h2>").append(folder.isEmpty()?"Bookmarks":escapeHomeHtml(folder)).append("</h2><div class='grid'>");
                        lastFolder=folder;groupOpen=true;
                    }
                    String label=e.title==null||e.title.trim().isEmpty()?e.url:e.title.trim();
                    String first=label.isEmpty()?"•":label.substring(0,1).toUpperCase(java.util.Locale.ROOT);
                    String encoded=Uri.encode(e.url);
                    String favicon=normalizeHomeBackgroundUrl(e.iconUrl);
                    if(favicon.isEmpty())favicon=getCachedFaviconDataUrl(e.url);
                    String host=Uri.parse(e.url).getHost();
                    if(favicon.isEmpty()&&host!=null)favicon="https://"+host+"/favicon.ico";
                    if(favicon.isEmpty())favicon="https://www.google.com/s2/favicons?domain_url="+Uri.encode(e.url)+"&sz=64";
                    String fallback="https://www.google.com/s2/favicons?domain_url="+Uri.encode(e.url)+"&sz=64";
                    html.append("<div class='tile'><a href='").append(escapeHomeHtml(e.url)).append("'><div class='icon'><span class='initial'>")
                        .append(escapeHomeHtml(first)).append("</span><img src='").append(escapeHomeHtml(favicon)).append("' data-fallback='")
                        .append(escapeHomeHtml(fallback)).append("' onerror='if(this.dataset.fallback){var f=this.dataset.fallback;this.dataset.fallback=\"\";this.src=f;}else{this.remove();}'></div><div class='name'>")
                        .append(escapeHomeHtml(label)).append("</div></a><a class='edit' href='abhome://edit?url=").append(encoded).append("' aria-label='Edit shortcut'>⋮</a></div>");
                }
                if(groupOpen)html.append("</div></section>");
            }
        }else html.append("<p style='text-align:center;color:#718096'>Favorites are hidden. Open Home settings to show them.</p>");
        html.append("<a class='add' href='abhome://add'>＋ Add shortcut</a></body></html>");
        applyUserAgentForUrl(tab.view,"https://ab.home/");
        tab.view.loadDataWithBaseURL("https://ab.home/",html.toString(),"text/html","UTF-8",null);
        persistState();
    }

    private void showHomePageSettings(){
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(18),dp(8),dp(18),dp(12));
        android.widget.CheckBox showLogo=addHomeCheckBox(form,"Show logo",homeShowLogo);
        android.widget.CheckBox showSearch=addHomeCheckBox(form,"Show search bar",homeShowSearch);
        android.widget.CheckBox showFavorites=addHomeCheckBox(form,"Show favorites / shortcuts",homeShowFavorites);
        String[] columnOptions={"2","3","4","5","6"};
        android.widget.Spinner columns=addHomeSpinner(form,"Shortcut columns",columnOptions,homeColumns-2);
        String[] iconSizes={"32","40","48","56","64"};int iconSizeIndex=2;
        for(int n=0;n<iconSizes.length;n++)if(Integer.parseInt(iconSizes[n])==homeIconSizeDp)iconSizeIndex=n;
        android.widget.Spinner icons=addHomeSpinner(form,"Icon size (dp)",iconSizes,iconSizeIndex);
        String[] styleLabels={"Rounded","Circle","Square","No background"};
        String[] styleValues={"rounded","circle","square","none"};int styleIndex=0;
        for(int n=0;n<styleValues.length;n++)if(styleValues[n].equals(homeIconStyle))styleIndex=n;
        android.widget.Spinner iconStyle=addHomeSpinner(form,"Icon style",styleLabels,styleIndex);
        android.widget.EditText logoText=addHomeEditText(form,"Logo text",homeLogoText,"A B Browser",android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        android.widget.EditText backgroundColor=addHomeEditText(form,"Background color (hex)",homeBackgroundColor,"#F4F6F8",android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        android.widget.EditText backgroundUrl=addHomeEditText(form,"Background image URL (optional)",homeBackgroundUrl,"https://example.com/background.jpg",android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        android.widget.EditText iconColor=addHomeEditText(form,"Icon background color (hex)",homeIconColor,"#E8EEF4",android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        android.widget.SeekBar tileHeight=addHomeSlider(form,"Shortcut tile height (dp)",80,180,homeTileHeightDp);
        android.widget.SeekBar cornerRadius=addHomeSlider(form,"Tile corner radius (dp)",0,32,homeCornerRadiusDp);
        android.widget.SeekBar borderWidth=addHomeSlider(form,"Tile border width (dp)",0,4,homeBorderWidthDp);
        android.widget.SeekBar borderOpacity=addHomeSlider(form,"Tile border opacity (%)",0,100,homeBorderOpacity);
        Button clearIcons=btn("Clear cached favorite icons");form.addView(clearIcons);
        clearIcons.setOnClickListener(v->clearFavoriteIcons());
        scroll.addView(form);
        new android.app.AlertDialog.Builder(this).setTitle("Home page customization").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(d,w)->{
                homeShowLogo=showLogo.isChecked();homeShowSearch=showSearch.isChecked();homeShowFavorites=showFavorites.isChecked();
                homeColumns=Integer.parseInt(columnOptions[columns.getSelectedItemPosition()]);
                homeIconSizeDp=Integer.parseInt(iconSizes[icons.getSelectedItemPosition()]);
                homeIconStyle=styleValues[iconStyle.getSelectedItemPosition()];
                homeLogoText=logoText.getText().toString().trim();if(homeLogoText.isEmpty())homeLogoText="A B Browser";
                homeBackgroundColor=normalizeHomeColor(backgroundColor.getText().toString(),homeBackgroundColor);
                homeBackgroundUrl=normalizeHomeBackgroundUrl(backgroundUrl.getText().toString());
                homeIconColor=normalizeHomeColor(iconColor.getText().toString(),homeIconColor);
                homeTileHeightDp=80+tileHeight.getProgress();homeCornerRadiusDp=cornerRadius.getProgress();
                homeBorderWidthDp=borderWidth.getProgress();homeBorderOpacity=borderOpacity.getProgress();
                getSharedPreferences(PREFS,MODE_PRIVATE).edit()
                    .putBoolean(KEY_HOME_SHOW_LOGO,homeShowLogo).putBoolean(KEY_HOME_SHOW_SEARCH,homeShowSearch).putBoolean(KEY_HOME_SHOW_FAVORITES,homeShowFavorites)
                    .putInt(KEY_HOME_COLUMNS,homeColumns).putInt(KEY_HOME_ICON_SIZE,homeIconSizeDp).putString(KEY_HOME_ICON_STYLE,homeIconStyle)
                    .putString(KEY_HOME_LOGO_TEXT,homeLogoText).putString(KEY_HOME_BACKGROUND_COLOR,homeBackgroundColor).putString(KEY_HOME_BACKGROUND_URL,homeBackgroundUrl)
                    .putString(KEY_HOME_ICON_COLOR,homeIconColor).putInt(KEY_HOME_TILE_HEIGHT,homeTileHeightDp).putInt(KEY_HOME_CORNER_RADIUS,homeCornerRadiusDp)
                    .putInt(KEY_HOME_BORDER_WIDTH,homeBorderWidthDp).putInt(KEY_HOME_BORDER_OPACITY,homeBorderOpacity).apply();
                Tab selected=getSelectedTab();if(selected!=null&&isHomePageUrl(selected.url))renderHomePage(selected);
                toast("Home page settings saved");
            }).show();
    }

    private boolean handleHomePageAction(Uri uri){
        String action=uri.getHost();
        if("add".equalsIgnoreCase(action)){showBookmarkEditor("","",null);return true;}
        if("settings".equalsIgnoreCase(action)){showHomePageSettings();return true;}
        if("edit".equalsIgnoreCase(action)){
            String target=uri.getQueryParameter("url");
            for(HistoryEntry e:bookmarks)if(target!=null&&target.equals(e.url)){showBookmarkEditor(e.url,e.title,e);return true;}
            return true;
        }
        return true;
    }

    private void showReadingOptions(){
        Tab t=getSelectedTab();if(t==null)return;
        t.readingControlsVisible=!t.readingControlsVisible;
        if(!t.readingControlsVisible)t.autoScrollEnabled=false;
        t.autoScrollTouchActive=false;updateAutoScrollScheduler();
        applyReadingControlsForSelectedTab();persistState();
    }
    private void buildReadingControlsOverlay(){
        readingControlsOverlay=new ReadingControlsLayout(this);readingControlsOverlay.setOrientation(LinearLayout.VERTICAL);
        readingControlsOverlay.setGravity(android.view.Gravity.CENTER_HORIZONTAL);readingControlsOverlay.setPadding(dp(4),dp(3),dp(4),dp(3));
        readingControlButtons.clear();
        readingControlsBackground=new android.graphics.drawable.GradientDrawable();
        readingControlsBackground.setCornerRadius(dp(13));readingControlsBackground.setStroke(dp(1),0x66FFFFFF);
        readingControlsOverlay.setBackground(readingControlsBackground);readingControlsOverlay.setElevation(dp(12));
        applyReadingControlsOpacity();

        readingScreenButton=new ImageButton(this);readingScreenButton.setImageResource(R.drawable.ic_screen_on);
        readingScreenButton.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);readingScreenButton.setColorFilter(0xFFFFFFFF);
        readingScreenButton.setBackgroundColor(0x00000000);readingScreenButton.setPadding(dp(5),dp(3),dp(5),dp(3));
        readingControlButtons.add(readingScreenButton);
        readingSpeedBar=new android.widget.SeekBar(this);readingSpeedBar.setMax(ReadingControlsPolicy.SPEED_MAX);
        readingSpeedBar.setContentDescription("Auto-scroll speed, reading safe range");
        readingPlayButton=readingControlButton();readingControlButtons.add(readingPlayButton);
        readingDirectionButton=readingControlButton();readingControlButtons.add(readingDirectionButton);
        readingSettingsButton=readingControlButton();readingSettingsButton.setText("⚙");readingSettingsButton.setTextSize(18);
        readingSettingsButton.setContentDescription("Reading control settings");
        readingCloseButton=readingControlButton();readingCloseButton.setText("✕");readingCloseButton.setTextSize(18);
        readingCloseButton.setContentDescription("Close reading controls");
        readingControlButtons.add(readingCloseButton);
        readingControlsOverlay.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(dp(readingControlsWidthDp),-2,android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=dp(16);tabHost.addView(readingControlsOverlay,lp);
        tabHost.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->constrainReadingControlsPosition());
        readingControlsOverlay.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->constrainReadingControlsPosition());

        readingScreenButton.setOnClickListener(v->{Tab t=getSelectedTab();if(t!=null){t.keepScreenOn=!t.keepScreenOn;applyKeepScreenOn();applyReadingControlsForSelectedTab();persistState();}});
        readingPlayButton.setOnClickListener(v->{Tab t=getSelectedTab();if(t!=null){t.autoScrollEnabled=!t.autoScrollEnabled;t.autoScrollTouchActive=false;updateAutoScrollScheduler();applyReadingControlsForSelectedTab();persistState();}});
        readingDirectionButton.setOnClickListener(v->{Tab t=getSelectedTab();if(t!=null){t.autoScrollReverse=!t.autoScrollReverse;applyReadingControlsForSelectedTab();persistState();}});
        readingSettingsButton.setOnClickListener(v->showReadingControlsSettings());
        readingCloseButton.setOnClickListener(v->showReadingOptions());
        readingSpeedBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar bar,int progress,boolean fromUser){if(fromUser){Tab t=getSelectedTab();if(t!=null){t.autoScrollSpeed=ReadingControlsPolicy.speedForProgress(progress,readingSpeedMin,readingSpeedMax);updateAutoScrollScheduler();}}}
            public void onStartTrackingTouch(android.widget.SeekBar bar){}
            public void onStopTrackingTouch(android.widget.SeekBar bar){persistState();}
        });
        rebuildReadingControlsLayout();
    }
    private TextView readingControlButton(){
        TextView v=new TextView(this);v.setTextColor(0xFFFFFFFF);v.setTextSize(16);v.setGravity(android.view.Gravity.CENTER);
        v.setPadding(0,0,0,0);v.setBackgroundColor(0x00000000);return v;
    }
    private LinearLayout.LayoutParams readingButtonLayoutParams(){
        return new LinearLayout.LayoutParams(dp(ReadingControlsPolicy.BUTTON_WIDTH_DP),dp(42));
    }
    private LinearLayout readingControlsRow(int orientation){
        LinearLayout row=new LinearLayout(this);row.setOrientation(orientation);row.setGravity(android.view.Gravity.CENTER_VERTICAL);return row;
    }
    private boolean readingButtonSelected(int bit){
        return (readingControlsButtonMask&bit)!=0;
    }
    private java.util.ArrayList<View> visibleReadingControlButtons(){
        java.util.ArrayList<View> visible=new java.util.ArrayList<>();
        if(readingButtonSelected(ReadingControlsPolicy.BUTTON_SCREEN))visible.add(readingScreenButton);
        if(readingButtonSelected(ReadingControlsPolicy.BUTTON_PLAY))visible.add(readingPlayButton);
        if(readingButtonSelected(ReadingControlsPolicy.BUTTON_DIRECTION))visible.add(readingDirectionButton);
        if(readingButtonSelected(ReadingControlsPolicy.BUTTON_CLOSE))visible.add(readingCloseButton);
        return visible;
    }
    private void rebuildReadingControlsLayout(){
        if(readingControlsOverlay==null||readingSpeedBar==null)return;
        for(View button:readingControlButtons)detachFromParent(button);
        detachFromParent(readingSettingsButton);detachFromParent(readingSpeedBar);readingControlsOverlay.removeAllViews();
        int position=ReadingControlsPolicy.sanitizeSliderPosition(readingControlsSliderPosition);
        int buttonsPerRow=ReadingControlsPolicy.sanitizeButtonsPerRow(readingControlsButtonsPerRow);
        if(position==ReadingControlsPolicy.SLIDER_INLINE){
            LinearLayout row=readingControlsRow(LinearLayout.HORIZONTAL);
            // Keep the original order where possible, but never wrap Settings.
            if(readingButtonSelected(ReadingControlsPolicy.BUTTON_SCREEN))row.addView(readingScreenButton,readingButtonLayoutParams());
            row.addView(readingSpeedBar,new LinearLayout.LayoutParams(0,dp(42),1f));
            if(readingButtonSelected(ReadingControlsPolicy.BUTTON_PLAY))row.addView(readingPlayButton,readingButtonLayoutParams());
            if(readingButtonSelected(ReadingControlsPolicy.BUTTON_DIRECTION))row.addView(readingDirectionButton,readingButtonLayoutParams());
            row.addView(readingSettingsButton,readingButtonLayoutParams());
            if(readingButtonSelected(ReadingControlsPolicy.BUTTON_CLOSE))row.addView(readingCloseButton,readingButtonLayoutParams());
            readingControlsOverlay.addView(row,new LinearLayout.LayoutParams(-1,-2));readingControlsOverlay.requestLayout();return;
        }
        LinearLayout sliderRow=readingControlsRow(LinearLayout.HORIZONTAL);
        sliderRow.addView(readingSpeedBar,new LinearLayout.LayoutParams(0,dp(42),1f));
        sliderRow.addView(readingSettingsButton,readingButtonLayoutParams());
        LinearLayout buttonsBox=new LinearLayout(this);buttonsBox.setOrientation(LinearLayout.VERTICAL);buttonsBox.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        java.util.ArrayList<View> visibleButtons=visibleReadingControlButtons();
        for(int start=0;start<visibleButtons.size();start+=buttonsPerRow){
            LinearLayout row=readingControlsRow(LinearLayout.HORIZONTAL);row.setGravity(android.view.Gravity.CENTER_HORIZONTAL|android.view.Gravity.CENTER_VERTICAL);
            int end=Math.min(visibleButtons.size(),start+buttonsPerRow);
            for(int i=start;i<end;i++)row.addView(visibleButtons.get(i),readingButtonLayoutParams());
            buttonsBox.addView(row,new LinearLayout.LayoutParams(-1,dp(42)));
        }
        if(position==ReadingControlsPolicy.SLIDER_TOP){
            readingControlsOverlay.addView(sliderRow,new LinearLayout.LayoutParams(-1,-2));
            if(buttonsBox.getChildCount()>0)readingControlsOverlay.addView(buttonsBox,new LinearLayout.LayoutParams(-1,-2));
        }else{
            if(buttonsBox.getChildCount()>0)readingControlsOverlay.addView(buttonsBox,new LinearLayout.LayoutParams(-1,-2));
            readingControlsOverlay.addView(sliderRow,new LinearLayout.LayoutParams(-1,-2));
        }
        readingControlsOverlay.requestLayout();
    }
    private void applyReadingControlsOpacity(){
        if(readingControlsBackground==null)return;
        int alpha=Math.round(255f*ReadingControlsPolicy.sanitizeOpacity(readingControlsOpacity)/100f);
        readingControlsBackground.setColor((alpha<<24)|0x0020252B);
    }
    private TextView readingSettingsLabel(String text){
        TextView label=new TextView(this);label.setText(text);label.setTextSize(14);label.setTextColor(0xFF263238);label.setPadding(0,dp(7),0,0);return label;
    }
    private LinearLayout readingSettingsField(String label,EditText input){
        LinearLayout field=new LinearLayout(this);field.setOrientation(LinearLayout.VERTICAL);field.addView(readingSettingsLabel(label));
        field.addView(input,new LinearLayout.LayoutParams(-1,dp(52)));return field;
    }
    private EditText readingSpeedInput(String value){
        EditText input=new EditText(this);input.setSingleLine(true);input.setText(value);input.setSelectAllOnFocus(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);return input;
    }
    private android.widget.Spinner readingSettingsSpinner(String[] values,int selected){
        android.widget.Spinner spinner=new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);spinner.setAdapter(adapter);spinner.setSelection(selected);return spinner;
    }
    private void showReadingControlsSettings(){
        final int[] selectedOpacity={readingControlsOpacity},selectedWidth={readingControlsWidthDp};
        final int[] selectedPosition={readingControlsSliderPosition},selectedButtons={readingControlsButtonsPerRow};
        final int[] selectedMask={ReadingControlsPolicy.sanitizeButtonMask(readingControlsButtonMask)};
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(20),dp(12),dp(20),dp(4));
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.setFillViewport(true);scroll.addView(box);

        box.addView(readingSettingsLabel("Speed range (0–100)"));
        LinearLayout speedRow=new LinearLayout(this);speedRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText minInput=readingSpeedInput(Float.toString(readingSpeedMin)),maxInput=readingSpeedInput(Float.toString(readingSpeedMax));
        minInput.setContentDescription("Minimum auto-scroll speed");maxInput.setContentDescription("Maximum auto-scroll speed");
        speedRow.addView(readingSettingsField("From",minInput),new LinearLayout.LayoutParams(0,-2,1f));
        speedRow.addView(readingSettingsField("To",maxInput),new LinearLayout.LayoutParams(0,-2,1f));
        box.addView(speedRow,new LinearLayout.LayoutParams(-1,-2));

        TextView opacityValue=readingSettingsLabel("Bar opacity: "+selectedOpacity[0]+"%");box.addView(opacityValue);
        android.widget.SeekBar opacityBar=new android.widget.SeekBar(this);opacityBar.setMax(100);opacityBar.setProgress(selectedOpacity[0]);
        opacityBar.setContentDescription("Reading bar opacity");box.addView(opacityBar,new LinearLayout.LayoutParams(-1,dp(52)));
        opacityBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int progress,boolean fromUser){selectedOpacity[0]=progress;opacityValue.setText("Bar opacity: "+progress+"%");}
            public void onStartTrackingTouch(android.widget.SeekBar b){}
            public void onStopTrackingTouch(android.widget.SeekBar b){}
        });

        TextView widthValue=readingSettingsLabel("Bar width: "+selectedWidth[0]+" dp");box.addView(widthValue);
        android.widget.SeekBar widthBar=new android.widget.SeekBar(this);
        widthBar.setMax(ReadingControlsPolicy.MAX_WIDTH_DP-ReadingControlsPolicy.MIN_WIDTH_DP);
        widthBar.setProgress(selectedWidth[0]-ReadingControlsPolicy.MIN_WIDTH_DP);widthBar.setContentDescription("Reading bar width");
        box.addView(widthBar,new LinearLayout.LayoutParams(-1,dp(52)));
        widthBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int progress,boolean fromUser){selectedWidth[0]=ReadingControlsPolicy.MIN_WIDTH_DP+progress;widthValue.setText("Bar width: "+selectedWidth[0]+" dp");}
            public void onStartTrackingTouch(android.widget.SeekBar b){}
            public void onStopTrackingTouch(android.widget.SeekBar b){}
        });

        box.addView(readingSettingsLabel("Layout"));
        android.widget.Spinner layoutSpinner=readingSettingsSpinner(new String[]{"One line: slider + buttons","Slider above buttons","Slider below buttons"},selectedPosition[0]);
        box.addView(layoutSpinner,new LinearLayout.LayoutParams(-1,dp(52)));
        box.addView(readingSettingsLabel("Buttons per row (separate slider layouts)"));
        android.widget.Spinner buttonsSpinner=readingSettingsSpinner(new String[]{"1 button per row","2 buttons per row","3 buttons per row","4 buttons per row"},selectedButtons[0]-1);
        buttonsSpinner.setEnabled(selectedPosition[0]!=ReadingControlsPolicy.SLIDER_INLINE);box.addView(buttonsSpinner,new LinearLayout.LayoutParams(-1,dp(52)));

        final Runnable updateMinimumWidth=()->{
            int minimum=ReadingControlsPolicy.minimumWidthDp(selectedPosition[0],selectedButtons[0],selectedMask[0]);
            if(selectedWidth[0]<minimum){selectedWidth[0]=minimum;widthBar.setProgress(minimum-ReadingControlsPolicy.MIN_WIDTH_DP);}
            widthValue.setText("Bar width: "+selectedWidth[0]+" dp");
        };
        box.addView(readingSettingsLabel("Optional buttons"));
        box.addView(readingSettingsLabel("Settings ⚙ is always shown next to the speed slider."));
        final int[] buttonBits={ReadingControlsPolicy.BUTTON_SCREEN,ReadingControlsPolicy.BUTTON_PLAY,ReadingControlsPolicy.BUTTON_DIRECTION,ReadingControlsPolicy.BUTTON_CLOSE};
        final String[] buttonNames={"Keep screen on","Play / pause auto-scroll","Reverse scroll direction","Close reading controls"};
        for(int i=0;i<buttonNames.length;i++){
            final int bit=buttonBits[i];android.widget.CheckBox check=new android.widget.CheckBox(this);
            check.setText(buttonNames[i]);check.setTextSize(14);check.setChecked((selectedMask[0]&bit)!=0);
            check.setOnCheckedChangeListener((buttonView,isChecked)->{
                if(isChecked)selectedMask[0]|=bit;else selectedMask[0]&=~bit;
                updateMinimumWidth.run();
            });
            box.addView(check,new LinearLayout.LayoutParams(-1,-2));
        }
        layoutSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View view,int which,long id){
                selectedPosition[0]=which;buttonsSpinner.setEnabled(which!=ReadingControlsPolicy.SLIDER_INLINE);updateMinimumWidth.run();
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        buttonsSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> parent,View view,int which,long id){
                selectedButtons[0]=which+1;updateMinimumWidth.run();
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent){}
        });
        updateMinimumWidth.run();

        final android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Reading control settings").setView(scroll)
            .setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            float min=Float.NaN,max=Float.NaN;
            try{min=Float.parseFloat(minInput.getText().toString().trim().replace(',','.'));max=Float.parseFloat(maxInput.getText().toString().trim().replace(',','.'));}catch(NumberFormatException ignored){}
            if(!ReadingControlsPolicy.isValidSpeedValue(min)){minInput.setError("Enter a number from 0 to 100");minInput.requestFocus();return;}
            if(!ReadingControlsPolicy.isValidSpeedValue(max)){maxInput.setError("Enter a number from 0 to 100");maxInput.requestFocus();return;}
            if(max<=min){maxInput.setError("Maximum must be greater than minimum");maxInput.requestFocus();return;}
            selectedWidth[0]=Math.max(selectedWidth[0],ReadingControlsPolicy.minimumWidthDp(selectedPosition[0],selectedButtons[0],selectedMask[0]));
            readingSpeedMin=min;readingSpeedMax=max;
            readingControlsOpacity=ReadingControlsPolicy.sanitizeOpacity(selectedOpacity[0]);readingControlsWidthDp=ReadingControlsPolicy.sanitizeWidth(selectedWidth[0]);
            readingControlsSliderPosition=ReadingControlsPolicy.sanitizeSliderPosition(selectedPosition[0]);readingControlsButtonsPerRow=ReadingControlsPolicy.sanitizeButtonsPerRow(selectedButtons[0]);
            readingControlsButtonMask=ReadingControlsPolicy.sanitizeButtonMask(selectedMask[0]);
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_READING_CONTROLS_OPACITY,readingControlsOpacity)
                .putInt(KEY_READING_CONTROLS_WIDTH,readingControlsWidthDp).putInt(KEY_READING_CONTROLS_BUTTONS_PER_ROW,readingControlsButtonsPerRow)
                .putInt(KEY_READING_CONTROLS_BUTTON_MASK,readingControlsButtonMask)
                .putInt(KEY_READING_CONTROLS_SLIDER_POSITION,readingControlsSliderPosition).putFloat(KEY_READING_SPEED_MIN,readingSpeedMin)
                .putFloat(KEY_READING_SPEED_MAX,readingSpeedMax).apply();
            for(Tab tab:tabs)tab.autoScrollSpeed=ReadingControlsPolicy.sanitizeSpeed(tab.autoScrollSpeed,min,max);
            rebuildReadingControlsLayout();applyReadingControlsOpacity();applyReadingControlsForSelectedTab();updateAutoScrollScheduler();persistState();dialog.dismiss();
        });
    }

    private class ReadingControlsLayout extends LinearLayout {
        ReadingControlsLayout(android.content.Context context){super(context);}
        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event){
            int action=event.getActionMasked();
            if(action==android.view.MotionEvent.ACTION_DOWN){beginReadingControlsDrag(event);return false;}
            if(!readingDragPointerDown)return false;
            if(action==android.view.MotionEvent.ACTION_MOVE&&shouldStartReadingControlsDrag(event)){readingControlsDragging=true;return true;}
            if((action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)&&readingControlsDragging)return true;
            if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)readingDragPointerDown=false;
            return readingControlsDragging;
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event){
            int action=event.getActionMasked();
            if(action==android.view.MotionEvent.ACTION_DOWN){beginReadingControlsDrag(event);return true;}
            if(!readingDragPointerDown)return false;
            if(action==android.view.MotionEvent.ACTION_MOVE){
                if(!readingControlsDragging&&shouldStartReadingControlsDrag(event))readingControlsDragging=true;
                if(readingControlsDragging)moveReadingControls(event);return true;
            }
            if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL){
                if(readingControlsDragging){moveReadingControls(event);finishReadingControlsDrag();}
                else{readingDragPointerDown=false;performClick();}
                return true;
            }
            return true;
        }
    }
    private float dragDownX,dragDownY;private int dragStartLeft,dragStartTop;
    private boolean readingControlsDragging,readingDragPointerDown,readingDragFromSlider,readingControlsConstraining;
    private boolean shouldStartReadingControlsDrag(android.view.MotionEvent event){
        float dx=event.getRawX()-dragDownX,dy=event.getRawY()-dragDownY;
        // Horizontal slider drags adjust speed; vertical drags can move the bar.
        boolean horizontalSliderGesture=readingDragFromSlider&&Math.abs(dx)>=Math.abs(dy);
        int slop=android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        return !horizontalSliderGesture&&(Math.abs(dx)>slop||Math.abs(dy)>slop);
    }
    private void beginReadingControlsDrag(android.view.MotionEvent event){
        readingDragPointerDown=true;readingControlsDragging=false;readingDragFromSlider=false;
        if(readingSpeedBar!=null){
            int[] sliderPos=new int[2];readingSpeedBar.getLocationOnScreen(sliderPos);float x=event.getRawX(),y=event.getRawY();
            readingDragFromSlider=x>=sliderPos[0]&&x<sliderPos[0]+readingSpeedBar.getWidth()&&y>=sliderPos[1]&&y<sliderPos[1]+readingSpeedBar.getHeight();
        }
        int[] pos=new int[2],parentPos=new int[2];readingControlsOverlay.getLocationOnScreen(pos);tabHost.getLocationOnScreen(parentPos);
        dragStartLeft=pos[0]-parentPos[0];dragStartTop=pos[1]-parentPos[1];dragDownX=event.getRawX();dragDownY=event.getRawY();
    }
    private void moveReadingControls(android.view.MotionEvent event){
        if(tabHost==null||readingControlsOverlay==null)return;
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)readingControlsOverlay.getLayoutParams();
        int maxLeft=tabHost.getWidth()>0?Math.max(0,tabHost.getWidth()-readingControlsOverlay.getWidth()):Integer.MAX_VALUE;
        int maxTop=tabHost.getHeight()>0?Math.max(0,tabHost.getHeight()-readingControlsOverlay.getHeight()):Integer.MAX_VALUE;
        lp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
        lp.leftMargin=Math.max(0,Math.min(maxLeft,dragStartLeft+Math.round(event.getRawX()-dragDownX)));
        lp.topMargin=Math.max(0,Math.min(maxTop,dragStartTop+Math.round(event.getRawY()-dragDownY)));
        lp.rightMargin=0;lp.bottomMargin=0;readingControlsOverlay.setLayoutParams(lp);
    }
    private void finishReadingControlsDrag(){
        Tab t=getSelectedTab();
        if(t!=null){
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)readingControlsOverlay.getLayoutParams();float density=getResources().getDisplayMetrics().density;
            t.readingControlsX=Math.max(0,Math.round(lp.leftMargin/density));t.readingControlsY=Math.max(0,Math.round(lp.topMargin/density));persistState();
        }
        readingControlsDragging=false;readingDragPointerDown=false;readingDragFromSlider=false;
    }
    private void constrainReadingControlsPosition(){
        if(readingControlsOverlay==null||tabHost==null||readingControlsDragging||readingControlsConstraining)return;
        readingControlsConstraining=true;
        try{
            updateReadingControlsWidth();Tab t=getSelectedTab();
            if(t==null||!t.readingControlsVisible||t.readingControlsX<0||t.readingControlsY<0)return;
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)readingControlsOverlay.getLayoutParams();
            int width=lp.width>0?lp.width:readingControlsOverlay.getWidth(),height=lp.height>0?lp.height:readingControlsOverlay.getHeight();
            int x=dp(t.readingControlsX),y=dp(t.readingControlsY);
            if(tabHost.getWidth()>0)x=Math.min(x,Math.max(0,tabHost.getWidth()-width));
            if(tabHost.getHeight()>0)y=Math.min(y,Math.max(0,tabHost.getHeight()-height));
            int gravity=android.view.Gravity.TOP|android.view.Gravity.START;
            if(lp.leftMargin!=x||lp.topMargin!=y||lp.gravity!=gravity){
                lp.gravity=gravity;lp.leftMargin=x;lp.topMargin=y;lp.rightMargin=0;lp.bottomMargin=0;readingControlsOverlay.setLayoutParams(lp);
            }
        }finally{readingControlsConstraining=false;}
    }
    private void updateReadingControlsWidth(){
        if(readingControlsOverlay==null||tabHost==null)return;
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)readingControlsOverlay.getLayoutParams();
        int requested=ReadingControlsPolicy.sanitizeWidth(readingControlsWidthDp),minimum=ReadingControlsPolicy.minimumWidthDp(readingControlsSliderPosition,readingControlsButtonsPerRow,readingControlsButtonMask);
        int width=dp(Math.max(requested,minimum));
        if(tabHost.getWidth()>0)width=Math.min(width,Math.max(0,tabHost.getWidth()-dp(16)));
        if(lp.width!=width){lp.width=width;readingControlsOverlay.setLayoutParams(lp);}
    }
    private void applyReadingControlsForSelectedTab(){
        if(readingControlsOverlay==null)return;Tab t=getSelectedTab();
        if(t==null||!t.readingControlsVisible){readingControlsOverlay.setVisibility(View.GONE);return;}
        updateReadingControlsWidth();readingControlsOverlay.setVisibility(View.VISIBLE);applyReadingControlsOpacity();
        readingScreenButton.setAlpha(t.keepScreenOn?1f:0.45f);
        readingScreenButton.setContentDescription(t.keepScreenOn?"Screen On: on. Tap to turn off":"Screen On: off. Tap to keep screen on");
        readingPlayButton.setText(t.autoScrollEnabled?"Ⅱ":"▶");
        readingPlayButton.setContentDescription(t.autoScrollEnabled?"Pause auto-scroll":"Start auto-scroll");
        readingDirectionButton.setText(t.autoScrollReverse?"↑":"↓");
        readingDirectionButton.setContentDescription(t.autoScrollReverse?"Scroll up":"Scroll down");
        readingSpeedBar.setContentDescription("Auto-scroll speed from "+readingSpeedMin+" to "+readingSpeedMax);
        readingSpeedBar.setProgress(ReadingControlsPolicy.progressForSpeed(t.autoScrollSpeed,readingSpeedMin,readingSpeedMax));
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)readingControlsOverlay.getLayoutParams();
        if(t.readingControlsX>=0&&t.readingControlsY>=0){
            int width=lp.width>0?lp.width:readingControlsOverlay.getWidth(),height=lp.height>0?lp.height:readingControlsOverlay.getHeight();
            int x=dp(t.readingControlsX),y=dp(t.readingControlsY);
            if(tabHost.getWidth()>0)x=Math.min(x,Math.max(0,tabHost.getWidth()-width));
            if(tabHost.getHeight()>0)y=Math.min(y,Math.max(0,tabHost.getHeight()-height));
            lp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;lp.leftMargin=x;lp.topMargin=y;lp.rightMargin=0;lp.bottomMargin=0;
        }else{lp.gravity=android.view.Gravity.BOTTOM|android.view.Gravity.CENTER_HORIZONTAL;lp.leftMargin=0;lp.topMargin=0;lp.rightMargin=0;lp.bottomMargin=dp(16);}
        readingControlsOverlay.setLayoutParams(lp);readingControlsOverlay.bringToFront();readingControlsOverlay.post(()->constrainReadingControlsPosition());
    }
    private void applyKeepScreenOn(){
        Tab t=getSelectedTab();if(t!=null&&t.keepScreenOn)getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void showFullScreenOptions(){
        String[] modes={"Normal","Via immersive full screen"};
        int selected=fullScreenMode==4?1:0;
        new android.app.AlertDialog.Builder(this).setTitle("Full screen").setSingleChoiceItems(modes,selected,(d,w)->{
            fullScreenMode=w==1?4:0;buttonsHidden=(fullScreenMode==4);
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_FULLSCREEN_MODE,fullScreenMode).apply();
            applyFullScreenMode();d.dismiss();
        }).setNegativeButton("Close",null).show();
    }

    private void applyFullScreenMode(){
        if(getWindow()==null||getWindow().getDecorView()==null)return;
        android.view.Window window=getWindow();
        View decor=window.getDecorView();
        boolean immersive=fullScreenMode==4&&!keyboardVisible;
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window,!immersive);
        androidx.core.view.WindowInsetsControllerCompat controller=androidx.core.view.WindowCompat.getInsetsController(window,decor);
        controller.setSystemBarsBehavior(androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        int systemBars=androidx.core.view.WindowInsetsCompat.Type.statusBars()|androidx.core.view.WindowInsetsCompat.Type.navigationBars();
        if(Build.VERSION.SDK_INT>=21){
            int barColor=immersive?android.graphics.Color.TRANSPARENT:0xFF000000;
            window.setStatusBarColor(barColor);window.setNavigationBarColor(barColor);
        }
        if(Build.VERSION.SDK_INT>=29){
            window.setStatusBarContrastEnforced(!immersive);
            window.setNavigationBarContrastEnforced(!immersive);
        }
        if(immersive){
            controller.setAppearanceLightStatusBars(true);
            controller.setAppearanceLightNavigationBars(true);
            decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|
                View.SYSTEM_UI_FLAG_FULLSCREEN|
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            controller.hide(systemBars);
        }else{
            decor.setSystemUiVisibility(0);
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(false);
            controller.show(systemBars);
        }
        if(toolbar!=null)toolbar.setVisibility(buttonsHidden?View.GONE:View.VISIBLE);
        if(controlsToggle!=null)controlsToggle.setVisibility(immersive&&buttonsHidden?View.VISIBLE:View.GONE);
    }

    private void hideBrowserButtons(){buttonsHidden=true;toolbar.setVisibility(View.GONE);progress.setVisibility(View.GONE);controlsToggle.setVisibility(View.VISIBLE);}
    private void showBrowserButtons(){buttonsHidden=false;toolbar.setVisibility(View.VISIBLE);controlsToggle.setVisibility(View.GONE);applyToolbarPosition();}
    private void setCompactToolbar(boolean compact){
        compactToolbar=compact;
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(KEY_COMPACT_TOOLBAR,compact).apply();
        applyCompactToolbar();
        toast(compact?"Address and navigation merged":"Address and navigation separated");
    }
    private void detachFromParent(View view){
        if(view!=null&&view.getParent() instanceof android.view.ViewGroup)
            ((android.view.ViewGroup)view.getParent()).removeView(view);
    }

    private void applyCompactToolbar(){
        if(toolbar==null||addressRow==null||nav==null||mergedRow==null||goButton==null)return;
        detachFromParent(goButton);
        detachFromParent(addressRow);
        detachFromParent(nav);
        detachFromParent(mergedRow);
        if(compactToolbar){
            nav.addView(goButton,0,new LinearLayout.LayoutParams(0,dp(46),1));
            mergedRow.removeAllViews();
            mergedRow.addView(addressRow,new LinearLayout.LayoutParams(0,dp(46),1));
            mergedRow.addView(nav,new LinearLayout.LayoutParams(dp(navigationWidthDp),dp(46)));
            int tabIndex=toolbar.indexOfChild(tabScroll);
            toolbar.addView(mergedRow,Math.max(0,tabIndex));
            for(int i=0;i<nav.getChildCount();i++)
                nav.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,dp(46),1));
        }else{
            addressRow.addView(goButton,new LinearLayout.LayoutParams(dp(58),dp(46)));
            toolbar.addView(addressRow,0);
            toolbar.addView(nav,toolbar.indexOfChild(tabScroll)+1);
            for(int i=0;i<nav.getChildCount();i++)
                nav.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,dp(40),1));
        }
    }

    private void setToolbarBottom(boolean bottom) {
        toolbarBottom=bottom;
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(KEY_TOOLBAR_BOTTOM,bottom).apply();
        applyToolbarPosition();
        toast(bottom?"Toolbar moved to bottom":"Toolbar moved to top");
    }

    private void applyToolbarPosition() {
        if(rootLayout==null||toolbar==null)return;
        rootLayout.removeView(toolbar);
        if(toolbarBottom)rootLayout.addView(toolbar,rootLayout.getChildCount());
        else rootLayout.addView(toolbar,0);
    }

    private void installKeyboardToolbarHandling(){
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootLayout,(view,insets)->{
            setKeyboardVisible(insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()));
            return insets;
        });
        rootLayout.getViewTreeObserver().addOnGlobalLayoutListener(()->{
            android.graphics.Rect visible=new android.graphics.Rect();
            rootLayout.getWindowVisibleDisplayFrame(visible);
            int total=rootLayout.getRootView().getHeight();
            setKeyboardVisible(total-visible.bottom>dp(180));
        });
        androidx.core.view.ViewCompat.requestApplyInsets(rootLayout);
    }

    private void setKeyboardVisible(boolean visible){
        if(keyboardVisible==visible)return;
        keyboardVisible=visible;
        updatePasswordSuggestionsVisibility();
        applyFullScreenMode();
    }

    private void showNotificationMethods() {
        String[] methods={
            "1. Open notification page in Chrome",
            "2. Try Chrome-installed PWA",
            "3. Check Trusted Web Activity verification",
            "4. Keep using A B WebView",
            "5. Native Firebase push integration"
        };
        new android.app.AlertDialog.Builder(this)
            .setTitle("Notification methods")
            .setItems(methods,(dialog,which)->{
                if(which==0){
                    openInChrome("https://sahaifalnoor.com/#bell");
                }else if(which==1){
                    new android.app.AlertDialog.Builder(this)
                        .setTitle("Chrome PWA method")
                        .setMessage("This opens the website in Chrome. If Chrome offers Install app / Add to Home screen, install it there and allow notifications. This uses Chrome's own push support; it does not turn the A B WebView into a push-capable browser.")
                        .setPositiveButton("Open Chrome",(d,w)->openInChrome("https://sahaifalnoor.com/#bell"))
                        .setNegativeButton("Cancel",null).show();
                }else if(which==2){
                    new android.app.AlertDialog.Builder(this)
                        .setTitle("Trusted Web Activity check")
                        .setMessage("A Trusted Web Activity can use Chrome's PWA and push infrastructure while appearing app-like. The website must publish a Digital Asset Links file that explicitly authorizes this app's package name and signing-certificate fingerprint. Open that verification file to inspect whether the site owner has configured it. If it is missing or does not list this app, TWA cannot be enabled from the browser alone.")
                        .setPositiveButton("Open verification file",(d,w)->openInChrome("https://sahaifalnoor.com/.well-known/assetlinks.json"))
                        .setNegativeButton("Cancel",null).show();
                }else if(which==3){
                    new android.app.AlertDialog.Builder(this)
                        .setTitle("A B WebView")
                        .setMessage("Normal browsing remains available here, but Android WebView does not provide the standard Web Push API needed for background PWA notifications. Changing notification permission alone cannot add that capability.")
                        .setPositiveButton("OK",null).show();
                }else{
                    new android.app.AlertDialog.Builder(this)
                        .setTitle("Native Firebase push")
                        .setMessage("This requires Sahaif Al Noor's website owner or backend to integrate Firebase Cloud Messaging and register this app's device token. A B Browser cannot subscribe to the site's existing Web Push service or generate notifications without that server support.")
                        .setPositiveButton("OK",null).show();
                }
            }).setNegativeButton("Close",null).show();
    }

    private void openInChrome(String url) {
        android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_VIEW,Uri.parse(url));
        intent.setPackage("com.android.chrome");
        try{startActivity(intent);}
        catch(Exception e){
            intent.setPackage(null);
            try{startActivity(android.content.Intent.createChooser(intent,"Open website"));}
            catch(Exception ignored){toast("No browser is available to open this page");}
        }
    }

    private void loadSavedState() {
        android.content.SharedPreferences p=getSharedPreferences(PREFS,MODE_PRIVATE);
        selectedTab=p.getInt(KEY_SELECTED,0);
        try {
            org.json.JSONArray a=new org.json.JSONArray(p.getString(KEY_TABS,"[]"));
            for(int i=0;i<a.length()&&i<MAX_TABS;i++){
                org.json.JSONObject o=a.optJSONObject(i); if(o==null)continue;
                Tab t=new Tab(null);
                t.id=o.optString("id",t.id);
                t.local=o.optBoolean("local",false);
                t.sharedSession=o.optBoolean("sharedSession",true);
                t.url=o.optString("url","https://www.google.com/");
                t.title=o.optString("title","New tab");
                t.scrollY=Math.max(0,o.optInt("scrollY",0));t.restoreScroll=t.scrollY>0;
                t.readingControlsVisible=o.optBoolean("readingControlsVisible",false);
                t.loadImages=o.optBoolean("loadImages",true);t.nightMode=o.optBoolean("nightMode",false);
                t.autoScrollEnabled=o.optBoolean("autoScrollEnabled",false);
                t.autoScrollReverse=o.optBoolean("autoScrollReverse",false);
                t.keepScreenOn=o.optBoolean("keepScreenOn",false);
                t.autoScrollSpeed=ReadingControlsPolicy.sanitizeSpeed((float)o.optDouble("autoScrollSpeed",ReadingControlsPolicy.DEFAULT_SPEED),readingSpeedMin,readingSpeedMax);
                t.readingControlsX=o.optInt("readingControlsX",-1);t.readingControlsY=o.optInt("readingControlsY",-1);
                tabs.add(t);
            }
        } catch(Exception ignored) {}
        try {
            org.json.JSONArray a=new org.json.JSONArray(p.getString(KEY_BOOKMARKS,"[]"));
            for(int i=0;i<a.length();i++){
                org.json.JSONObject o=a.optJSONObject(i);if(o==null)continue;
                bookmarks.add(new HistoryEntry(o.optString("url",""),o.optString("title",""),o.optLong("time",0),o.optString("folder",""),o.optString("iconUrl","")));
            }
        } catch(Exception ignored) {}
        try {
            org.json.JSONArray folders=new org.json.JSONArray(p.getString(KEY_BOOKMARK_FOLDERS,"[]"));
            for(int i=0;i<folders.length();i++){String name=folders.optString(i,"").trim();if(!name.isEmpty()&&!bookmarkFolders.contains(name))bookmarkFolders.add(name);}
        } catch(Exception ignored) {}
        try {
            org.json.JSONArray a=new org.json.JSONArray(p.getString(KEY_HISTORY,"[]"));
            for(int i=0;i<a.length()&&i<MAX_HISTORY;i++){
                org.json.JSONObject o=a.optJSONObject(i); if(o==null)continue;
                history.add(new HistoryEntry(o.optString("url",""),o.optString("title",""),
                    o.optLong("time",0)));
            }
        } catch(Exception ignored) {}
    }

    private void persistState() {
        if (standaloneMode || suppressPersistState) return;
        try {
            org.json.JSONArray a=new org.json.JSONArray();
            for(Tab t:tabs){
                if(t.view!=null){String live=t.view.getUrl();if(live!=null)t.url=isHomePageUrl(live)?HOME_URL:live;t.scrollY=Math.max(0,t.view.getScrollY());}
                org.json.JSONObject o=new org.json.JSONObject();
                o.put("id",t.id); o.put("local",t.local); o.put("sharedSession",t.sharedSession);
                o.put("url",t.url); o.put("title",t.title);o.put("scrollY",t.scrollY);
                o.put("readingControlsVisible",t.readingControlsVisible);o.put("loadImages",t.loadImages);o.put("nightMode",t.nightMode);o.put("autoScrollEnabled",t.autoScrollEnabled);
                o.put("autoScrollReverse",t.autoScrollReverse);o.put("keepScreenOn",t.keepScreenOn);
                o.put("autoScrollSpeed",ReadingControlsPolicy.sanitizeSpeed(t.autoScrollSpeed,readingSpeedMin,readingSpeedMax));o.put("readingControlsX",t.readingControlsX);o.put("readingControlsY",t.readingControlsY);
                a.put(o);
            }
            org.json.JSONArray h=new org.json.JSONArray();
            int from=Math.max(0,history.size()-MAX_HISTORY);
            for(int i=from;i<history.size();i++){
                HistoryEntry e=history.get(i); org.json.JSONObject o=new org.json.JSONObject();
                o.put("url",e.url); o.put("title",e.title); o.put("time",e.time); h.put(o);
            }
            org.json.JSONArray bm=new org.json.JSONArray();
            for(HistoryEntry e:bookmarks){org.json.JSONObject o=new org.json.JSONObject();o.put("url",e.url);o.put("title",e.title);o.put("time",e.time);o.put("folder",e.folder);o.put("iconUrl",e.iconUrl);bm.put(o);}
            org.json.JSONArray bf=new org.json.JSONArray();for(String folder:bookmarkFolders)bf.put(folder);
            getSharedPreferences(PREFS,MODE_PRIVATE).edit()
                .putString(KEY_TABS,a.toString()).putInt(KEY_SELECTED,selectedTab)
                .putString(KEY_HISTORY,h.toString()).putString(KEY_BOOKMARKS,bm.toString())
                .putString(KEY_BOOKMARK_FOLDERS,bf.toString()).apply();
        } catch(Exception e) { android.util.Log.w("ABBrowser","Could not save browser state",e); }
    }

    private void createTab(String url, boolean load) { createTab(url,load,true); }

    private void createTab(String url, boolean load, boolean select) {
        if(tabs.size()>=MAX_TABS){toast("Maximum 20 tabs");return;}
        int previousSelection=selectedTab;
        Tab t=new Tab(null); t.url=url;t.autoScrollSpeed=ReadingControlsPolicy.sanitizeSpeed(t.autoScrollSpeed,readingSpeedMin,readingSpeedMax); tabs.add(t);
        if(select)selectedTab=tabs.size()-1;else selectedTab=previousSelection;
        VpnTabs.learn(t.id, Uri.parse(url).getHost());
        createWebView(t); showSelectedTab(); refreshTabs();
        if(load)loadTabUrl(t,url);
        persistState();
    }

    private String profileNameFor(Tab t) {
        return t.sharedSession ? Profile.DEFAULT_PROFILE_NAME : "ab_tab_" + t.id;
    }

    private CookieManager cookieManagerFor(Tab t) {
        try {
            if (multiProfileSupported) {
                Profile p = t == null || t.sharedSession
                    ? ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME)
                    : ProfileStore.getInstance().getOrCreateProfile(profileNameFor(t));
                if (p != null) return p.getCookieManager();
            }
        } catch (Throwable e) {
            android.util.Log.w("ABBrowser", "Profile cookie manager unavailable", e);
        }
        return CookieManager.getInstance();
    }

    private void createWebView(Tab t) {
        WebView v=new WebView(this);
        if (multiProfileSupported && !t.sharedSession) {
            ProfileStore.getInstance().getOrCreateProfile(profileNameFor(t));
            WebViewCompat.setProfile(v, profileNameFor(t)); // must be before any other WebView operation
        }
        t.view=v;
        tabHost.addView(v,new android.widget.FrameLayout.LayoutParams(-1,-1));
        if(progressContainer!=null)progressContainer.bringToFront();
        if(controlsToggle!=null)controlsToggle.bringToFront();
        if(passwordSuggestionsBar!=null)passwordSuggestionsBar.bringToFront();
        web=v; setupWeb();
        v.setOnTouchListener((view,event)->{onWebTouchForReadingControls(v,event);return false;});
        v.setVisibility(View.GONE);
        if(tabs.indexOf(t)==selectedTab)v.setVisibility(View.VISIBLE);
    }

    private void showSelectedTab() {
        if(tabs.isEmpty()){web=null;return;}
        selectedTab=Math.max(0,Math.min(selectedTab,tabs.size()-1));
        Tab selected=tabs.get(selectedTab);
        if(selected.view==null){
            if(selected.url==null||selected.url.isEmpty())selected.url=HOME_URL;
            VpnTabs.learn(selected.id,Uri.parse(selected.url).getHost());
            VpnTabs.sync();
            createWebView(selected);
            loadTabUrl(selected,selected.url);
        }
        for(int i=0;i<tabs.size();i++){
            Tab t=tabs.get(i);
            if(t.view!=null)t.view.setVisibility(i==selectedTab?View.VISIBLE:View.GONE);
        }
        web=selected.view;
        if (selected.local) reloadHelperTabIfNeeded(selected);
        if(web!=null){
            applyWebsiteSettings(web,web.getUrl());
            String currentUrl=web.getUrl();
            address.setText(isHomePageUrl(selected.url)||isHomePageUrl(currentUrl)?"Home":(currentUrl!=null?currentUrl:selected.url));
        }
        refreshTabs();
        applyReadingControlsForSelectedTab();applyKeepScreenOn();updateAutoScrollScheduler();
        VpnTabs.sync();persistState();
    }

    private android.graphics.drawable.GradientDrawable tabCardBackground(int color,int strokeColor,int strokeWidth){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);shape.setCornerRadius(dp(12));shape.setStroke(dp(strokeWidth),strokeColor);
        return shape;
    }

    private void refreshTabs() {
        if(tabsRow==null)return;
        tabsRow.removeAllViews();
        int normalFill=0xFFFFFFFF;
        for(int i=0;i<tabs.size();i++){
            final int index=i; Tab t=tabs.get(i);
            String label=t.title==null||t.title.trim().isEmpty()?"Tab "+(i+1):t.title.trim();
            int fill=t.local?localTabColor:normalFill;
            int edge=i==selectedTab?(t.local?0xFF1676B8:0xFF64748B):(t.local?0xFF79BFEA:0xFFD8DEE6);
            LinearLayout item=new LinearLayout(this);
            item.setOrientation(0);item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            item.setPadding(dp(7),0,dp(3),0);
            item.setBackground(tabCardBackground(fill,edge,i==selectedTab?2:1));
            item.setElevation(dp(i==selectedTab?3:1));
            View indicator=new View(this);
            android.graphics.drawable.GradientDrawable dot=new android.graphics.drawable.GradientDrawable();
            dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setColor(i==selectedTab?0xFF176FA8:(t.local?0xFF4A9DCE:0xFF9AA5B1));
            indicator.setBackground(dot);
            LinearLayout.LayoutParams dotLp=new LinearLayout.LayoutParams(dp(7),dp(7));
            dotLp.rightMargin=dp(6);
            item.addView(indicator,dotLp);

            TextView title=new TextView(this);
            title.setText(label);title.setTextColor(0xFF17212B);title.setTextSize(11.5f);
            title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setGravity(android.view.Gravity.CENTER_VERTICAL);
            title.setContentDescription(label);
            item.addView(title,new LinearLayout.LayoutParams(0,-1,1));

            TextView menuButton=new TextView(this);
            menuButton.setText("⋮");menuButton.setTextSize(20);menuButton.setTextColor(0xFF344454);
            menuButton.setGravity(android.view.Gravity.CENTER);
            menuButton.setBackgroundResource(android.R.color.transparent);
            menuButton.setContentDescription("Tab options");
            item.addView(menuButton,new LinearLayout.LayoutParams(dp(27),-1));
            menuButton.setOnClickListener(v->showTabMenu(index,menuButton));
            item.setOnClickListener(v->{selectedTab=index;showSelectedTab();});
            item.setTag(index);
            item.setOnLongClickListener(v->{
                android.content.ClipData data=android.content.ClipData.newPlainText("ab-tab-index",String.valueOf(index));
                android.view.View.DragShadowBuilder shadow=new android.view.View.DragShadowBuilder(item);
                if(Build.VERSION.SDK_INT>=24)v.startDragAndDrop(data,shadow,v,0);else v.startDrag(data,shadow,v,0);
                return true;
            });
            item.setOnDragListener((target,event)->handleTabDrag(target,event));
            tabsRow.setOnDragListener((target,event)->handleTabDrag(target,event));
            item.setContentDescription((t.local?"Helper route":"Default route")+", "+label);
            LinearLayout.LayoutParams itemLp=new LinearLayout.LayoutParams(dp(154),dp(40));
            itemLp.setMargins(dp(3),dp(1),dp(3),dp(1));
            tabsRow.addView(item,itemLp);
        }
        TextView add=new TextView(this);add.setText("+");add.setTextSize(23);add.setTextColor(0xFF344454);
        add.setGravity(android.view.Gravity.CENTER);
        add.setBackground(tabCardBackground(0xFFFFFFFF,0xFFD8DEE6,1));
        add.setOnClickListener(v->createTab(HOME_URL,true));
        LinearLayout.LayoutParams addLp=new LinearLayout.LayoutParams(dp(42),dp(40));
        addLp.setMargins(dp(3),dp(1),dp(5),dp(1));
        tabsRow.addView(add,addLp);
    }

    private boolean handleTabDrag(View target,android.view.DragEvent event){
        if(event.getAction()==android.view.DragEvent.ACTION_DRAG_STARTED)
            return event.getClipDescription()!=null&&event.getClipDescription().hasMimeType("text/plain");
        if(event.getAction()==android.view.DragEvent.ACTION_DRAG_LOCATION)return true;
        if(event.getAction()==android.view.DragEvent.ACTION_DROP){
            try{
                int from=Integer.parseInt(event.getClipData().getItemAt(0).getText().toString()),to=-1;
                if(target==tabsRow){
                    float x=event.getX();
                    for(int i=0;i<tabsRow.getChildCount();i++){
                        View child=tabsRow.getChildAt(i);
                        if(child!=null&&child.getTag() instanceof Integer&&x<child.getX()+child.getWidth()/2f){to=(Integer)child.getTag();break;}
                    }
                    if(to<0)to=tabs.size()-1;
                }else if(target.getTag() instanceof Integer)to=(Integer)target.getTag();
                if(from>=0&&from<tabs.size()&&to>=0&&to<tabs.size()&&from!=to){
                    Tab moved=tabs.remove(from);tabs.add(to,moved);
                    if(selectedTab==from)selectedTab=to;
                    else if(from<selectedTab&&to>=selectedTab)selectedTab--;
                    else if(from>selectedTab&&to<=selectedTab)selectedTab++;
                    persistState();refreshTabs();showSelectedTab();toast("Tab moved");
                }
            }catch(Exception e){recordBrowserEvent("TAB_REORDER_ERROR "+e);}
            return true;
        }
        return event.getAction()==android.view.DragEvent.ACTION_DRAG_ENDED;
    }

    private VpnTabs.Snapshot buildVpnSnapshot() {
        VpnTabs.Snapshot snapshot=new VpnTabs.Snapshot();
        if(selectedTab>=0&&selectedTab<tabs.size()){
            Tab current=tabs.get(selectedTab);
            snapshot.currentId=current.id;
            snapshot.currentLocal=current.local;
        }
        for(Tab t:tabs){
            if(t.local){
                snapshot.localIds.add(t.id);
                if(t.view!=null)snapshot.liveLocalIds.add(t.id);
            }
        }
        return snapshot;
    }

    private void showTabMenu(int index,View anchor) {
        if(index<0||index>=tabs.size())return;
        Tab tab=tabs.get(index);
        android.widget.PopupMenu menu=new android.widget.PopupMenu(this,anchor);
        menu.getMenu().add(multiProfileSupported
                ? (tab.sharedSession ? "Use separate session" : "Use shared session")
                : "Separate sessions unsupported by this WebView")
            .setEnabled(multiProfileSupported)
            .setOnMenuItemClickListener(item->{setSessionMode(index,!tab.sharedSession);return true;});
        menu.getMenu().add("Site permissions for this tab")
            .setOnMenuItemClickListener(item->{showSitePermissionSettings(tab.id);return true;});
        menu.getMenu().add(tab.local?"Turn Helper OFF for this tab":"Turn Helper ON for this tab")
            .setOnMenuItemClickListener(item->{
                tab.local=!tab.local;
                tab.helperReloadedUrl="";
                persistState();
                refreshTabs();
                VpnTabs.sync();
                if(tab.local && tab.view!=null) tab.view.postDelayed(()->reloadHelperTabIfNeeded(tab),600L);

                return true;
            });
        if(tab.local)menu.getMenu().add("Change Helper tab color")
            .setOnMenuItemClickListener(item->{showLocalTabColorPicker();return true;});
        if(index!=selectedTab)menu.getMenu().add("Switch to this tab")
            .setOnMenuItemClickListener(item->{selectedTab=index;showSelectedTab();return true;});
        menu.getMenu().add("Close tab").setOnMenuItemClickListener(item->{closeTab(index);return true;});
        menu.show();
    }

    private void showLocalTabColorPicker(){
        float[] hsv=new float[3];android.graphics.Color.colorToHSV(localTabColor,hsv);
        android.widget.LinearLayout panel=new android.widget.LinearLayout(this);panel.setOrientation(1);panel.setPadding(dp(20),dp(14),dp(20),dp(4));
        TextView preview=new TextView(this);preview.setText("Helper-routed tabs");preview.setTextColor(0xFF17212B);preview.setGravity(android.view.Gravity.CENTER);preview.setTextSize(14);preview.setPadding(dp(12),dp(12),dp(12),dp(12));
        Runnable paint=()->preview.setBackground(tabCardBackground(android.graphics.Color.HSVToColor(hsv),0xFF1676B8,2));paint.run();
        panel.addView(preview,new android.widget.LinearLayout.LayoutParams(-1,dp(54)));
        String[] names={"Hue","Saturation","Brightness"};int[] max={360,100,100};
        for(int i=0;i<3;i++){
            final int component=i;TextView caption=new TextView(this);caption.setText(names[i]);panel.addView(caption);
            android.widget.SeekBar bar=new android.widget.SeekBar(this);bar.setMax(max[i]);bar.setProgress(Math.round(hsv[i]*(i==0?360:100)));panel.addView(bar);
            bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(android.widget.SeekBar b,int p,boolean from){hsv[component]=p/(float)max[component];paint.run();}
                public void onStartTrackingTouch(android.widget.SeekBar b){}
                public void onStopTrackingTouch(android.widget.SeekBar b){}
            });
        }
        new android.app.AlertDialog.Builder(this).setTitle("Helper tab color").setView(panel)
            .setPositiveButton("Apply",(d,w)->{localTabColor=android.graphics.Color.HSVToColor(hsv);getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_LOCAL_TAB_COLOR,localTabColor).apply();refreshTabs();toast("Helper tab color updated");})
            .setNegativeButton("Cancel",null).show();
    }

    private void setSessionMode(int index, boolean shared) {
        if (index < 0 || index >= tabs.size()) return;
        if (!shared && !multiProfileSupported) {
            toast("Separate sessions are not supported by this Android System WebView.");
            return;
        }
        Tab t = tabs.get(index);
        if (t.sharedSession == shared) return;
        if (t.view != null) {
            String current = t.view.getUrl();
            if (current != null && !current.isEmpty()) t.url = current;
            t.view.stopLoading();
            tabHost.removeView(t.view);
            t.view.destroy();
            t.view = null;
        }
        t.sharedSession = shared;
        // A dormant background tab remains dormant after changing its session mode.
        // showSelectedTab() creates it only if it is the selected tab.
        showSelectedTab();
        refreshTabs();
        persistState();
        toast(shared ? "Tab now uses the shared session" : "Tab now has its own separate session");
    }

    private void showVpnHelperInfo() {
        boolean installed=VpnTabs.helperInstalled(this);
        String message="A B uses one WebView proxy shared by every tab. Helper routing is best-effort domain routing, not strict per-tab isolation. Android cannot identify every background and service-worker request by tab, so shared domains may stay on the direct connection. Avoid mixing the same site between Helper and regular tabs when strict separation matters.\\n\\n"+
            "• Known domains used by Helper tabs may be routed through A B Helper's tunnel.\\n"+
            "• Domains also used by regular tabs stay direct, except configured Helper service domains.\\n"+
            "• Unknown domains use A B's direct connection until learned.\\n"+
            "• Some background/service-worker traffic cannot be guaranteed to follow a tab's route setting.\\n\\n"+
            "To use Helper routing, install A B Helper and open it once. In your network app's per-app routing settings, exclude A B Browser (a.br) from the tunnel and keep A B Helper (a.br.helper) included. Then turn Helper ON for the tabs that should use the tunneled connection. Regular tabs use A B's direct connection.\\n\\n"+
            (installed?"A B Helper is installed. Confirm it is included in your network app's tunnel settings and A B Browser is excluded.":"A B Helper is not installed yet.");
        android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(this)
            .setTitle("A B Helper routing")
            .setMessage(message)
            .setNegativeButton("Close",null);
        if(installed){
            dialog.setPositiveButton("Open helper",(d,w)->openHelperApp());
            dialog.setNeutralButton("Update helper",(d,w)->installHelperApk());
        }else dialog.setPositiveButton("Install helper",(d,w)->installHelperApk());
        dialog.show();
    }

    private void openHelperApp() {
        try {
            android.content.Intent launch=getPackageManager().getLaunchIntentForPackage("a.br.helper");
            if(launch==null){toast("Open A B Helper from the app list once.");return;}
            startActivity(launch);
        } catch(Exception e) { toast("Could not open A B Helper: "+e.getMessage()); }
    }

    private void installHelperApk() {
        if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
            try {
                android.content.Intent permission=new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:"+getPackageName()));
                startActivityForResult(permission,REQUEST_INSTALL_HELPER);
            } catch(Exception e) { toast("Allow A B to install the helper, then try again."); }
            return;
        }
        try {
            java.io.File helperDir=new java.io.File(getCacheDir(),"vpn-helper");
            if(!helperDir.exists()&&!helperDir.mkdirs())throw new IOException("Cannot create helper cache folder");
            java.io.File apk=new java.io.File(helperDir,"ab-vpn-helper.apk");
            try(InputStream in=getAssets().open("helper.apk");OutputStream out=new FileOutputStream(apk)){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
            }
            Uri uri=androidx.core.content.FileProvider.getUriForFile(
                this,getPackageName()+".fileprovider",apk);
            android.content.Intent install=new android.content.Intent(android.content.Intent.ACTION_VIEW);
            install.setDataAndType(uri,"application/vnd.android.package-archive");
            install.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            install.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch(Exception e) { toast("Could not open helper installer: "+e.getMessage()); }
    }

    // File chooser and helper-install results are handled by the shared onActivityResult above.

    private void closeTab(int index) {
        if(index<0||index>=tabs.size())return;
        Tab t=tabs.remove(index);
        VpnTabs.forget(t.id);
        if(t.view!=null){tabHost.removeView(t.view);t.view.stopLoading();t.view.destroy();t.view=null;}
        if(tabs.isEmpty())createTab(HOME_URL,true);
        else {
            if(index<selectedTab)selectedTab--;
            else if(index==selectedTab)selectedTab=Math.min(index,tabs.size()-1);
            showSelectedTab();
        }
        persistState();
    }


    private void addBookmark(){
        if(web==null||web.getUrl()==null){toast("No page to bookmark");return;}
        showBookmarkEditor(web.getUrl(),web.getTitle(),null);
    }

    private void showBookmarkImportExport(){
        String[] actions={"Import bookmarks","Export bookmarks"};
        new android.app.AlertDialog.Builder(this).setTitle("Import / Export bookmarks").setItems(actions,(d,which)->{
            android.content.Intent intent;
            if(which==0){
                intent=new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
                intent.setType("text/html");
                intent.putExtra(android.content.Intent.EXTRA_MIME_TYPES,new String[]{"text/html","application/xhtml+xml","text/plain","application/octet-stream"});
                startActivityForResult(intent,REQUEST_IMPORT_BOOKMARKS);
            }else{
                intent=new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
                intent.setType("text/html");
                intent.putExtra(android.content.Intent.EXTRA_TITLE,"A-B-Bookmarks.html");
                startActivityForResult(intent,REQUEST_EXPORT_BOOKMARKS);
            }
        }).setNegativeButton("Cancel",null).show();
    }

    private String escapeBookmarkHtml(String value){
        return android.text.Html.escapeHtml(value==null?"":value);
    }

    private void exportBookmarksTo(Uri uri){
        try{
            String quote=String.valueOf((char)34);
            StringBuilder out=new StringBuilder("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=").append(quote)
                .append("Content-Type").append(quote).append(" CONTENT=").append(quote).append("text/html; charset=UTF-8")
                .append(quote).append(">\n<TITLE>A B Bookmarks</TITLE><H1>Bookmarks</H1><DL><p>\n");
            for(HistoryEntry e:bookmarks)if(e.folder==null||e.folder.isEmpty())
                out.append("<DT><A HREF=").append(quote).append(escapeBookmarkHtml(e.url)).append(quote)
                    .append(e.iconUrl.isEmpty()?"":" ICON="+quote+escapeBookmarkHtml(e.iconUrl)+quote).append(">")
                    .append(escapeBookmarkHtml(e.title)).append("</A>\n");
            for(String folder:bookmarkFolders){
                out.append("<DT><H3>").append(escapeBookmarkHtml(folder)).append("</H3><DL><p>\n");
                for(HistoryEntry e:bookmarks)if(folder.equals(e.folder))
                    out.append("<DT><A HREF=").append(quote).append(escapeBookmarkHtml(e.url)).append(quote)
                        .append(e.iconUrl.isEmpty()?"":" ICON="+quote+escapeBookmarkHtml(e.iconUrl)+quote).append(">")
                        .append(escapeBookmarkHtml(e.title)).append("</A>\n");
                out.append("</DL><p>\n");
            }
            out.append("</DL><p>\n");
            try(java.io.OutputStream stream=getContentResolver().openOutputStream(uri)){
                if(stream==null)throw new java.io.IOException("Cannot open selected file");
                stream.write(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));stream.flush();
            }
            toast("Bookmarks exported");
        }catch(Exception e){toast("Export failed: "+e.getMessage());}
    }

    private void importBookmarksFrom(Uri uri){
        try(java.io.InputStream stream=getContentResolver().openInputStream(uri)){
            if(stream==null)throw new java.io.IOException("Cannot open selected file");
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            byte[] buffer=new byte[8192];int count;while((count=stream.read(buffer))>0)bytes.write(buffer,0,count);
            String html=new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.UTF_8);
            String quote=String.valueOf((char)34);
            String pattern="(?is)<H3[^>]*>(.*?)</H3>|<DL[^>]*>|</DL>|<A[^>]*HREF="+quote+"([^"+quote+"]+)"+quote+"[^>]*>(.*?)</A>";
            java.util.regex.Matcher m=java.util.regex.Pattern.compile(pattern).matcher(html);
            java.util.ArrayDeque<String> folderStack=new java.util.ArrayDeque<>();
            String pendingFolder="",currentFolder="";int added=0;
            while(m.find()){
                String tag=m.group();
                if(m.group(1)!=null){pendingFolder=android.text.Html.fromHtml(m.group(1)).toString().trim();}
                else if(tag.regionMatches(true,0,"<DL",0,3)){
                    folderStack.push(currentFolder);
                    if(!pendingFolder.isEmpty()){
                        currentFolder=pendingFolder;
                        if(!bookmarkFolders.contains(currentFolder))bookmarkFolders.add(currentFolder);
                    }
                    pendingFolder="";
                }else if(tag.regionMatches(true,0,"</DL",0,4)){
                    currentFolder=folderStack.isEmpty()?"":folderStack.pop();
                }else if(m.group(2)!=null){
                    String url=android.text.Html.fromHtml(m.group(2)).toString().trim();
                    String title=android.text.Html.fromHtml(m.group(3).replaceAll("(?is)<[^>]*>","")).toString().trim();
                    if(url.startsWith("http://")||url.startsWith("https://")){
                        boolean duplicate=false;
                        for(HistoryEntry e:bookmarks)if(url.equals(e.url)){duplicate=true;break;}
                        if(!duplicate){
                            java.util.regex.Matcher iconMatch=java.util.regex.Pattern.compile("(?is)\\bICON\\s*=\\s*"+quote+"([^"+quote+"]*)"+quote).matcher(tag);
                            String iconUrl=iconMatch.find()?normalizeHomeBackgroundUrl(android.text.Html.fromHtml(iconMatch.group(1)).toString().trim()):"";
                            bookmarks.add(new HistoryEntry(url,title.isEmpty()?url:title,System.currentTimeMillis(),currentFolder,iconUrl));
                            added++;
                        }
                    }
                }
            }
            persistState();refreshHomePageIfVisible();toast(added+" bookmarks imported");
        }catch(Exception e){toast("Import failed: "+e.getMessage());}
    }

    private void refreshHomePageIfVisible(){
        Tab t=getSelectedTab();if(t!=null&&isHomePageUrl(t.url))renderHomePage(t);
    }

    private void showPasswordManager(){
        try{
            org.json.JSONArray all=PasswordVault.all(this);
            java.util.ArrayList<JSONObject> entries=new java.util.ArrayList<>();
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();
            for(int i=0;i<all.length();i++){
                JSONObject item=all.optJSONObject(i);if(item==null)continue;
                entries.add(item);
                String host=Uri.parse(item.optString("origin","")).getHost();
                labels.add((host==null?item.optString("origin"):host)+"\n"+item.optString("username",""));
            }
            android.app.AlertDialog.Builder dialog=new android.app.AlertDialog.Builder(this)
                .setTitle("Saved passwords")
                .setItems(labels.toArray(new String[0]),(d,which)->{if(which>=0&&which<entries.size())showPasswordActions(entries.get(which));})
                .setPositiveButton("Add password",(d,w)->showPasswordEditor("","",""))
                .setNegativeButton("Close",null);
            if(entries.isEmpty())dialog.setMessage("No saved passwords yet. Sign in to an HTTPS website and choose Save when A B asks, or add one manually.");
            dialog.show();
        }catch(Exception e){toast("Could not open passwords: "+e.getMessage());}
    }

    private void showPasswordActions(JSONObject entry){
        String[] actions={"Copy username","Copy password","Edit","Delete"};
        new android.app.AlertDialog.Builder(this).setTitle(entry.optString("origin"))
            .setItems(actions,(d,which)->{
                String username=entry.optString("username",""),password=entry.optString("password","");
                if(which==0)copyToClipboard("Username",username,"Username copied");
                else if(which==1)copyToClipboard("Password",password,"Password copied");
                else if(which==2)showPasswordEditor(entry.optString("origin"),username,password);
                else if(which==3)new android.app.AlertDialog.Builder(this).setMessage("Delete this saved password?")
                    .setNegativeButton("Cancel",null).setPositiveButton("Delete",(x,y)->{
                        try{PasswordVault.delete(this,entry.optString("id"));toast("Password deleted");}
                        catch(Exception e){toast("Could not delete password: "+e.getMessage());}
                    }).show();
            }).setNegativeButton("Close",null).show();
    }

    private void showPasswordEditor(String origin,String username,String password){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18),dp(8),dp(18),dp(4));
        EditText site=new EditText(this);site.setSingleLine(true);site.setHint("Website origin (https://example.com or http://example.com)");site.setText(origin);
        EditText user=new EditText(this);user.setSingleLine(true);user.setHint("Username");user.setText(username);
        EditText pass=new EditText(this);pass.setSingleLine(true);pass.setHint("Password");
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);pass.setText(password);
        form.addView(site);form.addView(user);form.addView(pass);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Password entry").setView(form)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(x->dialog.getButton(-1).setOnClickListener(v->{
            String originValue=site.getText().toString().trim(),usernameValue=user.getText().toString(),passwordValue=pass.getText().toString();
            try{
                Uri parsed=Uri.parse(originValue);
                if((!"https".equalsIgnoreCase(parsed.getScheme())&&!"http".equalsIgnoreCase(parsed.getScheme()))||parsed.getHost()==null||parsed.getPath()!=null&&!parsed.getPath().isEmpty()&&!"/".equals(parsed.getPath())){
                    site.setError("Enter a valid HTTP or HTTPS website origin");return;
                }
                PasswordVault.put(this,parsed.getScheme()+"://"+parsed.getAuthority(),usernameValue,passwordValue);
                toast("Password saved");dialog.dismiss();
            }catch(Exception e){pass.setError(e.getMessage()==null?"Could not save password":e.getMessage());}
        }));
        dialog.show();
    }

    private void showBackupRestore(){
        String[] actions={"Create backup","Restore backup"};
        new android.app.AlertDialog.Builder(this).setTitle("Backup / Restore").setItems(actions,(d,which)->{
            if(which==0)new android.app.AlertDialog.Builder(this).setTitle("Password backup warning")
                .setMessage("The backup includes saved passwords in readable form so it can be restored on another device. Anyone with the file can read them. Keep it somewhere private.")
                .setNegativeButton("Cancel",null).setPositiveButton("Continue",(x,y)->{
                    android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);intent.setType("application/json");
                    intent.putExtra(android.content.Intent.EXTRA_TITLE,"A-B-Backup.json");startActivityForResult(intent,REQUEST_EXPORT_BACKUP);
                }).show();
            else{
                android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);intent.setType("application/json");
                intent.putExtra(android.content.Intent.EXTRA_MIME_TYPES,new String[]{"application/json","text/plain","application/octet-stream"});
                startActivityForResult(intent,REQUEST_IMPORT_BACKUP);
            }
        }).setNegativeButton("Close",null).show();
    }

    private JSONObject createBackupJson() throws Exception{
        JSONObject root=new JSONObject(),state=new JSONObject();
        for(java.util.Map.Entry<String,?> entry:getSharedPreferences(PREFS,MODE_PRIVATE).getAll().entrySet()){
            Object value=entry.getValue();
            if(value instanceof String||value instanceof Boolean||value instanceof Integer||value instanceof Long||value instanceof Double||value instanceof Float)
                state.put(entry.getKey(),value);
        }
        root.put("format","ab-browser-backup-v1");root.put("createdAt",System.currentTimeMillis());
        root.put("browserState",state);root.put("helperHosts",VpnTabs.exportHosts());
        root.put("passwords",PasswordVault.all(this));
        return root;
    }

    private void exportBackupTo(Uri uri){
        try{
            byte[] data=createBackupJson().toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try(java.io.OutputStream stream=getContentResolver().openOutputStream(uri)){
                if(stream==null)throw new java.io.IOException("Cannot open selected file");
                stream.write(data);stream.flush();
            }
            toast("Backup created");
        }catch(Exception e){toast("Backup failed: "+e.getMessage());}
    }

    private void importBackupFrom(Uri uri){
        try(java.io.InputStream stream=getContentResolver().openInputStream(uri)){
            if(stream==null)throw new java.io.IOException("Cannot open selected file");
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            byte[] buffer=new byte[8192];int count;while((count=stream.read(buffer))>0){if(bytes.size()+count>20*1024*1024)throw new java.io.IOException("Backup is too large");bytes.write(buffer,0,count);}
            JSONObject root=new JSONObject(new String(bytes.toByteArray(),java.nio.charset.StandardCharsets.UTF_8));
            if(!"ab-browser-backup-v1".equals(root.optString("format")))throw new java.io.IOException("This is not an A B backup");
            JSONObject state=root.optJSONObject("browserState");if(state==null)throw new java.io.IOException("Backup settings are missing");
            org.json.JSONArray passwords=root.optJSONArray("passwords");if(passwords==null)passwords=new org.json.JSONArray();
            PasswordVault.replaceAll(this,passwords);
            VpnTabs.importHosts(root.optString("helperHosts","{}"));
            android.content.SharedPreferences.Editor editor=getSharedPreferences(PREFS,MODE_PRIVATE).edit().clear();
            java.util.Iterator<String> keys=state.keys();
            while(keys.hasNext()){
                String key=keys.next();Object value=state.opt(key);
                if(value instanceof String)editor.putString(key,(String)value);
                else if(value instanceof Boolean)editor.putBoolean(key,(Boolean)value);
                else if(value instanceof Integer)editor.putInt(key,(Integer)value);
                else if(value instanceof Long)editor.putLong(key,(Long)value);
                else if(value instanceof Double)editor.putFloat(key,((Double)value).floatValue());
            }
            if(!editor.commit())throw new java.io.IOException("Could not restore browser settings");
            toast("Backup restored. Reopening A B…");
            suppressPersistState=true;recreate();
        }catch(Exception e){toast("Restore failed: "+e.getMessage());}
    }

    private void showBookmarks(){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(12),dp(8),dp(12),dp(4));
        Spinner folderFilter=new Spinner(this);
        java.util.ArrayList<String> filters=new java.util.ArrayList<>();filters.add("All bookmarks");filters.add("Root folder");filters.addAll(bookmarkFolders);
        android.widget.ArrayAdapter<String> filterAdapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,filters);
        filterAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);folderFilter.setAdapter(filterAdapter);
        ListView list=new ListView(this);panel.addView(folderFilter,new LinearLayout.LayoutParams(-1,dp(48)));
        panel.addView(list,new LinearLayout.LayoutParams(-1,dp(300),1));
        LinearLayout folderActions=new LinearLayout(this);folderActions.setOrientation(LinearLayout.HORIZONTAL);
        Button newFolder=btn("New folder"),manageFolders=btn("Manage folders"),importExport=btn("Import / Export");
        folderActions.addView(newFolder,new LinearLayout.LayoutParams(0,dp(46),1));
        folderActions.addView(manageFolders,new LinearLayout.LayoutParams(0,dp(46),1));
        folderActions.addView(importExport,new LinearLayout.LayoutParams(0,dp(46),1));panel.addView(folderActions);
        importExport.setOnClickListener(v->showBookmarkImportExport());
        java.util.ArrayList<HistoryEntry> visible=new java.util.ArrayList<>();
        Runnable refresh=()->{
            visible.clear();String filter=(String)folderFilter.getSelectedItem();
            for(HistoryEntry e:bookmarks){
                if("All bookmarks".equals(filter)||(filter!=null&&("Root folder".equals(filter)?e.folder.isEmpty():filter.equals(e.folder))))visible.add(e);
            }
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();
            for(HistoryEntry e:visible)labels.add((e.title==null||e.title.trim().isEmpty()?e.url:e.title)+"\n"+e.url);
            list.setAdapter(new android.widget.ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));
        };
        folderFilter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,View v,int pos,long id){refresh.run();}
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        list.setOnItemClickListener((p,v,pos,id)->{if(pos>=0&&pos<visible.size())openBookmark(visible.get(pos));});
        list.setOnItemLongClickListener((p,v,pos,id)->{if(pos>=0&&pos<visible.size())showBookmarkActions(visible.get(pos));return true;});
        newFolder.setOnClickListener(v->showCreateBookmarkFolderDialog(()->{filters.clear();filters.add("All bookmarks");filters.add("Root folder");filters.addAll(bookmarkFolders);filterAdapter.notifyDataSetChanged();folderFilter.setSelection(filters.size()-1);}));
        manageFolders.setOnClickListener(v->showManageBookmarkFolders(()->{filters.clear();filters.add("All bookmarks");filters.add("Root folder");filters.addAll(bookmarkFolders);filterAdapter.notifyDataSetChanged();refresh.run();}));
        new android.app.AlertDialog.Builder(this).setTitle("Bookmarks").setView(panel)
            .setPositiveButton("Add current page",(d,w)->addBookmark()).setNegativeButton("Close",null).show();
    }

    private void openBookmark(HistoryEntry entry){
        if(web==null||entry==null)return;Tab t=findTab(web);if(t!=null)VpnTabs.learn(t.id,Uri.parse(entry.url).getHost());
        loadUrlWithWebsiteSettings(web,entry.url);
    }

    private void showBookmarkActions(HistoryEntry entry){
        String[] actions={"Open","Edit bookmark","Move to folder","Copy link","Share","Delete"};
        new android.app.AlertDialog.Builder(this).setTitle(entry.title==null||entry.title.isEmpty()?entry.url:entry.title)
            .setItems(actions,(d,which)->{
                if(which==0)openBookmark(entry);
                else if(which==1)showBookmarkEditor(entry.url,entry.title,entry);
                else if(which==2)showMoveBookmarkDialog(entry);
                else if(which==3)copyToClipboard("Bookmark URL",entry.url,"Bookmark link copied");
                else if(which==4)shareText(entry.url,"Share bookmark");
                else if(which==5)new android.app.AlertDialog.Builder(this).setMessage("Delete this bookmark?")
                    .setNegativeButton("Cancel",null).setPositiveButton("Delete",(x,y)->{bookmarks.remove(entry);persistState();toast("Bookmark deleted");}).show();
            }).setNegativeButton("Close",null).show();
    }

    private void showBookmarkEditor(String initialUrl,String initialTitle,HistoryEntry editing){
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(18),dp(8),dp(18),dp(4));
        EditText titleInput=new EditText(this);titleInput.setSingleLine(true);titleInput.setHint("Title");titleInput.setText(initialTitle==null?"":initialTitle);
        EditText urlInput=new EditText(this);urlInput.setSingleLine(true);urlInput.setHint("URL");urlInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);urlInput.setText(initialUrl==null?"":initialUrl);
        EditText iconInput=new EditText(this);iconInput.setSingleLine(true);iconInput.setHint("Custom shortcut icon URL (optional)");iconInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        if(editing!=null)iconInput.setText(editing.iconUrl);
        Spinner folder=new Spinner(this);java.util.ArrayList<String> choices=new java.util.ArrayList<>();choices.add("Root folder");choices.addAll(bookmarkFolders);
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);folder.setAdapter(adapter);
        if(editing!=null&&bookmarkFolders.contains(editing.folder))folder.setSelection(bookmarkFolders.indexOf(editing.folder)+1);
        form.addView(titleInput);form.addView(urlInput);form.addView(iconInput);form.addView(folder);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle(editing==null?"Add bookmark":"Edit bookmark")
            .setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        dialog.setOnShowListener(v->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String url=urlInput.getText().toString().trim(),title=titleInput.getText().toString().trim();
            if(!(url.startsWith("http://")||url.startsWith("https://"))){toast("Enter a valid HTTP or HTTPS address");return;}
            String iconUrl=iconInput.getText().toString().trim();
            if(!iconUrl.isEmpty()){
                Uri iconUri=Uri.parse(iconUrl);String iconScheme=iconUri.getScheme();
                if(iconUrl.length()>2048||iconUri.getHost()==null||
                    !("http".equalsIgnoreCase(iconScheme)||"https".equalsIgnoreCase(iconScheme))){
                    toast("Custom icon must be a valid HTTP or HTTPS URL");return;
                }
                iconUrl=normalizeHomeBackgroundUrl(iconUrl);
            }
            for(HistoryEntry e:bookmarks)if(e!=editing&&url.equals(e.url)){toast("Already bookmarked");return;}
            String selectedFolder=folder.getSelectedItemPosition()<=0?"":bookmarkFolders.get(folder.getSelectedItemPosition()-1);
            if(editing==null)bookmarks.add(0,new HistoryEntry(url,title.isEmpty()?url:title,System.currentTimeMillis(),selectedFolder,iconUrl));
            else{editing.url=url;editing.title=title.isEmpty()?url:title;editing.folder=selectedFolder;editing.iconUrl=iconUrl;editing.time=System.currentTimeMillis();}
            persistState();dialog.dismiss();toast(editing==null?"Bookmark saved":"Bookmark updated");
        }));
        dialog.show();
    }

    private void showCreateBookmarkFolderDialog(Runnable onDone){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("Folder name");
        new android.app.AlertDialog.Builder(this).setTitle("New folder").setView(input).setNegativeButton("Cancel",null)
            .setPositiveButton("Create",(d,w)->{String name=input.getText().toString().trim();if(name.isEmpty())return;
                if(bookmarkFolders.contains(name)){toast("Folder already exists");return;}
                bookmarkFolders.add(name);persistState();if(onDone!=null)onDone.run();}).show();
    }

    private void showManageBookmarkFolders(Runnable onChanged){
        if(bookmarkFolders.isEmpty()){toast("No bookmark folders yet");return;}
        String[] names=bookmarkFolders.toArray(new String[0]);
        new android.app.AlertDialog.Builder(this).setTitle("Manage folders").setItems(names,(d,which)->{
            if(which<0||which>=bookmarkFolders.size())return;String oldName=bookmarkFolders.get(which);
            String[] actions={"Edit folder","Move bookmarks to root","Delete folder and bookmarks"};
            new android.app.AlertDialog.Builder(this).setTitle(oldName).setItems(actions,(x,action)->{
                if(action==0){
                    EditText input=new EditText(this);input.setSingleLine(true);input.setText(oldName);
                    new android.app.AlertDialog.Builder(this).setTitle("Edit folder").setView(input).setNegativeButton("Cancel",null)
                        .setPositiveButton("Save",(a,b)->{String name=input.getText().toString().trim();if(name.isEmpty()||(!name.equals(oldName)&&bookmarkFolders.contains(name)))return;
                            int index=bookmarkFolders.indexOf(oldName);if(index>=0)bookmarkFolders.set(index,name);
                            for(HistoryEntry e:bookmarks)if(oldName.equals(e.folder))e.folder=name;persistState();if(onChanged!=null)onChanged.run();}).show();
                }else if(action==1){
                    for(HistoryEntry e:bookmarks)if(oldName.equals(e.folder))e.folder="";
                    bookmarkFolders.remove(oldName);persistState();if(onChanged!=null)onChanged.run();
                }else if(action==2){
                    new android.app.AlertDialog.Builder(this).setMessage("Delete this folder and all bookmarks inside it?")
                        .setNegativeButton("Cancel",null).setPositiveButton("Delete",(a,b)->{
                            for(int i=bookmarks.size()-1;i>=0;i--)if(oldName.equals(bookmarks.get(i).folder))bookmarks.remove(i);
                            bookmarkFolders.remove(oldName);persistState();if(onChanged!=null)onChanged.run();
                        }).show();
                }
            }).setNegativeButton("Close",null).show();
        }).setNegativeButton("Close",null).show();
    }

    private void showMoveBookmarkDialog(HistoryEntry entry){
        java.util.ArrayList<String> choices=new java.util.ArrayList<>();choices.add("Root folder");choices.addAll(bookmarkFolders);
        String[] labels=choices.toArray(new String[0]);int selected=entry.folder.isEmpty()?0:Math.max(0,choices.indexOf(entry.folder));
        new android.app.AlertDialog.Builder(this).setTitle("Move bookmark to folder").setSingleChoiceItems(labels,selected,(d,which)->{
            entry.folder=which==0?"":choices.get(which);persistState();d.dismiss();toast("Bookmark moved");
        }).setNegativeButton("Cancel",null).show();
    }


    private void printCurrentPage(){
        if(web==null)return;
        try{
            android.print.PrintManager manager=(android.print.PrintManager)getSystemService(PRINT_SERVICE);
            String title=web.getTitle();if(title==null||title.trim().isEmpty())title="A B webpage";
            manager.print(safe(title),web.createPrintDocumentAdapter(safe(title)),
                new android.print.PrintAttributes.Builder().setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4).setResolution(new android.print.PrintAttributes.Resolution("ab","A B",300,300)).setMinMargins(android.print.PrintAttributes.Margins.NO_MARGINS).build());
        }catch(Exception e){toast("Cannot open print dialog: "+e.getMessage());}
    }

    private void shareCurrentPage(){
        if(web==null||web.getUrl()==null)return;
        android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND);
        share.setType("text/plain");share.putExtra(android.content.Intent.EXTRA_TEXT,web.getUrl());
        share.putExtra(android.content.Intent.EXTRA_SUBJECT,web.getTitle());
        startActivity(android.content.Intent.createChooser(share,"Share page"));
    }

    private void showHistory() {
        if(history.isEmpty()){toast("No browsing history yet");return;}
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        for(int i=history.size()-1;i>=0;i--){
            HistoryEntry e=history.get(i);
            labels.add((e.title==null||e.title.isEmpty()?e.url:e.title)+"\n"+e.url);
        }
        new android.app.AlertDialog.Builder(this).setTitle("Browsing history")
            .setItems(labels.toArray(new String[0]),(d,which)->{
                int index=history.size()-1-which;
                if(index>=0&&index<history.size()){
                    String u=history.get(index).url;
                    Tab current=findTab(web); if(current!=null)VpnTabs.learn(current.id,Uri.parse(u).getHost());
                    if(web!=null)loadUrlWithWebsiteSettings(web,u);
                }
            }).setNegativeButton("Close",null).show();
    }

    private void recordHistory(String url,String title) {
        if(url==null||isHomePageUrl(url)||(!url.startsWith("http://")&&!url.startsWith("https://")))return;
        if(!history.isEmpty()&&url.equals(history.get(history.size()-1).url)){
            HistoryEntry e=history.get(history.size()-1);e.title=title;e.time=System.currentTimeMillis();
        } else history.add(new HistoryEntry(url,title,System.currentTimeMillis()));
        while(history.size()>MAX_HISTORY)history.remove(0);
        persistState();
    }

    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private Button btn(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setPadding(0,0,0,0);return b;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private void navigate(String raw){
        if(web==null)return;
        String s=raw==null?"":raw.trim(); if(s.isEmpty())return;
        if(HOME_URL.equalsIgnoreCase(s)){Tab t=findTab(web);if(t!=null)renderHomePage(t);return;}
        if(!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")&&!s.startsWith("about:")){
            s=s.contains(".")&&!s.contains(" ")?"https://"+s:"https://www.google.com/search?q="+Uri.encode(s);
        }
        String scheme=Uri.parse(s).getScheme();
        if(!"http".equalsIgnoreCase(scheme)&&!"https".equalsIgnoreCase(scheme)){toast("Only HTTP and HTTPS pages are supported");return;}
        Tab current=findTab(web); if(current!=null)VpnTabs.learn(current.id,Uri.parse(s).getHost());
        loadUrlWithWebsiteSettings(web,s);
    }

    private void loadBrowserDiagnostics(){
        try{
            org.json.JSONArray saved=new org.json.JSONArray(getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY_BROWSER_DIAGNOSTICS,"[]"));
            for(int i=Math.max(0,saved.length()-200);i<saved.length();i++)browserDiagnostics.addLast(saved.optString(i));
        }catch(Exception ignored){}
    }

    private void recordBrowserEvent(String event){recordBrowserEvent(web,event);}

    private synchronized void recordBrowserEvent(WebView source,String event){
        Tab sourceTab=findTab(source);
        int tabIndex=sourceTab==null?selectedTab:tabs.indexOf(sourceTab);
        if(tabIndex<0)tabIndex=selectedTab;
        String url=source==null?"":source.getUrl(),host="";
        try{
            java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("https?://[^\\s\\\"'<>]+",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(event==null?"":event);
            if(matcher.find())host=Uri.parse(matcher.group()).getHost();
        }catch(Exception ignored){}
        if(host==null||host.isEmpty())try{host=Uri.parse(url).getHost();}catch(Exception ignored){}
        String line=new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS",java.util.Locale.US).format(new java.util.Date())
            +" epoch="+System.currentTimeMillis()
            +" tab="+(tabIndex+1)+"/"+tabs.size()+" host="+(host==null?"":host)+" "+event;
        if(line.length()>900)line=line.substring(0,900);
        if(browserDiagnostics.size()>=200)browserDiagnostics.removeFirst();
        browserDiagnostics.addLast(line);
        try{
            org.json.JSONArray a=new org.json.JSONArray();for(String item:browserDiagnostics)a.put(item);
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putString(KEY_BROWSER_DIAGNOSTICS,a.toString()).apply();
        }catch(Exception ignored){}
        android.util.Log.w("ABBrowser",line);
    }

    private void showBrowserDiagnostics(){showBrowserDiagnostics(200);}

    private void showBrowserDiagnosticsPicker(){
        android.widget.LinearLayout panel=new android.widget.LinearLayout(this);
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        panel.setPadding(dp(20),dp(12),dp(20),dp(4));
        android.widget.RadioGroup mode=new android.widget.RadioGroup(this);
        mode.setOrientation(android.widget.RadioGroup.HORIZONTAL);
        android.widget.RadioButton byLines=new android.widget.RadioButton(this);
        byLines.setText("Lines");
        byLines.setId(android.view.View.generateViewId());
        android.widget.RadioButton bySeconds=new android.widget.RadioButton(this);
        bySeconds.setText("Seconds");
        bySeconds.setId(android.view.View.generateViewId());
        mode.addView(byLines);mode.addView(bySeconds);mode.check(byLines.getId());
        android.widget.EditText amount=new android.widget.EditText(this);
        amount.setSingleLine(true);
        amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        amount.setText("50");
        amount.setSelectAllOnFocus(true);
        android.widget.TextView note=new android.widget.TextView(this);
        note.setText("Copy the most recent number of event lines.");
        note.setTextSize(13);
        panel.addView(mode);
        panel.addView(amount,new android.widget.LinearLayout.LayoutParams(-1,dp(52)));
        panel.addView(note);
        mode.setOnCheckedChangeListener((group,checkedId)->{
            boolean seconds=checkedId==bySeconds.getId();
            amount.setText(seconds?"10":"50");
            amount.setHint(seconds?"Seconds":"Lines");
            note.setText(seconds
                ?"Copy every recorded event from the last N seconds."
                :"Copy the most recent N event lines.");
        });
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle("Copy browser report")
            .setView(panel)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Copy",null)
            .create();
        dialog.setOnShowListener(v->dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String raw=amount.getText().toString().trim();
            int value;
            try{value=Integer.parseInt(raw);}catch(Exception e){amount.setError("Enter a number");return;}
            boolean seconds=mode.getCheckedRadioButtonId()==bySeconds.getId();
            int maximum=seconds?86400:200;
            if(value<1||value>maximum){amount.setError("Enter 1 to "+maximum);return;}
            if(seconds)showBrowserDiagnosticsSeconds(value);
            else showBrowserDiagnostics(value);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void showBrowserDiagnosticsSeconds(int seconds){
        long cutoff=System.currentTimeMillis()-seconds*1000L;
        StringBuilder report=new StringBuilder("A B browser diagnostics\n")
            .append("Time: ").append(new java.util.Date()).append("\n")
            .append("Time window: last ").append(seconds).append(" seconds\n")
            .append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            .append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\nApp version: ");
        try{android.content.pm.PackageInfo p=getPackageManager().getPackageInfo(getPackageName(),0);report.append(p.versionName).append(" (").append(p.versionCode).append(")");}
        catch(Exception e){report.append("unknown");}
        if(Build.VERSION.SDK_INT>=26){try{android.content.pm.PackageInfo wv=android.webkit.WebView.getCurrentWebViewPackage();report.append("\nWebView: ").append(wv==null?"unknown":wv.packageName+" "+wv.versionName);}catch(Throwable e){report.append("\nWebView: unavailable");}}
        Tab selected=getSelectedTab();
        report.append("\nCurrent URL: ").append(web==null?"none":String.valueOf(web.getUrl()))
            .append("\nSelected tab route: ").append(selected==null?"unknown":(selected.local?"Helper":"Default"))
            .append("\nHelper status: ").append(lastVpnStatus==null?"":lastVpnStatus)
            .append("\n").append(VpnTabs.diagnosticSummary())
            .append("\n").append("Manual ad filters: marked resources are stored locally")
            .append("\n\nBrowser events in last ").append(seconds).append(" seconds:\n");
        int copied=0;
        synchronized(this){
            for(String line:browserDiagnostics){
                long eventTime=browserEventTimestamp(line);
                if(eventTime>=cutoff){report.append(line).append('\n');copied++;}
            }
        }
        if(copied==0)report.append("No recorded events in this time window.");
        copyReportToClipboard("A B browser diagnostics (last "+seconds+" seconds)",report.toString(),
            "Copied "+copied+" browser events from last "+seconds+" seconds");
    }

    private long browserEventTimestamp(String line){
        if(line==null)return -1L;
        try{
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?:^|\\s)epoch=(\\d+)").matcher(line);
            if(m.find())return Long.parseLong(m.group(1));
        }catch(Exception ignored){}
        try{
            String stamp=line.substring(0,Math.min(23,line.length()));
            java.text.SimpleDateFormat format=new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS",java.util.Locale.US);
            format.setLenient(false);
            java.util.Date parsed=format.parse(stamp);
            return parsed==null?-1L:parsed.getTime();
        }catch(Exception ignored){}
        return -1L;
    }

    private void showBrowserDiagnostics(int eventLimit){
        int limit=Math.max(1,Math.min(200,eventLimit));
        StringBuilder report=new StringBuilder("A B browser diagnostics\n")
            .append("Time: ").append(new java.util.Date()).append("\n")
            .append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            .append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\nApp version: ");
        try{android.content.pm.PackageInfo p=getPackageManager().getPackageInfo(getPackageName(),0);report.append(p.versionName).append(" (").append(p.versionCode).append(")");}
        catch(Exception e){report.append("unknown");}
        if(Build.VERSION.SDK_INT>=26){try{android.content.pm.PackageInfo wv=android.webkit.WebView.getCurrentWebViewPackage();report.append("\nWebView: ").append(wv==null?"unknown":wv.packageName+" "+wv.versionName);}catch(Throwable e){report.append("\nWebView: unavailable");}}
        Tab selected=getSelectedTab();
        report.append("\nCurrent URL: ").append(web==null?"none":String.valueOf(web.getUrl()))
            .append("\nSelected tab route: ").append(selected==null?"unknown":(selected.local?"Helper":"Default"))
            .append("\nHelper status: ").append(lastVpnStatus==null?"":lastVpnStatus)
            .append("\n").append(VpnTabs.diagnosticSummary())
            .append("\n").append("Manual ad filters: marked resources are stored locally")
            .append("\n\nLast browser events (maximum ").append(limit).append("):\n");
        synchronized(this){
            if(browserDiagnostics.isEmpty())report.append("No events recorded yet.");
            else{
                int skip=Math.max(0,browserDiagnostics.size()-limit),index=0;
                for(String line:browserDiagnostics)if(index++>=skip)report.append(line).append('\n');
            }
        }
        copyReportToClipboard("A B browser diagnostics (last "+limit+")",report.toString(),"Last "+limit+" browser events copied");
    }

    private void copyReportToClipboard(String label,String reportText,String confirmation){
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(cm==null){toast("Clipboard is unavailable");return;}
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label,reportText));
        toast(confirmation);
    }

    private void recordYouTubeNetworkIssue(String issue){
        if(issue==null||issue.isEmpty())return;
        if(youtubeNetworkIssues.size()>=30)youtubeNetworkIssues.remove(0);
        youtubeNetworkIssues.add(issue);
        android.util.Log.w("ABYouTubeNetwork",issue);
    }

    private boolean isYouTubeMediaHost(String host){
        if(host==null)return false;
        String h=host.toLowerCase(java.util.Locale.ROOT);
        return h.equals("youtube.com")||h.endsWith(".youtube.com")||h.equals("googlevideo.com")||h.endsWith(".googlevideo.com")||h.equals("ytimg.com")||h.endsWith(".ytimg.com");
    }

    private boolean isYouTubeUrl(String url){
        try{
            String host=Uri.parse(url).getHost();
            if(host==null)return false;
            host=host.toLowerCase(java.util.Locale.ROOT);
            return host.equals("youtube.com")||host.endsWith(".youtube.com")||host.equals("youtu.be")||host.endsWith(".youtube-nocookie.com");
        }catch(Exception ignored){return false;}
    }

    private boolean isGoogleHost(String host){
        if(host==null)return false;
        String h=host.toLowerCase(java.util.Locale.ROOT);
        return h.equals("google.com")||h.endsWith(".google.com")||h.startsWith("google.")||h.startsWith("www.google.");
    }

    private void applyUserAgentForUrl(WebView view,String url){
        if(view==null||url==null)return;
        if(defaultWebViewUserAgent==null)defaultWebViewUserAgent=WebSettings.getDefaultUserAgent(this);
        boolean youtube=isYouTubeUrl(url);
        String userAgent=defaultWebViewUserAgent;
        if(youtube)userAgent=userAgent.replace("; wv)",")").replace("Version/4.0 ","");
        WebSettings settings=view.getSettings();
        if(!userAgent.equals(settings.getUserAgentString()))settings.setUserAgentString(userAgent);
        if(WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)){
            try{
                if(youtube){
                    java.util.regex.Matcher m=java.util.regex.Pattern.compile("Chrome/([0-9]+(?:\\.[0-9]+){0,3})").matcher(defaultWebViewUserAgent);
                    if(m.find()){
                        String full=m.group(1),major=full.split("\\.")[0];
                        java.util.ArrayList<androidx.webkit.UserAgentMetadata.BrandVersion> brands=new java.util.ArrayList<>();
                        brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(major).setFullVersion(full).build());
                        brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(major).setFullVersion(full).build());
                        brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand("Not/A)Brand").setMajorVersion("8").setFullVersion("8.0.0.0").build());
                        androidx.webkit.UserAgentMetadata metadata=new androidx.webkit.UserAgentMetadata.Builder()
                            .setBrandVersionList(brands).setFullVersion(full).setPlatform("Android")
                            .setPlatformVersion(Build.VERSION.RELEASE).setModel(Build.MODEL).setMobile(true).build();
                        androidx.webkit.WebSettingsCompat.setUserAgentMetadata(settings,metadata);
                    }
                }else if(defaultUserAgentMetadata!=null){
                    androidx.webkit.WebSettingsCompat.setUserAgentMetadata(settings,defaultUserAgentMetadata);
                }
            }catch(Throwable e){recordBrowserEvent("UA_METADATA_APPLY_FAILED "+e.getClass().getSimpleName()+": "+e.getMessage());}
        }
    }


    private static String youtubeMediaDiagnosticScript(){return new String(android.util.Base64.decode("KGZ1bmN0aW9uKCl7CmlmKHdpbmRvdy5fX2FiTWVkaWFEaWFnSW5zdGFsbGVkKXJldHVybjsKd2luZG93Ll9fYWJNZWRpYURpYWdJbnN0YWxsZWQ9dHJ1ZTsKdmFyIGxvZ3M9W107CmZ1bmN0aW9uIGxvZyhraW5kLGRhdGEpe3RyeXt2YXIgcm93PXt0Ok1hdGgucm91bmQocGVyZm9ybWFuY2Uubm93KCkpLGtpbmQ6a2luZCxkYXRhOmRhdGF8fHt9fTtsb2dzLnB1c2gocm93KTtpZihsb2dzLmxlbmd0aD44MClsb2dzLnNoaWZ0KCk7Y29uc29sZS5sb2coJ1tBQi1NRURJQV0gJytraW5kKycgJytKU09OLnN0cmluZ2lmeShkYXRhfHx7fSkpO31jYXRjaChlKXt9fQpmdW5jdGlvbiBtZWRpYVN0YXRlKHYpe3ZhciBlPXYmJnYuZXJyb3I7cmV0dXJuIHtzcmM6diYmdi5nZXRBdHRyaWJ1dGUoJ3NyYycpLGN1cnJlbnRTcmM6diYmdi5jdXJyZW50U3JjfHwnJyxyZWFkeVN0YXRlOnYmJnYucmVhZHlTdGF0ZSxuZXR3b3JrU3RhdGU6diYmdi5uZXR3b3JrU3RhdGUscGF1c2VkOnYmJnYucGF1c2VkLGN1cnJlbnRUaW1lOnYmJnYuY3VycmVudFRpbWUsZHVyYXRpb246diYmaXNGaW5pdGUodi5kdXJhdGlvbik/di5kdXJhdGlvbjpudWxsLHdpZHRoOnYmJnYudmlkZW9XaWR0aCxoZWlnaHQ6diYmdi52aWRlb0hlaWdodCxtdXRlZDp2JiZ2Lm11dGVkLGVycm9yOmU/e2NvZGU6ZS5jb2RlLG1lc3NhZ2U6ZS5tZXNzYWdlfTpudWxsfTt9CmxvZygnQk9PVCcse2hyZWY6bG9jYXRpb24uaHJlZix1YTpuYXZpZ2F0b3IudXNlckFnZW50LG1zZTohIXdpbmRvdy5NZWRpYVNvdXJjZSxtZWRpYVNvdXJjZVR5cGU6dHlwZW9mIHdpbmRvdy5NZWRpYVNvdXJjZSxkb2N1bWVudFN0YXJ0OnRydWV9KTsKdHJ5ewppZih3aW5kb3cuTWVkaWFTb3VyY2Upewp2YXIgbXA9TWVkaWFTb3VyY2UucHJvdG90eXBlOwppZihtcC5hZGRTb3VyY2VCdWZmZXImJiFtcC5fX2FiV3JhcHBlZEFkZCl7dmFyIG9sZEFkZD1tcC5hZGRTb3VyY2VCdWZmZXI7bXAuYWRkU291cmNlQnVmZmVyPWZ1bmN0aW9uKHR5cGUpe2xvZygnQUREX1NPVVJDRV9CVUZGRVInLHt0eXBlOnR5cGUscmVhZHlTdGF0ZTp0aGlzLnJlYWR5U3RhdGUsYmVmb3JlOnRoaXMuc291cmNlQnVmZmVycz90aGlzLnNvdXJjZUJ1ZmZlcnMubGVuZ3RoOm51bGx9KTt2YXIgYj1vbGRBZGQuYXBwbHkodGhpcyxhcmd1bWVudHMpO2xvZygnU09VUkNFX0JVRkZFUl9DUkVBVEVEJyx7dHlwZTp0eXBlLGNvdW50OnRoaXMuc291cmNlQnVmZmVycz90aGlzLnNvdXJjZUJ1ZmZlcnMubGVuZ3RoOm51bGx9KTt0cnl7dmFyIG49MDt2YXIgZXY9Wyd1cGRhdGVzdGFydCcsJ3VwZGF0ZWVuZCcsJ2Vycm9yJywnYWJvcnQnXTtldi5mb3JFYWNoKGZ1bmN0aW9uKG5hbWUpe2IuYWRkRXZlbnRMaXN0ZW5lcihuYW1lLGZ1bmN0aW9uKCl7aWYobmFtZT09PSd1cGRhdGVlbmQnfHxuPDgpe2xvZygnU09VUkNFX0JVRkZFUl8nK25hbWUudG9VcHBlckNhc2UoKSx7dHlwZTp0eXBlLHVwZGF0aW5nOmIudXBkYXRpbmcsYnVmZmVyZWQ6KGZ1bmN0aW9uKCl7dHJ5e3ZhciBhPVtdO2Zvcih2YXIgaT0wO2k8Yi5idWZmZXJlZC5sZW5ndGg7aSsrKWEucHVzaChbYi5idWZmZXJlZC5zdGFydChpKSxiLmJ1ZmZlcmVkLmVuZChpKV0pO3JldHVybiBhO31jYXRjaChlKXtyZXR1cm4gW107fX0pKCl9KTt9bisrO30pO30pO31jYXRjaChlKXt9cmV0dXJuIGI7fTttcC5fX2FiV3JhcHBlZEFkZD10cnVlO30KdmFyIHNicD13aW5kb3cuU291cmNlQnVmZmVyJiZTb3VyY2VCdWZmZXIucHJvdG90eXBlO2lmKHNicCYmc2JwLmFwcGVuZEJ1ZmZlciYmIXNicC5fX2FiV3JhcHBlZEFwcGVuZCl7dmFyIG9sZEFwcGVuZD1zYnAuYXBwZW5kQnVmZmVyO3NicC5hcHBlbmRCdWZmZXI9ZnVuY3Rpb24oZGF0YSl7dmFyIHNpemU9MDt0cnl7c2l6ZT1kYXRhJiZkYXRhLmJ5dGVMZW5ndGh8fGRhdGEmJmRhdGEuc2l6ZXx8MDt9Y2F0Y2goZSl7fWxvZygnQVBQRU5EX0JVRkZFUl9DQUxMJyx7Ynl0ZXM6c2l6ZSx1cGRhdGluZzp0aGlzLnVwZGF0aW5nfSk7dHJ5e3JldHVybiBvbGRBcHBlbmQuYXBwbHkodGhpcyxhcmd1bWVudHMpO31jYXRjaChlKXtsb2coJ0FQUEVORF9CVUZGRVJfRVJST1InLHtuYW1lOmUmJmUubmFtZSxtZXNzYWdlOmUmJmUubWVzc2FnZX0pO3Rocm93IGU7fX07c2JwLl9fYWJXcmFwcGVkQXBwZW5kPXRydWU7fWlmKG1wLmVuZE9mU3RyZWFtJiYhbXAuX19hYldyYXBwZWRFbmQpe3ZhciBvbGRFbmQ9bXAuZW5kT2ZTdHJlYW07bXAuZW5kT2ZTdHJlYW09ZnVuY3Rpb24oKXtsb2coJ0VORF9PRl9TVFJFQU0nLHtyZWFkeVN0YXRlOnRoaXMucmVhZHlTdGF0ZX0pO3JldHVybiBvbGRFbmQuYXBwbHkodGhpcyxhcmd1bWVudHMpO307bXAuX19hYldyYXBwZWRFbmQ9dHJ1ZTt9CnZhciBvbGRDcmVhdGU9VVJMLmNyZWF0ZU9iamVjdFVSTDsgaWYob2xkQ3JlYXRlJiYhVVJMLl9fYWJXcmFwcGVkQ3JlYXRlKXtVUkwuY3JlYXRlT2JqZWN0VVJMPWZ1bmN0aW9uKG9iail7dmFyIGlzTXM9ZmFsc2U7dHJ5e2lzTXM9ISF3aW5kb3cuTWVkaWFTb3VyY2UmJm9iaiBpbnN0YW5jZW9mIHdpbmRvdy5NZWRpYVNvdXJjZTt9Y2F0Y2goZSl7fXZhciB1PW9sZENyZWF0ZS5hcHBseSh0aGlzLGFyZ3VtZW50cyk7aWYoaXNNcyl7bG9nKCdDUkVBVEVfT0JKRUNUX1VSTCcse3VybDp1LHJlYWR5U3RhdGU6b2JqLnJlYWR5U3RhdGV9KTtbJ3NvdXJjZW9wZW4nLCdzb3VyY2VlbmRlZCcsJ3NvdXJjZWNsb3NlJ10uZm9yRWFjaChmdW5jdGlvbihldil7b2JqLmFkZEV2ZW50TGlzdGVuZXIoZXYsZnVuY3Rpb24oKXtsb2coJ01FRElBX1NPVVJDRV8nK2V2LnRvVXBwZXJDYXNlKCkse3JlYWR5U3RhdGU6b2JqLnJlYWR5U3RhdGUsc291cmNlQnVmZmVyczpvYmouc291cmNlQnVmZmVycz9vYmouc291cmNlQnVmZmVycy5sZW5ndGg6bnVsbCxhY3RpdmVTb3VyY2VCdWZmZXJzOm9iai5hY3RpdmVTb3VyY2VCdWZmZXJzP29iai5hY3RpdmVTb3VyY2VCdWZmZXJzLmxlbmd0aDpudWxsfSk7fSk7fSk7fXJldHVybiB1O307VVJMLl9fYWJXcmFwcGVkQ3JlYXRlPXRydWU7fQp9Cn1jYXRjaChlKXtsb2coJ01TRV9IT09LX0VSUk9SJyx7bWVzc2FnZTpTdHJpbmcoZSl9KTt9CnRyeXsKdmFyIHByb3RvPUhUTUxNZWRpYUVsZW1lbnQucHJvdG90eXBlOwpmdW5jdGlvbiBjYWxsU3RhY2soKXt0cnl7cmV0dXJuIFN0cmluZyhuZXcgRXJyb3IoKS5zdGFja3x8JycpLnNwbGl0KCdcbicpLnNsaWNlKDIsMTQpLmpvaW4oJ1xuJykucmVwbGFjZSgvaHR0cHM/OlwvXC9bXlxzKV0rL2csZnVuY3Rpb24odSl7cmV0dXJuIHUuc3BsaXQoJz8nKVswXTt9KS5zbGljZSgwLDE4MDApO31jYXRjaChlKXtyZXR1cm4gJyc7fX0KaWYocHJvdG8ubG9hZCYmIXByb3RvLl9fYWJXcmFwcGVkTG9hZCl7dmFyIG9sZExvYWQ9cHJvdG8ubG9hZDtwcm90by5sb2FkPWZ1bmN0aW9uKCl7bG9nKCdWSURFT19MT0FEX0NBTEwnLHtzdGF0ZTptZWRpYVN0YXRlKHRoaXMpLHN0YWNrOmNhbGxTdGFjaygpfSk7cmV0dXJuIG9sZExvYWQuYXBwbHkodGhpcyxhcmd1bWVudHMpO307cHJvdG8uX19hYldyYXBwZWRMb2FkPXRydWU7fQppZihwcm90by5wYXVzZSYmIXByb3RvLl9fYWJXcmFwcGVkUGF1c2Upe3ZhciBvbGRQYXVzZT1wcm90by5wYXVzZTtwcm90by5wYXVzZT1mdW5jdGlvbigpe2xvZygnVklERU9fUEFVU0VfQ0FMTCcse3N0YXRlOm1lZGlhU3RhdGUodGhpcyksc3RhY2s6Y2FsbFN0YWNrKCl9KTtyZXR1cm4gb2xkUGF1c2UuYXBwbHkodGhpcyxhcmd1bWVudHMpO307cHJvdG8uX19hYldyYXBwZWRQYXVzZT10cnVlO30KaWYocHJvdG8ucGxheSYmIXByb3RvLl9fYWJXcmFwcGVkUGxheSl7dmFyIG9sZFBsYXk9cHJvdG8ucGxheTtwcm90by5wbGF5PWZ1bmN0aW9uKCl7dmFyIHY9dGhpcztsb2coJ1ZJREVPX1BMQVlfQ0FMTCcsbWVkaWFTdGF0ZSh2KSk7dmFyIHA9b2xkUGxheS5hcHBseSh0aGlzLGFyZ3VtZW50cyk7aWYocCYmcC5jYXRjaClwLmNhdGNoKGZ1bmN0aW9uKGUpe2xvZygnVklERU9fUExBWV9SRUpFQ1QnLHtuYW1lOmUmJmUubmFtZSxtZXNzYWdlOmUmJmUubWVzc2FnZSxzdGF0ZTptZWRpYVN0YXRlKHYpfSk7fSk7cmV0dXJuIHA7fTtwcm90by5fX2FiV3JhcHBlZFBsYXk9dHJ1ZTt9Cn1jYXRjaChlKXtsb2coJ1ZJREVPX0hPT0tfRVJST1InLHttZXNzYWdlOlN0cmluZyhlKX0pO30KdmFyIHBsYXllckFwaVJlc3BvbnNlcz1bXTt2YXIgcGxheWVyUmVxdWVzdFNlcXVlbmNlPTA7CmZ1bmN0aW9uIHRleHRPZih4KXt0cnl7aWYoIXgpcmV0dXJuICcnO2lmKHR5cGVvZiB4PT09J3N0cmluZycpcmV0dXJuIHg7aWYoeC5zaW1wbGVUZXh0KXJldHVybiB4LnNpbXBsZVRleHQ7aWYoeC5ydW5zKXJldHVybiB4LnJ1bnMubWFwKGZ1bmN0aW9uKHIpe3JldHVybiByLnRleHR8fCcnO30pLmpvaW4oJycpO3JldHVybiAnJzt9Y2F0Y2goZSl7cmV0dXJuICcnO319CmZ1bmN0aW9uIHBsYXllclJlcXVlc3RJbmZvKGJvZHkpe3RyeXtpZih0eXBlb2YgYm9keSE9PSdzdHJpbmcnKXJldHVybiBudWxsO3ZhciBiPUpTT04ucGFyc2UoYm9keSksYz1iLmNvbnRleHQmJmIuY29udGV4dC5jbGllbnR8fHt9O3JldHVybiB7Y2xpZW50TmFtZTpjLmNsaWVudE5hbWV8fG51bGwsY2xpZW50VmVyc2lvbjpjLmNsaWVudFZlcnNpb258fG51bGwscGxhdGZvcm06Yy5wbGF0Zm9ybXx8bnVsbCx2aWRlb0lkOmIudmlkZW9JZHx8bnVsbCxoYXNQbGF5YmFja0NvbnRleHQ6ISFiLnBsYXliYWNrQ29udGV4dH07fWNhdGNoKGUpe3JldHVybiBudWxsO319CmZ1bmN0aW9uIGZldGNoUGxheWVyUmVxdWVzdEluZm8oaW5wdXQsaW5pdCl7dHJ5e2lmKGluaXQmJmluaXQuYm9keSE9PXVuZGVmaW5lZCYmaW5pdC5ib2R5IT09bnVsbClyZXR1cm4gUHJvbWlzZS5yZXNvbHZlKHBsYXllclJlcXVlc3RJbmZvKGluaXQuYm9keSkpO2lmKHR5cGVvZiBSZXF1ZXN0IT09J3VuZGVmaW5lZCcmJmlucHV0IGluc3RhbmNlb2YgUmVxdWVzdClyZXR1cm4gaW5wdXQuY2xvbmUoKS50ZXh0KCkudGhlbihwbGF5ZXJSZXF1ZXN0SW5mbyxmdW5jdGlvbigpe3JldHVybiBudWxsO30pO31jYXRjaChlKXt9cmV0dXJuIFByb21pc2UucmVzb2x2ZShudWxsKTt9CmZ1bmN0aW9uIGRlc2NyaWJlUGxheWVyUmVxdWVzdChpbnB1dCxpbml0LHVybCxyZXF1ZXN0SWQpe2luaXQ9aW5pdHx8e307dmFyIG09e3JlcXVlc3RJZDpyZXF1ZXN0SWQsaW5wdXRUeXBlOnR5cGVvZiBpbnB1dCxpbnB1dENvbnN0cnVjdG9yOm51bGwsaW5wdXRJc1JlcXVlc3Q6ZmFsc2UsaW5wdXRNZXRob2Q6bnVsbCxpbnB1dEJvZHlQcmVzZW50OmZhbHNlLGlucHV0Qm9keVVzZWQ6bnVsbCxpbml0S2V5czpbXSxpbml0TWV0aG9kOmluaXQubWV0aG9kfHxudWxsLGluaXRCb2R5VHlwZTp0eXBlb2YgaW5pdC5ib2R5LGluaXRCb2R5UHJlc2VudDppbml0LmJvZHkhPT11bmRlZmluZWQmJmluaXQuYm9keSE9PW51bGwscGxheWVyRmllbGRzOm51bGx9O3RyeXttLmlucHV0Q29uc3RydWN0b3I9aW5wdXQmJmlucHV0LmNvbnN0cnVjdG9yJiZpbnB1dC5jb25zdHJ1Y3Rvci5uYW1lfHxudWxsO20uaW5wdXRJc1JlcXVlc3Q9dHlwZW9mIFJlcXVlc3QhPT0ndW5kZWZpbmVkJyYmaW5wdXQgaW5zdGFuY2VvZiBSZXF1ZXN0O20uaW5wdXRNZXRob2Q9aW5wdXQmJmlucHV0Lm1ldGhvZHx8bnVsbDttLmlucHV0Qm9keVByZXNlbnQ9ISEoaW5wdXQmJmlucHV0LmJvZHkpO20uaW5wdXRCb2R5VXNlZD1pbnB1dCYmdHlwZW9mIGlucHV0LmJvZHlVc2VkPT09J2Jvb2xlYW4nP2lucHV0LmJvZHlVc2VkOm51bGw7bS5pbml0S2V5cz1PYmplY3Qua2V5cyhpbml0KS5zbGljZSgwLDIwKTsgfWNhdGNoKGUpe20ubWV0YWRhdGFFcnJvcj1lJiZlLm5hbWV8fCdFcnJvcic7fXRyeXtpZih0eXBlb2YgaW5pdC5ib2R5PT09J3N0cmluZycpbS5wbGF5ZXJGaWVsZHM9cGxheWVyUmVxdWVzdEluZm8oaW5pdC5ib2R5KTt9Y2F0Y2goZSl7fWlmKG0uaW5wdXRJc1JlcXVlc3Qpe3RyeXtyZXR1cm4gaW5wdXQuY2xvbmUoKS50ZXh0KCkudGhlbihmdW5jdGlvbihib2R5KXttLnBsYXllckZpZWxkcz1wbGF5ZXJSZXF1ZXN0SW5mbyhib2R5KTttLnJlcXVlc3RDbG9uZVJlYWQ9dHJ1ZTtyZXR1cm4gbTt9LGZ1bmN0aW9uKGUpe20ucmVxdWVzdENsb25lUmVhZD1mYWxzZTttLnJlcXVlc3RDbG9uZUVycm9yPWUmJmUubmFtZXx8J0Vycm9yJztyZXR1cm4gbTt9KTt9Y2F0Y2goZSl7bS5yZXF1ZXN0Q2xvbmVSZWFkPWZhbHNlO20ucmVxdWVzdENsb25lRXJyb3I9ZSYmZS5uYW1lfHwnRXJyb3InO319cmV0dXJuIFByb21pc2UucmVzb2x2ZShtKTt9CmZ1bmN0aW9uIHN1bW1hcml6ZVBsYXllclJlc3BvbnNlKHByLHNvdXJjZSxodHRwU3RhdHVzLHJlcXVlc3RJbmZvKXsKdHJ5ewppZighcHJ8fHR5cGVvZiBwciE9PSdvYmplY3QnKXJldHVybjsKdmFyIHBzPXByLnBsYXlhYmlsaXR5U3RhdHVzfHx7fSxzZD1wci5zdHJlYW1pbmdEYXRhfHx7fSxmb3JtYXRzPShzZC5hZGFwdGl2ZUZvcm1hdHN8fFtdKS5jb25jYXQoc2QuZm9ybWF0c3x8W10pLGVycj1wcy5lcnJvclNjcmVlbnx8e30scmVuZGVyZXI9ZXJyLnBsYXllckVycm9yTWVzc2FnZVJlbmRlcmVyfHx7fSxyZWFzb249cHMucmVhc29ufHx0ZXh0T2YocmVuZGVyZXIucmVhc29uKXx8bnVsbCxzdWJyZWFzb249dGV4dE9mKHJlbmRlcmVyLnN1YnJlYXNvbil8fG51bGw7CnZhciB2aWRlb0lkPXByLnZpZGVvRGV0YWlscyYmcHIudmlkZW9EZXRhaWxzLnZpZGVvSWR8fHJlcXVlc3RJbmZvJiZyZXF1ZXN0SW5mby5wbGF5ZXJGaWVsZHMmJnJlcXVlc3RJbmZvLnBsYXllckZpZWxkcy52aWRlb0lkfHxudWxsOwp2YXIgcmVzdWx0PXtzb3VyY2U6c291cmNlLGh0dHBTdGF0dXM6aHR0cFN0YXR1cz09bnVsbD9udWxsOmh0dHBTdGF0dXMsdmlkZW9JZDp2aWRlb0lkLHN0YXR1czpwcy5zdGF0dXN8fG51bGwscmVhc29uOnJlYXNvbixlcnJvclN1YnJlYXNvbjpzdWJyZWFzb24saGFzU3RyZWFtaW5nRGF0YTohIXByLnN0cmVhbWluZ0RhdGEsZm9ybWF0Q291bnQ6Zm9ybWF0cy5sZW5ndGgsYWRhcHRpdmVGb3JtYXRDb3VudDooc2QuYWRhcHRpdmVGb3JtYXRzfHxbXSkubGVuZ3RoLHByb2dyZXNzaXZlRm9ybWF0Q291bnQ6KHNkLmZvcm1hdHN8fFtdKS5sZW5ndGgsc3RyZWFtaW5nS2V5czpPYmplY3Qua2V5cyhzZCkuc2xpY2UoMCw4KX07CnBsYXllckFwaVJlc3BvbnNlcy5wdXNoKHJlc3VsdCk7CmlmKHBsYXllckFwaVJlc3BvbnNlcy5sZW5ndGg+NSlwbGF5ZXJBcGlSZXNwb25zZXMuc2hpZnQoKTsKbG9nKCdQTEFZRVJfQVBJX1JFU1VMVCcscmVzdWx0KTsKaWYocmVxdWVzdEluZm8pbG9nKCdQTEFZRVJfQVBJX1JFUVVFU1RfTUVUQScse3JlcXVlc3RJZDpyZXF1ZXN0SW5mby5yZXF1ZXN0SWQsY2xpZW50TmFtZTpyZXF1ZXN0SW5mby5wbGF5ZXJGaWVsZHMmJnJlcXVlc3RJbmZvLnBsYXllckZpZWxkcy5jbGllbnROYW1lfHxudWxsLGNsaWVudFZlcnNpb246cmVxdWVzdEluZm8ucGxheWVyRmllbGRzJiZyZXF1ZXN0SW5mby5wbGF5ZXJGaWVsZHMuY2xpZW50VmVyc2lvbnx8bnVsbCxwbGF0Zm9ybTpyZXF1ZXN0SW5mby5wbGF5ZXJGaWVsZHMmJnJlcXVlc3RJbmZvLnBsYXllckZpZWxkcy5wbGF0Zm9ybXx8bnVsbCxoYXNQbGF5YmFja0NvbnRleHQ6ISEocmVxdWVzdEluZm8ucGxheWVyRmllbGRzJiZyZXF1ZXN0SW5mby5wbGF5ZXJGaWVsZHMuaGFzUGxheWJhY2tDb250ZXh0KSx1cmxQYXRoOnJlcXVlc3RJbmZvLnVybFBhdGh8fG51bGx9KTsKdmFyIGRldGFpbD1mb3JtYXRzLnNsaWNlKDAsOCkubWFwKGZ1bmN0aW9uKHgpe3JldHVybiB7aXRhZzp4Lml0YWcsbWltZVR5cGU6eC5taW1lVHlwZSxoZWlnaHQ6eC5oZWlnaHQsZnBzOnguZnBzLHF1YWxpdHk6eC5xdWFsaXR5LGhhc1VybDohIXgudXJsLGhhc0NpcGhlcjohISh4LnNpZ25hdHVyZUNpcGhlcnx8eC5jaXBoZXIpfTt9KTsKaWYoZGV0YWlsLmxlbmd0aClsb2coJ1BMQVlFUl9BUElfRk9STUFUX0RFVEFJTFMnLHt2aWRlb0lkOnZpZGVvSWQsZm9ybWF0czpkZXRhaWx9KTsKfWNhdGNoKGUpe2xvZygnUExBWUVSX1JFU1BPTlNFX1BBUlNFX0VSUk9SJyx7bWVzc2FnZTpTdHJpbmcoZSl9KTt9Cn0KdHJ5e3ZhciBvcmlnaW5hbEZldGNoPXdpbmRvdy5mZXRjaDtpZihvcmlnaW5hbEZldGNoJiYhd2luZG93Ll9fYWJGZXRjaFdyYXBwZWQpe3dpbmRvdy5mZXRjaD1mdW5jdGlvbigpe3ZhciB1PWFyZ3VtZW50c1swXSxpbml0PWFyZ3VtZW50c1sxXXx8e30sdXJsPXR5cGVvZiB1PT09J3N0cmluZyc/dToodSYmdS51cmwpfHwnJyxpc1BsYXllcj11cmwuaW5kZXhPZignL3lvdXR1YmVpL3YxL3BsYXllcicpPj0wLHJlcXVlc3RJZD1pc1BsYXllcj8rK3BsYXllclJlcXVlc3RTZXF1ZW5jZTowO3ZhciBpbmZvUHJvbWlzZT1pc1BsYXllcj9kZXNjcmliZVBsYXllclJlcXVlc3QodSxpbml0LHVybCxyZXF1ZXN0SWQpOm51bGw7dmFyIHA9b3JpZ2luYWxGZXRjaC5hcHBseSh0aGlzLGFyZ3VtZW50cyk7aWYoaXNQbGF5ZXIpe1Byb21pc2UuYWxsKFtpbmZvUHJvbWlzZSxwLnRoZW4oZnVuY3Rpb24ocil7cmV0dXJuIHIuY2xvbmUoKS5qc29uKCkudGhlbihmdW5jdGlvbihqKXtyZXR1cm4ge2pzb246aixzdGF0dXM6ci5zdGF0dXN9O30pO30pXSkudGhlbihmdW5jdGlvbih2YWx1ZXMpe3ZhciBtZXRhPXZhbHVlc1swXXx8e30scmVzcG9uc2U9dmFsdWVzWzFdLHBhdGg9KGZ1bmN0aW9uKCl7dHJ5e3JldHVybiBuZXcgVVJMKHVybCxsb2NhdGlvbi5ocmVmKS5wYXRobmFtZTt9Y2F0Y2goZSl7cmV0dXJuICcnO319KSgpO21ldGEudXJsUGF0aD1wYXRoO2xvZygnUExBWUVSX0FQSV9SRVFVRVNUJyxtZXRhKTtzdW1tYXJpemVQbGF5ZXJSZXNwb25zZShyZXNwb25zZS5qc29uLCdmZXRjaCcscmVzcG9uc2Uuc3RhdHVzLG1ldGEpO30pLmNhdGNoKGZ1bmN0aW9uKGUpe2xvZygnUExBWUVSX0ZFVENIX0RJQUdOT1NUSUNfRVJST1InLHttZXNzYWdlOlN0cmluZyhlKX0pO30pO31yZXR1cm4gcDt9O3dpbmRvdy5fX2FiRmV0Y2hXcmFwcGVkPXRydWU7fX1jYXRjaChlKXtsb2coJ0ZFVENIX0hPT0tfRVJST1InLHttZXNzYWdlOlN0cmluZyhlKX0pO30KdHJ5e3ZhciB4cD1YTUxIdHRwUmVxdWVzdC5wcm90b3R5cGU7aWYoeHAmJiF4cC5fX2FiUGxheWVyV3JhcHBlZCl7dmFyIHhvPXhwLm9wZW4seHM9eHAuc2VuZDt4cC5vcGVuPWZ1bmN0aW9uKG0sdSl7dGhpcy5fX2FiVXJsPVN0cmluZyh1fHwnJyk7cmV0dXJuIHhvLmFwcGx5KHRoaXMsYXJndW1lbnRzKTt9O3hwLnNlbmQ9ZnVuY3Rpb24oKXt2YXIgeD10aGlzO3guX19hYkJvZHk9YXJndW1lbnRzWzBdO2lmKCh4Ll9fYWJVcmx8fCcnKS5pbmRleE9mKCcveW91dHViZWkvdjEvcGxheWVyJyk+PTApe3ZhciByaT1wbGF5ZXJSZXF1ZXN0SW5mbyh4Ll9fYWJCb2R5KXx8e2JvZHlUeXBlOnR5cGVvZiB4Ll9fYWJCb2R5fTtyaS5yZXF1ZXN0SWQ9KytwbGF5ZXJSZXF1ZXN0U2VxdWVuY2U7bG9nKCdQTEFZRVJfQVBJX1JFUVVFU1QnLHJpKTt4LmFkZEV2ZW50TGlzdGVuZXIoJ2xvYWQnLGZ1bmN0aW9uKCl7dHJ5e3ZhciBqPUpTT04ucGFyc2UoeC5yZXNwb25zZVRleHQpO3N1bW1hcml6ZVBsYXllclJlc3BvbnNlKGosJ3hocicseC5zdGF0dXMscmkpO31jYXRjaChlKXtsb2coJ1BMQVlFUl9YSFJfUEFSU0VfRVJST1InLHtzdGF0dXM6eC5zdGF0dXMsbWVzc2FnZTpTdHJpbmcoZSl9KTt9fSk7fXJldHVybiB4cy5hcHBseSh0aGlzLGFyZ3VtZW50cyk7fTt4cC5fX2FiUGxheWVyV3JhcHBlZD10cnVlO319Y2F0Y2goZSl7bG9nKCdYSFJfSE9PS19FUlJPUicse21lc3NhZ2U6U3RyaW5nKGUpfSk7fQpmdW5jdGlvbiB3YXRjaFZpZGVvcygpe3RyeXtBcnJheS5wcm90b3R5cGUuZm9yRWFjaC5jYWxsKGRvY3VtZW50LnF1ZXJ5U2VsZWN0b3JBbGwoJ3ZpZGVvJyksZnVuY3Rpb24odil7aWYodi5fX2FiRGlhZylyZXR1cm47di5fX2FiRGlhZz10cnVlO2xvZygnVklERU9fQVRUQUNIRUQnLG1lZGlhU3RhdGUodikpO1snbG9hZHN0YXJ0JywnbG9hZGVkbWV0YWRhdGEnLCdsb2FkZWRkYXRhJywnY2FucGxheScsJ2NhbnBsYXl0aHJvdWdoJywncGxheScsJ3BsYXlpbmcnLCdwYXVzZScsJ3dhaXRpbmcnLCdzdGFsbGVkJywnc3VzcGVuZCcsJ2VtcHRpZWQnLCdhYm9ydCcsJ2Vycm9yJywnZW5jcnlwdGVkJywncmVzaXplJ10uZm9yRWFjaChmdW5jdGlvbihldil7di5hZGRFdmVudExpc3RlbmVyKGV2LGZ1bmN0aW9uKCl7bG9nKCdWSURFT18nK2V2LnRvVXBwZXJDYXNlKCksbWVkaWFTdGF0ZSh2KSk7fSk7fSk7fSk7fWNhdGNoKGUpe319CnRyeXtuZXcgTXV0YXRpb25PYnNlcnZlcih3YXRjaFZpZGVvcykub2JzZXJ2ZShkb2N1bWVudC5kb2N1bWVudEVsZW1lbnR8fGRvY3VtZW50LHtjaGlsZExpc3Q6dHJ1ZSxzdWJ0cmVlOnRydWV9KTt9Y2F0Y2goZSl7fQp3YXRjaFZpZGVvcygpOwp3aW5kb3cuYWRkRXZlbnRMaXN0ZW5lcignZXJyb3InLGZ1bmN0aW9uKGUpe2xvZygnV0lORE9XX0VSUk9SJyx7bWVzc2FnZTplLm1lc3NhZ2Usc291cmNlOmUuZmlsZW5hbWUsbGluZTplLmxpbmVubyxjb2x1bW46ZS5jb2xub30pO30sdHJ1ZSk7CndpbmRvdy5hZGRFdmVudExpc3RlbmVyKCd1bmhhbmRsZWRyZWplY3Rpb24nLGZ1bmN0aW9uKGUpe3ZhciByPWUucmVhc29uO2xvZygnVU5IQU5ETEVEX1JFSkVDVElPTicse3JlYXNvbjpyJiZyLm1lc3NhZ2U/IHIubWVzc2FnZTpTdHJpbmcocil9KTt9KTsKd2luZG93Ll9fYWJNZWRpYURpYWdub3N0aWNzPWZ1bmN0aW9uKCl7CndhdGNoVmlkZW9zKCk7CnZhciB2aWRlb3M9W107dHJ5e0FycmF5LnByb3RvdHlwZS5mb3JFYWNoLmNhbGwoZG9jdW1lbnQucXVlcnlTZWxlY3RvckFsbCgndmlkZW8nKSxmdW5jdGlvbih2KXt2aWRlb3MucHVzaChtZWRpYVN0YXRlKHYpKTt9KTt9Y2F0Y2goZSl7fQp2YXIgdHlwZXM9Wyd2aWRlby9tcDQ7IGNvZGVjcz1cImF2YzEuNDJFMDFFXCInLCd2aWRlby9tcDQ7IGNvZGVjcz1cImF2YzEuNGQ0MDFmXCInLCd2aWRlby9tcDQ7IGNvZGVjcz1cImF2YzEuNjQwMDI4XCInLCd2aWRlby9tcDQ7IGNvZGVjcz1cInZwMDkuMDAuMTAuMDhcIicsJ3ZpZGVvL3dlYm07IGNvZGVjcz1cInZwOVwiJywnYXVkaW8vbXA0OyBjb2RlY3M9XCJtcDRhLjQwLjJcIicsJ2F1ZGlvL3dlYm07IGNvZGVjcz1cIm9wdXNcIiddOwp2YXIgbXNlVHlwZXM9e307dHJ5e3R5cGVzLmZvckVhY2goZnVuY3Rpb24odCl7bXNlVHlwZXNbdF09ISEod2luZG93Lk1lZGlhU291cmNlJiZNZWRpYVNvdXJjZS5pc1R5cGVTdXBwb3J0ZWQodCkpO30pO31jYXRjaChlKXt9CnZhciBwbGF5ZXI9e3ByZXNlbnQ6ISFkb2N1bWVudC5nZXRFbGVtZW50QnlJZCgnbW92aWVfcGxheWVyJyl9Owp0cnl7dmFyIHA9ZG9jdW1lbnQuZ2V0RWxlbWVudEJ5SWQoJ21vdmllX3BsYXllcicpO2lmKHApe2lmKHR5cGVvZiBwLmdldFBsYXllclN0YXRlPT09J2Z1bmN0aW9uJylwbGF5ZXIuc3RhdGU9cC5nZXRQbGF5ZXJTdGF0ZSgpO2lmKHR5cGVvZiBwLmdldFBsYXllclJlc3BvbnNlPT09J2Z1bmN0aW9uJyl7dmFyIHByPXAuZ2V0UGxheWVyUmVzcG9uc2UoKTtzdW1tYXJpemVQbGF5ZXJSZXNwb25zZShwciwncGxheWVyLW9iamVjdCcsbnVsbCk7fWVsc2UgaWYod2luZG93Lnl0SW5pdGlhbFBsYXllclJlc3BvbnNlKXN1bW1hcml6ZVBsYXllclJlc3BvbnNlKHdpbmRvdy55dEluaXRpYWxQbGF5ZXJSZXNwb25zZSwneXRJbml0aWFsUGxheWVyUmVzcG9uc2UnLG51bGwpO2lmKHR5cGVvZiBwLmdldFZpZGVvRGF0YT09PSdmdW5jdGlvbicpe3ZhciBkPXAuZ2V0VmlkZW9EYXRhKCl8fHt9O3BsYXllci52aWRlb0RhdGE9e3ZpZGVvX2lkOmQudmlkZW9faWQsdGl0bGU6ZC50aXRsZSxhdXRob3I6ZC5hdXRob3IsIGlzTGl2ZTpkLmlzTGl2ZX07fWlmKHR5cGVvZiBwLmdldFBsYXliYWNrUXVhbGl0eT09PSdmdW5jdGlvbicpcGxheWVyLnF1YWxpdHk9cC5nZXRQbGF5YmFja1F1YWxpdHkoKTtpZih0eXBlb2YgcC5nZXRBdmFpbGFibGVRdWFsaXR5TGV2ZWxzPT09J2Z1bmN0aW9uJylwbGF5ZXIucXVhbGl0eUxldmVscz1wLmdldEF2YWlsYWJsZVF1YWxpdHlMZXZlbHMoKTt9fWNhdGNoKGUpe3BsYXllci5lcnJvcj1TdHJpbmcoZSk7fQp2YXIgcmVzb3VyY2VzPVtdO3ZhciBjb3VudHM9e307dHJ5e3ZhciBlbnRyaWVzPXBlcmZvcm1hbmNlLmdldEVudHJpZXNCeVR5cGUoJ3Jlc291cmNlJyk7ZW50cmllcy5mb3JFYWNoKGZ1bmN0aW9uKHgpe3RyeXt2YXIgdT1uZXcgVVJMKHgubmFtZSk7dmFyIGg9dS5ob3N0bmFtZTtpZigveW91dHViZXxnb29nbGV2aWRlb3x5dGltZy9pLnRlc3QoaCkpe2NvdW50c1toXT0oY291bnRzW2hdfHwwKSsxO2lmKHJlc291cmNlcy5sZW5ndGg8MzUpcmVzb3VyY2VzLnB1c2goe2hvc3Q6aCxwYXRoOnUucGF0aG5hbWUuc2xpY2UoMCwxMDApLGR1cmF0aW9uOk1hdGgucm91bmQoeC5kdXJhdGlvbiksc2l6ZTp4LnRyYW5zZmVyU2l6ZXx8MCxodHRwU3RhdHVzOnR5cGVvZiB4LnJlc3BvbnNlU3RhdHVzPT09J251bWJlcic/eC5yZXNwb25zZVN0YXR1czpudWxsfSk7fX1jYXRjaChlKXt9fSk7fWNhdGNoKGUpe30KdmFyIHVhRGF0YT1udWxsO3RyeXtpZihuYXZpZ2F0b3IudXNlckFnZW50RGF0YSl1YURhdGE9e21vYmlsZTpuYXZpZ2F0b3IudXNlckFnZW50RGF0YS5tb2JpbGUscGxhdGZvcm06bmF2aWdhdG9yLnVzZXJBZ2VudERhdGEucGxhdGZvcm0sYnJhbmRzOm5hdmlnYXRvci51c2VyQWdlbnREYXRhLmJyYW5kc307fWNhdGNoKGUpe30KcmV0dXJuIHtocmVmOmxvY2F0aW9uLmhyZWYsdWE6bmF2aWdhdG9yLnVzZXJBZ2VudCx1YURhdGE6dWFEYXRhLHBsYXllckFwaVJlc3BvbnNlczpwbGF5ZXJBcGlSZXNwb25zZXMuc2xpY2UoKSxtZWRpYVNvdXJjZTohIXdpbmRvdy5NZWRpYVNvdXJjZSxtZWRpYVNvdXJjZVJlYWR5U3RhdGVzOndpbmRvdy5NZWRpYVNvdXJjZT9bJ2Nsb3NlZCcsJ29wZW4nLCdlbmRlZCddOltdLG1zZVR5cGVzOm1zZVR5cGVzLHZpZGVvQ291bnQ6dmlkZW9zLmxlbmd0aCx2aWRlb3M6dmlkZW9zLHBsYXllcjpwbGF5ZXIscmVzb3VyY2VDb3VudHM6Y291bnRzLG1lZGlhUmVzb3VyY2VzOnJlc291cmNlcyxldmVudHM6bG9ncy5zbGljZSgtODApfTsKfTsKbG9nKCdIT09LU19SRUFEWScse21lZGlhU291cmNlOiEhd2luZG93Lk1lZGlhU291cmNlLGRvY3VtZW50U3RhcnQ6dHJ1ZX0pCn0pKCk7",android.util.Base64.DEFAULT),java.nio.charset.StandardCharsets.UTF_8);}

    private void setupWeb(){
        final WebView ownerWeb=web;
        final Tab ownerTab=findTab(ownerWeb);
        WebSettings s=web.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setLoadsImagesAutomatically(ownerTab==null||ownerTab.loadImages);
        if(defaultWebViewUserAgent==null)defaultWebViewUserAgent=WebSettings.getDefaultUserAgent(this);
        if(!userAgentMetadataCaptured&&WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)){
            try{defaultUserAgentMetadata=androidx.webkit.WebSettingsCompat.getUserAgentMetadata(s);userAgentMetadataCaptured=true;}
            catch(Throwable e){recordBrowserEvent("UA_METADATA_CAPTURE_FAILED "+e.getClass().getSimpleName());}
        }
        s.setUserAgentString(defaultWebViewUserAgent);
        if(ownerTab!=null&&ownerTab.url!=null){
            applyWebsiteSettings(web,ownerTab.url);
            applyBackForwardCacheForSite(web,ownerTab.url);
        }
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(textZoom); s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(true); s.setSupportMultipleWindows(true);
        if(Build.VERSION.SDK_INT>=26)s.setSafeBrowsingEnabled(true);
        CookieManager cookies = cookieManagerFor(findTab(web));
        cookies.setAcceptCookie(true);
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onReceivedIcon(WebView view,android.graphics.Bitmap icon){
                super.onReceivedIcon(view,icon);
                if(icon!=null&&view.getUrl()!=null)cacheFavoriteIcon(view.getUrl(),icon);
            }
            @Override public boolean onShowFileChooser(WebView view,android.webkit.ValueCallback<Uri[]> callback,FileChooserParams params){
                return launchFileChooser(callback,params);
            }
            @Override public void onPermissionRequest(android.webkit.PermissionRequest request){
                runOnUiThread(()->requestWebMediaPermission(ownerWeb,request));
            }
            @Override public void onPermissionRequestCanceled(android.webkit.PermissionRequest request){
                if(pendingWebPermissionRequest==request)clearPendingWebMedia();
            }
            @Override public void onGeolocationPermissionsShowPrompt(String origin,android.webkit.GeolocationPermissions.Callback callback){
                runOnUiThread(()->requestWebLocationPermission(ownerWeb,origin,callback));
            }
            @Override public void onGeolocationPermissionsHidePrompt(){
                // Informational only: the custom permission dialog owns completion.
            }
            @Override public boolean onCreateWindow(WebView view,boolean dialog,boolean userGesture,android.os.Message resultMsg){
                if(!userGesture||standaloneMode)return false;
                Tab sourceTab=findTab(view);
                String origin=originForUrl(view.getUrl());
                if(sourceTab==null||origin==null)return false;
                String popupHost=Uri.parse(view.getUrl()).getHost();
                if(!Boolean.parseBoolean(websiteSetting(popupHost,WebsiteSettingsPolicy.Key.POPUPS,"true"))){
                    recordBrowserEvent(view,"POPUP_BLOCKED_BY_WEBSITE_SETTING "+origin);
                    return false;
                }
                int decision=getSitePermissionDecision(sourceTab,origin,"popup");
                if(decision<0)return false;
                if(decision>0){completePopupRequest(resultMsg);return true;}
                showSiteActionPrompt(sourceTab,origin,"popup","Allow pop-up?",
                    origin+" wants to open a new tab.",
                    ()->completePopupRequest(resultMsg),
                    ()->rejectPopupRequest(resultMsg));
                return true;
            }
            @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message){
                if(message!=null){String msg=message.message()==null?"":message.message();if(msg.length()>350)msg=msg.substring(0,350);
                    recordBrowserEvent(ownerWeb,"JS_CONSOLE "+message.messageLevel()+" "+msg+" @"+message.sourceId()+":"+message.lineNumber());
                    if(ownerTab!=null&&isYouTubeUrl(ownerTab.url))android.util.Log.w("ABYouTubeConsole",msg+" ["+message.messageLevel()+"]");}
                return true;
            }
            @Override public void onCloseWindow(WebView window){
                Tab t=findTab(window); if(t!=null){int index=tabs.indexOf(t);if(index>=0&&tabs.size()>1)closeTab(index);}
            }
            @Override public void onShowCustomView(View view,CustomViewCallback callback){showHtml5Fullscreen(view,callback);}
            @Override public void onHideCustomView(){hideHtml5Fullscreen();}
            @Override public void onProgressChanged(WebView v,int p){
                if(v==web){
                    progress.setProgress(p);
                    boolean loading=p<100;
                    progressContainer.setVisibility(loading?View.VISIBLE:View.GONE);
                    cancelLoadingButton.setVisibility(loading?View.VISIBLE:View.GONE);
                }
            }
            @Override public void onReceivedTitle(WebView v,String t){
                if(t!=null){
                    Tab tab=findTab(v); if(tab!=null){tab.title=t;if(v==web)setTitle(t+" — A B");refreshTabs();persistState();}
                }
            }
        });
        web.setOnLongClickListener(v->{
            WebView source=(WebView)v;
            WebView.HitTestResult hit=source.getHitTestResult();
            if(hit==null)return false;
            int type=hit.getType();
            if(type==WebView.HitTestResult.IMAGE_TYPE||type==WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE){
                String imageUrl=hit.getExtra();if(imageUrl!=null&&!imageUrl.isEmpty()){showImageActions(source,imageUrl);return true;}
            }
            if(type==WebView.HitTestResult.ANCHOR_TYPE||type==WebView.HitTestResult.SRC_ANCHOR_TYPE){
                String link=hit.getExtra();if(link!=null&&!link.isEmpty()){showLinkActions(source,link);return true;}
            }
            if(type==WebView.HitTestResult.UNKNOWN_TYPE&&lastWebTouchView==source){
                // Native WebView selection gets first chance. Only show A B's
                // fallback text actions when the page explicitly disables selection.
                final float touchX=lastWebTouchX,touchY=lastWebTouchY;
                String probe="(function(x,y){try{var e=document.elementFromPoint(x,y);if(!e)return JSON.stringify({blocked:false,text:''});var s=getComputedStyle(e),blocked=s.userSelect==='none'||s.webkitUserSelect==='none';var p=e;while(p&&p!==document.body&&!/^(P|LI|PRE|BLOCKQUOTE|H[1-6]|TD|TH|ARTICLE)$/.test(p.tagName))p=p.parentElement;if(!p)p=e;return JSON.stringify({blocked:blocked,text:(p.innerText||p.textContent||'').trim()});}catch(e){return JSON.stringify({blocked:false,text:''});}})("+touchX+","+touchY+")";
                source.evaluateJavascript(probe,value->{
                    try{
                        Object parsed=new org.json.JSONTokener(value).nextValue();
                        if(parsed instanceof String){
                            org.json.JSONObject result=new org.json.JSONObject((String)parsed);
                            if(result.optBoolean("blocked",false)&&!result.optString("text","").trim().isEmpty())
                                showTextActions(source,touchX,touchY);
                        }
                    }catch(Exception ignored){}
                });
                return false;
            }
            return false;
        });
        final java.util.concurrent.atomic.AtomicReference<String> interceptPageUrl=new java.util.concurrent.atomic.AtomicReference<>(web.getUrl());
        web.setWebViewClient(new WebViewClient(){
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap favicon){
                interceptPageUrl.set(url);
                if(v==web){progress.setProgress(0);progressContainer.setVisibility(View.VISIBLE);cancelLoadingButton.setVisibility(View.VISIBLE);}
                recordBrowserEvent(v,"PAGE_START "+url);
                if(isYouTubeUrl(url))youtubeNetworkIssues.clear();
                applyUserAgentForUrl(v,url);
                applyWebsiteSettings(v,url);
                applyBackForwardCacheForSite(v,url);
                super.onPageStarted(v,url,favicon);
            }
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest request){
                if(request!=null&&request.getUrl()!=null){
                    String pageUrl=request.isForMainFrame()?request.getUrl().toString():interceptPageUrl.get();
                    String resourceUrl=request.getUrl().toString();
                    if(isSiteAdBlockingEnabled(pageUrl)&&(isBlockedResource(resourceUrl)||isSiteAdRuleBlocked(pageUrl,resourceUrl))){
                        return new android.webkit.WebResourceResponse("text/plain","UTF-8",new java.io.ByteArrayInputStream(new byte[0]));
                    }
                }
                Tab tab=findTab(v);
                if(tab!=null&&request!=null&&request.getUrl()!=null)VpnTabs.learn(tab.id,request.getUrl().getHost());
                return null;
            }
            @Override public void onPageFinished(WebView v,String url){
                if(v==web){progressContainer.setVisibility(View.GONE);cancelLoadingButton.setVisibility(View.GONE);}
                recordBrowserEvent(v,"PAGE_FINISHED "+url);
                applyBlockedResourcesToPage(v);
                Tab pageTab=findTab(v);if(pageTab!=null)applyNightModeToPage(v,pageTab);
                if(isYouTubeUrl(url))v.evaluateJavascript("(function(){if(window.__abMediaWatch)return;window.__abMediaWatch=true;function watch(){document.querySelectorAll(\u0027video\u0027).forEach(function(v){if(v.__abWatched)return;v.__abWatched=true;[\u0027play\u0027,\u0027playing\u0027,\u0027waiting\u0027,\u0027stalled\u0027,\u0027error\u0027,\u0027loadedmetadata\u0027,\u0027canplay\u0027].forEach(function(e){v.addEventListener(e,function(){console.log(\u0027[AB video] \u0027+e+\u0027 ready=\u0027+v.readyState+\u0027 network=\u0027+v.networkState+\u0027 paused=\u0027+v.paused+\u0027 muted=\u0027+v.muted);});});});}new MutationObserver(watch).observe(document.documentElement,{childList:true,subtree:true});watch();})()",null);
                Tab tab=findTab(v);
                if(tab!=null){
                    boolean homePage=isHomePageUrl(url);
                    tab.url=homePage?HOME_URL:url;VpnTabs.learn(tab.id,Uri.parse(url).getHost());
                    String t=v.getTitle();if(homePage)tab.title="A B Home";else if(t!=null&&!t.isEmpty())tab.title=t;
                    if(!homePage)recordHistory(url,tab.title);
                    if(tab.restoreScroll&&tab.scrollY>0){final int restoreY=tab.scrollY;tab.restoreScroll=false;v.postDelayed(()->v.evaluateJavascript("(function(y){var n=0;var timer=setInterval(function(){var r=document.scrollingElement||document.documentElement||document.body;var max=r?Math.max(0,r.scrollHeight-innerHeight):0;window.scrollTo(0,Math.min(y,max));if(++n>20||(max>0&&window.scrollY>=Math.min(y,max)-2))clearInterval(timer);},250);})("+restoreY+");",null),300);}
                }
                if(v==web){address.setText(isHomePageUrl(url)?"Home":url);refreshTabs();}
                VpnTabs.sync();
                persistState();
            }
            @Override public void onReceivedHttpError(WebView v,WebResourceRequest request,android.webkit.WebResourceResponse response){
                if(request!=null&&request.getUrl()!=null&&response!=null&&response.getStatusCode()>=400){
                    recordBrowserEvent(v,"HTTP_ERROR "+response.getStatusCode()+" "+request.getUrl().getHost()+request.getUrl().getPath());
                    if(response.getStatusCode()==429&&request.isForMainFrame()){
                        String retryAfter="";
                        try{if(response.getResponseHeaders()!=null)retryAfter=response.getResponseHeaders().get("Retry-After");}catch(Exception ignored){}
                        recordBrowserEvent(v,"RATE_LIMITED 429 "+request.getUrl().getHost()+" retryAfter="+(retryAfter==null?"":retryAfter));
                        toast("This website is rate-limiting requests. Wait a little before retrying.");
                    }
                }
                if(request!=null&&request.getUrl()!=null&&response!=null&&isYouTubeMediaHost(request.getUrl().getHost())&&response.getStatusCode()>=400)
                    recordYouTubeNetworkIssue("HTTP "+response.getStatusCode()+" "+request.getUrl().getHost()+request.getUrl().getPath());
                super.onReceivedHttpError(v,request,response);
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest request,android.webkit.WebResourceError error){
                if(request!=null&&request.getUrl()!=null&&error!=null&&request.isForMainFrame())
                    recordBrowserEvent(v,"MAIN_FRAME_ERROR "+error.getErrorCode()+" "+error.getDescription()+" "+request.getUrl());
                if(request!=null&&request.getUrl()!=null&&error!=null&&isYouTubeMediaHost(request.getUrl().getHost()))
                    recordYouTubeNetworkIssue("Network "+error.getErrorCode()+" "+error.getDescription()+" "+request.getUrl().getHost());
                super.onReceivedError(v,request,error);
            }
            @Override public boolean onRenderProcessGone(WebView crashedView,android.webkit.RenderProcessGoneDetail detail){
                boolean crashed=detail!=null&&detail.didCrash();
                Tab crashedTab=findTab(crashedView);
                recordBrowserEvent(crashedView,"RENDER_PROCESS_GONE crashed="+crashed);
                if(crashedTab!=null){
                    int scroll=crashedView.getScrollY();
                    if(scroll>0){crashedTab.scrollY=scroll;crashedTab.restoreScroll=true;}
                    String currentUrl=crashedView.getUrl();
                    if(currentUrl!=null&&!currentUrl.isEmpty())crashedTab.url=currentUrl;
                    crashedTab.view=null;
                }
                if(crashedView==web)web=null;
                try{if(tabHost!=null&&crashedView.getParent()==tabHost)tabHost.removeView(crashedView);}catch(Throwable ignored){}
                try{crashedView.destroy();}catch(Throwable ignored){}
                if(crashedTab!=null&&tabs.indexOf(crashedTab)==selectedTab){
                    toast("This page crashed. Restoring the tab…");
                    showSelectedTab();
                }else{
                    refreshTabs();
                    persistState();
                }
                return true;
            }
            @Override public void onReceivedSslError(WebView v,android.webkit.SslErrorHandler handler,android.net.http.SslError error){
                recordBrowserEvent(v,"SSL_ERROR "+(error==null?"unknown":error.toString()));
                runOnUiThread(()->showSslCertificateDecision(v,handler,error));
            }
            @Override public void onReceivedHttpAuthRequest(WebView v,android.webkit.HttpAuthHandler handler,String host,String realm){
                recordBrowserEvent(v,"HTTP_AUTH_CHALLENGE "+host+" realm="+(realm==null?"":realm));
                runOnUiThread(()->showHttpAuthPrompt(v,handler,host,realm));
            }
            @Override public void onReceivedClientCertRequest(WebView v,android.webkit.ClientCertRequest request){
                if(request==null)return;
                String certHost=request.getHost();
                recordBrowserEvent(v,"CLIENT_CERT_CHALLENGE "+certHost);
                runOnUiThread(()->chooseClientCertificate(v,request,certHost));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                Uri uri=r.getUrl();String scheme=uri.getScheme();recordBrowserEvent(v,"NAV_REQUEST "+uri);
                if(isBlockedResource(uri.toString())){recordBrowserEvent(v,"AD_BLOCKED "+uri);toast("Blocked by your ad filter");return true;}
                if("abhome".equalsIgnoreCase(scheme)){handleHomePageAction(uri);return true;}
                if("file".equalsIgnoreCase(scheme)){
                    String savedDir=new java.io.File(getFilesDir(),"saved_pages").getAbsolutePath()+java.io.File.separator;
                    String filePath=uri.getPath();
                    return filePath==null||!filePath.startsWith(savedDir)||!new java.io.File(filePath).isFile();
                }
                if("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme)||"about".equalsIgnoreCase(scheme)||"blob".equalsIgnoreCase(scheme)){
                    if(Build.VERSION.SDK_INT>=24&&r.isForMainFrame()&&r.isRedirect()&&("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))){
                        Tab sourceTab=findTab(v);
                        String sourceOrigin=originForUrl(v.getUrl());
                        String targetOrigin=originForUrl(uri.toString());
                        if(sourceTab!=null&&sourceOrigin!=null&&targetOrigin!=null&&!sourceOrigin.equalsIgnoreCase(targetOrigin)){
                            String redirectHost=Uri.parse(v.getUrl()).getHost();
                            String redirectMode=websitePermissionMode(redirectHost,WebsiteSettingsPolicy.Key.PAGE_REDIRECTION);
                            if("block".equals(redirectMode)){
                                recordBrowserEvent(v,"CROSS_ORIGIN_REDIRECT_BLOCKED_BY_WEBSITE_SETTING "+uri);
                                return true;
                            }
                            if(!"allow".equals(redirectMode)){
                                int decision=getSitePermissionDecision(sourceTab,sourceOrigin,"redirect");
                                if(decision<0){recordBrowserEvent(v,"CROSS_ORIGIN_REDIRECT_BLOCKED "+uri);return true;}
                                if(decision==0){
                                    final String redirectTarget=uri.toString();
                                    showSiteActionPrompt(sourceTab,sourceOrigin,"redirect","Allow cross-origin redirect?",
                                        sourceOrigin+" is redirecting this tab to "+targetOrigin+".",
                                        ()->v.post(()->{if(!isFinishing()){loadUrlWithWebsiteSettings(v,redirectTarget);}}),
                                        ()->recordBrowserEvent(v,"CROSS_ORIGIN_REDIRECT_BLOCKED "+redirectTarget));
                                    return true;
                                }
                            }
                        }
                    }
                    applyUserAgentForUrl(v,uri.toString());
                    if(r.isForMainFrame())applyWebsiteSettings(v,uri.toString());
                    // Google sometimes completes its /goto redirect without committing the
                    // final YouTube main-frame navigation in WebView. Commit that destination
                    // directly instead of leaving the user on the old Google results page.
                    String sourceHost=null;
                    try{sourceHost=Uri.parse(v.getUrl()).getHost();}catch(Exception ignored){}
                    if(r.isForMainFrame()&&isYouTubeUrl(uri.toString())&&isGoogleHost(sourceHost)){
                        final String target=uri.toString();
                        recordBrowserEvent(v,"NAV_REDIRECT_DIRECT "+target);
                        v.post(()->{if(!isFinishing()){loadUrlWithWebsiteSettings(v,target);}});
                        return true;
                    }
                    return false;
                }
                try{
                    android.content.Intent intent;
                    if("intent".equalsIgnoreCase(scheme))intent=android.content.Intent.parseUri(uri.toString(),android.content.Intent.URI_INTENT_SCHEME);
                    else intent=new android.content.Intent(android.content.Intent.ACTION_VIEW,uri);
                    if(intent.resolveActivity(getPackageManager())!=null){
                        final android.content.Intent launchIntent=intent;
                        Tab sourceTab=findTab(v);String origin=originForUrl(v.getUrl());
                        String websiteMode=origin==null?"ask":websitePermissionMode(Uri.parse(origin).getHost(),WebsiteSettingsPolicy.Key.EXTERNAL_APPS);
                        Runnable launch=()->{try{startActivity(launchIntent);}catch(Exception e){toast("Cannot open link: "+e.getMessage());}};
                        if("block".equals(websiteMode))recordBrowserEvent(v,"EXTERNAL_APP_BLOCKED_BY_WEBSITE_SETTING "+(origin==null?"unknown origin":origin));
                        else if("allow".equals(websiteMode))launch.run();
                        else if(sourceTab==null||origin==null){
                            String source=origin==null?"This page":origin;
                            new android.app.AlertDialog.Builder(MainActivity.this).setTitle("Open another app?")
                                .setMessage(source+" wants to open an external app using this link.")
                                .setPositiveButton("Open",(d,w)->launch.run()).setNegativeButton("Cancel",null).show();
                        }else{
                            int decision=getSitePermissionDecision(sourceTab,origin,"external_app");
                            if(decision>0)launch.run();
                            else if(decision==0)showSiteActionPrompt(sourceTab,origin,"external_app","Open another app?",
                                origin+" wants to open an external app using this link.",
                                launch,()->{});
                        }
                    }else toast("No app can open this link");
                }catch(Exception e){toast("Cannot open link: "+e.getMessage());}
                return true;
            }
        });
        final WebView downloadView = web;
        downloadView.setDownloadListener((url,ua,cd,mime,len)->httpDownload(downloadView,url,ua,cd,mime));
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)){
            WebViewCompat.addWebMessageListener(web,"ABBridge",java.util.Collections.singleton("*"),(v,msg,origin,main,reply)->{
                if(origin==null)return;
                String scheme=origin.getScheme();
                boolean webOrigin="https".equalsIgnoreCase(scheme)||"http".equalsIgnoreCase(scheme);
                boolean opaqueSubframe=!main&&"null".equals(origin.toString());
                if(!webOrigin&&!opaqueSubframe)return;
                receiveWebMessage(msg.getData(),v,origin,main,reply);
            });
                    installBlobHook();
                    if(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)){
                        try{
                            WebViewCompat.addDocumentStartJavaScript(web,clipboardPermissionScript(),
                                java.util.Collections.singleton("https://*"));
                            recordBrowserEvent(ownerWeb,"SITE_CLIPBOARD_PERMISSION_BRIDGE enabled");
                        }catch(Throwable e){recordBrowserEvent(ownerWeb,"SITE_CLIPBOARD_PERMISSION_BRIDGE failed "+e.getClass().getSimpleName());}
                        try{
                            WebViewCompat.addDocumentStartJavaScript(web,youtubeMediaDiagnosticScript(),
                                new java.util.HashSet<>(java.util.Arrays.asList("https://youtube.com","https://*.youtube.com","https://*.youtube-nocookie.com")));
                            recordBrowserEvent(ownerWeb,"YOUTUBE_DOC_START_DIAGNOSTICS enabled");
                        }catch(Throwable e){recordBrowserEvent(ownerWeb,"YOUTUBE_DOC_START_DIAGNOSTICS failed "+e.getClass().getSimpleName()+": "+e.getMessage());}
                    }else recordBrowserEvent(ownerWeb,"YOUTUBE_DOC_START_DIAGNOSTICS unsupported");
        }
    }



    private String originForUrl(String raw){
        try{
            android.net.Uri uri=android.net.Uri.parse(raw);
            String scheme=uri.getScheme(),host=uri.getHost();
            if(host==null||scheme==null||!("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme)))return null;
            int port=uri.getPort();
            return scheme.toLowerCase(java.util.Locale.ROOT)+"://"+host.toLowerCase(java.util.Locale.ROOT)+(port<0?"":":"+port);
        }catch(Throwable ignored){return null;}
    }

    private interface SiteChoiceListener { void onChoice(int which); }

    // A custom layout keeps the explanation and all choices visible together.
    private void showSiteChoiceDialog(String title,String message,String[] choices,SiteChoiceListener listener,Runnable onCancel){
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20),dp(12),dp(20),dp(8));
        TextView explanation=new TextView(this);
        explanation.setText(message);
        explanation.setTextSize(14);
        explanation.setTextColor(0xFF263238);
        explanation.setPadding(0,0,0,dp(12));
        panel.addView(explanation,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<choices.length;i++){
            final int choice=i;
            Button option=new Button(this);
            option.setText(choices[i]);
            option.setAllCaps(false);
            panel.addView(option,new LinearLayout.LayoutParams(-1,dp(48)));
            option.setOnClickListener(v->{
                android.app.AlertDialog dialog=(android.app.AlertDialog)panel.getTag();
                if(dialog!=null)dialog.dismiss();
                listener.onChoice(choice);
            });
        }
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle(title).setView(panel).create();
        panel.setTag(dialog);
        dialog.setOnCancelListener(d->{if(onCancel!=null)onCancel.run();});
        dialog.show();
    }

    private void showSiteActionPrompt(Tab tab,String origin,String kind,String title,String message,Runnable allow,Runnable block){
        String[] choices={"Allow this time","Always allow in this tab","Always allow in all tabs","Block this time","Always block in this tab","Always block in all tabs"};
        showSiteChoiceDialog(title,message,choices,which->{
            if(which==0){allow.run();return;}
            if(which==1||which==2){
                saveSitePermissionDecision(which==1?"tab:"+tab.id:"all",origin,kind,1);
                allow.run();return;
            }
            if(which==4||which==5)saveSitePermissionDecision(which==4?"tab:"+tab.id:"all",origin,kind,-1);
            block.run();
        },block);
    }

    private void rejectPopupRequest(android.os.Message resultMsg){
        if(resultMsg==null)return;
        try{
            WebView.WebViewTransport transport=(WebView.WebViewTransport)resultMsg.obj;
            transport.setWebView(null);resultMsg.sendToTarget();
        }catch(Throwable ignored){}
    }

    private void completePopupRequest(android.os.Message resultMsg){
        if(resultMsg==null)return;
        try{
            WebView.WebViewTransport transport=(WebView.WebViewTransport)resultMsg.obj;
            if(isFinishing()){transport.setWebView(null);resultMsg.sendToTarget();return;}
            createTab("about:blank",false);
            Tab popup=getSelectedTab();
            if(popup==null||popup.view==null){transport.setWebView(null);resultMsg.sendToTarget();return;}
            transport.setWebView(popup.view);resultMsg.sendToTarget();
        }catch(Throwable e){
            try{WebView.WebViewTransport transport=(WebView.WebViewTransport)resultMsg.obj;transport.setWebView(null);resultMsg.sendToTarget();}catch(Throwable ignored){}
        }
    }

    private String permissionScopeKey(String scope,String origin,String kind){
        return scope+"|"+origin+"|"+kind;
    }

    private int getSitePermissionDecision(Tab tab,String origin,String kind){
        android.content.SharedPreferences p=getSharedPreferences(SITE_PERMISSION_PREFS,MODE_PRIVATE);
        if(tab!=null&&p.contains(permissionScopeKey("tab:"+tab.id,origin,kind)))
            return p.getInt(permissionScopeKey("tab:"+tab.id,origin,kind),0);
        return p.getInt(permissionScopeKey("all",origin,kind),0);
    }

    private void saveSitePermissionDecision(String scope,String origin,String kind,int decision){
        if(scope==null||origin==null||origin.isEmpty())return;
        getSharedPreferences(SITE_PERMISSION_PREFS,MODE_PRIVATE).edit()
            .putInt(permissionScopeKey(scope,origin,kind),decision).apply();
    }

    private boolean hasAndroidRuntimePermissions(String[] needed){
        for(String permission:needed)if(checkSelfPermission(permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return false;
        return true;
    }

    private void clearPendingWebMedia(){
        pendingWebPermissionRequest=null;pendingRuntimePermissions=null;
        pendingWebPermissionOrigin=null;pendingWebPermissionTabId=null;
        pendingWebPermissionScope=null;pendingWebPermissionKinds=null;
    }

    private void requestWebMediaPermission(WebView view,android.webkit.PermissionRequest request){
        if(request==null)return;
        Tab tab=findTab(view);
        String origin=request.getOrigin()==null?"":request.getOrigin().toString();
        if(tab==null||origin.isEmpty()||!(origin.startsWith("https://")||origin.startsWith("http://"))){request.deny();return;}
        java.util.ArrayList<String> runtime=new java.util.ArrayList<>();
        java.util.ArrayList<String> kinds=new java.util.ArrayList<>();
        for(String resource:request.getResources()){
            if(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)){
                runtime.add(android.Manifest.permission.CAMERA);kinds.add("camera");
            }else if(android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)){
                runtime.add(android.Manifest.permission.RECORD_AUDIO);kinds.add("microphone");
            }else{request.deny();return;}
        }
        if(kinds.isEmpty()){request.deny();return;}
        boolean allAllowed=true;
        String permissionHost=Uri.parse(origin).getHost();
        for(String kind:kinds){
            WebsiteSettingsPolicy.Key policyKey="camera".equals(kind)?WebsiteSettingsPolicy.Key.CAMERA:WebsiteSettingsPolicy.Key.MICROPHONE;
            String websiteMode=websitePermissionMode(permissionHost,policyKey);
            if("block".equals(websiteMode)){request.deny();return;}
            if("allow".equals(websiteMode))continue;
            int decision=getSitePermissionDecision(tab,origin,kind);
            if(decision<0){request.deny();return;}
            if(decision!=1)allAllowed=false;
        }
        if(allAllowed){beginWebMediaGrant(request,tab,origin,kinds.toArray(new String[0]),runtime.toArray(new String[0]),null);return;}
        String what=kinds.size()==2?"camera and microphone":kinds.get(0);
        String[] choices={"Allow this time","Always allow in this tab","Always allow in all tabs","Block this time","Always block in this tab","Always block in all tabs"};
        showSiteChoiceDialog("Site permission",origin+" wants to use your "+what+".",choices,which->{
            if(which==3){request.deny();return;}
            if(which==4||which==5){
                String scope=which==4?"tab:"+tab.id:"all";
                for(String kind:kinds)saveSitePermissionDecision(scope,origin,kind,-1);
                request.deny();return;
            }
            String scope=which==1?"tab:"+tab.id:which==2?"all":null;
            beginWebMediaGrant(request,tab,origin,kinds.toArray(new String[0]),runtime.toArray(new String[0]),scope);
        },request::deny);
    }

    private void beginWebMediaGrant(android.webkit.PermissionRequest request,Tab tab,String origin,String[] kinds,String[] needed,String scope){
        pendingWebPermissionRequest=request;pendingRuntimePermissions=needed;
        pendingWebPermissionOrigin=origin;pendingWebPermissionTabId=tab==null?null:tab.id;
        pendingWebPermissionScope=scope;pendingWebPermissionKinds=kinds;
        if(hasAndroidRuntimePermissions(needed))grantPendingWebMediaPermission();
        else requestPermissions(needed,REQUEST_WEB_MEDIA_PERMISSION);
    }

    private void grantPendingWebMediaPermission(){
        if(pendingWebPermissionRequest==null||pendingRuntimePermissions==null)return;
        android.webkit.PermissionRequest request=pendingWebPermissionRequest;
        boolean granted=hasAndroidRuntimePermissions(pendingRuntimePermissions);
        if(granted&&pendingWebPermissionScope!=null&&pendingWebPermissionKinds!=null){
            for(String kind:pendingWebPermissionKinds)saveSitePermissionDecision(pendingWebPermissionScope,pendingWebPermissionOrigin,kind,1);
        }
        clearPendingWebMedia();
        if(granted)request.grant(request.getResources());else request.deny();
    }

    private void requestWebLocationPermission(WebView requestingWeb,String origin,android.webkit.GeolocationPermissions.Callback callback){
        if(origin==null||!(origin.startsWith("https://")||origin.startsWith("http://"))){callback.invoke(origin,false,false);return;}
        Tab tab=findTab(requestingWeb);
        if(tab==null){callback.invoke(origin,false,false);return;}
        String websiteMode=websitePermissionMode(Uri.parse(origin).getHost(),WebsiteSettingsPolicy.Key.LOCATION);
        if("block".equals(websiteMode)){callback.invoke(origin,false,false);return;}
        if("allow".equals(websiteMode)){beginWebLocationGrant(origin,callback,tab,null);return;}
        int decision=getSitePermissionDecision(tab,origin,"location");
        if(decision<0){callback.invoke(origin,false,false);return;}
        if(decision>0){beginWebLocationGrant(origin,callback,tab,null);return;}
        String[] choices={"Allow this time","Always allow in this tab","Always allow in all tabs","Block this time","Always block in this tab","Always block in all tabs"};
        showSiteChoiceDialog("Location permission",origin+" wants to know your device location.",choices,which->{
            if(which==3){callback.invoke(origin,false,false);return;}
            if(which==4||which==5){
                saveSitePermissionDecision(which==4?"tab:"+tab.id:"all",origin,"location",-1);
                callback.invoke(origin,false,false);return;
            }
            String scope=which==1?"tab:"+tab.id:which==2?"all":null;
            beginWebLocationGrant(origin,callback,tab,scope);
        },()->callback.invoke(origin,false,false));
    }

    private void beginWebLocationGrant(String origin,android.webkit.GeolocationPermissions.Callback callback,Tab tab,String scope){
        pendingGeoOrigin=origin;pendingGeoCallback=callback;pendingGeoTabId=tab==null?null:tab.id;pendingGeoScope=scope;
        String[] needed={android.Manifest.permission.ACCESS_COARSE_LOCATION,android.Manifest.permission.ACCESS_FINE_LOCATION};
        boolean coarse=checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean fine=checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED;
        if(LocationPermissionPolicy.hasLocationAccess(coarse,fine))completePendingWebLocation(true);
        else requestPermissions(needed,REQUEST_WEB_LOCATION_PERMISSION);
    }

    private void completePendingWebLocation(boolean granted){
        String origin=pendingGeoOrigin;android.webkit.GeolocationPermissions.Callback callback=pendingGeoCallback;
        if(granted&&pendingGeoScope!=null)saveSitePermissionDecision(pendingGeoScope,origin,"location",1);
        pendingGeoOrigin=null;pendingGeoCallback=null;pendingGeoTabId=null;pendingGeoScope=null;
        if(callback!=null)callback.invoke(origin,granted,false);
    }

    private String sslCertificateFingerprint(android.net.http.SslCertificate certificate){
        if(certificate==null)return null;
        try{
            java.security.cert.X509Certificate x509=null;
            try{
                java.lang.reflect.Method getter=certificate.getClass().getMethod("getX509Certificate");
                Object value=getter.invoke(certificate);
                if(value instanceof java.security.cert.X509Certificate)x509=(java.security.cert.X509Certificate)value;
            }catch(Throwable ignored){}
            byte[] encoded=null;
            if(x509!=null)encoded=x509.getEncoded();
            if(encoded==null){
                try{
                    android.os.Bundle state=android.net.http.SslCertificate.saveState(certificate);
                    encoded=state==null?null:state.getByteArray("x509-certificate");
                }catch(Throwable ignored){}
            }
            if(encoded==null||encoded.length==0)return null;
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(encoded);
            StringBuilder out=new StringBuilder();
            for(byte b:digest)out.append(String.format(java.util.Locale.US,"%02X",b));
            return out.toString();
        }catch(Throwable ignored){return null;}
    }

    private boolean hasSavedSslException(Tab tab,String host,String fingerprint){
        if(host==null||host.isEmpty()||fingerprint==null)return false;
        android.content.SharedPreferences p=getSharedPreferences(SSL_EXCEPTION_PREFS,MODE_PRIVATE);
        String suffix="|"+host.toLowerCase(java.util.Locale.ROOT)+"|"+fingerprint;
        return (tab!=null&&p.getBoolean("tab:"+tab.id+suffix,false))||p.getBoolean("all"+suffix,false);
    }

    private void showSslCertificateDecision(WebView view,android.webkit.SslErrorHandler handler,android.net.http.SslError error){
        if(handler==null)return;
        String url=error==null?null:error.getUrl();
        String parsedHost=null;
        try{parsedHost=android.net.Uri.parse(url).getHost();}catch(Throwable ignored){}
        final String sslHost=parsedHost;
        android.net.http.SslCertificate certificate=error==null?null:error.getCertificate();
        final String fingerprint=sslCertificateFingerprint(certificate);
        final Tab tab=findTab(view);
        if(hasSavedSslException(tab,sslHost,fingerprint)){handler.proceed();return;}
        String detail=error==null?"The certificate could not be verified.":error.toString();
        String warning="A B cannot verify the identity of "+(sslHost==null?"this website":sslHost)+".\n\n"+detail+
            "\n\nAllowing this connection can expose passwords, messages and other data to interception. Only continue if you trust this site.";
        java.util.ArrayList<String> choices=new java.util.ArrayList<>();
        choices.add("Allow this time");
        if(fingerprint!=null&&tab!=null&&sslHost!=null&&!sslHost.isEmpty()){choices.add("Always allow in this tab");choices.add("Always allow in all tabs");}
        choices.add("Cancel");
        String[] items=choices.toArray(new String[0]);
        showSiteChoiceDialog("SSL certificate warning",warning,items,which->{
            String choice=items[which];
            if("Cancel".equals(choice)){handler.cancel();return;}
            if("Always allow in this tab".equals(choice)||"Always allow in all tabs".equals(choice)){
                String scope="Always allow in this tab".equals(choice)?"tab:"+tab.id:"all";
                getSharedPreferences(SSL_EXCEPTION_PREFS,MODE_PRIVATE).edit()
                    .putBoolean(scope+"|"+sslHost.toLowerCase(java.util.Locale.ROOT)+"|"+fingerprint,true).apply();
            }
            handler.proceed();
        },handler::cancel);
    }

    private void showSitePermissionSettings(String tabId){
        android.content.SharedPreferences p=getSharedPreferences(SITE_PERMISSION_PREFS,MODE_PRIVATE);
        String tabPrefix=tabId==null?null:"tab:"+tabId+"|";
        java.util.ArrayList<String> keys=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        java.util.TreeMap<String,String> sortedPermissions=new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(java.util.Map.Entry<String,?> entry:p.getAll().entrySet()){
            String key=entry.getKey();
            boolean tabRule=tabPrefix!=null&&key.startsWith(tabPrefix);
            boolean allRule=key.startsWith("all|");
            if(tabId==null?!allRule:!(tabRule||allRule))continue;
            int value=entry.getValue() instanceof Integer?(Integer)entry.getValue():0;
            String prefix=tabRule?tabPrefix:"all|";
            String rest=key.substring(prefix.length());int split=rest.lastIndexOf('|');
            if(split<0)continue;
            String origin=rest.substring(0,split),kind=rest.substring(split+1);
            String label=origin+" — "+kind+" — "+(value>0?"Always allow":"Blocked")+(tabId!=null?(tabRule?" — This tab":" — All tabs"):"");
            sortedPermissions.put(label,key);
        }
        for(java.util.Map.Entry<String,String> permission:sortedPermissions.entrySet()){
            labels.add(permission.getKey());
            keys.add(permission.getValue());
        }
        String title=tabId==null?"All-tab site permissions":"Site permissions affecting this tab";
        if(labels.isEmpty()){
            new android.app.AlertDialog.Builder(this).setTitle(title)
                .setMessage("No saved site permissions yet. When a site asks for location, camera, microphone, clipboard or another supported permission, choose an option in its prompt. Saved choices will appear here.")
                .setPositiveButton("OK",null).show();return;
        }
        new android.app.AlertDialog.Builder(this).setTitle(title)
            .setItems(labels.toArray(new String[0]),(d,which)->{
                String key=keys.get(which);
                new android.app.AlertDialog.Builder(this).setMessage(labels.get(which))
                    .setPositiveButton("Remove",(dd,ww)->{p.edit().remove(key).apply();showSitePermissionSettings(tabId);})
                    .setNegativeButton("Keep",null).show();
            }).setNeutralButton("Clear listed rules",(d,w)->{
                android.content.SharedPreferences.Editor edit=p.edit();
                for(String key:keys)edit.remove(key);
                edit.apply();showSitePermissionSettings(tabId);
            }).setNegativeButton("Close",null).show();
    }

    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==REQUEST_WEB_MEDIA_PERMISSION)grantPendingWebMediaPermission();
        else if(requestCode==REQUEST_WEB_LOCATION_PERMISSION){
            boolean granted=checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED||checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED;
            completePendingWebLocation(granted);
        }
    }

    private boolean launchFileChooser(android.webkit.ValueCallback<Uri[]> callback,WebChromeClient.FileChooserParams params){
        if(pendingFileCallback!=null)pendingFileCallback.onReceiveValue(null);
        pendingFileCallback=callback; pendingCameraUri=null; pendingCameraFile=null;
        try{
            android.content.Intent pick=params.createIntent();
            pick.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            android.content.Intent chooser=android.content.Intent.createChooser(pick,"Choose a file");
            boolean acceptsImages=false;
            String[] types=params.getAcceptTypes();
            if(types!=null)for(String type:types)if(type!=null&&(type.startsWith("image/")||type.equals("*/*"))){acceptsImages=true;break;}
            if(acceptsImages){
                File dir=new File(getCacheDir(),"camera");
                if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create camera cache");
                pendingCameraFile=new File(dir,"upload-"+System.currentTimeMillis()+".jpg");
                pendingCameraUri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".fileprovider",pendingCameraFile);
                android.content.Intent camera=new android.content.Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                camera.putExtra(MediaStore.EXTRA_OUTPUT,pendingCameraUri);
                camera.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION|android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                chooser.putExtra(android.content.Intent.EXTRA_INITIAL_INTENTS,new android.content.Intent[]{camera});
            }
            startActivityForResult(chooser,REQUEST_FILE_CHOOSER);
            return true;
        }catch(Exception e){
            pendingFileCallback=null; callback.onReceiveValue(null);
            toast("Cannot open file picker: "+e.getMessage()); return false;
        }
    }

    private void showHtml5Fullscreen(View view,WebChromeClient.CustomViewCallback callback){
        if(view==null)return;
        if(fullscreenCustomView!=null){if(callback!=null)callback.onCustomViewHidden();return;}
        fullscreenCustomView=view; fullscreenCallback=callback;
        fullscreenContainer=new FrameLayout(this); fullscreenContainer.setBackgroundColor(android.graphics.Color.BLACK);
        fullscreenContainer.addView(view,new FrameLayout.LayoutParams(-1,-1));
        ((FrameLayout)getWindow().getDecorView()).addView(fullscreenContainer,new FrameLayout.LayoutParams(-1,-1));
        if(toolbar!=null)toolbar.setVisibility(View.GONE);
        if(progress!=null)progress.setVisibility(View.GONE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void hideHtml5Fullscreen(){
        if(fullscreenCustomView==null)return;
        if(fullscreenContainer!=null){
            ((FrameLayout)getWindow().getDecorView()).removeView(fullscreenContainer);
            fullscreenContainer.removeAllViews();
        }
        fullscreenCustomView=null; fullscreenContainer=null;
        WebChromeClient.CustomViewCallback callback=fullscreenCallback; fullscreenCallback=null;
        if(callback!=null)callback.onCustomViewHidden();
        if(toolbar!=null)toolbar.setVisibility(buttonsHidden?View.GONE:View.VISIBLE);
        applyFullScreenMode();
    }

    private interface ImageFileCallback { void onResult(java.io.File file,String mime,String error); }

    private boolean isContextOptionEnabled(String id){
        return getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean("context_"+id,true);
    }

    private void addContextOption(java.util.ArrayList<String> ids,java.util.ArrayList<String> labels,String id,String label){
        if(isContextOptionEnabled(id)){ids.add(id);labels.add(label);}
    }

    private void showContextMenuSettings(){
        String[] ids={
            "img_view","img_open_new","img_open_background","img_save","img_download","img_copy","img_copy_address","img_share","img_search","img_picture","img_page_info","img_scan_qr","img_mark_ad",
            "link_open_background","link_open_new","link_open_current","link_copy_text","link_select_text","link_copy","link_download","link_bookmark","link_share","link_external","link_page_info","link_mark_ad",
            "text_select","text_copy"
        };
        String[] labels={
            "Image: View image","Image: Open in new tab","Image: Open in background","Image: Save image","Image: Download image","Image: Copy image","Image: Copy image address","Image: Share image","Image: Search by image","Image: Picture mode","Image: Page info","Image: Scan QR code","Image: Mark as ad",
            "Link: Open in background","Link: Open in new tab","Link: Open in current tab","Link: Copy link text","Link: Select text","Link: Copy link","Link: Copy download link","Link: Add bookmark","Link: Share","Link: Open externally","Link: Page info","Link: Mark as ad",
            "Page text: Select text","Page text: Copy text"
        };
        android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        boolean[] checked=new boolean[ids.length];for(int i=0;i<ids.length;i++)checked[i]=prefs.getBoolean("context_"+ids[i],true);
        new android.app.AlertDialog.Builder(this).setTitle("Customize context menu")
            .setMultiChoiceItems(labels,checked,(d,which,isChecked)->prefs.edit().putBoolean("context_"+ids[which],isChecked).apply())
            .setPositiveButton("Done",null)
            .setNeutralButton("Restore defaults",(d,w)->{
                android.content.SharedPreferences.Editor editor=prefs.edit();for(String id:ids)editor.remove("context_"+id);editor.apply();
                toast("Default context menu restored");
            }).show();
    }

    private void showAdBlockManager(){
        showBlockedResourcesManager();
    }
    private void showBlockedResourcesManager(){
        loadBlockedResources();
        java.util.ArrayList<String> items=new java.util.ArrayList<>(blockedResources);
        if(items.isEmpty()){
            new android.app.AlertDialog.Builder(this).setTitle("Ad blocking").setMessage("No items have been marked as ads yet.")
                .setPositiveButton("OK",null).show();return;
        }
        String[] labels=items.toArray(new String[0]);
        new android.app.AlertDialog.Builder(this).setTitle("Marked ads").setItems(labels,(d,which)->{
            String target=items.get(which);
            new android.app.AlertDialog.Builder(this).setTitle("Remove ad filter?")
                .setMessage(target).setPositiveButton("Remove",(d2,w)->{
                    blockedResources.remove(target);saveBlockedResources();toast("Ad filter removed");
                }).setNegativeButton("Cancel",null).show();
        }).setNeutralButton("Clear all",(d,w)->{
            blockedResources.clear();saveBlockedResources();toast("Marked ads cleared");
        }).setNegativeButton("Close",null).show();
    }

    private java.util.ArrayList<String> loadSiteAdBlockRules(String site){
        java.util.ArrayList<String> rules=new java.util.ArrayList<>();
        String host=WebsiteSettingsPolicy.normalizeHost(site);
        if(host==null)return rules;
        java.util.List<String> cached=siteAdBlockRulesCache.get(host);
        if(cached!=null)return new java.util.ArrayList<>(cached);
        try{
            String json=getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY_SITE_AD_RULES_PREFIX+host,"[]");
            org.json.JSONArray array=new org.json.JSONArray(json);
            for(int i=0;i<array.length()&&rules.size()<100;i++){
                String pattern=SiteAdBlockRulesPolicy.normalizePattern(array.optString(i,""));
                if(SiteAdBlockRulesPolicy.isValidPattern(pattern)&&!rules.contains(pattern))rules.add(pattern);
            }
        }catch(Exception ignored){}
        siteAdBlockRulesCache.put(host,java.util.Collections.unmodifiableList(new java.util.ArrayList<>(rules)));
        return rules;
    }

    private void saveSiteAdBlockRules(String site,java.util.List<String> rules){
        String host=WebsiteSettingsPolicy.normalizeHost(site);
        if(host==null)return;
        org.json.JSONArray array=new org.json.JSONArray();
        java.util.ArrayList<String> safeRules=new java.util.ArrayList<>();
        for(String rule:rules){
            String pattern=SiteAdBlockRulesPolicy.normalizePattern(rule);
            if(SiteAdBlockRulesPolicy.isValidPattern(pattern)&&!safeRules.contains(pattern)&&safeRules.size()<100){
                safeRules.add(pattern);array.put(pattern);
            }
        }
        siteAdBlockRulesCache.put(host,java.util.Collections.unmodifiableList(safeRules));
        getSharedPreferences(PREFS,MODE_PRIVATE).edit()
            .putString(KEY_SITE_AD_RULES_PREFIX+host,array.toString()).apply();
    }

    private boolean isSiteAdRuleBlocked(String pageUrl,String resourceUrl){
        String host=WebsiteSettingsPolicy.normalizeHost(pageUrl);
        if(host==null||resourceUrl==null)return false;
        for(String pattern:loadSiteAdBlockRules(host))
            if(SiteAdBlockRulesPolicy.matches(pattern,resourceUrl))return true;
        return false;
    }

    private void showSiteAdBlockRules(String site,WebView view){
        java.util.ArrayList<String> rules=loadSiteAdBlockRules(site);
        String[] labels=rules.toArray(new String[0]);
        android.app.AlertDialog.Builder builder=new android.app.AlertDialog.Builder(this)
            .setTitle("Site-specific ad-block rules · "+site)
            .setMessage("Rules apply only while browsing this website. Use * as a wildcard, for example: *://ads.example.com/*");
        if(rules.isEmpty()){
            builder.setItems(new String[]{"No custom rules yet"},(d,w)->{});
        }else{
            builder.setItems(labels,(d,which)->{
                String selected=rules.get(which);
                new android.app.AlertDialog.Builder(this).setTitle("Remove site rule?")
                    .setMessage(selected).setPositiveButton("Remove",(dd,ww)->{
                        rules.remove(selected);saveSiteAdBlockRules(site,rules);
                        if(view!=null)view.reload();
                        toast("Site ad-block rule removed");
                    }).setNegativeButton("Cancel",null).show();
            });
        }
        builder.setPositiveButton("Done",null)
            .setNeutralButton("Add rule",(d,w)->showAddSiteAdBlockRule(site,view))
            .show();
    }

    private void showAddSiteAdBlockRule(String site,WebView view){
        EditText input=new EditText(this);
        input.setSingleLine(true);
        input.setHint("*://ads.example.com/*");
        new android.app.AlertDialog.Builder(this).setTitle("Add ad-block rule for "+site)
            .setMessage("Enter a URL pattern. * matches any sequence of characters.")
            .setView(input).setPositiveButton("Add",(d,w)->{
                String pattern=SiteAdBlockRulesPolicy.normalizePattern(input.getText().toString());
                if(!SiteAdBlockRulesPolicy.isValidPattern(pattern)){
                    toast("Enter a valid rule (1–512 characters)");
                    return;
                }
                java.util.ArrayList<String> rules=loadSiteAdBlockRules(site);
                if(!rules.contains(pattern)){
                    rules.add(pattern);saveSiteAdBlockRules(site,rules);
                    if(view!=null)view.reload();
                    toast("Ad-block rule added for "+site);
                }else toast("This site rule already exists");
            }).setNegativeButton("Cancel",null).show();
    }

    private void showImageActions(WebView source,String imageUrl){
        java.util.ArrayList<String> ids=new java.util.ArrayList<>(),labels=new java.util.ArrayList<>();
        addContextOption(ids,labels,"img_open_background","Open in background");
        addContextOption(ids,labels,"img_open_new","Open in new tab");
        addContextOption(ids,labels,"img_view","View image");
        addContextOption(ids,labels,"img_save","Save image");
        addContextOption(ids,labels,"img_download","Download image");
        addContextOption(ids,labels,"img_copy","Copy image");
        addContextOption(ids,labels,"img_share","Share image");
        addContextOption(ids,labels,"img_search","Search by image");
        addContextOption(ids,labels,"img_picture","Picture mode");
        addContextOption(ids,labels,"img_page_info","Page info");
        addContextOption(ids,labels,"img_mark_ad","Mark as ad");
        addContextOption(ids,labels,"img_scan_qr","Scan QR code");
        addContextOption(ids,labels,"img_copy_address","Copy image address");
        ids.add("customize");labels.add("Customize context menu");
        new android.app.AlertDialog.Builder(this).setTitle("Image").setItems(labels.toArray(new String[0]),(d,which)->{
            String action=ids.get(which);
            if("customize".equals(action)){showContextMenuSettings();return;}
            if("img_open_background".equals(action))createTab(imageUrl,true,false);
            else if("img_open_new".equals(action))createTab(imageUrl,true,true);
            else if("img_view".equals(action)){loadUrlWithWebsiteSettings(source,imageUrl);}
            else if("img_save".equals(action))saveImageToGallery(source,imageUrl);
            else if("img_download".equals(action))httpDownload(source,imageUrl,source.getSettings().getUserAgentString(),null,guessImageMime(imageUrl));
            else if("img_copy".equals(action))copyImageToClipboard(source,imageUrl);
            else if("img_share".equals(action))shareImageFile(source,imageUrl);
            else if("img_search".equals(action))createTab("https://www.google.com/searchbyimage?image_url="+Uri.encode(imageUrl),true,true);
            else if("img_picture".equals(action))showPictureMode(source,imageUrl);
            else if("img_page_info".equals(action))showImageInfo(source,imageUrl);
            else if("img_mark_ad".equals(action))markAsAd(source,imageUrl);
            else if("img_scan_qr".equals(action))scanQrFromImage(source,imageUrl);
            else if("img_copy_address".equals(action))copyToClipboard("Image address",imageUrl,"Image address copied");
        }).setNegativeButton("Cancel",null).show();
    }

    private void showLinkActions(WebView source,String link){
        java.util.ArrayList<String> ids=new java.util.ArrayList<>(),labels=new java.util.ArrayList<>();
        addContextOption(ids,labels,"link_open_background","Open in background");
        addContextOption(ids,labels,"link_open_new","Open in new tab");
        addContextOption(ids,labels,"link_open_current","Open in current tab");
        addContextOption(ids,labels,"link_copy_text","Copy link text");
        addContextOption(ids,labels,"link_select_text","Select text");
        addContextOption(ids,labels,"link_copy","Copy link");
        addContextOption(ids,labels,"link_download","Copy download link");
        addContextOption(ids,labels,"link_bookmark","Add bookmark");
        addContextOption(ids,labels,"link_share","Share");
        addContextOption(ids,labels,"link_external","Open externally");
        addContextOption(ids,labels,"link_page_info","Page info");
        addContextOption(ids,labels,"link_mark_ad","Mark as ad");
        ids.add("customize");labels.add("Customize context menu");
        new android.app.AlertDialog.Builder(this).setTitle("Link").setItems(labels.toArray(new String[0]),(d,which)->{
            String action=ids.get(which);
            if("customize".equals(action)){showContextMenuSettings();return;}
            if("link_open_background".equals(action))createTab(link,true,false);
            else if("link_open_new".equals(action))createTab(link,true,true);
            else if("link_open_current".equals(action)){Tab t=findTab(source);if(t!=null)VpnTabs.learn(t.id,Uri.parse(link).getHost());loadUrlWithWebsiteSettings(source,link);}
            else if("link_copy_text".equals(action))copyLinkText(source,link);
            else if("link_select_text".equals(action))selectLinkText(source,link);
            else if("link_copy".equals(action))copyToClipboard("Link address",link,"Link copied");
            else if("link_download".equals(action))copyToClipboard("Download link",link,"Download link copied");
            else if("link_bookmark".equals(action))addBookmarkForLink(source,link);
            else if("link_share".equals(action))shareText(link,"Share link");
            else if("link_external".equals(action))openExternalLink(link);
            else if("link_page_info".equals(action))showLinkInfo(source,link);
            else if("link_mark_ad".equals(action))markAsAd(source,link);
        }).setNegativeButton("Cancel",null).show();
    }

    private void showTextActions(WebView source,float x,float y){
        String js="(function(x,y){try{var r=document.caretRangeFromPoint?document.caretRangeFromPoint(x,y):null;if(!r&&document.caretPositionFromPoint){var p=document.caretPositionFromPoint(x,y);if(p){r=document.createRange();r.setStart(p.offsetNode,p.offset);r.collapse(true);}}if(!r)return JSON.stringify({text:'',word:''});var n=r.startContainer,el=n.nodeType===1?n:n.parentElement,b=el;while(b&&b!==document.body&&!/^(P|LI|PRE|BLOCKQUOTE|H[1-6]|TD|TH|ARTICLE)$/.test(b.tagName)){if((b.innerText||'').trim().length>0&&b.children.length>4)break;b=b.parentElement;}if(!b)b=el||document.body;var text=(b.innerText||b.textContent||'').trim(),word='';if(n.nodeType===3){var t=n.nodeValue||'',o=r.startOffset,st=o,en=o;while(st>0&&!/\\s/.test(t.charAt(st-1)))st--;while(en<t.length&&!/\\s/.test(t.charAt(en)))en++;word=t.slice(st,en).trim();}return JSON.stringify({text:text,word:word});}catch(e){return JSON.stringify({text:'',word:''});}})("+x+","+y+")";
        source.evaluateJavascript(js,value->{
            try{
                Object parsed=new org.json.JSONTokener(value).nextValue();
                if(!(parsed instanceof String))return;
                org.json.JSONObject data=new org.json.JSONObject((String)parsed);
                String text=data.optString("text","").trim();
                String word=data.optString("word","").trim();
                if(text.isEmpty())text=word;
                if(text.isEmpty())return;
                String copyValue=text;
                java.util.ArrayList<String> ids=new java.util.ArrayList<>(),labels=new java.util.ArrayList<>();
                addContextOption(ids,labels,"text_select","Select text");
                addContextOption(ids,labels,"text_copy","Copy text");
                ids.add("customize");labels.add("Customize context menu");
                new android.app.AlertDialog.Builder(this).setTitle("Text").setItems(labels.toArray(new String[0]),(d,which)->{
                    String action=ids.get(which);
                    if("customize".equals(action))showContextMenuSettings();
                    else if("text_select".equals(action))
                        FreeSelectController.start(source,x,y,()->showSelectableTextDialog(copyValue));
                    else if("text_copy".equals(action))copyToClipboard("Page text",copyValue,"Text copied");
                }).setNegativeButton("Cancel",null).show();
            }catch(Exception ignored){}
        });
    }

    private void showSelectableTextDialog(String text){
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        TextView content=new TextView(this);content.setText(text);content.setTextIsSelectable(true);content.setTextSize(16);
        content.setTextColor(0xFF20252B);content.setPadding(dp(18),dp(14),dp(18),dp(14));scroll.addView(content);
        new android.app.AlertDialog.Builder(this).setTitle("Select text").setView(scroll)
            .setPositiveButton("Copy selected text",(d,w)->{
                int start=content.getSelectionStart(),end=content.getSelectionEnd();
                String value=(start>=0&&end>start)?text.substring(start,end):text;
                copyToClipboard("Page text",value,"Text copied");
            }).setNegativeButton("Close",null).show();
    }

    private void selectLinkText(WebView source,String link){
        String js="(function(u){var a=document.querySelectorAll('a');for(var i=0;i<a.length;i++){if(a[i].href===u)return (a[i].innerText||a[i].textContent||a[i].getAttribute('aria-label')||'').trim();}return '';})("+org.json.JSONObject.quote(link)+")";
        source.evaluateJavascript(js,value->{
            String text="";
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String)text=((String)parsed).trim();}catch(Exception ignored){}
            if(text.isEmpty())text=link;
            showSelectableTextDialog(text);
        });
    }

    private void loadBlockedResources(){
        if(blockedResourcesLoaded)return;
        synchronized(blockedResources){
            if(blockedResourcesLoaded)return;
            try{
                String json=getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY_BLOCKED_RESOURCES,"[]");
                org.json.JSONArray array=new org.json.JSONArray(json);
                for(int i=0;i<array.length();i++){String u=BlockedResourcePolicy.canonicalize(array.optString(i,""));if(!u.isEmpty())blockedResources.add(u);}
            }catch(Exception ignored){}
            blockedResourcesLoaded=true;
        }
    }

    private boolean isSiteAdBlockingEnabled(String url){
        if(url==null||url.isEmpty())return false;
        String host=Uri.parse(url).getHost();
        return host!=null&&Boolean.parseBoolean(websiteSetting(host,WebsiteSettingsPolicy.Key.AD_BLOCKING,"true"));
    }

    private boolean isBlockedResource(String url){
        if(url==null||url.isEmpty())return false;
        loadBlockedResources();
        return blockedResources.contains(BlockedResourcePolicy.canonicalize(url));
    }

    private void saveBlockedResources(){
        org.json.JSONArray array=new org.json.JSONArray();
        for(String url:blockedResources)array.put(url);
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putString(KEY_BLOCKED_RESOURCES,array.toString()).apply();
    }

    private void markAsAd(WebView source,String url){
        if(url==null||url.trim().isEmpty())return;
        String normalized=BlockedResourcePolicy.canonicalize(url);
        if(normalized.isEmpty())return;
        loadBlockedResources();blockedResources.add(normalized);saveBlockedResources();
        applyBlockedResourcesToPage(source);toast("Marked as ad; this address will be hidden on future visits");
    }

    private void applyBlockedResourcesToPage(WebView source){
        if(source==null||!isSiteAdBlockingEnabled(source.getUrl())||blockedResources.isEmpty())return;
        org.json.JSONArray array=new org.json.JSONArray();
        for(String url:blockedResources)array.put(url);
        String js="(function(list){try{function key(u){try{var x=new URL(u,document.baseURI);x.hash='';return x.href;}catch(e){return String(u||'').split('#')[0];}}function hide(){var nodes=document.querySelectorAll('img,iframe,video,source,a');for(var i=0;i<nodes.length;i++){var e=nodes[i],u=e.currentSrc||e.src||e.href;if(u&&list.indexOf(key(u))>=0){var p=e.closest('a')||e;p.style.setProperty('display','none','important');}}}hide();if(!window.__abAdHideObserver){window.__abAdHideObserver=new MutationObserver(hide);window.__abAdHideObserver.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['src','href']});}}catch(e){}})("+array.toString()+")";
        source.evaluateJavascript(js,null);
    }

    private void showPictureMode(WebView source,String initialUrl){
        String js="(function(){var seen={},out=[];var imgs=document.querySelectorAll('img');for(var i=0;i<imgs.length;i++){var e=imgs[i],u=e.currentSrc||e.src;if(u&&/^https?:/i.test(u)&&e.naturalWidth>60&&e.naturalHeight>60&&!seen[u]){seen[u]=1;out.push(u);}}return JSON.stringify(out);})()";
        source.evaluateJavascript(js,value->{
            java.util.ArrayList<String> urls=new java.util.ArrayList<>();
            try{
                Object parsed=new org.json.JSONTokener(value).nextValue();
                if(parsed instanceof String){org.json.JSONArray a=new org.json.JSONArray((String)parsed);for(int i=0;i<a.length()&&urls.size()<100;i++){String u=a.optString(i,"");if(!u.isEmpty()&&!urls.contains(u))urls.add(u);}}
            }catch(Exception ignored){}
            if(!urls.contains(initialUrl))urls.add(0,initialUrl);
            showPictureViewer(source,urls,Math.max(0,urls.indexOf(initialUrl)));
        });
    }

    private void showPictureViewer(WebView source,java.util.ArrayList<String> urls,int startIndex){
        if(urls.isEmpty())return;
        final int[] index={Math.max(0,Math.min(startIndex,urls.size()-1))};
        final android.graphics.Bitmap[] currentBitmap={null};
        android.app.Dialog dialog=new android.app.Dialog(this,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        android.widget.FrameLayout root=new android.widget.FrameLayout(this);root.setBackgroundColor(0xFF000000);
        android.widget.ImageView image=new android.widget.ImageView(this);image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        root.addView(image,new android.widget.FrameLayout.LayoutParams(-1,-1));
        android.widget.LinearLayout top=new android.widget.LinearLayout(this);top.setOrientation(android.widget.LinearLayout.HORIZONTAL);top.setGravity(android.view.Gravity.CENTER_VERTICAL);top.setPadding(dp(8),dp(4),dp(8),dp(4));top.setBackgroundColor(0xAA000000);
        TextView counter=new TextView(this);counter.setTextColor(0xFFFFFFFF);counter.setTextSize(15);counter.setGravity(android.view.Gravity.CENTER);top.addView(counter,new android.widget.LinearLayout.LayoutParams(0,dp(48),1));
        Button close=new Button(this);close.setText("×");top.addView(close,new android.widget.LinearLayout.LayoutParams(dp(54),dp(48)));
        android.widget.FrameLayout.LayoutParams topParams=new android.widget.FrameLayout.LayoutParams(-1,dp(56),android.view.Gravity.TOP);root.addView(top,topParams);
        android.widget.LinearLayout bottom=new android.widget.LinearLayout(this);bottom.setOrientation(android.widget.LinearLayout.HORIZONTAL);bottom.setGravity(android.view.Gravity.CENTER);bottom.setPadding(dp(4),dp(4),dp(4),dp(4));bottom.setBackgroundColor(0xAA000000);
        Button previous=new Button(this);previous.setText("‹");Button next=new Button(this);next.setText("›");Button save=new Button(this);save.setText("Save");Button share=new Button(this);share.setText("Share");
        for(Button b:new Button[]{previous,next,save,share})bottom.addView(b,new android.widget.LinearLayout.LayoutParams(0,dp(52),1));
        android.widget.FrameLayout.LayoutParams bottomParams=new android.widget.FrameLayout.LayoutParams(-1,dp(60),android.view.Gravity.BOTTOM);root.addView(bottom,bottomParams);
        dialog.setContentView(root);dialog.setCancelable(true);dialog.setOnDismissListener(d->{image.setImageDrawable(null);if(currentBitmap[0]!=null&&!currentBitmap[0].isRecycled())currentBitmap[0].recycle();currentBitmap[0]=null;});
        dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,-1);
        class PictureLoader{
            void load(){
                final int requested=index[0];final String url=urls.get(requested);
                counter.setText((requested+1)+" / "+urls.size());image.setImageDrawable(null);
                if(currentBitmap[0]!=null&&!currentBitmap[0].isRecycled())currentBitmap[0].recycle();currentBitmap[0]=null;
                downloadImageToCache(source,url,(file,mime,error)->{
                    if(!dialog.isShowing()||index[0]!=requested)return;
                    if(file==null){toast("Cannot load image: "+error);return;}
                    new Thread(()->{
                        android.graphics.Bitmap bitmap=null;
                        try{
                            android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                            android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
                            int maxW=Math.max(1,getResources().getDisplayMetrics().widthPixels),maxH=Math.max(1,getResources().getDisplayMetrics().heightPixels);
                            int sample=1;while(bounds.outWidth/sample>maxW*2||bounds.outHeight/sample>maxH*2)sample*=2;
                            android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();options.inSampleSize=sample;
                            bitmap=android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath(),options);
                        }catch(Exception ignored){}
                        android.graphics.Bitmap result=bitmap;
                        runOnUiThread(()->{
                            if(!dialog.isShowing()||index[0]!=requested){if(result!=null&&!result.isRecycled())result.recycle();return;}
                            if(result==null){toast("Cannot decode image");return;}
                            currentBitmap[0]=result;image.setImageBitmap(result);
                        });
                    }).start();
                });
            }
        }
        PictureLoader loader=new PictureLoader();
        previous.setOnClickListener(v->{index[0]=(index[0]+urls.size()-1)%urls.size();loader.load();});
        next.setOnClickListener(v->{index[0]=(index[0]+1)%urls.size();loader.load();});
        save.setOnClickListener(v->saveImageToGallery(source,urls.get(index[0])));
        share.setOnClickListener(v->shareImageFile(source,urls.get(index[0])));
        close.setOnClickListener(v->dialog.dismiss());
        final float[] down={0,0};
        image.setOnTouchListener((v,event)->{
            if(event.getAction()==android.view.MotionEvent.ACTION_DOWN){down[0]=event.getX();down[1]=event.getY();return true;}
            if(event.getAction()==android.view.MotionEvent.ACTION_UP){
                float dx=event.getX()-down[0],dy=event.getY()-down[1];
                if(Math.abs(dx)>dp(65)&&Math.abs(dx)>Math.abs(dy)){index[0]=dx<0?(index[0]+1)%urls.size():(index[0]+urls.size()-1)%urls.size();loader.load();}
                return true;
            }
            return true;
        });
        loader.load();
    }

    private void showImageInfo(WebView source,String imageUrl){
        String js="(function(u){var a=[].slice.call(document.images).find(x=>x.currentSrc===u||x.src===u);return JSON.stringify({alt:a?a.alt:'',width:a?a.naturalWidth:0,height:a?a.naturalHeight:0});})("+org.json.JSONObject.quote(imageUrl)+")";
        source.evaluateJavascript(js,value->{
            String alt="";int width=0,height=0;
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String){org.json.JSONObject o=new org.json.JSONObject((String)parsed);alt=o.optString("alt","");width=o.optInt("width",0);height=o.optInt("height",0);}}catch(Exception ignored){}
            String info="Image URL: "+imageUrl+"\nDimensions: "+width+" × "+height+(alt.isEmpty()?"":"\nAlt text: "+alt)+"\nPage: "+(source.getUrl()==null?"":source.getUrl());
            new android.app.AlertDialog.Builder(this).setTitle("Page info").setMessage(info)
                .setPositiveButton("Copy image address",(d,w)->copyToClipboard("Image address",imageUrl,"Image address copied"))
                .setNegativeButton("Close",null).show();
        });
    }

    private void showLinkInfo(WebView source,String link){
        String js="(function(u){var a=[].slice.call(document.links).find(x=>x.href===u);return a?(a.innerText||a.textContent||a.title||'').trim():'';})("+org.json.JSONObject.quote(link)+")";
        source.evaluateJavascript(js,value->{
            String label="";
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String)label=(String)parsed;}catch(Exception ignored){}
            String info="Link: "+link+(label.trim().isEmpty()?"":"\nText: "+label.trim())+"\nPage: "+(source.getUrl()==null?"":source.getUrl());
            new android.app.AlertDialog.Builder(this).setTitle("Page info").setMessage(info)
                .setPositiveButton("Copy link",(d,w)->copyToClipboard("Link address",link,"Link copied"))
                .setNegativeButton("Close",null).show();
        });
    }

    private void scanQrFromImage(WebView source,String imageUrl){
        downloadImageToCache(source,imageUrl,(file,mime,error)->{
            if(file==null){showQrScanFailure(error);return;}
            new Thread(()->{
                String decoded=null,problem=null;
                android.graphics.Bitmap bitmap=null;
                try{
                    android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath(),bounds);
                    int max=Math.max(bounds.outWidth,bounds.outHeight),sample=1;
                    while(max>2048*sample)sample*=2;
                    android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();options.inSampleSize=sample;
                    bitmap=android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath(),options);
                    if(bitmap==null)throw new java.io.IOException("Cannot decode image data");
                    int width=bitmap.getWidth(),height=bitmap.getHeight();
                    int[] pixels=new int[width*height];bitmap.getPixels(pixels,0,width,0,0,width,height);
                    com.google.zxing.LuminanceSource luminance=new com.google.zxing.RGBLuminanceSource(width,height,pixels);
                    com.google.zxing.BinaryBitmap binary=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(luminance));
                    java.util.Hashtable<com.google.zxing.DecodeHintType,Object> hints=new java.util.Hashtable<>();
                    hints.put(com.google.zxing.DecodeHintType.POSSIBLE_FORMATS,java.util.Collections.singletonList(com.google.zxing.BarcodeFormat.QR_CODE));
                    hints.put(com.google.zxing.DecodeHintType.TRY_HARDER,Boolean.TRUE);
                    decoded=new com.google.zxing.qrcode.QRCodeReader().decode(binary,hints).getText();
                }catch(com.google.zxing.NotFoundException e){problem="QR code not detected";}
                catch(Exception e){problem=e.getMessage()==null?"Cannot decode image data":e.getMessage();}
                finally{if(bitmap!=null&&!bitmap.isRecycled())bitmap.recycle();}
                String result=decoded,reason=problem;
                runOnUiThread(()->{if(result!=null&&!result.isEmpty())showQrScanResult(result);else showQrScanFailure(reason);});
            }).start();
        });
    }

    private void showQrScanFailure(String reason){
        new android.app.AlertDialog.Builder(this).setTitle("Scan QR code")
            .setMessage(reason==null||reason.isEmpty()?"QR code not detected":reason)
            .setPositiveButton("OK",null).show();
    }

    private void showQrScanResult(String value){
        new android.app.AlertDialog.Builder(this).setTitle("QR code scan result").setMessage(value)
            .setPositiveButton("Copy",(d,w)->copyToClipboard("QR code",value,"QR code copied"))
            .setNeutralButton("Open in new tab",(d,w)->{
                Uri uri=Uri.parse(value);String scheme=uri.getScheme();
                if("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))createTab(value,true,true);
                else if("mailto".equalsIgnoreCase(scheme)||"tel".equalsIgnoreCase(scheme))openExternalLink(value);
                else toast("This QR code does not contain a web address");
            })
            .setNegativeButton("Search",(d,w)->createTab("https://www.google.com/search?q="+Uri.encode(value),true,true)).show();
    }

    private void downloadImageToCache(WebView source,String imageUrl,ImageFileCallback callback){
        String ua=source.getSettings().getUserAgentString(),referer=source.getUrl();
        Tab tab=findTab(source);String cookie=cookieManagerFor(tab).getCookie(imageUrl);
        new Thread(()->{
            java.io.File file=null;String mime=guessImageMime(imageUrl),error=null;
            java.net.HttpURLConnection connection=null;
            try{
                Uri uri=Uri.parse(imageUrl);String scheme=uri.getScheme();
                if(!"http".equalsIgnoreCase(scheme)&&!"https".equalsIgnoreCase(scheme))throw new java.io.IOException("Only HTTP and HTTPS images can be copied or shared");
                connection=(java.net.HttpURLConnection)new java.net.URL(imageUrl).openConnection();
                connection.setInstanceFollowRedirects(true);connection.setConnectTimeout(15000);connection.setReadTimeout(20000);
                if(ua!=null)connection.setRequestProperty("User-Agent",ua);
                if(cookie!=null&&!cookie.isEmpty())connection.setRequestProperty("Cookie",cookie);
                if(referer!=null&&!referer.isEmpty())connection.setRequestProperty("Referer",referer);
                int status=connection.getResponseCode();if(status<200||status>=300)throw new java.io.IOException("Image request returned "+status);
                String responseMime=connection.getContentType();if(responseMime!=null){int semi=responseMime.indexOf(';');if(semi>=0)responseMime=responseMime.substring(0,semi).trim();if(responseMime.startsWith("image/"))mime=responseMime;}
                int length=connection.getContentLength();if(length>25*1024*1024)throw new java.io.IOException("Image is too large to copy");
                String ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);if(ext==null||ext.isEmpty())ext="jpg";
                java.io.File dir=new java.io.File(getCacheDir(),"images");if(!dir.exists()&&!dir.mkdirs())throw new java.io.IOException("Cannot create image cache");
                file=new java.io.File(dir,"ab-image-"+System.currentTimeMillis()+"."+ext);
                try(java.io.InputStream in=connection.getInputStream();java.io.FileOutputStream out=new java.io.FileOutputStream(file)){
                    byte[] buffer=new byte[8192];int n;long total=0;
                    while((n=in.read(buffer))!=-1){total+=n;if(total>25L*1024L*1024L)throw new java.io.IOException("Image is too large to copy");out.write(buffer,0,n);}
                    out.flush();
                }
            }catch(Exception e){error=e.getMessage()==null?"Image operation failed":e.getMessage();if(file!=null)file.delete();file=null;}
            finally{if(connection!=null)connection.disconnect();}
            java.io.File result=file;String resultMime=mime,resultError=error;
            runOnUiThread(()->callback.onResult(result,resultMime,resultError));
        }).start();
    }

    private Uri imageCacheUri(java.io.File file){
        return androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".fileprovider",file);
    }

    private void copyImageToClipboard(WebView source,String imageUrl){
        downloadImageToCache(source,imageUrl,(file,mime,error)->{
            if(file==null){toast("Copy image failed: "+error);return;}
            try{
                android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                if(cm==null)throw new IllegalStateException("Clipboard is unavailable");
                Uri uri=imageCacheUri(file);cm.setPrimaryClip(android.content.ClipData.newUri(getContentResolver(),"Image",uri));
                toast("Image copied");
            }catch(Exception e){toast("Copy image failed: "+e.getMessage());}
        });
    }

    private void shareImageFile(WebView source,String imageUrl){
        downloadImageToCache(source,imageUrl,(file,mime,error)->{
            if(file==null){toast("Share image failed: "+error);return;}
            try{
                Uri uri=imageCacheUri(file);android.content.Intent send=new android.content.Intent(android.content.Intent.ACTION_SEND);
                send.setType(mime);send.putExtra(android.content.Intent.EXTRA_STREAM,uri);send.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(android.content.Intent.createChooser(send,"Share image"));
            }catch(Exception e){toast("Share image failed: "+e.getMessage());}
        });
    }

    private void saveImageToGallery(WebView source,String imageUrl){
        downloadImageToCache(source,imageUrl,(file,mime,error)->{
            if(file==null){toast("Save image failed: "+error);return;}
            if(Build.VERSION.SDK_INT<29){httpDownload(source,imageUrl,source.getSettings().getUserAgentString(),null,mime);return;}
            Uri target=null;
            try{
                String ext=android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);if(ext==null)ext="jpg";
                android.content.ContentValues values=new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,"A-B-"+System.currentTimeMillis()+"."+ext);
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE,mime);
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/A B");
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING,1);
                target=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
                if(target==null)throw new java.io.IOException("Cannot create gallery image");
                try(java.io.InputStream in=new java.io.FileInputStream(file);java.io.OutputStream out=getContentResolver().openOutputStream(target)){
                    if(out==null)throw new java.io.IOException("Cannot write gallery image");
                    byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);out.flush();
                }
                android.content.ContentValues ready=new android.content.ContentValues();ready.put(android.provider.MediaStore.Images.Media.IS_PENDING,0);
                getContentResolver().update(target,ready,null,null);toast("Image saved to gallery");
            }catch(Exception e){if(target!=null)getContentResolver().delete(target,null,null);toast("Save image failed: "+e.getMessage());}
        });
    }

    private void copyToClipboard(String label,String value,String confirmation){
        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(cm==null){toast("Clipboard is unavailable");return;}
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label,value));toast(confirmation);
    }

    private void shareText(String value,String title){
        android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND);
        share.setType("text/plain");share.putExtra(android.content.Intent.EXTRA_TEXT,value);
        startActivity(android.content.Intent.createChooser(share,title));
    }

    private void openExternalLink(String link){
        try{startActivity(android.content.Intent.createChooser(new android.content.Intent(android.content.Intent.ACTION_VIEW,Uri.parse(link)),"Open link"));}
        catch(Exception e){toast("No app can open this link");}
    }

    private void copyLinkText(WebView source,String link){
        String js="(function(u){var a=document.querySelectorAll('a');for(var i=0;i<a.length;i++){if(a[i].href===u){return (a[i].innerText||a[i].textContent||a[i].getAttribute('aria-label')||'').trim();}}return '';})("+org.json.JSONObject.quote(link)+")";
        source.evaluateJavascript(js,value->{
            String text="";
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String)text=(String)parsed;}catch(Exception ignored){}
            if(text.trim().isEmpty())text=link;
            copyToClipboard("Link text",text,"Link text copied");
        });
    }

    private void addBookmarkForLink(WebView source,String link){
        for(HistoryEntry e:bookmarks)if(link.equals(e.url)){toast("Already bookmarked");return;}
        String js="(function(u){var a=document.querySelectorAll('a');for(var i=0;i<a.length;i++){if(a[i].href===u){return (a[i].innerText||a[i].textContent||a[i].title||'').trim();}}return '';})("+org.json.JSONObject.quote(link)+")";
        source.evaluateJavascript(js,value->{
            String title=link;
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String&&!((String)parsed).trim().isEmpty())title=((String)parsed).trim();}catch(Exception ignored){}
            showBookmarkEditor(link,title,null);
        });
    }

    private String guessImageMime(String url){
        String u=url.toLowerCase(java.util.Locale.ROOT);
        if(u.contains(".png"))return "image/png";
        if(u.contains(".webp"))return "image/webp";
        if(u.contains(".gif"))return "image/gif";
        if(u.contains(".svg"))return "image/svg+xml";
        return "image/jpeg";
    }


    private void installMovableOverlay(View view,String keyX,String keyY,Runnable clickAction,boolean initiallyHidden){
        android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        if(prefs.contains(keyX)&&prefs.contains(keyY)){
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)view.getLayoutParams();
            lp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
            lp.leftMargin=dp(prefs.getInt(keyX,0));lp.topMargin=dp(prefs.getInt(keyY,0));
            view.setLayoutParams(lp);
        }
        final int slop=android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        view.setOnTouchListener(new View.OnTouchListener(){
            float downX,downY;int startLeft,startTop;boolean dragging;
            @Override public boolean onTouch(View v,android.view.MotionEvent event){
                FrameLayout parent=(FrameLayout)v.getParent();
                if(parent==null)return false;
                FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)v.getLayoutParams();
                if(event.getAction()==android.view.MotionEvent.ACTION_DOWN){
                    int[] pos=new int[2];v.getLocationOnScreen(pos);
                    int[] parentPos=new int[2];parent.getLocationOnScreen(parentPos);
                    startLeft=pos[0]-parentPos[0];startTop=pos[1]-parentPos[1];
                    downX=event.getRawX();downY=event.getRawY();dragging=false;return true;
                }
                if(event.getAction()==android.view.MotionEvent.ACTION_MOVE){
                    float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
                    if(!dragging&&(Math.abs(dx)>slop||Math.abs(dy)>slop))dragging=true;
                    if(dragging){
                        lp.gravity=android.view.Gravity.TOP|android.view.Gravity.START;
                        lp.leftMargin=Math.max(0,Math.min(parent.getWidth()-v.getWidth(),startLeft+Math.round(dx)));
                        lp.topMargin=Math.max(0,Math.min(parent.getHeight()-v.getHeight(),startTop+Math.round(dy)));
                        lp.rightMargin=0;lp.bottomMargin=0;v.setLayoutParams(lp);
                    }
                    return true;
                }
                if(event.getAction()==android.view.MotionEvent.ACTION_UP){
                    if(dragging){
                        prefs.edit().putInt(keyX,Math.round(lp.leftMargin/getResources().getDisplayMetrics().density))
                            .putInt(keyY,Math.round(lp.topMargin/getResources().getDisplayMetrics().density)).apply();
                    }else if(clickAction!=null)clickAction.run();
                    v.performClick();return true;
                }
                return true;
            }
        });
        view.setOnClickListener(v->{});
    }

    private void updateFloatingClock(){
        if(floatingClock==null)return;
        android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        boolean showSeconds=prefs.getBoolean(KEY_CLOCK_SHOW_SECONDS,true);
        boolean twentyFourHour=prefs.getBoolean(KEY_CLOCK_24_HOUR,true);
        boolean twelveHourNoAmPm=prefs.getBoolean(KEY_CLOCK_12_NO_AM_PM,false);
        String pattern=(twentyFourHour?"HH":"hh")+":mm"+(showSeconds?":ss":"")+
            (!twentyFourHour&&!twelveHourNoAmPm?" a":"");
        String time=new java.text.SimpleDateFormat(pattern,java.util.Locale.getDefault()).format(new java.util.Date());
        floatingClock.setText(time);
    }

    private void toggleClockFormat(){
        android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
        boolean twentyFour=prefs.getBoolean(KEY_CLOCK_24_HOUR,true);
        boolean twelveNoAmPm=prefs.getBoolean(KEY_CLOCK_12_NO_AM_PM,false);
        String format;
        if(twentyFour){
            prefs.edit().putBoolean(KEY_CLOCK_24_HOUR,false).putBoolean(KEY_CLOCK_12_NO_AM_PM,false).apply();
            format="12-hour with AM/PM";
        }else if(!twelveNoAmPm){
            prefs.edit().putBoolean(KEY_CLOCK_12_NO_AM_PM,true).apply();
            format="12-hour without AM/PM";
        }else{
            prefs.edit().putBoolean(KEY_CLOCK_24_HOUR,true).putBoolean(KEY_CLOCK_12_NO_AM_PM,false).apply();
            format="24-hour";
        }
        updateFloatingClock();
        toast("Floating clock: "+format);
    }

    private void toggleClockSeconds(){
        boolean show=!getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(KEY_CLOCK_SHOW_SECONDS,true);
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(KEY_CLOCK_SHOW_SECONDS,show).apply();
        updateFloatingClock();
    }

    private void setFloatingClockVisible(boolean visible){
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean(KEY_CLOCK_VISIBLE,visible).apply();
        if(floatingClock!=null)floatingClock.setVisibility(visible?View.VISIBLE:View.GONE);
        updateFloatingClock();
        toast(visible?"Floating clock enabled — drag it anywhere":"Floating clock hidden");
    }

    private void showNavigationWidth(){
        android.widget.LinearLayout box=new android.widget.LinearLayout(this);box.setOrientation(1);box.setPadding(dp(20),dp(12),dp(20),0);
        TextView value=new TextView(this);value.setText("Navigation row width: "+navigationWidthDp+" dp");
        android.widget.SeekBar bar=new android.widget.SeekBar(this);bar.setMax(180);bar.setProgress(Math.max(0,Math.min(180,navigationWidthDp-100)));
        box.addView(value);box.addView(bar);
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int p,boolean from){navigationWidthDp=100+p;value.setText("Navigation row width: "+navigationWidthDp+" dp");applyNavigationWidth();}
            public void onStartTrackingTouch(android.widget.SeekBar b){}
            public void onStopTrackingTouch(android.widget.SeekBar b){}
        });
        new android.app.AlertDialog.Builder(this).setTitle("Resize navigation buttons").setView(box)
            .setPositiveButton("Save",(d,w)->getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_NAV_WIDTH,navigationWidthDp).apply())
            .setNegativeButton("Close",null).show();
    }

    private void applyNavigationWidth(){
        if(compactToolbar&&mergedRow!=null&&nav!=null){
            LinearLayout.LayoutParams p=(LinearLayout.LayoutParams)nav.getLayoutParams();
            p.width=dp(navigationWidthDp);p.weight=0;nav.setLayoutParams(p);
        }
    }


    private android.widget.ImageButton iconButton(int resource,String description){
        android.widget.ImageButton b=new android.widget.ImageButton(this);
        b.setImageResource(resource);b.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        b.setColorFilter(0xFF263238);b.setContentDescription(description);
        b.setBackgroundResource(android.R.drawable.btn_default);
        b.setPadding(dp(4),dp(4),dp(4),dp(4));
        return b;
    }

    private void cancelCurrentLoad(){
        WebView current=web;if(current==null)return;
        String url=current.getUrl();current.stopLoading();
        recordBrowserEvent("LOAD_CANCELLED "+(url==null?"":url));
        progressContainer.setVisibility(View.GONE);cancelLoadingButton.setVisibility(View.GONE);
        if(url!=null)address.setText(isHomePageUrl(url)?"Home":url);
    }

    private void toggleImagesForCurrentTab(){
        Tab t=getSelectedTab();if(t==null)return;
        t.loadImages=!t.loadImages;
        if(t.view!=null){t.view.getSettings().setLoadsImagesAutomatically(t.loadImages);t.view.reload();}
        persistState();toast(t.loadImages?"Images enabled for this tab":"Images disabled for this tab");
    }

    private void applyNightModeToPage(WebView view,Tab tab){
        if(view==null||tab==null)return;
        String js="(function(on){var id='__abNightModeStyle',el=document.getElementById(id);if(on){if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}el.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#111!important}img,video,iframe,canvas,svg,picture{filter:invert(1) hue-rotate(180deg)!important}';}else if(el)el.remove();})("+ (tab.nightMode?"true":"false") +")";
        view.evaluateJavascript(js,null);
    }

    private void toggleNightModeForCurrentTab(){
        Tab t=getSelectedTab();if(t==null)return;
        t.nightMode=!t.nightMode;applyNightModeToPage(t.view,t);persistState();
        toast(t.nightMode?"Night mode enabled for this tab":"Night mode disabled for this tab");
    }

    private void showOrientationOptions(){
        String[] choices={"System default","Portrait","Landscape"};
        new android.app.AlertDialog.Builder(this).setTitle("Screen orientation").setSingleChoiceItems(choices,orientationMode,(d,which)->{
            orientationMode=which;
            int request=which==1?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
                which==2?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
            setRequestedOrientation(request);
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_ORIENTATION,orientationMode).apply();
            d.dismiss();
        }).setNegativeButton("Close",null).show();
    }

    private void saveCurrentPageOffline(){
        Tab t=getSelectedTab();if(t==null||t.view==null)return;
        final String url=t.view.getUrl()==null?t.url:t.view.getUrl();
        if(url==null||(!url.startsWith("http://")&&!url.startsWith("https://"))){toast("Open a website before saving it");return;}
        java.io.File dir=new java.io.File(getFilesDir(),"saved_pages");
        if(!dir.exists()&&!dir.mkdirs()){toast("Cannot create saved pages folder");return;}
        String title=t.title==null||t.title.trim().isEmpty()?url:t.title.trim();
        String safe=title.replaceAll("[^A-Za-z0-9._-]","_");if(safe.length()>48)safe=safe.substring(0,48);
        String basename=System.currentTimeMillis()+"_"+safe+".mht";
        String path=new java.io.File(dir,basename).getAbsolutePath();
        toast("Saving page for offline reading…");
        t.view.saveWebArchive(path,false,savedPath->{
            if(savedPath==null||savedPath.isEmpty()){toast("Could not save this page");return;}
            try{
                android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
                org.json.JSONArray array=new org.json.JSONArray(prefs.getString(KEY_SAVED_PAGES,"[]"));
                org.json.JSONObject item=new org.json.JSONObject();item.put("path",savedPath);item.put("url",url);item.put("title",title);item.put("time",System.currentTimeMillis());array.put(item);
                prefs.edit().putString(KEY_SAVED_PAGES,array.toString()).apply();
                toast("Page saved for offline reading");
            }catch(Exception e){toast("Page saved, but its list entry could not be recorded");}
        });
    }

    private void removeSavedPageRecord(String path){
        try{
            android.content.SharedPreferences prefs=getSharedPreferences(PREFS,MODE_PRIVATE);
            org.json.JSONArray old=new org.json.JSONArray(prefs.getString(KEY_SAVED_PAGES,"[]")),updated=new org.json.JSONArray();
            for(int i=0;i<old.length();i++){org.json.JSONObject item=old.optJSONObject(i);if(item!=null&&!path.equals(item.optString("path","")))updated.put(item);}
            prefs.edit().putString(KEY_SAVED_PAGES,updated.toString()).apply();
        }catch(Exception ignored){}
    }

    private void showSavedPages(){
        try{
            org.json.JSONArray array=new org.json.JSONArray(getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY_SAVED_PAGES,"[]"));
            java.util.ArrayList<org.json.JSONObject> pages=new java.util.ArrayList<>();
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();
            for(int i=0;i<array.length();i++){
                org.json.JSONObject item=array.optJSONObject(i);if(item==null)continue;
                String path=item.optString("path","");if(path.isEmpty()||!new java.io.File(path).isFile())continue;
                pages.add(item);labels.add(item.optString("title","Saved page")+"\n"+item.optString("url",""));
            }
            if(pages.isEmpty()){
                new android.app.AlertDialog.Builder(this).setTitle("Saved pages").setMessage("No offline pages have been saved yet.")
                    .setPositiveButton("OK",null).show();return;
            }
            new android.app.AlertDialog.Builder(this).setTitle("Saved pages").setItems(labels.toArray(new String[0]),(d,which)->{
                org.json.JSONObject item=pages.get(which);String path=item.optString("path",""),title=item.optString("title","Saved page");
                String[] actions={"Open offline","Share saved page","Delete"};
                new android.app.AlertDialog.Builder(this).setTitle(title).setItems(actions,(d2,action)->{
                    java.io.File file=new java.io.File(path);
                    if(action==0)createTab(Uri.fromFile(file).toString(),true,true);
                    else if(action==1){
                        try{
                            Uri content=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".fileprovider",file);
                            android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND);share.setType("application/x-mimearchive");
                            share.putExtra(android.content.Intent.EXTRA_STREAM,content);share.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(android.content.Intent.createChooser(share,"Share saved page"));
                        }catch(Exception e){toast("Cannot share saved page");}
                    }else{
                        if(file.delete()){removeSavedPageRecord(path);toast("Saved page deleted");}else toast("Could not delete saved page");
                    }
                }).setNegativeButton("Cancel",null).show();
            }).setNegativeButton("Close",null).show();
        }catch(Exception e){toast("Could not read saved pages");}
    }

    private void showPageSource(){
        Tab t=getSelectedTab();if(t==null||t.view==null)return;
        WebView source=t.view;
        source.evaluateJavascript("(function(){return document.documentElement?document.documentElement.outerHTML:'';})()",value->{
            String html="";
            try{Object parsed=new org.json.JSONTokener(value).nextValue();html=parsed instanceof String?(String)parsed:String.valueOf(parsed);}catch(Exception e){html=value==null?"":value;}
            if(html.length()>350000)html=html.substring(0,350000)+"\n\n[Source truncated at 350,000 characters]";
            final String sourceText=html;
            TextView content=new TextView(this);content.setText(sourceText);content.setTextIsSelectable(true);
            content.setTextSize(11);content.setTypeface(android.graphics.Typeface.MONOSPACE);content.setPadding(dp(12),dp(10),dp(12),dp(10));
            android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.addView(content);
            new android.app.AlertDialog.Builder(this).setTitle("Page source").setView(scroll)
                .setPositiveButton("Copy",(d,w)->copyToClipboard("Page source",sourceText,"Source copied"))
                .setNeutralButton("Share",(d,w)->shareText(sourceText,"Share page source"))
                .setNegativeButton("Close",null).show();
        });
    }

    private String decodeJavascriptString(String value){
        if(value==null||"null".equals(value))return "";
        try{Object parsed=new org.json.JSONTokener(value).nextValue();return parsed instanceof String?(String)parsed:String.valueOf(parsed);}
        catch(Exception e){return value;}
    }

    private void showReaderMode(){
        Tab t=getSelectedTab();if(t==null||t.view==null)return;
        String js="(function(){var list=Array.prototype.slice.call(document.querySelectorAll('article,main,[role=main]'));var root=document.body,score=-1;for(var i=0;i<list.length;i++){var tx=list[i].innerText||'',sc=tx.length+(list[i].querySelectorAll('p').length*200);if(sc>score){score=sc;root=list[i];}}var text=(root&&root.innerText||'').replace(/\\\\n{3,}/g,'\\\\n\\\\n').trim();var h=root&&root.querySelector?root.querySelector('h1'):null;var title=(h&&h.innerText)||document.title||location.hostname;return JSON.stringify({title:title,text:text});})()";
        t.view.evaluateJavascript(js,value->{
            try{
                org.json.JSONObject data=new org.json.JSONObject(decodeJavascriptString(value));
                String text=data.optString("text","").trim(),title=data.optString("title","Reader mode");
                if(text.isEmpty()){toast("No readable article text was found");return;}
                showReaderDialog(title,text);
            }catch(Exception e){toast("Could not extract readable page text");}
        });
    }

    private void showReaderDialog(String title,String text){
        android.app.Dialog dialog=new android.app.Dialog(this,android.R.style.Theme_Material_Light_NoActionBar_Fullscreen);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xFFFFFFFF);
        LinearLayout top=new LinearLayout(this);top.setGravity(android.view.Gravity.CENTER_VERTICAL);top.setPadding(dp(16),dp(8),dp(8),dp(8));
        TextView heading=new TextView(this);heading.setText(title);heading.setTextSize(18);heading.setTextColor(0xFF20252B);heading.setMaxLines(1);heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(heading,new LinearLayout.LayoutParams(0,dp(48),1));
        Button close=btn("×");top.addView(close,new LinearLayout.LayoutParams(dp(48),dp(44)));
        root.addView(top,new LinearLayout.LayoutParams(-1,dp(56)));
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        TextView body=new TextView(this);body.setText(text);body.setTextSize(18);body.setTextColor(0xFF20252B);
        body.setTextIsSelectable(true);body.setLineSpacing(dp(5),1.18f);body.setPadding(dp(20),dp(18),dp(20),dp(24));
        scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        android.widget.HorizontalScrollView tools=new android.widget.HorizontalScrollView(this);tools.setHorizontalScrollBarEnabled(false);
        LinearLayout actions=new LinearLayout(this);actions.setGravity(android.view.Gravity.CENTER_VERTICAL);actions.setPadding(dp(8),dp(5),dp(8),dp(5));
        Button smaller=btn("A−"),larger=btn("A+"),theme=btn("Dark"),copy=btn("Copy"),share=btn("Share"),read=btn("Read aloud");
        Button[] buttons={smaller,larger,theme,copy,share,read};
        for(Button b:buttons){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(42));lp.setMargins(dp(3),0,dp(3),0);actions.addView(b,lp);}
        tools.addView(actions);root.addView(tools,new LinearLayout.LayoutParams(-1,dp(54)));
        final float[] fontSize={18f};final boolean[] dark={false};
        smaller.setOnClickListener(v->{fontSize[0]=Math.max(14f,fontSize[0]-1f);body.setTextSize(fontSize[0]);});
        larger.setOnClickListener(v->{fontSize[0]=Math.min(32f,fontSize[0]+1f);body.setTextSize(fontSize[0]);});
        theme.setOnClickListener(v->{dark[0]=!dark[0];int bg=dark[0]?0xFF17191C:0xFFFFFFFF,fg=dark[0]?0xFFE6E8EB:0xFF20252B;
            root.setBackgroundColor(bg);top.setBackgroundColor(bg);heading.setTextColor(fg);body.setBackgroundColor(bg);body.setTextColor(fg);theme.setText(dark[0]?"Light":"Dark");});
        copy.setOnClickListener(v->copyToClipboard("Reader text",text,"Article text copied"));
        share.setOnClickListener(v->shareText(text,"Share article text"));
        read.setOnClickListener(v->showReadAloudDialog(text));
        close.setOnClickListener(v->dialog.dismiss());
        dialog.setContentView(root);dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,-1);
    }

    private void showReadAloudForCurrentPage(){
        Tab t=getSelectedTab();if(t==null||t.view==null)return;
        t.view.evaluateJavascript("(function(){return document.body?document.body.innerText:'';})()",value->{
            String text=decodeJavascriptString(value).trim();
            if(text.isEmpty())toast("No page text is available to read aloud");
            else showReadAloudDialog(text);
        });
    }

    private java.util.ArrayList<String> splitReadAloudText(String text){
        java.util.ArrayList<String> chunks=new java.util.ArrayList<>();int start=0;
        while(start<text.length()){
            int end=Math.min(text.length(),start+3000);
            if(end<text.length()){
                int cut=text.lastIndexOf(' ',end);
                if(cut>start+900)end=cut;
            }
            String part=text.substring(start,end).trim();if(!part.isEmpty())chunks.add(part);
            start=Math.max(end,start+1);
        }
        return chunks;
    }

    private void showReadAloudDialog(String text){
        readAloudText=text;readAloudChunks=splitReadAloudText(text);readAloudChunkIndex=0;readAloudPlaying=false;readAloudPendingStart=false;
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(18),dp(10),dp(18),dp(8));
        TextView description=new TextView(this);description.setText("Listen to the current page using your device's text-to-speech voice.");description.setTextSize(14);form.addView(description);
        readAloudStatus=new TextView(this);readAloudStatus.setText("Ready");readAloudStatus.setPadding(0,dp(10),0,dp(8));form.addView(readAloudStatus);
        TextView rateLabel=new TextView(this);rateLabel.setText("Speed: 1.0×");form.addView(rateLabel);
        android.widget.SeekBar rate=new android.widget.SeekBar(this);rate.setMax(150);rate.setProgress(50);form.addView(rate);
        TextView pitchLabel=new TextView(this);pitchLabel.setText("Pitch: 1.0×");form.addView(pitchLabel);
        android.widget.SeekBar pitch=new android.widget.SeekBar(this);pitch.setMax(150);pitch.setProgress(50);form.addView(pitch);
        LinearLayout row=new LinearLayout(this);row.setGravity(android.view.Gravity.CENTER);
        readAloudPlayButton=btn("Play");Button stop=btn("Stop");
        row.addView(readAloudPlayButton,new LinearLayout.LayoutParams(0,dp(46),1));
        row.addView(stop,new LinearLayout.LayoutParams(0,dp(46),1));form.addView(row);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Read aloud").setView(form).setNegativeButton("Close",null).create();
        readAloudPlayButton.setOnClickListener(v->{if(readAloudPlaying)pauseReadAloud();else startReadAloud();});
        stop.setOnClickListener(v->stopReadAloud());
        rate.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int p,boolean user){readAloudRate=0.5f+(p/100f);rateLabel.setText("Speed: "+String.format(java.util.Locale.US,"%.1f",readAloudRate)+"×");if(textToSpeechReady)textToSpeech.setSpeechRate(readAloudRate);}
            public void onStartTrackingTouch(android.widget.SeekBar b){}public void onStopTrackingTouch(android.widget.SeekBar b){}
        });
        pitch.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int p,boolean user){readAloudPitch=0.5f+(p/100f);pitchLabel.setText("Pitch: "+String.format(java.util.Locale.US,"%.1f",readAloudPitch)+"×");if(textToSpeechReady)textToSpeech.setPitch(readAloudPitch);}
            public void onStartTrackingTouch(android.widget.SeekBar b){}public void onStopTrackingTouch(android.widget.SeekBar b){}
        });
        dialog.setOnDismissListener(d->{stopReadAloud();readAloudStatus=null;readAloudPlayButton=null;});
        dialog.show();
    }

    private void initializeTextToSpeech(){
        if(textToSpeech!=null)return;
        textToSpeech=new android.speech.tts.TextToSpeech(this,status->{
            if(status==android.speech.tts.TextToSpeech.SUCCESS){
                textToSpeechReady=true;
                int language=textToSpeech.setLanguage(java.util.Locale.getDefault());
                if(language==android.speech.tts.TextToSpeech.LANG_MISSING_DATA||language==android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED)
                    textToSpeech.setLanguage(java.util.Locale.US);
                textToSpeech.setSpeechRate(readAloudRate);textToSpeech.setPitch(readAloudPitch);
                textToSpeech.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener(){
                    @Override public void onStart(String id){runOnUiThread(()->{if(readAloudStatus!=null)readAloudStatus.setText("Reading…");});}
                    @Override public void onDone(String id){runOnUiThread(()->{if(readAloudPlaying){readAloudChunkIndex++;speakCurrentReadAloudChunk();}});}
                    @Override public void onError(String id){runOnUiThread(()->{readAloudPlaying=false;if(readAloudStatus!=null)readAloudStatus.setText("Speech error");if(readAloudPlayButton!=null)readAloudPlayButton.setText("Play");});}
                });
                if(readAloudPendingStart){readAloudPendingStart=false;startReadAloud();}
            }else{
                readAloudPendingStart=false;readAloudPlaying=false;toast("Device text-to-speech is unavailable");
            }
        });
    }

    private void startReadAloud(){
        if(readAloudText.isEmpty())return;
        if(textToSpeech==null){readAloudPendingStart=true;if(readAloudStatus!=null)readAloudStatus.setText("Preparing voice…");initializeTextToSpeech();return;}
        if(!textToSpeechReady){readAloudPendingStart=true;if(readAloudStatus!=null)readAloudStatus.setText("Preparing voice…");return;}
        if(readAloudChunks.isEmpty())readAloudChunks=splitReadAloudText(readAloudText);
        if(readAloudChunkIndex>=readAloudChunks.size())readAloudChunkIndex=0;
        readAloudPlaying=true;textToSpeech.setSpeechRate(readAloudRate);textToSpeech.setPitch(readAloudPitch);
        if(readAloudPlayButton!=null)readAloudPlayButton.setText("Pause");
        if(readAloudStatus!=null)readAloudStatus.setText("Reading…");
        speakCurrentReadAloudChunk();
    }

    private void speakCurrentReadAloudChunk(){
        if(!readAloudPlaying||!textToSpeechReady||textToSpeech==null)return;
        if(readAloudChunkIndex>=readAloudChunks.size()){
            readAloudPlaying=false;if(readAloudStatus!=null)readAloudStatus.setText("Finished");
            if(readAloudPlayButton!=null)readAloudPlayButton.setText("Play");return;
        }
        textToSpeech.speak(readAloudChunks.get(readAloudChunkIndex),android.speech.tts.TextToSpeech.QUEUE_FLUSH,null,"ab_reader_"+readAloudChunkIndex);
    }

    private void pauseReadAloud(){
        readAloudPlaying=false;if(textToSpeech!=null)textToSpeech.stop();
        if(readAloudStatus!=null)readAloudStatus.setText("Paused");
        if(readAloudPlayButton!=null)readAloudPlayButton.setText("Play");
    }

    private void stopReadAloud(){
        readAloudPlaying=false;readAloudPendingStart=false;readAloudChunkIndex=0;
        if(textToSpeech!=null)textToSpeech.stop();
        if(readAloudStatus!=null)readAloudStatus.setText("Stopped");
        if(readAloudPlayButton!=null)readAloudPlayButton.setText("Play");
    }

    private void loadToolOrder(){
        toolOrder.clear();
        try{
            org.json.JSONArray saved=new org.json.JSONArray(getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY_TOOL_ORDER,"[]"));
            for(int i=0;i<saved.length();i++){
                String value=saved.optString(i,"");
                if(!value.isEmpty()&&!toolOrder.contains(value))toolOrder.add(value);
            }
        }catch(Exception ignored){}
    }
    private void saveToolOrder(java.util.List<String> ordered){
        toolOrder.clear();toolOrder.addAll(ordered);
        org.json.JSONArray array=new org.json.JSONArray();for(String value:ordered)array.put(value);
        getSharedPreferences(PREFS,MODE_PRIVATE).edit().putString(KEY_TOOL_ORDER,array.toString()).apply();
    }
    private java.util.ArrayList<Integer> orderedToolIndices(String[] labels){
        return ToolOrderPolicy.orderedIndices(labels,toolOrder);
    }
    private void showMainMenu(View anchor){
        final String[] labels={"History","Downloads","Saved pages","Save page","Bookmarks","Bookmark page","Share page","View source","Reader mode","Read aloud","Print / PDF","Find in page","Desktop site","Toggle images","Night mode","Orientation","Install PWA","Helper routing","Passwords","Backup / Restore","Notifications","Site permissions","Toolbar top/bottom","Full screen","Hide/show controls","Merge toolbar","Reading controls","Resize navigation","Floating clock","Clock format 12/24h","YouTube playback report","Copy report","Text size","Website settings","Translate page","Ad blocking","Customize context menu"};
        final String[] icons={"◷","⇩","▤","⬇","★","☆","↗","</>","📖","🔊","▤","⌕","▣","◩","☾","↕","⊕","◉","🔑","⇧","♢","⚿","⇅","⛶","☰","↔","☼","↔","◴","◷","▶","≡","Aa","⚙","文","⊘","☷"};
        Runnable[] actions={
            ()->showHistory(),()->showDownloadManager(),()->showSavedPages(),()->saveCurrentPageOffline(),()->showBookmarks(),()->addBookmark(),
            ()->shareCurrentPage(),()->showPageSource(),()->showReaderMode(),()->showReadAloudForCurrentPage(),()->printCurrentPage(),()->showFindInPage(),()->toggleDesktopMode(),()->toggleImagesForCurrentTab(),
            ()->toggleNightModeForCurrentTab(),()->showOrientationOptions(),()->{if(web!=null)PwaInstaller.install(this,web);},
            ()->showVpnHelperInfo(),()->showPasswordManager(),()->showBackupRestore(),()->showNotificationMethods(),()->showSitePermissionSettings(null),()->setToolbarBottom(!toolbarBottom),()->showFullScreenOptions(),
            ()->{if(buttonsHidden)showBrowserButtons();else if(fullScreenMode!=0)hideBrowserButtons();else showFullScreenOptions();},
            ()->setCompactToolbar(!compactToolbar),()->showReadingOptions(),()->showNavigationWidth(),
            ()->setFloatingClockVisible(!getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean(KEY_CLOCK_VISIBLE,false)),
            ()->toggleClockFormat(),()->showYoutubePlaybackReport(),()->showBrowserDiagnosticsPicker(),
            ()->showTextZoom(),()->showWebsiteSettings(),()->translateCurrentPage(),()->showAdBlockManager(),()->showContextMenuSettings()
        };
        final java.util.ArrayList<Integer> toolIndices=orderedToolIndices(labels);
        final java.util.ArrayList<String> orderedLabels=new java.util.ArrayList<>();for(int index:toolIndices)orderedLabels.add(labels[index]);
        final java.util.ArrayList<LinearLayout> toolCells=new java.util.ArrayList<>();
        final int[] selectedTool={-1};final boolean[] arranging={false};
        android.widget.GridLayout grid=new android.widget.GridLayout(this);grid.setColumnCount(3);grid.setUseDefaultMargins(false);
        TextView arrangeToggle=new TextView(this);arrangeToggle.setTextSize(14);arrangeToggle.setTextColor(0xFF176FA8);arrangeToggle.setGravity(android.view.Gravity.CENTER);
        arrangeToggle.setBackground(tabCardBackground(0xFFE8F2FA,0xFFB7D7EA,1));arrangeToggle.setContentDescription("Arrange tools with taps");
        TextView arrangeHint=new TextView(this);arrangeHint.setTextSize(12);arrangeHint.setTextColor(0xFF526171);arrangeHint.setPadding(dp(12),dp(6),dp(12),dp(2));
        final Runnable[] refreshToolGrid={null},updateToolArrangement={null};
        for(int i=0;i<toolIndices.size();i++){
            final int toolIndex=toolIndices.get(i);final String toolId=labels[toolIndex];final Runnable action=actions[toolIndex];
            android.widget.LinearLayout cell=new android.widget.LinearLayout(this);cell.setOrientation(1);
            cell.setGravity(android.view.Gravity.CENTER);cell.setPadding(dp(4),dp(7),dp(4),dp(7));cell.setContentDescription(toolId);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xFFF4F6F8);bg.setCornerRadius(dp(12));bg.setStroke(dp(1),0xFFE0E5EA);cell.setBackground(bg);
            TextView glyph=new TextView(this);glyph.setText(icons[toolIndex]);glyph.setTextSize(26);glyph.setTextColor(0xFF334155);glyph.setGravity(android.view.Gravity.CENTER);
            TextView caption=new TextView(this);caption.setText(toolId);caption.setTextSize(11);caption.setTextColor(0xFF263238);caption.setGravity(android.view.Gravity.CENTER);caption.setMaxLines(2);
            cell.addView(glyph,new android.widget.LinearLayout.LayoutParams(-1,dp(38)));
            cell.addView(caption,new android.widget.LinearLayout.LayoutParams(-1,dp(32)));
            cell.setOnClickListener(v->{
                if(!arranging[0]){
                    if(menuDialogHolder[0]!=null)menuDialogHolder[0].dismiss();action.run();return;
                }
                int to=orderedLabels.indexOf(toolId);if(to<0)return;
                int from=selectedTool[0];
                if(from<0){selectedTool[0]=to;updateToolArrangement[0].run();return;}
                if(from==to){selectedTool[0]=-1;updateToolArrangement[0].run();return;}
                ToolOrderPolicy.move(orderedLabels,from,to);ToolOrderPolicy.move(toolCells,from,to);saveToolOrder(orderedLabels);
                selectedTool[0]=-1;refreshToolGrid[0].run();updateToolArrangement[0].run();toast("Tool moved");
            });
            toolCells.add(cell);
        }
        refreshToolGrid[0]=()->{
            grid.removeAllViews();
            for(int i=0;i<toolCells.size();i++){
                android.widget.GridLayout.LayoutParams lp=new android.widget.GridLayout.LayoutParams();
                lp.width=0;lp.height=dp(82);lp.columnSpec=android.widget.GridLayout.spec(i%3,1f);
                lp.rowSpec=android.widget.GridLayout.spec(i/3);lp.setMargins(dp(4),dp(4),dp(4),dp(4));
                grid.addView(toolCells.get(i),lp);
            }
        };
        updateToolArrangement[0]=()->{
            for(int i=0;i<toolCells.size();i++){
                LinearLayout cell=toolCells.get(i);boolean selected=arranging[0]&&selectedTool[0]==i;
                cell.setSelected(selected);cell.setAlpha(selected?0.72f:1f);
                if(cell.getBackground() instanceof android.graphics.drawable.GradientDrawable){
                    android.graphics.drawable.GradientDrawable bg=(android.graphics.drawable.GradientDrawable)cell.getBackground();
                    bg.setColor(selected?0xFFDCEEFF:0xFFF4F6F8);bg.setStroke(dp(1),selected?0xFF1676B8:0xFFE0E5EA);
                }
                cell.setContentDescription(orderedLabels.get(i)+(selected?". Selected":""));
            }
            arrangeToggle.setText(arranging[0]?"Done arranging":"Arrange tools");
            if(!arranging[0])arrangeHint.setText("Tap Arrange tools to reorder with taps only.");
            else if(selectedTool[0]>=0&&selectedTool[0]<orderedLabels.size())arrangeHint.setText("Selected "+orderedLabels.get(selectedTool[0])+". Tap another tool to move it, or tap it again to cancel.");
            else arrangeHint.setText("Tap a tool to select it, then tap another tool to move it.");
        };
        arrangeToggle.setOnClickListener(v->{arranging[0]=!arranging[0];selectedTool[0]=-1;updateToolArrangement[0].run();});
        refreshToolGrid[0].run();updateToolArrangement[0].run();
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        android.widget.LinearLayout menuContent=new android.widget.LinearLayout(this);menuContent.setOrientation(android.widget.LinearLayout.VERTICAL);
        menuContent.addView(arrangeToggle,new android.widget.LinearLayout.LayoutParams(-1,dp(44)));
        menuContent.addView(arrangeHint);menuContent.addView(grid,new android.widget.LinearLayout.LayoutParams(-1,-2));
        scroll.setFillViewport(true);scroll.addView(menuContent);

        // Keep the menu actions at the bottom edge, within easy thumb reach.
        android.widget.LinearLayout menuRoot=new android.widget.LinearLayout(this);
        menuRoot.setOrientation(android.widget.LinearLayout.VERTICAL);
        menuRoot.addView(scroll,new android.widget.LinearLayout.LayoutParams(-1,0,1f));

        android.widget.LinearLayout menuFooter=new android.widget.LinearLayout(this);
        menuFooter.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        menuFooter.setGravity(android.view.Gravity.CENTER_VERTICAL);
        menuFooter.setPadding(dp(12),dp(5),dp(8),dp(5));
        menuFooter.setBackgroundColor(0xFFF1F3F4);

        TextView menuTitle=new TextView(this);
        menuTitle.setText("A B tools");menuTitle.setTextSize(16);menuTitle.setTextColor(0xFF202124);
        menuFooter.addView(menuTitle,new android.widget.LinearLayout.LayoutParams(0,dp(48),1f));

        TextView closeMenu=new TextView(this);
        closeMenu.setText("Close");closeMenu.setTextSize(15);closeMenu.setTextColor(0xFF334155);
        closeMenu.setGravity(android.view.Gravity.CENTER);
        closeMenu.setContentDescription("Close menu");
        android.graphics.drawable.GradientDrawable closeBg=new android.graphics.drawable.GradientDrawable();
        closeBg.setColor(0xFFE2E8F0);closeBg.setCornerRadius(dp(12));
        closeMenu.setBackground(closeBg);
        menuFooter.addView(closeMenu,new android.widget.LinearLayout.LayoutParams(dp(76),dp(44)));

        TextView closeBrowser=new TextView(this);
        closeBrowser.setText("⏻");closeBrowser.setTextSize(25);closeBrowser.setTextColor(0xFFB3261E);
        closeBrowser.setGravity(android.view.Gravity.CENTER);
        closeBrowser.setContentDescription("Close A B browser");
        android.graphics.drawable.GradientDrawable powerBg=new android.graphics.drawable.GradientDrawable();
        powerBg.setColor(0xFFFCE8E6);powerBg.setCornerRadius(dp(12));
        closeBrowser.setBackground(powerBg);
        android.widget.LinearLayout.LayoutParams powerLp=new android.widget.LinearLayout.LayoutParams(dp(48),dp(44));
        powerLp.leftMargin=dp(8);
        menuFooter.addView(closeBrowser,powerLp);

        menuRoot.addView(menuFooter,new android.widget.LinearLayout.LayoutParams(-1,dp(58)));
        menuDialogHolder[0]=new android.app.AlertDialog.Builder(this).setView(menuRoot).create();
        closeMenu.setOnClickListener(v->menuDialogHolder[0].dismiss());
        closeBrowser.setOnClickListener(v->{menuDialogHolder[0].dismiss();finish();});
        menuDialogHolder[0].show();
    }


    private void showYoutubePlaybackReport(){
        if(web==null||!isYouTubeUrl(web.getUrl())){toast("Open a YouTube Shorts or video page first");return;}
        String js="(function(){function base(){var all=Array.prototype.slice.call(document.querySelectorAll('video'));function score(v){return (v.currentSrc?1000:0)+(v.readyState*100)+(v.videoWidth?50:0)+(!v.paused?10:0);}all.sort(function(a,b){return score(b)-score(a);});var v=all[0],e=v&&v.error,b=[];try{if(v)for(var i=0;i<v.buffered.length;i++)b.push([v.buffered.start(i),v.buffered.end(i)]);}catch(x){}return {video:!!v,videoCount:all.length,paused:v?v.paused:null,muted:v?v.muted:null,ended:v?v.ended:null,currentTime:v?v.currentTime:null,duration:v&&isFinite(v.duration)?v.duration:null,readyState:v?v.readyState:null,networkState:v?v.networkState:null,videoWidth:v?v.videoWidth:null,videoHeight:v?v.videoHeight:null,currentSrc:v?v.currentSrc||'':null,error:e?{code:e.code,message:e.message}:null,buffered:b,mp4:v?v.canPlayType('video/mp4'):null,webm:v?v.canPlayType('video/webm'):null};}var out=base();try{out.deep=window.__abMediaDiagnostics?window.__abMediaDiagnostics():{instrumentation:'not installed or document-start unsupported'};}catch(e){out.deepError=String(e);}return JSON.stringify(out);})()";
        web.evaluateJavascript(js,value->{
            String report=value==null?"No media information returned":value;
            try{Object parsed=new org.json.JSONTokener(value).nextValue();if(parsed instanceof String)report=(String)parsed;report=new org.json.JSONObject(report).toString(2);}catch(Exception ignored){}
            StringBuilder full=new StringBuilder(report).append("\n\nNetwork errors:");
            if(youtubeNetworkIssues.isEmpty())full.append("\nNone recorded");
            else for(String issue:youtubeNetworkIssues)full.append("\n").append(issue);
            copyReportToClipboard("YouTube playback report",full.toString(),"YouTube playback report copied");
        });
    }

    private void refreshTextZoomForTabs(){
        for(Tab t:tabs){
            if(t.view==null)continue;
            String url=t.view.getUrl();
            if(url!=null)applyWebsiteSettings(t.view,url);
            else t.view.getSettings().setTextZoom(textZoom);
        }
    }

    private void showTextZoom(){
        final int originalTextZoom=textZoom;
        android.widget.LinearLayout box=new android.widget.LinearLayout(this);box.setOrientation(1);box.setPadding(dp(20),dp(10),dp(20),0);
        TextView value=new TextView(this);value.setText("Page text size: "+textZoom+"%");
        android.widget.SeekBar bar=new android.widget.SeekBar(this);bar.setMax(150);bar.setProgress(Math.max(0,Math.min(150,textZoom-50)));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(android.widget.SeekBar b,int p,boolean from){textZoom=50+p;value.setText("Page text size: "+textZoom+"%");refreshTextZoomForTabs();}
            public void onStartTrackingTouch(android.widget.SeekBar b){}
            public void onStopTrackingTouch(android.widget.SeekBar b){}
        });
        box.addView(value);box.addView(bar);
        new android.app.AlertDialog.Builder(this).setTitle("Text size").setView(box)
            .setPositiveButton("Save",(d,w)->{
                getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_TEXT_ZOOM,textZoom).apply();
                refreshTextZoomForTabs();
            })
            .setNegativeButton("Cancel",(d,w)->{textZoom=originalTextZoom;refreshTextZoomForTabs();})
            .setOnCancelListener(d->{textZoom=originalTextZoom;refreshTextZoomForTabs();})
            .show();
    }

    private void translateCurrentPage(){
        if(web==null||web.getUrl()==null)return;
        String target="https://translate.google.com/translate?sl=auto&tl=en&u="+Uri.encode(web.getUrl());
        createTab(target,true);
    }

    private void showFindInPage(){
        if(web==null)return;
        EditText query=new EditText(this);query.setSingleLine(true);query.setHint("Find on this page");
        LinearLayout box=new LinearLayout(this);box.setPadding(dp(20),dp(8),dp(20),0);box.addView(query,new LinearLayout.LayoutParams(-1,dp(48)));
        new android.app.AlertDialog.Builder(this).setTitle("Find in page").setView(box)
            .setPositiveButton("Find next",(d,w)->{String q=query.getText().toString();if(!q.isEmpty())web.findAllAsync(q);})
            .setNeutralButton("Clear highlights",(d,w)->web.clearMatches()).setNegativeButton("Close",null).show();
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c,int a){}
            public void onTextChanged(CharSequence s,int st,int before,int count){if(web!=null){if(s.length()==0)web.clearMatches();else web.findAllAsync(s.toString());}}
            public void afterTextChanged(android.text.Editable e){}
        });
    }

    private void toggleDesktopMode(){
        if(web==null)return;
        WebSettings settings=web.getSettings();
        boolean desktop=!settings.getUserAgentString().contains("X11");
        if(desktop){
            String ua=settings.getUserAgentString().replace("Mobile ","").replace("Android ","X11; Linux x86_64 ");
            settings.setUserAgentString(ua);
            settings.setUseWideViewPort(true);settings.setLoadWithOverviewMode(true);
        }else{
            settings.setUserAgentString(null);
            settings.setUseWideViewPort(false);settings.setLoadWithOverviewMode(false);
        }
        web.reload();
        toast(desktop?"Desktop site enabled":"Mobile site enabled");
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,android.content.Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==REQUEST_FILE_CHOOSER){
            Uri[] result=null;
            if(resultCode==RESULT_OK){
                if(data!=null)result=WebChromeClient.FileChooserParams.parseResult(resultCode,data);
                if((result==null||result.length==0)&&pendingCameraUri!=null&&pendingCameraFile!=null&&pendingCameraFile.exists()&&pendingCameraFile.length()>0)
                    result=new Uri[]{pendingCameraUri};
            }
            if(pendingFileCallback!=null)pendingFileCallback.onReceiveValue(result);
            pendingFileCallback=null;pendingCameraUri=null;pendingCameraFile=null;
        }
        if(requestCode==REQUEST_INSTALL_HELPER){
            if(Build.VERSION.SDK_INT<26||getPackageManager().canRequestPackageInstalls())installHelperApk();
            else toast("Allow A B to install unknown apps, then choose Install helper again.");
        }
        if(resultCode==RESULT_OK&&data!=null&&data.getData()!=null){
            if(requestCode==REQUEST_EXPORT_BOOKMARKS)exportBookmarksTo(data.getData());
            else if(requestCode==REQUEST_IMPORT_BOOKMARKS)importBookmarksFrom(data.getData());
            else if(requestCode==REQUEST_EXPORT_BACKUP)exportBackupTo(data.getData());
            else if(requestCode==REQUEST_IMPORT_BACKUP)new android.app.AlertDialog.Builder(this)
                .setTitle("Restore backup")
                .setMessage("Restoring replaces the current browser settings, tabs, bookmarks, Helper host history and saved passwords. Continue?")
                .setNegativeButton("Cancel",null).setPositiveButton("Restore",(d,w)->importBackupFrom(data.getData())).show();
        }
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
        js += "(function(){if(window.__abPasswordHook)return;window.__abPasswordHook=true;"+
            "var active=null,lastUpdate=0;"+
            "function send(o){try{if(window.ABBridge)window.ABBridge.postMessage(JSON.stringify(o));}catch(ignore){}}"+
            "function visible(e){return !!(e&&!e.disabled&&!e.hidden&&e.getClientRects().length&&(!e.getAttribute('aria-hidden')||e.getAttribute('aria-hidden')!=='true'));}"+
            "function findPassword(target){if(!target)return null;if(target.matches&&target.matches('input[type=password]')&&visible(target))return target;"+
            "var f=target.form||(target.closest&&target.closest('form'));if(f){var a=f.querySelectorAll('input[type=password]');for(var i=0;i<a.length;i++)if(visible(a[i]))return a[i];}"+
            "var e=target;for(var n=0;e&&n<6;n++,e=e.parentElement){if(!e.querySelectorAll)continue;var a=e.querySelectorAll('input[type=password]');for(var j=0;j<a.length;j++)if(visible(a[j]))return a[j];}return null;}"+
            "function findForm(target,p){var f=p&&(p.form||(p.closest&&p.closest('form')));if(f)return f;var e=target;for(var n=0;e&&n<6;n++,e=e.parentElement)if(e.contains&&e.contains(p))return e;return p&&p.parentElement;}"+
            "function fields(target){var p=findPassword(target);if(!p)return null;var f=findForm(target,p),all=f&&f.querySelectorAll?f.querySelectorAll('input'):[],u=null;"+
            "for(var i=0;i<all.length;i++){var x=all[i];if(x!==p&&visible(x)&&String(x.autocomplete||'').toLowerCase().indexOf('username')>=0){u=x;break;}}"+
            "if(!u){var pi=-1;for(var i=0;i<all.length;i++)if(all[i]===p){pi=i;break;}for(var i=0;i<all.length;i++){var x=all[i],t=String(x.type||'').toLowerCase();if(x!==p&&visible(x)&&(t==='text'||t==='email'||t==='number'||t==='tel')){if(pi<0||i<pi){u=x;}if(u&&i<pi)break;}}}"+
            "if(!u&&target!==p&&target.matches&&target.matches('input')&&visible(target))u=target;return {form:f,u:u,p:p};}"+
            "function setValue(e,value){if(!e)return;var proto=Object.getPrototypeOf(e),desc=proto&&Object.getOwnPropertyDescriptor(proto,'value');if(desc&&desc.set)desc.set.call(e,value);else e.value=value;e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));}"+
            "function focusField(target){if(!/^https?:$/.test(location.protocol)||window.top!==window)return;var x=fields(target);if(!x)return;active=x;send({type:'password_focus'});}"+
            "function capture(target){if(!/^https?:$/.test(location.protocol)||window.top!==window||Date.now()-lastUpdate<700)return;var x=fields(target)||active;if(!x||!x.p)return;var p=x.p.value||'',u=x.u?x.u.value:'';if(!p)return;lastUpdate=Date.now();send({type:'password_update',username:u,password:p});}"+
            "function loginButton(target){var terms=['login','log-in','log_in','signin','sign-in','sign_in','signup','sign-up','sign_up'];for(var n=0;target&&n<5;n++,target=target.parentElement){var tag=target.tagName,type=String(target.getAttribute('type')||'').toLowerCase(),role=target.getAttribute('role');var eligible=tag==='BUTTON'||tag==='INPUT'&&(type==='button'||type==='submit')||tag==='DIV'&&role==='button'||tag==='A'&&!target.getAttribute('href');if(!eligible)continue;var text=String((target.innerText||target.value||'')).toLowerCase().replace(/\\s/g,'');var cls=String(target.className||'').toLowerCase(),id=String(target.id||'').toLowerCase();if(type==='submit'||terms.some(function(q){return cls.indexOf(q)>=0||id.indexOf(q)>=0||String(target.innerText||target.value||'').toLowerCase().indexOf(q.replace(/-/g,'').replace(/_/g,''))>=0;} )||text==='login'||text==='signin'||text==='signup')return target;}return null;}"+
            "window.__abPasswordFill=function(username,password){var x=active;if(!x||!x.p||!document.documentElement.contains(x.p)){x=fields(document.activeElement);active=x;}if(!x||!x.p)return false;"+
            "if(x.u)setValue(x.u,username||'');setValue(x.p,password||'');try{x.p.focus();}catch(ignore){}return true;};"+
            "document.addEventListener('focusin',function(e){if(e.target&&e.target.matches&&e.target.matches('input'))focusField(e.target);},true);"+
            "document.addEventListener('focusout',function(e){var x=active;if(!x||!x.form||!x.form.contains(e.target))return;setTimeout(function(){if(active===x&&!x.form.contains(document.activeElement)){send({type:'password_blur'});}},250);},true);"+
            "document.addEventListener('submit',function(e){capture(e.target);},true);"+
            "document.addEventListener('click',function(e){var b=loginButton(e.target);if(!b)return;var x=fields(b);if(x)capture(x.form||b);},true);"+
            "window.addEventListener('pagehide',function(){send({type:'password_blur'});});"+
            "if(document.activeElement&&document.activeElement.matches&&document.activeElement.matches('input'))focusField(document.activeElement);})();";
        if(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)){
            WebViewCompat.addDocumentStartJavaScript(web,js,java.util.Collections.singleton("*"));
        }else web.evaluateJavascript(js,null);
    }

    private void receiveWebMessage(String raw,WebView sourceWeb,Uri sourceOrigin,boolean mainFrame,androidx.webkit.JavaScriptReplyProxy reply){
        try{
            JSONObject message=new JSONObject(raw);
            String type=message.optString("type","");
            if(type.startsWith("clipboard_")){
                String id=message.optString("id","");
                if(id.isEmpty()||id.length()>100||!mainFrame||sourceWeb==null||sourceOrigin==null||
                    !"https".equalsIgnoreCase(sourceOrigin.getScheme())){
                    resolveClipboardRequest(sourceWeb,id,false,"Clipboard access is unavailable for this page.");return;
                }
                String origin=sourceOrigin.getScheme()+"://"+sourceOrigin.getAuthority();
                Tab tab=findTab(sourceWeb);
                if(tab==null){resolveClipboardRequest(sourceWeb,id,false,"Tab is no longer available.");return;}
                String action=type;
                String value=message.optString("text","");
                if("clipboard_write".equals(action)&&value.length()>1024*1024){
                    resolveClipboardRequest(sourceWeb,id,false,"Clipboard text is too large.");return;
                }
                Runnable allow=()->performClipboardRequest(sourceWeb,id,action,value);
                Runnable block=()->resolveClipboardRequest(sourceWeb,id,false,"Clipboard permission was denied.");
                String websiteMode=websitePermissionMode(sourceOrigin.getHost(),WebsiteSettingsPolicy.Key.CLIPBOARD);
                if("allow".equals(websiteMode))allow.run();
                else if("block".equals(websiteMode))block.run();
                else{
                    int decision=getSitePermissionDecision(tab,origin,"clipboard");
                    if(decision>0)allow.run();
                    else if(decision<0)block.run();
                    else showSiteActionPrompt(tab,origin,"clipboard","Allow clipboard access?",
                    origin+("clipboard_read".equals(action)?" wants to read your clipboard.":" wants to write to your clipboard."),
                    allow,block);
                }
                return;
            }
            if(type.startsWith("password_")){
                if(!mainFrame||sourceWeb==null||sourceOrigin==null||!("https".equalsIgnoreCase(sourceOrigin.getScheme())||"http".equalsIgnoreCase(sourceOrigin.getScheme())))return;
                String origin=sourceOrigin.getScheme()+"://"+sourceOrigin.getAuthority();
                Tab tab=findTab(sourceWeb);
                if(tab==null)return;
                if("password_focus".equals(type)){
                    org.json.JSONArray matches=PasswordVault.forOrigin(this,origin);
                    runOnUiThread(()->showPasswordSuggestions(sourceWeb,origin,matches));
                }else if("password_blur".equals(type)){
                    runOnUiThread(()->hidePasswordSuggestions(sourceWeb));
                }else if("password_update".equals(type)){
                    String username=message.optString("username",""),password=message.optString("password","");
                    if(!password.isEmpty()&&password.length()<=4096&&username.length()<=1024)
                        runOnUiThread(()->promptSavePassword(origin,username,password));
                }
                return;
            }
        }catch(Exception e){recordBrowserEvent("PASSWORD_BRIDGE_ERROR "+e.getClass().getSimpleName());return;}
        receive(raw);
    }

    private String clipboardPermissionScript(){
        return "(function(){try{if(!window.ABBridge)return;var n=0,p={};window.__abClipboardResolve=function(id,ok,value){var x=p[id];if(!x)return;delete p[id];if(ok)x.resolve(value||'');else x.reject(new DOMException(value||'Permission denied','NotAllowedError'));};var api={readText:function(){return new Promise(function(resolve,reject){var id='abclip'+(++n);p[id]={resolve:resolve,reject:reject};try{window.ABBridge.postMessage(JSON.stringify({type:'clipboard_read',id:id}));}catch(e){delete p[id];reject(e);}});},writeText:function(value){return new Promise(function(resolve,reject){var id='abclip'+(++n);p[id]={resolve:function(){resolve();},reject:reject};try{window.ABBridge.postMessage(JSON.stringify({type:'clipboard_write',id:id,text:String(value)}));}catch(e){delete p[id];reject(e);}});}};try{Object.defineProperty(navigator,'clipboard',{configurable:true,value:api});}catch(e){navigator.clipboard=api;}}catch(e){}})();";
    }

    private void resolveClipboardRequest(WebView sourceWeb,String id,boolean success,String value){
        if(sourceWeb==null||id==null||id.isEmpty())return;
        String script="if(window.__abClipboardResolve)window.__abClipboardResolve("+
            JSONObject.quote(id)+","+success+","+JSONObject.quote(value==null?"":value)+");";
        sourceWeb.post(()->{try{sourceWeb.evaluateJavascript(script,null);}catch(Throwable ignored){}});
    }

    private void performClipboardRequest(WebView sourceWeb,String id,String action,String value){
        try{
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            if(clipboard==null)throw new IllegalStateException("Clipboard is unavailable.");
            if("clipboard_write".equals(action)){
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Website",value==null?"":value));
                resolveClipboardRequest(sourceWeb,id,true,"");
            }else if("clipboard_read".equals(action)){
                android.content.ClipData clip=clipboard.getPrimaryClip();
                String text="";
                if(clip!=null&&clip.getItemCount()>0){
                    CharSequence data=clip.getItemAt(0).coerceToText(this);
                    if(data!=null)text=data.toString();
                }
                resolveClipboardRequest(sourceWeb,id,true,text);
            }else resolveClipboardRequest(sourceWeb,id,false,"Unsupported clipboard operation.");
        }catch(Throwable e){resolveClipboardRequest(sourceWeb,id,false,e.getMessage());}
    }

    private void promptSavePassword(String origin,String username,String password){
        if(isFinishing()||isDestroyed())return;
        String host=Uri.parse(origin).getHost();
        boolean update=false;
        try{
            org.json.JSONArray saved=PasswordVault.forOrigin(this,origin);
            for(int i=0;i<saved.length();i++){
                JSONObject item=saved.optJSONObject(i);
                if(item!=null&&username.equals(item.optString("username",""))){
                    if(password.equals(item.optString("password","")))return;
                    update=true;break;
                }
            }
        }catch(Exception ignored){}
        boolean replacing=update;
        boolean insecure=origin!=null&&origin.toLowerCase(java.util.Locale.ROOT).startsWith("http://");
        new android.app.AlertDialog.Builder(this).setTitle(replacing?"Update password?":"Save password?")
            .setMessage((replacing?"Update":"Save")+" the sign-in for "+(host==null?origin:host)+"?\nUsername: "+username+
                (insecure?"\n\nWarning: this site uses an unencrypted HTTP connection. Your credentials may be exposed while being sent.":""))
            .setPositiveButton(replacing?"Update":"Save",(d,w)->{
                try{PasswordVault.put(this,origin,username,password);toast((replacing?"Password updated for ":"Password saved for ")+(host==null?origin:host));}
                catch(Exception e){toast("Could not save password: "+e.getMessage());}
            }).setNegativeButton("Not now",null).show();
    }

    private void initPasswordSuggestionsBar(){
        passwordSuggestionsBar=new LinearLayout(this);
        passwordSuggestionsBar.setOrientation(LinearLayout.HORIZONTAL);
        passwordSuggestionsBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        passwordSuggestionsBar.setPadding(dp(8),dp(4),dp(8),dp(4));
        passwordSuggestionsBar.setBackgroundColor(0xF5222933);
        TextView label=new TextView(this);
        label.setText("Passwords");
        label.setTextColor(0xFFFFFFFF);
        label.setTextSize(12);
        label.setTypeface(null,android.graphics.Typeface.BOLD);
        label.setPadding(dp(6),0,dp(8),0);
        passwordSuggestionsBar.addView(label,new LinearLayout.LayoutParams(-2,-1));
        android.widget.HorizontalScrollView scroll=new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        passwordSuggestionsRow=new LinearLayout(this);
        passwordSuggestionsRow.setOrientation(LinearLayout.HORIZONTAL);
        passwordSuggestionsRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        scroll.addView(passwordSuggestionsRow,new android.widget.HorizontalScrollView.LayoutParams(-2,-1));
        passwordSuggestionsBar.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
        android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(-1,dp(52),android.view.Gravity.BOTTOM);
        tabHost.addView(passwordSuggestionsBar,lp);
        passwordSuggestionsBar.setVisibility(View.GONE);
    }

    private void showPasswordSuggestions(WebView sourceWeb,String origin,org.json.JSONArray matches){
        Tab selected=getSelectedTab();
        if(sourceWeb==null||selected==null||selected.view!=sourceWeb||passwordSuggestionsRow==null)return;
        passwordSuggestionWeb=sourceWeb;
        passwordSuggestionOrigin=origin;
        passwordSuggestionEntries=matches==null?new org.json.JSONArray():matches;
        passwordSuggestionsRow.removeAllViews();
        for(int i=0;i<passwordSuggestionEntries.length();i++){
            JSONObject entry=passwordSuggestionEntries.optJSONObject(i);
            if(entry==null)continue;
            final int index=i;
            String username=entry.optString("username","");
            Button choice=new Button(this);
            choice.setText(username.isEmpty()?"Saved account "+(i+1):username);
            choice.setAllCaps(false);
            choice.setTextSize(13);
            choice.setMinHeight(dp(38));
            choice.setPadding(dp(12),0,dp(12),0);
            choice.setOnClickListener(v->fillPasswordSuggestion(index));
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,dp(42));
            cp.setMargins(dp(3),0,dp(3),0);
            passwordSuggestionsRow.addView(choice,cp);
        }
        updatePasswordSuggestionsVisibility();
    }

    private void fillPasswordSuggestion(int index){
        WebView target=passwordSuggestionWeb;
        JSONObject entry=passwordSuggestionEntries.optJSONObject(index);
        if(target==null||entry==null)return;
        String username=entry.optString("username",""),password=entry.optString("password","");
        String script="if(window.__abPasswordFill)window.__abPasswordFill("+JSONObject.quote(username)+","+JSONObject.quote(password)+");";
        target.evaluateJavascript(script,null);
        hidePasswordSuggestions(target);
    }

    private void hidePasswordSuggestions(WebView sourceWeb){
        if(sourceWeb!=null&&passwordSuggestionWeb!=sourceWeb)return;
        passwordSuggestionWeb=null;
        passwordSuggestionOrigin=null;
        passwordSuggestionEntries=new org.json.JSONArray();
        if(passwordSuggestionsRow!=null)passwordSuggestionsRow.removeAllViews();
        if(passwordSuggestionsBar!=null)passwordSuggestionsBar.setVisibility(View.GONE);
    }

    private void updatePasswordSuggestionsVisibility(){
        if(passwordSuggestionsBar==null)return;
        Tab selected=getSelectedTab();
        boolean show=keyboardVisible&&passwordSuggestionWeb!=null&&selected!=null&&selected.view==passwordSuggestionWeb&&
            passwordSuggestionsRow!=null&&passwordSuggestionsRow.getChildCount()>0;
        passwordSuggestionsBar.setVisibility(show?View.VISIBLE:View.GONE);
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
                if(out==null)throw new IOException("Cannot open destination");sessions.put(id,new Session(uri,out));
            }else if("chunk".equals(type)){
                Session x=sessions.get(id);if(x==null)return;String data=j.optString("data","");
                if(data.length()>70000)throw new IllegalArgumentException("Chunk too large");
                x.out.write(android.util.Base64.decode(data,android.util.Base64.DEFAULT));
            }else if("finish".equals(type)){
                Session x=sessions.remove(id);if(x==null)return;x.out.flush();x.out.close();
                if(Build.VERSION.SDK_INT>=29){ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.IS_PENDING,0);getContentResolver().update(x.uri,v,null,null);}
                toast("Download saved");
            }else if("error".equals(type))discard(id);
        }catch(Exception e){toast("Download error: "+e.getMessage());}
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
    private Tab findTab(WebView v){
        for(Tab t:tabs)if(t.view==v)return t;
        return null;
    }
    private void showDownloadManager(){
        DownloadManager dm=(DownloadManager)getSystemService(DOWNLOAD_SERVICE);
        java.util.ArrayList<Long> ids=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        java.util.ArrayList<Uri> fileUris=new java.util.ArrayList<>();
        try{
            DownloadManager.Query q=new DownloadManager.Query();
            android.database.Cursor c=dm.query(q);
            if(c!=null)try{
                int idCol=c.getColumnIndex(DownloadManager.COLUMN_ID);
                int titleCol=c.getColumnIndex(DownloadManager.COLUMN_TITLE);
                int statusCol=c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                int doneCol=c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                int totalCol=c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                int reasonCol=c.getColumnIndex(DownloadManager.COLUMN_REASON);
                while(c.moveToNext()){
                    long id=c.getLong(idCol);int st=c.getInt(statusCol);
                    long done=c.getLong(doneCol),total=c.getLong(totalCol);
                    String state=st==DownloadManager.STATUS_SUCCESSFUL?"Complete":st==DownloadManager.STATUS_FAILED?"Failed":st==DownloadManager.STATUS_PAUSED?"Paused":st==DownloadManager.STATUS_PENDING?"Waiting":"Downloading";
                    if(st==DownloadManager.STATUS_FAILED&&reasonCol>=0)state+=" ("+c.getInt(reasonCol)+")";
                    String size=total>0?android.text.format.Formatter.formatFileSize(this,done)+" / "+android.text.format.Formatter.formatFileSize(this,total):android.text.format.Formatter.formatFileSize(this,done);
                    ids.add(id);fileUris.add(null);labels.add(c.getString(titleCol)+"\n"+state+" · "+size);
                }
            }finally{c.close();}
        }catch(Exception e){toast("Cannot read downloads: "+e.getMessage());}
        if(Build.VERSION.SDK_INT>=29){
            android.database.Cursor c=null;
            try{
                c=getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID,MediaStore.MediaColumns.DISPLAY_NAME,MediaStore.MediaColumns.RELATIVE_PATH},
                    MediaStore.MediaColumns.RELATIVE_PATH+"=?",new String[]{Environment.DIRECTORY_DOWNLOADS+"/A B/"},MediaStore.MediaColumns.DATE_ADDED+" DESC");
                if(c!=null)while(c.moveToNext()){
                    long id=c.getLong(0);String name=c.getString(1);
                    Uri u=android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI,id);
                    fileUris.add(u);labels.add(name+"\nSaved · Blob / browser file");
                    ids.add(-1L);
                }
            }catch(Exception ignored){}finally{if(c!=null)c.close();}
        }
        if(labels.isEmpty()){labels.add("No downloads yet");}
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels);
        android.widget.ListView list=new android.widget.ListView(this);list.setAdapter(adapter);
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this).setTitle("Download manager").setView(list).setNegativeButton("Close",null).create();
        list.setOnItemClickListener((parent,view,position,row)->{
            if(position>=ids.size())return;
            long id=ids.get(position);
            if(id==-1L){
                Uri u=fileUris.get(position);
                try{android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_VIEW);intent.setDataAndType(u,getContentResolver().getType(u));intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(intent);}catch(Exception e){toast("No app can open this file");}
            }else{
                try{Uri u=dm.getUriForDownloadedFile(id);if(u!=null){android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_VIEW);intent.setDataAndType(u,dm.getMimeTypeForDownloadedFile(id));intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(intent);}else toast("This download is not complete yet");}catch(Exception e){toast("Cannot open download: "+e.getMessage());}
            }
        });
        list.setOnItemLongClickListener((parent,view,position,row)->{
            if(position>=ids.size())return true;
            long id=ids.get(position);
            new android.app.AlertDialog.Builder(this).setItems(new String[]{"Open","Delete from download list and storage"},(d,which)->{
                if(which==0)list.performItemClick(list.getChildAt(position),position, list.getItemIdAtPosition(position));
                else if(id==-1L){
                    Uri u=fileUris.get(position);
                    getContentResolver().delete(u,null,null);toast("Download deleted");showDownloadManager();
                }else{dm.remove(id);toast("Download removed");showDownloadManager();}
            }).setNegativeButton("Cancel",null).show();
            return true;
        });
        dialog.show();
    }

    private void httpDownload(WebView source,String url,String ua,String cd,String mime){
        try{
            DownloadManager.Request r=new DownloadManager.Request(Uri.parse(url));r.setTitle("A B download");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setMimeType(mime==null?"application/octet-stream":mime);if(ua!=null)r.addRequestHeader("User-Agent",ua);
            CookieManager cm=cookieManagerFor(findTab(source));
            String c=cm.getCookie(url);if(c!=null)r.addRequestHeader("Cookie",c);
            String name=safe(android.webkit.URLUtil.guessFileName(url,cd,mime));
            if(Build.VERSION.SDK_INT>=29)r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,"A-B-"+name);
            else r.setDestinationInExternalFilesDir(this,Environment.DIRECTORY_DOWNLOADS,name);
            ((DownloadManager)getSystemService(DOWNLOAD_SERVICE)).enqueue(r);toast("Download started");
        }catch(Exception e){toast("Download failed: "+e.getMessage());}
    }
    @Override public void onBackPressed(){
        if(fullScreenMode==4){
            fullScreenMode=0;buttonsHidden=false;
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt(KEY_FULLSCREEN_MODE,0).apply();
            applyFullScreenMode();return;
        }
        if(web!=null&&web.canGoBack())web.goBack();
        else if(tabs.size()>1)closeTab(selectedTab);
        else super.onBackPressed();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus&&fullScreenMode==4)getWindow().getDecorView().post(this::applyFullScreenMode);
    }
    @Override protected void onResume(){super.onResume();registerWebsiteNetworkCallback();VpnTabs.sync();refreshWebsiteSettingsForNetwork();updateAutoScrollScheduler();applyKeepScreenOn();applyReadingControlsForSelectedTab();applyFullScreenMode();}
    @Override protected void onPause(){unregisterWebsiteNetworkCallback();scrollHandler.removeCallbacks(scrollTask);persistState();super.onPause();}
    @Override protected void onStop(){persistState();super.onStop();}
    @Override protected void onSaveInstanceState(Bundle b){persistState();super.onSaveInstanceState(b);}
    @Override protected void onDestroy(){
        unregisterWebsiteNetworkCallback();
        scrollHandler.removeCallbacks(scrollTask);
        clockHandler.removeCallbacks(clockTick);
        if(pendingFileCallback!=null){pendingFileCallback.onReceiveValue(null);pendingFileCallback=null;}
        if(pendingWebPermissionRequest!=null){pendingWebPermissionRequest.deny();pendingWebPermissionRequest=null;pendingRuntimePermissions=null;}
        persistState();
        for(String id:sessions.keySet())discard(id);
        for(Tab t:tabs)if(t.view!=null){t.view.stopLoading();t.view.destroy();t.view=null;}
        if(isFinishing()&&vpnSource!=null)VpnTabs.release(vpnSource);
        if(textToSpeech!=null){textToSpeech.stop();textToSpeech.shutdown();textToSpeech=null;textToSpeechReady=false;}
        web=null;super.onDestroy();
    }
}

// Rebuild trigger: preserve the YouTube player-response diagnostic revision.
