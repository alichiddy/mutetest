package a.b.helper;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A small SOCKS5 proxy: CONNECT only, no password, listens on 127.0.0.1 only.
 * The site names are looked up HERE (so with the DNS of the normal internet, not the VPN's) and the connections
 * are made from this app, which the VPN app has been told to leave alone. Plain Java, no Android classes.
 */
final class Socks {
    /** When one side of a connection has finished, the other side may stay open this long (seconds), then both are closed. */
    static volatile int lingerSec = 60;

    private ServerSocket server;
    private ExecutorService pool;
    private volatile ScheduledExecutorService sched;
    private final AtomicLong served = new AtomicLong();
    private final AtomicInteger active = new AtomicInteger();
    private volatile String err = "";
    private final Set<Socket> live = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    /** One connection of the browser and its connection to the site. */
    private final class Conn {
        final Socket c;
        volatile Socket r;
        final AtomicInteger left = new AtomicInteger(2);
        final AtomicBoolean done = new AtomicBoolean(false);
        volatile ScheduledFuture<?> lingerTask;
        Conn(Socket c) { this.c = c; }

        /** One side has finished: close everything after a while if the other side does not finish too. */
        void linger() {
            ScheduledExecutorService s = sched;
            if (s == null || done.get()) return;
            try {
                lingerTask = s.schedule(new Runnable() { public void run() { close(); } }, lingerSec, TimeUnit.SECONDS);
            } catch (RejectedExecutionException ignored) { }
        }

        /** Ends both sides, once. */
        void close() {
            if (!done.compareAndSet(false, true)) return;
            ScheduledFuture<?> f = lingerTask;
            if (f != null) f.cancel(false);
            Socket s = r;
            shut(c);
            if (s != null) shut(s);
            active.decrementAndGet();
        }
    }

    private void shut(Socket s) {
        live.remove(s);
        try { s.close(); } catch (IOException ignored) { }
    }

    /** Starts listening (once). Tries wantPort first, then any free port. Returns the port, or 0 if it could not listen. */
    synchronized int start(int wantPort) {
        if (server != null && !server.isClosed()) return server.getLocalPort();
        try {
            InetAddress lo = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
            ServerSocket s = new ServerSocket();
            s.setReuseAddress(true);
            try {
                s.bind(new InetSocketAddress(lo, wantPort), 128);
            } catch (IOException busy) {
                try { s.close(); } catch (IOException ignored) { }
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(lo, 0), 128);
            }
            server = s;
            pool = Executors.newCachedThreadPool();
            sched = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread th = new Thread(r, "socks-linger");
                th.setDaemon(true);
                return th;
            });
            final ServerSocket ss = s;
            Thread t = new Thread(() -> acceptLoop(ss), "socks-accept");
            t.setDaemon(true);
            t.start();
            return s.getLocalPort();
        } catch (IOException e) {
            err = "listen: " + e.getMessage();
            return 0;
        }
    }

    synchronized void stop() {
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        server = null;
        for (Socket s : live.toArray(new Socket[0])) shut(s);
        if (pool != null) pool.shutdownNow();
        pool = null;
        if (sched != null) sched.shutdownNow();
        sched = null;
    }

    long served() { return served.get(); }
    int active() { return active.get(); }
    String lastError() { return err; }

    private void acceptLoop(ServerSocket ss) {
        while (!ss.isClosed()) {
            try {
                final Socket c = ss.accept();
                live.add(c);
                pool.execute(() -> serve(c));
            } catch (Throwable e) {
                if (ss.isClosed()) break;
                try { Thread.sleep(50); } catch (InterruptedException ie) { break; }   // never spin
            }
        }
    }

    private void serve(Socket c) {
        final Conn k = new Conn(c);
        active.incrementAndGet();
        boolean piping = false;
        try {
            c.setTcpNoDelay(true);
            c.setSoTimeout(20000);                      // the hello must come quickly
            InputStream in = c.getInputStream();
            OutputStream out = c.getOutputStream();
            if (rd(in) != 5) return;                    // not SOCKS5
            int nm = rd(in);
            boolean noAuth = false;
            for (int i = 0; i < nm; i++) if (rd(in) == 0) noAuth = true;
            if (!noAuth) { out.write(new byte[]{5, (byte) 0xFF}); out.flush(); return; }
            out.write(new byte[]{5, 0});
            out.flush();
            if (rd(in) != 5) return;
            int cmd = rd(in);
            rd(in);                                     // reserved
            int atyp = rd(in);
            String host = null;
            InetAddress[] to = null;
            if (atyp == 1) to = new InetAddress[]{InetAddress.getByAddress(rdn(in, 4))};
            else if (atyp == 4) to = new InetAddress[]{InetAddress.getByAddress(rdn(in, 16))};
            else if (atyp == 3) host = new String(rdn(in, rd(in)), "ISO-8859-1");
            else { reply(out, 8); return; }
            int hi = rd(in);
            int lo = rd(in);
            int port = (hi << 8) | lo;
            if (cmd != 1) { reply(out, 7); return; }
            if (to == null) {
                try {
                    to = InetAddress.getAllByName(host);
                } catch (UnknownHostException e) {
                    err = "name not found: " + host;
                    reply(out, 4);
                    return;
                }
            }
            String label = host != null ? host : to[0].getHostAddress();
            IOException last = null;
            Socket r = null;
            for (InetAddress a : to) {
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress(a, port), 10000);
                    r = s;
                    break;
                } catch (IOException e) {
                    last = e;
                    try { s.close(); } catch (IOException ignored) { }
                }
            }
            if (r == null) {
                err = "no connection to " + label + ":" + port + " (" + (last == null ? "?" : last.getClass().getSimpleName()) + ")";
                reply(out, last instanceof ConnectException ? 5 : last instanceof SocketTimeoutException ? 6 : 1);
                return;
            }
            r.setTcpNoDelay(true);
            r.setKeepAlive(true);
            live.add(r);
            k.r = r;
            reply(out, 0);
            c.setSoTimeout(0);
            served.incrementAndGet();
            piping = true;
            final InputStream cin = in;
            final OutputStream rout = r.getOutputStream();
            final InputStream rin = r.getInputStream();
            final Socket rr = r;
            pool.execute(() -> pump(cin, rout, rr, k));          // browser -> site
            pump(rin, out, c, k);                                // site -> browser (this thread)
        } catch (Throwable e) {
            if (!(e instanceof EOFException) && !(e instanceof SocketTimeoutException) && !(e instanceof java.net.SocketException)) {
                err = "connection: " + e.getClass().getSimpleName();
            }
        } finally {
            if (!piping) k.close();
        }
    }

    /** Copies bytes until the end of this direction, then tells the other side (half close); both ends are closed when both directions are over. */
    private void pump(InputStream in, OutputStream out, Socket to, Conn k) {
        byte[] buf = new byte[16384];
        try {
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
            try { to.shutdownOutput(); } catch (IOException ignored) { }
        } catch (IOException e) {
            k.close();                                  // a reset or an error: end both at once
            return;
        }
        if (k.left.decrementAndGet() == 0) k.close();
        else k.linger();                                // the other direction may stay open only for a while
    }

    private static int rd(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static byte[] rdn(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new EOFException();
            got += r;
        }
        return b;
    }

    private static void reply(OutputStream out, int code) throws IOException {
        out.write(new byte[]{5, (byte) code, 0, 1, 0, 0, 0, 0, 0, 0});
        out.flush();
    }
}
