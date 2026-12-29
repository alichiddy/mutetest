package a.br;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Device-local AES/GCM password storage. The Android Keystore key has no biometric gate. */
final class PasswordVault {
    private static final String PREFS = "ab_password_vault";
    private static final String DATA = "encrypted_entries";
    private static final String KEY_ALIAS = "ab_password_vault_key";
    private static final int GCM_TAG_BITS = 128;

    private PasswordVault() {}

    static synchronized JSONArray all(Context context) throws Exception {
        String encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA, null);
        if (encoded == null || encoded.isEmpty()) return new JSONArray();
        JSONObject box = new JSONObject(encoded);
        byte[] iv = Base64.decode(box.getString("iv"), Base64.NO_WRAP);
        byte[] cipherText = Base64.decode(box.getString("data"), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return new JSONArray(new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8));
    }

    static synchronized JSONArray forOrigin(Context context, String origin) throws Exception {
        JSONArray all = all(context), matches = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item != null && origin.equals(item.optString("origin"))) matches.put(item);
        }
        return matches;
    }

    static synchronized void put(Context context, String origin, String username, String password) throws Exception {
        if (origin == null || username == null || password == null)
            throw new IllegalArgumentException("Invalid credentials");
        Uri parsed = Uri.parse(origin);
        String scheme = parsed.getScheme();
        if (parsed.getHost() == null || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)))
            throw new IllegalArgumentException("Only HTTP or HTTPS website credentials can be saved");
        JSONArray all = all(context), next = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null) continue;
            if (origin.equals(item.optString("origin")) && username.equals(item.optString("username"))) {
                if (!replaced) {
                    JSONObject updated = new JSONObject();
                    updated.put("id", item.optString("id", UUID.randomUUID().toString()));
                    updated.put("origin", origin);
                    updated.put("username", username);
                    updated.put("password", password);
                    updated.put("updatedAt", System.currentTimeMillis());
                    next.put(updated);
                    replaced = true;
                }
            } else next.put(item);
        }
        if (!replaced) {
            JSONObject item = new JSONObject();
            item.put("id", UUID.randomUUID().toString());
            item.put("origin", origin);
            item.put("username", username);
            item.put("password", password);
            item.put("updatedAt", System.currentTimeMillis());
            next.put(item);
        }
        write(context, next);
    }

    static synchronized void delete(Context context, String id) throws Exception {
        JSONArray all = all(context), next = new JSONArray();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item != null && !id.equals(item.optString("id"))) next.put(item);
        }
        write(context, next);
    }

    static synchronized void replaceAll(Context context, JSONArray entries) throws Exception {
        JSONArray safe = new JSONArray();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            String origin = item.optString("origin", "");
            String username = item.optString("username", "");
            String password = item.optString("password", "");
            Uri parsed = Uri.parse(origin);
            String scheme = parsed.getScheme();
            if ((! "https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) || parsed.getHost() == null || password.isEmpty()) continue;
            JSONObject clean = new JSONObject();
            clean.put("id", item.optString("id", UUID.randomUUID().toString()));
            clean.put("origin", origin);
            clean.put("username", username);
            clean.put("password", password);
            clean.put("updatedAt", item.optLong("updatedAt", System.currentTimeMillis()));
            safe.put(clean);
        }
        write(context, safe);
    }

    private static void write(Context context, JSONArray entries) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getKey());
        byte[] encrypted = cipher.doFinal(entries.toString().getBytes(StandardCharsets.UTF_8));
        JSONObject box = new JSONObject();
        box.put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
        box.put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP));
        boolean ok = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(DATA, box.toString()).commit();
        if (!ok) throw new IllegalStateException("Could not save encrypted passwords");
    }

    private static SecretKey getKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .build());
        return generator.generateKey();
    }
}
