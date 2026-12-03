package vn.tvviet.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;

/**
 * Trình phát toàn màn hình bằng ExoPlayer.
 * ▲/CH+ : kênh kế tiếp · ▼/CH- : kênh trước · 0–9 : gõ số kênh
 * OK : hiện thông tin kênh (bấm OK lần nữa để thêm/bỏ yêu thích) · Quay lại : về danh sách
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity {

    static JSONArray LIST;
    static int START;
    static final LinkedHashSet<String> FAVS = new LinkedHashSet<>();
    static final ArrayList<String> PLAYED = new ArrayList<>();
    static boolean DIRTY;

    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 10; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";

    private ExoPlayer player;
    private PlayerView view;
    private ProgressBar spinner;
    private TextView tNum, tName, tSub, tErr, tEntry, tToast;
    private LinearLayout osd;
    private int idx;
    private boolean retried;
    private String entry = "";

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideOsd = () -> osd.setVisibility(View.GONE);
    private final Runnable hideToast = () -> tToast.setVisibility(View.GONE);
    private final Runnable commitEntry = this::commitEntry;
    private final Runnable retry = this::load;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (LIST == null || LIST.length() == 0) {
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        buildUi();

        player = new ExoPlayer.Builder(this).build();
        view.setPlayer(player);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                spinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (state == Player.STATE_READY) tErr.setVisibility(View.GONE);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition();
                    player.prepare();
                    return;
                }
                if (!retried) {
                    retried = true;
                    h.postDelayed(retry, 1500);
                    return;
                }
                spinner.setVisibility(View.GONE);
                tErr.setText("Kênh tạm thời không phát được\n▲ ▼ để chuyển sang kênh khác");
                tErr.setVisibility(View.VISIBLE);
                showOsd();
            }
        });

        idx = Math.max(0, Math.min(START, LIST.length() - 1));
        load();
    }

    /* ---------------- Giao diện (dựng bằng code, không cần file layout) ---------------- */

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        view = new PlayerView(this);
        view.setUseController(false);
        view.setShutterBackgroundColor(Color.BLACK);
        view.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        view.setFocusable(false);
        root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Color.parseColor("#FFA53A")));
        root.addView(spinner, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));

        tErr = text(20, Color.WHITE, true);
        tErr.setGravity(Gravity.CENTER);
        tErr.setLineSpacing(0, 1.25f);
        tErr.setBackground(round(0xCC000000, 14));
        tErr.setPadding(dp(28), dp(18), dp(28), dp(18));
        tErr.setVisibility(View.GONE);
        root.addView(tErr, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Thanh thông tin kênh phía dưới
        osd = new LinearLayout(this);
        osd.setOrientation(LinearLayout.HORIZONTAL);
        osd.setGravity(Gravity.CENTER_VERTICAL);
        osd.setPadding(dp(40), dp(90), dp(40), dp(28));
        osd.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF2000000, 0x00000000}));

        tNum = text(30, Color.WHITE, true);
        tNum.setBackground(round(Color.parseColor("#F28C18"), 10));
        tNum.setPadding(dp(16), dp(4), dp(16), dp(4));
        osd.addView(tNum);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), 0, dp(20), 0);
        tName = text(30, Color.WHITE, true);
        tName.setSingleLine(true);
        tSub = text(15, Color.parseColor("#B9C0CE"), false);
        tSub.setMaxLines(2);
        tSub.setLineSpacing(0, 1.2f);
        col.addView(tName);
        col.addView(tSub);
        osd.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hint = text(13, Color.parseColor("#97A0B3"), false);
        hint.setGravity(Gravity.END);
        hint.setLineSpacing(0, 1.35f);
        hint.setText("▲ ▼  Chuyển kênh   ·   0–9  Gõ số kênh\nOK  Thêm/bỏ yêu thích   ·   ↩  Quay lại");
        osd.addView(hint);
        root.addView(osd, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Ô số kênh đang gõ (góc trên phải)
        tEntry = text(44, Color.WHITE, true);
        tEntry.setGravity(Gravity.CENTER);
        GradientDrawable eb = round(0xEB0A0C12, 14);
        eb.setStroke(dp(2), Color.parseColor("#FFA53A"));
        tEntry.setBackground(eb);
        tEntry.setPadding(dp(24), dp(6), dp(24), dp(6));
        tEntry.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpE = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lpE.setMargins(0, dp(28), dp(40), 0);
        root.addView(tEntry, lpE);

        // Thông báo ngắn (góc trên giữa)
        tToast = text(16, Color.parseColor("#0B0D12"), true);
        tToast.setBackground(round(Color.parseColor("#F3F5FA"), 12));
        tToast.setPadding(dp(20), dp(10), dp(20), dp(10));
        tToast.setVisibility(View.GONE);
        FrameLayout.LayoutParams lpT = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lpT.setMargins(0, dp(24), 0, 0);
        root.addView(tToast, lpT);

        setContentView(root);
    }

    /* ---------------- Phát kênh ---------------- */

    private JSONObject cur() {
        return LIST.optJSONObject(idx);
    }

    private void go(int i) {
        int n = LIST.length();
        idx = ((i % n) + n) % n;
        retried = false;
        h.removeCallbacks(retry);
        load();
    }

    private void load() {
        JSONObject c = cur();
        if (c == null || player == null) return;
        String url = c.optString("u");
        String ua = c.optString("ua", "");
        String ref = c.optString("ref", "");

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua.isEmpty() ? DEFAULT_UA : ua)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);
        if (!ref.isEmpty()) {
            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", ref);
            http.setDefaultRequestProperties(headers);
        }
        MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(url));
        if (url.toLowerCase(Locale.ROOT).contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        MediaSource source = new DefaultMediaSourceFactory(http).createMediaSource(item.build());

        tErr.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(true);

        String key = c.optString("k");
        PLAYED.remove(key);
        PLAYED.add(0, key);
        DIRTY = true;
        showOsd();
    }

    private void showOsd() {
        JSONObject c = cur();
        if (c == null) return;
        int num = c.optInt("num");
        tNum.setText(num < 10 ? "0" + num : String.valueOf(num));
        tName.setText((FAVS.contains(c.optString("k")) ? "★ " : "") + c.optString("n"));
        String epg = c.optString("e", "");
        tSub.setText(epg.isEmpty() ? c.optString("g") : epg + "\n" + c.optString("g"));
        osd.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideOsd);
        h.postDelayed(hideOsd, 5000);
    }

    private void toast(String msg) {
        tToast.setText(msg);
        tToast.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideToast);
        h.postDelayed(hideToast, 2500);
    }

    private void toggleFav() {
        JSONObject c = cur();
        if (c == null) return;
        String k = c.optString("k");
        if (FAVS.contains(k)) {
            FAVS.remove(k);
            toast("Đã bỏ “" + c.optString("n") + "” khỏi Yêu thích");
        } else {
            FAVS.add(k);
            toast("Đã thêm “" + c.optString("n") + "” vào Yêu thích");
        }
        DIRTY = true;
        showOsd();
    }

    private void digit(int d) {
        if (entry.length() >= 3) entry = "";
        entry += d;
        tEntry.setText(entry.length() < 3 ? entry + "_" : entry);
        tEntry.setVisibility(View.VISIBLE);
        h.removeCallbacks(commitEntry);
        h.postDelayed(commitEntry, 1500);
    }

    private void commitEntry() {
        tEntry.setVisibility(View.GONE);
        if (entry.isEmpty()) return;
        int n = Integer.parseInt(entry);
        entry = "";
        for (int i = 0; i < LIST.length(); i++) {
            JSONObject c = LIST.optJSONObject(i);
            if (c != null && c.optInt("num") == n) {
                go(i);
                return;
            }
        }
        toast("Không có kênh số " + n);
    }

    /* ---------------- Phím remote ---------------- */

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            digit(code - KeyEvent.KEYCODE_0);
            return true;
        }
        if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) {
            digit(code - KeyEvent.KEYCODE_NUMPAD_0);
            return true;
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                go(idx + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                go(idx - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (!entry.isEmpty()) {
                    h.removeCallbacks(commitEntry);
                    commitEntry();
                } else if (osd.getVisibility() == View.VISIBLE) {
                    toggleFav();
                } else {
                    showOsd();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_MENU:
                showOsd();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (player != null) player.setPlayWhenReady(!player.getPlayWhenReady());
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!entry.isEmpty()) {
                    entry = "";
                    h.removeCallbacks(commitEntry);
                    tEntry.setVisibility(View.GONE);
                    return true;
                }
                finish();
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                return true;
            default:
                return super.onKeyDown(code, e);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null) {
            player.release();
            player = null;
        }
        if (!isFinishing()) finish(); // bấm Home: dừng phát, lần sau mở lại từ danh sách
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
