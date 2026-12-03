package vn.tvviet.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;

/**
 * Màn hình chính: giao diện chọn kênh (HTML trong assets) chạy trong WebView,
 * điều khiển hoàn toàn bằng remote. Khi chọn kênh, mở PlayerActivity (ExoPlayer).
 */
public class MainActivity extends Activity {

    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#07080C"));
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // không rời khỏi giao diện ứng dụng
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidTV");
        web.loadUrl("file:///android_asset/index.html");

        setContentView(web);
        web.requestFocus(View.FOCUS_DOWN);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web == null) return;
        web.onResume();
        web.requestFocus();
        if (PlayerActivity.DIRTY) {
            PlayerActivity.DIRTY = false;
            String favs = new JSONArray(PlayerActivity.FAVS).toString();
            String played = new JSONArray(PlayerActivity.PLAYED).toString();
            web.evaluateJavascript("window.tvSync&&tvSync(" + favs + "," + played + ")", null);
        } else {
            web.evaluateJavascript("window.tvResume&&tvResume()", null);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) web.onPause();
    }

    /** Nút Quay lại trên remote được chuyển cho giao diện xử lý (đóng hộp thoại, về trang chủ, hỏi thoát…). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP && web != null) {
                web.evaluateJavascript("window.tvBack?tvBack():false", value -> {
                    if (!"true".equals(value)) finish();
                });
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    /** Cầu nối JavaScript ↔ Android. */
    private class Bridge {
        @JavascriptInterface
        public void play(String listJson, int index, String favJson) {
            runOnUiThread(() -> {
                try {
                    PlayerActivity.LIST = new JSONArray(listJson);
                    PlayerActivity.START = index;
                    PlayerActivity.FAVS.clear();
                    JSONArray f = new JSONArray(favJson);
                    for (int i = 0; i < f.length(); i++) PlayerActivity.FAVS.add(f.getString(i));
                    PlayerActivity.PLAYED.clear();
                    startActivity(new Intent(MainActivity.this, PlayerActivity.class));
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void exit() {
            runOnUiThread(MainActivity.this::finish);
        }

        @JavascriptInterface
        public String version() {
            return BuildConfig.VERSION_NAME;
        }
    }
}
