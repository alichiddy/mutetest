package a.b;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * Keeps the process alive and the CPU awake while downloads run (notification with the progress).
 * Dm starts it when the first download starts and stops it when nothing runs any more: nothing stays in memory when idle.
 */
public class DmService extends Service {
    static final int ID = 78;
    static volatile boolean up;
    private PowerManager.WakeLock wl;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        up = true;
    }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        try {
            Notification n = Dm.get(this).buildProgress();
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ID, n);
        } catch (Throwable e) { Dbg.d("dm service foreground failed: " + e); }
        try {
            if (wl == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "a.b:dm");
                wl.setReferenceCounted(false);
            }
            wl.acquire(6L * 60 * 60 * 1000);
        } catch (Throwable e) { Dbg.d("dm wake lock failed: " + e); }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        up = false;
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
