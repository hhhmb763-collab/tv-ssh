package com.tvssh.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.jcraft.jsch.ChannelShell;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * SSH 终端页（命令型终端，专为遥控器设计）：
 * 上方看输出，下方一行输入命令发送；快捷键/常用命令一排按钮方向键可达。
 * SSH 协议由开源 JSch（mwiede 维护版，BSD 许可）提供，纯 Java 无 native 库。
 */
public class TerminalActivity extends Activity implements LanRemote.TerminalBridge {

    static final String EXTRA_HOST_ID = "host_id";

    private HostStore.Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private TextView statusView;
    private TextView terminalView;
    private ScrollView terminalScroll;
    private EditText commandInput;
    private Button connectToggleBtn;
    private Button hideToggleBtn;

    private volatile Session session;
    private volatile ChannelShell channel;
    private volatile OutputStream shellOut;
    private volatile boolean connected = false;
    private volatile boolean connecting = false;
    private boolean hideInput = false;
    private boolean autoScroll = true;
    private Settings settings;
    private volatile String statusTextStr = "";
    private volatile long terminalVersion = 0;
    private View rootView;
    private View topBarView;
    private View inputRowView;
    private View quickRowView;
    private View commonRowView;
    private Button sendBtn;
    private final java.util.List<Button> bottomButtons = new ArrayList<Button>();

    private final android.text.SpannableStringBuilder buffer = new android.text.SpannableStringBuilder();
    // 原始终端流（含 ANSI），供手机网页 xterm.js 完整渲染 p10k 颜色/图标
    private final StringBuilder rawBuffer = new StringBuilder();
    private final Object rawLock = new Object();
    private long rawBaseOffset = 0;
    private volatile long receivedChars = 0;
    private volatile int sentCount = 0;
    private volatile String baseStatus = "";
    private volatile int baseStatusColor = Ui.MUTED;
    private long lastStatusRefresh = 0;
    private volatile int ptyCols = 120;
    private volatile int ptyRows = 40;
    // ANSI 转义解析状态（跨数据块保持）
    // 0=正常 1=ESC 2=CSI 3=OSC 4=OSC-ESC 5=DCS/APC等字符串 6=字符串-ESC 7=字符集选择
    private int ansiState = 0;
    private boolean pendingCr = false; // \r 后等下一个字符：\n=正常换行，其它=覆写当前行
    private final StringBuilder csiParams = new StringBuilder();
    // SGR 颜色状态（电视终端彩色显示，Termux 默认 16 色）
    private int sgrFg = -1, sgrBg = -1;
    private boolean sgrBold = false;
    private boolean cursorOn = true;
    private boolean altScreen = false;
    private long lastRenderAt = 0;
    private boolean renderPending = false;
    private final Runnable cursorBlink = new Runnable() {
        @Override public void run() {
            cursorOn = !cursorOn;
            if (autoScroll) renderTerminal(); // 用户上翻查看时不重渲染，避免跳回
            ui.postDelayed(this, 530);
        }
    };
    private final StringBuilder runBuf = new StringBuilder();
    private static final int[] ANSI16 = {
            0xFF000000, 0xFFCD0000, 0xFF00CD00, 0xFFCDCD00,
            0xFF6495ED, 0xFFCD00CD, 0xFF00CDCD, 0xFFE5E5E5,
            0xFF7F7F7F, 0xFFFF0000, 0xFF00FF00, 0xFFFFFF00,
            0xFF5C5CFF, 0xFFFF00FF, 0xFF00FFFF, 0xFFFFFFFF};

    private final List<String> history = new ArrayList<String>();
    private int historyIndex = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enterFullscreen();

        host = HostStore.findById(this, getIntent().getStringExtra(EXTRA_HOST_ID));
        if (host == null) {
            Toast.makeText(this, "主机不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        settings = Settings.load(this);
        // PTY 列数沿用上次手机终端尺寸，连接时不再触发尺寸变化重绘
        ptyCols = getSharedPreferences("tvssh", MODE_PRIVATE).getInt("pty_cols", 120);
        ptyRows = getSharedPreferences("tvssh", MODE_PRIVATE).getInt("pty_rows", 40);
        setContentView(buildLayout());
        applySettings();
        LanRemote.start(this);
        LanRemote.setBridge(this);
        connect();
    }

    // ------------------------------------------------------------------ 界面
    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        rootView = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);
        root.setPadding(0, 0, 0, 0);

