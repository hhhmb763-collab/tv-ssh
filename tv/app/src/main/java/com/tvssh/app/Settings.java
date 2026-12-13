package com.tvssh.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 可自定义显示设置：终端字号（默认调大）、底部输入/命令区大小（默认调小）、
 * 快捷键行与常用命令行显隐。遥控器方向键选滑杆、左右键调节，实时生效并保存。
 */
final class Settings {
    private static final String PREFS = "tvssh_settings";

    int terminalFontSp;   // 14–40，默认 24（电视终端显示大一点）
    int bottomScale;      // 70–130 %，默认 85（底部框和命令显示小一点）
    boolean showQuickKeys;
    boolean showCommonCmds;
    boolean terminalOnly; // 纯终端显示：只看输出，隐藏顶栏/快捷键/命令/输入框
    boolean autoFit;      // 字号自动铺满屏幕宽度

    private Settings() {}

    static Settings load(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Settings s = new Settings();
        s.terminalFontSp = clamp(p.getInt("terminalFontSp", 24), 14, 40);
        s.bottomScale = clamp(p.getInt("bottomScale", 85), 70, 130);
        s.showQuickKeys = p.getBoolean("showQuickKeys", true);
        s.showCommonCmds = p.getBoolean("showCommonCmds", true);
        s.terminalOnly = p.getBoolean("terminalOnly", false);
        s.autoFit = p.getBoolean("autoFit3", true); // 电视字号自适应铺满，与手机字号分开
        return s;
    }

    void save(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("terminalFontSp", terminalFontSp)
                .putInt("bottomScale", bottomScale)
                .putBoolean("showQuickKeys", showQuickKeys)
                .putBoolean("showCommonCmds", showCommonCmds)
                .putBoolean("terminalOnly", terminalOnly)
                .putBoolean("autoFit3", autoFit)
                .apply();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    float bottomFactor() {
        return bottomScale / 100f;
    }

    /** 设置弹窗：onChanged 在每次调整后回调，调用方实时刷新界面。 */
    static void showDialog(final Activity activity, final Runnable onChanged) {
        final Settings s = load(activity);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(activity, 32), Ui.dp(activity, 16),
                Ui.dp(activity, 32), Ui.dp(activity, 16));
        scroll.addView(box, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final CheckBox terminalOnlyCheck = new CheckBox(activity);
        terminalOnlyCheck.setText("纯终端显示（只看终端输出，隐藏顶栏/命令/输入框）");
        terminalOnlyCheck.setTextSize(18);
        terminalOnlyCheck.setTextColor(Ui.TEXT);
        terminalOnlyCheck.setChecked(s.terminalOnly);
        terminalOnlyCheck.setFocusable(true);
        box.addView(terminalOnlyCheck);
        box.addView(Ui.text(activity,
                "电视上不用输入、只看输出时开启；输入交给手机遥控。"
                        + "开启后按遥控器菜单键可重新打开设置关闭它。",
                14, Ui.MUTED, false),
                Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 4, 0, 0));

        final TextView fontLabel = Ui.text(activity, "", 19, Ui.TEXT, true);
        box.addView(fontLabel, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 0));
        SeekBar fontBar = new SeekBar(activity);
        fontBar.setMax(40 - 14);
        fontBar.setProgress(s.terminalFontSp - 14);
        fontBar.setFocusable(true);
        box.addView(fontBar, Ui.lpMargins(activity, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 4));
        box.addView(Ui.text(activity, "方向键选中滑杆后，左右键调节", 14, Ui.MUTED, false));

        final TextView bottomLabel = Ui.text(activity, "", 19, Ui.TEXT, true);
        box.addView(bottomLabel, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 0));
        SeekBar bottomBar = new SeekBar(activity);
        bottomBar.setMax(130 - 70);
        bottomBar.setProgress(s.bottomScale - 70);
        bottomBar.setFocusable(true);
        box.addView(bottomBar, Ui.lpMargins(activity, ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 4));
        box.addView(Ui.text(activity, "影响底部输入框、快捷键和常用命令按钮的大小",
                14, Ui.MUTED, false));

        final CheckBox quickCheck = new CheckBox(activity);
        quickCheck.setText("显示快捷键行（Ctrl+C、Tab、方向键…）");
        quickCheck.setTextSize(18);
        quickCheck.setTextColor(Ui.TEXT);
        quickCheck.setChecked(s.showQuickKeys);
        quickCheck.setFocusable(true);
        box.addView(quickCheck, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 24, 0, 0));

        final CheckBox commonCheck = new CheckBox(activity);
        commonCheck.setText("显示常用命令行（ls -la、df -h…）");
        commonCheck.setTextSize(18);
        commonCheck.setTextColor(Ui.TEXT);
        commonCheck.setChecked(s.showCommonCmds);
        commonCheck.setFocusable(true);
        box.addView(commonCheck, Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 12, 0, 0));

        final Runnable refreshLabels = new Runnable() {
            @Override public void run() {
                fontLabel.setText("终端字号：" + s.terminalFontSp + " sp");
                bottomLabel.setText("底部输入/命令区大小：" + s.bottomScale + "%");
            }
        };
        refreshLabels.run();

        final Runnable apply = new Runnable() {
            @Override public void run() {
                s.save(activity);
                refreshLabels.run();
                if (onChanged != null) onChanged.run();
            }
        };

        fontBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                s.terminalFontSp = progress + 14;
                apply.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        bottomBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                s.bottomScale = progress + 70;
                apply.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        terminalOnlyCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.terminalOnly = terminalOnlyCheck.isChecked();
                apply.run();
            }
        });
        quickCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.showQuickKeys = quickCheck.isChecked();
                apply.run();
            }
        });
        commonCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.showCommonCmds = commonCheck.isChecked();
                apply.run();
            }
        });

        final CheckBox autoFitCheck = new CheckBox(activity);
        autoFitCheck.setText("自适应显示（列数/行数按电视屏幕，字号独立调）");
        autoFitCheck.setTextSize(18);
        autoFitCheck.setTextColor(Ui.TEXT);
        autoFitCheck.setChecked(s.autoFit);
        autoFitCheck.setFocusable(true);
        autoFitCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                s.autoFit = autoFitCheck.isChecked();
                apply.run();
            }
        });
        box.addView(autoFitCheck, Ui.lpMargins(activity,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 20, 0, 0));

        android.widget.Button trustedBtn = Ui.button(activity,
                "信任设备（" + LanRemote.trustedCount() + "）· 查看 / 取消信任");
        trustedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                LanRemote.showTrustedDialog(activity);
            }
        });
        box.addView(trustedBtn, Ui.lpMargins(activity,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, 28, 0, 0));
        box.addView(Ui.text(activity,
                "首次连接时选「允许并信任」的手机，以后连接不再需要电视确认；"
                        + "取消信任后该手机下次连接需重新确认。",
                14, Ui.MUTED, false),
                Ui.lpMargins(activity, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 0, 8, 0, 0));

        Ui.showBlur(new AlertDialog.Builder(activity)
                .setTitle("设置")
                .setView(scroll)
                .setPositiveButton("完成", null)
                );
        terminalOnlyCheck.requestFocus();
    }
}
