import Foundation

enum IPAUpdatePolicy {
    static let prefix = "refs/tags/ios-v"
    static let repository = "https://github.com/trisanghy/ue-boom-control/releases/download/"
    static func version(_ value: String) -> [Int]? {
        let pieces = value.split(separator: ".", omittingEmptySubsequences: false)
        guard pieces.count == 3 else { return nil }
        let numbers = pieces.compactMap { part -> Int? in
            guard !part.isEmpty, part.utf8.allSatisfy({ (48...57).contains($0) }),
                  let number = Int(part), (0...999999).contains(number), String(number) == part else { return nil }
            return number
        }
        return numbers.count == 3 ? numbers : nil
    }
    static func newer(_ candidate: String, than installed: String) -> Bool {
        guard let a = version(candidate), let b = version(installed) else { return false }
        return b.lexicographicallyPrecedes(a)
    }
    static func latest(_ refs: [String]) -> String? {
        refs.compactMap { ref -> String? in
            guard ref.hasPrefix(prefix) else { return nil }
            let value = String(ref.dropFirst(prefix.count))
            return version(value) == nil ? nil : value
        }.max { newer($1, than: $0) }
    }
    static func fileName(_ version: String) -> String { "BOOM-Control-\(version)-unsigned.ipa" }
    static func assetURL(version: String, name: String, url: String) -> URL? {
        guard self.version(version) != nil,
              [fileName(version), "SHA256SUMS.txt"].contains(name),
              url == repository + "ios-v\(version)/" + name else { return nil }
        return URL(string: url)
    }
    static func checksum(_ text: String, name: String) -> String? {
        let matches = text.split(whereSeparator: \.isNewline).compactMap { line -> String? in
            let fields = line.split(whereSeparator: \.isWhitespace)
            guard fields.count == 2, fields[1] == Substring(name) || fields[1] == Substring("*" + name) else { return nil }
            let digest = fields[0].lowercased()
            guard digest.utf8.count == 64, digest.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else { return nil }
            return digest
        }
        return matches.count == 1 ? matches[0] : nil
    }
    static func allowedHost(_ url: URL?) -> Bool {
        guard let url = url, url.scheme == "https", url.user == nil, url.password == nil, url.port == nil || url.port == 443 else { return false }
        return ["api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"].contains(url.host ?? "")
    }
}
