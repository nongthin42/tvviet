package vn.tvviet.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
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

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Màn hình chính: giao diện chọn kênh (HTML trong assets) chạy trong WebView,
 * điều khiển hoàn toàn bằng remote. Khi chọn kênh, mở PlayerActivity (ExoPlayer).
 */
public class MainActivity extends Activity {

    private WebView web;
    private File pendingApk;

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
        if (pendingApk != null && canInstall()) {
            File f = pendingApk;
            pendingApk = null;
            install(f);
        }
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

    /* ---------------- Cập nhật ứng dụng ---------------- */

    private void js(String code) {
        runOnUiThread(() -> {
            if (web != null) web.evaluateJavascript(code, null);
        });
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void download(String url) {
        HttpURLConnection c = null;
        try {
            File dir = Build.VERSION.SDK_INT >= 24 ? new File(getCacheDir(), "update")
                    : new File(getExternalCacheDir() != null ? getExternalCacheDir() : getCacheDir(), "update");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("không tạo được thư mục tạm");
            File f = new File(dir, "BomTV.apk");

            // Theo các bước chuyển hướng của GitHub (github.com → máy chủ lưu file)
            String u = url;
            for (int i = 0; i < 6; i++) {
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "BomTV-Updater");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) throw new Exception("chuyển hướng không hợp lệ");
                    u = new URL(new URL(u), loc).toString();
                    continue;
                }
                if (code != 200) throw new Exception("máy chủ trả về lỗi " + code);
                break;
            }
            long total = c.getContentLength();
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                long done = 0;
                int n, last = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    int p = total > 0 ? (int) (done * 100 / total) : -1;
                    if (p != last) {
                        last = p;
                        js("window.tvUpdProgress&&tvUpdProgress(" + p + ")");
                    }
                }
            }
            js("window.tvUpdProgress&&tvUpdProgress(100)");
            runOnUiThread(() -> install(f));
        } catch (Exception e) {
            js("window.tvUpdError&&tvUpdError(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void install(File f) {
        if (!canInstall()) {
            pendingApk = f;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                js("window.tvUpdNeedPerm&&tvUpdNeedPerm()");
            } catch (ActivityNotFoundException e) {
                js("window.tvUpdNoPermScreen&&tvUpdNoPermScreen()");
            }
            return;
        }
        try {
            Uri uri = Build.VERSION.SDK_INT >= 24
                    ? FileProvider.getUriForFile(this, getPackageName() + ".files", f)
                    : Uri.fromFile(f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            js("window.tvUpdError&&tvUpdError(" + JSONObject.quote("không mở được trình cài đặt: " + e.getMessage()) + ")");
        }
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

        @JavascriptInterface
        public int versionCode() {
            return BuildConfig.VERSION_CODE;
        }

        @JavascriptInterface
        public void installUpdate(String url) {
            new Thread(() -> download(url), "bomtv-update").start();
        }
    }
}
