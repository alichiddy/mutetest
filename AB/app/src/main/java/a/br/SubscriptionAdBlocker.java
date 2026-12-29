package a.br;

import android.content.Context;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import io.github.edsuns.adfilter.AdFilter;
import io.github.edsuns.adfilter.Filter;
import io.github.edsuns.adfilter.FilterViewModel;

/** App-wide ABP/AdGuard subscription engine shared by all browser tabs and profiles. */
public final class SubscriptionAdBlocker {
    private static volatile AdFilter engine;

    private SubscriptionAdBlocker() {}

    public static synchronized void initialize(Context context) {
        if (engine != null) return;
        engine = AdFilter.Companion.create(context.getApplicationContext());
        if (!engine.getHasInstallation()) {
            FilterViewModel vm = engine.getViewModel();
            addDefault(vm, "EasyList", "https://easylist.to/easylist/easylist.txt");
            addDefault(vm, "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt");
        }
    }

    private static void addDefault(FilterViewModel vm, String name, String url) {
        Filter filter = vm.addFilter(name, url);
        vm.download(filter.getId());
    }

    public static AdFilter get() { return engine; }

    public static void setupWebView(WebView view) {
        AdFilter current = engine;
        if (current == null || view == null) return;
        try { current.setupWebView(view); }
        catch (Throwable e) { Log.w("ABAdBlock", "WebView setup failed", e); }
    }

    public static void onPageStarted(WebView view, String url) {
        AdFilter current = engine;
        if (current == null || view == null || url == null) return;
        String scheme=android.net.Uri.parse(url).getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return;
        try { current.performScript(view, url); }
        catch (Throwable e) { Log.w("ABAdBlock", "Filter script failed", e); }
    }

    public static WebResourceResponse shouldIntercept(WebView view, WebResourceRequest request) {
        AdFilter current = engine;
        if (current == null || view == null || request == null) return null;
        try {
            return current.shouldIntercept(view, request).getResourceResponse();
        } catch (Throwable e) {
            Log.w("ABAdBlock", "Request matching failed", e);
            return null;
        }
    }
}
