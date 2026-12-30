package a.br.helper;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Minimal loopback SOCKS5 CONNECT proxy. Outbound sockets use the helper app's network. */
final class Socks {
    private volatile ServerSocket server;
    private volatile ExecutorService workers;
    private final Set<Socket> live = java.util.Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
    private final AtomicLong served = new AtomicLong();
    private final AtomicInteger active = new AtomicInteger();
    private final ConcurrentHashMap<String, AtomicLong> hostCounts = new ConcurrentHashMap<>();
    private volatile String error = "";

    synchronized int start(int wantedPort) {
        if (server != null && !server.isClosed()) return server.getLocalPort();
        try {
            InetAddress loopback = InetAddress.getByAddress(new byte[]{127,0,0,1});
            ServerSocket s = new ServerSocket();
            s.setReuseAddress(true);
            try {
                s.bind(new InetSocketAddress(loopback, wantedPort), 64);
            } catch (IOException occupied) {
                try { s.close(); } catch (IOException ignored) { }
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(loopback, 0), 64);
            }
            final ServerSocket listening = s;
            server = listening;
            workers = Executors.newCachedThreadPool();
            Thread accept = new Thread(() -> acceptLoop(listening), "ab-helper-accept");
            accept.setDaemon(true);
            accept.start();
            error = "";
            return listening.getLocalPort();
        } catch (IOException e) {
            error = "Could not open local proxy port: " + e.getMessage();
            stop();
            return 0;
        }
    }

    synchronized void stop() {
        ServerSocket s = server;
        server = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
        for (Socket socket : live.toArray(new Socket[0])) close(socket);
        ExecutorService pool = workers;
        workers = null;
        if (pool != null) pool.shutdownNow();
    }

    long served() { return served.get(); }
    int active() { return active.get(); }
    String lastError() { return error; }
    String hostSummary() {
        java.util.ArrayList<String> rows = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, AtomicLong> e : hostCounts.entrySet())
            rows.add(e.getKey() + "=" + e.getValue().get());
        java.util.Collections.sort(rows);
        if (rows.size() > 40) rows = new java.util.ArrayList<>(rows.subList(0, 40));
        return rows.toString();
    }

    private void acceptLoop(ServerSocket s) {
        while (!s.isClosed()) {
            try {
                Socket client = s.accept();
                client.setTcpNoDelay(true);
                live.add(client);
                ExecutorService pool = workers;
                if (pool == null) { close(client); break; }
                pool.execute(() -> serve(client));
            } catch (IOException e) {
                if (!s.isClosed()) error = "Proxy accept failed: " + e.getMessage();
                break;
            }
        }
    }

    private void serve(Socket client) {
        active.incrementAndGet();
        Socket remote = null;
        try {
            client.setSoTimeout(20000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            if (read(in) != 5) return;
            int count = read(in);
            boolean noAuth = false;
            for (int i=0;i<count;i++) if (read(in) == 0) noAuth = true;
            if (!noAuth) { out.write(new byte[]{5,(byte)255}); out.flush(); return; }
            out.write(new byte[]{5,0}); out.flush();
            if (read(in) != 5) return;
            int command = read(in);
            read(in);
            int type = read(in);
            String host;
            if (type == 1) host = InetAddress.getByAddress(readN(in,4)).getHostAddress();
            else if (type == 4) host = InetAddress.getByAddress(readN(in,16)).getHostAddress();
            else if (type == 3) host = new String(readN(in,read(in)), java.nio.charset.StandardCharsets.ISO_8859_1);
            else { reply(out,8); return; }
            int port = (read(in) << 8) | read(in);
            if (command != 1 || port <= 0) { reply(out,7); return; }
            if (host != null && host.length() <= 253) {
                hostCounts.computeIfAbsent(host.toLowerCase(java.util.Locale.ROOT), k -> new AtomicLong()).incrementAndGet();
            }
            InetAddress[] addresses;
            try { addresses = InetAddress.getAllByName(host); }
            catch (UnknownHostException e) { reply(out,4); return; }
            IOException last = null;
            for (InetAddress address : addresses) {
                Socket candidate = new Socket();
                try {
                    candidate.connect(new InetSocketAddress(address,port),12000);
                    remote = candidate;
                    break;
                } catch (IOException e) {
                    last = e;
                    try { candidate.close(); } catch (IOException ignored) { }
                }
            }
            if (remote == null) {
                error = "Connect failed for " + host + ":" + port +
                    (last == null ? "" : " (" + last.getClass().getSimpleName() + ")");
                reply(out,5);
                return;
            }
            remote.setTcpNoDelay(true);
            remote.setKeepAlive(true);
            live.add(remote);
            reply(out,0);
            client.setSoTimeout(0);
            served.incrementAndGet();
            Socket peer = remote;
            Thread upstream = new Thread(() -> pipe(client, peer), "ab-helper-up");
            upstream.setDaemon(true);
            upstream.start();
            pipe(peer, client);
            return;
        } catch (Throwable e) {
            if (!(e instanceof EOFException) && !(e instanceof java.net.SocketException))
                error = "SOCKS connection failed: " + e.getClass().getSimpleName();
        } finally {
            if (remote != null) close(remote);
            close(client);
            active.decrementAndGet();
        }
    }

    private void pipe(Socket from, Socket to) {
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) {
                out.write(buffer,0,n);
                out.flush();
            }
        } catch (IOException ignored) {
        } finally {
            close(from);
            close(to);
        }
    }

    private void close(Socket s) {
        live.remove(s);
        try { s.close(); } catch (IOException ignored) { }
    }

    private static int read(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static byte[] readN(InputStream in,int length) throws IOException {
        byte[] out = new byte[length];
        int offset=0;
        while (offset<length) {
            int n=in.read(out,offset,length-offset);
            if(n<0) throw new EOFException();
            offset+=n;
        }
        return out;
    }

    private static void reply(OutputStream out,int code) throws IOException {
        out.write(new byte[]{5,(byte)code,0,1,0,0,0,0,0,0});
        out.flush();
    }
}
