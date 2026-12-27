package a.b.helper;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

/**
 * AB binds to this service while a "Local internet" session is open and sends MSG_INFO.
 * The helper then starts its small proxy and answers MSG_INFO_REPLY (arg1 = port, arg2 = VPN state, data = details).
 * When AB lets go, the proxy stops and this whole app exits, so it uses no memory while idle.
 */
public class ProxyService extends Service {
    static final int VERSION = 1;
    static final int WANT_PORT = 38517;
    static final int MSG_INFO = 1;
    static final int MSG_INFO_REPLY = 2;

    static final Socks SOCKS = new Socks();
    static volatile boolean running;

    private Messenger messenger;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (messenger == null) messenger = new Messenger(new Talk(this));
        return messenger.getBinder();
    }

    @Override
    public void onDestroy() {
        running = false;
        SOCKS.stop();
        super.onDestroy();
        if (!Info.open) Process.killProcess(Process.myPid());
    }

    /** 1 = this app's traffic goes through a VPN right now, 0 = it goes out directly, -1 = could not tell. */
    static int vpnState(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return -1;
            Network n = cm.getActiveNetwork();
            if (n == null) return -1;
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc == null) return -1;
            return nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? 1 : 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Only apps signed with the same key as this helper (AB) may talk to it. */
    static boolean trusted(Context c, int uid) {
        try {
            if (uid == Process.myUid()) return true;
            return c.getPackageManager().checkSignatures(Process.myUid(), uid) == PackageManager.SIGNATURE_MATCH;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class Talk extends Handler {
        private final Context app;

        Talk(Context c) {
            super(Looper.getMainLooper());
            app = c.getApplicationContext();
        }

        @Override
        public void handleMessage(Message m) {
            if (m.what != MSG_INFO || m.replyTo == null) return;
            if (!trusted(app, m.sendingUid)) return;
            int port = SOCKS.start(WANT_PORT);
            Message r = Message.obtain(null, MSG_INFO_REPLY, port, vpnState(app));
            Bundle b = new Bundle();
            b.putInt("ver", VERSION);
            b.putLong("served", SOCKS.served());
            b.putInt("active", SOCKS.active());
            b.putString("err", SOCKS.lastError());
            r.setData(b);
            try {
                m.replyTo.send(r);
            } catch (RemoteException ignored) {
            }
        }
    }
}
