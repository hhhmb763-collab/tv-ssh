package com.tvssh.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 电视发现与配对客户端：
 *  - UDP 广播发现局域网内的电视 SSH（电视端 8766 端口回复）
 *  - 首次配对需电视遥控器确认，确认后保存令牌，下次启动自动连接
 *  - 扫码配对：解析电视二维码 URL 直接保存令牌
 */
final class TvClient {

    static final class Tv {
        String id = "";
        String name = "电视 SSH";
        String ip = "";
        int httpPort = 8765;
        String token = "";
        String version = "";

        String baseUrl() { return "http://" + ip + ":" + httpPort; }
        String remoteUrl() { return baseUrl() + "/?t=" + token; }
        String summary() { return ip + ":" + httpPort; }
    }

    private static final String PREFS = "tvssh_remote";
    private static final int DISCOVERY_PORT = 8766;

    private TvClient() {}

    // ------------------------------------------------------------------ 已配对存储
    static Tv loadPaired(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String ip = p.getString("ip", "");
        String token = p.getString("token", "");
        if (ip.isEmpty() || token.isEmpty()) return null;
        Tv tv = new Tv();
        tv.id = p.getString("id", "");
        tv.name = p.getString("name", "电视 SSH");
        tv.ip = ip;
        tv.httpPort = p.getInt("httpPort", 8765);
        tv.token = token;
        return tv;
    }

