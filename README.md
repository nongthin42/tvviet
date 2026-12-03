# Bờm TV – Ứng dụng xem truyền hình cho Android TV · Phát triển bởi dRagon studio

Ứng dụng xem các kênh truyền hình Việt Nam trên Android TV và TV Box, điều khiển hoàn toàn bằng remote.

- **Giao diện chọn kênh**: file `app/src/main/assets/index.html`, chạy trong WebView.
- **Trình phát**: ExoPlayer (Media3) của Android. Phát được link `http` lẫn `https`, không bị trình duyệt chặn.
- **Danh sách kênh**: lấy từ link M3U, mặc định là `https://iptv-org.github.io/iptv/countries/vn.m3u`. Đổi được trong mục **Cài đặt** của app.

## Dùng remote

| Ở đâu | Nút | Tác dụng |
|---|---|---|
| Danh sách | ▲ ▼ ◀ ▶ | Di chuyển |
| Danh sách | OK | Chọn, xem kênh |
| Danh sách | Giữ OK | Thêm hoặc bỏ kênh yêu thích |
| Mọi nơi | 0–9 | Gõ số kênh để chuyển nhanh |
| Danh sách | Quay lại | Về thanh menu → Trang chủ → hỏi thoát |
| Đang xem | ▲ / CH+ | Kênh kế tiếp |
| Đang xem | ▼ / CH− | Kênh trước |
| Đang xem | OK hoặc ◀ | Mở danh sách kênh (kèm chương trình đang chiếu) |
| Đang xem | ▶ hoặc Menu | Tùy chọn: yêu thích, tỉ lệ khung hình, hẹn giờ tắt |
| Đang xem | Quay lại | Đóng bảng đang mở hoặc về danh sách kênh |
| Trang chủ | Lịch phát sóng | Xem lịch của kênh đang chọn |

## Tạo file APK

### Cách 1: Dùng GitHub, không cần cài gì

1. Tạo tài khoản GitHub, rồi tạo một repository mới (chọn Private cũng được).
2. Bấm **Add file → Upload files** và kéo **toàn bộ nội dung** thư mục `BomTV` vào. Phải có cả thư mục ẩn `.github`.
3. Bấm **Commit changes**. GitHub sẽ tự build trong khoảng 3–5 phút.
4. Mở tab **Actions**, chọn lần chạy mới nhất. Kéo xuống phần **Artifacts** và tải **BomTV-apk** về.
5. Giải nén file vừa tải, bạn sẽ có `BomTV.apk`.

> Nếu thư mục `.github` không được tải lên: trên GitHub, bấm **Add file → Create new file**. Đặt tên `.github/workflows/build-apk.yml` rồi dán nội dung của file cùng tên vào.

### Cách 2: Dùng Android Studio

Mở thư mục `BomTV` trong Android Studio, rồi vào **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.

## Cài lên tivi

1. Trên tivi, vào **Cài đặt → Bảo mật / Quyền riêng tư** và bật **Cho phép cài ứng dụng không rõ nguồn gốc**.
2. Đưa `BomTV.apk` sang tivi bằng một trong các cách sau:
   - **Tải thẳng trên tivi (dễ nhất):** cài app **Downloader** (by AFTVnews) từ CH Play trên tivi, rồi nhập link
     `https://github.com/nongthin42/tvviet/releases/latest/download/BomTV.apk`.
     Mỗi lần build xong, GitHub tự cập nhật file ở link này. Link chỉ tải được khi repository để chế độ **Public**.
   - USB.
   - Ứng dụng **Send Files to TV**.
3. Mở file APK để cài. Biểu tượng **Bờm TV** sẽ xuất hiện trên màn hình chính của Android TV.

## Cập nhật ứng dụng

Mỗi lần mở, ứng dụng tự kiểm tra bản mới trên GitHub và hỏi bạn có muốn cập nhật không. Bạn cũng có thể vào **Cài đặt → Cập nhật ứng dụng** để kiểm tra bất cứ lúc nào. Lần đầu cập nhật, tivi sẽ hỏi quyền **Cho phép cài ứng dụng** cho Bờm TV: bật quyền đó rồi bấm Quay lại.

