package vn.bomtv.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cập nhật giao diện (index.html) ngay trong app: tải bản mới từ GitHub, lưu vào máy,
 * dùng từ lần nạp sau. Bản tải về lỗi thì tự quay về bản đi kèm.
 * Giao diện dùng chung với bản iOS nên chỉ cần sửa một file.
 */
final class WebUpdater {
    static final String RAW_URL = "https://raw.githubusercontent.com/nongthin42/tvviet/main/ios/BomTV/index.html";
    static final String CONTENTS_API = "https://api.github.com/repos/nongthin42/tvviet/contents/ios/BomTV/index.html?ref=main";
    static final String RELEASE_API = "https://api.github.com/repos/nongthin42/tvviet/releases/tags/phone-latest";
    static final String APK_URL = "https://github.com/nongthin42/tvviet/releases/download/phone-latest/BomTV-Phone.apk";
    static final String ASSET_URL = "file:///android_asset/index.html";

    private final Context ctx;
    private final SharedPreferences prefs;

    WebUpdater(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = ctx.getSharedPreferences("bomweb", Context.MODE_PRIVATE);
    }

    File dir() { return new File(ctx.getFilesDir(), "web"); }
    File cached() { return new File(dir(), "index.html"); }

    static int meta(String html, String name) {
        if (html == null) return 0;
        Matcher m = Pattern.compile("<meta name=\"" + name + "\" content=\"(\\d+)\"").matcher(html);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    static String readAll(InputStream in) throws Exception {
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = i.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    int bundledVersion() {
        try { return meta(readAll(ctx.getAssets().open("index.html")), "bom-web-version"); } catch (Exception e) { return 0; }
    }

    int cachedVersion() {
        File f = cached();
        if (!f.exists()) return 0;
        try { return meta(readAll(new FileInputStream(f)), "bom-web-version"); } catch (Exception e) { return 0; }
    }

    /** Trang sẽ được nạp: bản tải về nếu mới hơn bản đi kèm và chưa bị đánh dấu lỗi. */
    String pageUrl() {
        if (cached().exists() && !prefs.getBoolean("broken", false) && cachedVersion() > bundledVersion()) {
            return "file://" + cached().getAbsolutePath();
        }
        return ASSET_URL;
    }

    boolean isCached(String url) { return !ASSET_URL.equals(url); }

    void markBroken() {
        prefs.edit().putBoolean("broken", true).apply();
        //noinspection ResultOfMethodCallIgnored
        cached().delete();
    }

    /** Chạy ở luồng nền. Trả về {phiên bản vừa tải hoặc 0, 1 nếu bản mới cần app mới hơn}. */
    int[] checkWeb(int current, int nativeAPI) {
        String html = fetchLatest();
        if (html == null) return new int[]{0, 0};
        int v = meta(html, "bom-web-version");
        int min = meta(html, "bom-native-min");
        int have = Math.max(current, cachedVersion());
        if (v > current && min > nativeAPI) return new int[]{0, 1};
        if (v > have && html.contains("</html>")) {
            try {
                //noinspection ResultOfMethodCallIgnored
                dir().mkdirs();
                File tmp = new File(dir(), "index.tmp");
                try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(html.getBytes(StandardCharsets.UTF_8)); }
                if (!tmp.renameTo(cached())) throw new Exception("rename");
                prefs.edit().putBoolean("broken", false).apply();
                return new int[]{v, 0};
            } catch (Exception e) {
                return new int[]{0, 0};
            }
        }
        if (v > current && cachedVersion() == v) return new int[]{v, 0};
        return new int[]{0, 0};
    }

    private String fetchLatest() {
        String h = get(CONTENTS_API, true);
        if (h == null) h = get(RAW_URL + "?t=" + System.currentTimeMillis(), false);
        return h;
    }

    static String get(String u, boolean raw) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "BomTV-Android");
            if (raw) c.setRequestProperty("Accept", "application/vnd.github.raw");
            if (c.getResponseCode() != 200) return null;
            String s = readAll(c.getInputStream());
            return s.contains("bom-web-version") ? s : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Chạy ở luồng nền. Trả về versionCode của bản APK mới trên GitHub (0 nếu không có). */
    static int checkApp(int build) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(RELEASE_API).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "BomTV-Android");
            if (c.getResponseCode() != 200) return 0;
            String body = new JSONObject(readAll(c.getInputStream())).optString("body");
            Matcher m = Pattern.compile("versionCode=(\\d+)").matcher(body);
            if (m.find()) {
                int v = Integer.parseInt(m.group(1));
                return v > build ? v : 0;
            }
            return 0;
        } catch (Exception e) {
            return 0;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
