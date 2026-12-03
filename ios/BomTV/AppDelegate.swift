import UIKit
import AVFoundation

extension UIColor {
    static let bomBg = UIColor(red: 0.043, green: 0.047, blue: 0.063, alpha: 1)
    static let bomCard = UIColor(red: 0.110, green: 0.122, blue: 0.153, alpha: 1)
    static let bomAccent = UIColor(red: 0.949, green: 0.549, blue: 0.094, alpha: 1)
    static let bomGold = UIColor(red: 1.0, green: 0.773, blue: 0.239, alpha: 1)
    static let bomLive = UIColor(red: 1.0, green: 0.353, blue: 0.322, alpha: 1)
    static let bomSub = UIColor(red: 0.569, green: 0.596, blue: 0.659, alpha: 1)
}

/// Bờm TV — phát triển bởi dRagon studio.
@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // Phát tiếng cả khi gạt im lặng, cho phép hình trong hình và phát nền.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)

        let w = UIWindow(frame: UIScreen.main.bounds)
        w.backgroundColor = .bomBg
        w.overrideUserInterfaceStyle = .dark
        w.rootViewController = MainViewController()
        w.makeKeyAndVisible()
        window = w
        return true
    }
}
