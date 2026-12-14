import Foundation
import SwiftUI
import CryptoKit

private enum IPAUpdateError: LocalizedError {
    case response, metadata, tooLarge, checksum, noRelease
    var errorDescription: String? {
        switch self {
        case .response: return "Máy chủ chưa cung cấp tệp. Hãy thử lại."
        case .metadata: return "Thông tin phiên bản hoặc đường tải không hợp lệ."
        case .tooLarge: return "Tệp vượt giới hạn 100 MB."
        case .checksum: return "SHA-256 không khớp. Đã hủy tệp tải."
        case .noRelease: return "Chưa có IPA iOS được phát hành."
        }
    }
}

private final class IPARequestDelegate: NSObject, URLSessionDownloadDelegate {
    let limit: Int64
    let progress: (Double?) -> Void
    init(limit: Int64 = 100 * 1024 * 1024, progress: @escaping (Double?) -> Void = { _ in }) {
        self.limit = limit; self.progress = progress
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(IPAUpdatePolicy.allowedHost(request.url) ? request : nil)
    }
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard totalBytesWritten <= limit, totalBytesExpectedToWrite <= limit else { downloadTask.cancel(); return }
        progress(totalBytesExpectedToWrite > 0 ? min(1, Double(totalBytesWritten) / Double(totalBytesExpectedToWrite)) : nil)
    }
    // The async URLSession download API owns the temporary file.
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {}
}

@MainActor final class IPAUpdater: ObservableObject {
    @Published private(set) var message = ""
    @Published private(set) var busy = false
    @Published private(set) var progress: Double?
    @Published private(set) var file: URL?
    private var task: Task<Void, Never>?
    private var generation = UUID()
    private let api = "https://api.github.com/repos/trisanghy/ue-boom-control"
    private let limit = 100 * 1024 * 1024
    private struct Ref: Decodable { let ref: String }
    private struct Release: Decodable {
        let tag_name: String
        let draft: Bool
        let assets: [Asset]
    }
    private struct Asset: Decodable {
        let name: String
        let browser_download_url: String
        let size: Int
    }
    static var installed: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0.0.0"
    }
    private func request(_ url: URL) throws -> URLRequest {
        guard IPAUpdatePolicy.allowedHost(url) else { throw IPAUpdateError.metadata }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        request.setValue("BOOM-Control-iOS", forHTTPHeaderField: "User-Agent")
        return request
    }
    private func valid(_ response: URLResponse) throws {
        guard let response = response as? HTTPURLResponse, response.statusCode == 200,
              IPAUpdatePolicy.allowedHost(response.url) else { throw IPAUpdateError.response }
    }
    private func get(_ url: URL, limit: Int) async throws -> Data {
        let (data,response) = try await URLSession.shared.data(for: request(url), delegate: IPARequestDelegate())
        try valid(response)
        guard data.count <= limit else { throw IPAUpdateError.tooLarge }
        return data
    }
    func start() {
        guard !busy else { return }
        generation = UUID()
        let token = generation
        if let file = file { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        file = nil; busy = true; progress = nil; message = "Đang kiểm tra phiên bản iOS…"
        task = Task { [weak self] in
            guard let self = self else { return }
            do { try await self.run(token) }
            catch {
                guard self.generation == token else { return }
                self.message = Task.isCancelled ? "Đã hủy cập nhật." : error.localizedDescription
            }
            guard self.generation == token else { return }
            self.busy = false; self.progress = nil; self.task = nil
        }
    }
    func cancel() {
        generation = UUID(); task?.cancel(); task = nil
        busy = false; progress = nil; message = "Đã hủy cập nhật."
    }
    private func run(_ token: UUID) async throws {
        let refs = try await get(URL(string: api + "/git/matching-refs/tags/ios-v")!, limit: 2 * 1024 * 1024)
        let tags = try JSONDecoder().decode([Ref].self, from: refs)
        guard let version = IPAUpdatePolicy.latest(tags.map(\.ref)) else { throw IPAUpdateError.noRelease }
        guard IPAUpdatePolicy.version(Self.installed) != nil else { throw IPAUpdateError.metadata }
        guard IPAUpdatePolicy.newer(version, than: Self.installed) else {
            message = "Đang dùng bản mới nhất: \(Self.installed)"; return
        }
        let data = try await get(URL(string: api + "/releases/tags/ios-v" + version)!, limit: 2 * 1024 * 1024)
        let release = try JSONDecoder().decode(Release.self, from: data)
        let name = IPAUpdatePolicy.fileName(version)
        guard !release.draft, release.tag_name == "ios-v" + version,
              let ipa = release.assets.first(where: { $0.name == name }), ipa.size > 0, ipa.size <= limit,
              let sums = release.assets.first(where: { $0.name == "SHA256SUMS.txt" }),
              let ipaURL = IPAUpdatePolicy.assetURL(version: version, name: name, url: ipa.browser_download_url),
              let sumsURL = IPAUpdatePolicy.assetURL(version: version, name: sums.name, url: sums.browser_download_url)
        else { throw IPAUpdateError.metadata }
        let checksumData = try await get(sumsURL, limit: 65536)
        guard let checksumText = String(data: checksumData, encoding: .utf8),
              let expected = IPAUpdatePolicy.checksum(checksumText, name: name) else { throw IPAUpdateError.checksum }
        try Task.checkCancellation()
        message = "Đang tải IPA \(version)…"
        let delegate = IPARequestDelegate { [weak self] value in
            Task { @MainActor in
                guard let self = self, self.generation == token, self.busy else { return }
                self.progress = value
            }
        }
        let (temporary,response) = try await URLSession.shared.download(for: request(ipaURL), delegate: delegate)
        defer { try? FileManager.default.removeItem(at: temporary) }
        try valid(response)
        let size = try temporary.resourceValues(forKeys: [.fileSizeKey]).fileSize
        guard size == ipa.size, ipa.size <= limit else { throw IPAUpdateError.metadata }
        message = "Đang kiểm tra SHA-256…"
        progress = nil
        let actual = try await Task.detached(priority: .utility) {
            let handle = try FileHandle(forReadingFrom: temporary)
            defer { try? handle.close() }
            var hash = SHA256()
            while let data = try handle.read(upToCount: 65536), !data.isEmpty { hash.update(data: data) }
            return hash.finalize().map { String(format: "%02x", $0) }.joined()
        }.value
        try Task.checkCancellation()
        guard generation == token else { throw CancellationError() }
        guard actual == expected else { throw IPAUpdateError.checksum }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("boom-ipa-" + token.uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let destination = folder.appendingPathComponent(name)
        do { try FileManager.default.moveItem(at: temporary, to: destination) }
        catch { try? FileManager.default.removeItem(at: folder); throw error }
        file = destination
        message = "Đã tải \(version) · SHA-256 hợp lệ. IPA chưa ký."
    }
}
