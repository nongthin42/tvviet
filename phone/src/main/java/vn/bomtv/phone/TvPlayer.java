package vn.bomtv.phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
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
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Trình phát của Bờm TV cho điện thoại: ExoPlayer + cử chỉ vuốt + chế độ thu nhỏ. */
@OptIn(markerClass = UnstableApi.class)
public class TvPlayer extends FrameLayout {

    public interface Listener {
        void onChannel(String key);
        void onFav(String key, boolean on);
        void onModeRequest(boolean mini);
        void onFullscreenRequest(boolean on);
        void onClosed();
    }

    static final int ACC = Color.parseColor("#F28C18");
    static final int BG = Color.parseColor("#0B0C10");
    static final int CARD = Color.parseColor("#16181F");
    static final int SUB = Color.parseColor("#9198A8");
    static final int LIVE = Color.parseColor("#FF453A");
    static final int GOLD = Color.parseColor("#FFC53D");
    private static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";
    private static final LruCache<String, Bitmap> LOGOS = new LruCache<>(60);
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);

    public Listener listener;
    public boolean mini = false, full = false, pip = false;
    public final ExoPlayer player;
    public final Set<String> favs = new HashSet<>();

    private JSONArray list = new JSONArray();
    private int index = 0;
    private boolean retried = false, muted = false, zoomed = false;
    private float volume = 1f;
    private int sleepMinutes = 0;
    private String epgKey = "", epgNow = "", epgNext = "";
    private final Handler h = new Handler(Looper.getMainLooper());
    private final float dp;

    private final PlayerView video;
    private final FrameLayout overlay = new FrameLayout(getContext());
    private final TextView numLabel, titleLabel, hintLabel, liveLabel, sleepBtn;
    private final ImageButton playBtn, pipBtn, fullBtn;
    private final FrameLayout status = new FrameLayout(getContext());
    private final ProgressBar spinner;
    private final TextView errorLabel;
    private final LinearLayout tagView;
    private final TextView tagNum, tagName;
    private final LinearLayout info;
    private final FrameLayout logoBox;
    private final TextView logoText, nameLabel, subLabel;
    private final ImageView logoView;
    private final ImageButton miniPlayBtn, favBtn, closeBtn;

    private final Runnable hideOverlay = () -> showControls(false);
    private Runnable hideTag;
    private Runnable stall;
    private Runnable sleepEnd;

    private int dp(float v) { return Math.round(v * dp); }

    public TvPlayer(Context ctx) {
        super(ctx);
        dp = getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        setClipChildren(true);

        player = new ExoPlayer.Builder(ctx).build();
        video = new PlayerView(ctx);
        video.setUseController(false);
        video.setShutterBackgroundColor(Color.BLACK);
        video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        video.setPlayer(player);
        addView(video);

        // ---- Trạng thái (vòng tải, lỗi, tên kênh khi đổi) ----
        spinner = new ProgressBar(ctx);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        status.addView(spinner, new LayoutParams(dp(44), dp(44), Gravity.CENTER));
        errorLabel = text(15, Typeface.BOLD, Color.WHITE);
        errorLabel.setGravity(Gravity.CENTER);
        errorLabel.setPadding(dp(16), dp(12), dp(16), dp(12));
        errorLabel.setBackground(round(0xB8000000, 12));
        errorLabel.setVisibility(GONE);
        status.addView(errorLabel, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        tagView = new LinearLayout(ctx);
        tagView.setGravity(Gravity.CENTER_VERTICAL);
        tagView.setPadding(dp(16), dp(11), dp(16), dp(11));
        tagView.setBackground(round(0xB8000000, 14));
        tagView.setAlpha(0f);
        tagNum = text(16, Typeface.BOLD, Color.WHITE);
        tagNum.setPadding(dp(7), dp(2), dp(7), dp(2));
        tagNum.setBackground(round(ACC, 6));
        tagName = text(19, Typeface.BOLD, Color.WHITE);
        tagName.setPadding(dp(10), 0, 0, 0);
        tagView.addView(tagNum);
        tagView.addView(tagName);
        status.addView(tagView, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        addView(status);

        // ---- Lớp điều khiển trên video ----
        View topShade = new View(ctx);
        topShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x99000000, 0x00000000}));
        overlay.addView(topShade, new LayoutParams(LayoutParams.MATCH_PARENT, dp(80), Gravity.TOP));
        View botShade = new View(ctx);
        botShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x99000000, 0x00000000}));
        overlay.addView(botShade, new LayoutParams(LayoutParams.MATCH_PARENT, dp(80), Gravity.BOTTOM));

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.VERTICAL);
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        numLabel = text(12, Typeface.BOLD, Color.WHITE);
        numLabel.setPadding(dp(6), dp(1), dp(6), dp(1));
        numLabel.setBackground(round(ACC, 5));
        titleLabel = text(15, Typeface.BOLD, Color.WHITE);
        titleLabel.setPadding(dp(8), 0, 0, 0);
        topRow.addView(numLabel);
        topRow.addView(titleLabel);
        hintLabel = text(11.5f, Typeface.NORMAL, 0xD9FFFFFF);
        hintLabel.setPadding(0, dp(5), 0, 0);
        top.addView(topRow);
        top.addView(hintLabel);
        LayoutParams tl = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP);
        tl.setMargins(dp(12), dp(10), dp(12), 0);
        overlay.addView(top, tl);

        playBtn = button(R.drawable.ic_pause, 30, 0x73000000);
        playBtn.setOnClickListener(v -> togglePlay());
        overlay.addView(playBtn, new LayoutParams(dp(60), dp(60), Gravity.CENTER));

        liveLabel = text(12, Typeface.BOLD, Color.WHITE);
        SpannableStringBuilder live = new SpannableStringBuilder("● TRỰC TIẾP");
        live.setSpan(new ForegroundColorSpan(LIVE), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        liveLabel.setText(live);
        LayoutParams ll = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(40), Gravity.BOTTOM | Gravity.START);
        ll.setMargins(dp(12), 0, 0, dp(4));
        liveLabel.setGravity(Gravity.CENTER_VERTICAL);
        overlay.addView(liveLabel, ll);

        LinearLayout tools = new LinearLayout(ctx);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        sleepBtn = text(12, Typeface.BOLD, Color.WHITE);
        sleepBtn.setGravity(Gravity.CENTER);
        sleepBtn.setCompoundDrawablesWithIntrinsicBounds(icon(R.drawable.ic_moon, 18), null, null, null);
        sleepBtn.setCompoundDrawablePadding(dp(2));
        sleepBtn.setPadding(dp(10), 0, dp(10), 0);
        sleepBtn.setOnClickListener(v -> cycleSleep());
        pipBtn = button(R.drawable.ic_pip, 20, 0);
        pipBtn.setOnClickListener(v -> { if (pipRequest != null) pipRequest.run(); });
        fullBtn = button(R.drawable.ic_full, 22, 0);
        fullBtn.setOnClickListener(v -> { if (listener != null) listener.onFullscreenRequest(!full); });
        tools.addView(sleepBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)));
        tools.addView(pipBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        tools.addView(fullBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LayoutParams tp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        tp.setMargins(0, 0, dp(8), dp(4));
        overlay.addView(tools, tp);
        overlay.setAlpha(0f);
        overlay.setVisibility(INVISIBLE);
        addView(overlay);

        // ---- Thanh thông tin dưới video / trình phát mini ----
        info = new LinearLayout(ctx);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setBackgroundColor(BG);
        logoBox = new FrameLayout(ctx);
        logoBox.setBackground(round(ACC, 9));
        logoBox.setClipToOutline(true);
        logoText = text(10.5f, Typeface.BOLD, Color.WHITE);
        logoText.setGravity(Gravity.CENTER);
        logoText.setMaxLines(2);
        logoBox.addView(logoText, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        logoView = new ImageView(ctx);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoView.setBackgroundColor(Color.WHITE);
        logoView.setVisibility(GONE);
        logoBox.addView(logoView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams lb = new LinearLayout.LayoutParams(dp(42), dp(42));
        lb.setMargins(0, 0, dp(12), 0);
        info.addView(logoBox, lb);
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        nameLabel = text(17, Typeface.BOLD, Color.WHITE);
        subLabel = text(12.5f, Typeface.NORMAL, SUB);
        texts.addView(nameLabel);
        texts.addView(subLabel);
        info.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        miniPlayBtn = button(R.drawable.ic_pause, 18, CARD);
        miniPlayBtn.setOnClickListener(v -> togglePlay());
        favBtn = button(R.drawable.ic_star_border, 18, CARD);
        favBtn.setOnClickListener(v -> toggleFav());
        closeBtn = button(R.drawable.ic_close, 18, CARD);
        closeBtn.setOnClickListener(v -> dismissAnimated(mini ? dp(120) : -dp(200)));
        for (ImageButton b : new ImageButton[]{miniPlayBtn, favBtn, closeBtn}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(38), dp(38));
            p.setMargins(dp(10), 0, 0, 0);
            info.addView(b, p);
        }
        addView(info);

        hideTag = () -> this.tagView.animate().alpha(0f).setDuration(250).start();
        stall = () -> { if (!this.player.isPlaying()) showError(); };
        sleepEnd = () -> { this.player.pause(); sleepMinutes = 0; updateSleep(); };
        setupGestures();
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) { updateStatus(); }
            @Override public void onIsPlayingChanged(boolean playing) { updateStatus(); }
            @Override public void onPlayerError(PlaybackException e) {
                if (!retried) { retried = true; h.postDelayed(TvPlayer.this::load, 1500); } else showError();
            }
        });
        applyMode();
    }

    public Runnable pipRequest;

    // ---------------- Tiện ích dựng giao diện ----------------

    private TextView text(float sp, int style, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTypeface(Typeface.create("sans-serif", style));
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private android.graphics.drawable.Drawable icon(int res, int size) {
        android.graphics.drawable.Drawable d = getContext().getDrawable(res).mutate();
        d.setBounds(0, 0, dp(size), dp(size));
        return d;
    }

    private ImageButton button(int res, int iconDp, int bg) {
        ImageButton b = new ImageButton(getContext());
        b.setImageResource(res);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = Math.max(0, (bg == 0 ? 40 : (iconDp > 24 ? 60 : 38)) - iconDp) / 2;
        b.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        if (bg == 0) {
            b.setBackground(null);
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(bg);
            b.setBackground(g);
        }
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        return b;
    }

    private void place(View v, int x, int y, int w, int hh) {
        LayoutParams p = (LayoutParams) v.getLayoutParams();
        if (p == null) p = new LayoutParams(w, hh);
        p.width = w;
        p.height = hh;
        p.leftMargin = x;
        p.topMargin = y;
        p.gravity = Gravity.TOP | Gravity.START;
        v.setLayoutParams(p);
    }

    /** Sắp xếp video / thanh thông tin theo chế độ hiện tại. */
    public void relayout(int w, int hh) {
        if (w <= 0 || hh <= 0) return;
        int vx = 0, vy = 0, vw, vh;
        if (pip || full) {
            vw = w;
            vh = hh;
            place(info, 0, hh, w, 0);
        } else if (mini) {
            vw = Math.min(dp(114), Math.round(w * 0.35f));
            vh = hh;
            place(info, vw, 0, w - vw, hh);
        } else {
            vw = w;
            vh = Math.round(w * 9f / 16f);
            place(info, 0, vh, w, Math.max(0, hh - vh));
        }
        place(video, vx, vy, vw, vh);
        place(overlay, vx, vy, vw, vh);
        place(status, vx, vy, vw, vh);
    }

    @Override
    protected void onSizeChanged(int w, int hh, int ow, int oh) {
        super.onSizeChanged(w, hh, ow, oh);
        post(() -> relayout(w, hh));
    }

    public void applyMode() {
        info.setVisibility(full || pip ? GONE : VISIBLE);
        logoBox.setVisibility(mini ? GONE : VISIBLE);
        favBtn.setVisibility(mini ? GONE : VISIBLE);
        miniPlayBtn.setVisibility(mini ? VISIBLE : GONE);
        info.setBackgroundColor(mini ? CARD : BG);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(mini ? CARD : Color.BLACK);
        bg.setCornerRadius(mini ? dp(14) : 0);
        setBackground(bg);
        setClipToOutline(mini);
        nameLabel.setTextSize(mini ? 14.5f : 17f);
        info.setPadding(mini ? dp(10) : dp(14), 0, mini ? dp(8) : dp(12), 0);
        tagView.setVisibility(mini || pip ? GONE : VISIBLE);
        errorLabel.setTextSize(mini ? 11 : 15);
        if (mini || pip) showControls(false);
        fullBtn.setImageResource(full ? R.drawable.ic_full_exit : R.drawable.ic_full);
        relayout(getWidth(), getHeight());
    }

    // ---------------- Phát kênh ----------------

    public JSONObject current() {
        return index >= 0 && index < list.length() ? list.optJSONObject(index) : null;
    }

    public void play(JSONArray channels, int idx) {
        list = channels;
        index = Math.max(0, Math.min(idx, channels.length() - 1));
        retried = false;
        load();
    }

    public void stop() {
        h.removeCallbacks(stall);
        h.removeCallbacks(sleepEnd);
        player.stop();
        player.clearMediaItems();
        sleepMinutes = 0;
        updateSleep();
        setKeepScreenOn(false);
    }

    public void release() {
        stop();
        player.release();
    }

    private void load() {
        JSONObject c = current();
        if (c == null) return;
        String url = c.optString("u");
        h.removeCallbacks(stall);
        errorLabel.setVisibility(GONE);
        spinner.setVisibility(VISIBLE);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);
        MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(url));
        if (url.toLowerCase(Locale.ROOT).contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        player.setMediaSource(new DefaultMediaSourceFactory(http).createMediaSource(item.build()));
        player.setVolume(muted ? 0f : volume);
        player.prepare();
        player.setPlayWhenReady(true);
        updateInfo();
        h.postDelayed(stall, 20000);
    }

    private void showError() {
        h.removeCallbacks(stall);
        spinner.setVisibility(GONE);
        errorLabel.setText(mini ? "Không phát được" : "Kênh tạm thời không phát được\nVuốt ← → để chuyển kênh khác");
        errorLabel.setSingleLine(false);
        errorLabel.setMaxLines(3);
        errorLabel.setVisibility(VISIBLE);
    }

    private void updateStatus() {
        int s = player.getPlaybackState();
        if (player.isPlaying()) {
            spinner.setVisibility(GONE);
            errorLabel.setVisibility(GONE);
            h.removeCallbacks(stall);
            retried = false;
        } else if (s == Player.STATE_BUFFERING && player.getPlayWhenReady()) {
            if (errorLabel.getVisibility() != VISIBLE) spinner.setVisibility(VISIBLE);
        } else {
            spinner.setVisibility(GONE);
        }
        boolean playing = isPlayingLike();
        playBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        miniPlayBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        setKeepScreenOn(playing);
    }

    public boolean isPlayingLike() { return player.getPlayWhenReady(); }

    public void step(int d) {
        int n = list.length();
        if (n == 0) return;
        index = ((index + d) % n + n) % n;
        retried = false;
        load();
        showTag();
        haptic();
        JSONObject c = current();
        if (c != null && listener != null) listener.onChannel(c.optString("k"));
    }

    private void switchAnimated(int d) {
        float w = getWidth();
        video.animate().translationX(d > 0 ? -w : w).alpha(0.2f).setDuration(160).setListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                video.animate().setListener(null);
                step(d);
                video.setTranslationX(d > 0 ? w * 0.35f : -w * 0.35f);
                video.animate().translationX(0).alpha(1f).setDuration(280).start();
            }
        }).start();
    }

    private String initials(String name) {
        String[] w = name.trim().split("\\s+");
        if (w.length == 0 || w[0].isEmpty()) return "TV";
        String s = w[0];
        if (s.length() <= 3 && w.length > 1 && w[1].length() <= 3) s += " " + w[1];
        return s.length() > 6 ? s.substring(0, 6) : s;
    }

    private void updateInfo() {
        JSONObject c = current();
        if (c == null) return;
        String key = c.optString("k"), name = c.optString("n");
        nameLabel.setText(name);
        String now = epgKey.equals(key) ? epgNow : c.optString("e", "");
        SpannableStringBuilder sub = new SpannableStringBuilder("● Trực tiếp");
        sub.setSpan(new ForegroundColorSpan(LIVE), 0, sub.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        String extra = !now.isEmpty() ? now : c.optString("g", "");
        if (!extra.isEmpty()) {
            int st = sub.length();
            sub.append("  ").append(extra);
            sub.setSpan(new ForegroundColorSpan(!now.isEmpty() ? 0xFFE0E0E0 : SUB), st, sub.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        subLabel.setText(sub);
        hintLabel.setText(epgKey.equals(key) && !epgNext.isEmpty() ? "Tiếp theo " + epgNext : "");
        int num = c.optInt("num");
        String ns = num < 10 ? "0" + num : String.valueOf(num);
        numLabel.setText(ns);
        titleLabel.setText(name);
        boolean fav = favs.contains(key);
        favBtn.setImageResource(fav ? R.drawable.ic_star : R.drawable.ic_star_border);
        favBtn.setImageTintList(ColorStateList.valueOf(fav ? GOLD : Color.WHITE));
        logoText.setText(initials(name));
        logoView.setImageDrawable(null);
        logoView.setVisibility(GONE);
        loadLogo(key, c.optString("logo", ""));
    }

    private void loadLogo(String key, String url) {
        if (url.isEmpty()) return;
        Bitmap b = LOGOS.get(url);
        if (b != null) { setLogo(key, b); return; }
        IO.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", UA);
                try (InputStream in = c.getInputStream()) {
                    Bitmap bm = BitmapFactory.decodeStream(in);
                    if (bm != null) {
                        LOGOS.put(url, bm);
                        h.post(() -> setLogo(key, bm));
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private void setLogo(String key, Bitmap b) {
        JSONObject c = current();
        if (c == null || !key.equals(c.optString("k"))) return;
        logoView.setImageBitmap(b);
        logoView.setVisibility(VISIBLE);
    }

    public void setEpg(String key, String now, String next) {
        epgKey = key;
        epgNow = now;
        epgNext = next;
        JSONObject c = current();
        if (c != null && key.equals(c.optString("k"))) updateInfo();
    }

    public void setFavs(Set<String> f) {
        favs.clear();
        favs.addAll(f);
        updateInfo();
    }

    private void showTag() {
        JSONObject c = current();
        if (c == null || mini || pip) return;
        int num = c.optInt("num");
        tagNum.setVisibility(VISIBLE);
        tagNum.setText(num < 10 ? "0" + num : String.valueOf(num));
        tagName.setText(c.optString("n"));
        h.removeCallbacks(hideTag);
        tagView.animate().alpha(1f).setDuration(150).start();
        h.postDelayed(hideTag, 1400);
    }

    private void showToastTag(String msg) {
        if (mini || pip) return;
        tagNum.setVisibility(GONE);
        tagName.setText(msg);
        h.removeCallbacks(hideTag);
        tagView.animate().alpha(1f).setDuration(150).start();
        h.postDelayed(hideTag, 1600);
    }

    // ---------------- Điều khiển ----------------

    public void haptic() { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }

    public void showControls(boolean on) {
        h.removeCallbacks(hideOverlay);
        if (on) {
            overlay.setVisibility(VISIBLE);
            overlay.animate().alpha(1f).setDuration(180).setListener(null).start();
            h.postDelayed(hideOverlay, 3500);
        } else {
            overlay.animate().alpha(0f).setDuration(180).setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    overlay.animate().setListener(null);
                    if (overlay.getAlpha() < 0.05f) overlay.setVisibility(INVISIBLE);
                }
            }).start();
        }
    }

    public void togglePlay() {
        if (player.getPlayWhenReady()) player.pause();
        else {
            if (player.getPlaybackState() == Player.STATE_IDLE || player.getPlaybackState() == Player.STATE_ENDED) load();
            player.play();
        }
        if (overlay.getAlpha() > 0) showControls(true);
    }

    private void toggleFav() {
        JSONObject c = current();
        if (c == null) return;
        String k = c.optString("k");
        boolean on = !favs.contains(k);
        if (on) favs.add(k); else favs.remove(k);
        haptic();
        updateInfo();
        if (listener != null) listener.onFav(k, on);
    }

    public void cycleSleep() {
        int[] steps = {0, 15, 30, 60, 90, 120};
        int i = 0;
        for (int j = 0; j < steps.length; j++) if (steps[j] == sleepMinutes) i = j;
        sleepMinutes = steps[(i + 1) % steps.length];
        h.removeCallbacks(sleepEnd);
        if (sleepMinutes > 0) h.postDelayed(sleepEnd, sleepMinutes * 60000L);
        updateSleep();
        showControls(true);
        showToastTag(sleepMinutes > 0 ? "Tự tắt sau " + sleepMinutes + " phút" : "Đã tắt hẹn giờ");
    }

    private void updateSleep() {
        sleepBtn.setText(sleepMinutes > 0 ? sleepMinutes + "′" : "");
        int col = sleepMinutes > 0 ? ACC : Color.WHITE;
        sleepBtn.setTextColor(col);
        android.graphics.drawable.Drawable d = sleepBtn.getCompoundDrawables()[0];
        if (d != null) d.setTint(col);
    }

    public int sleepValue() { return sleepMinutes; }
    public boolean isMuted() { return muted; }
    public int volumePercent() { return Math.round(volume * 100); }
    public boolean isZoomed() { return zoomed; }

    public void changeVolume(float d) {
        muted = false;
        volume = Math.max(0f, Math.min(1f, volume + d));
        player.setVolume(volume);
        showToastTag("Âm lượng " + Math.round(volume * 100) + "%");
    }

    public void toggleMute() {
        muted = !muted;
        player.setVolume(muted ? 0f : volume);
        showToastTag(muted ? "Đã tắt tiếng" : "Đã bật tiếng");
    }

    public void showInfo() {
        if (mini) return;
        showControls(true);
        showTag();
    }

    public void toggleZoom() {
        zoomed = !zoomed;
        video.setResizeMode(zoomed ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM : AspectRatioFrameLayout.RESIZE_MODE_FIT);
        haptic();
        showToastTag(zoomed ? "Phóng to vừa màn hình" : "Hiển thị đầy đủ khung hình");
    }

    public void dismissAnimated(int dy) {
        animate().translationY(dy).alpha(0f).setDuration(250).setListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                animate().setListener(null);
                stop();
                setTranslationY(0);
                setTranslationX(0);
                setAlpha(1f);
                if (listener != null) listener.onClosed();
            }
        }).start();
    }

    // ---------------- Cử chỉ ----------------

    private GestureDetector detector;
    private float x0, y0;
    private boolean dragging = false, axisX = true;
    private VelocityTracker vt;
    private int slop;

    private void setupGestures() {
        slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        detector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (pip) return true;
                if (mini) { if (listener != null) listener.onModeRequest(false); return true; }
                showControls(overlay.getAlpha() < 0.5f || overlay.getVisibility() != VISIBLE);
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!mini && !pip) toggleZoom();
                return true;
            }
        });
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (pip) return false;
        track(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x0 = e.getRawX();
                y0 = e.getRawY();
                dragging = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.hypot(e.getRawX() - x0, e.getRawY() - y0) > slop * 1.5) {
                    startDrag(e);
                    return true;
                }
                return dragging;
            default:
                return false;
        }
    }

    private void track(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (vt != null) vt.recycle();
            vt = VelocityTracker.obtain();
        }
        if (vt != null) vt.addMovement(e);
    }

    private void startDrag(MotionEvent e) {
        dragging = true;
        axisX = Math.abs(e.getRawX() - x0) > Math.abs(e.getRawY() - y0);
        if (!mini) showControls(false);
        getParent().requestDisallowInterceptTouchEvent(true);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (pip) return false;
        track(e);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            x0 = e.getRawX();
            y0 = e.getRawY();
            dragging = false;
        }
        if (!dragging) {
            detector.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && Math.hypot(e.getRawX() - x0, e.getRawY() - y0) > slop * 1.5) {
                startDrag(e);
                MotionEvent cancel = MotionEvent.obtain(e);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                detector.onTouchEvent(cancel);
                cancel.recycle();
            } else {
                return true;
            }
        }
        float tx = e.getRawX() - x0, ty = e.getRawY() - y0;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                dragMove(tx, ty);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                float vx = 0, vy = 0;
                if (vt != null) {
                    vt.computeCurrentVelocity(1000);
                    vx = vt.getXVelocity() / dp;
                    vy = vt.getYVelocity() / dp;
                    vt.recycle();
                    vt = null;
                }
                dragEnd(tx, ty, vx, vy);
                dragging = false;
                return true;
        }
        return true;
    }

    private void dragMove(float tx, float ty) {
        if (mini) {
            if (axisX) {
                setTranslationX(tx);
                setAlpha(1f - Math.min(Math.abs(tx) / dp(320), 0.6f));
            } else {
                setTranslationY(ty > 0 ? ty : ty * 0.4f);
            }
        } else if (axisX) {
            video.setTranslationX(tx);
        } else if (full) {
            video.setTranslationY(Math.max(0, ty) * 0.5f);
        } else {
            float dy = Math.max(0, ty), p = Math.min(dy / dp(320), 1f), s = 1f - 0.3f * p;
            setPivotX(getWidth() / 2f);
            setPivotY(0);
            setTranslationY(dy * 0.9f);
            setScaleX(s);
            setScaleY(s);
            info.setAlpha(1f - p);
        }
    }

    private void dragEnd(float tx, float ty, float vx, float vy) {
        float txd = tx / dp, tyd = ty / dp;
        if (mini) {
            if (!axisX && (tyd < -24 || vy < -400)) {
                setTranslationY(0);
                if (listener != null) listener.onModeRequest(false);
            } else if ((!axisX && (tyd > 30 || vy > 400)) || (axisX && (Math.abs(txd) > 120 || Math.abs(vx) > 800))) {
                float dx = axisX ? (tx < 0 ? -getWidth() - dp(40) : getWidth() + dp(40)) : 0;
                animate().translationX(dx).translationY(axisX ? 0 : dp(120)).alpha(0f).setDuration(220).setListener(new AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(Animator a) {
                        animate().setListener(null);
                        stop();
                        setTranslationX(0);
                        setTranslationY(0);
                        setAlpha(1f);
                        if (listener != null) listener.onClosed();
                    }
                }).start();
            } else {
                animate().translationX(0).translationY(0).alpha(1f).setDuration(250).start();
            }
            return;
        }
        if (axisX) {
            if (Math.abs(tx) > getWidth() * 0.2f || Math.abs(vx) > 650) switchAnimated(tx < 0 ? 1 : -1);
            else video.animate().translationX(0).setDuration(250).start();
        } else if (full) {
            video.animate().translationY(0).setDuration(220).start();
            if (tyd > 80 || vy > 700) { if (listener != null) listener.onFullscreenRequest(false); }
        } else if (tyd > 90 || vy > 700) {
            resetDrag();
            if (listener != null) listener.onModeRequest(true);
        } else {
            animate().translationY(0).scaleX(1f).scaleY(1f).setDuration(300).start();
            info.animate().alpha(1f).setDuration(300).start();
        }
    }

    public void resetDrag() {
        setTranslationX(0);
        setTranslationY(0);
        setScaleX(1f);
        setScaleY(1f);
        setAlpha(1f);
        info.setAlpha(1f);
        video.setTranslationX(0);
        video.setTranslationY(0);
        video.setAlpha(1f);
    }
}
