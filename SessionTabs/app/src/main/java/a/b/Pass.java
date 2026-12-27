package a.b;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Saved website passwords. Same idea as Vault (cards): ONE encrypted blob (AES-256-GCM), key in the Android Keystore,
 * its own prefs file ("pass"). Showing / filling always asks for the fingerprint / screen lock first (MainActivity).
 *
 * Nothing here is forced on you: the fingerprint / screen lock for showing and filling is a switch (lockOn), and a backup
 * can be a PLAIN readable CSV (like other browsers) or, if you want, an encrypted file (.abpw) with a BACKUP PASSWORD
 * you choose (PBKDF2-SHA256, 200000 rounds, then AES-256-GCM). The blob itself is useless off this phone (the key stays
 * in the Keystore), which is why backups are separate files. Passwords are never in the bug report or the log.
 */
final class Pass {
    private Pass() { }

    static final class Entry {
        String id = "", host = "", url = "", user = "", pass = "";
        long t;   // last changed

        String title() { return host + (user.isEmpty() ? "" : "\n" + user); }
    }

    static final class Data {
        final ArrayList<Entry> list = new ArrayList<>();
        final ArrayList<String> never = new ArrayList<>();   // sites you said "never save" for
    }

    private static final String ALIAS = "ab_pass_v1";
    private static final String PREFS = "pass";
    private static final byte[] MAGIC = {'A', 'B', 'P', 'W', '1'};
    private static final int ROUNDS = 200000;
    static final String EXT = ".abpw";

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            g.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    // ---- JSON <-> Data ----

    static String toJson(Data d) throws Exception {
        JSONArray a = new JSONArray();
        for (Entry e : d.list) {
            a.put(new JSONObject().put("i", e.id).put("h", e.host).put("u", e.url).put("n", e.user).put("p", e.pass).put("t", e.t));
        }
        JSONArray x = new JSONArray();
        for (String h : d.never) x.put(h);
        return new JSONObject().put("v", 1).put("e", a).put("x", x).toString();
    }

