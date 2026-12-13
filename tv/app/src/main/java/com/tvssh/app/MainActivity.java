package com.tvssh.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 主机列表：遥控器方向键移动、OK 连接，全部大卡片大字号。 */
public class MainActivity extends Activity {

private LinearLayout listContainer;
private Button addButton;

@Override
protected void onCreate(Bundle savedInstanceState) {
super.onCreate(savedInstanceState);
getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
LanRemote.start(this);

ScrollView scroll = new ScrollView(this);
scroll.setBackgroundColor(Ui.BG);
scroll.setFillViewport(true);

LinearLayout root = new LinearLayout(this);
root.setOrientation(LinearLayout.VERTICAL);
// 电视过扫描安全区
root.setPadding(Ui.dp(this, 56), Ui.dp(this, 36), Ui.dp(this, 56), Ui.dp(this, 36));
scroll.addView(root, new ScrollView.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

LinearLayout header = new LinearLayout(this);
header.setOrientation(LinearLayout.HORIZONTAL);
header.setGravity(Gravity.CENTER_VERTICAL);

LinearLayout titles = new LinearLayout(this);
titles.setOrientation(LinearLayout.VERTICAL);
titles.addView(Ui.text(this, "电视 SSH", 38, Ui.TEXT, true));
titles.addView(Ui.text(this, "遥控器方向键选择 · OK 连接 · 也可手机扫码添加/连接主机",
17, Ui.MUTED, false));
header.addView(titles, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

addButton = Ui.accentButton(this, "＋ 新增主机");
addButton.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
startActivity(new Intent(MainActivity.this, EditHostActivity.class));
}
});
header.addView(addButton, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 16, 0, 0, 0));

Button scan = Ui.button(this, "手机扫码");
scan.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { LanRemote.showQrDialog(MainActivity.this); }
});
header.addView(scan, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12, 0, 0, 0));

Button settingsBtn = Ui.outlinedButton(this, "设置");
settingsBtn.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { Settings.showDialog(MainActivity.this, null); }
});
header.addView(settingsBtn, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12, 0, 0, 0));

Button help = Ui.outlinedButton(this, "使用说明");
help.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { showHelp();}
});
header.addView(help, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12, 0, 0, 0));

Button updateBtn = Ui.outlinedButton(this, "检查更新");
updateBtn.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { UpdateChecker.check(MainActivity.this, true); }
});
header.addView(updateBtn, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12, 0, 0, 0));

root.addView(header);
UpdateChecker.check(this, false);

listContainer = new LinearLayout(this);
listContainer.setOrientation(LinearLayout.VERTICAL);
root.addView(listContainer, Ui.lpMargins(this,
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 28, 0, 0));

setContentView(scroll);
}

@Override
protected void onResume() {
super.onResume();
LanRemote.setConnectHandler(new LanRemote.ConnectHandler() {
@Override public void onConnectRequest(final String hostId) {
runOnUiThread(new Runnable() {
@Override public void run() {
HostStore.Host h = HostStore.findById(MainActivity.this, hostId);
if (h != null) connect(h);
}
});
}
});
LanRemote.setHostsChangedHandler(new Runnable() {
@Override public void run() {
runOnUiThread(new Runnable() {
@Override public void run() { renderHosts(); }
});
}
});
renderHosts();
}

@Override
protected void onPause() {
super.onPause();
LanRemote.setConnectHandler(null);
LanRemote.setHostsChangedHandler(null);
}

@Override
protected void onDestroy() {
super.onDestroy();
if (isFinishing()) LanRemote.stop();
}

private void renderHosts() {
listContainer.removeAllViews();
List<HostStore.Host> hosts = HostStore.loadAll(this);

if (hosts.isEmpty()) {
LinearLayout empty = new LinearLayout(this);
empty.setOrientation(LinearLayout.VERTICAL);
empty.setGravity(Gravity.CENTER);
empty.setBackground(Ui.panelBg(this, Ui.SURFACE, 24));
empty.setPadding(Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32), Ui.dp(this, 48));
TextView t1 = Ui.text(this, "还没有主机", 26, Ui.TEXT, true);
t1.setGravity(Gravity.CENTER);
TextView t2 = Ui.text(this,
"按遥控器 OK 键点右上角「＋ 新增主机」，填服务器 IP、端口、用户名和密码即可。\n"
+ "也支持粘贴 OpenSSH 私钥登录。",
18, Ui.MUTED, false);
t2.setGravity(Gravity.CENTER);
empty.addView(t1);
empty.addView(t2, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 12, 0, 0));
listContainer.addView(empty);
addButton.requestFocus();
return;
}

