import Foundation

/// Cập nhật giao diện (index.html) ngay trong app: tải bản mới từ GitHub,
/// lưu vào máy và dùng ở lần mở sau (hoặc khi bấm "Cập nhật ngay").
/// Nếu bản tải về bị lỗi không khởi động được, app tự quay về bản đi kèm.
final class WebUpdater {
    static let rawURL = "https://raw.githubusercontent.com/nongthin42/tvviet/main/ios/BomTV/index.html"
    static let releaseAPI = "https://api.github.com/repos/nongthin42/tvviet/releases/tags/ios-latest"

    private let fm = FileManager.default
    private let defaults = UserDefaults.standard

    var dir: URL {
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("web", isDirectory: true)
    }
    var cachedURL: URL { dir.appendingPathComponent("index.html") }
    var bundledURL: URL { Bundle.main.url(forResource: "index", withExtension: "html")! }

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
        if fm.fileExists(atPath: cachedURL.path),
           !defaults.bool(forKey: "webBroken"),
           version(of: cachedURL) > version(of: bundledURL) {
            return cachedURL
        }
        return bundledURL
    }

    func markBroken() {
        defaults.set(true, forKey: "webBroken")
        try? fm.removeItem(at: cachedURL)
    }

    /// Kiểm tra giao diện mới. Trả về số phiên bản vừa tải (0 nếu không có).
    func checkWeb(current: Int, nativeAPI: Int, completion: @escaping (Int) -> Void) {
        guard let url = URL(string: WebUpdater.rawURL + "?t=\(Int(Date().timeIntervalSince1970))") else { completion(0); return }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)
        req.setValue("BomTV-iOS", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { [weak self] data, response, _ in
            guard let self = self, let data = data,
                  let http = response as? HTTPURLResponse, http.statusCode == 200,
                  let html = String(data: data, encoding: .utf8) else {
                DispatchQueue.main.async { completion(0) }
                return
            }
            let v = WebUpdater.meta(html, "bom-web-version")
            let minAPI = WebUpdater.meta(html, "bom-native-min")
            let have = max(current, self.version(of: self.cachedURL))
            var result = 0
            if v > have, minAPI <= nativeAPI, html.contains("</html>") {
                do {
                    try self.fm.createDirectory(at: self.dir, withIntermediateDirectories: true)
                    try data.write(to: self.cachedURL, options: .atomic)
                    self.defaults.set(false, forKey: "webBroken")
                    result = v
                } catch { result = 0 }
            } else if v > current, v <= have, self.version(of: self.cachedURL) == v {
                result = v // đã tải sẵn từ trước, chỉ chờ áp dụng
            }
            DispatchQueue.main.async { completion(result) }
        }.resume()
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
