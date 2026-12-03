import UIKit
import AVFoundation
import AVKit
import MediaPlayer

enum PlayerMode { case expanded, mini }

protocol PlayerViewDelegate: AnyObject {
    func playerDidChange(channel: Channel)
    func playerToggledFavorite(channel: Channel, isFavorite: Bool)
    func playerRequestMode(_ mode: PlayerMode)
    func playerRequestsFullscreen(_ on: Bool)
    func playerDidClose()
}

final class VideoView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

final class PaddedLabel: UILabel {
    var insets = UIEdgeInsets(top: 2, left: 7, bottom: 2, right: 7)
    override func drawText(in rect: CGRect) { super.drawText(in: rect.inset(by: insets)) }
    override var intrinsicContentSize: CGSize {
        let s = super.intrinsicContentSize
        return CGSize(width: s.width + insets.left + insets.right, height: s.height + insets.top + insets.bottom)
    }
}

/// Trình phát của Bờm TV: video gốc iOS + cử chỉ vuốt + trình phát mini.
final class PlayerView: UIView, UIGestureRecognizerDelegate {
    weak var delegate: PlayerViewDelegate?

    var mode: PlayerMode = .expanded { didSet { applyMode() } }
    var isFull = false { didSet { if oldValue != isFull { applyMode() } } }
    var topInset: CGFloat = 0 { didSet { if oldValue != topInset { setNeedsLayout() } } }

    private(set) var channels: [Channel] = []
    private(set) var index = 0
    var favorites = Set<String>() { didSet { updateInfo() } }
    var current: Channel? { channels.indices.contains(index) ? channels[index] : nil }

    let player = AVPlayer()
    private let video = VideoView()
    private let info = UIView()
    private var pip: AVPictureInPictureController?
    private var statusObs: NSKeyValueObservation?
    private var tcsObs: NSKeyValueObservation?
    private var retried = false
    private var stallTimer: Timer?
    private var hideTimer: Timer?
    private var tagTimer: Timer?
    private var sleepTimer: Timer?
    private var sleepMinutes = 0
    private var panAxisX = true
    private var epgKey = ""
    private var epgNow = ""
    private var epgTime = ""
    private var epgNext = ""
    private static let imageCache = NSCache<NSString, UIImage>()

    // Lớp điều khiển trên video
    private let overlay = UIView()
    private let shade = CAGradientLayer()
    private let numLabel = PaddedLabel()
    private let titleLabel = UILabel()
    private let hintLabel = UILabel()
    private let liveLabel = UILabel()
    private let playBtn = UIButton(type: .system)
    private let sleepBtn = UIButton(type: .system)
    private let pipBtn = UIButton(type: .system)
    private let fullBtn = UIButton(type: .system)
    private let routeView = AVRoutePickerView()
    // Trạng thái
    private let statusLayer = UIView()
    private let spinner = UIActivityIndicatorView(style: .large)
    private let errorLabel = PaddedLabel()
    private let tagView = UIView()
    private let tagNum = PaddedLabel()
    private let tagName = UILabel()
    // Thanh thông tin
    private let logoBox = UIView()
    private let logoText = UILabel()
    private let logoView = UIImageView()
    private let nameLabel = UILabel()
    private let subLabel = UILabel()
    private let miniPlayBtn = UIButton(type: .system)
    private let favBtn = UIButton(type: .system)
    private let closeBtn = UIButton(type: .system)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        clipsToBounds = true

        video.backgroundColor = .black
        video.playerLayer.player = player
        video.playerLayer.videoGravity = .resizeAspect
        player.allowsExternalPlayback = true
        addSubview(video)

        setupStatus()
        setupOverlay()
        setupInfo()
        setupGestures()
        setupRemoteCommands()

