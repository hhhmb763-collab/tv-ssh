package com.tvssh.app;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

/** 新增 / 编辑主机：大输入框，方向键逐项移动，OK 弹出电视键盘。 */
public class EditHostActivity extends Activity {

    static final String EXTRA_HOST_ID = "host_id";

    private HostStore.Host host;
    private EditText nameInput, hostInput, portInput, userInput;
    private EditText passwordInput, keyInput, passphraseInput, startupInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String id = getIntent().getStringExtra(EXTRA_HOST_ID);
        host = HostStore.findById(this, id);
        boolean isNew = host == null;
        if (isNew) host = new HostStore.Host();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 56), Ui.dp(this, 32), Ui.dp(this, 56), Ui.dp(this, 40));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(Ui.text(this, isNew ? "新增主机" : "编辑主机", 34, Ui.TEXT, true));
        root.addView(Ui.text(this, "方向键移动 · OK 键在输入框上打开键盘 · 带 * 为必填",
                16, Ui.MUTED, false),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 6, 0, 20));

        nameInput = addField(root, "名称（可选，如：家里NAS）", "给这台机器起个名字",
                InputType.TYPE_CLASS_TEXT, host.name);
        hostInput = addField(root, "主机 IP / 域名 *", "例如 192.168.1.10 或 example.com",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, host.host);
        portInput = addField(root, "端口 *", "22",
                InputType.TYPE_CLASS_NUMBER, String.valueOf(host.port));
        userInput = addField(root, "用户名 *", "例如 root / ubuntu / pi",
                InputType.TYPE_CLASS_TEXT, host.user);
        passwordInput = addField(root, "密码（用私钥可留空）", "留空则连接时再输入",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, host.password);

        // 私钥多行输入
        root.addView(Ui.text(this, "私钥（可选，粘贴 OpenSSH 私钥全文）", 18, Ui.TEXT, true),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 18, 0, 8));
        keyInput = new EditText(this);
        keyInput.setHint("-----BEGIN OPENSSH PRIVATE KEY-----\n……\n-----END OPENSSH PRIVATE KEY-----");
        keyInput.setHintTextColor(Ui.MUTED);
        keyInput.setTextColor(Ui.TEXT);
        keyInput.setTextSize(14);
        keyInput.setTypeface(android.graphics.Typeface.MONOSPACE);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keyInput.setSingleLine(false);
        keyInput.setMinLines(4);
        keyInput.setMaxLines(8);
        keyInput.setGravity(Gravity.TOP | Gravity.START);
        keyInput.setBackground(Ui.outlinedBg(this, 4));
        keyInput.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        keyInput.setText(host.privateKey);
        root.addView(keyInput, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        passphraseInput = addField(root, "私钥口令（私钥有口令才填）", "没有就留空",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, host.passphrase);
        startupInput = addField(root, "连接后自动执行（可选）", "例如 cd /srv && ls -la",
                InputType.TYPE_CLASS_TEXT, host.startupCommand);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);

        Button save = Ui.accentButton(this, "💾 保存");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });
        buttons.addView(save, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        Button cancel = Ui.button(this, "取消");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        buttons.addView(cancel, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 14, 0, 0, 0));

        root.addView(buttons, Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 30, 0, 0));

        root.addView(Ui.text(this, "密码与私钥会用系统 KeyStore 加密后保存在本机，不会上传。",
                15, Ui.MUTED, false),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 16, 0, 0));

        setContentView(scroll);
        hostInput.requestFocus();
    }

    private EditText addField(LinearLayout root, String label, String hint,
                              int inputType, String value) {
        root.addView(Ui.text(this, label, 18, Ui.TEXT, true),
                Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 18, 0, 8));
        EditText e = Ui.input(this, hint, inputType);
        e.setText(value == null ? "" : value);
        root.addView(e, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private void save() {
        String hostname = hostInput.getText().toString().trim();
        String user = userInput.getText().toString().trim();
        String portText = portInput.getText().toString().trim();

        if (hostname.isEmpty()) {
            toast("请填主机 IP / 域名");
            hostInput.requestFocus();
            return;
        }
        if (user.isEmpty()) {
            toast("请填用户名");
            userInput.requestFocus();
            return;
        }
        int port;
        try {
            port = portText.isEmpty() ? 22 : Integer.parseInt(portText);
            if (port < 1 || port > 65535) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            toast("端口不对，应为 1–65535");
            portInput.requestFocus();
            return;
        }

        host.name = nameInput.getText().toString().trim();
        host.host = hostname;
        host.port = port;
        host.user = user;
        host.password = passwordInput.getText().toString();
        host.privateKey = keyInput.getText().toString().trim();
        host.passphrase = passphraseInput.getText().toString();
        host.startupCommand = startupInput.getText().toString().trim();

        HostStore.upsert(this, host);
        toast("已保存「" + host.displayName() + "」");
        finish();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
