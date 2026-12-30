package a.br.helper;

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

public final class ProxyService extends Service {
    static final int VERSION = 1;
    static final int MSG_INFO = 1;
    static final int MSG_INFO_REPLY = 2;
    private static final int PORT = 0; // let Android assign an ephemeral loopback port
    private static final long LINGER_MS = 1000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Socks SOCKS = new Socks();
    private static final Runnable STOP = () -> SOCKS.stop();
    private Messenger messenger;

    @Override public void onCreate() {
        super.onCreate();
        MAIN.removeCallbacks(STOP);
    }

    @Override public IBinder onBind(Intent intent) {
        MAIN.removeCallbacks(STOP);
        if (messenger == null) messenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override public void handleMessage(Message m) {
                if (m.what != MSG_INFO || m.replyTo == null || !trusted(m.sendingUid)) return;
                int port = SOCKS.start(PORT);
                Message reply = Message.obtain(null, MSG_INFO_REPLY, port, vpnState());
                Bundle data = new Bundle();
                data.putInt("ver", VERSION);
                data.putLong("served", SOCKS.served());
                data.putInt("active", SOCKS.active());
                data.putString("err", SOCKS.lastError());
                data.putString("hosts", SOCKS.hostSummary());
                reply.setData(data);
                try { m.replyTo.send(reply); } catch (RemoteException ignored) { }
            }
        });
        return messenger.getBinder();
    }

    @Override public boolean onUnbind(Intent intent) {
        MAIN.removeCallbacks(STOP);
        MAIN.postDelayed(STOP, LINGER_MS);
        return true;
    }

    @Override public void onRebind(Intent intent) {
        MAIN.removeCallbacks(STOP);
        super.onRebind(intent);
    }

    @Override public void onDestroy() {
        MAIN.removeCallbacks(STOP);
        SOCKS.stop();
        super.onDestroy();
    }

    private boolean trusted(int uid) {
        try {
            return uid == Process.myUid() ||
                getPackageManager().checkSignatures(Process.myUid(), uid) == PackageManager.SIGNATURE_MATCH;
        } catch (Throwable ignored) { return false; }
    }

    private int vpnState() {
        try {
            ConnectivityManager cm = (ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return -1;
            Network network = cm.getActiveNetwork();
            NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
            if (caps == null) return -1;
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? 1 : 0;
        } catch (Throwable ignored) { return -1; }
    }
}
