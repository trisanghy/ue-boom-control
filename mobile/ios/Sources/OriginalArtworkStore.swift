import Foundation
import UIKit

actor OriginalArtworkStore {
    static let shared = OriginalArtworkStore()
    private var generation = 0

    func load(_ id: String) async throws -> Data {
        generation += 1
        let token = generation
        guard let entry = OriginalArtworkCatalog.entries.first(where: { $0.id == id }), entry.isBounded else {
            throw URLError(.badURL)
        }
        let revision = OriginalArtworkCatalog.revision
        let directory = try FileManager.default.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("SelectedArtwork", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let file = directory.appendingPathComponent(revision + "-" + id + ".png")
        if let size = (try? FileManager.default.attributesOfItem(atPath: file.path)[.size]) as? NSNumber,
           size.intValue == entry.originalBytes, let cached = try? Data(contentsOf: file), entry.validates(cached) {
            try Task.checkCancellation()
            return cached
        }
        // The generator fetches this exact commit from the original Mac repository.
        guard let url = URL(string: "https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-" + revision + "/ue-boom-control/assets/approved/v1/full/" + id + ".png") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.setValue("UEBoomControl/approved-art-v1", forHTTPHeaderField: "User-Agent")
        let (stream, response) = try await URLSession.shared.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
              response.expectedContentLength < 0 || response.expectedContentLength == Int64(entry.originalBytes)
        else { throw URLError(.badServerResponse) }
        var data = Data()
        data.reserveCapacity(entry.originalBytes)
        for try await byte in stream {
            try Task.checkCancellation()
            guard data.count < entry.originalBytes else { throw URLError(.dataLengthExceedsMaximum) }
            data.append(byte)
        }
        guard generation == token, entry.validates(data) else { throw URLError(.cannotDecodeContentData) }
        try Task.checkCancellation()
        // Cache is optional: a full disk must not prevent using verified artwork.
        if (try? data.write(to: file, options: .atomic)) != nil {
            for old in (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? [] where old != file && old.pathExtension == "png" {
                try? FileManager.default.removeItem(at: old)
            }
        }
        return data
    }
}
