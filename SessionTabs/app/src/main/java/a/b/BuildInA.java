package a.b;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.util.Locale;

/**
 * "Build in A": hands a finished zip to Ali's app A (package a.a). A then does what its own GitHub build does for a zip row of its
 * GitHub build settings: the zip goes up to its place on GitHub (release and workflow by the zip's name), the build starts and is watched.
 * A answers with its own toast and notification. Used by the Download Manager (a button on every finished zip and an entry in its menu).
 * The zip that is built is the one named here, not the newest file that starts alike.
 */
final class BuildInA {
    static final String PKG = "a.a";
    private static final String COMPONENT = "a.a.share.BuildZipActivity";
    private static final String ACTION = "a.a.action.BUILD_ZIP";

    private BuildInA() { }

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Only zips can be built. */
    static boolean canBuild(String fileName) {
        return fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    /** The path of a finished file in Downloads: what A needs to find it. */
    static String pathOf(Context c, String saved, String name) {
        try {
            if (saved != null && saved.startsWith("content:")) {
                try (Cursor q = c.getContentResolver().query(Uri.parse(saved), new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
                    if (q != null && q.moveToFirst()) {
                        String p = q.getString(0);
                        if (p != null && !p.isEmpty()) return p;
                    }
                }
            } else if (saved != null && !saved.isEmpty()) {
                return saved;
            }
        } catch (Throwable ignored) { }
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name).getAbsolutePath();
    }

    /** Sends the zip to A. Returns what to tell the user; "" when A took it (A says the rest itself). */
    static String start(Context c, Uri uri, String name, String path) {
        if (!installed(c)) return "A is not installed on this phone.";
        try {
            Intent i = new Intent(ACTION).setComponent(new ComponentName(PKG, COMPONENT));
            if (uri != null) i.setData(uri);
            i.putExtra("name", name).putExtra("path", path).putExtra("from", "AR");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            Dbg.d("dm: build in A asked for " + name);
            return "";
        } catch (Throwable e) {
            Dbg.d("dm: build in A failed " + e);
            return "A could not be started. Update A: it needs the Build in A entry.";
        }
    }
}
