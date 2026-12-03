import Foundation

struct Channel {
    let key: String
    let name: String
    let url: String
    let sub: String
    let logo: String
    let num: Int
    let epgNow: String

    init?(_ d: [String: Any]) {
        guard let k = d["k"] as? String, let u = d["u"] as? String else { return nil }
        key = k
        url = u
        name = d["n"] as? String ?? ""
        sub = d["g"] as? String ?? ""
        logo = d["logo"] as? String ?? ""
        num = (d["num"] as? NSNumber)?.intValue ?? 0
        epgNow = d["e"] as? String ?? ""
    }

    var initials: String {
        let words = name.split(separator: " ")
        guard let first = words.first else { return "TV" }
        var s = String(first)
        if s.count <= 3, words.count > 1, words[1].count <= 3 { s += " " + words[1] }
        return String(s.prefix(6))
    }
}
