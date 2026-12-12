package a.b;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Saved cards, kept as ONE encrypted blob (AES-256-GCM). The key lives in the Android Keystore, so the file
 * is useless if it is copied off this phone. It has its own prefs file ("vault") and is deliberately NOT part of
 * the backup zip, Make APK, the readable backup or the bug report. Showing / using a card always asks for the
 * fingerprint or screen lock first (done by MainActivity).
 */
final class Vault {
    private Vault() { }

    static final class Card {
        String label = "", number = "", mm = "", yy = "", cvv = "";

        String last4() { return number.length() >= 4 ? number.substring(number.length() - 4) : number; }

        /** What the list shows (never the full number, never the CVV2). */
        String title() {
            return (label.isEmpty() ? "Card" : label) + "   \u2022\u2022\u2022\u2022 " + last4() + "   exp " + mm + "/" + yy;
        }
    }

    private static final String ALIAS = "ab_cards_v1";
    private static final String PREFS = "vault";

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

    // ---- encryption: blob = [iv length][iv][ciphertext + GCM tag] ----

    static byte[] seal(SecretKey k, byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, k);   // a fresh random IV is made every time
        byte[] iv = c.getIV();
        byte[] ct = c.doFinal(plain);
        byte[] out = new byte[1 + iv.length + ct.length];
        out[0] = (byte) iv.length;
        System.arraycopy(iv, 0, out, 1, iv.length);
        System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
        return out;
    }

    static byte[] open(SecretKey k, byte[] blob) throws Exception {
        int n = blob[0] & 0xFF;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, blob, 1, n));
        return c.doFinal(blob, 1 + n, blob.length - 1 - n);
    }

    static String encode(ArrayList<Card> cards, SecretKey k) throws Exception {
        JSONArray a = new JSONArray();
        for (Card x : cards) {
            a.put(new JSONObject().put("l", x.label).put("n", x.number).put("m", x.mm).put("y", x.yy).put("c", x.cvv));
        }
        return Base64.encodeToString(seal(k, a.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    static ArrayList<Card> decode(String b64, SecretKey k) throws Exception {
        ArrayList<Card> out = new ArrayList<>();
        if (b64 == null || b64.isEmpty()) return out;
        JSONArray a = new JSONArray(new String(open(k, Base64.decode(b64, Base64.NO_WRAP)), StandardCharsets.UTF_8));
        for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.getJSONObject(i);
            Card x = new Card();
            x.label = j.optString("l", "");
            x.number = j.optString("n", "");
            x.mm = j.optString("m", "");
            x.yy = j.optString("y", "");
            x.cvv = j.optString("c", "");
            out.add(x);
        }
        return out;
    }

    // ---- storage ----

    /** How many cards are saved (no decryption, so no fingerprint needed just to know). */
    static int count(Context c) { return prefs(c).getInt("n", 0); }

    /** The saved cards, or null if they cannot be read (the Keystore key is gone, e.g. the screen lock was removed). */
    static ArrayList<Card> load(Context c) {
        String b = prefs(c).getString("blob", "");
        if (b.isEmpty()) return new ArrayList<>();
        try {
            return decode(b, key());
        } catch (Throwable e) {
            Dbg.d("vault: cannot read saved cards (" + e.getClass().getSimpleName() + ")");   // never the content
            return null;
        }
    }

    static boolean save(Context c, ArrayList<Card> cards) {
        try {
            String blob = encode(cards, key());
            return prefs(c).edit().putString("blob", blob).putInt("n", cards.size()).commit();
        } catch (Throwable e) {
            Dbg.d("vault: cannot save (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    /** Erases every saved card and the Keystore key. */
    static void wipe(Context c) {
        prefs(c).edit().clear().commit();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        } catch (Throwable ignored) { }
    }

    // ---- what you type (Persian / Arabic digits are accepted) ----

    /** ASCII digits only; Persian and Arabic-Indic digits are converted, everything else is dropped. */
    static String digits(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') b.append(ch);
            else if (ch >= '\u06F0' && ch <= '\u06F9') b.append((char) ('0' + (ch - '\u06F0')));
            else if (ch >= '\u0660' && ch <= '\u0669') b.append((char) ('0' + (ch - '\u0660')));
        }
        return b.toString();
    }

    static boolean luhn(String n) {
        int sum = 0;
        boolean dbl = false;
        for (int i = n.length() - 1; i >= 0; i--) {
            int d = n.charAt(i) - '0';
            if (d < 0 || d > 9) return false;
            if (dbl) { d *= 2; if (d > 9) d -= 9; }
            sum += d;
            dbl = !dbl;
        }
        return n.length() > 0 && sum % 10 == 0;
    }

    /** Cleans the typed values in place (digits only, month 2 digits, year = last 2 digits). */
    static void tidy(Card x) {
        x.label = x.label == null ? "" : x.label.trim();
        x.number = digits(x.number);
        String m = digits(x.mm);
        x.mm = m.length() == 1 ? "0" + m : m;
        String y = digits(x.yy);
        x.yy = y.length() > 2 ? y.substring(y.length() - 2) : y;
        x.cvv = digits(x.cvv);
    }

    /** "" if the card is fine, otherwise what to correct. Call tidy() first. */
    static String problem(Card x) {
        if (x.number.length() < 12 || x.number.length() > 19) return "Card number: 12 to 19 digits.";
        if (!luhn(x.number)) return "Card number looks wrong. Check the digits.";
        int m = x.mm.isEmpty() ? 0 : Integer.parseInt(x.mm);
        if (m < 1 || m > 12) return "Expiry month must be 1 to 12.";
        if (x.yy.length() != 2) return "Expiry year: 2 digits (like 04).";
        if (x.cvv.length() < 3 || x.cvv.length() > 4) return "CVV2 must be 3 or 4 digits.";
        return "";
    }
}
