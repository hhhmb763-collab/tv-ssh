package com.tvssh.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Miuix（HyperOS）深色配色与组件规范实现：
 * 官方 baseline dark color scheme 色板、MD3 形状（按钮全圆角 / 卡片 16dp /
 * 输入框 4dp）、Filled / Filled Tonal / Outlined 按钮、Assist Chip、
 * Outlined Text Field。纯原生 View 手工实现，不引入 Material Components
 * 大库，APK 保持小体积、arm32 电视流畅；视觉与交互遵循 MD3 规范，
 * 焦点态用 MD3 focus indicator（primary 色 3dp 描边）适配遥控器。
 */
final class Ui {
    // ---- Miuix dark 色板（纯黑底/深灰卡片/HyperOS 蓝） ----
    static final int BG = Color.parseColor("#000000");                    // surface
    static final int SURFACE = Color.parseColor("#1C1C1E");               // surfaceContainer
    static final int SURFACE_HIGH = Color.parseColor("#2C2C2E");          // surfaceContainerHigh
    static final int SURFACE_FOCUSED = Color.parseColor("#0A3D91");       // primaryContainer
    static final int PRIMARY = Color.parseColor("#3482FF");               // primary
    static final int ON_PRIMARY = Color.parseColor("#FFFFFF");            // onPrimary
    static final int PRIMARY_CONTAINER = Color.parseColor("#0A3D91");     // primaryContainer
    static final int ON_PRIMARY_CONTAINER = Color.parseColor("#D6E6FF");  // onPrimaryContainer
    static final int SECONDARY_CONTAINER = Color.parseColor("#2C2C2E");   // secondaryContainer
    static final int ON_SECONDARY_CONTAINER = Color.parseColor("#E8E8E8");
    static final int ACCENT = PRIMARY;
    static final int GREEN = Color.parseColor("#30D158");
    static final int RED = Color.parseColor("#FF6961");                   // error
    static final int ERROR_CONTAINER = Color.parseColor("#5F1D1D");       // errorContainer
    static final int TEXT = Color.parseColor("#FFFFFF");                  // onSurface
    static final int MUTED = Color.parseColor("#A6A6A6");                 // onSurfaceVariant
    static final int OUTLINE = Color.parseColor("#48484A");               // outline
    static final int OUTLINE_VARIANT = Color.parseColor("#2C2C2E");       // outlineVariant

    private Ui() {}

    private static Typeface terminalTypeface;

    /**
     * 终端字体：内置 MesloLGS NF（Powerlevel10k 官方推荐的 Nerd Font），
     * zsh p10k 提示符的 Powerline 分隔符、Git/文件夹等图标都能正常显示，
     * 不会出现豆腐块。中文不在该字体内，系统会自动回退到电视自带中文字体。
     */
    static Typeface terminalTypeface(Context c) {
        if (terminalTypeface == null) {
            try {
                terminalTypeface = Typeface.createFromAsset(
                        c.getAssets(), "fonts/MesloLGS-NF-Regular.ttf");
                if (terminalTypeface == null) terminalTypeface = Typeface.MONOSPACE;
            } catch (Exception e) {
                terminalTypeface = Typeface.MONOSPACE;
            }
        }
        return terminalTypeface;
    }

