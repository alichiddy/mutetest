package a.br;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Creates Android home-screen shortcuts for manifest-enabled PWAs and ordinary sites. */
final class PwaInstaller {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private PwaInstaller() {}

    static void install(Activity activity, WebView web) {
        String current = web.getUrl();
        if (current == null || !(current.startsWith("https://") || current.startsWith("http://"))) {
            Toast.makeText(activity, "Open a website before installing it", Toast.LENGTH_LONG).show();
            return;
        }
        web.evaluateJavascript(
            "(function(){var m=document.querySelector('link[rel~=manifest]');" +
            "var i=document.querySelector('link[rel~=icon]');" +
            "return {url:location.href,title:document.title||location.hostname," +
            "manifest:m?new URL(m.href,location.href).href:''," +
            "icon:i?new URL(i.href,location.href).href:''};})()",
            value -> {
                try {
                    JSONObject page = new JSONObject(value);
                    String url = page.optString("url", current);
                    String title = page.optString("title", Uri.parse(url).getHost());
                    String manifestUrl = page.optString("manifest", "");
                    String iconUrl = page.optString("icon", "");
                    IO.execute(() -> prepareAndPin(activity, url, title, manifestUrl, iconUrl));
                } catch (Exception e) {
                    activity.runOnUiThread(() -> Toast.makeText(activity,
                        "Could not read this site's install information", Toast.LENGTH_LONG).show());
                }
            });
    }

    private static void prepareAndPin(Activity activity, String pageUrl, String pageTitle,
                                      String manifestUrl, String fallbackIconUrl) {
        String title = cleanTitle(pageTitle, Uri.parse(pageUrl).getHost());
        String iconUrl = fallbackIconUrl;
        boolean isPwa = !manifestUrl.isEmpty() && pageUrl.startsWith("https://");
        if (isPwa) {
            try {
                JSONObject manifest = readJson(manifestUrl);
                String name = manifest.optString("short_name",
                    manifest.optString("name", title));
                title = cleanTitle(name, title);
                String startUrl = manifest.optString("start_url", "");
                if (!startUrl.isEmpty()) {
                    try {
                        String candidate = new java.net.URI(manifestUrl).resolve(startUrl).toString();
                        Uri original = Uri.parse(pageUrl), start = Uri.parse(candidate);
                        if (original.getScheme() != null && original.getHost() != null &&
                            original.getScheme().equalsIgnoreCase(start.getScheme()) &&
                            original.getHost().equalsIgnoreCase(start.getHost())) pageUrl = candidate;
                    } catch (Exception ignored) { }
                }
                JSONArray icons = manifest.optJSONArray("icons");
                String chosen = chooseIcon(icons, manifestUrl);
                if (!chosen.isEmpty()) iconUrl = chosen;
            } catch (Exception ignored) {
                // A broken or inaccessible manifest should not prevent a normal site shortcut.
            }
        }

        Bitmap bitmap = downloadIcon(iconUrl);
        final String launchUrl = pageUrl;
        final String finalTitle = title;
        final Bitmap finalBitmap = bitmap;
        final boolean finalIsPwa = isPwa;
        activity.runOnUiThread(() -> pin(activity, launchUrl, finalTitle, finalBitmap, finalIsPwa));
    }

    private static JSONObject readJson(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "A-B-Browser-PWA-Installer");
        try (InputStream in = c.getInputStream()) {
            byte[] data = readLimited(in, 1024 * 1024);
            return new JSONObject(new String(data, java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readLimited(InputStream in, int limit) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0, n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) throw new java.io.IOException("Manifest too large");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String chooseIcon(JSONArray icons, String manifestUrl) {
        if (icons == null) return "";
        String best = "";
        int bestSize = -1;
        for (int i = 0; i < icons.length(); i++) {
            JSONObject item = icons.optJSONObject(i);
            if (item == null) continue;
            String src = item.optString("src", "");
            if (src.isEmpty()) continue;
            String purpose = item.optString("purpose", "any");
            if (purpose.contains("maskable") && !purpose.contains("any")) continue;
            String sizes = item.optString("sizes", "");
            int size = 0;
            for (String part : sizes.split(" ")) {
                try {
                    String[] xy = part.toLowerCase().split("x");
                    size = Math.max(size, Integer.parseInt(xy[0]));
                } catch (Exception ignored) {}
            }
            if (size > bestSize) {
                bestSize = size;
                try { best = new java.net.URI(manifestUrl).resolve(src).toString(); }
                catch (Exception ignored) { }
            }
        }
        return best;
    }

    private static Bitmap downloadIcon(String address) {
        if (address == null || address.isEmpty()) return null;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "A-B-Browser");
            if (c.getContentLength() > 2 * 1024 * 1024) return null;
            try (InputStream in = c.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void pin(Activity activity, String url, String title, Bitmap bitmap, boolean isPwa) {
        try {
            Intent launch = new Intent(activity, MainActivity.class);
            launch.setAction("a.br.OPEN_PWA_" + Integer.toHexString(url.hashCode()));
            launch.setData(Uri.parse(url));
            launch.putExtra("ab_pwa_standalone", true);
            launch.putExtra("ab_pwa_url", url);
            launch.putExtra("ab_pwa_title", title);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NEW_DOCUMENT |
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK);

            if (Build.VERSION.SDK_INT >= 26) {
                ShortcutManager manager = (ShortcutManager) activity.getSystemService(Context.SHORTCUT_SERVICE);
                if (manager == null || !manager.isRequestPinShortcutSupported()) {
                    Toast.makeText(activity, "Your launcher does not support home-screen shortcuts",
                        Toast.LENGTH_LONG).show();
                    return;
                }
                Icon icon = bitmap != null
                    ? Icon.createWithBitmap(bitmap)
                    : Icon.createWithResource(activity, android.R.drawable.sym_def_app_icon);
                String id = "site_" + Integer.toHexString(url.hashCode());
                ShortcutInfo shortcut = new ShortcutInfo.Builder(activity, id)
                    .setShortLabel(shortLabel(title))
                    .setLongLabel(title)
                    .setIcon(icon)
                    .setIntent(launch)
                    .build();
                boolean requested = manager.requestPinShortcut(shortcut, null);
                Toast.makeText(activity, requested
                    ? (isPwa ? "PWA install shortcut requested" : "Website shortcut requested")
                    : "Could not request installation", Toast.LENGTH_LONG).show();
            } else {
                Intent install = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
                install.putExtra(Intent.EXTRA_SHORTCUT_INTENT, launch);
                install.putExtra(Intent.EXTRA_SHORTCUT_NAME, title);
                install.putExtra(Intent.EXTRA_SHORTCUT_ICON,
                    bitmap != null ? bitmap : BitmapFactory.decodeResource(activity.getResources(),
                        android.R.drawable.sym_def_app_icon));
                activity.sendBroadcast(install);
                Toast.makeText(activity, "Website shortcut sent to launcher", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(activity, "Install failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static String shortLabel(String value) {
        if (value == null || value.trim().isEmpty()) return "Website";
        String s = value.trim();
        return s.length() > 25 ? s.substring(0, 25) : s;
    }

    private static String cleanTitle(String value, String fallback) {
        String s = value == null ? "" : value.replaceAll("[\\r\\n\\t]", " ").trim();
        if (s.isEmpty()) s = fallback == null ? "Website" : fallback;
        return s.length() > 80 ? s.substring(0, 80) : s;
    }
}
