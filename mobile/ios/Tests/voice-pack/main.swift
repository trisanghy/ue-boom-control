import Foundation
import CryptoKit
let zip = URL(fileURLWithPath: CommandLine.arguments[1])
let digest = try String(contentsOfFile: CommandLine.arguments[2], encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines)
let data = try Data(contentsOf: zip)
precondition(SHA256.hash(data: data).map{String(format:"%02x",$0)}.joined() == digest)
let root = FileManager.default.temporaryDirectory.appendingPathComponent("boom-voice-test-"+UUID().uuidString)
try FileManager.default.createDirectory(at: root, withIntermediateDirectories:true)
defer { try? FileManager.default.removeItem(at:root) }
try BoomVoicePack.unpack(data,to:root)
let files = try FileManager.default.contentsOfDirectory(atPath:root.path)
precondition(Set(files) == Set((0...100).map{String(format:"%03d.wav",$0)}))
print("V3 voice ZIP SHA-256 and 101 WAV entries verified")
