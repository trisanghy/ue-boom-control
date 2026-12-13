import Foundation

actor OriginalArtworkStore {
    static let shared = OriginalArtworkStore()
    private var generation = UUID()

    func load(_ id: String) async throws -> Data {
        guard let entry = OriginalArtworkCatalog.entries.first(where: { $0.id == id }), entry.isBounded else {
            throw URLError(.badURL)
        }
        try Task.checkCancellation()
        let token = UUID()
        generation = token
        let manager = FileManager.default
        let directory = try manager.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("selected-artwork", isDirectory: true)
        try manager.createDirectory(at: directory, withIntermediateDirectories: true)
        let file = directory.appendingPathComponent(OriginalArtworkCatalog.revision + "-" + id + ".png")
        if let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
           size == entry.originalBytes,
           let cached = try? Data(contentsOf: file), entry.validates(cached) {
            try Task.checkCancellation()
            prune(directory, keeping: file)
            return cached
        }
        try? manager.removeItem(at: file)
        let address = "https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-" + OriginalArtworkCatalog.revision + "/ue-boom-control/assets/approved/v1/full/" + id + ".png"
        guard let url = URL(string: address) else { throw URLError(.badURL) }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.setValue("UEBoomControl/approved-art-v1", forHTTPHeaderField: "User-Agent")
        request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
        let (bytes, response) = try await URLSession.shared.bytes(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              http.url == url,
              response.expectedContentLength == -1 || response.expectedContentLength == Int64(entry.originalBytes) else {
            throw URLError(.badServerResponse)
        }
        var data = Data()
        data.reserveCapacity(entry.originalBytes)
        for try await byte in bytes {
            guard data.count < entry.originalBytes else { throw URLError(.dataLengthExceedsMaximum) }
            data.append(byte)
            if data.count % 16384 == 0 {
                try Task.checkCancellation()
                guard generation == token else { throw CancellationError() }
            }
        }
        try Task.checkCancellation()
        guard generation == token else { throw CancellationError() }
        guard entry.validates(data) else { throw URLError(.cannotDecodeContentData) }
        // A cache write failure must not prevent a verified image from displaying.
        if (try? data.write(to: file, options: .atomic)) != nil {
            prune(directory, keeping: file)
        }
        return data
    }

    private func prune(_ directory: URL, keeping file: URL) {
        let manager = FileManager.default
        for item in (try? manager.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
            where item != file && item.pathExtension == "png" {
            try? manager.removeItem(at: item)
        }
    }
}
