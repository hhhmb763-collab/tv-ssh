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
 * Google Material Design 3（MD3）深色配色与组件规范实现：
 * 官方 baseline dark color scheme 色板、MD3 形状（按钮全圆角 / 卡片 16dp /
 * 输入框 4dp）、Filled / Filled Tonal / Outlined 按钮、Assist Chip、
 * Outlined Text Field。纯原生 View 手工实现，不引入 Material Components
 * 大库，APK 保持小体积、arm32 电视流畅；视觉与交互遵循 MD3 规范，
 * 焦点态用 MD3 focus indicator（primary 色 3dp 描边）适配遥控器。
 */
final class Ui {
    // ---- MD3 baseline dark scheme 色板 ----
    static final int BG = Color.parseColor("#141218");                    // surface
    static final int SURFACE = Color.parseColor("#211F26");               // surfaceContainer
    static final int SURFACE_HIGH = Color.parseColor("#2B2930");          // surfaceContainerHigh
    static final int SURFACE_FOCUSED = Color.parseColor("#4F378B");       // primaryContainer
    static final int PRIMARY = Color.parseColor("#D0BCFF");               // primary
    static final int ON_PRIMARY = Color.parseColor("#381E72");            // onPrimary
    static final int PRIMARY_CONTAINER = Color.parseColor("#4F378B");     // primaryContainer
    static final int ON_PRIMARY_CONTAINER = Color.parseColor("#EADDFF");  // onPrimaryContainer
    static final int SECONDARY_CONTAINER = Color.parseColor("#4A4458");   // secondaryContainer
    static final int ON_SECONDARY_CONTAINER = Color.parseColor("#E8DEF8");
    static final int ACCENT = PRIMARY;
    static final int GREEN = Color.parseColor("#A6D8A8");
    static final int RED = Color.parseColor("#F2B8B5");                   // error
    static final int ERROR_CONTAINER = Color.parseColor("#8C1D18");       // errorContainer
    static final int TEXT = Color.parseColor("#E6E0E9");                  // onSurface
    static final int MUTED = Color.parseColor("#CAC4D0");                 // onSurfaceVariant
    static final int OUTLINE = Color.parseColor("#938F99");               // outline
    static final int OUTLINE_VARIANT = Color.parseColor("#49454F");       // outlineVariant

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
     * MD3 状态层 + 焦点指示器：常态给定容器色，焦点时容器提亮并加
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

    /** MD3 Outlined 容器（chip / outlined button / 输入框）：透明底 + outline 描边。 */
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
        // MD3 按钮形状：full corner radius（药丸形）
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
        normal.setCornerRadius(dp(c, 4));
        normal.setStroke(dp(c, 1), OUTLINE);

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(SURFACE_HIGH);
        focused.setCornerRadius(dp(c, 4));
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
}
