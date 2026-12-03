import Foundation

/// Cập nhật giao diện (index.html) ngay trong app: tải bản mới từ GitHub,
/// lưu vào máy và dùng ở lần mở sau (hoặc khi bấm "Cập nhật ngay").
/// Nếu bản tải về bị lỗi không khởi động được, app tự quay về bản đi kèm.
final class WebUpdater {
    static let rawURL = "https://raw.githubusercontent.com/nongthin42/tvviet/main/ios/BomTV/index.html"
    static let releaseAPI = "https://api.github.com/repos/nongthin42/tvviet/releases/tags/ios-latest"
    static let contentsAPI = "https://api.github.com/repos/nongthin42/tvviet/contents/ios/BomTV/index.html?ref=main"

    private let fm = FileManager.default
    private let defaults = UserDefaults.standard

    var dir: URL {
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("web", isDirectory: true)
    }
    var cachedURL: URL { dir.appendingPathComponent("index.html") }
    var bundledURL: URL { Bundle.main.url(forResource: "index", withExtension: "html")! }
    /// Bản sao của giao diện đi kèm, đặt CHUNG thư mục với bản tải về: WKWebView chỉ đọc được
    /// một thư mục, nên mọi trang phải nằm cùng chỗ thì lệnh nạp lại mới thành công.
    var bundledCopyURL: URL { dir.appendingPathComponent("bundled.html") }

    func prepare() {
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        guard let src = try? Data(contentsOf: bundledURL) else { return }
        if (try? Data(contentsOf: bundledCopyURL)) != src {
            try? src.write(to: bundledCopyURL, options: .atomic)
        }
    }

    static func meta(_ html: String, _ name: String) -> Int {
        let pattern = "<meta name=\"\(name)\" content=\"(\\d+)\""
        guard let re = try? NSRegularExpression(pattern: pattern),
              let m = re.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
              let r = Range(m.range(at: 1), in: html) else { return 0 }
        return Int(html[r]) ?? 0
    }

    func version(of url: URL) -> Int {
        guard let html = try? String(contentsOf: url, encoding: .utf8) else { return 0 }
        return WebUpdater.meta(html, "bom-web-version")
    }

    /// Trang sẽ được nạp: bản đã tải về nếu mới hơn bản đi kèm và chưa bị đánh dấu lỗi.
    func pageURL() -> URL {
        prepare()
        if fm.fileExists(atPath: cachedURL.path),
           !defaults.bool(forKey: "webBroken"),
           version(of: cachedURL) > version(of: bundledURL) {
            return cachedURL
        }
        return fm.fileExists(atPath: bundledCopyURL.path) ? bundledCopyURL : bundledURL
    }

    func markBroken() {
        defaults.set(true, forKey: "webBroken")
        try? fm.removeItem(at: cachedURL)
    }

    /// Kiểm tra giao diện mới. Trả về (số phiên bản vừa tải hoặc 0, bản mới cần app mới hơn hay không).
    func checkWeb(current: Int, nativeAPI: Int, completion: @escaping (Int, Bool) -> Void) {
        fetchLatest { [weak self] html in
            guard let self = self, let html = html else { DispatchQueue.main.async { completion(0, false) }; return }
            let v = WebUpdater.meta(html, "bom-web-version")
            let minAPI = WebUpdater.meta(html, "bom-native-min")
            let have = max(current, self.version(of: self.cachedURL))
            var result = 0
            var needNative = false
            if v > current && minAPI > nativeAPI {
                needNative = true
            } else if v > have, html.contains("</html>"), let data = html.data(using: .utf8) {
                do {
                    try self.fm.createDirectory(at: self.dir, withIntermediateDirectories: true)
                    try data.write(to: self.cachedURL, options: .atomic)
                    self.defaults.set(false, forKey: "webBroken")
                    result = v
                } catch { result = 0 }
            } else if v > current, self.version(of: self.cachedURL) == v {
                result = v // đã tải sẵn từ trước, chỉ chờ áp dụng
            }
            DispatchQueue.main.async { completion(result, needNative) }
        }
    }

    /// Lấy index.html mới nhất: ưu tiên GitHub API (luôn mới), dự phòng raw.githubusercontent.
    private func fetchLatest(_ done: @escaping (String?) -> Void) {
        func get(_ s: String, raw: Bool, _ next: @escaping (String?) -> Void) {
            guard let url = URL(string: s) else { next(nil); return }
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)
            req.setValue("BomTV-iOS", forHTTPHeaderField: "User-Agent")
            if raw { req.setValue("application/vnd.github.raw", forHTTPHeaderField: "Accept") }
            URLSession.shared.dataTask(with: req) { data, response, _ in
                guard let data = data, (response as? HTTPURLResponse)?.statusCode == 200,
                      let html = String(data: data, encoding: .utf8), html.contains("bom-web-version") else { next(nil); return }
                next(html)
            }.resume()
        }
        get(WebUpdater.contentsAPI, raw: true) { html in
            if let html = html { done(html); return }
            get(WebUpdater.rawURL + "?t=\(Int(Date().timeIntervalSince1970))", raw: false, done)
        }
    }

    /// Kiểm tra bản app (IPA) mới trên GitHub Releases. Trả về số build mới (0 nếu không có).
    func checkApp(build: Int, completion: @escaping (Int) -> Void) {
        guard let url = URL(string: WebUpdater.releaseAPI) else { completion(0); return }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)
        req.setValue("BomTV-iOS", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { data, _, _ in
            var result = 0
            if let data = data,
               let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
               let body = json["body"] as? String,
               let re = try? NSRegularExpression(pattern: "versionCode=(\\d+)"),
               let m = re.firstMatch(in: body, range: NSRange(body.startIndex..., in: body)),
               let r = Range(m.range(at: 1), in: body),
               let v = Int(body[r]), v > build {
                result = v
            }
            DispatchQueue.main.async { completion(result) }
        }.resume()
    }
}
