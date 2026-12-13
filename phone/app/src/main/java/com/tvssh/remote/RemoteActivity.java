package com.tvssh.remote;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 遥控终端页：MD3 顶栏 + 内嵌电视端 Termux 风格网页终端，
 * 与电视、浏览器打开的同一链接实时同步。
 */
public class RemoteActivity extends Activity {

    static final String EXTRA_URL = "url";
    static final String EXTRA_NAME = "name";

    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        String name = getIntent().getStringExtra(EXTRA_NAME);
        if (url == null) {
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // MD3 Top App Bar（紧凑，终端尽量全屏）
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Ui.SURFACE);
        topBar.setPadding(Ui.dp(this, 6), Ui.dp(this, 4),
                Ui.dp(this, 10), Ui.dp(this, 4));

        Button back = Ui.outlinedButton(this, "←");
        back.setMinHeight(Ui.dp(this, 40));
        back.setMinWidth(0);
        back.setMinimumWidth(0);
        back.setTextSize(18);
        back.setPadding(Ui.dp(this, 14), Ui.dp(this, 4),
                Ui.dp(this, 14), Ui.dp(this, 4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        topBar.addView(back, new LinearLayout.LayoutParams(
                Ui.dp(this, 56), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = Ui.text(this, name == null ? "电视 SSH" : name,
                17, Ui.TEXT, true);
        title.setSingleLine(true);
        topBar.addView(title, Ui.lpMargins(this, 0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 12, 0, 0, 0));
        ((LinearLayout.LayoutParams) title.getLayoutParams()).weight = 1f;

        Button refresh = Ui.outlinedButton(this, "刷新");
        refresh.setMinHeight(Ui.dp(this, 40));
        refresh.setMinWidth(0);
        refresh.setMinimumWidth(0);
        refresh.setPadding(Ui.dp(this, 14), Ui.dp(this, 4),
                Ui.dp(this, 14), Ui.dp(this, 4));
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (webView != null) webView.reload();
            }
        });
        topBar.addView(refresh);
        root.addView(topBar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, int errorCode,
                                        String description, String failingUrl) {
                Toast.makeText(RemoteActivity.this,
                        "连不上电视，确认同一 Wi-Fi 且电视 SSH 在运行",
                        Toast.LENGTH_LONG).show();
            }
        });
        webView.setBackgroundColor(0xFF000000);
        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        webView.loadUrl(url);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