View firstCard = null;
for (final HostStore.Host host: hosts) {
LinearLayout row = new LinearLayout(this);
row.setOrientation(LinearLayout.HORIZONTAL);
row.setGravity(Gravity.CENTER_VERTICAL);

LinearLayout info = new LinearLayout(this);
info.setOrientation(LinearLayout.VERTICAL);
info.setFocusable(true);
info.setClickable(true);
info.setBackground(Ui.focusBg(this, Ui.SURFACE, Ui.SURFACE_FOCUSED, 16));
info.setPadding(Ui.dp(this, 28), Ui.dp(this, 20), Ui.dp(this, 28), Ui.dp(this, 20));
info.addView(Ui.text(this, "🖥 " + host.displayName(), 27, Ui.TEXT, true));
info.addView(Ui.text(this, host.summary(), 18, Ui.MUTED, false),
Ui.lpMargins(this, ViewGroup.LayoutParams.WRAP_CONTENT,
ViewGroup.LayoutParams.WRAP_CONTENT, 0, 6, 0, 0));
info.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { connect(host);}
});
info.setOnFocusChangeListener(new View.OnFocusChangeListener() {
@Override public void onFocusChange(View v, boolean hasFocus) {
float s = hasFocus? 1.015f: 1.0f;
v.animate().scaleX(s).scaleY(s).setDuration(90).start();
}
});
row.addView(info, new LinearLayout.LayoutParams(
0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
if (firstCard == null) firstCard = info;

Button edit = Ui.button(this, "编辑");
edit.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) {
Intent i = new Intent(MainActivity.this, EditHostActivity.class);
i.putExtra(EditHostActivity.EXTRA_HOST_ID, host.id);
startActivity(i);
}
});
row.addView(edit, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, 14, 0, 0, 0));

Button delete = Ui.outlinedButton(this, "删除");
            delete.setTextColor(Ui.RED);
delete.setOnClickListener(new View.OnClickListener() {
@Override public void onClick(View v) { confirmDelete(host);}
});
row.addView(delete, Ui.lpMargins(this,
ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, 12, 0, 0, 0));

listContainer.addView(row, Ui.lpMargins(this,
ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, 0, 0, 16));
}
if (firstCard!= null) firstCard.requestFocus();
}


private void connect(HostStore.Host host) {
Intent i = new Intent(this, TerminalActivity.class);
i.putExtra(TerminalActivity.EXTRA_HOST_ID, host.id);
startActivity(i);
}

private void confirmDelete(final HostStore.Host host) {
Ui.showBlur(new AlertDialog.Builder(this)
.setTitle("删除主机？")
.setMessage("确定删除「" + host.displayName() + "」（" + host.summary() + "）吗？\n保存的密码/私钥会一并删除。")
.setPositiveButton("删除", new DialogInterface.OnClickListener() {
@Override public void onClick(DialogInterface d, int w) {
HostStore.delete(MainActivity.this, host.id);
Toast.makeText(MainActivity.this, "已删除", Toast.LENGTH_SHORT).show();
renderHosts();
}
})
.setNegativeButton("取消", null)
);
}

private void showHelp() {
Ui.showBlur(new AlertDialog.Builder(this)
.setTitle("使用说明")
.setMessage(
"\n"
+ "· 方向键移动焦点，紫色描边是当前选中项\n"
+ "· OK 键：打开 / 连接 / 在输入框上弹出电视键盘\n"
+ "· 返回键：上一页（终端里会先确认断开）\n\n"
+ "\n"
+ "· 电视自带键盘能打命令；接 USB / 蓝牙键盘打字更快，Enter 直接发送\n"
                        + "· 点「手机扫码」用手机网页添加主机、发命令，终端与电视实时同步\n"
+ "· 终端底部有 Ctrl+C、Tab 补全、方向键、常用命令等快捷按钮，不用打字也能操作\n"
+ "· sudo 等需要输密码时，先点「隐藏」再输入，屏幕上不显示\n\n"
+ "\n"
+ "· 密码和私钥用系统 KeyStore 加密保存，不备份、不上传\n"
+ "· 首次连接会显示服务器指纹请确认；之后指纹变化会警告\n\n"
+ "\n"
+ "· 纯 Java 实现（开源 JSch），arm32 / arm64 电视都能装\n"
+ "· 适合执行命令看输出；vim / top 等全屏程序显示不完整，可用 Ctrl+C 退出")
.setPositiveButton("知道了", null)
);
}
}
