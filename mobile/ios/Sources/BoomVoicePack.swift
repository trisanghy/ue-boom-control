import Foundation
import CryptoKit
import Compression
import AVFoundation

// Optional offline voice. Discover only complete, numbered voice releases.
// All bytes are validated before atomically replacing an existing package.
final class BoomVoiceDownload: NSObject, URLSessionDownloadDelegate {
    private var done: ((Result<Data, Error>) -> Void)?
    private let progress: (Int) -> Void
    init(progress: @escaping (Int) -> Void) { self.progress = progress }
    func start(_ url: URL, completion: @escaping (Result<Data, Error>) -> Void) {
        done = completion
        let session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: nil)
        session.downloadTask(with: url).resume()
        session.finishTasksAndInvalidate()
    }
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        if totalBytesWritten > 32 * 1024 * 1024 { downloadTask.cancel(); return }
        if totalBytesExpectedToWrite > 0 { progress(min(95, Int(totalBytesWritten * 95 / totalBytesExpectedToWrite))) }
    }
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        let result = Result<Data, Error> {
            guard (downloadTask.response as? HTTPURLResponse)?.statusCode == 200 else { throw BoomVoicePack.invalid }
            let size = try location.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0, size <= 32 * 1024 * 1024 else { throw BoomVoicePack.invalid }
            return try Data(contentsOf: location)
        }
        let callback = done; done = nil; callback?(result)
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let callback = done { done = nil; callback(.failure(error ?? BoomVoicePack.invalid)) }
    }
}
final class BoomVoicePack: NSObject, AVAudioPlayerDelegate {
    static let invalid = NSError(domain: "BoomVoicePack", code: 1)
    private let fm = FileManager.default
    private var player: AVAudioPlayer?
    private var completion: (() -> Void)?
    private var playingRoute: (() -> Bool)?
    private var installing = false
    private var lastCheck = Date.distantPast
    private var root: URL {
        fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("UEBoomVoice", isDirectory: true)
    }
    private struct Asset: Decodable { let name: String; let size: Int }
    private struct Release: Decodable {
        let tag_name: String; let draft: Bool; let assets: [Asset]
        var version: Int? {
            let prefix = "voice-vi-female-v"
            guard tag_name.hasPrefix(prefix), let v = Int(tag_name.dropFirst(prefix.count)), v > 0,
                  tag_name == prefix + String(v) else { return nil }
            return v
        }
        var zip: String { "boom-" + tag_name + ".zip" }
        var complete: Bool { assets.contains { $0.name == zip && $0.size > 0 && $0.size <= 32 * 1024 * 1024 } && assets.contains { $0.name == zip + ".sha256" } }
    }
    private static func filename(_ n: Int) -> String { String(format: "%03d.wav", n) }
    private func valid(_ directory: URL) -> Bool {
        (0...100).allSatisfy { n in
            guard let values = try? directory.appendingPathComponent(Self.filename(n)).resourceValues(forKeys: [.fileSizeKey]), let size = values.fileSize else { return false }
            return size >= 44 && size <= 512 * 1024
        }
    }
    private var installed: URL? {
        let dirs = (try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: nil)) ?? []
        let prefix = "voice-vi-female-v"
        return dirs.filter { $0.lastPathComponent.hasPrefix(prefix) && Int($0.lastPathComponent.dropFirst(prefix.count)) != nil }
            .sorted { (Int($0.lastPathComponent.dropFirst(prefix.count)) ?? 0) > (Int($1.lastPathComponent.dropFirst(prefix.count)) ?? 0) }.first { valid($0) }
    }
    var ready: Bool { installed != nil }
    var busy: Bool { installing || player != nil }
    func remove() { guard !busy else { return }; try? fm.removeItem(at: root) }
    private func read(_ url: URL) async throws -> Data {
        let (data, response) = try await URLSession.shared.data(from: url)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw Self.invalid }
        return data
    }
    private func latest() async throws -> Release {
        var candidates: [Release] = []
        for page in 1...10 {
            let url = URL(string: "https://api.github.com/repos/trisanghy/ue-boom-control/releases?per_page=100&page=\(page)")!
            let releases = try JSONDecoder().decode([Release].self, from: try await read(url))
            candidates += releases.filter { !$0.draft && $0.version != nil && $0.complete }
            if releases.count < 100 || !candidates.isEmpty { break }
        }
        guard let latest = candidates.max(by: { ($0.version ?? 0) < ($1.version ?? 0) }) else { throw Self.invalid }
        return latest
    }
    // Python zipfile emits local headers with explicit lengths. Reject descriptors,
    // unexpected names, oversize entries and any incomplete or duplicate set.
    static func unpack(_ data: Data, to directory: URL) throws {
        let b = [UInt8](data)
        func u16(_ i: Int) -> Int { Int(b[i]) | Int(b[i+1]) << 8 }
        func u32(_ i: Int) -> Int { u16(i) | u16(i+2) << 16 }
        let names = Set((0...100).map(filename))
        var seen = Set<String>()
        var i = 0
        while i + 4 <= b.count && u32(i) == 0x04034b50 {
            guard i + 30 <= b.count else { throw invalid }
            let flags = u16(i+6), method = u16(i+8), compressed = u32(i+18), count = u32(i+22)
            let nameLen = u16(i+26), extra = u16(i+28), start = i+30+nameLen+extra
            guard flags & 9 == 0, count >= 44, count <= 512*1024, compressed > 0,
                  start <= b.count, compressed <= b.count-start,
                  let name = String(bytes: b[(i+30)..<(i+30+nameLen)], encoding: .utf8),
                  names.contains(name), seen.insert(name).inserted else { throw invalid }
            let source = Array(b[start..<(start+compressed)])
            var output = [UInt8](repeating: 0, count: count)
            if method == 0 { guard source.count == count else { throw invalid }; output = source }
            else if method == 8 {
                let decoded = output.withUnsafeMutableBufferPointer { dest in source.withUnsafeBufferPointer { src in
                    compression_decode_buffer(dest.baseAddress!, count, src.baseAddress!, compressed, nil, COMPRESSION_ZLIB)
                } }
                guard decoded == count else { throw invalid }
            } else { throw invalid }
            guard Array(output[0..<4]) == Array("RIFF".utf8), Array(output[8..<12]) == Array("WAVE".utf8) else { throw invalid }
            try Data(output).write(to: directory.appendingPathComponent(name), options: .atomic)
            i = start + compressed
        }
        guard seen == names, i+4 <= b.count, u32(i) == 0x02014b50 else { throw invalid }
    }
    func update(force: Bool, progress: @escaping (Int?) -> Void, finished: @escaping (Bool) -> Void) {
        guard !busy, force || Date().timeIntervalSince(lastCheck) >= 3600 else { return }
        lastCheck = Date(); installing = true
        if force { progress(0) }
        Task {
            var ok = false
            do {
                let release = try await latest()
                let base = "https://github.com/trisanghy/ue-boom-control/releases/download/" + release.tag_name + "/"
                let digestData = try await read(URL(string: base + release.zip + ".sha256")!)
                let digest = String(data: digestData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
                guard digest.count == 64, digest.allSatisfy({ $0.isHexDigit }) else { throw Self.invalid }
                try fm.createDirectory(at: root, withIntermediateDirectories: true)
                let target = root.appendingPathComponent(release.tag_name)
                let stamp = target.appendingPathComponent(".sha256")
                if valid(target), (try? String(contentsOf: stamp, encoding: .utf8)) == digest { ok = true }
                else {
                    let data: Data = try await withCheckedThrowingContinuation { continuation in
                        BoomVoiceDownload(progress: { n in if force { DispatchQueue.main.async { progress(n) } } })
                            .start(URL(string: base + release.zip)!) { continuation.resume(with: $0) }
                    }
                    guard SHA256.hash(data: data).map({ String(format:"%02x", $0) }).joined() == digest else { throw Self.invalid }
                    let stage = root.appendingPathComponent("stage-" + UUID().uuidString)
                    defer { try? fm.removeItem(at: stage) }
                    try fm.createDirectory(at: stage, withIntermediateDirectories: true)
                    try Self.unpack(data, to: stage)
                    try digest.write(to: stage.appendingPathComponent(".sha256"), atomically: true, encoding: .utf8)
                    if fm.fileExists(atPath: target.path) { _ = try fm.replaceItemAt(target, withItemAt: stage) }
                    else { try fm.moveItem(at: stage, to: target) }
                    guard valid(target) else { throw Self.invalid }
                    for dir in try fm.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) where dir != target && dir.lastPathComponent.hasPrefix("voice-vi-female-v") { try? fm.removeItem(at: dir) }
                    ok = true
                }
            } catch { NSLog("UE Boom voice update: %@", String(describing:error)) }
            let result = ok
            DispatchQueue.main.async { self.installing = false; if force && result { progress(100) }; progress(nil); finished(result) }
        }
    }
    func speak(_ percent: Int, route: @escaping () -> Bool, finished: @escaping () -> Void = {}) {
        guard !busy, (0...100).contains(percent), route(), let dir = installed else { finished(); return }
        do {
            #if os(iOS)
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default, options: [.duckOthers, .mixWithOthers])
            try session.setActive(true)
            #endif
            guard route() else { stop(); finished(); return }
            let next = try AVAudioPlayer(contentsOf: dir.appendingPathComponent(Self.filename(percent)))
            next.delegate = self; player = next; completion = finished; playingRoute = route
            guard next.play() else { stop(); return }
            monitor(next)
        } catch { stop(); finished() }
    }
    private func monitor(_ expected: AVAudioPlayer) {
        DispatchQueue.main.asyncAfter(deadline: .now()+0.25) { [weak self, weak expected] in
            guard let self = self, let expected = expected, self.player === expected else { return }
            if self.playingRoute?() != true { self.stop() } else { self.monitor(expected) }
        }
    }
    func stop() {
        player?.stop(); player = nil; playingRoute = nil
        #if os(iOS)
        // Restore the foreground mixed playback route, rather than deactivating
        // the audio session and losing output-volume/route observation.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default, options: [.mixWithOthers])
        #endif
        let done = completion; completion = nil; done?()
    }
    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) { stop() }
    func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) { stop() }
}
