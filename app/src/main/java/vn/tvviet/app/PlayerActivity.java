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
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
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
 * OK / ◀ : danh sách kênh (kèm chương trình đang chiếu) · ▶ / Menu : tùy chọn
 * (yêu thích, tỉ lệ khung hình, hẹn giờ tắt) · Quay lại : về danh sách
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
    // Bảng danh sách kênh (trái) và bảng tùy chọn (phải)
    private LinearLayout listPanel, optPanel;
    private ListView listView, optView;
    private ChannelAdapter chAdapter;
    private OptionAdapter optAdapter;
    private int zoomMode = 0;      // 0: vừa khung, 1: lấp đầy, 2: kéo giãn
    private int sleepMin = 0;
    private static final int[] SLEEP_STEPS = {0, 15, 30, 60, 90, 120};
    private static final String[] ZOOM_NAMES = {"Vừa khung hình", "Lấp đầy màn hình", "Kéo giãn"};

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable hideOsd = () -> osd.setVisibility(View.GONE);
    private final Runnable hideToast = () -> tToast.setVisibility(View.GONE);
    private final Runnable commitEntry = this::commitEntry;
    private final Runnable retry = this::load;
    private final Runnable sleepRun = this::sleepNow;
    private final Runnable hidePanels = this::closePanels;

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
        hint.setText("▲ ▼  Chuyển kênh   ·   0–9  Gõ số kênh   ·   OK  Danh sách kênh\n▶  Tùy chọn: yêu thích, khung hình, hẹn giờ tắt   ·   ↩  Quay lại");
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

        buildPanels(root);
        setContentView(root);
    }

    private TextView panelTitle(String t) {
        TextView v = text(22, Color.WHITE, true);
        v.setText(t);
        v.setPadding(dp(24), 0, dp(24), dp(4));
        return v;
    }

    private ListView panelList() {
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(round(0x6BF28C18, 12));
        lv.setDrawSelectorOnTop(false);
        lv.setItemsCanFocus(false);
        lv.setVerticalScrollBarEnabled(false);
        lv.setPadding(dp(12), dp(8), dp(12), dp(16));
        lv.setClipToPadding(false);
        return lv;
    }

    private void buildPanels(FrameLayout root) {
        GradientDrawable bgL = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xF50A0C12, 0xEB0A0C12});
        GradientDrawable bgR = new GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, new int[]{0xF50A0C12, 0xEB0A0C12});

        listPanel = new LinearLayout(this);
        listPanel.setOrientation(LinearLayout.VERTICAL);
        listPanel.setBackground(bgL);
        listPanel.setPadding(0, dp(28), 0, 0);
        listPanel.addView(panelTitle("Danh sách kênh"));
        TextView sub = text(13, Color.parseColor("#97A0B3"), false);
        sub.setText("▲ ▼ chọn · OK xem · ▶ hoặc ↩ đóng");
        sub.setPadding(dp(24), 0, dp(24), dp(10));
        listPanel.addView(sub);
        listView = panelList();
        chAdapter = new ChannelAdapter();
        listView.setAdapter(chAdapter);
        listView.setOnItemClickListener((parent, v, pos, id) -> {
            closePanels();
            if (pos != idx) go(pos); else showOsd();
        });
        listView.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View v, int pos, long id) { bumpPanelTimer(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        listPanel.addView(listView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        listPanel.setVisibility(View.GONE);
        root.addView(listPanel, new FrameLayout.LayoutParams(dp(440), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));

        optPanel = new LinearLayout(this);
        optPanel.setOrientation(LinearLayout.VERTICAL);
        optPanel.setBackground(bgR);
        optPanel.setPadding(0, dp(28), 0, 0);
        optPanel.addView(panelTitle("Tùy chọn"));
        TextView sub2 = text(13, Color.parseColor("#97A0B3"), false);
        sub2.setText("▲ ▼ chọn · OK thay đổi · ◀ hoặc ↩ đóng");
        sub2.setPadding(dp(24), 0, dp(24), dp(10));
        optPanel.addView(sub2);
        optView = panelList();
        optAdapter = new OptionAdapter();
        optView.setAdapter(optAdapter);
        optView.setOnItemClickListener((parent, v, pos, id) -> {
            bumpPanelTimer();
            if (pos == 0) toggleFav();
            else if (pos == 1) cycleZoom();
            else if (pos == 2) cycleSleep();
            optAdapter.notifyDataSetChanged();
        });
        optPanel.addView(optView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        optPanel.setVisibility(View.GONE);
        root.addView(optPanel, new FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
    }

    private boolean panelOpen() {
        return listPanel.getVisibility() == View.VISIBLE || optPanel.getVisibility() == View.VISIBLE;
    }

    private void bumpPanelTimer() {
        h.removeCallbacks(hidePanels);
        h.postDelayed(hidePanels, 15000);
    }

    private void openList() {
        optPanel.setVisibility(View.GONE);
        osd.setVisibility(View.GONE);
        chAdapter.notifyDataSetChanged();
        listPanel.setVisibility(View.VISIBLE);
        listView.requestFocus();
        listView.setSelection(idx);
        bumpPanelTimer();
    }

    private void openOptions() {
        listPanel.setVisibility(View.GONE);
        optAdapter.notifyDataSetChanged();
        optPanel.setVisibility(View.VISIBLE);
        optView.requestFocus();
        optView.setSelection(0);
        showOsd();
        bumpPanelTimer();
    }

    private void closePanels() {
        h.removeCallbacks(hidePanels);
        listPanel.setVisibility(View.GONE);
        optPanel.setVisibility(View.GONE);
        if (view != null) view.requestFocus();
    }

    private void cycleZoom() {
        zoomMode = (zoomMode + 1) % 3;
        int[] modes = {AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL};
        view.setResizeMode(modes[zoomMode]);
        toast("Khung hình: " + ZOOM_NAMES[zoomMode]);
    }

    private void cycleSleep() {
        int i = 0;
        for (int k = 0; k < SLEEP_STEPS.length; k++) if (SLEEP_STEPS[k] == sleepMin) i = k;
        sleepMin = SLEEP_STEPS[(i + 1) % SLEEP_STEPS.length];
        h.removeCallbacks(sleepRun);
        if (sleepMin > 0) {
            h.postDelayed(sleepRun, sleepMin * 60000L);
            toast("Tự tắt sau " + sleepMin + " phút");
        } else {
            toast("Đã tắt hẹn giờ");
        }
    }

    private void sleepNow() {
        sleepMin = 0;
        if (player != null) player.pause();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tErr.setText("Đã tạm dừng theo hẹn giờ tắt\nBấm OK để xem tiếp");
        tErr.setVisibility(View.VISIBLE);
    }

    private void resumeAfterSleep() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tErr.setVisibility(View.GONE);
        if (player != null) player.play();
    }

    /** Một dòng kênh trong danh sách: số kênh · tên · chương trình đang chiếu. */
    private class ChannelAdapter extends BaseAdapter {
        @Override public int getCount() { return LIST == null ? 0 : LIST.length(); }
        @Override public Object getItem(int pos) { return LIST.optJSONObject(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout row;
            TextView num, name, sub;
            if (convert instanceof LinearLayout) {
                row = (LinearLayout) convert;
                num = (TextView) row.getChildAt(0);
                LinearLayout col = (LinearLayout) row.getChildAt(1);
                name = (TextView) col.getChildAt(0);
                sub = (TextView) col.getChildAt(1);
            } else {
                row = new LinearLayout(PlayerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(9), dp(12), dp(9));
                num = text(15, Color.WHITE, true);
                num.setGravity(Gravity.CENTER);
                num.setMinWidth(dp(48));
                num.setPadding(dp(6), dp(3), dp(6), dp(3));
                row.addView(num);
                LinearLayout col = new LinearLayout(PlayerActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(dp(14), 0, 0, 0);
                name = text(17, Color.WHITE, true);
                name.setSingleLine(true);
                sub = text(13, Color.parseColor("#97A0B3"), false);
                sub.setSingleLine(true);
                col.addView(name);
                col.addView(sub);
                row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            JSONObject c = LIST.optJSONObject(pos);
            if (c == null) return row;
            int n = c.optInt("num");
            boolean playing = pos == idx;
            num.setText(n < 10 ? "0" + n : String.valueOf(n));
            num.setBackground(round(playing ? Color.parseColor("#F28C18") : 0xFF222838, 7));
            name.setText((FAVS.contains(c.optString("k")) ? "★ " : "") + c.optString("n"));
            name.setTextColor(playing ? Color.parseColor("#FFA53A") : Color.WHITE);
            String epg = c.optString("e", "");
            sub.setText(playing ? "Đang xem" + (epg.isEmpty() ? "" : " · " + epg.replace("Đang chiếu: ", "")) : (epg.isEmpty() ? c.optString("g") : epg));
            return row;
        }
    }

    /** Các tùy chọn khi đang xem. */
    private class OptionAdapter extends BaseAdapter {
        @Override public int getCount() { return 3; }
        @Override public Object getItem(int pos) { return pos; }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout row;
            TextView title, value;
            if (convert instanceof LinearLayout) {
                row = (LinearLayout) convert;
                title = (TextView) row.getChildAt(0);
                value = (TextView) row.getChildAt(1);
            } else {
                row = new LinearLayout(PlayerActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(12), dp(14), dp(12));
                title = text(17, Color.WHITE, true);
                value = text(14, Color.parseColor("#FFA53A"), false);
                row.addView(title);
                row.addView(value);
            }
            JSONObject c = cur();
            if (pos == 0) {
                boolean fav = c != null && FAVS.contains(c.optString("k"));
                title.setText(fav ? "★ Bỏ khỏi Yêu thích" : "☆ Thêm vào Yêu thích");
                value.setText(fav ? "Kênh này đang trong danh sách yêu thích" : "Lưu kênh này để xem nhanh");
            } else if (pos == 1) {
                title.setText("Tỉ lệ khung hình");
                value.setText(ZOOM_NAMES[zoomMode]);
            } else {
                title.setText("Hẹn giờ tắt");
                value.setText(sleepMin > 0 ? "Sau " + sleepMin + " phút" : "Đang tắt");
            }
            return row;
        }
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
        if (optAdapter != null) optAdapter.notifyDataSetChanged();
        if (chAdapter != null) chAdapter.notifyDataSetChanged();
    }

    private void digit(int d) {
        int max = Math.max(3, String.valueOf(LIST.length()).length());
        if (entry.length() >= max) entry = "";
        entry += d;
        tEntry.setText(entry.length() < max ? entry + "_" : entry);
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
        // Khi đang mở bảng danh sách / tùy chọn: ▲▼ và OK do bảng xử lý.
        if (panelOpen()) {
            bumpPanelTimer();
            boolean listOpen = listPanel.getVisibility() == View.VISIBLE;
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
                    || (listOpen && code == KeyEvent.KEYCODE_DPAD_RIGHT)
                    || (!listOpen && code == KeyEvent.KEYCODE_DPAD_LEFT)) {
                closePanels();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                    || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            return super.onKeyDown(code, e);
        }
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
                } else if (tErr.getVisibility() == View.VISIBLE && player != null && !player.getPlayWhenReady()) {
                    resumeAfterSleep();
                } else {
                    openList();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                openList();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MENU:
                openOptions();
                return true;
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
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
