import SwiftUI
import WebKit
import AVFoundation

/// Bờm TV cho iPhone/iPad: giao diện (index.html) chạy trong WKWebView,
/// video phát bằng trình phát gốc của iOS (HLS, hình trong hình, AirPlay).
@main
struct BomTVApp: App {
    init() {
        // Phát được tiếng khi bật chế độ im lặng, hỗ trợ hình trong hình và phát nền.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
    }

    var body: some Scene {
        WindowGroup {
            WebContainer()
                .ignoresSafeArea()
                .background(Color(red: 0.043, green: 0.047, blue: 0.063))
                .preferredColorScheme(.dark)
        }
    }
}

struct WebContainer: UIViewRepresentable {
    func makeCoordinator() -> Bridge { Bridge() }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.allowsPictureInPictureMediaPlayback = true
        config.allowsAirPlayForMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.userContentController.addScriptMessageHandler(context.coordinator, contentWorld: .page, name: "native")

        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = UIColor(red: 0.043, green: 0.047, blue: 0.063, alpha: 1)
        web.scrollView.backgroundColor = web.backgroundColor
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.scrollView.bounces = true
        web.allowsBackForwardNavigationGestures = false
        web.navigationDelegate = context.coordinator
        if #available(iOS 16.4, *) { web.isInspectable = true }

        if let url = Bundle.main.url(forResource: "index", withExtension: "html") {
            web.loadFileURL(url, allowingReadAccessTo: url.deletingLastPathComponent())
        }
        return web
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

/// Cầu nối JavaScript ↔ iOS: tải danh sách M3U (không bị chặn CORS), mở link, lấy phiên bản.
final class Bridge: NSObject, WKScriptMessageHandlerWithReply, WKNavigationDelegate {
    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        guard let body = message.body as? [String: Any], let action = body["action"] as? String else {
            replyHandler(nil, "Yêu cầu không hợp lệ")
            return
        }
        switch action {
        case "fetch":
            guard let s = body["url"] as? String, let url = URL(string: s) else {
                replyHandler(nil, "Link không hợp lệ")
                return
            }
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)
            req.setValue("BomTV-iOS", forHTTPHeaderField: "User-Agent")
            URLSession.shared.dataTask(with: req) { data, response, error in
                DispatchQueue.main.async {
                    if let error = error {
                        replyHandler(nil, error.localizedDescription)
                        return
                    }
                    if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                        replyHandler(nil, "Máy chủ nguồn trả về lỗi \(http.statusCode)")
                        return
                    }
                    replyHandler(String(decoding: data ?? Data(), as: UTF8.self), nil)
                }
            }.resume()
        case "open":
            if let s = body["url"] as? String, let url = URL(string: s) {
                UIApplication.shared.open(url)
            }
            replyHandler(true, nil)
        case "version":
            let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
            replyHandler(v, nil)
        default:
            replyHandler(nil, "Không hỗ trợ: \(action)")
        }
    }

    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let url = navigationAction.request.url, !url.isFileURL, navigationAction.navigationType == .linkActivated {
            UIApplication.shared.open(url)
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }
}
