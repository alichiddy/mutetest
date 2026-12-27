package a.b;

import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;

import rikka.shizuku.Shizuku;

/** Runs shell commands (uid 2000) through Shizuku. */
final class Sh {
    private Sh() { }

    static boolean running() {
        try { return Shizuku.pingBinder(); } catch (Throwable e) { return false; }
    }

    static boolean granted() {
        try {
            return running() && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) { return false; }
    }

    /** The Shizuku binder arrives a moment after our process starts: wait for it. */
    static boolean waitReady(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (granted()) return true;
            try { Thread.sleep(200); } catch (InterruptedException e) { break; }
        }
        return granted();
    }

    static void request(int code) {
        try { Shizuku.requestPermission(code); } catch (Throwable e) { Dbg.d("shizuku request failed: " + e); }
    }

    /** Blocking. Call from a background thread. Returns trimmed output (or "ERR ..."). */
    static String run(String cmd) {
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process p = (Process) m.invoke(null, new Object[]{ new String[]{"sh", "-c", cmd}, null, null });
            String out = read(p.getInputStream());
            String err = read(p.getErrorStream());
            p.waitFor();
            String r = (out + " " + err).trim();
            return r.length() > 200 ? r.substring(0, 200) : r;
        } catch (Throwable e) { return "ERR " + e; }
    }


    /** Blocking. Like run(), but keeps up to maxBytes of output (the error text is merged in). */
    static String runFull(String cmd, int maxBytes) {
        try {
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            Process p = (Process) m.invoke(null, new Object[]{ new String[]{"sh", "-c", "(" + cmd + ") 2>&1"}, null, null });
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            InputStream in = p.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            boolean cut = false;
            while ((n = in.read(buf)) > 0) {
                if (b.size() + n > maxBytes) { b.write(buf, 0, maxBytes - b.size()); cut = true; break; }
                b.write(buf, 0, n);
            }
            if (cut) p.destroy(); else p.waitFor();
            return b.toString("UTF-8");
        } catch (Throwable e) { return "ERR " + e; }
    }

    /** Phone numbers, e-mails and codes are hidden before a report leaves the phone. */
    static String redact(String s) {
        s = s.replaceAll("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", "<email>");
        s = s.replaceAll("\\+\\d[\\d ()-]{7,}\\d", "<phone>");
        s = s.replaceAll("(?<![0-9a-fA-Fx])\\d{8,}(?![0-9a-fA-F])", "<num>");
        s = s.replaceAll("(?i)(otp\\D{0,14}|G-)\\d{4,8}", "$1<digits>");
        return s;
    }

    private static boolean priorityWE(String line) {
        String[] f = line.trim().split("\\s+", 6);
        return f.length >= 6 && (f[4].equals("W") || f[4].equals("E") || f[4].equals("F"));
    }

    /** Does this logcat line say something about Google Play services, SMS, the SIM, or a crash? */
    private static boolean wanted(String line) {
        String x = line.toLowerCase(Locale.US);
        if (x.contains("fatal exception") || x.contains("androidruntime")) return true;
        boolean gms = x.contains("gms") || x.contains("com.google");
        if (gms && x.contains("start u0")) return true;   // which Google screen was started, from which app, with which flags
        boolean sms = x.contains("sms") || x.contains("pnv") || x.contains("phonenumber") || x.contains("phone number")
                || x.contains("carrier") || x.contains("telephony") || x.contains("verification");
        boolean bad = x.contains("exception") || x.contains("denied") || x.contains("fail") || x.contains("error")
                || x.contains("blocked") || x.contains("timeout") || x.contains("not allowed") || x.contains("permission");
        if (sms && (gms || bad)) return true;
        return gms && bad && priorityWE(line);
    }

    private static void section(StringBuilder sb, String title, String cmd, int maxLines) {
        sb.append("---- ").append(title).append(" ----\n");
        String out = runFull(cmd, 400000).trim();
        if (out.isEmpty()) { sb.append("(nothing)\n"); return; }
        String[] ls = out.split("\n");
        int from = Math.max(0, ls.length - maxLines);
        for (int i = from; i < ls.length; i++) {
            String l = ls[i].trim();
            if (l.length() > 240) l = l.substring(0, 240) + "...";
            sb.append(redact(l)).append('\n');
        }
    }

    /**
     * Blocking (background thread). What Android itself knows about Google Play services, SMS and the SIM:
     * permissions, app-ops, SIM state, and the filtered system log. Nothing is kept: it only builds text.
     */
    static String deepReport() {
        StringBuilder sb = new StringBuilder("\n==== SHIZUKU REPORT (Google Play services, SMS, SIM) ====\n");
        section(sb, "SIM / network / vivo", "getprop | grep -E 'gsm\\.sim\\.state|gsm\\.operator\\.(alpha|numeric|iso-country|isroaming)"
                + "|gsm\\.network\\.type|gsm\\.current\\.phone-type|ro\\.vivo\\.os\\.version'", 20);
        section(sb, "default SMS app, mobile data, airplane", "echo sms_app=$(settings get secure sms_default_application)"
                + "; echo mobile_data=$(settings get global mobile_data); echo airplane=$(settings get global airplane_mode_on)", 6);
        section(sb, "Google Play services: version and SMS / phone permissions", "dumpsys package com.google.android.gms | grep -E "
                + "'versionName=|android\\.permission\\.(SEND_SMS|READ_SMS|RECEIVE_SMS|READ_PHONE_STATE|READ_PHONE_NUMBERS|CALL_PHONE).*granted'", 20);
        section(sb, "Google Play services: app-ops (ignore / deny = blocked)", "cmd appops get com.google.android.gms | grep -i -E "
                + "'SMS|PHONE|NUMBER|TELEPHONY|BACKGROUND'", 30);
        section(sb, "Google Play services: standby bucket", "am get-standby-bucket com.google.android.gms", 3);
        section(sb, "call / data state", "dumpsys telephony.registry | grep -E 'mCallState=|mDataConnectionState='", 6);

        sb.append("---- system log: Google Play services / SMS / SIM / crashes (last 100 matches) ----\n");
        String all = runFull("logcat -d -v threadtime -b main,system,crash -t 40000", 8 * 1024 * 1024);
        String[] ls = all.split("\n");
        ArrayList<String> hit = new ArrayList<>();
        for (String l : ls) if (wanted(l)) hit.add(l);
        if (ls.length > 1) {
            String a = ls[0].length() > 18 ? ls[0].substring(0, 18) : ls[0];
            String z = ls[ls.length - 1].length() > 18 ? ls[ls.length - 1].substring(0, 18) : ls[ls.length - 1];
            sb.append("log covers ").append(a).append(" -> ").append(z).append(", ").append(ls.length)
                    .append(" lines, ").append(hit.size()).append(" matched\n");
        }
        int from = Math.max(0, hit.size() - 100);
        for (int i = from; i < hit.size(); i++) {
            String l = hit.get(i).trim();
            if (l.length() > 240) l = l.substring(0, 240) + "...";
            sb.append(redact(l)).append('\n');
        }
        return sb.toString();
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }
}