    static int dp(Context c, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    /**
     * Miuix 状态层 + 焦点指示器：常态给定容器色，焦点时容器提亮并加
     * primary 色 3dp 描边（电视遥控器隔几米也能看清），按下时再压暗。
     */
    static StateListDrawable focusBg(Context c, int normalColor, int focusedColor, int radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalColor);
        normal.setCornerRadius(dp(c, radiusDp));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(focusedColor);
        focused.setCornerRadius(dp(c, radiusDp));
        focused.setStroke(dp(c, 3), PRIMARY);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(PRIMARY_CONTAINER);
        pressed.setCornerRadius(dp(c, radiusDp));
        pressed.setStroke(dp(c, 3), PRIMARY);

        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, normal);
        return s;
    }

    /** Miuix 描边容器（chip / outlined button / 输入框）：透明底 + outline 描边。 */
    static StateListDrawable outlinedBg(Context c, int radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.TRANSPARENT);
        normal.setCornerRadius(dp(c, radiusDp));
        normal.setStroke(dp(c, 1), OUTLINE);

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(PRIMARY_CONTAINER);
        focused.setCornerRadius(dp(c, radiusDp));
        focused.setStroke(dp(c, 3), PRIMARY);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(SECONDARY_CONTAINER);
        pressed.setCornerRadius(dp(c, radiusDp));
        pressed.setStroke(dp(c, 3), PRIMARY);

        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{android.R.attr.state_focused}, focused);
        s.addState(new int[]{}, normal);
        return s;
    }

    static GradientDrawable panelBg(Context c, int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** MD3 Filled Tonal Button：secondaryContainer 底、全圆角。 */
    static Button button(Context c, String label) {
        return button(c, label, SECONDARY_CONTAINER, PRIMARY_CONTAINER,
                ON_SECONDARY_CONTAINER);
    }

    /** MD3 Filled Button：primary 底、onPrimary 字、全圆角。 */
    static Button accentButton(Context c, String label) {
        Button b = button(c, label, PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY);
        // 焦点时底色变 primaryContainer，文字需同步变浅才看得清
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                ((Button) v).setTextColor(hasFocus ? ON_PRIMARY_CONTAINER : ON_PRIMARY);
                float s = hasFocus ? 1.04f : 1.0f;
                v.animate().scaleX(s).scaleY(s).setDuration(90).start();
            }
        });
        return b;
    }

    /** MD3 Outlined Button。 */
    static Button outlinedButton(Context c, String label) {
        Button b = baseButton(c, label, PRIMARY);
        b.setBackground(outlinedBg(c, 28));
        return b;
    }

    /** MD3 Assist Chip：outlined、全圆角、较矮，适合快捷键/常用命令一排。 */
    static Button chip(Context c, String label) {
        Button b = baseButton(c, label, TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setBackground(outlinedBg(c, 20));
        b.setMinHeight(dp(c, 46));
        b.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        return b;
    }

    static Button button(Context c, String label, int normal, int focused, int textColor) {
        Button b = baseButton(c, label, textColor);
        // Miuix 按钮形状：全圆角药丸形
        b.setBackground(focusBg(c, normal, focused, 28));
        return b;
    }

    private static Button baseButton(Context c, String label, int textColor) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        // MD3 label-large
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(textColor);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setFocusable(true);
        b.setClickable(true);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 22), dp(c, 10), dp(c, 22), dp(c, 10));
        b.setGravity(Gravity.CENTER);
        b.setStateListAnimator(null);
        b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                float s = hasFocus ? 1.04f : 1.0f;
                v.animate().scaleX(s).scaleY(s).setDuration(90).start();
            }
        });
        return b;
    }

    /** MD3 Outlined Text Field：4dp 圆角、outline 描边，焦点时 primary 2dp。 */
    static EditText input(Context c, String hint, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        // MD3 body-large
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        e.setInputType(inputType);
        e.setSingleLine(true);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.TRANSPARENT);
        normal.setCornerRadius(dp(c, 16));
        normal.setStroke(dp(c, 1), OUTLINE);

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(SURFACE_HIGH);
        focused.setCornerRadius(dp(c, 16));
        focused.setStroke(dp(c, 2), PRIMARY);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, focused);
        bg.addState(new int[]{}, normal);
        e.setBackground(bg);

        e.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        e.setMinHeight(dp(c, 58));
        e.setFocusable(true);
        return e;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lpMargins(Context c, int w, int h,
                                               int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    // ---- 模糊效果：Android 12（API 31）+ 使用系统模糊，低版本直接回退不使用 ----
    static boolean blurSupported() {
        return android.os.Build.VERSION.SDK_INT >= 31;
    }

    /** 弹窗背景模糊（毛玻璃）：API 31+ 开启窗口 blurBehind，低版本保持默认变暗。 */
    static void blurDialog(android.app.AlertDialog dialog) {
        if (!blurSupported() || dialog == null) return;
        try {
            android.view.Window w = dialog.getWindow();
            if (w == null) return;
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            try {
                lp.getClass().getField("blurBehindRadius")
                        .setInt(lp, dp(dialog.getContext(), 28));
            } catch (Exception ignored2) {}
            w.setAttributes(lp);
            w.setBackgroundBlurRadius(dp(dialog.getContext(), 28));
        } catch (Exception ignored) {}
    }

    static android.app.AlertDialog showBlur(android.app.AlertDialog.Builder b) {
        android.app.AlertDialog d = b.show();
        blurDialog(d);
        return d;
    }

    /** 给装饰性背景 View 加 RenderEffect 模糊，API 31 以下不处理（回退原样）。 */
    static void blurView(View v, float radiusDp) {
        if (!blurSupported() || v == null) return;
        try {
            float r = dp(v.getContext(), (int) radiusDp);
            v.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    r, r, android.graphics.Shader.TileMode.CLAMP));
        } catch (Exception ignored) {}
    }
}
