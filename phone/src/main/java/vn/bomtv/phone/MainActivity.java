package vn.bomtv.phone;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Rational;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

/**
 * Bờm TV cho điện thoại Android.
 * Giao diện chọn kênh là index.html dùng chung với bản iOS (WebView),
 * trình phát là ExoPlayer nổi phía trên (mở rộng ở trên cùng / thu nhỏ ở dưới / toàn màn hình).
 */
public class MainActivity extends Activity implements TvPlayer.Listener {
    static final int NATIVE_API = 4;

    private FrameLayout root;
    private WebView web;
    private TvPlayer playerView;
    private boolean playerActive = false;
    private WebUpdater updater;
    private boolean loadedCached = false;
    private int loadedWebVersion = 0;
    private File pendingApk;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable readyTimeout = () -> {
        if (!loadedCached) return;
        updater.markBroken();
        loadPage();
    };

    private float dp() { return getResources().getDisplayMetrics().density; }
    private int dp(float v) { return Math.round(v * dp()); }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(TvPlayer.BG);
        getWindow().setNavigationBarColor(Color.parseColor("#121318"));
        updater = new WebUpdater(this);

        root = new FrameLayout(this);
        root.setBackgroundColor(TvPlayer.BG);

        web = new WebView(this);
        web.setBackgroundColor(TvPlayer.BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setSupportZoom(false);
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) openUrl(u.toString());
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame() && loadedCached) {
                    updater.markBroken();
                    h.post(MainActivity.this::loadPage);
                }
            }
        });
        web.addJavascriptInterface(new Bridge(), "BomAndroid");
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        playerView = new TvPlayer(this);
        playerView.listener = this;
        playerView.pipRequest = this::enterPip;
        playerView.setVisibility(View.GONE);
        playerView.setElevation(dp(8));
        root.addView(playerView, new FrameLayout.LayoutParams(1, 1));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) h.post(() -> layoutPlayer(false));
        });

        setContentView(root);
        loadPage();
    }

    private void loadPage() {
        String url = updater.pageUrl();
        loadedCached = updater.isCached(url);
        loadedWebVersion = loadedCached ? updater.cachedVersion() : updater.bundledVersion();
        web.loadUrl(url);
        h.removeCallbacks(readyTimeout);
        h.postDelayed(readyTimeout, 25000);
    }

    // ---------------- Bố cục trình phát ----------------

    private boolean isLandscape() { return root.getWidth() > root.getHeight(); }

    private int[] playerFrame() {
        int W = root.getWidth(), H = root.getHeight();
        if (playerView.pip || playerView.full) return new int[]{0, 0, W, H};
        if (playerView.mini) {
            int w = Math.min(W - dp(16), dp(440));
            return new int[]{W - dp(8) - w, H - dp(62 + 8 + 64), w, dp(64)};
        }
        int vh = Math.round(W * 9f / 16f);
        return new int[]{0, 0, W, vh + dp(62)};
    }

    private void layoutPlayer(boolean animated) {
        if (!playerActive || root.getWidth() == 0) return;
        boolean full = isLandscape() && !playerView.mini && !playerView.pip;
        if (full != playerView.full) {
            playerView.full = full;
            playerView.applyMode();
        }
        setImmersive(full || playerView.pip);
        int[] f = playerFrame();
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) playerView.getLayoutParams();
        if (animated) {
            float fromX = playerView.getX(), fromY = playerView.getY();
            p.width = f[2];
            p.height = f[3];
            p.leftMargin = f[0];
            p.topMargin = f[1];
            playerView.setLayoutParams(p);
            playerView.resetDrag();
            playerView.setTranslationX(fromX - f[0]);
            playerView.setTranslationY(fromY - f[1]);
            playerView.setAlpha(0.6f);
            playerView.animate().translationX(0).translationY(0).alpha(1f).setDuration(320)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        } else {
            p.width = f[2];
            p.height = f[3];
            p.leftMargin = f[0];
            p.topMargin = f[1];
            playerView.setLayoutParams(p);
        }
        sendInsets();
    }

    private void sendInsets() {
        int top = 0, bottom = 0;
        if (playerActive) {
            if (playerView.full || playerView.pip) return;
            if (playerView.mini) bottom = 72;
            else top = Math.round(playerFrame()[3] / dp());
        }
        js("window.bomNative&&bomNative.insets(" + top + "," + bottom + ")");
    }

    @SuppressWarnings("deprecation")
    private void setImmersive(boolean on) {
        View d = getWindow().getDecorView();
        if (on) {
            d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        } else {
            d.setSystemUiVisibility(0);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
    }

    private void rotate(boolean landscape) {
        setRequestedOrientation(landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        h.postDelayed(() -> layoutPlayer(false), 50);
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26 || !playerActive) return;
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build());
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (playerActive && playerView.isPlayingLike() && !playerView.mini) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration c) {
        super.onPictureInPictureModeChanged(inPip, c);
        playerView.pip = inPip;
        playerView.applyMode();
        h.postDelayed(() -> layoutPlayer(false), 30);
    }

    // ---------------- TvPlayer.Listener ----------------

    @Override
    public void onChannel(String key) {
        js("window.bomNative&&bomNative.channel(" + JSONObject.quote(key) + ")");
    }

    @Override
    public void onFav(String key, boolean on) {
        js("window.bomNative&&bomNative.fav(" + JSONObject.quote(key) + "," + on + ")");
    }

    @Override
    public void onModeRequest(boolean mini) {
        playerView.mini = mini;
        playerView.applyMode();
        playerView.haptic();
        layoutPlayer(true);
    }

    @Override
    public void onFullscreenRequest(boolean on) {
        rotate(on);
    }

    @Override
    public void onClosed() {
        playerActive = false;
        playerView.setVisibility(View.GONE);
        playerView.mini = false;
        playerView.full = false;
        playerView.applyMode();
        rotate(false);
        setImmersive(false);
        js("window.bomNative&&(bomNative.insets(0,0),bomNative.closed())");
    }

    private JSONObject playerState() {
        JSONObject o = new JSONObject();
        try {
            JSONObject c = playerView.current();
            o.put("active", playerActive);
            o.put("mode", playerView.mini ? "mini" : "expanded");
            o.put("full", playerView.full);
            o.put("muted", playerView.isMuted());
            o.put("volume", playerView.volumePercent());
            o.put("sleep", playerView.sleepValue());
            o.put("zoom", playerView.isZoomed());
            o.put("playing", playerView.isPlayingLike());
            o.put("key", c == null ? "" : c.optString("k"));
        } catch (Exception ignored) {
        }
        return o;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (playerActive && playerView.full) { rotate(false); return; }
        if (playerActive && !playerView.mini) { onModeRequest(true); return; }
        web.evaluateJavascript("window.bomBack?bomBack():false", v -> {
            if (!"true".equals(v)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        if (pendingApk != null && canInstall()) {
            File f = pendingApk;
            pendingApk = null;
            install(f);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean inPip = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode();
        if (!inPip && playerActive) playerView.player.pause();
    }

    @Override
    protected void onDestroy() {
        playerView.release();
        web.destroy();
        super.onDestroy();
    }

    // ---------------- Cầu nối JavaScript ----------------

    private void js(String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    private static String toJs(Object v) {
        if (v == null) return "null";
        if (v instanceof String) return JSONObject.quote((String) v);
        return String.valueOf(v);
    }

    private void reply(int id, Object v) { js("window.__bomReply&&__bomReply(" + id + ",true," + toJs(v) + ")"); }
    private void fail(int id, String msg) { js("window.__bomReply&&__bomReply(" + id + ",false," + JSONObject.quote(msg) + ")"); }

    private void openUrl(String u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception ignored) { }
    }

    private class Bridge {
        @JavascriptInterface
        public void post(int id, String json) {
            JSONObject body;
            try { body = new JSONObject(json); } catch (Exception e) { fail(id, "Yêu cầu không hợp lệ"); return; }
            String action = body.optString("action");
            if ("fetch".equals(action)) {
                new Thread(() -> fetch(id, body.optString("url")), "bom-fetch").start();
            } else if ("checkUpdate".equals(action)) {
                new Thread(() -> {
                    int[] w = updater.checkWeb(loadedWebVersion, NATIVE_API);
                    int app = WebUpdater.checkApp(BuildConfig.VERSION_CODE);
                    JSONObject o = new JSONObject();
                    try {
                        o.put("web", w[0]);
                        o.put("app", app);
                        o.put("needNative", w[1] == 1);
                    } catch (Exception ignored) {
                    }
                    reply(id, o);
                }, "bom-update").start();
            } else if ("installUpdate".equals(action)) {
                reply(id, true);
                new Thread(MainActivity.this::downloadApk, "bom-apk").start();
            } else {
                runOnUiThread(() -> handle(id, action, body));
            }
        }
    }

    private void handle(int id, String action, JSONObject body) {
        switch (action) {
            case "version": {
                JSONObject o = new JSONObject();
                try {
                    o.put("app", BuildConfig.VERSION_NAME);
                    o.put("build", BuildConfig.VERSION_CODE);
                    o.put("api", NATIVE_API);
                    o.put("web", loadedWebVersion);
                    o.put("platform", "android");
                } catch (Exception ignored) {
                }
                reply(id, o);
                break;
            }
            case "ready":
                h.removeCallbacks(readyTimeout);
                if (playerActive) {
                    JSONObject c = playerView.current();
                    if (c != null) onChannel(c.optString("k"));
                    sendInsets();
                }
                reply(id, true);
                break;
            case "play": {
                JSONArray list = body.optJSONArray("list");
                if (list == null || list.length() == 0) { fail(id, "Danh sách trống"); return; }
                playerView.setFavs(toSet(body.optJSONArray("favs")));
                boolean was = playerActive;
                playerActive = true;
                playerView.play(list, body.optInt("index"));
                if (!was) {
                    playerView.mini = false;
                    playerView.applyMode();
                    playerView.resetDrag();
                    playerView.setVisibility(View.VISIBLE);
                    layoutPlayer(false);
                    playerView.setTranslationY(-playerFrame()[3]);
                    playerView.animate().translationY(0).setDuration(380)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
                } else if (playerView.mini) {
                    onModeRequest(false);
                }
                reply(id, true);
                break;
            }
            case "epg":
                playerView.setEpg(body.optString("key"), body.optString("now"), body.optString("next"));
                reply(id, true);
                break;
            case "favs":
                playerView.setFavs(toSet(body.optJSONArray("favs")));
                reply(id, true);
                break;
            case "stop":
                if (playerActive) playerView.dismissAnimated(-dp(200));
                reply(id, true);
                break;
            case "ctl":
                ctl(body.optString("cmd", "state"));
                reply(id, playerState());
                break;
            case "reload":
                reply(id, true);
                h.post(this::loadPage);
                break;
            case "open":
                openUrl(body.optString("url"));
                reply(id, true);
                break;
            default:
                fail(id, "Không hỗ trợ: " + action);
        }
    }

    private void ctl(String cmd) {
        if ("haptic".equals(cmd)) { web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); return; }
        if ("state".equals(cmd) || !playerActive) return;
        switch (cmd) {
            case "next": playerView.step(1); break;
            case "prev": playerView.step(-1); break;
            case "volUp": playerView.changeVolume(0.1f); break;
            case "volDown": playerView.changeVolume(-0.1f); break;
            case "mute": playerView.toggleMute(); break;
            case "info": playerView.showInfo(); break;
            case "playPause": playerView.togglePlay(); break;
            case "zoom": playerView.toggleZoom(); break;
            case "sleep": playerView.cycleSleep(); break;
            case "pip": enterPip(); break;
            case "full": rotate(!playerView.full); break;
            case "mini": if (!playerView.mini) onModeRequest(true); break;
            case "expand": if (playerView.mini) onModeRequest(false); break;
            case "close": playerView.dismissAnimated(-dp(200)); break;
            default: break;
        }
        if (!"mini".equals(cmd) && !"expand".equals(cmd)) playerView.haptic();
    }

    private static Set<String> toSet(JSONArray a) {
        Set<String> s = new HashSet<>();
        if (a != null) for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }

    // ---------------- Mạng ----------------

    /** Mở kết nối, tự theo chuyển hướng (kể cả http ↔ https). */
    private static HttpURLConnection open(String url, String ua) throws Exception {
        String u = url;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", ua);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("Chuyển hướng không hợp lệ");
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                c.disconnect();
                throw new Exception("Máy chủ nguồn trả về lỗi " + code);
            }
            return c;
        }
        throw new Exception("Chuyển hướng quá nhiều lần");
    }

    private void fetch(int id, String url) {
        HttpURLConnection c = null;
        try {
            c = open(url, "BomTV-Android");
            reply(id, WebUpdater.readAll(c.getInputStream()));
        } catch (Exception e) {
            String m = e.getMessage();
            fail(id, m == null || m.isEmpty() ? "Không kết nối được máy chủ" : m);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ---------------- Cập nhật ứng dụng (APK) ----------------

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls();
    }

    private void toastJs(String m) { js("window.bomNative&&bomNative.toast&&bomNative.toast(" + JSONObject.quote(m) + ")"); }

    private void downloadApk() {
        HttpURLConnection c = null;
        try {
            File dir = new File(getCacheDir(), "update");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("không tạo được thư mục tạm");
            File f = new File(dir, "BomTV-Phone.apk");
            c = open(WebUpdater.APK_URL, "BomTV-Updater");
            long total = c.getContentLength();
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                long done = 0;
                int n, last = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    int p = total > 0 ? (int) (done * 100 / total) : -1;
                    if (p >= 0 && p / 20 != last) {
                        last = p / 20;
                        toastJs("Đang tải bản mới… " + p + "%");
                    }
                }
            }
            runOnUiThread(() -> install(f));
        } catch (Exception e) {
            toastJs("Không tải được bản mới: " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void install(File f) {
        if (!canInstall()) {
            pendingApk = f;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                toastJs("Hãy bật “Cho phép từ nguồn này” cho Bờm TV rồi quay lại");
            } catch (ActivityNotFoundException e) {
                toastJs("Hãy cho phép Bờm TV cài ứng dụng trong Cài đặt");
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
            toastJs("Không mở được trình cài đặt: " + e.getMessage());
        }
    }
}
