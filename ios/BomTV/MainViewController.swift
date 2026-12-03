import UIKit
import WebKit

/// Màn hình chính: giao diện chọn kênh (index.html trong WKWebView) + trình phát gốc nổi phía trên.
final class MainViewController: UIViewController, WKScriptMessageHandlerWithReply, WKNavigationDelegate, PlayerViewDelegate {
    static let nativeAPI = 3

    private var web: WKWebView!
    private let playerView = PlayerView(frame: .zero)
    private var playerActive = false
    private let updater = WebUpdater()
    private var readyTimer: Timer?
    private var loadedCached = false
    private var loadedWebVersion = 0

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .allButUpsideDown }
    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }
    override var prefersStatusBarHidden: Bool { playerActive && playerView.isFull }
    override var prefersHomeIndicatorAutoHidden: Bool { playerActive && playerView.isFull }

    private var appVersion: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0" }
    private var appBuild: Int { Int(Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "0") ?? 0 }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .bomBg

        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.allowsPictureInPictureMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "native")

        web = WKWebView(frame: view.bounds, configuration: config)
        web.isOpaque = false
        web.backgroundColor = .bomBg
        web.scrollView.backgroundColor = .bomBg
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.allowsBackForwardNavigationGestures = false
        web.navigationDelegate = self
        if #available(iOS 16.4, *) { web.isInspectable = true }
        view.addSubview(web)

        playerView.delegate = self
        playerView.isHidden = true
        view.addSubview(playerView)

        loadPage()
    }

    private func loadPage() {
        let url = updater.pageURL()
        loadedCached = url != updater.bundledURL
        loadedWebVersion = updater.version(of: url)
        web.loadFileURL(url, allowingReadAccessTo: url.deletingLastPathComponent())
        readyTimer?.invalidate()
        readyTimer = Timer.scheduledTimer(withTimeInterval: 12, repeats: false) { [weak self] _ in
            guard let self = self, self.loadedCached else { return }
            // Bản giao diện tải về không khởi động được → quay về bản đi kèm.
            self.updater.markBroken()
            self.loadPage()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        web.frame = view.bounds
        layoutPlayer(animated: false)
    }

    override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
        super.viewWillTransition(to: size, with: coordinator)
        coordinator.animate(alongsideTransition: { _ in self.layoutPlayer(animated: false) })
    }

    // MARK: - Bố cục trình phát

    private func playerFrame(mode: PlayerMode, full: Bool) -> CGRect {
        let b = view.bounds, s = view.safeAreaInsets
        switch mode {
        case .mini:
            let w = min(b.width - 16, 440)
            return CGRect(x: b.width - 8 - w, y: b.height - s.bottom - 62 - 8 - 64, width: w, height: 64)
        case .expanded:
            if full { return b }
            let vh = (b.width * 9 / 16).rounded()
            return CGRect(x: 0, y: 0, width: b.width, height: s.top + vh + 62)
        }
    }

    private func layoutPlayer(animated: Bool) {
        guard playerActive else { return }
        let b = view.bounds
        let full = b.width > b.height && playerView.mode == .expanded
        let frame = playerFrame(mode: playerView.mode, full: full)
        let top = full ? 0 : view.safeAreaInsets.top
        let apply = {
            self.playerView.transform = .identity
            self.playerView.alpha = 1
            self.playerView.isFull = full
            self.playerView.topInset = top
            self.playerView.frame = frame
            self.playerView.layoutIfNeeded()
        }
        if animated {
            UIView.animate(withDuration: 0.42, delay: 0, usingSpringWithDamping: 0.86, initialSpringVelocity: 0.2,
                           options: [.allowUserInteraction, .beginFromCurrentState], animations: apply)
        } else {
            apply()
        }
        setNeedsStatusBarAppearanceUpdate()
        setNeedsUpdateOfHomeIndicatorAutoHidden()
        sendInsets()
    }

    private func sendInsets() {
        var top: CGFloat = 0, bottom: CGFloat = 0
        if playerActive {
            if playerView.isFull { return }
            if playerView.mode == .mini { bottom = 72 } else { top = playerFrame(mode: .expanded, full: false).height }
        }
        js("window.bomNative&&bomNative.insets(\(Int(top)),\(Int(bottom)))")
    }

    private func rotate(toLandscape: Bool) {
        if #available(iOS 16.0, *) {
            setNeedsUpdateOfSupportedInterfaceOrientations()
            view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: toLandscape ? .landscapeRight : .portrait)) { _ in }
        } else {
            let o: UIInterfaceOrientation = toLandscape ? .landscapeRight : .portrait
            UIDevice.current.setValue(o.rawValue, forKey: "orientation")
            UIViewController.attemptRotationToDeviceOrientation()
        }
    }

    // MARK: - PlayerViewDelegate

    func playerDidChange(channel: Channel) {
        js("window.bomNative&&bomNative.channel(\(jsString(channel.key)))")
    }

    func playerToggledFavorite(channel: Channel, isFavorite: Bool) {
        js("window.bomNative&&bomNative.fav(\(jsString(channel.key)),\(isFavorite))")
    }

    func playerRequestMode(_ mode: PlayerMode) {
        playerView.mode = mode
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        layoutPlayer(animated: true)
    }

    func playerRequestsFullscreen(_ on: Bool) {
        rotate(toLandscape: on)
    }

    func playerDidClose() {
        playerActive = false
        playerView.isHidden = true
        playerView.mode = .expanded
        if view.bounds.width > view.bounds.height { rotate(toLandscape: false) }
        setNeedsStatusBarAppearanceUpdate()
        js("window.bomNative&&(bomNative.insets(0,0),bomNative.closed())")
    }

    // MARK: - Cầu nối JavaScript

    private func js(_ code: String) {
        web?.evaluateJavaScript(code, completionHandler: nil)
    }

    private func jsString(_ s: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: [s]),
              let str = String(data: data, encoding: .utf8) else { return "\"\"" }
        return String(str.dropFirst().dropLast())
    }

    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        guard let body = message.body as? [String: Any], let action = body["action"] as? String else {
            replyHandler(nil, "Yêu cầu không hợp lệ")
            return
        }
        switch action {
        case "fetch":
            guard let s = body["url"] as? String, let url = URL(string: s) else { replyHandler(nil, "Link không hợp lệ"); return }
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 30)
            req.setValue("BomTV-iOS", forHTTPHeaderField: "User-Agent")
            URLSession.shared.dataTask(with: req) { data, response, error in
                DispatchQueue.main.async {
                    if let error = error { replyHandler(nil, error.localizedDescription); return }
                    if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                        replyHandler(nil, "Máy chủ nguồn trả về lỗi \(http.statusCode)")
                        return
                    }
                    replyHandler(String(decoding: data ?? Data(), as: UTF8.self), nil)
                }
            }.resume()

        case "version":
            replyHandler(["app": appVersion, "build": appBuild, "api": MainViewController.nativeAPI, "web": loadedWebVersion], nil)

        case "ready":
            readyTimer?.invalidate()
            if playerActive, let c = playerView.current {
                js("window.bomNative&&bomNative.channel(\(jsString(c.key)))")
                sendInsets()
            }
            replyHandler(true, nil)

        case "play":
            let list = (body["list"] as? [[String: Any]] ?? []).compactMap { Channel($0) }
            let idx = (body["index"] as? NSNumber)?.intValue ?? 0
            guard !list.isEmpty else { replyHandler(nil, "Danh sách trống"); return }
            playerView.favorites = Set(body["favs"] as? [String] ?? [])
            let wasActive = playerActive
            playerActive = true
            playerView.play(channels: list, index: idx)
            if !wasActive {
                playerView.mode = .expanded
                playerView.isHidden = false
                layoutPlayer(animated: false)
                playerView.transform = CGAffineTransform(translationX: 0, y: -playerView.frame.height)
                UIView.animate(withDuration: 0.4, delay: 0, usingSpringWithDamping: 0.9, initialSpringVelocity: 0, options: [], animations: {
                    self.playerView.transform = .identity
                })
            } else if playerView.mode == .mini {
                playerView.mode = .expanded
                layoutPlayer(animated: true)
            }
            replyHandler(true, nil)

        case "epg":
            playerView.setEpg(key: body["key"] as? String ?? "",
                              now: body["now"] as? String ?? "",
                              time: body["nowTime"] as? String ?? "",
                              next: body["next"] as? String ?? "")
            replyHandler(true, nil)

        case "favs":
            playerView.favorites = Set(body["favs"] as? [String] ?? [])
            replyHandler(true, nil)

        case "stop":
            if playerActive { playerView.dismissAnimated(dy: -200) }
            replyHandler(true, nil)

        case "checkUpdate":
            let group = DispatchGroup()
            var newWeb = 0, newApp = 0, needNative = false
            group.enter()
            updater.checkWeb(current: loadedWebVersion, nativeAPI: MainViewController.nativeAPI) { v, need in
                newWeb = v; needNative = need; group.leave()
            }
            group.enter()
            updater.checkApp(build: appBuild) { v in newApp = v; group.leave() }
            group.notify(queue: .main) { replyHandler(["web": newWeb, "app": newApp, "needNative": needNative], nil) }

        case "reload":
            replyHandler(true, nil)
            DispatchQueue.main.async { self.loadPage() }

        case "open":
            if let s = body["url"] as? String, let url = URL(string: s) { UIApplication.shared.open(url) }
            replyHandler(true, nil)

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
