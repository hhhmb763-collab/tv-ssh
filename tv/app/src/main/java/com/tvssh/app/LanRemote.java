package com.tvssh.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 局域网手机遥控：电视端内嵌一个极简 HTTP 服务（纯 Java ServerSocket，无依赖）。
 * 电视显示二维码，手机扫码打开网页（无需装 App），即可：
 *  - 实时同步看到电视终端输出（网页轮询 /api/state，电视 buffer 为准）
 *  - 用手机键盘发命令 / 快捷键到 SSH 会话
 *  - 在手机上添加主机、点主机让电视连接（电视不用打字母）
 * 安全：URL 带随机令牌，所有接口校验令牌；仅局域网可达；可随时换链接作废旧码。
 */
final class LanRemote {

    /** 原始终端流（带 ANSI 颜色/控制序列）的一段，供网页 xterm.js 渲染。 */
    static final class RawChunk {
        final String data;
        final long endOffset;
        final boolean reset;
        RawChunk(String data, long endOffset, boolean reset) {
            this.data = data;
            this.endOffset = endOffset;
            this.reset = reset;
        }
    }

    interface TerminalBridge {
        String terminalText();
        long terminalVersion();
        String statusText();
        String hostName();
        boolean isConnected();
        void sendFromRemote(String data);
        void toggleConnect();
        void closeTerminal();
        /** 阻塞等待 since 之后的新原始输出（最多 timeoutMs），无新数据返回 null。 */
        RawChunk readRaw(long since, long timeoutMs);
        void resizePty(int cols, int rows);
        int ptyCols();
    }

    interface ConnectHandler {
        void onConnectRequest(String hostId);
    }

    private static final int BASE_PORT = 8765;

    private static Context appContext;
    private static ServerSocket serverSocket;
    private static ExecutorService pool;
    private static volatile int port = -1;
    private static volatile String token = "";
    private static volatile TerminalBridge bridge;
    private static volatile ConnectHandler connectHandler;
    private static volatile Runnable hostsChangedHandler;
    private static byte[] fontCache;
    private static volatile Activity foregroundActivity;
    private static boolean lifecycleRegistered = false;
    private static DatagramSocket discoverySocket;
    private static final AtomicBoolean pairPending = new AtomicBoolean(false);
    static final int DISCOVERY_PORT = 8766;

    private LanRemote() {}