    static Data fromJson(String s) throws Exception {
        Data d = new Data();
        JSONObject o = new JSONObject(s);
        JSONArray a = o.optJSONArray("e");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.getJSONObject(i);
            Entry e = new Entry();
            e.id = j.optString("i", "");
            e.host = hostKey(j.optString("h", ""));
            e.url = j.optString("u", "");
            e.user = j.optString("n", "");
            e.pass = j.optString("p", "");
            e.t = j.optLong("t", 0);
            if (e.id.isEmpty()) e.id = newId();
            if (!e.host.isEmpty() && !e.pass.isEmpty()) d.list.add(e);
        }
        JSONArray x = o.optJSONArray("x");
        if (x != null) for (int i = 0; i < x.length(); i++) {
            String h = hostKey(x.optString(i, ""));
            if (!h.isEmpty() && !d.never.contains(h)) d.never.add(h);
        }
        return d;
    }

    static String newId() {
        return Long.toHexString(System.nanoTime()) + Integer.toHexString(new SecureRandom().nextInt());
    }

    // ---- storage on this phone ----

    /** How many passwords are saved (no decryption, so no fingerprint needed just to know). */
    static int count(Context c) { return prefs(c).getInt("n", 0); }

    /** Switch: offer to save passwords when you log in (default ON). */
    static boolean offer(Context c) { return prefs(c).getBoolean("offer", true); }

    static void setOffer(Context c, boolean on) { prefs(c).edit().putBoolean("offer", on).commit(); }

    /** Switch: ask for the fingerprint / screen lock before showing or filling passwords (default ON; it is only asked if the phone has a lock). */
    static boolean lockOn(Context c) { return prefs(c).getBoolean("lock", true); }

    static void setLock(Context c, boolean on) { prefs(c).edit().putBoolean("lock", on).commit(); }

    /** Switch: Make APK / full backups carry the saved passwords (default ON). Encrypted if a backup password is set, otherwise plain CSV. */
    static boolean inZip(Context c) { return prefs(c).getBoolean("zip", true); }

    static void setInZip(Context c, boolean on) { prefs(c).edit().putBoolean("zip", on).commit(); }

    /** The saved passwords, or null if they cannot be read (the Keystore key is gone, e.g. the screen lock was removed). */
    static Data load(Context c) {
        String b = prefs(c).getString("blob", "");
        if (b.isEmpty()) return new Data();
        try {
            byte[] plain = Vault.open(key(), Base64.decode(b, Base64.NO_WRAP));
            return fromJson(new String(plain, StandardCharsets.UTF_8));
        } catch (Throwable e) {
            Dbg.d("pass: cannot read saved passwords (" + e.getClass().getSimpleName() + ")");   // never the content
            return null;
        }
    }

    static boolean save(Context c, Data d) {
        try {
            String blob = Base64.encodeToString(Vault.seal(key(), toJson(d).getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            return prefs(c).edit().putString("blob", blob).putInt("n", d.list.size()).commit();
        } catch (Throwable e) {
            Dbg.d("pass: cannot save (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /** Erases every saved password, the backup password and the Keystore key. */
    static void wipe(Context c) {
        boolean offer = offer(c), lock = lockOn(c), zip = inZip(c);
        prefs(c).edit().clear().putBoolean("offer", offer).putBoolean("lock", lock).putBoolean("zip", zip).commit();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Throwable ignored) { }
    }

    // ---- finding entries ----

    /** "https://www.Example.com:8080/a?b" -> "example.com". Also what you type when you add one by hand. */
    static String hostKey(String s) {
        if (s == null) return "";
        s = s.trim().toLowerCase(Locale.ROOT);
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int e = s.length();
        for (char ch : new char[]{'/', '?', '#'}) {
            int k = s.indexOf(ch);
            if (k >= 0 && k < e) e = k;
        }
        s = s.substring(0, e);
        int at = s.lastIndexOf('@');
        if (at >= 0) s = s.substring(at + 1);
        int c = s.indexOf(':');
        if (c >= 0) s = s.substring(0, c);
        if (s.startsWith("www.")) s = s.substring(4);
        return s;
    }

    static ArrayList<Entry> forHost(Data d, String host) {
        ArrayList<Entry> out = new ArrayList<>();
        String h = hostKey(host);
        if (h.isEmpty()) return out;
        for (Entry e : d.list) if (e.host.equals(h)) out.add(e);
        return out;
    }

    static Entry find(Data d, String host, String user) {
        String h = hostKey(host);
        for (Entry e : d.list) if (e.host.equals(h) && e.user.equals(user)) return e;
        return null;
    }

    /** Alphabetical by site, then user. */
    static void sort(Data d) {
        java.util.Collections.sort(d.list, (a, b) -> {
            int r = a.host.compareTo(b.host);
            return r != 0 ? r : a.user.compareToIgnoreCase(b.user);
        });
    }

    /** Adds what is new in {@code from}; a password that differs is replaced only if the imported one is newer. Returns how many changed. */
    static int merge(Data into, Data from) {
        int changed = 0;
        for (Entry e : from.list) {
            Entry x = find(into, e.host, e.user);
            if (x == null) {
                Entry n = new Entry();
                n.id = e.id.isEmpty() ? newId() : e.id;
                n.host = e.host; n.url = e.url; n.user = e.user; n.pass = e.pass; n.t = e.t;
                into.list.add(n);
                changed++;
            } else if (!x.pass.equals(e.pass) && e.t > x.t) {
                x.pass = e.pass; x.t = e.t;
                if (!e.url.isEmpty()) x.url = e.url;
                changed++;
            }
        }
        for (String h : from.never) if (!into.never.contains(h)) into.never.add(h);
        return changed;
    }

    // ---- backup file (.abpw): MAGIC | rounds (4) | salt (16) | [iv length][iv][ciphertext + tag] ----

    private static SecretKey fromPassword(char[] pw, byte[] salt, int rounds) throws Exception {
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] k = f.generateSecret(new PBEKeySpec(pw, salt, rounds, 256)).getEncoded();
        return new SecretKeySpec(k, "AES");
    }

    static byte[] exportBytes(Data d, String password) throws Exception {
        SecureRandom r = new SecureRandom();
        byte[] salt = new byte[16], iv = new byte[12];
        r.nextBytes(salt);
        r.nextBytes(iv);
        SecretKey k = fromPassword(password.toCharArray(), salt, ROUNDS);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(toJson(d).getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(MAGIC);
        o.write(new byte[]{(byte) (ROUNDS >>> 24), (byte) (ROUNDS >>> 16), (byte) (ROUNDS >>> 8), (byte) ROUNDS});
        o.write(salt);
        o.write(iv.length);
        o.write(iv);
        o.write(ct);
        return o.toByteArray();
    }

    /** Throws "not a backup" for a foreign file, and a crypto exception for a wrong password. */
    static Data importBytes(byte[] b, String password) throws Exception {
        if (b == null || b.length < MAGIC.length + 4 + 16 + 1 + 12 + 16) throw new IllegalArgumentException("This is not a password backup file.");
        for (int i = 0; i < MAGIC.length; i++) if (b[i] != MAGIC[i]) throw new IllegalArgumentException("This is not a password backup file.");
        int p = MAGIC.length;
        int rounds = ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
        p += 4;
        if (rounds < 10000 || rounds > 5000000) throw new IllegalArgumentException("This is not a password backup file.");
        byte[] salt = java.util.Arrays.copyOfRange(b, p, p + 16);
        p += 16;
        byte[] rest = java.util.Arrays.copyOfRange(b, p, b.length);
        byte[] plain = Vault.open(fromPassword(password.toCharArray(), salt, rounds), rest);
        return fromJson(new String(plain, StandardCharsets.UTF_8));
    }

    // ---- the backup password (kept on this phone, encrypted by the Keystore, so backups can include the passwords by themselves) ----

    static boolean hasBackupPw(Context c) { return !prefs(c).getString("bkpw", "").isEmpty(); }

    static boolean setBackupPw(Context c, String pw) {
        try {
            String blob = Base64.encodeToString(Vault.seal(key(), pw.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            return prefs(c).edit().putString("bkpw", blob).commit();
        } catch (Throwable e) {
            Dbg.d("pass: cannot keep the backup password (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    static String getBackupPw(Context c) {
        String b = prefs(c).getString("bkpw", "");
        if (b.isEmpty()) return null;
        try {
            return new String(Vault.open(key(), Base64.decode(b, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Throwable e) { return null; }
    }

    static void clearBackupPw(Context c) { prefs(c).edit().remove("bkpw").commit(); }

    /** Name of the passwords entry inside Make APK / full backups: passwords.abpw (encrypted) or passwords.csv (plain), or null for none. */
    static String zipName(Context c) {
        if (!inZip(c) || count(c) == 0) return null;
        if (hasBackupPw(c)) return getBackupPw(c) == null ? null : "passwords.abpw";   // never silently downgrade to plain
        return "passwords.csv";
    }

    /** For Backup.buildZip: the bytes of that entry (null = none). */
    static byte[] backupBytes(Context c) {
        try {
            String n = zipName(c);
            if (n == null) return null;
            Data d = load(c);
            if (d == null || d.list.isEmpty()) return null;
            if (n.endsWith(".abpw")) return exportBytes(d, getBackupPw(c));
            return toCsv(d).getBytes(StandardCharsets.UTF_8);
        } catch (Throwable e) {
            Dbg.d("pass: backup file failed (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    // ---- plain backup (CSV, readable by anyone who opens it) ----

    static String toCsv(Data d) {
        ArrayList<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"name", "url", "username", "password", "note"});
        for (Entry e : d.list) rows.add(new String[]{e.host, e.url.isEmpty() ? "https://" + e.host : e.url, e.user, e.pass, ""});
        return PassCsv.write(rows);
    }

    /** True for an encrypted .abpw file (needs the backup password); false for plain CSV / JSON. */
    static boolean isEncrypted(byte[] b) {
        if (b == null || b.length < MAGIC.length) return false;
        for (int i = 0; i < MAGIC.length; i++) if (b[i] != MAGIC[i]) return false;
        return true;
    }

    /** Reads a plain file: CSV from this app or another browser (Chrome, Via ...: columns found by their names), or this app's JSON. */
    static Data fromPlain(byte[] b) throws Exception {
        String s = new String(b, StandardCharsets.UTF_8);
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        if (s.trim().startsWith("{")) return fromJson(s.trim());
        java.util.List<String[]> rows = PassCsv.read(s);
        if (rows.isEmpty()) throw new IllegalArgumentException("The file is empty.");
        int iUrl = 0, iUser = 2, iPass = 3, iName = 1, start = 0;
        String[] h = rows.get(0);
        boolean header = false;
        for (String x : h) if (x.toLowerCase(Locale.ROOT).contains("pass")) header = true;
        if (header) {
            start = 1;
            iUrl = iUser = iPass = iName = -1;
            for (int i = 0; i < h.length; i++) {
                String x = h[i].trim().toLowerCase(Locale.ROOT);
                if (iPass < 0 && x.contains("pass")) iPass = i;
                else if (iUser < 0 && (x.contains("user") || x.contains("login") || x.contains("mail"))) iUser = i;
                else if (iUrl < 0 && (x.contains("url") || x.contains("site") || x.contains("origin") || x.contains("host") || x.contains("web"))) iUrl = i;
                else if (iName < 0 && (x.contains("name") || x.contains("title"))) iName = i;
            }
            if (iPass < 0) throw new IllegalArgumentException("No password column found in this file.");
        } else {
            iName = 0; iUrl = 1; iUser = 2; iPass = 3;   // like Chrome: name,url,username,password
            if (h.length < 4) { iUrl = 0; iUser = 1; iPass = 2; iName = -1; }
        }
        Data d = new Data();
        for (int r = start; r < rows.size(); r++) {
            String[] x = rows.get(r);
            String pass = iPass < x.length ? x[iPass] : "";
            String host = hostKey(iUrl >= 0 && iUrl < x.length ? x[iUrl] : "");
            if (host.isEmpty() && iName >= 0 && iName < x.length) host = hostKey(x[iName]);
            if (pass.isEmpty() || host.isEmpty()) continue;
            Entry e = new Entry();
            e.id = newId();
            e.host = host;
            e.url = "https://" + host;
            e.user = iUser >= 0 && iUser < x.length ? x[iUser].trim() : "";
            e.pass = pass;
            e.t = 0;   // a plain file has no dates: it never replaces a different password that is already saved
            if (find(d, host, e.user) == null) d.list.add(e);
        }
        if (d.list.isEmpty()) throw new IllegalArgumentException("No passwords found in this file.");
        return d;
    }

    /** A restored zip leaves its passwords file here until you type the backup password (app start asks). */
    static File pendingFile(Context c) { return new File(c.getFilesDir(), "restore_passwords.abpw"); }

    /** Same for a plain passwords.csv (restored without asking anything). */
    static File pendingCsv(Context c) { return new File(c.getFilesDir(), "restore_passwords.csv"); }

    // ---- the scripts that run inside pages (assets) ----

    private static String capJs, fillJs;

    private static String asset(Context c, String name) throws Exception {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8).trim();
        }
    }

    /** Watches login forms in the top page. */
    static synchronized String captureJs(Context c) {
        if (capJs == null) {
            try { capJs = asset(c, "pass.js"); } catch (Throwable e) { Dbg.d("pass: pass.js missing"); capJs = ""; }
        }
        return capJs;
    }

    /** Script: put this login into the login box of the open page (values travel as JSON, never glued into code, never logged). */
    static synchronized String fillScript(Context c, Entry e) throws Exception {
        if (fillJs == null) fillJs = asset(c, "passfill.js");
        JSONObject p = new JSONObject().put("user", e.user).put("pass", e.pass);
        return "(" + fillJs + ")(" + p + ")";
    }
}