    static void savePaired(Context c, Tv tv) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("id", tv.id)
                .putString("name", tv.name)
                .putString("ip", tv.ip)
                .putInt("httpPort", tv.httpPort)
                .putString("token", tv.token)
                .apply();
    }

    static void clearPaired(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove("id").remove("name").remove("ip")
                .remove("httpPort").remove("token")
                .apply();
    }

    static boolean autoConnectEnabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("autoConnect", true);
    }

    static void setAutoConnectEnabled(Context c, boolean enabled) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("autoConnect", enabled).apply();
    }

    // ------------------------------------------------------------------ UDP 发现
    /** 广播发现，阻塞约 timeoutMs，返回去重后的电视列表。需在子线程调用。 */
    static List<Tv> discover(Context context, int timeoutMs) {
        Map<String, Tv> found = new LinkedHashMap<String, Tv>();
        WifiManager.MulticastLock lock = null;
        DatagramSocket socket = null;
        try {
            WifiManager wifi = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                lock = wifi.createMulticastLock("tvssh-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(400);
            byte[] payload = "TVSSH_DISCOVER_V1".getBytes(StandardCharsets.UTF_8);

            List<InetAddress> targets = new ArrayList<InetAddress>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface ni : Collections.list(
                    NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress broadcast = ia.getBroadcast();
                    if (broadcast != null) targets.add(broadcast);
                }
            }
            for (InetAddress target : targets) {
                try {
                    socket.send(new DatagramPacket(payload, payload.length,
                            target, DISCOVERY_PORT));
                } catch (Exception ignored) {}
            }

            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                } catch (Exception timeout) {
                    continue;
                }
                try {
                    String text = new String(packet.getData(), 0, packet.getLength(),
                            StandardCharsets.UTF_8);
                    JSONObject o = new JSONObject(text);
                    if (!"tvssh".equals(o.optString("app"))) continue;
                    Tv tv = new Tv();
                    tv.id = o.optString("id", "");
                    tv.name = o.optString("name", "电视 SSH");
                    tv.ip = o.optString("ip", "");
                    if (tv.ip.isEmpty() && packet.getAddress() != null) {
                        tv.ip = packet.getAddress().getHostAddress();
                    }
                    tv.httpPort = o.optInt("httpPort", 8765);
                    tv.version = o.optString("version", "");
                    String key = tv.id.isEmpty() ? tv.ip : tv.id;
                    found.put(key, tv);
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            if (socket != null) socket.close();
            if (lock != null && lock.isHeld()) lock.release();
        }
        return new ArrayList<Tv>(found.values());
    }

    // ------------------------------------------------------------------ 配对 / 校验
    static final class PairResult {
        Tv tv;
        String error;
    }

    /** 向电视发起配对，阻塞等待电视遥控器确认（最长约 35 秒）。子线程调用。 */
    /** 本机设备 ID（信任设备识别用，首次生成后持久保存）。 */
    static String deviceId(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = p.getString("device_id", "");
        if (id.isEmpty()) {
            id = java.util.UUID.randomUUID().toString();
            p.edit().putString("device_id", id).apply();
        }
        return id;
    }

    static PairResult pair(Context context, Tv tv) {
        PairResult result = new PairResult();
        try {
            String device = Build.MANUFACTURER + " " + Build.MODEL;
            String body = "device=" + URLEncoder.encode(device, "UTF-8")
                    + "&deviceId=" + URLEncoder.encode(deviceId(context), "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    tv.baseUrl() + "/api/pair/request").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(35000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            OutputStream out = conn.getOutputStream();
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.close();
            int code = conn.getResponseCode();
            String text = readAll(code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream());
            JSONObject o = new JSONObject(text);
            if (code != 200 || !o.optBoolean("ok")) {
                result.error = o.optString("msg", "配对失败（" + code + "）");
                return result;
            }
            Tv paired = new Tv();
            paired.id = o.optString("id", tv.id);
            paired.name = o.optString("name", tv.name);
            paired.ip = o.optString("ip", tv.ip);
            if (paired.ip.isEmpty()) paired.ip = tv.ip;
            paired.httpPort = o.optInt("httpPort", tv.httpPort);
            paired.token = o.optString("token", "");
            if (paired.token.isEmpty()) {
                result.error = "电视未下发令牌，请升级电视端到 v1.3.0";
                return result;
            }
            result.tv = paired;
            return result;
        } catch (Exception e) {
            result.error = "连不上电视：" + e.getMessage();
            return result;
        }
    }

    /** 扫码配对后登记为信任设备，换取专属令牌。子线程调用，失败返回原 tv。 */
    static Tv registerTrust(Context context, Tv tv) {
        try {
            String device = Build.MANUFACTURER + " " + Build.MODEL;
            String body = "t=" + URLEncoder.encode(tv.token, "UTF-8")
                    + "&device=" + URLEncoder.encode(device, "UTF-8")
                    + "&deviceId=" + URLEncoder.encode(deviceId(context), "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    tv.baseUrl() + "/api/trust/register").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            OutputStream out = conn.getOutputStream();
            out.write(body.getBytes(StandardCharsets.UTF_8));
            out.close();
            if (conn.getResponseCode() != 200) return tv;
            JSONObject o = new JSONObject(readAll(conn.getInputStream()));
            String token = o.optString("token", "");
            if (!token.isEmpty()) tv.token = token;
            String id = o.optString("id", "");
            if (!id.isEmpty()) tv.id = id;
            String name = o.optString("name", "");
            if (!name.isEmpty()) tv.name = name;
        } catch (Exception ignored) {}
        return tv;
    }

    /** 校验已保存令牌是否仍有效，并刷新电视名称/身份。子线程调用。 */
    static boolean checkToken(Tv tv) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    tv.baseUrl() + "/api/state?t="
                            + URLEncoder.encode(tv.token, "UTF-8")).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            int code = conn.getResponseCode();
            if (code != 200) return false;
            JSONObject o = new JSONObject(readAll(conn.getInputStream()));
            String id = o.optString("tvId", "");
            String name = o.optString("tvName", "");
            if (!id.isEmpty()) tv.id = id;
            if (!name.isEmpty()) tv.name = name;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 解析电视二维码 URL：http://192.168.x.x:8765/?t=xxxx */
    static Tv parseQrUrl(String content) {
        try {
            URL url = new URL(content.trim());
            if (!"http".equals(url.getProtocol()) && !"https".equals(url.getProtocol())) {
                return null;
            }
            String query = url.getQuery() == null ? "" : url.getQuery();
            String token = null;
            for (String pair : query.split("&")) {
                int idx = pair.indexOf('=');
                if (idx > 0 && "t".equals(pair.substring(0, idx))) {
                    token = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
                }
            }
            if (token == null || token.isEmpty() || url.getHost().isEmpty()) return null;
            Tv tv = new Tv();
            tv.ip = url.getHost();
            tv.httpPort = url.getPort() > 0 ? url.getPort() : 8765;
            tv.token = token;
            tv.name = "电视 SSH";
            return tv;
        } catch (Exception e) {
            return null;
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "{}";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
        in.close();
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }
}
