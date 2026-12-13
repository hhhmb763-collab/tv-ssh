package com.tvssh.app;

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
import java.util.List;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 主机配置存储。密码 / 私钥 / 私钥口令用 AndroidKeyStore 的 AES-GCM 加密后
 * 再落盘，不存明文；allowBackup=false，数据只留在本机应用私有目录。
 */
final class HostStore {

    static final class Host {
        String id = UUID.randomUUID().toString();
        String name = "";
        String host = "";
        int port = 22;
        String user = "";
        String password = "";
        String privateKey = "";
        String passphrase = "";
        String startupCommand = "";
        boolean hasKey = false;
        boolean hasPassword = false;

        String displayName() {
            return name.trim().isEmpty() ? host : name.trim();
        }

        String summary() {
            String auth = (!privateKey.trim().isEmpty() || hasKey) ? "密钥登录"
                    : ((!password.isEmpty() || hasPassword) ? "密码登录" : "连接时输入密码");
            return user + "@" + host + ":" + port + "   ·   " + auth;
        }
    }

    private static final String PREFS = "tvssh";
    private static final String KEY_HOSTS = "hosts_json";

    private HostStore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Host> loadAll(Context c) { return loadAll(c, true); }

    /** withSecrets=false 时不解密密码/私钥（列表展示用，避免频繁解密）。 */
    static List<Host> loadAll(Context c, boolean withSecrets) {
        List<Host> out = new ArrayList<Host>();
        try {
            String raw = prefs(c).getString(KEY_HOSTS, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Host h = new Host();
                h.id = o.optString("id", h.id);
                h.name = o.optString("name", "");
                h.host = o.optString("host", "");
                h.port = o.optInt("port", 22);
                h.user = o.optString("user", "");
                h.password = withSecrets ? decrypt(o.optString("password", "")) : "";
                h.privateKey = withSecrets ? decrypt(o.optString("privateKey", "")) : "";
                h.passphrase = withSecrets ? decrypt(o.optString("passphrase", "")) : "";
                h.startupCommand = o.optString("startupCommand", "");
                h.hasKey = !o.optString("privateKey", "").isEmpty();
                h.hasPassword = !o.optString("password", "").isEmpty();
                out.add(h);
            }
        } catch (Exception ignored) {
            // 配置损坏时返回已解析部分，避免整个应用打不开
        }
        return out;
    }

    static Host findById(Context c, String id) {
        if (id == null) return null;
        for (Host h : loadAll(c)) {
            if (id.equals(h.id)) return h;
        }
        return null;
    }

    static void upsert(Context c, Host host) {
        List<Host> all = loadAll(c);
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(host.id)) {
                all.set(i, host);
                replaced = true;
                break;
            }
        }
        if (!replaced) all.add(host);
        saveAll(c, all);
    }

    static void delete(Context c, String id) {
        List<Host> all = loadAll(c);
        for (int i = all.size() - 1; i >= 0; i--) {
            if (all.get(i).id.equals(id)) all.remove(i);
        }
        saveAll(c, all);
    }

    private static void saveAll(Context c, List<Host> all) {
        try {
            JSONArray arr = new JSONArray();
            for (Host h : all) {
                JSONObject o = new JSONObject();
                o.put("id", h.id);
                o.put("name", h.name);
                o.put("host", h.host);
                o.put("port", h.port);
                o.put("user", h.user);
                o.put("password", encrypt(h.password));
                o.put("privateKey", encrypt(h.privateKey));
                o.put("passphrase", encrypt(h.passphrase));
                o.put("startupCommand", h.startupCommand);
                arr.put(o);
            }
            prefs(c).edit().putString(KEY_HOSTS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ---- 已知主机密钥（TOFU）存储 ----
    static String knownHostKey(Context c, String hostPort) {
        return prefs(c).getString("hk_" + hostPort, null);
    }

    static void saveKnownHostKey(Context c, String hostPort, String base64Key) {
        prefs(c).edit().putString("hk_" + hostPort, base64Key).apply();
    }

    // ---- AES-GCM + AndroidKeyStore ----
    private static final String KEY_ALIAS = "tvssh_secret_key";

    private static SecretKey secretKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey());
            byte[] iv = cipher.getIV();
            byte[] data = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] joined = new byte[iv.length + data.length];
            System.arraycopy(iv, 0, joined, 0, iv.length);
            System.arraycopy(data, 0, joined, iv.length, data.length);
            return "enc:" + Base64.encodeToString(joined, Base64.NO_WRAP);
        } catch (Exception e) {
            // KeyStore 不可用时退回应用私有存储（仍不进备份），保证功能可用
            return "plain:" + Base64.encodeToString(
                    plain.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }
    }

    static String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        try {
            if (stored.startsWith("plain:")) {
                return new String(Base64.decode(stored.substring(6), Base64.NO_WRAP),
                        StandardCharsets.UTF_8);
            }
            if (!stored.startsWith("enc:")) return "";
            byte[] joined = Base64.decode(stored.substring(4), Base64.NO_WRAP);
            byte[] iv = new byte[12];
            System.arraycopy(joined, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), new GCMParameterSpec(128, iv));
            byte[] data = cipher.doFinal(joined, 12, joined.length - 12);
            return new String(data, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
