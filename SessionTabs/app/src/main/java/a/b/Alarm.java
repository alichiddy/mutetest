package a.b;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

/**
 * The "Ring a loud alarm" block: the phone's alarm sound at full alarm volume (works in silent mode), vibration, and a notification
 * with a Stop button. It stops by itself after the seconds of the block. The alarm volume you had is put back when it stops.
 */
final class Alarm {
    private Alarm() { }

    static final int N_ID = 950;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static MediaPlayer mp;
    private static Runnable auto;
    private static int oldVol = -1;
    static volatile boolean ringing = false;

    static synchronized void ring(final Context c, String title, String text, int secs) {
        final Context app = c.getApplicationContext();
        stop(app);
        ringing = true;
        try {
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("ar_alarm") == null) {
                    NotificationChannel ch = new NotificationChannel("ar_alarm", "Automation alarm", NotificationManager.IMPORTANCE_HIGH);
                    ch.setSound(null, null);
                    ch.enableVibration(false);
                    nm.createNotificationChannel(ch);
                }
                PendingIntent stopPi = PendingIntent.getBroadcast(app, 81, new Intent(app, Stop.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                NotificationCompat.Builder b = new NotificationCompat.Builder(app, "ar_alarm")
                        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                        .setContentTitle(title).setContentText(text)
                        .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                        .setCategory(NotificationCompat.CATEGORY_ALARM)
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setContentIntent(Auto.showPi(app))
                        .setFullScreenIntent(Auto.showPi(app), true)
                        .setOngoing(true)
                        .addAction(0, "Stop alarm", stopPi);
                nm.notify(N_ID, b.build());
            }
        } catch (Throwable e) { Dbg.d("alarm: notification failed " + e); }
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                oldVol = am.getStreamVolume(AudioManager.STREAM_ALARM);
                am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
            }
            Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mp.setDataSource(app, u);
            mp.setLooping(true);
            mp.prepare();
            mp.start();
        } catch (Throwable e) { Dbg.d("alarm: sound failed " + e); }
        try {
            Vibrator v = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            long[] pat = {0, 700, 500};
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pat, 0));
                else v.vibrate(pat, 0);
            }
        } catch (Throwable e) { Dbg.d("alarm: vibration failed " + e); }
        auto = () -> stop(app);
        H.postDelayed(auto, Math.max(5, secs) * 1000L);
        Dbg.d("alarm: ringing for " + secs + " s: " + text.replace('\n', ' '));
    }

    static synchronized void stop(Context c) {
        if (auto != null) { H.removeCallbacks(auto); auto = null; }
        try { if (mp != null) { try { mp.stop(); } catch (Throwable ignored) { } mp.release(); } } catch (Throwable ignored) { }
        mp = null;
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        } catch (Throwable ignored) { }
        if (oldVol >= 0) {
            try {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0);
            } catch (Throwable ignored) { }
            oldVol = -1;
        }
        Auto.cancel(c, N_ID);
        ringing = false;
    }

    /** The "Stop alarm" button of the notification. */
    public static final class Stop extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            Dbg.init(c);
            Dbg.d("alarm: stopped by you");
            Alarm.stop(c.getApplicationContext());
        }
    }
}