        // 顶栏
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Ui.BG);
        top.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(this, host.displayName(), 22, Ui.TEXT, true));
        statusView = Ui.text(this, "正在连接 " + host.summary() + " …", 14, Ui.MUTED, false);
        titles.addView(statusView);
        top.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        top.addView(smallBtn("手机扫码", new View.OnClickListener() {
            @Override public void onClick(View v) { LanRemote.showQrDialog(TerminalActivity.this); }
        }));
        top.addView(smallBtn("设置", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Settings.showDialog(TerminalActivity.this, new Runnable() {
                    @Override public void run() { applySettings(); }
                });
            }
        }));
        top.addView(smallBtn("A-", new View.OnClickListener() {
            @Override public void onClick(View v) { changeFont(-2f); }
        }));
        top.addView(smallBtn("A+", new View.OnClickListener() {
            @Override public void onClick(View v) { changeFont(2f); }
        }));
        top.addView(smallBtn("清屏", new View.OnClickListener() {
            @Override public void onClick(View v) {
                synchronized (buffer) { buffer.clear(); }
                appendRaw("\u001B[2J\u001B[H");
                terminalVersion++;
                terminalView.setText("");
            }
        }));
        connectToggleBtn = smallBtn("断开", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (connected || connecting) disconnect(true);
                else connect();
            }
        });
        top.addView(connectToggleBtn);
        topBarView = top;
        root.addView(top);

        // 终端输出
        terminalScroll = new ScrollView(this);
        terminalScroll.setBackgroundColor(0xFF000000);
        terminalScroll.setFillViewport(true);
        terminalView = new TextView(this);
        // MesloLGS NF：适配 zsh Powerlevel10k 图标
        terminalView.setTypeface(Ui.terminalTypeface(this));
        terminalView.setTextSize(settings.terminalFontSp);
        terminalView.setTextColor(0xFFFFFFFF);
        terminalView.setBackgroundColor(0xFF000000);
        terminalView.setGravity(Gravity.TOP | Gravity.START);
        terminalView.setLineSpacing(0, 1.0f);
        terminalView.setHorizontallyScrolling(true); // 字号独立，长行不软换行
        terminalView.setPadding(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
        terminalView.setText("[电视 SSH] 终端就绪，正在连接 "
                + host.user + "@" + host.host + ":" + host.port + " …\n");
        terminalScroll.addView(terminalView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams termLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        termLp.setMargins(0, 0, 0, 0);
        root.addView(terminalScroll, termLp);

        // 快捷键行
        quickRowView = keyRow(new String[][]{
                {"Ctrl+C", "\u0003"}, {"Ctrl+D", "\u0004"}, {"Ctrl+Z", "\u001A"},
                {"Ctrl+L清屏", "\u000C"}, {"Ctrl+R历史", "\u0012"},
                {"Ctrl+A行首", "\u0001"}, {"Ctrl+E行尾", "\u0005"},
                {"Ctrl+U删行", "\u0015"}, {"Ctrl+K", "\u000B"}, {"Ctrl+W删词", "\u0017"},
                {"Tab补全", "TAB"}, {"Esc", "\u001B"},
                {"↑", "\u001B[A"}, {"↓", "\u001B[B"}, {"→", "\u001B[C"}, {"←", "\u001B[D"},
                {"Home", "\u001B[H"}, {"End", "\u001B[F"},
                {"PgUp", "\u001B[5~"}, {"PgDn", "\u001B[6~"},
                {"上翻", "PAGE_UP"}, {"下翻", "PAGE_DOWN"},
        });
        root.addView(quickRowView, Ui.lpMargins(this, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12, 8, 12, 0));

        // 常用命令行
        commonRowView = commandRow(new String[]{
                "ls -la", "pwd", "cd ..", "cd ~", "clear", "history",
                "df -h", "free -m", "ip a", "ss -tlnp", "ps aux", "whoami",
                "uname -a", "uptime", "top", "htop", "vim", "nano", "tmux",
                "git status", "docker ps", "systemctl status",
                "journalctl -f", "tail -f", "ping -c 4 8.8.8.8", "exit",
        });
        root.addView(commonRowView, Ui.lpMargins(this, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12, 6, 12, 0));

        // 输入行
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        commandInput = Ui.input(this, "在这里输入命令，OK 打开键盘，Enter 发送",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        commandInput.setTypeface(Ui.terminalTypeface(this));
        commandInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        commandInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    sendCommandFromInput();
                    return true;
                }
                return false;
            }
        });
        inputRow.addView(commandInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        hideToggleBtn = smallBtn("隐藏", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleHideInput(); }
        });
        inputRow.addView(hideToggleBtn);

        inputRow.addView(smallBtn("上条", new View.OnClickListener() {
            @Override public void onClick(View v) { historyMove(-1); }
        }));
        inputRow.addView(smallBtn("下条", new View.OnClickListener() {
            @Override public void onClick(View v) { historyMove(1); }
        }));

        sendBtn = Ui.accentButton(this, "发送 ⏎");
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendCommandFromInput(); }
        });
        inputRow.addView(sendBtn, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 10, 0, 0, 0));

        inputRowView = inputRow;
        root.addView(inputRow, Ui.lpMargins(this, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12, 8, 12, 10));

        collectButtons(quickRowView, bottomButtons);
        collectButtons(commonRowView, bottomButtons);
        bottomButtons.add(hideToggleBtn);
        bottomButtons.add(sendBtn);

        return root;
    }

    private Button smallBtn(String label, View.OnClickListener listener) {
        Button b = Ui.button(this, label);
        b.setTextSize(14);
        b.setMinHeight(Ui.dp(this, 42));
        b.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams p = Ui.lpMargins(this,
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10, 0, 0, 0);
        b.setLayoutParams(p);
        return b;
    }

    private View keyRow(String[][] keys) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (final String[] k : keys) {
            Button b = Ui.chip(this, k[0]);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onSpecialKey(k[1]); }
            });
            row.addView(b, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 10, 0));
        }
        hsv.addView(row);
        return hsv;
    }

    private View commandRow(String[] commands) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView label = Ui.text(this, "常用：", 16, Ui.MUTED, false);
        label.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(label, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0, 8, 0));
        for (final String cmd : commands) {
            Button b = Ui.chip(this, cmd);
            b.setTypeface(Typeface.MONOSPACE);
            b.setMinHeight(Ui.dp(this, 46));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    addHistory(cmd);
                    sendRaw(cmd + "\r");
                }
            });
            row.addView(b, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 10, 0));
        }
        hsv.addView(row);
        return hsv;
    }

    // ------------------------------------------------------------------ SSH
    private void connect() {
        if (connecting || connected) return;
        connecting = true;
        setStatus("正在连接 " + host.summary() + " …", Ui.MUTED);
        connectToggleBtn.setText("断开");
        appendText("\n[连接] " + host.user + "@" + host.host + ":" + host.port + " …\n");

        // 连接+读输出独占一个线程（会长期阻塞），发送走 io 线程池，两者不能共用单线程池
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSch jsch = new JSch();
                    jsch.setHostKeyRepository(new TofuHostKeyRepository());
                    if (!host.privateKey.trim().isEmpty()) {
                        byte[] passphrase = host.passphrase.isEmpty() ? null
                                : host.passphrase.getBytes(StandardCharsets.UTF_8);
                        jsch.addIdentity("tvssh-key",
                                host.privateKey.trim().getBytes(StandardCharsets.UTF_8),
                                null, passphrase);
                    }
                    Session s = jsch.getSession(host.user, host.host, host.port);
                    if (!host.password.isEmpty()) s.setPassword(host.password);
                    s.setUserInfo(new TvUserInfo());
                    s.setConfig("StrictHostKeyChecking", "ask");
                    s.setConfig("PreferredAuthentications",
                            "publickey,password,keyboard-interactive");
                    s.setServerAliveInterval(30000);
                    s.setServerAliveCountMax(3);
                    s.connect(20000);
                    session = s;

                    ChannelShell ch = (ChannelShell) s.openChannel("shell");
                    ch.setPty(true);
                    ch.setPtyType("xterm-256color", ptyCols, ptyRows, 0, 0);
                    ch.setEnv("LANG", "C.UTF-8");
                    InputStream in = ch.getInputStream();
                    OutputStream out = ch.getOutputStream();
                    ch.connect(10000);
                    channel = ch;
                    shellOut = out;
                    connected = true;
                    connecting = false;

                    ui.post(new Runnable() {
                        @Override public void run() {
                            setStatus("● 已连接 " + host.summary(), Ui.GREEN);
                            commandInput.requestFocus();
                        }
                    });

                    if (!host.startupCommand.trim().isEmpty()) {
                        final String cmd = host.startupCommand.trim();
                        ui.postDelayed(new Runnable() {
                            @Override public void run() { sendRaw(cmd + "\r"); }
                        }, 600);
                    }

                    ui.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (connected && receivedChars == 0) {
                                appendText("\n[提示] 已连接但服务器暂无输出，"
                                        + "可发送 ls 回车试试；若一直无输出，"
                                        + "请把顶部状态行截图反馈。\n");
                            }
                        }
                    }, 6000);
                    readLoop(in);
                } catch (final Exception e) {
                    final String msg = friendlyError(e);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            appendText("\n[失败] " + msg + "\n");
                            setStatus("● 连接失败：" + msg, Ui.RED);
                        }
                    });
                } finally {
                    boolean wasConnected = connected;
                    connected = false;
                    connecting = false;
                    shellOut = null;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            connectToggleBtn.setText("重新连接");
                            if (wasConnected) {
                                appendText("\n[已断开]\n");
                                setStatus("● 已断开", Ui.MUTED);
                            }
                        }
                    });
                }
            }
        }, "tvssh-connect").start();
    }

    private void readLoop(InputStream in) {
        try {
            InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            char[] chunk = new char[4096];
            int n;
            while ((n = reader.read(chunk)) != -1) {
                final String text = new String(chunk, 0, n);
                receivedChars += n;
                appendRaw(text);
                ui.post(new Runnable() {
                    @Override public void run() { appendTerminal(text); }
                });
            }
        } catch (final Exception e) {
            ui.post(new Runnable() {
                @Override public void run() {
                    appendText("\n[读取中断] " + e + "\n");
                }
            });
        }
    }

    private void disconnect(final boolean byUser) {
        io.execute(new Runnable() {
            @Override public void run() {
                try { if (channel != null) channel.disconnect(); } catch (Exception ignored) {}
                try { if (session != null) session.disconnect(); } catch (Exception ignored) {}
                channel = null;
                session = null;
            }
        });
        if (byUser) {
            connected = false;
            connecting = false;
            connectToggleBtn.setText("重新连接");
            setStatus("● 已断开", Ui.MUTED);
            appendText("\n[已断开]\n");
        }
    }

    private String friendlyError(Exception e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        if (m.contains("Auth fail")) return "认证失败：用户名/密码/私钥不对";
        if (m.contains("UnknownHost")) return "找不到主机：检查 IP/域名和电视网络";
        if (m.contains("Connection refused")) return "连接被拒绝：检查端口和服务器 SSH 是否开启";
        if (m.toLowerCase().contains("timeout")) return "连接超时：检查网络、IP 和端口";
        if (m.contains("HostKey has been changed")) return "服务器指纹已变化，已阻止连接（见上方提示）";
        if (m.contains("reject HostKey")) return "你拒绝了服务器指纹，连接已取消";
        return m;
    }

    // ------------------------------------------------------------------ 发送
    private void sendCommandFromInput() {
        String cmd = commandInput.getText().toString();
        commandInput.setText("");
        historyIndex = -1;
        if (!hideInput) addHistory(cmd);
        autoScroll = true;
        sendRaw(cmd + "\r");
        commandInput.requestFocus();
    }

    private void sendRaw(final String data) {
        if (!connected || shellOut == null) {
            Toast.makeText(this, "还没连上，等连接成功或点「重新连接」", Toast.LENGTH_SHORT).show();
            return;
        }
        sentCount++;
        refreshStatusThrottled();
        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    OutputStream out = shellOut;
                    if (out == null) throw new java.io.IOException("输出流未就绪");
                    out.write(data.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            appendText("\n[发送失败] " + e.getMessage() + "\n");
                        }
                    });
                }
            }
        });
    }

    private void onSpecialKey(String key) {
        if ("PAGE_UP".equals(key)) {
            autoScroll = false;
            terminalScroll.smoothScrollBy(0, -terminalScroll.getHeight() * 3 / 4);
            return;
        }
        if ("PAGE_DOWN".equals(key)) {
            terminalScroll.smoothScrollBy(0, terminalScroll.getHeight() * 3 / 4);
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    View child = terminalScroll.getChildAt(0);
                    if (child != null && terminalScroll.getScrollY() + terminalScroll.getHeight()
                            >= child.getHeight() - Ui.dp(TerminalActivity.this, 40)) {
                        autoScroll = true;
                    }
                }
            }, 350);
            return;
        }
        if ("TAB".equals(key)) {
            // 把当前输入发过去再按 Tab，让服务器做补全
            String cur = commandInput.getText().toString();
            commandInput.setText("");
            sendRaw(cur + "\t");
            commandInput.requestFocus();
            return;
        }
        sendRaw(key);
    }

    private void addHistory(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return;
        if (!history.isEmpty() && history.get(history.size() - 1).equals(cmd)) return;
        history.add(cmd);
        if (history.size() > 100) history.remove(0);
    }

    private void historyMove(int delta) {
        if (history.isEmpty()) {
            Toast.makeText(this, "还没有历史命令", Toast.LENGTH_SHORT).show();
            return;
        }
        if (historyIndex == -1) historyIndex = history.size();
        historyIndex += delta;
        if (historyIndex < 0) historyIndex = 0;
        if (historyIndex >= history.size()) {
            historyIndex = history.size();
            commandInput.setText("");
        } else {
            commandInput.setText(history.get(historyIndex));
            commandInput.setSelection(commandInput.getText().length());
        }
        commandInput.requestFocus();
    }

    private void toggleHideInput() {
        hideInput = !hideInput;
        commandInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (hideInput ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0));
        hideToggleBtn.setText(hideInput ? "显示" : "隐藏");
        commandInput.setHint(hideInput ? "隐藏输入中（适合 sudo 密码），Enter 发送"
                : "在这里输入命令，OK 打开键盘，Enter 发送");
        commandInput.requestFocus();
        commandInput.setSelection(commandInput.getText().length());
    }

    /** 仿 Termux 全屏：隐藏状态栏/导航栏，终端铺满整个屏幕。 */
    private void enterFullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterFullscreen();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            Settings.showDialog(this, new Runnable() {
                @Override public void run() { applySettings(); }
            });
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void changeFont(float delta) {
        settings.terminalFontSp = Math.max(14,
                Math.min(40, settings.terminalFontSp + (int) delta));
        settings.save(this);
        applySettings();
        scrollToBottom();
    }

    /** 应用显示设置：终端字号、底部大小、快捷行显隐，实时生效。 */
    private void applySettings() {
        settings = Settings.load(this);
        // PTY 列数沿用上次手机终端尺寸，连接时不再触发尺寸变化重绘
        ptyCols = getSharedPreferences("tvssh", MODE_PRIVATE).getInt("pty_cols", 120);
        ptyRows = getSharedPreferences("tvssh", MODE_PRIVATE).getInt("pty_rows", 40);
        if (terminalView != null) {
            if (settings.autoFit && ptyCols > 0) {
                int w = getResources().getDisplayMetrics().widthPixels;
                float px = w / (ptyCols * 0.62f);
                float sp = px / getResources().getDisplayMetrics().scaledDensity;
                terminalView.setTextSize(Math.max(12f, Math.min(56f, sp)));
            } else {
                terminalView.setTextSize(settings.terminalFontSp);
            }
        }
        boolean only = settings.terminalOnly;
        if (topBarView != null) {
            topBarView.setVisibility(only ? View.GONE : View.VISIBLE);
        }
        if (inputRowView != null) {
            inputRowView.setVisibility(only ? View.GONE : View.VISIBLE);
        }
        if (quickRowView != null) {
            quickRowView.setVisibility(!only && settings.showQuickKeys
                    ? View.VISIBLE : View.GONE);
        }
        if (commonRowView != null) {
            commonRowView.setVisibility(!only && settings.showCommonCmds
                    ? View.VISIBLE : View.GONE);
        }
        if (rootView != null) {
            // 仿 Termux：始终纯黑贴边铺满；纯终端模式更只剩终端输出
            rootView.setBackgroundColor(0xFF000000);
            rootView.setPadding(0, 0, 0, 0);
        }
        float f = settings.bottomFactor();
        if (commandInput != null) {
            commandInput.setTextSize(17f * f);
            commandInput.setMinHeight(Ui.dp(this, Math.round(52 * f)));
        }
        for (Button b : bottomButtons) {
            b.setTextSize(15f * f);
            b.setMinHeight(Ui.dp(this, Math.round(44 * f)));
        }
        if (sendBtn != null) sendBtn.setTextSize(16f * f);
    }

    private void collectButtons(View view, java.util.List<Button> out) {
        if (view instanceof Button) out.add((Button) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectButtons(group.getChildAt(i), out);
            }
        }
    }

    // ---- LanRemote.TerminalBridge：手机网页同步 ----
    @Override public String terminalText() {
        synchronized (buffer) { return buffer.toString(); }
    }
    @Override public long terminalVersion() { return terminalVersion; }
    @Override public String statusText() { return statusTextStr; }
    @Override public String hostName() { return host.displayName(); }
    @Override public boolean isConnected() { return connected; }
    @Override public void sendFromRemote(final String data) {
        ui.post(new Runnable() {
            @Override public void run() {
                autoScroll = true;
                if ((data.endsWith("\n") || data.endsWith("\r")) && !hideInput) {
                    addHistory(data.substring(0, data.length() - 1));
                }
                sendRaw(data);
            }
        });
    }
    @Override public void closeTerminal() {
        ui.post(new Runnable() {
            @Override public void run() {
                disconnect(false);
                finish();
            }
        });
    }
    @Override public void toggleConnect() {
        ui.post(new Runnable() {
            @Override public void run() {
                if (connected || connecting) disconnect(true);
                else connect();
            }
        });
    }

    // ------------------------------------------------------------------ 输出
    private void setStatus(String s, int color) {
        baseStatus = s;
        baseStatusColor = color;
        refreshStatus();
    }

    private void refreshStatusThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastStatusRefresh < 1000) return;
        lastStatusRefresh = now;
        refreshStatus();
    }

    private void refreshStatus() {
        String diag = connected
                ? " · 收到 " + (receivedChars / 1024) + "KB · 已发送 " + sentCount + " 条"
                : "";
        statusTextStr = baseStatus + diag;
        terminalVersion++;
        if (statusView != null) {
            statusView.setText(statusTextStr);
            statusView.setTextColor(baseStatusColor);
        }
    }

    private void appendText(String s) {
        appendRaw(s);
        appendTerminal(s);
    }

    private void appendRaw(String text) {
        synchronized (rawLock) {
            rawBuffer.append(text);
            if (rawBuffer.length() > 512000) {
                int cut = 256000;
                rawBuffer.delete(0, cut);
                rawBaseOffset += cut;
            }
            rawLock.notifyAll();
        }
    }

    @Override public LanRemote.RawChunk readRaw(long since, long timeoutMs) {
        synchronized (rawLock) {
            long end = rawBaseOffset + rawBuffer.length();
            if (since < rawBaseOffset || since > end) {
                return new LanRemote.RawChunk(rawBuffer.toString(), end, true);
            }
            if (since == end) {
                try { rawLock.wait(timeoutMs); } catch (InterruptedException e) { return null; }
                end = rawBaseOffset + rawBuffer.length();
                if (since < rawBaseOffset) {
                    return new LanRemote.RawChunk(rawBuffer.toString(), end, true);
                }
                if (since >= end) return null;
            }
            int from = (int) (since - rawBaseOffset);
            return new LanRemote.RawChunk(rawBuffer.substring(from), end, false);
        }
    }

    @Override public int ptyCols() { return ptyCols; }
    @Override public void resizePty(final int cols, final int rows) {
        if (cols == ptyCols && rows == ptyRows) return;
        ptyCols = cols;
        getSharedPreferences("tvssh", MODE_PRIVATE).edit()
                .putInt("pty_cols", cols).putInt("pty_rows", rows).apply();
        ui.post(new Runnable() {
            @Override public void run() { applySettings(); }
        });
        ptyRows = rows;
        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    ChannelShell ch = channel;
                    if (ch != null && ch.isConnected()) ch.setPtySize(cols, rows, 0, 0);
                } catch (Exception ignored) {}
            }
        });
    }

    /** 去掉 ANSI 颜色/光标控制序列，处理退格与回车覆写（进度条）。 */
    private void appendTerminal(String text) {
        synchronized (buffer) {
            appendTerminalLocked(text);
        }
        terminalVersion++;
    }


    /** 把同色字符段写入 buffer 并挂颜色 Span。 */
    private void flushRun() {
        if (runBuf.length() == 0) return;
        int start = buffer.length();
        buffer.append(runBuf);
        int end = buffer.length();
        runBuf.setLength(0);
        if (sgrFg != -1) {
            buffer.setSpan(new android.text.style.ForegroundColorSpan(sgrFg),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (sgrBg != -1) {
            buffer.setSpan(new android.text.style.BackgroundColorSpan(sgrBg),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (sgrBold) {
            buffer.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void applySgr(String ps) {
        if (ps.length() == 0) ps = "0";
        String[] parts = ps.split(";");
        for (int i = 0; i < parts.length; i++) {
            int code;
            try { code = parts[i].length() == 0 ? 0 : Integer.parseInt(parts[i]); }
            catch (NumberFormatException e) { continue; }
            if (code == 0) { sgrFg = -1; sgrBg = -1; sgrBold = false; }
            else if (code == 1) sgrBold = true;
            else if (code == 22) sgrBold = false;
            else if (code >= 30 && code <= 37) sgrFg = ANSI16[code - 30];
            else if (code == 39) sgrFg = -1;
            else if (code >= 40 && code <= 47) sgrBg = ANSI16[code - 40];
            else if (code == 49) sgrBg = -1;
            else if (code >= 90 && code <= 97) sgrFg = ANSI16[code - 90 + 8];
            else if (code >= 100 && code <= 107) sgrBg = ANSI16[code - 100 + 8];
            else if ((code == 38 || code == 48) && i + 1 < parts.length) {
                boolean fg = code == 38;
                int mode = parseIntSafe(parts[i + 1]);
                if (mode == 5 && i + 2 < parts.length) {
                    int n = parseIntSafe(parts[i + 2]);
                    if (fg) sgrFg = xterm256(n); else sgrBg = xterm256(n);
                    i += 2;
                } else if (mode == 2 && i + 4 < parts.length) {
                    int r = parseIntSafe(parts[i + 2]);
                    int g = parseIntSafe(parts[i + 3]);
                    int b = parseIntSafe(parts[i + 4]);
                    int col = 0xFF000000 | (r << 16) | (g << 8) | b;
                    if (fg) sgrFg = col; else sgrBg = col;
                    i += 4;
                }
            }
        }
    }

    private int parseIntSafe(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    private int xterm256(int n) {
        if (n < 16) return ANSI16[Math.max(0, n)];
        if (n >= 232) {
            int v = 8 + (n - 232) * 10;
            return 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        n -= 16;
        int r = n / 36, g = (n % 36) / 6, b = n % 6;
        r = r == 0 ? 0 : 55 + r * 40;
        g = g == 0 ? 0 : 55 + g * 40;
        b = b == 0 ? 0 : 55 + b * 40;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void appendTerminalLocked(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (ansiState) {
                case 1: // ESC 之后
                    if (c == '[') { ansiState = 2; csiParams.setLength(0); }
                    else if (c == ']') ansiState = 3;              // OSC
                    else if (c == 'P' || c == '_' || c == '^' || c == 'X') ansiState = 5; // DCS/APC/PM/SOS
                    else if (c == '(' || c == ')' || c == '*' || c == '+') ansiState = 7; // 字符集
                    else ansiState = 0;                            // ESC =、ESC > 等单字符序列
                    break;
                case 2: // CSI：参数/中间字节，直到 final byte 0x40-0x7E
                    if (c >= 0x40 && c <= 0x7E) {
                        if (c == 'J') { // 清屏：同步清掉电视 buffer
                            String ps = csiParams.toString();
                            if (ps.equals("2") || ps.equals("3")) {
                                runBuf.setLength(0);
                                buffer.clear();
                            }
                        } else if (c == 'm') { // SGR 颜色
                            flushRun();
                            applySgr(csiParams.toString());
                        } else if (c == 'K') { // 擦除当前行（TUI 重绘 eraseLines）
                            flushRun();
                            int idx = buffer.toString().lastIndexOf("\n");
                            buffer.delete(idx + 1, buffer.length());
                        } else if (c == 'h' || c == 'l') { // 私有模式：备用屏幕等
                            String ps = csiParams.toString();
                            if (ps.contains("1049") || ps.contains("1047")
                                    || ps.equals("?47")) {
                                // vim/top/htop/less/tmux 全屏程序进出备用屏幕：清屏重绘
                                flushRun();
                                buffer.clear();
                                altScreen = c == 'h';
                            }
                        } else if (c == 'H' || c == 'f') { // 光标定位
                            if (altScreen) {
                                String ps = csiParams.toString();
                                if (ps.isEmpty() || ps.equals("1;1") || ps.equals("0;0")) {
                                    flushRun();
                                    buffer.clear();
                                }
                            }
                        } else if (c == 'C') { // 光标右移：补空格
                            int n = parseIntSafe(csiParams.toString());
                            for (int k = 0; k < Math.max(1, n); k++) runBuf.append(' ');
                        } else if (c == 'D') { // 光标左移：删字符
                            flushRun();
                            int n = Math.max(1, parseIntSafe(csiParams.toString()));
                            int del = Math.min(n, buffer.length());
                            if (del > 0) buffer.delete(buffer.length() - del, buffer.length());
                        } else if (c == 'G') { // 光标到列：补齐/截断当前行
                            flushRun();
                            int col = Math.max(1, parseIntSafe(csiParams.toString()));
                            String cur = buffer.toString();
                            int lineStart = cur.lastIndexOf("\n") + 1;
                            int lineLen = cur.length() - lineStart;
                            if (lineLen < col - 1) {
                                for (int k = lineLen; k < col - 1; k++) runBuf.append(' ');
                            } else if (lineLen > col - 1) {
                                buffer.delete(lineStart + col - 1, buffer.length());
                            }
                        } else if (c == 'P' || c == 'X') { // 删除/擦除字符
                            flushRun();
                            int n = Math.max(1, parseIntSafe(csiParams.toString()));
                            int del = Math.min(n, buffer.length());
                            if (del > 0) buffer.delete(buffer.length() - del, buffer.length());
                            if (c == 'X') {
                                for (int k = 0; k < n; k++) runBuf.append(' ');
                            }
                        } else if (c == 'L') { // 插入行
                            runBuf.append('\n');
                        } else if (c == 'A') { // 光标上移 n 行：截掉最后 n 行等待重写
                            flushRun();
                            int n = parseIntSafe(csiParams.toString());
                            if (n <= 0) n = 1;
                            for (int k = 0; k < n; k++) {
                                String cur = buffer.toString();
                                int end = cur.endsWith("\n") ? cur.length() - 1 : cur.length();
                                int idx = cur.lastIndexOf("\n", Math.max(0, end - 1));
                                buffer.delete(idx + 1, buffer.length());
                                if (idx < 0) break;
                            }
                        }
                        ansiState = 0;
                    } else {
                        if (csiParams.length() < 32) csiParams.append(c);
                    }
                    break;
                case 3: // OSC，直到 BEL 或 ESC\
                    if (c == '\u0007') ansiState = 0;
                    else if (c == '\u001B') ansiState = 4;
                    break;
                case 4:
                    ansiState = 0;
                    break;
                case 5: // DCS/APC 等字符串，直到 ESC\ 或 BEL
                    if (c == '\u0007') ansiState = 0;
                    else if (c == '\u001B') ansiState = 6;
                    break;
                case 6:
                    ansiState = 0;
                    break;
                case 7: // 字符集选择，吃掉一个字符
                    ansiState = 0;
                    break;
                default:
                    if (c == '\u001B') {
                        ansiState = 1;
                    } else if (c == '\u0007') {
                        // 响铃，忽略
                    } else if (c == '\b' || c == '\u007F') {
                        if (runBuf.length() > 0) {
                            runBuf.deleteCharAt(runBuf.length() - 1);
                        } else {
                            int len = buffer.length();
                            if (len > 0 && buffer.charAt(len - 1) != '\n') {
                                buffer.delete(len - 1, len);
                            }
                        }
                    } else if (c == '\r') {
                        // 不能立刻删行：输出行尾是 \r\n，立刻删会把整行输出抹掉（v1.3.0 电视空白的根因）
                        pendingCr = true;
                    } else if (c == '\n') {
                        pendingCr = false;
                        runBuf.append('\n');
                    } else {
                        if (pendingCr) {
                            // \r 后跟可打印字符 = 覆写当前行（ZLE 重绘、进度条）
                            runBuf.setLength(0);
                            int idx = buffer.toString().lastIndexOf("\n");
                            buffer.delete(idx + 1, buffer.length());
                            pendingCr = false;
                        }
                        runBuf.append(c);
                    }
            }
        }
        flushRun();
        if (buffer.length() > 150000) {
            int cut = buffer.toString().indexOf("\n", 50000);
            if (cut > 0) buffer.delete(0, cut + 1);
        }
        scheduleRender();
        refreshStatusThrottled();
        if (autoScroll) scrollToBottom();
    }


    /** 高频输出时合并渲染（最多约 20fps），避免大输出卡死电视。 */
    private void scheduleRender() {
        long now = System.currentTimeMillis();
        if (now - lastRenderAt >= 50) {
            lastRenderAt = now;
            renderTerminal();
        } else if (!renderPending) {
            renderPending = true;
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    renderPending = false;
                    lastRenderAt = System.currentTimeMillis();
                    renderTerminal();
                    if (autoScroll) scrollToBottom();
                }
            }, 50);
        }
    }

    /** 渲染终端文本 + 末尾白色闪烁块光标（与手机 xterm 一致）。 */
    private void renderTerminal() {
        if (terminalView == null) return;
        android.text.SpannableStringBuilder out;
        synchronized (buffer) {
            out = new android.text.SpannableStringBuilder(buffer);
        }
        int start = out.length();
        out.append("\u00A0");
        if (cursorOn) {
            out.setSpan(new android.text.style.BackgroundColorSpan(0xFFFFFFFF),
                    start, start + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int scrollY = terminalScroll == null ? 0 : terminalScroll.getScrollY();
        terminalView.setText(out, android.widget.TextView.BufferType.SPANNABLE);
        if (!autoScroll && terminalScroll != null) {
            final int y = scrollY;
            terminalScroll.post(new Runnable() {
                @Override public void run() { terminalScroll.scrollTo(0, y); }
            });
        }
    }

    private void scrollToBottom() {
        terminalScroll.post(new Runnable() {
            @Override public void run() {
                terminalScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    // ------------------------------------------------------------------ 生命周期
    @Override
    public void onBackPressed() {
        if (connected || connecting) {
            Ui.showBlur(new AlertDialog.Builder(this)
                    .setTitle("断开连接？")
                    .setMessage("当前 SSH 还连着，返回会断开。")
                    .setPositiveButton("断开并返回", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            disconnect(false);
                            finish();
                        }
                    })
                    .setNegativeButton("继续使用", null)
                    );
        } else {
            super.onBackPressed();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        ui.removeCallbacks(cursorBlink);
        cursorOn = true;
        renderTerminal();
        ui.postDelayed(cursorBlink, 530);
    }

    @Override protected void onPause() {
        super.onPause();
        ui.removeCallbacks(cursorBlink);
    }

    @Override protected void onDestroy() {
        LanRemote.clearBridge(this);
        super.onDestroy();
        try { if (channel != null) channel.disconnect(); } catch (Exception ignored) {}
        try { if (session != null) session.disconnect(); } catch (Exception ignored) {}
        io.shutdownNow();
    }

    // ------------------------------------------------------------------ 主机指纹 TOFU
    private class TofuHostKeyRepository implements HostKeyRepository {
        private String keyId(String host) { return host; }

        @Override public int check(String host, byte[] key) {
            String stored = HostStore.knownHostKey(TerminalActivity.this, keyId(host));
            if (stored == null) return NOT_INCLUDED;
            String now = Base64.encodeToString(key, Base64.NO_WRAP);
            return stored.equals(now) ? OK : CHANGED;
        }

        @Override public void add(HostKey hostkey, UserInfo ui) {
            try {
                // HostKey.getKey() 本身就是 Base64 字符串，与 check() 里的编码一致
                HostStore.saveKnownHostKey(TerminalActivity.this,
                        keyId(hostkey.getHost()), hostkey.getKey());
            } catch (Exception ignored) {}
        }

        @Override public void remove(String host, String type) {}
        @Override public void remove(String host, String type, byte[] key) {}
        @Override public String getKnownHostsRepositoryID() { return "tvssh-known-hosts"; }
        @Override public HostKey[] getHostKey() { return new HostKey[0]; }
        @Override public HostKey[] getHostKey(String host, String type) { return new HostKey[0]; }
    }

    // ------------------------------------------------------------------ 交互提示（在连接线程阻塞等待用户选择）
    private class TvUserInfo implements UserInfo, UIKeyboardInteractive {
        private volatile String promptedPassword;

        @Override public String getPassphrase() { return host.passphrase; }

        @Override public String getPassword() {
            return promptedPassword != null ? promptedPassword : host.password;
        }

        @Override public boolean promptPassword(String message) {
            if (!host.password.isEmpty()) return true;
            String input = promptText("输入密码", message, true);
            if (input == null) return false;
            promptedPassword = input;
            return true;
        }

        @Override public boolean promptPassphrase(String message) {
            return !host.passphrase.isEmpty();
        }

        @Override public boolean promptYesNo(final String message) {
            final CountDownLatch latch = new CountDownLatch(1);
            final boolean[] result = new boolean[]{false};
            ui.post(new Runnable() {
                @Override public void run() {
                    boolean changed = message.contains("WARNING")
                            || message.contains("has changed");
                    Ui.showBlur(new AlertDialog.Builder(TerminalActivity.this)
                            .setTitle(changed ? "⚠ 服务器指纹已变化" : "确认服务器指纹")
                            .setMessage(message + (changed
                                    ? "\n\n指纹和上次不一样，可能是服务器重装，也可能是中间人攻击。不确定就选「拒绝」。"
                                    : "\n\n第一次连接这台服务器，确认指纹无误后选「信任并连接」，之后会自动核对。"))
                            .setPositiveButton(changed ? "仍要连接" : "信任并连接",
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) {
                                            result[0] = true;
                                            latch.countDown();
                                        }
                                    })
                            .setNegativeButton("拒绝", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    result[0] = false;
                                    latch.countDown();
                                }
                            })
                            .setCancelable(false)
                            );
                }
            });
            try { latch.await(); } catch (InterruptedException e) { return false; }
            return result[0];
        }

        @Override public void showMessage(final String message) {
            ui.post(new Runnable() {
                @Override public void run() { appendText("\n[服务器] " + message + "\n"); }
            });
        }

        @Override
        public String[] promptKeyboardInteractive(String destination, String name,
                                                  String instruction, String[] prompt,
                                                  boolean[] echo) {
            String[] answers = new String[prompt.length];
            for (int i = 0; i < prompt.length; i++) {
                if (!host.password.isEmpty() && prompt[i].toLowerCase().contains("password")) {
                    answers[i] = host.password;
                } else {
                    String input = promptText("服务器询问", prompt[i], !echo[i]);
                    if (input == null) return null;
                    answers[i] = input;
                }
            }
            return answers;
        }

        private String promptText(final String title, final String message,
                                  final boolean secret) {
            final CountDownLatch latch = new CountDownLatch(1);
            final String[] result = new String[]{null};
            ui.post(new Runnable() {
                @Override public void run() {
                    final EditText input = Ui.input(TerminalActivity.this, "",
                            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                                    | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0));
                    LinearLayout box = new LinearLayout(TerminalActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(Ui.dp(TerminalActivity.this, 24), Ui.dp(TerminalActivity.this, 8),
                            Ui.dp(TerminalActivity.this, 24), 0);
                    box.addView(input);
                    AlertDialog dialog = new AlertDialog.Builder(TerminalActivity.this)
                            .setTitle(title)
                            .setMessage(message)
                            .setView(box)
                            .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    result[0] = input.getText().toString();
                                    latch.countDown();
                                }
                            })
                            .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    result[0] = null;
                                    latch.countDown();
                                }
                            })
                            .setCancelable(false)
                            .create();
                    dialog.show(); Ui.blurDialog(dialog);
                    input.requestFocus();
                }
            });
            try { latch.await(); } catch (InterruptedException e) { return null; }
            return result[0];
        }
    }
}
