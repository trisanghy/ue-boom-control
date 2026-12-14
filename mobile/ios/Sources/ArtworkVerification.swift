import Foundation
import CryptoKit
import ImageIO

struct OriginalArtworkEntry: Decodable {
    let id: String
    let originalWidth: Int
    let originalHeight: Int
    let originalBytes: Int
    let originalSha256: String

    var isBounded: Bool {
        (1...32 * 1024 * 1024).contains(originalBytes) &&
        (100...8192).contains(originalWidth) &&
        (250...8192).contains(originalHeight) &&
        originalWidth * originalHeight <= 33_554_432
    }

    func validates(_ data: Data) -> Bool {
        guard isBounded, data.count == originalBytes,
              data.prefix(8).elementsEqual([UInt8]( [137, 80, 78, 71, 13, 10, 26, 10] )),
              SHA256.hash(data: data).map({ String(format: "%02x", Int($0)) }).joined() == originalSha256,
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [String: Any],
              (props[kCGImagePropertyPixelWidth as String] as? NSNumber)?.intValue == originalWidth,
              (props[kCGImagePropertyPixelHeight as String] as? NSNumber)?.intValue == originalHeight
        else { return false }
        return true
    }
}
