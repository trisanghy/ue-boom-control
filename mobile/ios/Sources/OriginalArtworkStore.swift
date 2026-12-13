import Foundation
import UIKit

actor OriginalArtworkStore {
    static let shared = OriginalArtworkStore()

    func load(_ id: String) async throws -> Data {
        guard let entry = OriginalArtworkCatalog.entries.first(where: { $0.id == id }), entry.isBounded else {
            throw URLError(.badURL)
        }
        try Task.checkCancellation()
        // The data asset contains the exact PNG, not an asset-catalog resampled image.
        guard let data = NSDataAsset(name: "original-speaker-" + id)?.data,
              entry.validates(data) else {
            throw URLError(.cannotDecodeContentData)
        }
        try Task.checkCancellation()
        return data
    }
}
