package com.tvssh.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * 电视 SSH 手机遥控（Material Design 3 界面）：
 * 启动自动广播发现局域网电视，已配对则自动连接；
 * 自动连接不上时可扫码配对（扫电视二维码）或手动输 IP。
 * 不装本 App 也能用电视二维码的网页版遥控。
 */
public class MainActivity extends Activity {

    private static final int REQUEST_SCAN = 42;
    private static final int REQUEST_CAMERA = 43;

    private TextView statusView;
    private LinearLayout tvList;
    private Button scanButton;
    private volatile boolean searching = false;
    private volatile boolean autoOpened = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildLayout());
        UpdateChecker.check(this, false);
        searchAndAutoConnect();
    }

    private View buildLayout() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 20),
                Ui.dp(this, 20), Ui.dp(this, 28));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // MD3 Top App Bar 风格标题区
        root.addView(Ui.text(this, "电视 SSH 遥控", 28, Ui.TEXT, true));
        root.addView(Ui.text(this, "自动发现局域网电视 · 与电视终端实时同步",
                14, Ui.MUTED, false),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 4, 0, 20));

        // 状态卡片（MD3 filled card）
        LinearLayout statusCard = new LinearLayout(this);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setBackground(Ui.panelBg(this, Ui.SURFACE, 24));
        statusCard.setPadding(Ui.dp(this, 18), Ui.dp(this, 16),
                Ui.dp(this, 18), Ui.dp(this, 16));
        statusView = Ui.text(this, "正在搜索局域网电视…", 16, Ui.TEXT, false);
        statusCard.addView(statusView);

        final CheckBox autoCheck = new CheckBox(this);
        autoCheck.setText("启动时自动连接已配对电视");
        autoCheck.setTextSize(15);
        autoCheck.setTextColor(Ui.TEXT);
        autoCheck.setChecked(TvClient.autoConnectEnabled(this));
        autoCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                TvClient.setAutoConnectEnabled(MainActivity.this, autoCheck.isChecked());
            }
        });
        statusCard.addView(autoCheck, Ui.lpMargins(this,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 10, 0, 0));
        root.addView(statusCard);

        root.addView(Ui.text(this, "局域网电视", 18, Ui.TEXT, true),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 10));
        tvList = new LinearLayout(this);
        tvList.setOrientation(LinearLayout.VERTICAL);
        root.addView(tvList);

        Button searchBtn = Ui.button(this, "重新搜索");
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                autoOpened = false;
                searchAndAutoConnect();
            }
        });
        root.addView(searchBtn, Ui.lpMargins(this,
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 16, 0, 0));

        scanButton = Ui.accentButton(this, "扫码配对（扫电视二维码）");
        scanButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startScan(); }
        });
        root.addView(scanButton, Ui.lpMargins(this,
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 12, 0, 0));

        Button updateBtn = Ui.outlinedButton(this, "检查更新");
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                UpdateChecker.check(MainActivity.this, true);
            }
        });
        root.addView(updateBtn, Ui.lpMargins(this,
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 12, 0, 0));

        root.addView(Ui.text(this, "手动连接", 18, Ui.TEXT, true),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 10));
        LinearLayout manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.HORIZONTAL);
        manualRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText ipInput = Ui.input(this, "电视 IP，如 192.168.1.20（可带端口 :8765）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        manualRow.addView(ipInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button manualBtn = Ui.button(this, "连接");
        manualBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String ip = ipInput.getText().toString().trim();
                if (ip.isEmpty()) {
                    toast("请填电视 IP");
                    return;
                }
                TvClient.Tv tv = new TvClient.Tv();
                tv.ip = ip;
                tv.httpPort = 8765;
                int colon = ip.lastIndexOf(':');
                if (colon > 0) {
                    try {
                        int p = Integer.parseInt(ip.substring(colon + 1));
                        if (p >= 1 && p <= 65535) {
                            tv.ip = ip.substring(0, colon);
                            tv.httpPort = p;
                        }
                    } catch (NumberFormatException ignored) {}
                }
                pairAndOpen(tv);
            }
        });
        manualRow.addView(manualBtn, Ui.lpMargins(this,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                10, 0, 0, 0));
        root.addView(manualRow);

        root.addView(Ui.text(this,
                "说明：首次连接需在电视上用遥控器点「允许」配对，之后启动自动连接。"
                        + "自动发现不到时，用「扫码配对」扫电视上「手机扫码」的二维码。"
                        + "不想装 App 也可以直接用手机浏览器扫那个二维码用网页遥控。",
                13, Ui.MUTED, false),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 0));

        return scroll;
    }

    // ------------------------------------------------------------------ 发现与自动连接
    private void searchAndAutoConnect() {
        if (searching) return;
        searching = true;
        setStatus("正在搜索局域网电视…");
        new Thread(new Runnable() {
            @Override public void run() {
                final List<TvClient.Tv> found = TvClient.discover(MainActivity.this, 3000);
                final TvClient.Tv paired = TvClient.loadPaired(MainActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        searching = false;
                        renderTvs(found, paired);
                        if (found.isEmpty()) {
                            setStatus(paired != null
                                    ? "没发现电视（已配对 " + paired.name + " "
                                        + paired.summary() + "）。确认电视已打开电视 SSH、"
                                        + "手机电视同一 Wi-Fi，或扫码配对。"
                                    : "没发现电视。确认电视已打开电视 SSH（v1.3.0+）、"
                                        + "手机电视同一 Wi-Fi，或扫码配对。");
                            return;
                        }
                        setStatus("发现 " + found.size() + " 台电视");
                        // 自动连接：已配对且在发现列表中（按 id 或 IP 匹配）
                        if (paired != null && TvClient.autoConnectEnabled(MainActivity.this)
                                && !autoOpened) {
                            for (TvClient.Tv tv : found) {
                                if ((!paired.id.isEmpty() && paired.id.equals(tv.id))
                                        || paired.ip.equals(tv.ip)) {
                                    autoOpened = true;
                                    paired.ip = tv.ip;
                                    paired.httpPort = tv.httpPort;
                                    paired.name = tv.name;
                                    verifyAndOpen(paired, true);
                                    return;
                                }
                            }
                        }
                    }
                });
            }
        }, "tvssh-discover").start();
    }

    private void renderTvs(List<TvClient.Tv> found, TvClient.Tv paired) {
        tvList.removeAllViews();
        if (found.isEmpty()) {
            tvList.addView(Ui.text(this, "暂无，点「重新搜索」或「扫码配对」",
                    15, Ui.MUTED, false));
            return;
        }
        for (final TvClient.Tv tv : found) {
            boolean isPaired = paired != null
                    && ((!paired.id.isEmpty() && paired.id.equals(tv.id))
                        || paired.ip.equals(tv.ip));
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(Ui.focusBg(this, Ui.SURFACE, Ui.SURFACE_FOCUSED, 16));
            card.setPadding(Ui.dp(this, 18), Ui.dp(this, 14),
                    Ui.dp(this, 14), Ui.dp(this, 14));
            card.setFocusable(true);
            card.setClickable(true);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(Ui.text(this, tv.name + (isPaired ? "  ·  已配对" : ""),
                    17, Ui.TEXT, true));
            info.addView(Ui.text(this, tv.summary()
                            + (tv.version.isEmpty() ? "" : "  ·  v" + tv.version),
                    13, Ui.MUTED, false),
                    Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 0, 3, 0, 0));
            card.addView(info, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button connect = isPaired ? Ui.accentButton(this, "连接")
                    : Ui.button(this, "配对连接");
            final boolean pairedFlag = isPaired;
            View.OnClickListener listener = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (pairedFlag) {
                        TvClient.Tv p = TvClient.loadPaired(MainActivity.this);
                        if (p != null) {
                            p.ip = tv.ip;
                            p.httpPort = tv.httpPort;
                            p.name = tv.name;
                            verifyAndOpen(p, false);
                            return;
                        }
                    }
                    pairAndOpen(tv);
                }
            };
            connect.setOnClickListener(listener);
            card.setOnClickListener(listener);
            card.addView(connect);
            tvList.addView(card, Ui.lpMargins(this,
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    0, 0, 0, 10));
        }
    }

    private void verifyAndOpen(final TvClient.Tv tv, final boolean auto) {
        setStatus("正在连接 " + tv.name + "（" + tv.summary() + "）…");
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = TvClient.checkToken(tv);
                if (ok) TvClient.registerTrust(MainActivity.this, tv);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (ok) {
                            TvClient.savePaired(MainActivity.this, tv);
                            openRemote(tv);
                        } else {
                            setStatus("已配对令牌失效（电视换过链接），正在重新配对，"
                                    + "请在电视上点「允许」…");
                            pairAndOpen(tv);
                        }
                    }
                });
            }
        }, "tvssh-verify").start();
    }

    private void pairAndOpen(final TvClient.Tv tv) {
        setStatus("正在配对 " + tv.summary() + "，请在电视上用遥控器点「允许」…");
        new Thread(new Runnable() {
            @Override public void run() {
                final TvClient.PairResult result = TvClient.pair(MainActivity.this, tv);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (result.tv != null) {
                            TvClient.savePaired(MainActivity.this, result.tv);
                            setStatus("配对成功：" + result.tv.name);
                            openRemote(result.tv);
                        } else {
                            setStatus("配对失败：" + result.error
                                    + "。可改用「扫码配对」。");
                            toast("配对失败：" + result.error);
                        }
                    }
                });
            }
        }, "tvssh-pair").start();
    }

    private void openRemote(TvClient.Tv tv) {
        Intent intent = new Intent(this, RemoteActivity.class);
        intent.putExtra(RemoteActivity.EXTRA_URL, tv.remoteUrl());
        intent.putExtra(RemoteActivity.EXTRA_NAME, tv.name);
        startActivity(intent);
    }

    // ------------------------------------------------------------------ 扫码配对
    private void startScan() {
        if (checkSelfPermission(Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
            return;
        }
        startActivityForResult(new Intent(this, ScanActivity.class), REQUEST_SCAN);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startActivityForResult(new Intent(this, ScanActivity.class), REQUEST_SCAN);
        } else if (requestCode == REQUEST_CAMERA) {
            toast("没有相机权限，无法扫码；可手动输 IP 或用浏览器扫码");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_SCAN || resultCode != RESULT_OK || data == null) return;
        String content = data.getStringExtra(ScanActivity.EXTRA_QR_CONTENT);
        final TvClient.Tv tv = TvClient.parseQrUrl(content == null ? "" : content);
        if (tv == null) {
            toast("这不是电视 SSH 的二维码，请扫电视上「手机扫码」的码");
            setStatus("扫码内容无效，请扫电视上「手机扫码」显示的二维码。");
            return;
        }
        setStatus("扫码成功，正在验证并配对 " + tv.summary() + "…");
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = TvClient.checkToken(tv);
                if (ok) TvClient.registerTrust(MainActivity.this, tv);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (ok) {
                            TvClient.savePaired(MainActivity.this, tv);
                            setStatus("扫码配对成功：" + tv.name
                                    + "，下次启动将自动连接。");
                            openRemote(tv);
                        } else {
                            setStatus("扫码的链接已失效（电视换过链接），"
                                    + "请在电视上重新打开「手机扫码」再扫。");
                            toast("二维码链接已失效，请重新扫码");
                        }
                    }
                });
            }
        }, "tvssh-scan-verify").start();
    }

    private void setStatus(String s) {
        statusView.setText(s);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