    // ------------------------------------------------------------------ 生命周期
    static synchronized void start(Context context) {
        appContext = context.getApplicationContext();
        registerLifecycle(context);
        if (serverSocket != null && !serverSocket.isClosed()) return;
        if (token.isEmpty()) token = newToken();
        for (int p = BASE_PORT; p < BASE_PORT + 10; p++) {
            try {
                serverSocket = new ServerSocket(p, 50, InetAddress.getByName("0.0.0.0"));
                port = p;
                break;
            } catch (Exception ignored) {
                serverSocket = null;
            }
        }
        if (serverSocket == null) {
            port = -1;
            return;
        }
        pool = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "tvssh-lan");
                t.setDaemon(true);
                return t;
            }
        });
        final ServerSocket ss = serverSocket;
        new Thread(new Runnable() {
            @Override public void run() {
                while (!ss.isClosed()) {
                    try {
                        final Socket socket = ss.accept();
                        pool.execute(new Runnable() {
                            @Override public void run() { handle(socket); }
                        });
                    } catch (Exception e) {
                        if (ss.isClosed()) break;
                    }
                }
            }
        }, "tvssh-lan-accept").start();
        startDiscovery();
    }

    private static void registerLifecycle(Context context) {
        if (lifecycleRegistered) return;
        lifecycleRegistered = true;
        Application app = (Application) context.getApplicationContext();
        app.registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityResumed(Activity a) {
                        foregroundActivity = a;
                    }
                    @Override public void onActivityPaused(Activity a) {
                        if (foregroundActivity == a) foregroundActivity = null;
                    }
                    @Override public void onActivityCreated(Activity a, Bundle b) {}
                    @Override public void onActivityStarted(Activity a) {}
                    @Override public void onActivityStopped(Activity a) {}
                    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                    @Override public void onActivityDestroyed(Activity a) {
                        if (foregroundActivity == a) foregroundActivity = null;
                    }
                });
        if (context instanceof Activity) foregroundActivity = (Activity) context;
    }

    static String tvId() {
        SharedPreferences prefs = appContext.getSharedPreferences(
                "tvssh", Context.MODE_PRIVATE);
        String id = prefs.getString("tv_id", null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString("tv_id", id).apply();
        }
        return id;
    }

    private static String appVersion() {
        try {
            return appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0).versionName;
        } catch (Exception e) { return ""; }
    }

    static String tvName() {
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        return model.isEmpty() ? "电视 SSH" : "电视 SSH · " + model;
    }

    /** UDP 广播发现：手机 APP 启动时广播，电视回复自己的地址（不含令牌）。 */
    private static void startDiscovery() {
        if (discoverySocket != null && !discoverySocket.isClosed()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    DatagramSocket socket = new DatagramSocket(DISCOVERY_PORT);
                    socket.setBroadcast(true);
                    discoverySocket = socket;
                    byte[] buf = new byte[512];
                    while (!socket.isClosed()) {
                        DatagramPacket packet = new DatagramPacket(buf, buf.length);
                        socket.receive(packet);
                        String msg = new String(packet.getData(), 0, packet.getLength(),
                                StandardCharsets.UTF_8);
                        if (!msg.startsWith("TVSSH_DISCOVER")) continue;
                        String ip = lanIp();
                        String reply = "{\"app\":\"tvssh\""
                                + ",\"id\":" + json(tvId())
                                + ",\"name\":" + json(tvName())
                                + ",\"ip\":" + json(ip == null ? "" : ip)
                                + ",\"httpPort\":" + port
                                + ",\"version\":" + json(appVersion()) + "}";
                        byte[] data = reply.getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(data, data.length,
                                packet.getAddress(), packet.getPort()));
                    }
                } catch (Exception ignored) {
                    // 端口被占等情况下发现不可用，扫码网页仍可使用
                }
            }
        }, "tvssh-discovery").start();
    }

    static synchronized void stop() {
        try { if (discoverySocket != null) discoverySocket.close(); } catch (Exception ignored) {}
        discoverySocket = null;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null;
        port = -1;
        if (pool != null) pool.shutdownNow();
        pool = null;
    }

    static boolean isRunning() {
        return serverSocket != null && !serverSocket.isClosed() && port > 0;
    }

    static void setBridge(TerminalBridge b) { bridge = b; }
    static void clearBridge(TerminalBridge b) { if (bridge == b) bridge = null; }
    static void setConnectHandler(ConnectHandler h) { connectHandler = h; }
    static void setHostsChangedHandler(Runnable r) { hostsChangedHandler = r; }

    static String regenerateToken() {
        token = newToken();
        return token;
    }

    private static String newToken() {
        byte[] bytes = new byte[9];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

    static String lanIp() {
        String best = null;
        int bestScore = -1;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    int score = 0;
                    if (addr.isSiteLocalAddress()) score += 10;
                    if (name.startsWith("wlan")) score += 5;
                    else if (name.startsWith("eth") || name.startsWith("en")) score += 4;
                    if (ip.startsWith("192.168.")) score += 3;
                    else if (ip.startsWith("10.")) score += 2;
                    if (score > bestScore) {
                        bestScore = score;
                        best = ip;
                    }
                }
            }
        } catch (Exception ignored) {}
        return best;
    }

    static String url() {
        String ip = lanIp();
        if (ip == null || port < 0) return null;
        return "http://" + ip + ":" + port + "/?t=" + token;
    }


    // ------------------------------------------------------------------ 信任设备
    static final class TrustedDevice {
        String id = "", name = "", token = "", ip = "";
        long time = 0;
    }

    private static synchronized java.util.List<TrustedDevice> loadTrusted() {
        java.util.List<TrustedDevice> out = new ArrayList<TrustedDevice>();
        try {
            String raw = appContext.getSharedPreferences("tvssh", Context.MODE_PRIVATE)
                    .getString("trusted_json", "[]");
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                TrustedDevice d = new TrustedDevice();
                d.id = o.optString("id", "");
                d.name = o.optString("name", "");
                d.token = o.optString("token", "");
                d.ip = o.optString("ip", "");
                d.time = o.optLong("time", 0);
                if (!d.id.isEmpty() && !d.token.isEmpty()) out.add(d);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static synchronized void saveTrusted(java.util.List<TrustedDevice> list) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (TrustedDevice d : list) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", d.id); o.put("name", d.name);
                o.put("token", d.token); o.put("ip", d.ip); o.put("time", d.time);
                arr.put(o);
            }
            appContext.getSharedPreferences("tvssh", Context.MODE_PRIVATE).edit()
                    .putString("trusted_json", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    static int trustedCount() {
        return appContext == null ? 0 : loadTrusted().size();
    }

    private static TrustedDevice findTrusted(String deviceId) {
        if (deviceId == null || deviceId.isEmpty()) return null;
        for (TrustedDevice d : loadTrusted()) {
            if (d.id.equals(deviceId)) return d;
        }
        return null;
    }

    private static boolean isValidToken(String t) {
        if (t == null || t.isEmpty()) return false;
        if (!token.isEmpty() && token.equals(t)) return true;
        for (TrustedDevice d : loadTrusted()) {
            if (d.token.equals(t)) return true;
        }
        return false;
    }

    /** 信任设备管理弹窗：查看列表、取消信任（立即失效该设备令牌）。 */
    static void showTrustedDialog(final Activity activity) {
        start(activity);
        final java.util.List<TrustedDevice> list = loadTrusted();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(activity, 32), Ui.dp(activity, 16),
                Ui.dp(activity, 32), Ui.dp(activity, 16));
        if (list.isEmpty()) {
            box.addView(Ui.text(activity,
                    "暂无信任设备。\n手机首次连接时在电视上选「允许并信任」，"
                            + "之后该手机连接不再需要确认。",
                    17, Ui.MUTED, false));
        }
        final AlertDialog[] ref = new AlertDialog[1];
        for (final TrustedDevice d : list) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            String when = d.time > 0 ? new java.text.SimpleDateFormat("MM-dd HH:mm",
                    java.util.Locale.CHINA).format(new java.util.Date(d.time)) : "";
            TextView label = Ui.text(activity,
                    (d.name.isEmpty() ? "手机" : d.name)
                            + (d.ip.isEmpty() ? "" : " · " + d.ip)
                            + (when.isEmpty() ? "" : " · " + when),
                    18, Ui.TEXT, false);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            android.widget.Button revoke = Ui.outlinedButton(activity, "取消信任");
            revoke.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    java.util.List<TrustedDevice> cur = loadTrusted();
                    for (int i = cur.size() - 1; i >= 0; i--) {
                        if (cur.get(i).id.equals(d.id)) cur.remove(i);
                    }
                    saveTrusted(cur);
                    if (ref[0] != null) ref[0].dismiss();
                    showTrustedDialog(activity);
                }
            });
            row.addView(revoke);
            box.addView(row, Ui.lpMargins(activity,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0, 10, 0, 0));
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(box);
        ref[0] = Ui.showBlur(new AlertDialog.Builder(activity)
                .setTitle("信任设备（" + list.size() + "）")
                .setView(scroll)
                .setPositiveButton("关闭", null));
    }

    // ------------------------------------------------------------------ 二维码弹窗
    static void showQrDialog(final Activity activity) {
        start(activity);
        final String u = url();
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(activity, 32), Ui.dp(activity, 16),
                Ui.dp(activity, 32), Ui.dp(activity, 8));

        final ImageView qr = new ImageView(activity);
        int qrSize = Ui.dp(activity, 300);
        box.addView(qr, new LinearLayout.LayoutParams(qrSize, qrSize));

        final TextView urlView = Ui.text(activity, "", 17, Ui.PRIMARY, false);
        urlView.setTypeface(Typeface.MONOSPACE);
        urlView.setGravity(Gravity.CENTER);
        urlView.setTextIsSelectable(true);
        box.addView(urlView, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 14, 0, 0));

        TextView hint = Ui.text(activity,
                "手机和电视连同一个 Wi-Fi / 局域网，扫码打开网页即可用手机键盘发命令，\n"
                        + "终端输出和电视实时同步；也能在手机上添加主机、点选连接。\n"
                        + "链接带令牌，别发给别人；怀疑泄露就点「换个链接」作废旧码。",
                15, Ui.MUTED, false);
        hint.setGravity(Gravity.CENTER);
        box.addView(hint, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 12, 0, 0));

        if (u == null) {
            qr.setVisibility(View.GONE);
            urlView.setText(isRunning()
                    ? "没检测到局域网 IP：请先让电视连上 Wi-Fi 或网线，再打开这里。"
                    : "局域网服务启动失败：端口被占用，重启应用再试。");
        } else {
            qr.setImageBitmap(qrBitmap(u, 720));
            urlView.setText(u);
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("手机扫码连接电视")
                .setView(box)
                .setPositiveButton("换个链接", null)
                .setNegativeButton("关闭", null)
                .create();
        dialog.show(); Ui.blurDialog(dialog);
        // 「换个链接」不关闭弹窗，直接刷新二维码
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        regenerateToken();
                        String nu = url();
                        if (nu != null) {
                            qr.setVisibility(View.VISIBLE);
                            qr.setImageBitmap(qrBitmap(nu, 720));
                            urlView.setText(nu);
                        }
                    }
                });
    }

    private static Bitmap qrBitmap(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<EncodeHintType, Object>();
            hints.put(EncodeHintType.MARGIN, 2);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            BitMatrix matrix = new MultiFormatWriter()
                    .encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    bmp.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ HTTP 处理
    private static void handle(Socket socket) {
        try {
            socket.setSoTimeout(10000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            String headerText = readHeaders(in);
            if (headerText == null) { socket.close(); return; }
            String[] lines = headerText.split("\r\n");
            String[] requestLine = lines[0].split(" ");
            if (requestLine.length < 2) { socket.close(); return; }
            String method = requestLine[0];
            String target = requestLine[1];

            Map<String, String> headers = new HashMap<String, String>();
            for (int i = 1; i < lines.length; i++) {
                int idx = lines[i].indexOf(':');
                if (idx > 0) {
                    headers.put(lines[i].substring(0, idx).trim().toLowerCase(),
                            lines[i].substring(idx + 1).trim());
                }
            }
            int contentLength = 0;
            try {
                contentLength = Integer.parseInt(
                        headers.containsKey("content-length") ? headers.get("content-length") : "0");
            } catch (Exception ignored) {}
            if (contentLength < 0 || contentLength > 1024 * 1024) contentLength = 0;
            byte[] body = readFully(in, contentLength);

            String path = target;
            Map<String, String> params = new HashMap<String, String>();
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                parseForm(target.substring(q + 1), params);
            }
            if ("POST".equals(method) && body.length > 0) {
                parseForm(new String(body, StandardCharsets.UTF_8), params);
            }

            if ("POST".equals(method) && "/api/pair/request".equals(path)) {
                handlePairRequest(out, params, socket);
                socket.close();
                return;
            }

            String reqToken = params.get("t");
            if (reqToken == null) reqToken = headers.get("x-tvssh-token");
            if (!isValidToken(reqToken)) {
                respond(out, 403, "text/plain; charset=utf-8",
                        "链接已失效，请在电视上重新扫码。".getBytes(StandardCharsets.UTF_8));
                socket.close();
                return;
            }

            if ("GET".equals(method) && "/".equals(path)) {
                String html = readAssetText("remote.html").replace("__TOKEN__", reqToken);
                respond(out, 200, "text/html; charset=utf-8",
                        html.getBytes(StandardCharsets.UTF_8));
            } else if ("GET".equals(method) && "/font.ttf".equals(path)) {
                respond(out, 200, "font/ttf", fontBytes());
            } else if ("GET".equals(method) && path.startsWith("/assets/")) {
                String name = path.substring("/assets/".length());
                if (name.equals("xterm.js") || name.equals("addon-fit.js")) {
                    respond(out, 200, "application/javascript; charset=utf-8",
                            readAssetBytes(name));
                } else if (name.equals("xterm.css")) {
                    respond(out, 200, "text/css; charset=utf-8", readAssetBytes(name));
                } else {
                    respond(out, 404, "text/plain; charset=utf-8",
                            "not found".getBytes(StandardCharsets.UTF_8));
                }
            } else if ("GET".equals(method) && "/api/stream".equals(path)) {
                streamRaw(out, params, headers);
            } else if ("GET".equals(method) && "/api/state".equals(path)) {
                respond(out, 200, "application/json; charset=utf-8",
                        stateJson().getBytes(StandardCharsets.UTF_8));
            } else if ("POST".equals(method) && "/api/trust/register".equals(path)) {
                // 已通过扫码令牌认证的手机登记为信任设备，下发专属令牌
                String deviceId = trim(params.get("deviceId"));
                String device = trim(params.get("device")).isEmpty()
                        ? "手机" : trim(params.get("device"));
                String fromIp = socket.getInetAddress() == null ? ""
                        : socket.getInetAddress().getHostAddress();
                if (deviceId.isEmpty()) {
                    respondJson(out, 400, false, "缺少设备 ID，请升级手机端");
                } else {
                    TrustedDevice exist = findTrusted(deviceId);
                    if (exist != null) {
                        respondPairOk(out, exist.token, true);
                    } else {
                        TrustedDevice d = new TrustedDevice();
                        d.id = deviceId;
                        d.name = device;
                        d.token = newToken() + newToken();
                        d.ip = fromIp;
                        d.time = System.currentTimeMillis();
                        java.util.List<TrustedDevice> list = loadTrusted();
                        list.add(d);
                        saveTrusted(list);
                        respondPairOk(out, d.token, true);
                    }
                }
            } else if ("POST".equals(method) && "/api/send".equals(path)) {
                TerminalBridge b = bridge;
                String data = params.get("data");
                if (b == null) {
                    respondJson(out, 409, false, "电视还没打开终端，先在电视或本页点一台主机连接");
                } else if (data == null || data.length() > 10000) {
                    respondJson(out, 400, false, "数据无效");
                } else {
                    b.sendFromRemote(data);
                    respondJson(out, 200, true, "ok");
                }
            } else if ("POST".equals(method) && "/api/resize".equals(path)) {
                TerminalBridge b = bridge;
                try {
                    int cols = Integer.parseInt(params.get("cols"));
                    int rows = Integer.parseInt(params.get("rows"));
                    if (b != null && cols >= 20 && cols <= 300 && rows >= 5 && rows <= 120) {
                        b.resizePty(cols, rows);
                    }
                    respondJson(out, 200, true, "ok");
                } catch (Exception e) {
                    respondJson(out, 400, false, "尺寸无效");
                }
            } else if ("POST".equals(method) && "/api/close".equals(path)) {
                TerminalBridge b = bridge;
                if (b == null) respondJson(out, 409, false, "电视还没打开终端");
                else { b.closeTerminal(); respondJson(out, 200, true, "ok"); }
            } else if ("POST".equals(method) && "/api/toggle".equals(path)) {
                TerminalBridge b = bridge;
                if (b == null) respondJson(out, 409, false, "电视还没打开终端");
                else { b.toggleConnect(); respondJson(out, 200, true, "ok"); }
            } else if ("POST".equals(method) && "/api/connect".equals(path)) {
                ConnectHandler h = connectHandler;
                String id = params.get("id");
                if (h == null || id == null) {
                    respondJson(out, 409, false, "电视不在主机列表页，请先在电视上返回列表");
                } else {
                    h.onConnectRequest(id);
                    respondJson(out, 200, true, "电视正在连接…");
                }
            } else if ("POST".equals(method) && "/api/host".equals(path)) {
                String err = addHost(params);
                if (err == null) respondJson(out, 200, true, "已添加到电视");
                else respondJson(out, 400, false, err);
            } else {
                respond(out, 404, "text/plain; charset=utf-8",
                        "not found".getBytes(StandardCharsets.UTF_8));
            }
            socket.close();
        } catch (Exception ignored) {
            try { socket.close(); } catch (Exception ignored2) {}
        }
    }

    /**
     * SSE 推送原始终端流：网页 xterm.js 实时渲染，完整支持 ANSI 颜色、
     * Powerlevel10k 提示符、vim/top 等全屏程序。断线重连用 Last-Event-ID 续传。
     */
    private static void streamRaw(OutputStream out, Map<String, String> params,
                                  Map<String, String> headers) throws Exception {
        TerminalBridge b = bridge;
        if (b == null) {
            respondJson(out, 409, false, "电视还没打开终端");
            return;
        }
        long since = 0;
        try {
            String s = headers.get("last-event-id");
            if (s == null) s = params.get("since");
            if (s != null) since = Long.parseLong(s);
        } catch (Exception ignored) {}
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/event-stream; charset=utf-8\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.flush();
        long lastBeat = System.currentTimeMillis();
        while (bridge == b) {
            RawChunk chunk = b.readRaw(since, 1000);
            if (chunk != null) {
                since = chunk.endOffset;
                String event = "id: " + chunk.endOffset + "\n"
                        + "data: {\"reset\":" + chunk.reset
                        + ",\"data\":" + json(chunk.data) + "}\n\n";
                out.write(event.getBytes(StandardCharsets.UTF_8));
                out.flush();
                lastBeat = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - lastBeat > 15000) {
                out.write(": heartbeat\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                lastBeat = System.currentTimeMillis();
            }
        }
    }

    private static byte[] readAssetBytes(String name) {
        try {
            InputStream in = appContext.getAssets().open(name);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            in.close();
            return buf.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    /**
     * 手机 APP 配对：电视弹窗确认（遥控器按允许）后才下发令牌，
     * 手机保存令牌后下次启动自动连接。未确认/拒绝不下发任何凭据。
     */
    private static void handlePairRequest(OutputStream out, Map<String, String> params,
                                          Socket socket) throws Exception {
        String deviceIdRaw = trim(params.get("deviceId"));
        final String device = trim(params.get("device")).isEmpty()
                ? "手机" : trim(params.get("device"));
        final String fromIp = socket.getInetAddress() == null ? ""
                : socket.getInetAddress().getHostAddress();

        final String deviceId = deviceIdRaw.isEmpty()
                ? "legacy:" + device + "@" + fromIp : deviceIdRaw;
        // 已信任设备：直接下发其专属令牌，不再弹窗确认
        TrustedDevice trusted = findTrusted(deviceId);
        if (trusted != null) {
            java.util.List<TrustedDevice> list = loadTrusted();
            for (TrustedDevice d : list) {
                if (d.id.equals(deviceId)) {
                    d.ip = fromIp;
                    d.name = device;
                    d.time = System.currentTimeMillis();
                    trusted = d;
                }
            }
            saveTrusted(list);
            respondPairOk(out, trusted.token, true);
            return;
        }

        final Activity activity = foregroundActivity;
        if (activity == null || activity.isFinishing()) {
            respondJson(out, 409, false, "电视不在前台，请先打开电视 SSH 再配对");
            return;
        }
        if (!pairPending.compareAndSet(false, true)) {
            respondJson(out, 409, false, "已有配对请求等待电视确认");
            return;
        }
        try {
            final CountDownLatch latch = new CountDownLatch(1);
            final int[] mode = new int[]{0}; // 0=拒绝 1=仅本次 2=允许并信任
            final AlertDialog[] dialogRef = new AlertDialog[1];
            activity.runOnUiThread(new Runnable() {
                @Override public void run() {
                    dialogRef[0] = Ui.showBlur(new AlertDialog.Builder(activity)
                            .setTitle("手机请求连接")
                            .setMessage(device + "（" + fromIp + "）请求遥控这台电视。\n\n"
                                    + "「允许并信任」后，该手机以后连接不再需要确认；"
                                    + "可在首页「设置 → 信任设备」里取消信任。\n"
                                    + "不是你自己的手机就选拒绝。")
                            .setPositiveButton("允许并信任", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    mode[0] = 2;
                                    latch.countDown();
                                }
                            })
                            .setNeutralButton("仅本次允许", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    mode[0] = 1;
                                    latch.countDown();
                                }
                            })
                            .setNegativeButton("拒绝", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    mode[0] = 0;
                                    latch.countDown();
                                }
                            })
                            .setCancelable(false)
                            );
                }
            });
            boolean answered = latch.await(30, TimeUnit.SECONDS);
            if (!answered) {
                activity.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (dialogRef[0] != null) dialogRef[0].dismiss();
                    }
                });
            }
            if (!answered || mode[0] == 0) {
                respondJson(out, 403, false,
                        answered ? "电视已拒绝配对" : "电视确认超时，请重试");
                return;
            }
            if (mode[0] == 2) {
                TrustedDevice d = new TrustedDevice();
                d.id = deviceId;
                d.name = device;
                d.token = newToken() + newToken();
                d.ip = fromIp;
                d.time = System.currentTimeMillis();
                java.util.List<TrustedDevice> list = loadTrusted();
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (list.get(i).id.equals(deviceId)) list.remove(i);
                }
                list.add(d);
                saveTrusted(list);
                respondPairOk(out, d.token, true);
            } else {
                respondPairOk(out, token, false);
            }
        } finally {
            pairPending.set(false);
        }
    }

    private static void respondPairOk(OutputStream out, String issueToken,
                                      boolean trusted) throws Exception {
        String ip = lanIp();
        String body = "{\"ok\":true"
                + ",\"id\":" + json(tvId())
                + ",\"name\":" + json(tvName())
                + ",\"ip\":" + json(ip == null ? "" : ip)
                + ",\"httpPort\":" + port
                + ",\"trusted\":" + trusted
                + ",\"token\":" + json(issueToken) + "}";
        respond(out, 200, "application/json; charset=utf-8",
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static String addHost(Map<String, String> p) {
        String hostname = trim(p.get("host"));
        String user = trim(p.get("user"));
        if (hostname.isEmpty()) return "请填主机 IP / 域名";
        if (user.isEmpty()) return "请填用户名";
        int portNum = 22;
        try {
            String ps = trim(p.get("port"));
            if (!ps.isEmpty()) portNum = Integer.parseInt(ps);
            if (portNum < 1 || portNum > 65535) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            return "端口不对，应为 1–65535";
        }
        HostStore.Host host = new HostStore.Host();
        host.name = trim(p.get("name"));
        host.host = hostname;
        host.port = portNum;
        host.user = user;
        host.password = p.get("password") == null ? "" : p.get("password");
        host.privateKey = trim(p.get("privateKey"));
        host.passphrase = p.get("passphrase") == null ? "" : p.get("passphrase");
        host.startupCommand = trim(p.get("startupCommand"));
        HostStore.upsert(appContext, host);
        Runnable r = hostsChangedHandler;
        if (r != null) r.run();
        return null;
    }

    private static String stateJson() {
        TerminalBridge b = bridge;
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"tvId\":").append(json(tvId())).append(",");
        sb.append("\"tvName\":").append(json(tvName())).append(",");
        sb.append("\"mode\":").append(json(b != null ? "terminal" : "hosts")).append(",");
        sb.append("\"status\":").append(json(b != null ? b.statusText() : "电视在主机列表页")).append(",");
        sb.append("\"hostName\":").append(json(b != null ? b.hostName() : "")).append(",");
        sb.append("\"connected\":").append(b != null && b.isConnected()).append(",");
        sb.append("\"ptyCols\":").append(b != null ? b.ptyCols() : 0).append(",");
        sb.append("\"seq\":").append(b != null ? b.terminalVersion() : 0).append(",");
        sb.append("\"hosts\":[");
        List<HostStore.Host> hosts = appContext != null
                ? HostStore.loadAll(appContext, false) : new ArrayList<HostStore.Host>();
        for (int i = 0; i < hosts.size(); i++) {
            HostStore.Host h = hosts.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"id\":").append(json(h.id))
                    .append(",\"name\":").append(json(h.displayName()))
                    .append(",\"summary\":").append(json(h.summary()))
                    .append("}");
        }
        sb.append("]}");
        return sb.toString();
    }

    // ------------------------------------------------------------------ 工具
    private static String trim(String s) { return s == null ? "" : s.trim(); }

    private static String json(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private static void parseForm(String s, Map<String, String> out) {
        if (s == null || s.isEmpty()) return;
        for (String pair : s.split("&")) {
            int idx = pair.indexOf('=');
            try {
                if (idx < 0) {
                    out.put(URLDecoder.decode(pair, "UTF-8"), "");
                } else {
                    out.put(URLDecoder.decode(pair.substring(0, idx), "UTF-8"),
                            URLDecoder.decode(pair.substring(idx + 1), "UTF-8"));
                }
            } catch (Exception ignored) {}
        }
    }

    private static String readHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.size() > 65536) return null;
            if (b == end[matched]) {
                matched++;
                if (matched == 4) break;
            } else {
                matched = b == '\r' ? 1 : 0;
            }
        }
        if (buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readFully(InputStream in, int length) throws Exception {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int n = in.read(data, offset, length - offset);
            if (n < 0) break;
            offset += n;
        }
        return data;
    }

    private static void respondJson(OutputStream out, int code, boolean ok, String msg)
            throws Exception {
        String body = "{\"ok\":" + ok + ",\"msg\":" + json(msg) + "}";
        respond(out, code, "application/json; charset=utf-8",
                body.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(OutputStream out, int code, String contentType, byte[] body)
            throws Exception {
        String reason = code == 200 ? "OK" : code == 400 ? "Bad Request"
                : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : "Conflict";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    private static String readAssetText(String name) {
        try {
            InputStream in = appContext.getAssets().open(name);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            in.close();
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "<html><body>页面加载失败</body></html>";
        }
    }

    private static byte[] fontBytes() {
        if (fontCache != null) return fontCache;
        try {
            InputStream in = appContext.getAssets().open("fonts/MesloLGS-NF-Regular.ttf");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[32768];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            in.close();
            fontCache = buf.toByteArray();
        } catch (Exception e) {
            fontCache = new byte[0];
        }
        return fontCache;
    }
}