Để bản mới cài đè được lên bản cũ, mọi bản build phải ký bằng cùng một khóa. Khóa nằm trong file mã hóa `app/bomtv-release.jks.enc`. Chỉ giải mã được bằng hai **GitHub Secrets**:
- `BOMTV_KEY_SECRET`: mật mã giải mã file khóa.
- `BOMTV_KEY_PASS`: mật khẩu của khóa.

Đừng xóa hay đổi hai secret này. Nếu đổi, bản mới sẽ không cài đè được lên bản đang dùng.

## Nguồn thể thao

Trang **Thể thao** gồm hai phần: các kênh thể thao Việt Nam, và kênh thể thao quốc tế lấy từ `https://iptv-org.github.io/iptv/categories/sports.m3u`. Kênh quốc tế lọc được theo quốc gia. Bạn có thể đổi hoặc tắt nguồn thể thao quốc tế trong **Cài đặt**.

## Tùy chỉnh

- **Giao diện**: sửa file `app/src/main/assets/index.html`. Có thể mở thử file này trên trình duyệt máy tính và điều khiển bằng phím mũi tên, Enter và Esc.
- **Tên ứng dụng**: sửa `android:label` trong `AndroidManifest.xml`.
- **Biểu tượng**: thay `res/mipmap-*/ic_launcher.png`. Ảnh banner trên màn hình chính Android TV là `res/drawable-xhdpi/banner.png`, kích thước 640×360.

---

# Bờm TV cho iPhone / iPad

Mã nguồn trong thư mục `ios/`:
- **Giao diện**: `ios/BomTV/index.html`, tối ưu cho iPhone.
- **Phần app**: viết bằng Swift.
- **Video**: phát bằng trình phát gốc của iOS, có hình trong hình và AirPlay.

Mỗi lần thư mục `ios/` thay đổi, GitHub (máy Mac của GitHub Actions) tự đóng gói file `BomTV.ipa` chưa ký, và đăng lên mục **Releases** với tag `ios-latest`.

## Cài lên iPhone bằng Sideloadly (Windows hoặc Mac)

1. Tải `BomTV.ipa` ở `https://github.com/nongthin42/tvviet/releases/tag/ios-latest`.
2. Cài **iTunes** (bản tải trực tiếp từ apple.com, không lấy bản trên Microsoft Store) và **Sideloadly** (sideloadly.io) trên máy tính.
3. Cắm iPhone vào máy tính, chọn **Tin cậy** trên iPhone.
4. Mở Sideloadly, kéo `BomTV.ipa` vào, nhập Apple ID rồi bấm **Start**.
5. Trên iPhone, vào **Cài đặt → Cài đặt chung → Quản lý VPN & thiết bị**, chọn Apple ID của bạn và bấm **Tin cậy**.
6. Với iOS 16 trở lên: vào **Cài đặt → Quyền riêng tư & Bảo mật → Chế độ nhà phát triển**, bật lên rồi khởi động lại máy.

Khi dùng Apple ID miễn phí, app chạy được **7 ngày**, sau đó phải cài lại bằng Sideloadly. Nếu dùng **AltStore** (altstore.io), app tự gia hạn khi máy tính bật AltServer và cùng mạng Wi-Fi với iPhone.

## Lịch phát sóng (EPG)

Cả bản iPhone và bản tivi đều hiện **"Đang chiếu" / "Tiếp theo"**:
- trên thẻ kênh, kèm thanh tiến độ của chương trình đang chiếu;
- ở khung giới thiệu kênh (bản tivi);
- trong trình phát;
- ở khung **Lịch phát sóng** của kênh đang xem (bản iPhone).

**Nguồn lịch:**
- **Mặc định:** file `vn.json` trên nhánh `epg` của repository này. File này do workflow `Cập nhật lịch phát sóng` tạo, chạy bộ lấy lịch chính thức của iptv-org/epg (nguồn xem.kplus.vn) mỗi ngày một lần. Khi máy chủ nguồn từ chối hoặc giới hạn truy cập, workflow giữ nguyên bản cũ.
- **Nguồn khác:** dán link lịch dạng **XMLTV (.xml)** hoặc JSON vào **Cài đặt → Lịch phát sóng (EPG)**. Chỉ dùng nguồn bạn có quyền sử dụng.
- **Tự động:** nếu danh sách M3U có sẵn link lịch (`x-tvg-url`), app tự dùng khi chưa có lịch khác.
