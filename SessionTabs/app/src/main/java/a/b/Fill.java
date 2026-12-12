package a.b;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the scripts that fill a payment page (assets/cardfill.js) and finds a one-time code in copied text.
 * The values travel as JSON inside the call, never glued into code, and are never written to the log.
 */
final class Fill {
    private Fill() { }

    private static String js;

    private static synchronized String js(Context c) throws Exception {
        if (js == null) {
            try (InputStream in = c.getAssets().open("cardfill.js")) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                js = new String(bo.toByteArray(), StandardCharsets.UTF_8).trim();
            }
        }
        return js;
    }

    /** Script: put this card into the card fields of the open page (the CAPTCHA box is only brought into view). */
    static String cardScript(Context c, Vault.Card k) throws Exception {
        JSONObject p = new JSONObject();
        p.put("mode", "card").put("number", k.number).put("mm", k.mm).put("yy", k.yy).put("cvv", k.cvv);
        return "(" + js(c) + ")(" + p + ")";
    }

    /** Script: put this one-time code into the code box of the open page. */
    static String otpScript(Context c, String code) throws Exception {
        JSONObject p = new JSONObject();
        p.put("mode", "otp").put("code", code);
        return "(" + js(c) + ")(" + p + ")";
    }

    /** Persian and Arabic-Indic digits -> ASCII digits, everything else unchanged. */
    static String asciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '\u06F0' && ch <= '\u06F9') b.append((char) ('0' + (ch - '\u06F0')));
            else if (ch >= '\u0660' && ch <= '\u0669') b.append((char) ('0' + (ch - '\u0660')));
            else b.append(ch);
        }
        return b.toString();
    }

    // words that usually sit right before the code in a bank message: otp, code, password, pin, and in Persian
    // "ramz" (password), "pooya" (dynamic), "kod" (code), "password" (loan word)
    private static final Pattern AFTER_WORD = Pattern.compile(
            "(?:otp|code|password|pass|pin|\u0631\u0645\u0632|\u067E\u0648\u06CC\u0627|\u06A9\u062F|\u067E\u0633\u0648\u0631\u062F)[^0-9]{0,25}([0-9]{4,8})(?![0-9])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // any separate run of 4+ digits (amounts written like 1,250,000 are not counted; they are broken up by the commas)
    private static final Pattern RUN = Pattern.compile("(?<![0-9,.])([0-9]{4,})(?![0-9,.])");

    /**
     * The one-time code inside copied text, or "" if it cannot be told for sure.
     * Accepts just the digits ("482915"), or a whole bank message: the number after "code" / "password" / "dynamic" words
     * wins; otherwise the message must hold exactly ONE separate number of 4+ digits and it must be 5-8 digits long.
     * If the message also has an amount or a reference number, it is not guessed: "" (copy just the code then).
     */
    static String code(String text) {
        if (text == null) return "";
        String t = asciiDigits(text).trim();
        if (t.matches("[0-9]{4,8}")) return t;
        Matcher m = AFTER_WORD.matcher(t);
        if (m.find()) return m.group(1);
        Matcher n = RUN.matcher(t);
        String found = "";
        int count = 0;
        while (n.find()) { count++; found = n.group(1); }
        return count == 1 && found.length() >= 5 && found.length() <= 8 ? found : "";
    }
}