        if AVPictureInPictureController.isPictureInPictureSupported() {
            pip = AVPictureInPictureController(playerLayer: video.playerLayer)
            if #available(iOS 14.2, *) { pip?.canStartPictureInPictureAutomaticallyFromInline = true }
        }
        tcsObs = player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in
            DispatchQueue.main.async { self?.updateStatus() }
        }
        applyMode()
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    // MARK: - Dựng giao diện

    private func symbol(_ name: String, _ size: CGFloat, _ weight: UIImage.SymbolWeight = .semibold) -> UIImage? {
        UIImage(systemName: name, withConfiguration: UIImage.SymbolConfiguration(pointSize: size, weight: weight))
    }

    private func setupStatus() {
        statusLayer.isUserInteractionEnabled = false
        addSubview(statusLayer)

        spinner.color = .white
        spinner.hidesWhenStopped = true
        spinner.translatesAutoresizingMaskIntoConstraints = false
        statusLayer.addSubview(spinner)

        errorLabel.insets = UIEdgeInsets(top: 12, left: 16, bottom: 12, right: 16)
        errorLabel.numberOfLines = 0
        errorLabel.textAlignment = .center
        errorLabel.font = .systemFont(ofSize: 15, weight: .semibold)
        errorLabel.textColor = .white
        errorLabel.backgroundColor = UIColor(white: 0, alpha: 0.72)
        errorLabel.layer.cornerRadius = 12
        errorLabel.clipsToBounds = true
        errorLabel.isHidden = true
        errorLabel.translatesAutoresizingMaskIntoConstraints = false
        statusLayer.addSubview(errorLabel)

        tagView.backgroundColor = UIColor(white: 0, alpha: 0.72)
        tagView.layer.cornerRadius = 14
        tagView.alpha = 0
        tagView.translatesAutoresizingMaskIntoConstraints = false
        statusLayer.addSubview(tagView)
        tagNum.font = .monospacedDigitSystemFont(ofSize: 16, weight: .heavy)
        tagNum.textColor = .white
        tagNum.backgroundColor = .bomAccent
        tagNum.layer.cornerRadius = 6
        tagNum.clipsToBounds = true
        tagName.font = .systemFont(ofSize: 19, weight: .heavy)
        tagName.textColor = .white
        let tagStack = UIStackView(arrangedSubviews: [tagNum, tagName])
        tagStack.spacing = 10
        tagStack.alignment = .center
        tagStack.translatesAutoresizingMaskIntoConstraints = false
        tagView.addSubview(tagStack)

        NSLayoutConstraint.activate([
            spinner.centerXAnchor.constraint(equalTo: statusLayer.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: statusLayer.centerYAnchor),
            errorLabel.centerXAnchor.constraint(equalTo: statusLayer.centerXAnchor),
            errorLabel.centerYAnchor.constraint(equalTo: statusLayer.centerYAnchor),
            errorLabel.widthAnchor.constraint(lessThanOrEqualTo: statusLayer.widthAnchor, multiplier: 0.86),
            tagView.centerXAnchor.constraint(equalTo: statusLayer.centerXAnchor),
            tagView.centerYAnchor.constraint(equalTo: statusLayer.centerYAnchor),
            tagView.widthAnchor.constraint(lessThanOrEqualTo: statusLayer.widthAnchor, multiplier: 0.86),
            tagStack.leadingAnchor.constraint(equalTo: tagView.leadingAnchor, constant: 16),
            tagStack.trailingAnchor.constraint(equalTo: tagView.trailingAnchor, constant: -16),
            tagStack.topAnchor.constraint(equalTo: tagView.topAnchor, constant: 11),
            tagStack.bottomAnchor.constraint(equalTo: tagView.bottomAnchor, constant: -11),
        ])
    }

    private func setupOverlay() {
        overlay.alpha = 0
        overlay.isUserInteractionEnabled = false
        overlay.insetsLayoutMarginsFromSafeArea = true
        overlay.layoutMargins = UIEdgeInsets(top: 10, left: 12, bottom: 6, right: 8)
        shade.colors = [UIColor(white: 0, alpha: 0.6).cgColor, UIColor.clear.cgColor, UIColor.clear.cgColor, UIColor(white: 0, alpha: 0.6).cgColor]
        shade.locations = [0, 0.35, 0.62, 1]
        overlay.layer.addSublayer(shade)
        addSubview(overlay)
        let g = overlay.layoutMarginsGuide

        numLabel.font = .monospacedDigitSystemFont(ofSize: 12, weight: .heavy)
        numLabel.textColor = .white
        numLabel.backgroundColor = .bomAccent
        numLabel.layer.cornerRadius = 5
        numLabel.clipsToBounds = true
        titleLabel.font = .systemFont(ofSize: 15, weight: .bold)
        titleLabel.textColor = .white
        let top = UIStackView(arrangedSubviews: [numLabel, titleLabel])
        top.spacing = 8
        top.alignment = .center
        top.translatesAutoresizingMaskIntoConstraints = false
        overlay.addSubview(top)

        hintLabel.font = .systemFont(ofSize: 11.5, weight: .medium)
        hintLabel.textColor = UIColor(white: 1, alpha: 0.85)
        hintLabel.translatesAutoresizingMaskIntoConstraints = false
        overlay.addSubview(hintLabel)

        let live = NSMutableAttributedString(string: "● ", attributes: [.foregroundColor: UIColor.bomLive])
        live.append(NSAttributedString(string: "TRỰC TIẾP", attributes: [.foregroundColor: UIColor.white]))
        liveLabel.attributedText = live
        liveLabel.font = .systemFont(ofSize: 12, weight: .heavy)
        liveLabel.translatesAutoresizingMaskIntoConstraints = false
        overlay.addSubview(liveLabel)

        playBtn.tintColor = .white
        playBtn.backgroundColor = UIColor(white: 0, alpha: 0.45)
        playBtn.layer.cornerRadius = 30
        playBtn.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        playBtn.translatesAutoresizingMaskIntoConstraints = false
        overlay.addSubview(playBtn)

        for b in [sleepBtn, pipBtn, fullBtn] { b.tintColor = .white }
        sleepBtn.setImage(symbol("moon.zzz", 17), for: .normal)
        sleepBtn.titleLabel?.font = .systemFont(ofSize: 12, weight: .bold)
        sleepBtn.addTarget(self, action: #selector(cycleSleep), for: .touchUpInside)
        pipBtn.setImage(symbol("pip.enter", 17), for: .normal)
        pipBtn.addTarget(self, action: #selector(togglePiP), for: .touchUpInside)
        pipBtn.isHidden = pip == nil
        fullBtn.addTarget(self, action: #selector(toggleFull), for: .touchUpInside)
        routeView.tintColor = .white
        routeView.activeTintColor = .bomAccent
        routeView.prioritizesVideoDevices = true
        let tools = UIStackView(arrangedSubviews: [sleepBtn, routeView, pipBtn, fullBtn])
        tools.spacing = 2
        tools.alignment = .center
        tools.translatesAutoresizingMaskIntoConstraints = false
        overlay.addSubview(tools)

        NSLayoutConstraint.activate([
            top.leadingAnchor.constraint(equalTo: g.leadingAnchor),
            top.topAnchor.constraint(equalTo: g.topAnchor),
            top.trailingAnchor.constraint(lessThanOrEqualTo: g.trailingAnchor),
            hintLabel.leadingAnchor.constraint(equalTo: g.leadingAnchor),
            hintLabel.topAnchor.constraint(equalTo: top.bottomAnchor, constant: 6),
            hintLabel.trailingAnchor.constraint(lessThanOrEqualTo: g.trailingAnchor),
            playBtn.centerXAnchor.constraint(equalTo: overlay.centerXAnchor),
            playBtn.centerYAnchor.constraint(equalTo: overlay.centerYAnchor),
            playBtn.widthAnchor.constraint(equalToConstant: 60),
            playBtn.heightAnchor.constraint(equalToConstant: 60),
            liveLabel.leadingAnchor.constraint(equalTo: g.leadingAnchor),
            liveLabel.centerYAnchor.constraint(equalTo: tools.centerYAnchor),
            tools.trailingAnchor.constraint(equalTo: g.trailingAnchor),
            tools.bottomAnchor.constraint(equalTo: g.bottomAnchor),
            sleepBtn.heightAnchor.constraint(equalToConstant: 40),
            sleepBtn.widthAnchor.constraint(greaterThanOrEqualToConstant: 40),
            routeView.widthAnchor.constraint(equalToConstant: 40),
            routeView.heightAnchor.constraint(equalToConstant: 40),
            pipBtn.widthAnchor.constraint(equalToConstant: 40),
            pipBtn.heightAnchor.constraint(equalToConstant: 40),
            fullBtn.widthAnchor.constraint(equalToConstant: 40),
            fullBtn.heightAnchor.constraint(equalToConstant: 40),
        ])
    }

    private func setupInfo() {
        info.backgroundColor = .bomBg
        addSubview(info)

        logoBox.backgroundColor = .bomAccent
        logoBox.layer.cornerRadius = 9
        logoBox.clipsToBounds = true
        logoText.font = .systemFont(ofSize: 10.5, weight: .heavy)
        logoText.textColor = .white
        logoText.textAlignment = .center
        logoText.adjustsFontSizeToFitWidth = true
        logoText.minimumScaleFactor = 0.6
        logoText.translatesAutoresizingMaskIntoConstraints = false
        logoView.contentMode = .scaleAspectFit
        logoView.backgroundColor = .white
        logoView.isHidden = true
        logoView.translatesAutoresizingMaskIntoConstraints = false
        logoBox.addSubview(logoText)
        logoBox.addSubview(logoView)
        logoBox.translatesAutoresizingMaskIntoConstraints = false

        nameLabel.font = .systemFont(ofSize: 17, weight: .bold)
        nameLabel.textColor = .white
        subLabel.font = .systemFont(ofSize: 12.5, weight: .medium)
        subLabel.textColor = .bomSub
        let texts = UIStackView(arrangedSubviews: [nameLabel, subLabel])
        texts.axis = .vertical
        texts.spacing = 2

        func round(_ b: UIButton, _ img: String) {
            b.setImage(symbol(img, 16), for: .normal)
            b.tintColor = .white
            b.backgroundColor = .bomCard
            b.layer.cornerRadius = 19
            b.translatesAutoresizingMaskIntoConstraints = false
            b.widthAnchor.constraint(equalToConstant: 38).isActive = true
            b.heightAnchor.constraint(equalToConstant: 38).isActive = true
        }
        round(miniPlayBtn, "pause.fill")
        round(favBtn, "star")
        round(closeBtn, "xmark")
        miniPlayBtn.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        favBtn.addTarget(self, action: #selector(toggleFav), for: .touchUpInside)
        closeBtn.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)

        let row = UIStackView(arrangedSubviews: [logoBox, texts, miniPlayBtn, favBtn, closeBtn])
        row.spacing = 10
        row.alignment = .center
        row.setCustomSpacing(12, after: logoBox)
        row.translatesAutoresizingMaskIntoConstraints = false
        info.addSubview(row)
        info.insetsLayoutMarginsFromSafeArea = true
        info.layoutMargins = UIEdgeInsets(top: 0, left: 14, bottom: 0, right: 12)

        NSLayoutConstraint.activate([
            logoBox.widthAnchor.constraint(equalToConstant: 42),
            logoBox.heightAnchor.constraint(equalToConstant: 42),
            logoText.leadingAnchor.constraint(equalTo: logoBox.leadingAnchor, constant: 3),
            logoText.trailingAnchor.constraint(equalTo: logoBox.trailingAnchor, constant: -3),
            logoText.centerYAnchor.constraint(equalTo: logoBox.centerYAnchor),
            logoView.topAnchor.constraint(equalTo: logoBox.topAnchor),
            logoView.bottomAnchor.constraint(equalTo: logoBox.bottomAnchor),
            logoView.leadingAnchor.constraint(equalTo: logoBox.leadingAnchor),
            logoView.trailingAnchor.constraint(equalTo: logoBox.trailingAnchor),
            row.leadingAnchor.constraint(equalTo: info.layoutMarginsGuide.leadingAnchor),
            row.trailingAnchor.constraint(equalTo: info.layoutMarginsGuide.trailingAnchor),
            row.centerYAnchor.constraint(equalTo: info.centerYAnchor),
        ])
    }

    private func setupGestures() {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(onPan(_:)))
        pan.delegate = self
        addGestureRecognizer(pan)
        let dbl = UITapGestureRecognizer(target: self, action: #selector(onDoubleTap))
        dbl.numberOfTapsRequired = 2
        dbl.delegate = self
        addGestureRecognizer(dbl)
        let tap = UITapGestureRecognizer(target: self, action: #selector(onTap))
        tap.delegate = self
        tap.require(toFail: dbl)
        addGestureRecognizer(tap)
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let v = touch.view else { return true }
        if v is UIControl || v.isDescendant(of: routeView) { return false }
        return true
    }

    // MARK: - Bố cục

    private func place(_ v: UIView, _ r: CGRect) {
        v.bounds = CGRect(origin: .zero, size: r.size)
        v.center = CGPoint(x: r.midX, y: r.midY)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let b = bounds
        var videoRect: CGRect
        if mode == .mini {
            let vw = min(114, b.width * 0.35)
            videoRect = CGRect(x: 0, y: 0, width: vw, height: b.height)
            info.frame = CGRect(x: vw, y: 0, width: b.width - vw, height: b.height)
        } else if isFull {
            videoRect = b
            info.frame = .zero
        } else {
            let vh = (b.width * 9 / 16).rounded()
            videoRect = CGRect(x: 0, y: topInset, width: b.width, height: vh)
            info.frame = CGRect(x: 0, y: topInset + vh, width: b.width, height: max(0, b.height - topInset - vh))
        }
        place(video, videoRect)
        overlay.frame = videoRect
        statusLayer.frame = videoRect
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        shade.frame = overlay.bounds
        CATransaction.commit()
    }

    private func applyMode() {
        let mini = mode == .mini
        logoBox.isHidden = mini
        favBtn.isHidden = mini
        miniPlayBtn.isHidden = !mini
        info.isHidden = isFull
        info.backgroundColor = mini ? .bomCard : .bomBg
        backgroundColor = mini ? .bomCard : .black
        layer.cornerRadius = mini ? 14 : 0
        nameLabel.font = mini ? .systemFont(ofSize: 14.5, weight: .semibold) : .systemFont(ofSize: 17, weight: .bold)
        info.layoutMargins = mini ? UIEdgeInsets(top: 0, left: 10, bottom: 0, right: 8) : UIEdgeInsets(top: 0, left: 14, bottom: 0, right: 12)
        tagView.isHidden = mini
        errorLabel.font = .systemFont(ofSize: mini ? 11 : 15, weight: .semibold)
        if mini { showControls(false) }
        fullBtn.setImage(symbol(isFull ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right", 17), for: .normal)
        setNeedsLayout()
    }

    // MARK: - Phát kênh

    func play(channels: [Channel], index: Int) {
        self.channels = channels
        self.index = max(0, min(index, channels.count - 1))
        retried = false
        load()
    }

    func stop() {
        stallTimer?.invalidate()
        statusObs = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        sleepTimer?.invalidate()
        sleepMinutes = 0
        updateSleepButton()
    }

    private func load() {
        guard let c = current, let url = URL(string: c.url) else { return }
        stallTimer?.invalidate()
        statusObs = nil
        errorLabel.isHidden = true
        spinner.startAnimating()
        let item = AVPlayerItem(asset: AVURLAsset(url: url))
        item.preferredForwardBufferDuration = 4
        statusObs = item.observe(\.status, options: [.new]) { [weak self] it, _ in
            DispatchQueue.main.async { self?.itemStatusChanged(it) }
        }
        player.replaceCurrentItem(with: item)
        player.play()
        updateInfo()
        updateNowPlaying()
        stallTimer = Timer.scheduledTimer(withTimeInterval: 20, repeats: false) { [weak self] _ in
            guard let self = self else { return }
            if self.player.timeControlStatus != .playing { self.showError() }
        }
    }

    private func itemStatusChanged(_ item: AVPlayerItem) {
        guard item == player.currentItem, item.status == .failed else { return }
        if !retried {
            retried = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in self?.load() }
        } else {
            showError()
        }
    }

    private func showError() {
        stallTimer?.invalidate()
        spinner.stopAnimating()
        errorLabel.text = mode == .mini ? "Không phát được" : "Kênh tạm thời không phát được\nVuốt ← → để chuyển kênh khác"
        errorLabel.isHidden = false
    }

    private func updateStatus() {
        switch player.timeControlStatus {
        case .playing:
            spinner.stopAnimating()
            errorLabel.isHidden = true
            stallTimer?.invalidate()
            retried = false
        case .waitingToPlayAtSpecifiedRate:
            if errorLabel.isHidden { spinner.startAnimating() }
        default:
            spinner.stopAnimating()
        }
        let playing = player.rate > 0 || player.timeControlStatus != .paused
        playBtn.setImage(symbol(playing ? "pause.fill" : "play.fill", 26), for: .normal)
        miniPlayBtn.setImage(symbol(playing ? "pause.fill" : "play.fill", 16), for: .normal)
        MPNowPlayingInfoCenter.default().nowPlayingInfo?[MPNowPlayingInfoPropertyPlaybackRate] = playing ? 1.0 : 0.0
    }

    func step(_ d: Int) {
        guard !channels.isEmpty else { return }
        index = (index + d + channels.count) % channels.count
        retried = false
        load()
        showTag()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if let c = current { delegate?.playerDidChange(channel: c) }
    }

    private func switchAnimated(_ d: Int) {
        let w = bounds.width
        UIView.animate(withDuration: 0.16, animations: {
            self.video.transform = CGAffineTransform(translationX: d > 0 ? -w : w, y: 0)
            self.video.alpha = 0.2
        }, completion: { _ in
            self.step(d)
            self.video.transform = CGAffineTransform(translationX: d > 0 ? w * 0.35 : -w * 0.35, y: 0)
            UIView.animate(withDuration: 0.32, delay: 0, usingSpringWithDamping: 0.9, initialSpringVelocity: 0, options: [.allowUserInteraction], animations: {
                self.video.transform = .identity
                self.video.alpha = 1
            })
        })
    }

    private func updateInfo() {
        guard let c = current else { return }
        nameLabel.text = c.name
        let now = epgKey == c.key ? epgNow : c.epgNow
        let sub = NSMutableAttributedString(string: "● Trực tiếp", attributes: [.foregroundColor: UIColor.bomLive, .font: UIFont.systemFont(ofSize: 12.5, weight: .bold)])
        if !now.isEmpty {
            sub.append(NSAttributedString(string: "  " + now, attributes: [.foregroundColor: UIColor(white: 0.88, alpha: 1)]))
        } else if !c.sub.isEmpty {
            sub.append(NSAttributedString(string: "  " + c.sub, attributes: [.foregroundColor: UIColor.bomSub]))
        }
        subLabel.attributedText = sub
        hintLabel.text = (epgKey == c.key && !epgNext.isEmpty) ? "Tiếp theo " + epgNext : nil
        numLabel.text = String(format: "%02d", c.num)
        titleLabel.text = c.name
        let fav = favorites.contains(c.key)
        favBtn.setImage(symbol(fav ? "star.fill" : "star", 16), for: .normal)
        favBtn.tintColor = fav ? .bomGold : .white
        logoText.text = c.initials
        logoView.image = nil
        logoView.isHidden = true
        loadLogo(c)
    }

    /// Lịch phát sóng của kênh đang xem (do giao diện gửi sang).
    func setEpg(key: String, now: String, time: String, next: String) {
        epgKey = key
        epgNow = now
        epgTime = time
        epgNext = next
        guard current?.key == key else { return }
        updateInfo()
        var info = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? [:]
        info[MPMediaItemPropertyArtist] = now.isEmpty ? "Bờm TV · Trực tiếp" : "Đang chiếu: " + now
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func loadLogo(_ c: Channel) {
        guard !c.logo.isEmpty, let url = URL(string: c.logo) else { return }
        if let img = PlayerView.imageCache.object(forKey: c.logo as NSString) { setLogo(img, for: c); return }
        URLSession.shared.dataTask(with: url) { [weak self] data, _, _ in
            guard let data = data, let img = UIImage(data: data) else { return }
            PlayerView.imageCache.setObject(img, forKey: c.logo as NSString)
            DispatchQueue.main.async { self?.setLogo(img, for: c) }
        }.resume()
    }

    private func setLogo(_ img: UIImage, for c: Channel) {
        guard current?.key == c.key else { return }
        logoView.image = img
        logoView.isHidden = false
        var info = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? [:]
        info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func showTag() {
        guard let c = current, mode == .expanded else { return }
        tagNum.text = String(format: "%02d", c.num)
        tagName.text = c.name
        tagTimer?.invalidate()
        UIView.animate(withDuration: 0.15) { self.tagView.alpha = 1 }
        tagTimer = Timer.scheduledTimer(withTimeInterval: 1.4, repeats: false) { [weak self] _ in
            UIView.animate(withDuration: 0.25) { self?.tagView.alpha = 0 }
        }
    }

    // MARK: - Điều khiển

    func showControls(_ on: Bool, hideAfter: TimeInterval = 3.5) {
        hideTimer?.invalidate()
        overlay.isUserInteractionEnabled = on
        UIView.animate(withDuration: 0.2) { self.overlay.alpha = on ? 1 : 0 }
        if on {
            hideTimer = Timer.scheduledTimer(withTimeInterval: hideAfter, repeats: false) { [weak self] _ in self?.showControls(false) }
        }
    }

    @objc func togglePlay() {
        if player.timeControlStatus == .paused { player.play() } else { player.pause() }
        if overlay.alpha > 0 { showControls(true) }
    }

    @objc func togglePiP() {
        guard let pip = pip else { return }
        if pip.isPictureInPictureActive { pip.stopPictureInPicture() } else { pip.startPictureInPicture() }
    }

    @objc private func toggleFull() { delegate?.playerRequestsFullscreen(!isFull) }

    @objc private func toggleFav() {
        guard let c = current else { return }
        let on = !favorites.contains(c.key)
        if on { favorites.insert(c.key) } else { favorites.remove(c.key) }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        delegate?.playerToggledFavorite(channel: c, isFavorite: on)
    }

    @objc private func closeTapped() { dismissAnimated(dy: mode == .mini ? 120 : -200) }

    @objc func cycleSleep() {
        let steps = [0, 15, 30, 60, 90, 120]
        let i = steps.firstIndex(of: sleepMinutes) ?? 0
        sleepMinutes = steps[(i + 1) % steps.count]
        sleepTimer?.invalidate()
        if sleepMinutes > 0 {
            sleepTimer = Timer.scheduledTimer(withTimeInterval: TimeInterval(sleepMinutes * 60), repeats: false) { [weak self] _ in
                self?.player.pause()
                self?.sleepMinutes = 0
                self?.updateSleepButton()
            }
        }
        updateSleepButton()
        showControls(true)
        showToastTag(sleepMinutes > 0 ? "Tự tắt sau \(sleepMinutes) phút" : "Đã tắt hẹn giờ")
    }

    private func updateSleepButton() {
        sleepBtn.setTitle(sleepMinutes > 0 ? " \(sleepMinutes)′" : nil, for: .normal)
        sleepBtn.tintColor = sleepMinutes > 0 ? .bomAccent : .white
    }

    private func showToastTag(_ text: String) {
        guard mode == .expanded else { return }
        tagNum.isHidden = true
        tagName.text = text
        tagTimer?.invalidate()
        UIView.animate(withDuration: 0.15) { self.tagView.alpha = 1 }
        tagTimer = Timer.scheduledTimer(withTimeInterval: 1.6, repeats: false) { [weak self] _ in
            UIView.animate(withDuration: 0.25, animations: { self?.tagView.alpha = 0 }, completion: { _ in self?.tagNum.isHidden = false })
        }
    }

    @objc private func onTap() {
        if mode == .mini { delegate?.playerRequestMode(.expanded); return }
        showControls(overlay.alpha < 0.5)
    }

    @objc private func onDoubleTap() {
        guard mode == .expanded else { return }
        toggleZoom()
    }

    var isZoomed: Bool { video.playerLayer.videoGravity == .resizeAspectFill }
    var sleepMinutesValue: Int { sleepMinutes }

    func changeVolume(_ d: Float) {
        player.isMuted = false
        player.volume = max(0, min(1, player.volume + d))
        showToastTag("Âm lượng \(Int((player.volume * 100).rounded()))%")
    }

    func toggleMute() {
        player.isMuted.toggle()
        showToastTag(player.isMuted ? "Đã tắt tiếng" : "Đã bật tiếng")
    }

    func showInfo() {
        guard mode == .expanded else { return }
        showControls(true)
        showTag()
    }

    func toggleZoom() {
        let fill = video.playerLayer.videoGravity == .resizeAspect
        video.playerLayer.videoGravity = fill ? .resizeAspectFill : .resizeAspect
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        showToastTag(fill ? "Phóng to vừa màn hình" : "Hiển thị đầy đủ khung hình")
    }

    func dismissAnimated(dy: CGFloat) {
        UIView.animate(withDuration: 0.25, animations: {
            self.transform = CGAffineTransform(translationX: 0, y: dy)
            self.alpha = 0
        }, completion: { _ in
            self.stop()
            self.transform = .identity
            self.alpha = 1
            self.delegate?.playerDidClose()
        })
    }

    @objc private func onPan(_ g: UIPanGestureRecognizer) {
        let t = g.translation(in: self)
        let v = g.velocity(in: self)
        switch g.state {
        case .began:
            panAxisX = abs(v.x) > abs(v.y)
            if mode == .expanded { showControls(false) }
        case .changed:
            if mode == .mini {
                if panAxisX {
                    transform = CGAffineTransform(translationX: t.x, y: 0)
                    alpha = 1 - min(abs(t.x) / 320, 0.6)
                } else {
                    transform = CGAffineTransform(translationX: 0, y: t.y > 0 ? t.y : t.y * 0.4)
                }
            } else if panAxisX {
                video.transform = CGAffineTransform(translationX: t.x, y: 0)
            } else if isFull {
                video.transform = CGAffineTransform(translationX: 0, y: max(0, t.y) * 0.5)
            } else {
                let dy = max(0, t.y)
                let p = min(dy / 320, 1)
                let s = 1 - 0.3 * p
                transform = CGAffineTransform(translationX: 0, y: dy * 0.9).scaledBy(x: s, y: s)
                info.alpha = 1 - p
            }
        case .ended, .cancelled, .failed:
            if mode == .mini {
                if !panAxisX && (t.y < -24 || v.y < -400) {
                    delegate?.playerRequestMode(.expanded)
                } else if (!panAxisX && (t.y > 30 || v.y > 400)) || (panAxisX && (abs(t.x) > 120 || abs(v.x) > 800)) {
                    let dx: CGFloat = panAxisX ? (t.x < 0 ? -bounds.width - 40 : bounds.width + 40) : 0
                    UIView.animate(withDuration: 0.22, animations: {
                        self.transform = CGAffineTransform(translationX: dx, y: self.panAxisX ? 0 : 120)
                        self.alpha = 0
                    }, completion: { _ in
                        self.stop()
                        self.transform = .identity
                        self.alpha = 1
                        self.delegate?.playerDidClose()
                    })
                } else {
                    UIView.animate(withDuration: 0.3, delay: 0, usingSpringWithDamping: 0.85, initialSpringVelocity: 0, options: [], animations: {
                        self.transform = .identity
                        self.alpha = 1
                    })
                }
                return
            }
            if panAxisX {
                if abs(t.x) > bounds.width * 0.2 || abs(v.x) > 650 {
                    switchAnimated(t.x < 0 ? 1 : -1)
                } else {
                    UIView.animate(withDuration: 0.3, delay: 0, usingSpringWithDamping: 0.85, initialSpringVelocity: 0, options: [], animations: {
                        self.video.transform = .identity
                    })
                }
            } else if isFull {
                UIView.animate(withDuration: 0.25) { self.video.transform = .identity }
                if t.y > 80 || v.y > 700 { delegate?.playerRequestsFullscreen(false) }
            } else if t.y > 90 || v.y > 700 {
                info.alpha = 1
                delegate?.playerRequestMode(.mini)
            } else {
                UIView.animate(withDuration: 0.35, delay: 0, usingSpringWithDamping: 0.85, initialSpringVelocity: 0, options: [], animations: {
                    self.transform = .identity
                    self.info.alpha = 1
                })
            }
        default:
            break
        }
    }

    // MARK: - Màn hình khóa / Trung tâm điều khiển

    private func setupRemoteCommands() {
        let cc = MPRemoteCommandCenter.shared()
        cc.playCommand.addTarget { [weak self] _ in self?.player.play(); return .success }
        cc.pauseCommand.addTarget { [weak self] _ in self?.player.pause(); return .success }
        cc.togglePlayPauseCommand.addTarget { [weak self] _ in self?.togglePlay(); return .success }
        cc.nextTrackCommand.addTarget { [weak self] _ in self?.step(1); return .success }
        cc.previousTrackCommand.addTarget { [weak self] _ in self?.step(-1); return .success }
        cc.changePlaybackPositionCommand.isEnabled = false
        cc.skipForwardCommand.isEnabled = false
        cc.skipBackwardCommand.isEnabled = false
    }

    private func updateNowPlaying() {
        guard let c = current else { return }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: c.name,
            MPMediaItemPropertyArtist: "Bờm TV · Trực tiếp",
            MPNowPlayingInfoPropertyIsLiveStream: true,
            MPNowPlayingInfoPropertyPlaybackRate: 1.0,
        ]
        if let img = PlayerView.imageCache.object(forKey: c.logo as NSString) {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}
