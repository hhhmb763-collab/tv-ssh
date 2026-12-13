package com.tvssh.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 应用内更新：通过 GitHub 镜像站检测 Release 并下载 APK。
 * 镜像依次尝试，全部失败再直连 GitHub。
 */
public class UpdateChecker {
    private static final String REPO = "hhhmb763-collab/tv-ssh";
    private static final String ASSET_PREFIX = "TVSSH-Remote_v";
    private static final String[] MIRRORS = {
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://mirror.ghproxy.com/",
            "" // 直连 GitHub 兜底
    };

    /** manual=true 时无更新/失败也弹窗提示；启动自动检测传 false。 */
    public static void check(final Activity act, final boolean manual) {
        new Thread(new Runnable() {
            @Override public void run() {
                String json = null;
                String usedMirror = null;
                for (String m : MIRRORS) {
                    try {
                        json = httpGet(m + "https://api.github.com/repos/" + REPO + "/releases/latest");
                        if (json != null && json.contains("tag_name")) { usedMirror = m; break; }
                    } catch (Exception ignored) {}
                }
                if (json == null || usedMirror == null) {
                    if (manual) toast(act, "检查更新失败：镜像站与 GitHub 均无法连接");
                    return;
                }
                try {
                    JSONObject rel = new JSONObject(json);
                    String tag = rel.optString("tag_name", "");
                    String latest = tag.startsWith("v") ? tag.substring(1) : tag;
                    String current = currentVersion(act);
                    String body = rel.optString("body", "");
                    String assetName = null, assetUrl = null;
                    JSONArray assets = rel.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            String name = a.optString("name", "");
                            if (name.startsWith(ASSET_PREFIX) && name.endsWith(".apk")) {
                                assetName = name;
                                assetUrl = a.optString("browser_download_url", "");
                            }
                        }
                    }
                    final String fLatest = latest, fBody = body;
                    final String fName = assetName, fUrl = assetUrl, fMirror = usedMirror;
                    if (compareVersion(latest, current) > 0 && assetUrl != null && assetUrl.length() > 0) {
                        act.runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Ui.showBlur(new AlertDialog.Builder(act)
                                        .setTitle("发现新版本 v" + fLatest)
                                        .setMessage(fBody.length() > 0 ? fBody : "有新版本可用，是否下载更新？")
                                        .setPositiveButton("下载更新", new DialogInterface.OnClickListener() {
                                            @Override public void onClick(DialogInterface d, int w) {
                                                download(act, fMirror, fUrl, fName);
                                            }
                                        })
                                        .setNegativeButton("以后再说", null)
                                        );
                            }
                        });
                    } else if (manual) {
                        toast(act, "已是最新版本 v" + current);
                    }
                } catch (Exception e) {
                    if (manual) toast(act, "检查更新失败：" + e.getMessage());
                }
            }
        }).start();
    }

    private static void download(final Activity act, final String mirror,
                                 final String url, final String name) {
        final ProgressDialog pd = new ProgressDialog(act);
        pd.setTitle("正在下载更新");
        pd.setMessage(name);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override public void run() {
                Exception last = null;
                // 先用检测成功的镜像，失败再轮换其它镜像
                String[] order = new String[MIRRORS.length];
                order[0] = mirror;
                int idx = 1;
                for (String m : MIRRORS) if (!m.equals(mirror)) order[idx++] = m;
                for (String m : order) {
                    try {
                        String safeName = name.replaceAll("[^A-Za-z0-9._-]", "_");
                        File out = new File(act.getCacheDir(), safeName);
                        downloadTo(m + url, out, act, pd);
                        act.runOnUiThread(new Runnable() {
                            @Override public void run() { pd.dismiss(); }
                        });
                        install(act, out);
                        return;
                    } catch (Exception e) { last = e; }
                }
                final String msg = last == null ? "" : String.valueOf(last.getMessage());
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        pd.dismiss();
                        Toast.makeText(act, "下载失败：" + msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private static void downloadTo(String url, File out, Activity act,
                                   final ProgressDialog pd) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "TVSSH-Updater");
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
        long total = c.getContentLength();
        InputStream in = c.getInputStream();
        FileOutputStream fos = new FileOutputStream(out);
        byte[] buf = new byte[65536];
        long done = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            fos.write(buf, 0, n);
            done += n;
            if (total > 0) {
                final int pct = (int) (done * 100 / total);
                act.runOnUiThread(new Runnable() {
                    @Override public void run() { pd.setProgress(pct); }
                });
            }
        }
        fos.close();
        in.close();
        if (done < 100000) throw new Exception("下载文件异常（" + done + " 字节）");
    }

    private static void install(final Activity act, File apk) {
        final Uri uri = Uri.parse("content://" + act.getPackageName()
                + ".fileprovider/" + apk.getName());
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (android.os.Build.VERSION.SDK_INT >= 26
                        && !act.getPackageManager().canRequestPackageInstalls()) {
                    Toast.makeText(act, "请先允许本应用安装未知来源应用，下载的更新包已保留",
                            Toast.LENGTH_LONG).show();
                    try {
                        act.startActivity(new Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + act.getPackageName())));
                    } catch (Exception ignored) {}
                    return;
                }
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    act.startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(act, "无法打开安装器：" + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "TVSSH-Updater");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        BufferedReader br = new BufferedReader(
                new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    private static String currentVersion(Activity act) {
        try {
            return act.getPackageManager()
                    .getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Exception e) { return "0"; }
    }

    static int compareVersion(String a, String b) {
        String[] pa = a.split("[^0-9]+"), pb = b.split("[^0-9]+");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length && pa[i].length() > 0 ? Integer.parseInt(pa[i]) : 0;
            int vb = i < pb.length && pb[i].length() > 0 ? Integer.parseInt(pb[i]) : 0;
            if (va != vb) return va - vb;
        }
        return 0;
    }

    private static void toast(final Activity act, final String msg) {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                Toast.makeText(act, msg, Toast.LENGTH_LONG).show();
            }
        });
    }
}
