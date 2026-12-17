import SwiftUI
import CoreBluetooth
import AppKit
import Combine
import IOBluetooth
import CoreAudio
import AudioToolbox
import CoreGraphics
import ApplicationServices
import UniformTypeIdentifiers
import ImageIO
import CoreImage
import ServiceManagement
import ScreenCaptureKit
import CoreMedia
import AVFoundation

private let languageKey = "uiLanguage.v1"
private let startHiddenKey = "startHidden.v1"
private let defaultSpeakerFinish = "tropical"
private var vietnamese: Bool { (captureMode ? captureArg("--language") : UserDefaults.standard.string(forKey: languageKey)) == "vi" }
private func L(_ vi: String, _ en: String) -> String {
    if vietnamese { return vi }
    let code = ExtraUILanguage.normalize(captureMode ? captureArg("--language") : UserDefaults.standard.string(forKey: languageKey))
    return SharedUICatalog.text(vi,code) ?? ExtraUILanguage.text(en,code)
}
private let captureArgs = ProcessInfo.processInfo.arguments
private var captureMode: Bool { captureArgs.contains("--capture-ui") }
private var captureDisconnected: Bool { captureMode && captureArg("--page") == "main-disconnected" }
private func captureArg(_ key: String) -> String? {
    guard let i = captureArgs.firstIndex(of: key), i + 1 < captureArgs.count else { return nil }; return captureArgs[i+1]
}

struct Speaker: Identifiable {
    let id: UUID
    var name: String
    var rssi: Int?
    var hint: Bool = false
    var detail: String = L("Đã lưu", "Saved")
}
struct ClassicSpeaker: Identifiable, Equatable {
    let id: String
    let name: String
    let connected: Bool
}

struct BluetoothAudioOutput: Equatable {
    let name: String
    let uid: String
}

// Only match Bluetooth output endpoints which HAL reports alive. Prefer the MAC in
// the endpoint UID; use the exact name only if it is unambiguous on both sides.
struct AudioMatchPolicy {
    static func key(_ name: String) -> String {
        name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }
    static func uidMatches(_ uid: String, mac: String) -> Bool {
        let compact = mac.lowercased().filter { $0 != ":" && $0 != "-" }
        guard compact.count == 12, compact.allSatisfy({ "0123456789abcdef".contains($0) }) else { return false }
        let pairs = stride(from: 0, to: 12, by: 2).map { i -> String in
            let a = compact.index(compact.startIndex, offsetBy: i)
            return String(compact[a..<compact.index(a, offsetBy: 2)])
        }
        let variants = [compact, pairs.joined(separator: ":"), pairs.joined(separator: "-"), pairs.joined(separator: "_")]
        return variants.contains { value in
            uid.lowercased().range(of: "(?<![0-9a-f])" + value + "(?![0-9a-f])", options: .regularExpression) != nil
        }
    }
    static func matches(_ speaker: ClassicSpeaker, outputs: [BluetoothAudioOutput], paired: [ClassicSpeaker]) -> Bool {
        if outputs.contains(where: { uidMatches($0.uid, mac: speaker.id) }) { return true }
        let name = key(speaker.name)
        guard !name.isEmpty, name != "không tên", name != "unknown", name != "unnamed", name != "unnamed device",
              paired.filter({ key($0.name) == name }).count == 1 else { return false }
        let candidates = outputs.filter { key($0.name) == name }
        guard candidates.count == 1, let output = candidates.first else { return false }
        // A UID that explicitly identifies another paired device wins over the name.
        return !paired.contains { $0.id != speaker.id && uidMatches(output.uid, mac: $0.id) }
    }
}

struct AudioOutputReader {
    private static func address(_ selector: AudioObjectPropertySelector, scope: AudioObjectPropertyScope = kAudioObjectPropertyScopeGlobal) -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(mSelector: selector, mScope: scope, mElement: kAudioObjectPropertyElementMain)
    }
    private static func number(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector) -> UInt32? {
        var a = address(selector); var value: UInt32 = 0; var size = UInt32(MemoryLayout<UInt32>.size)
        guard AudioObjectGetPropertyData(id, &a, 0, nil, &size, &value) == 0 else { return nil }
        return value
    }
    private static func string(_ id: AudioObjectID, _ selector: AudioObjectPropertySelector) -> String? {
        var a = address(selector); var value: CFString = "" as CFString
        var size = UInt32(MemoryLayout<CFString>.size)
        guard AudioObjectGetPropertyData(id, &a, 0, nil, &size, &value) == 0 else { return nil }
        return value as String
    }
    static func outputs() -> [BluetoothAudioOutput] {
        let system = AudioObjectID(kAudioObjectSystemObject)
        var a = address(kAudioHardwarePropertyDevices); var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(system, &a, 0, nil, &size) == 0, size > 0 else { return [] }
        let count = Int(size) / MemoryLayout<AudioDeviceID>.size
        guard count > 0 else { return [] }
        var ids = [AudioDeviceID](repeating: 0, count: count)
        let result = ids.withUnsafeMutableBytes { buffer -> OSStatus in
            guard let ptr = buffer.baseAddress else { return -1 }
            return AudioObjectGetPropertyData(system, &a, 0, nil, &size, ptr)
        }
        guard result == 0 else { return [] }
        return ids.prefix(Int(size) / MemoryLayout<AudioDeviceID>.size).compactMap { id in
            guard let transport = number(id, kAudioDevicePropertyTransportType),
                  transport == kAudioDeviceTransportTypeBluetooth || transport == kAudioDeviceTransportTypeBluetoothLE,
                  number(id, kAudioDevicePropertyDeviceIsAlive) == 1 else { return nil }
            var streamAddress = address(kAudioDevicePropertyStreams, scope: kAudioDevicePropertyScopeOutput)
            var streamSize: UInt32 = 0
            guard AudioObjectGetPropertyDataSize(id, &streamAddress, 0, nil, &streamSize) == 0, streamSize > 0,
                  let name = string(id, kAudioObjectPropertyName) else { return nil }
            return BluetoothAudioOutput(name: name, uid: string(id, kAudioDevicePropertyDeviceUID) ?? "")
        }
    }
}

enum Command: String {
    case on = "Bật", off = "Tắt", battery = "Đọc pin"
    var displayName: String {
        switch self { case .on: return L("Bật", "Power on"); case .off: return L("Tắt", "Power off"); case .battery: return L("Đọc pin", "Read battery") }
    }
}

// Establish the Classic baseband before SDP; reuse a known service record when available.
// Transport success is not a firmware acknowledgement of the setting.
struct ClassicTransaction {
    enum Phase: Equatable { case idle, connecting, sdp, opening, waiting, finished }
    private(set) var phase = Phase.idle
    mutating func move(from: Phase, to: Phase) -> Bool {
        guard phase == from, phase != .finished else { return false }
        phase = to; return true
    }
    mutating func finish() -> Bool {
        guard phase != .finished else { return false }; phase = .finished; return true
    }
}
struct SoundCommandPlan {
    static let test: [UInt8] = [0x04, 0x01, 0x6C, 0x60, 0xC0]
    static func setting(_ enabled: Bool) -> [UInt8] { [0x03, 0x01, 0x65, enabled ? 0x01 : 0x00] }
    static func followUp(_ enabled: Bool) -> [UInt8]? { nil }
    static func label(_ sent: Bool?) -> String {
        guard let sent = sent else { return L("Chưa rõ", "Unknown") }
        return sent ? L("Bật", "On") : L("Tắt", "Off")
    }
}
final class ClassicCommandSession: NSObject {
    private let device: IOBluetoothDevice
    private var packet: [UInt8]
    private var followUpPacket: [UInt8]?
    private var firstSent = false
    private var testSent = false
    private let report: (String) -> Void
    private var completion: ((Bool, String) -> Void)?
    private var channel: IOBluetoothRFCOMMChannel?
    private var state = ClassicTransaction()
    private var deadline: DispatchWorkItem?
    private var rxCount = 0
    private var verifiedPlan: MobileLegacyPlan?
    private var verifiedDelayPending = false
    private var onVerified: (([UInt16: [UInt8]]) -> Void)?
    init(device: IOBluetoothDevice, packet: [UInt8], followUp: [UInt8]? = nil, verified: MobileLegacyPlan? = nil, onVerified: (([UInt16: [UInt8]]) -> Void)? = nil, report: @escaping (String) -> Void, completion: @escaping (Bool, String) -> Void) {
        self.device = device; self.packet = packet; self.followUpPacket = followUp; self.verifiedPlan = verified; self.onVerified = onVerified; self.report = report; self.completion = completion
        super.init()
    }
    private func hex(_ code: IOReturn) -> String { String(format: "0x%08X (%d)", UInt32(bitPattern: code), code) }
    private func arm(_ seconds: Double, _ action: @escaping () -> Void) {
        deadline?.cancel(); let work = DispatchWorkItem(block: action); deadline = work
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
    }
    func start() {
        guard state.move(from: .idle, to: .connecting) else { return }
        report(L("Classic trước lệnh=\(device.isConnected()).", "Classic connected before command=\(device.isConnected())."))
        if device.isConnected() { prepareService(); return }
        report(L("Mở Classic trước SDP; chờ connectionComplete.", "Open Classic before SDP; wait for connectionComplete."))
        arm(20) { [weak self] in
            guard let self = self, self.state.phase == .connecting else { return }
            if self.device.isConnected() { self.report(L("Classic đã nối, callback chưa tới; tiếp tục.", "Classic connected; callback not received yet. Continuing.")); self.prepareService() }
            else { self.finish(false, L("Classic hết thời gian (20s), chưa gửi TX. Kết nối loa trong Bluetooth macOS rồi thử lại.", "Classic timed out (20s); no TX. Connect the speaker in macOS Bluetooth and retry.")) }
        }
        let result = device.openConnection(self)
        report("openConnection: \(hex(result))")
        if result != 0 {
            if device.isConnected() { prepareService() }
            else { finish(false, L("Mở Classic lỗi: \(hex(result)); chưa gửi TX.", "Classic open failed: \(hex(result)); no TX.")) }
        }
    }
    @objc(connectionComplete:status:)
    func connectionComplete(_ sender: IOBluetoothDevice, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .connecting else { return }
            report("connectionComplete: \(hex(status)); Classic=\(device.isConnected()).")
            guard status == 0 || device.isConnected() else { finish(false, L("Classic callback lỗi: \(hex(status)); chưa gửi TX.", "Classic callback failed: \(hex(status)); no TX.")); return }
            prepareService()
        }
    }
    private func serviceChannel() -> BluetoothRFCOMMChannelID? {
        var records = device.services as? [IOBluetoothSDPServiceRecord] ?? []
        if let spp = device.getServiceRecord(for: IOBluetoothSDPUUID(uuid16: 0x1101)) { records.append(spp) }
        let preferred = records.filter { ($0.getServiceName() ?? "").localizedCaseInsensitiveContains("LWACP") }
        let standard = device.getServiceRecord(for: IOBluetoothSDPUUID(uuid16: 0x1101)).map { [$0] } ?? []
        for record in preferred + standard {
            var channelID: BluetoothRFCOMMChannelID = 0
            if record.getRFCOMMChannelID(&channelID) == 0, channelID > 0 {
                report(L("Dịch vụ \(record.getServiceName() ?? "SPP") / RFCOMM \(channelID)", "Service \(record.getServiceName() ?? "SPP") / RFCOMM \(channelID)"))
                return channelID
            }
        }
        return nil
    }
    private func prepareService() {
        guard state.phase == .connecting else { return }
        deadline?.cancel(); deadline = nil
        if let cached = serviceChannel() {
            report(L("Dùng dịch vụ SDP đã lưu, không truy vấn lại.", "Using cached SDP service; no new query."))
            openChannel(cached, from: .connecting); return
        }
        guard state.move(from: .connecting, to: .sdp) else { return }
        report(L("Không có dịch vụ đã lưu; truy vấn SDP sau khi Classic đã kết nối.", "No cached service; querying SDP after Classic connection."))
        arm(15) { [weak self] in
            guard let self = self, self.state.phase == .sdp else { return }
            if let cached = self.serviceChannel() { self.openChannel(cached, from: .sdp) }
            else { self.finish(false, L("SDP hết thời gian (15s), không có LWACP/SPP; chưa gửi TX.", "SDP timed out (15s), no LWACP/SPP; no TX.")) }
        }
        let result = device.performSDPQuery(self)
        if result != 0 { finish(false, L("Không khởi tạo được SDP: \(hex(result))", "Could not start SDP: \(hex(result))")) }
    }
    @objc(sdpQueryComplete:status:)
    func sdpQueryComplete(_ sender: IOBluetoothDevice, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .sdp else { return }
            report("SDP callback: \(hex(status))")
            guard status == 0, let channelID = serviceChannel() else { finish(false, L("SDP không có LWACP/SPP hoặc lỗi: \(hex(status)); chưa gửi TX.", "No LWACP/SPP service or SDP error: \(hex(status)); no TX.")); return }
            openChannel(channelID, from: .sdp)
        }
    }
    private func openChannel(_ channelID: BluetoothRFCOMMChannelID, from phase: ClassicTransaction.Phase) {
        guard state.move(from: phase, to: .opening) else { return }
        report(L("Mở RFCOMM \(channelID) có delegate nhận dữ liệu.", "Opening RFCOMM \(channelID) with receive delegate."))
        arm(15) { [weak self] in self?.finish(false, L("RFCOMM hết thời gian mở kênh (15s); chưa gửi TX.", "RFCOMM channel open timed out (15s); no TX.")) }
        var opened: IOBluetoothRFCOMMChannel?
        let result = device.openRFCOMMChannelAsync(&opened, withChannelID: channelID, delegate: self)
        channel = opened
        if result != 0 { finish(false, L("RFCOMM mở kênh thất bại: \(hex(result)); chưa gửi TX.", "RFCOMM channel open failed: \(hex(result)); no TX.")) }
    }
    @objc(rfcommChannelOpenComplete:status:)
    func rfcommChannelOpenComplete(_ opened: IOBluetoothRFCOMMChannel, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .opening else { return }
            channel = opened
            guard status == 0 else { finish(false, L("RFCOMM callback lỗi: \(hex(status))", "RFCOMM callback error: \(hex(status))")); return }
            guard state.move(from: .opening, to: .waiting) else { return }
            report(L("RFCOMM đã mở; TX: ", "RFCOMM opened; TX: ") + packet.map { String(format: "%02X", $0) }.joined(separator: " "))
            let result = packet.withUnsafeMutableBytes { buf in opened.writeSync(buf.baseAddress!, length: UInt16(buf.count)) }
            guard result == 0 else { finish(false, L("RFCOMM ghi lỗi: \(hex(result))", "RFCOMM write error: \(hex(result))")); return }
            firstSent = true
            if verifiedPlan != nil { waitForVerifiedReply(); return }
            if followUpPacket != nil {
                report(L("Đã ghi lệnh bật âm báo; chờ 2 giây rồi gửi lệnh thử trên cùng kênh.", "Sound-enable command written; wait two seconds and send test on the same channel."))
                arm(2.0) { [weak self] in self?.sendFollowUp() }
            } else { waitForResponse() }
        }
    }
    private func waitForVerifiedReply() {
        arm(3) { [weak self] in self?.finish(false, L("Hết thời gian đọc lại; không tự gửi lại.", "Readback timed out; no automatic replay.")) }
    }
    private func receiveVerified(_ bytes: [UInt8]) {
        guard !verifiedDelayPending, var plan = verifiedPlan else { return }
        let event = plan.ingest(bytes)
        verifiedPlan = plan
        if var ack = plan.responseACK {
            guard let c = channel else { finish(false, "RFCOMM channel lost"); return }
            let result = ack.withUnsafeMutableBytes { c.writeSync($0.baseAddress!, length: UInt16($0.count)) }
            guard result == 0 else { finish(false, "Response ACK failed"); return }
        }
        switch event {
        case .waiting: break
        case .complete: finish(true, L("Loa đã trả về dữ liệu hợp lệ.", "Speaker readback verified."))
        case .rejected(let reason): finish(false, reason)
        case .next(let next):
            let send = { [weak self] in
                guard let self = self, self.state.phase == .waiting, let c = self.channel else { return }
                self.verifiedDelayPending = false
                var packet = next
                let result = packet.withUnsafeMutableBytes { c.writeSync($0.baseAddress!, length: UInt16($0.count)) }
                guard result == 0 else { self.finish(false, L("Lỗi ghi RFCOMM; không tự gửi lại.", "RFCOMM write failed; no replay.")); return }
                self.waitForVerifiedReply()
            }
            let hold = max(plan.nextDelay, plan.responseACK != nil ? 0.03 : 0)
            if hold > 0 {
                deadline?.cancel(); verifiedDelayPending = true
                DispatchQueue.main.asyncAfter(deadline: .now() + hold, execute: send)
            } else { send() }
        }
    }
    private func sendFollowUp() {
        guard state.phase == .waiting, firstSent, let opened = channel, var bytes = followUpPacket else { return }
        followUpPacket = nil
        report(L("TX thử âm khởi động: ", "TX startup test sound: ") + bytes.map { String(format: "%02X", $0) }.joined(separator: " "))
        let result = bytes.withUnsafeMutableBytes { buf in opened.writeSync(buf.baseAddress!, length: UInt16(buf.count)) }
        guard result == 0 else { finish(true, L("Đã ghi lệnh bật; gửi lệnh thử thất bại: \(hex(result)). Chưa xác nhận cài đặt.", "Enable written; test failed: \(hex(result)). Setting unconfirmed.")); return }
        testSent = true
        waitForResponse()
    }
    private func waitForResponse() {
        arm(3) { [weak self] in
            guard let self = self, self.state.phase == .waiting else { return }
            let prefix = self.testSent ? L("Đã gửi bật và thử âm; ", "Enable and test sent; ") : L("Đã gửi; ", "Sent; ")
            self.finish(true, prefix + (self.rxCount > 0 ? L("có RX, chưa giải mã xác nhận cài đặt.", "RX received; setting not independently verified.") : L("không có RX trong 3s. Chưa xác nhận cài đặt.", "no RX within 3s. Setting unconfirmed.")))
        }
    }
    @objc(rfcommChannelData:data:length:)
    func rfcommChannelData(_ source: IOBluetoothRFCOMMChannel, data: UnsafeMutableRawPointer, length: Int) {
        guard length > 0 else { return }
        let bytes = Data(bytes: data, count: min(length, 4097))
        DispatchQueue.main.async { [self] in
            guard state.phase == .waiting else { return }
            rxCount += length
            report("RX (\(length) byte): " + bytes.prefix(256).map { String(format: "%02X", $0) }.joined(separator: " "))
            if verifiedPlan != nil { receiveVerified(Array(bytes)) }
        }
    }
    @objc(rfcommChannelClosed:)
    func rfcommChannelClosed(_ source: IOBluetoothRFCOMMChannel) {
        DispatchQueue.main.async { [self] in
            guard state.phase != .finished else { return }
            if verifiedPlan != nil { finish(false, L("Loa ngắt trước khi xác nhận.", "Speaker disconnected before verification.")); return }
            let detail = testSent ? L("Đã gửi cả hai lệnh.", "Both commands sent.") : firstSent && followUpPacket != nil ? L("Đã gửi bật, chưa gửi thử âm.", "Enable sent, test not sent.") : firstSent ? L("Đã ghi lệnh.", "Command written.") : L("Chưa gửi được lệnh.", "Command not sent.")
            finish(firstSent, L("Loa đóng RFCOMM. ", "Speaker closed RFCOMM. ") + detail + L(" Chưa xác nhận cài đặt.", " Setting unconfirmed."))
        }
    }
    func cancel() { finish(false, L("Đã hủy phiên RFCOMM.", "RFCOMM session cancelled.")) }
    private func finish(_ sent: Bool, _ message: String) {
        guard state.finish() else { return }
        deadline?.cancel(); deadline = nil
        if let c = channel { _ = c.setDelegate(nil); _ = c.close() }; channel = nil
        if let plan = verifiedPlan { onVerified?(plan.values) }; onVerified = nil
        let callback = completion; completion = nil; callback?(sent, message)
        // Keep the callback target alive briefly for any outstanding IOBluetooth event.
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [self] in _ = self }
    }
}

enum DirectVolumeRequest {
    case read, set(Int), step(Int), mute, unmute(UInt8?)
    static let maxLevel: UInt8 = 31
    static func percent(_ level: UInt8) -> Int { Int((Double(level) * 100 / Double(maxLevel)).rounded()) }
    static func level(_ percent: Int) -> UInt8 { UInt8((Double(min(100, max(0, percent))) * Double(maxLevel) / 100).rounded()) }
    static func delta(_ percent: Int) -> Int { max(1, Int((Double(min(100, max(0, percent))) * Double(maxLevel) / 100).rounded())) }
    func desired(from old: UInt8) -> UInt8? {
        switch self {
        case .read: return nil
        case .set(let p): return Self.level(p)
        case .step(let n): return UInt8(min(Int(Self.maxLevel), max(0, Int(old) + min(31, max(-31, n)))))
        case .mute: return 0
        case .unmute(let previous): return old > 0 ? old : previous
        }
    }
}
final class DirectVolumeSession: NSObject {
    private let device: IOBluetoothDevice
    private let action: DirectVolumeRequest
    private let refreshService: Bool
    private let needsClassicHandshake: Bool
    private var channel: IOBluetoothRFCOMMChannel?
    private var state = ClassicTransaction()
    private var deadline: DispatchWorkItem?
    private let report: (String) -> Void
    private var completion: ((Bool, String, UInt8?, UInt8?) -> Void)?
    private var initial: UInt8?
    private var confirmed: UInt8?
    private var stage = 0 // 0 initial read, 1 set ACK, 2 readback, 3 settling
    private var requested: UInt8?
    private var writeAttempts = 0
    private var readRetries = 0
    private var legacyTried = false
    private var relativeMode = false
    private var relativeAttempts = 0
    private var relativeFrom: UInt8?
    private var relativeExpected: UInt8?
    private var relativeStalls = 0
    private var relativeUnavailable = false
    private var writeOpcode: UInt8 = 0x8D
    private var buffer = [UInt8]()
    init(device: IOBluetoothDevice, action: DirectVolumeRequest, refreshService: Bool = false, needsClassicHandshake: Bool = false, report: @escaping (String) -> Void, completion: @escaping (Bool, String, UInt8?, UInt8?) -> Void) {
        self.device = device; self.action = action; self.refreshService = refreshService; self.needsClassicHandshake = needsClassicHandshake; self.report = report; self.completion = completion
        super.init()
    }
    private func hex(_ code: IOReturn) -> String { String(format: "0x%08X (%d)", UInt32(bitPattern: code), code) }
    private func arm(_ seconds: Double, _ action: @escaping () -> Void) {
        deadline?.cancel(); let work = DispatchWorkItem(block: action); deadline = work
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
    }
    func start() {
        guard state.move(from: .idle, to: .connecting) else { return }
        report(L("Classic trước lệnh=\(device.isConnected()).", "Classic connected before command=\(device.isConnected())."))
        // The paired device can report Classic=false even while LWACP works.
        // Try the cached RFCOMM service directly on the fast path.
        if !refreshService, !needsClassicHandshake, let cached = serviceChannel() {
            report("Fast path: cached LWACP RFCOMM; skip redundant Classic connection.")
            openChannel(cached, from: .connecting); return
        }
        if device.isConnected() { prepareService(); return }
        report(L("Mở Classic trước SDP; chờ connectionComplete.", "Open Classic before SDP; wait for connectionComplete."))
        arm(1.2) { [weak self] in
            guard let self = self, self.state.phase == .connecting else { return }
            if self.device.isConnected() { self.report(L("Classic đã nối, callback chưa tới; tiếp tục.", "Classic connected; callback not received yet. Continuing.")); self.prepareService() }
            else { self.finish(false, L("Classic hết thời gian (1,2s), chưa gửi TX. Kết nối loa trong Bluetooth macOS rồi thử lại.", "Classic timed out (1.2s); no TX. Connect the speaker in macOS Bluetooth and retry.")) }
        }
        let result = device.openConnection(self)
        report("openConnection: \(hex(result))")
        if result != 0 {
            if device.isConnected() { prepareService() }
            else { finish(false, L("Mở Classic lỗi: \(hex(result)); chưa gửi TX.", "Classic open failed: \(hex(result)); no TX.")) }
        }
    }
    @objc(connectionComplete:status:)
    func connectionComplete(_ sender: IOBluetoothDevice, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .connecting else { return }
            report("connectionComplete: \(hex(status)); Classic=\(device.isConnected()).")
            guard status == 0 || device.isConnected() else { finish(false, L("Classic callback lỗi: \(hex(status)); chưa gửi TX.", "Classic callback failed: \(hex(status)); no TX.")); return }
            prepareService()
        }
    }
    private func serviceChannel() -> BluetoothRFCOMMChannelID? {
        var records = device.services as? [IOBluetoothSDPServiceRecord] ?? []
        if let spp = device.getServiceRecord(for: IOBluetoothSDPUUID(uuid16: 0x1101)) { records.append(spp) }
        let preferred = records.filter { ($0.getServiceName() ?? "").localizedCaseInsensitiveContains("LWACP") }
        let standard = device.getServiceRecord(for: IOBluetoothSDPUUID(uuid16: 0x1101)).map { [$0] } ?? []
        for record in preferred + standard {
            var channelID: BluetoothRFCOMMChannelID = 0
            if record.getRFCOMMChannelID(&channelID) == 0, channelID > 0 {
                report(L("Dịch vụ \(record.getServiceName() ?? "SPP") / RFCOMM \(channelID)", "Service \(record.getServiceName() ?? "SPP") / RFCOMM \(channelID)"))
                return channelID
            }
        }
        return nil
    }
    private func prepareService() {
        guard state.phase == .connecting else { return }
        deadline?.cancel(); deadline = nil
        if !refreshService, let cached = serviceChannel() {
            report(L("Dùng dịch vụ SDP đã lưu, không truy vấn lại.", "Using cached SDP service; no new query."))
            openChannel(cached, from: .connecting); return
        }
        guard state.move(from: .connecting, to: .sdp) else { return }
        report(L("Làm mới dịch vụ SDP cho phiên điều khiển.", "Refreshing SDP for control session."))
        arm(0.8) { [weak self] in
            guard let self = self, self.state.phase == .sdp else { return }
            if let cached = self.serviceChannel() { self.openChannel(cached, from: .sdp) }
            else { self.finish(false, L("SDP hết thời gian (0,8s), không có LWACP/SPP; chưa gửi TX.", "SDP timed out (0.8s), no LWACP/SPP; no TX.")) }
        }
        let result = device.performSDPQuery(self)
        if result != 0 { if let cached = serviceChannel() { openChannel(cached, from: .sdp) } else { finish(false, L("Không khởi tạo được SDP: \(hex(result))", "Could not start SDP: \(hex(result))")) } }
    }
    @objc(sdpQueryComplete:status:)
    func sdpQueryComplete(_ sender: IOBluetoothDevice, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .sdp else { return }
            report("SDP callback: \(hex(status))")
            guard let channelID = serviceChannel() else { finish(false, L("SDP không có LWACP/SPP hoặc lỗi: \(hex(status)); chưa gửi TX.", "No LWACP/SPP service or SDP error: \(hex(status)); no TX.")); return }
            openChannel(channelID, from: .sdp)
        }
    }
    private func openChannel(_ channelID: BluetoothRFCOMMChannelID, from phase: ClassicTransaction.Phase) {
        guard state.move(from: phase, to: .opening) else { return }
        report(L("Mở RFCOMM \(channelID) có delegate nhận dữ liệu.", "Opening RFCOMM \(channelID) with receive delegate."))
        let limit = (refreshService || needsClassicHandshake) ? 1.2 : 0.65
        arm(limit) { [weak self] in self?.finish(false, L("RFCOMM chưa mở; hết \(limit)s, chưa gửi TX.", "RFCOMM open timed out (\(limit)s); no TX.")) }
        var opened: IOBluetoothRFCOMMChannel?
        let result = device.openRFCOMMChannelAsync(&opened, withChannelID: channelID, delegate: self)
        channel = opened
        if result != 0 { finish(false, L("RFCOMM mở kênh thất bại: \(hex(result)); chưa gửi TX.", "RFCOMM channel open failed: \(hex(result)); no TX.")) }
    }
    @objc(rfcommChannelOpenComplete:status:)
    func rfcommChannelOpenComplete(_ opened: IOBluetoothRFCOMMChannel, status: IOReturn) {
        DispatchQueue.main.async { [self] in
            guard state.phase == .opening else {
                // A late successful open after timeout must not leave a stale channel.
                if state.phase == .finished { _ = opened.setDelegate(nil); _ = opened.close() }
                return
            }
            channel = opened
            guard status == 0 else { finish(false, L("RFCOMM callback lỗi: \(hex(status))", "RFCOMM callback error: \(hex(status))")); return }
            guard state.move(from: .opening, to: .waiting) else { return }
            report(L("RFCOMM đã mở; đọc mức âm lượng trước.", "RFCOMM opened; read initial volume first."))
            send([0x02, 0x01, 0x8E])
        }
    }
    private func send(_ packet: [UInt8]) {
        guard state.phase == .waiting, let opened = channel else { return }
        var bytes = packet
        report("TX: " + bytes.map { String(format: "%02X", $0) }.joined(separator: " "))
        let result = bytes.withUnsafeMutableBytes { buf in opened.writeSync(buf.baseAddress!, length: UInt16(buf.count)) }
        guard result == 0 else { finish(false, L("Ghi RFCOMM lỗi: \(hex(result))", "RFCOMM write error: \(hex(result))")); return }
        arm(0.65) { [weak self] in
            guard let self = self else { return }
            self.handleResponseTimeout()
        }
    }
    private func writeRequested() {
        guard let target = requested, writeAttempts < 3, state.phase == .waiting else {
            finish(false, L("Chưa xác nhận âm lượng sau tối đa 3 lần ghi.", "Volume not confirmed after at most 3 writes.")); return
        }
        writeAttempts += 1; readRetries = 0; confirmed = nil; stage = 1; writeOpcode = 0x8D
        report("RFCOMM absolute volume attempt \(writeAttempts)/3")
        send([0x03, 0x01, 0x8D, target])
    }
    // Legacy UE master volume adjustment: 0 = master, 0 = increase, 1 = decrease.
    // Reference: countableSet/ue-boom-re (UESPPDevice increaseVolume/decreaseVolume).
    // This is a compatibility path, not a confirmed BOOM 3 capability.
    // Older UE firmware also implements 16-level absolute master volume.
    // Convert to that scale, but verify against the original 32-level reading.
    private func writeLegacy(from value: UInt8) {
        guard let target = requested, !legacyTried, state.phase == .waiting else { return }
        legacyTried = true; confirmed = nil; stage = 1; writeOpcode = 0x90; readRetries = 0
        let legacy = UInt8((Double(target) * 15 / 31).rounded())
        report("RFCOMM legacy absolute 16-level volume: \(legacy)/15; verify with 0x8E")
        send([0x03, 0x01, 0x90, legacy])
    }
    // New user targets replace old ones on the same channel. Never interrupt
    // a transmitted step; the next confirmed read determines its direction.
    func retarget(_ target: UInt8) -> Bool {
        guard case .set = action, state.phase == .waiting, relativeMode else { return false }
        requested = target
        report("RFCOMM updated latest target: \(target)/31")
        return true
    }
    private func writeRelative(from value: UInt8) {
        guard state.phase == .waiting, let target = requested, value != target,
              relativeAttempts < 62 else {
            finish(false, L("Không xác nhận được mức âm lượng; dừng điều chỉnh tương đối.", "Volume unconfirmed; relative adjustment stopped.")); return
        }
        relativeMode = true; relativeFrom = value; relativeAttempts += 1; relativeStalls = 0
        readRetries = 0; confirmed = nil; stage = 1; writeOpcode = 0xBB
        let direction: UInt8 = target > value ? 0 : 1
        relativeExpected = direction == 0 ? value + 1 : value - 1
        report("RFCOMM relative master volume step \(relativeAttempts)/62; from \(value) toward \(target)")
        send([0x04, 0x01, 0xBB, 0x00, direction])
    }
    private func requestReadback(delay: Double? = nil) {
        deadline?.cancel(); stage = 3
        // Fast path: the user's hardware confirms each 0xBB increment.
        // If the first read is stale, re-read rather than repeating the write.
        let wait = delay ?? (writeOpcode == 0xBB ? 0.015 : 0.20)
        DispatchQueue.main.asyncAfter(deadline: .now() + wait) { [weak self] in
            guard let self = self, self.state.phase == .waiting, self.stage == 3 else { return }
            self.stage = 2
            self.send([0x02, 0x01, 0x8E])
        }
    }
    private func handleResponseTimeout() {
        guard state.phase == .waiting else { return }
        if stage == 1 {
            // Missing ACK: check actual volume before considering another write.
            report("ACK timeout; read back before retrying.")
            requestReadback(); return
        }
        if (stage == 0 || stage == 2) && readRetries < 1 {
            readRetries += 1
            send([0x02, 0x01, 0x8E]); return
        }
        // Do not replay blindly when the speaker no longer reports any level.
        finish(false, L("Không có phản hồi đọc lại; dừng, chưa xác nhận.", "No readback response; stopped, unconfirmed."))
    }
    private func describe(_ value: UInt8) -> String {
        "\(value)/31 (~\(Int((Double(value) * 100 / 31).rounded()))%)"
    }
    private func frame(_ bytes: [UInt8]) {
        guard state.phase == .waiting else { return }
        if (stage == 0 || stage == 2), bytes.count == 4, Array(bytes.prefix(3)) == [0x03, 0x01, 0x8F] {
            let value = bytes[3]
            guard value <= 31 else { finish(false, L("Giá trị ngoài thang thử nghiệm 0–31: \(value). Không gửi lệnh ghi.", "Value outside experimental 0–31 range: \(value). No write sent.")); return }
            confirmed = value
            if stage == 2 {
                report(L("Mức đọc lại từ loa: \(describe(value))", "Speaker readback: \(describe(value))"))
                if relativeMode {
                    guard let previous = relativeFrom, let expected = relativeExpected else {
                        finish(false, L("Thiếu mức xác nhận trước.", "Missing previous confirmed level.")); return
                    }
                    if value == previous {
                        if relativeStalls < 2 {
                            relativeStalls += 1
                            report("Relative step readback not updated yet; read again without another write.")
                            requestReadback(delay: relativeStalls == 1 ? 0.15 : 0.35)
                            return
                        }
                        if value == requested {
                            // The user may have returned to the old level while a step was in flight.
                            // Only accept the old level after the delayed readbacks above.
                            finish(true, L("XÁC NHẬN: mức đọc lại khớp mức yêu cầu.", "CONFIRMED: readback matches requested level."))
                        } else if relativeAttempts == 1 && writeAttempts == 0 {
                            relativeUnavailable = true; relativeMode = false
                            report("Relative command had no confirmed effect; trying absolute compatibility path.")
                            writeRequested()
                        } else {
                            finish(false, L("Loa chưa thay đổi sau lệnh; dừng, không gửi lặp.", "Speaker did not change after command; stopping without replay."))
                        }
                    } else if value == requested {
                        finish(true, L("XÁC NHẬN: mức đọc lại khớp mức yêu cầu.", "CONFIRMED: readback matches requested level."))
                    } else if value != expected {
                        finish(false, L("Âm lượng thay đổi ngoài bước dự kiến; dừng.", "Volume moved outside the expected step; stopping."))
                    } else {
                        writeRelative(from: value)
                    }
                } else if value == requested {
                    finish(true, L("XÁC NHẬN: mức đọc lại khớp mức yêu cầu.", "CONFIRMED: readback matches requested level."))
                } else if !legacyTried, value == initial {
                    writeLegacy(from: value)
                } else if !relativeUnavailable {
                    writeRelative(from: value)
                } else {
                    finish(false, L("Không xác nhận được mức yêu cầu.", "Requested level not confirmed."))
                }
                return
            }
            report(L("Mức hiện tại của loa: \(describe(value))", "Current speaker level: \(describe(value))"))
            initial = value
            if case .read = action { finish(true, L("Đọc âm lượng loa thành công.", "Speaker volume read successfully.")); return }
            guard let next = action.desired(from: value) else { finish(false, L("Chưa có mức trước khi tắt tiếng; chỉnh thanh âm lượng để bật lại.", "No saved level; move the slider to unmute.")); return }
            if next == value { finish(true, L("Đã ở mức yêu cầu hoặc chạm giới hạn.", "Already at requested level or limit.")); return }
            confirmed = nil // do not present the old read as verified after a write
            requested = next
            report(L("Mức yêu cầu: \(describe(next))", "Requested level: \(describe(next))"))
            // 0xBB verified by the actual speaker log; avoid ineffective 8D/90 probes.
            writeRelative(from: value)
        } else if bytes.count == 6, Array(bytes.prefix(5)) == [0x05, 0x00, 0x00, 0x01, stage == 1 ? writeOpcode : 0x8E] {
            let status = bytes[5]
            if status != 0 {
                if stage == 1 && (writeOpcode == 0x90 || writeOpcode == 0xBB) {
                    report("Volume command rejected; read actual level before choosing fallback.")
                    requestReadback(); return
                }
                finish(false, L("Loa trả mã trạng thái \(String(format: "%02X", status)); dừng thử.", "Speaker returned status \(String(format: "%02X", status)); stopping.")); return
            }
            if stage == 1 {
                report(L("ACK \(String(format: "%02X", writeOpcode)) 00: đã nhận lệnh; chờ đọc lại.", "ACK \(String(format: "%02X", writeOpcode)) 00: command received; awaiting readback."))
                requestReadback()
            }
        }
    }
    @objc(rfcommChannelData:data:length:)
    func rfcommChannelData(_ source: IOBluetoothRFCOMMChannel, data: UnsafeMutableRawPointer, length: Int) {
        guard length > 0 else { return }
        let bytes = Array(Data(bytes: data, count: length))
        DispatchQueue.main.async { [self] in
            guard state.phase == .waiting else { return }
            report("RX: " + bytes.map { String(format: "%02X", $0) }.joined(separator: " "))
            buffer.append(contentsOf: bytes)
            while let head = buffer.first {
                if head == 0 { buffer.removeFirst(); continue }
                let n = Int(head) + 1
                guard buffer.count >= n else { break }
                let message = Array(buffer.prefix(n)); buffer.removeFirst(n)
                frame(message)
                if state.phase != .waiting { break }
            }
        }
    }
    @objc(rfcommChannelClosed:)
    func rfcommChannelClosed(_ source: IOBluetoothRFCOMMChannel) {
        DispatchQueue.main.async { [self] in
            guard state.phase != .finished else { return }
            finish(false, L("Loa đóng RFCOMM trước khi xác nhận kết quả.", "Speaker closed RFCOMM before confirmation."))
        }
    }
    func cancel() { finish(false, L("Đã hủy phiên RFCOMM.", "RFCOMM session cancelled.")) }
    func cancelPassiveReadIfSafe() {
        // Do not interrupt an asynchronous Classic/SDP/channel open or any write.
        guard case .read = action, state.phase == .waiting else { return }
        finish(false, L("Ưu tiên lệnh nguồn; dừng đọc nền.", "Power priority; background read stopped."))
    }
    private func finish(_ sent: Bool, _ message: String) {
        guard state.finish() else { return }
        deadline?.cancel(); deadline = nil
        if let c = channel { _ = c.setDelegate(nil); _ = c.close() }; channel = nil
        let callback = completion; completion = nil; callback?(sent, message, confirmed, initial)
        // Keep the callback target alive briefly for any outstanding IOBluetooth event.
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [self] in _ = self }
    }
}


// Audio-only ScreenCaptureKit stream. No screen frames are consumed or stored.
// System audio capture requires macOS permission. All samples remain local.
private final class MusicLEDInput: NSObject, SCStreamOutput, SCStreamDelegate {
    private let queue = DispatchQueue(label:"local.ueboom.led.audio")
    private var stream: SCStream?
    private var generation = UUID()
    private var bass: Float = 0
    private var envelope: Float = 0.025
    private var lastReport = 0.0
    var onEnergy: ((Float) -> Void)?
    var onError: (() -> Void)?
    var active: Bool { stream != nil }
    func start() {
        let token = UUID(); generation = token
        Task { @MainActor in
            do {
                let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
                guard generation == token, let display = content.displays.first else { return }
                let config = SCStreamConfiguration()
                config.width = 2; config.height = 2
                config.minimumFrameInterval = CMTime(value: 1, timescale: 1)
                config.capturesAudio = true; config.excludesCurrentProcessAudio = true
                config.sampleRate = 48000; config.channelCount = 1
                let next = SCStream(filter: SCContentFilter(display: display, excludingWindows: []), configuration: config, delegate: self)
                try next.addStreamOutput(self, type: .audio, sampleHandlerQueue: queue)
                guard generation == token else { return }
                stream = next
                try await next.startCapture()
                if generation != token { try? await next.stopCapture() }
            } catch {
                if generation == token { stream = nil; onError?() }
            }
        }
    }
    func stop() {
        generation = UUID()
        let old = stream; stream = nil
        if let old = old { Task { try? await old.stopCapture() } }
    }
    func stream(_ stream: SCStream, didStopWithError error: Error) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.stream === stream else { return }
            self.stream = nil; self.onError?()
        }
    }
    func stream(_ stream: SCStream, didOutputSampleBuffer buffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .audio, CMSampleBufferIsValid(buffer),
              let desc = CMSampleBufferGetFormatDescription(buffer),
              let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(desc),
              let format = AVAudioFormat(streamDescription: asbd) else { return }
        let count = CMSampleBufferGetNumSamples(buffer)
        guard count > 0, count <= 48000, let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(count)) else { return }
        pcm.frameLength = AVAudioFrameCount(count)
        guard CMSampleBufferCopyPCMDataIntoAudioBufferList(buffer, at: 0, frameCount: Int32(count), into: pcm.mutableAudioBufferList) == 0,
              let channel = pcm.floatChannelData?[0] else { return }
        var sum: Float = 0
        // Low-pass bass envelope with adaptive gain; no fabricated beats.
        let alpha = Float(1 - exp(-2 * Double.pi * 180 / max(1,format.sampleRate)))
        for i in 0..<count {
            bass += alpha * (channel[i] - bass); sum += bass * bass
        }
        let rms = sqrt(sum / Float(count))
        envelope = max(0.004, envelope * 0.97 + rms * 0.03)
        let energy = rms < 0.001 ? 0 : min(1, rms / max(0.01, envelope * 2.2))
        let now = ProcessInfo.processInfo.systemUptime
        if now - lastReport >= 0.04 {
            lastReport = now
            DispatchQueue.main.async { [weak self] in
                guard let self = self, self.stream === stream else { return }
                self.onEnergy?(energy)
            }
        }
    }
}

final class Controller: NSObject, ObservableObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    @Published var advanced = false
    @Published var scheduleOpen = false
    @Published var timerDraft = Date().addingTimeInterval(3600)
    @Published var scheduleAction = TimerAction.on
    @Published var scheduleDays = Set<Int>()
    @Published var scheduleAmount = 10
    @Published var editingSchedule: UUID?
    @Published var scheduleMessage = ""
    @Published var devices: [Speaker] = []
    @Published var selected: UUID? { didSet { if let selected = selected { UserDefaults.standard.set(selected.uuidString, forKey: "speaker") } } }
    @Published var mac = captureMode ? "02:00:00:00:00:02" : (UserDefaults.standard.string(forKey: "trustedMAC") ?? "") { didSet { UserDefaults.standard.set(mac, forKey: "trustedMAC") } }
    @Published var showAll = false
    @Published var soundRequest: Bool?
    @Published var mobileInfo: [String: String] = [:]
    @Published var mobileVoicePickerOpen = false
    @Published var ledStyle = UserDefaults.standard.string(forKey:"boom.led.style") ?? "AUTO" {
        didSet { UserDefaults.standard.set(ledStyle,forKey:"boom.led.style") }
    }
    @Published private(set) var ledStatus = ""
    @Published private(set) var ledRunning = false
    @Published private(set) var ledInFlight = false
    private let ledInput = MusicLEDInput()
    private var ledAttempt = false
    private var ledNext = 0.0
    private var ledPrevious: Float = 0
    private var ledArmed = true
    var ledWanted: Bool { !classicSelected.isEmpty && UserDefaults.standard.string(forKey:"boom.led.owner") == classicSelected }
    var ledSupported: Bool { exactMobileProfile("BOOM 3","1.4.38") != nil }
    func setMusicLED(_ enabled: Bool) {
        guard !captureMode else { return }
        if !enabled {
            UserDefaults.standard.removeObject(forKey:"boom.led.owner")
            ledInput.stop(); ledAttempt=false; ledRunning=false
            ledStatus=ledInFlight ? L("Chờ hết nhịp…","Finishing pulse…") : L("Đang tắt","Off")
            return
        }
        guard ledSupported, confirmedConnected else { return }
        UserDefaults.standard.set(classicSelected,forKey:"boom.led.owner")
        ledAttempt=false
        updateMusicLED()
    }
    func updateMusicLED() {
        guard !captureMode else { return }
        guard ledWanted else {
            if ledRunning { ledInput.stop(); ledRunning=false; ledAttempt=false }
            return
        }
        guard ledSupported, confirmedConnected, !ledAttempt else { return }
        ledAttempt=true; ledRunning=true
        ledStatus=L("Đã bật · chờ nhạc","On · waiting for audio")
        ledInput.onError = { [weak self] in
            self?.ledRunning=false
            self?.ledStatus=L("Cần quyền ghi âm thanh hệ thống trong Cài đặt macOS","Allow system audio capture in macOS Settings")
        }
        ledInput.onEnergy = { [weak self] energy in self?.musicLEDBeat(energy) }
        ledInput.start()
    }
    private func musicLEDBeat(_ energy: Float) {
        guard ledWanted, ledRunning else { return }
        if energy <= 0.20 || energy <= ledPrevious - 0.12 { ledArmed=true }
        let onset = energy >= 0.25 && ((ledArmed && energy >= 0.35) || energy-ledPrevious >= 0.10)
        ledPrevious=energy
        guard onset else { return }; ledArmed=false
        let at=ProcessInfo.processInfo.systemUptime
        guard at>=ledNext, !ledInFlight, !working, !scanning, !actionCooling, confirmedConnected,
              voiceRoute(), let profile=exactMobileProfile("BOOM 3","1.4.38") else { return }
        let slow=energy>=0.65
        let hold=MobileLegacyPlan.ledHold(slow:slow)
        ledNext=at+hold+0.7; ledInFlight=true
        ledStatus=L("Đang nháy","Pulsing")
        // OFF is the next step only after the acknowledged native hold.
        runMobileLegacy(profile + [.write(0x0441,[2],delayAfter:hold),.write(0x0441,[0])],label:"Music LED",silent:true) { [weak self] ok,_ in
            guard let self=self else { return }
            self.ledInFlight=false
            self.ledNext=max(self.ledNext,ProcessInfo.processInfo.systemUptime+MobileLegacyPlan.ledQuietAfterOff)
            self.ledStatus=self.ledWanted ? (ok ? L("Đã bật · chờ nhịp","On · waiting for beat") : L("Chờ kết nối","Waiting for connection")) : L("Đang tắt","Off")
        }
    }
    private let voicePack = BoomVoicePack()
    @Published var voiceProgress: Int?
    @Published var voiceError = false
    @Published private(set) var batteryVoicePending = false
    private var batteryVoiceRequest: (target:String, deadline:Date, media:SystemMediaController?, profileAttempted:Bool)?
    var vietnameseVoice: Bool { !classicSelected.isEmpty && UserDefaults.standard.string(forKey:"boom.voice.vi.owner") == classicSelected }
    func checkVoiceUpdate() {
        if !captureMode && vietnameseVoice && !batteryVoicePending { voicePack.update(force:false, progress:{ _ in }, finished:{ _ in }) }
    }
    func selectVietnameseVoice(_ media: SystemMediaController) {
        let target = classicSelected
        voiceError = false
        voicePack.update(force:true, progress:{ [weak self] in self?.voiceProgress = $0 }, finished:{ [weak self] ok in
            guard let self = self, self.classicSelected == target else { return }
            self.voiceError = !ok && !self.voicePack.ready
            if ok || self.voicePack.ready {
                UserDefaults.standard.set(target, forKey:"boom.voice.vi.owner")
                self.objectWillChange.send()
                self.mobileVoicePickerOpen = false
                self.announceBattery(media: media)
            }
        })
    }
    private func voiceRoute() -> Bool {
        guard let speaker = activeClassic, let actual = OutputControl.snapshot(), actual.bluetooth else { return false }
        return AudioMatchPolicy.matches(speaker, outputs:[BluetoothAudioOutput(name:actual.name,uid:actual.uid)], paired:pairedForVolume)
    }
    private func speakVietnamese(_ percent:Int, media:SystemMediaController?, finished:@escaping () -> Void = {}) {
        guard voiceRoute(), voicePack.ready, !voicePack.busy else { finished(); return }
        let target=classicSelected
        let original=media?.nowPlaying
        let play = { [weak self, weak media] in
            guard let self=self else { finished(); return }
            self.voicePack.speak(percent, route:{ [weak self] in self?.classicSelected == target && self?.voiceRoute() == true }, finished:{
                if original?.playing == true, let media=media, media.nowPlaying?.identity == original?.identity, media.nowPlaying?.playing != true {
                    _ = media.send(20)
                }
                finished()
            })
        }
        if original?.playing == true, let media=media {
            if !media.pauseForSpeakerPowerOff(completion:{ DispatchQueue.main.asyncAfter(deadline:.now()+0.35,execute:play) }) { play() }
        } else { play() }
    }
    var currentMobileVoiceName: String {
        if vietnameseVoice { return "Tiếng Việt" }
        guard let raw = mobileInfo["VoiceLanguage"], let index = Int(raw), MobileLegacyPlan.languages.indices.contains(index) else { return L("Chưa xác nhận","Unconfirmed") }
        return MobileLegacyPlan.languages[index]
    }
    private var mobileInfoAttempt = ""
    private var radioProof: [UUID: (String, Date)] = [:]
    private var pendingServices = Set<ObjectIdentifier>()
    private var usableServices = Set<ObjectIdentifier>()
    private var queuedSound: (target: String, enabled: Bool, deadline: Date)?
    @Published var wakeSent = false
    @Published var powerEvidence: PowerEvidence = .unknown
    private var lastClassicConnected = false
    @Published private(set) var audioConnectedIDs = Set<String>()
    private var audioReadInProgress = false
    private var audioReadGeneration = UUID()
    private var pairedSnapshot: [ClassicSpeaker] = []
    var pairedForVolume: [ClassicSpeaker] { pairedSnapshot }
    private var submittedPower = false
    private var wakeGeneration = UUID()
    @Published var autoConnect = UserDefaults.standard.object(forKey: "autoConnect") as? Bool ?? true { didSet { UserDefaults.standard.set(autoConnect, forKey: "autoConnect") } }
    @Published var autoWakeOnLaunch = UserDefaults.standard.bool(forKey: "autoWakeOnLaunch.v1") {
        didSet {
            if !captureMode { UserDefaults.standard.set(autoWakeOnLaunch, forKey: "autoWakeOnLaunch.v1") }
            if !autoWakeOnLaunch { launchWake.cancel() }
        }
    }
    private var launchWake = MacLaunchWakePolicy(enabled:false,target:"",now:Date())
    private func processLaunchWake() {
        guard launchWake.pending else { return }
        let canWake = powerActionReady && !working && !audioReadInProgress && !classicDiscoveryInFlight &&
            Self.macBytes(mac) != nil && classicDevices[classicSelected] != nil &&
            !batteryVoicePending && queuedSound == nil &&
            !(schedules.contains { $0.enabled && $0.target == classicSelected && $0.action.isPower && $0.due <= Date().addingTimeInterval(25) && $0.due >= Date().addingTimeInterval(-300) })
        switch launchWake.decide(enabled:autoWakeOnLaunch,selected:classicSelected,connected:confirmedConnected,ready:canWake,now:Date()) {
        case .skip: break
        case .wake:
            log(L("Tự bật loa khi mở ứng dụng.", "Automatic speaker wake on application launch."))
            forcePower(true)
        case .wait:
            DispatchQueue.main.asyncAfter(deadline:.now()+1) { [weak self] in self?.processLaunchWake() }
        }
    }
    @Published var schedules: [ScheduledJob] = captureMode ? [] : SchedulePolicy.load() {
        didSet { if !captureMode { SchedulePolicy.save(schedules) } }
    }
    var timerEnd: Date? { nextTimer?.due }
    var nextTimer: ScheduledJob? { schedules.filter { $0.enabled && ($0.target == classicSelected || $0.action.isMacVolume) }.min { $0.due < $1.due } }
    private var followup: DispatchWorkItem?
    @Published var wakeSearching = false
    private var wakeClassic = ""
    private var wakeMatches = Set<UUID>()
    @Published var classic: [ClassicSpeaker] = []
    @Published var otherAudio: [ClassicSpeaker] = []
    @Published var classicSelected: String = UserDefaults.standard.string(forKey: "classicSpeaker") ?? "" { didSet { if captureMode { return }; UserDefaults.standard.set(classicSelected, forKey: "classicSpeaker"); if oldValue != classicSelected { launchWake.cancel(); clearBatteryVoiceRequest(); battery = nil; batteryUpdatedAt = nil; batteryPoll = BatteryPollPolicy(); chargeSamples = []; loadChargeHistory(); chargePollAt = .distantPast; soundRequest = nil; mobileInfo.removeAll(); mobileVoicePickerOpen = false; mobileInfoAttempt = ""; queuedSound = nil; wakeSent = false; powerEvidence = .unknown; lastClassicConnected = false; wakeGeneration = UUID(); resetScheduleDraft(); followup?.cancel() } } }
    @Published var classicBusy = false
    private var classicSession: ClassicCommandSession?
    private var volumeSession: DirectVolumeSession?
    private var audioVolumeCancelled = false
    private var volumeNeedsHandshake = Set<String>()
    private var retargetedVolume = false
    private var passiveVolumeRead = false
    @Published private var queuedPower: Bool?
    @Published private var powerOffPauseToken: UUID?
    var pauseMediaBeforePowerOff: ((@escaping () -> Void) -> Bool)?
    @Published private var classicPowerOff = false
    private var classicDevices: [String: IOBluetoothDevice] = [:]
    private var scanSeen = Set<UUID>()
    private var scanGeneration = UUID()
    private let fastPair = CBUUID(string: "FE9F")
    private let fastPairFull = CBUUID(string: "0000FE9F-0000-1000-8000-00805F9B34FB")
    private let scanServices = [CBUUID(string: "61FE"), CBUUID(string: "FE9F"), CBUUID(string: "180F")]
    var working: Bool { busy || classicBusy || drainingBLE != nil || powerOffPauseToken != nil }
    var activeClassic: ClassicSpeaker? { classic.first { $0.id == classicSelected } }
    var linkedID: UUID? {
        if captureMode { return UUID(uuidString: "00000000-0000-0000-0000-000000000001") }
        let key = classicSelected
        guard !key.isEmpty, let value = UserDefaults.standard.string(forKey: "verifiedBLE." + key), UserDefaults.standard.string(forKey: "mobileBLEProof." + key) == value else { return nil }
        return UUID(uuidString: value)
    }
    // The 0.4.45 release stored the verified GATT UUID per paired Classic speaker.
    // Accept that exact saved UUID for power-on only; never infer identity from a name.
    private func legacyWakeLinkedID() -> UUID? {
        guard !classicSelected.isEmpty, activeClassic != nil else { return nil }
        return UserDefaults.standard.string(forKey: "verifiedBLE." + classicSelected).flatMap { UUID(uuidString: $0) }
    }
    private func allowsLegacyWake(_ id: UUID, _ c: Command) -> Bool {
        c == .on && !verifyOnly && legacyWakeLinkedID() == id
    }
    private func hasRadioProof(_ id: UUID) -> Bool {
        guard let proof = radioProof[id], proof.0 == classicSelected else { return false }
        let age = Date().timeIntervalSince(proof.1)
        return age >= 0 && age <= 45
    }
    private func saveVerifiedRadio(_ id: UUID) {
        guard hasRadioProof(id) || linkedID == id else { return }
        UserDefaults.standard.set(id.uuidString, forKey: "verifiedBLE." + classicSelected)
        UserDefaults.standard.set(id.uuidString, forKey: "mobileBLEProof." + classicSelected)
    }
    var audioConnected: Bool { ready && activeClassic != nil && audioConnectedIDs.contains(classicSelected) }
    var classicConnected: Bool { ready && activeClassic?.connected == true }
    var confirmedConnected: Bool { classicConnected || audioConnected }
    func isConnected(_ speaker: ClassicSpeaker) -> Bool { ready && (speaker.connected || audioConnectedIDs.contains(speaker.id)) }
    var wantsOff: Bool { PowerPolicy.wantsOff(connected: confirmedConnected, evidence: powerEvidence) }
    // Appearance reflects connection evidence, never asserts an unverified physical power state.
    var grayscaleAppearance: Bool {
        PowerPolicy.grayscaleAppearance(connected: confirmedConnected, evidence: powerEvidence,
            turningOff: queuedPower == false || powerOffPauseToken != nil || classicPowerOff || (!verifyOnly && busy && command == .off))
    }
    var powerTransition: String? {
        if powerOffPauseToken != nil { return L("Đang tắt…", "Turning off…") }
        if let queued = queuedPower { return queued ? L("Đang bật…", "Turning on…") : L("Đang tắt…", "Turning off…") }
        if !verifyOnly && busy && command == .on || wakeSearching || wakeSent { return L("Đang bật…", "Turning on…") }
        if !verifyOnly && busy && command == .off || classicPowerOff || (powerEvidence == .offRequested && confirmedConnected) { return L("Đang tắt…", "Turning off…") }
        return nil
    }
    var powerStatus: String {
        powerTransition ?? PowerPolicy.status(connected: confirmedConnected, evidence: powerEvidence, waiting: wakeSent)
    }
    @Published var scanning = false
    @Published var busy = false
    @Published var ready = false
    @Published var status = L("Đang khởi tạo Bluetooth…", "Initializing Bluetooth…")
    @Published var battery: Int?
    @Published private(set) var batteryUpdatedAt: Date?
    private var batteryPoll = BatteryPollPolicy()
    @Published private(set) var chargeSamples: [MacChargeSample] = []
    private var chargePollAt = Date.distantPast
    var chargeSupported: Bool { exactMobileProfile("BOOM 3","1.4.38") != nil }
    var freshChargeSample: MacChargeSample? {
        chargeSamples.last.flatMap { (0...120).contains(Date().timeIntervalSince($0.at)) ? $0 : nil }
    }
    var chargePower: MacChargeSample.Result? { MacChargeSample.estimate(chargeSamples, now:Date()) }
    private func loadChargeHistory() {
        guard !captureMode, !classicSelected.isEmpty else { return }
        let data = UserDefaults.standard.data(forKey:"boom.charge.history."+classicSelected)
        chargeSamples = MacBatteryHistory.retained(data.flatMap { try? JSONDecoder().decode([MacChargeSample].self,from:$0) } ?? [],now:Date())
    }
    private func rememberChargeSample(_ raw: [UInt8]) {
        guard let sample = MacChargeSample.decode(raw,at:Date()) else { return }
        chargeSamples = MacBatteryHistory.retained(chargeSamples + [sample],now:sample.at)
        if !captureMode, let data = try? JSONEncoder().encode(chargeSamples) {
            UserDefaults.standard.set(data,forKey:"boom.charge.history."+classicSelected)
        }
        battery=sample.percent; batteryUpdatedAt=sample.at
    }
    func pollChargeInfo(force: Bool = false) {
        guard !captureMode, ready, !working, !scanning, !wakeSent, !actionCooling, confirmedConnected,
              !ledInFlight, !batteryVoicePending, queuedSound == nil, queuedPower == nil, powerTransition == nil,
              powerEvidence != .offRequested, timerEnd.map({ $0.timeIntervalSinceNow > 25 }) ?? true,
              let profile=exactMobileProfile("BOOM 3","1.4.38"),
              force || Date().timeIntervalSince(chargePollAt)>=60 else { return }
        if chargeSamples.isEmpty { loadChargeHistory() }
        chargePollAt=Date()
        runMobileLegacy(profile + [.read(0x0175,0x0176)],label:"Battery charging",silent:true) { [weak self] ok,replies in
            if ok, let raw=replies[0x0176] { self?.rememberChargeSample(raw) }
        }
    }
    private var ownsBLEConnection = false
    @Published private var drainingBLE: UUID?
    private var drainToken = UUID()
    @Published private(set) var logs: [String] = []
    @Published var diagnosticsEnabled = false {
        didSet {
            if diagnosticsEnabled != oldValue {
                logs.removeAll(keepingCapacity: false)
            }
        }
    }
    @Published var actionCooling = false
    private var actionGateReset: DispatchWorkItem?
    private var central: CBCentralManager!
    private var known: [UUID: CBPeripheral] = [:]
    private var current: CBPeripheral?
    private var command: Command?
    private var payload = Data()
    private var pending = Set<CBUUID>()
    private var operationID = UUID()
    private var timeout: DispatchWorkItem?
    private var scanTimeout: DispatchWorkItem?
    private var wrote = false
    private var verifyOnly = false
    private var bindingClassic = ""
    private var autoBinding = ""
    private let power = CBUUID(string: "C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
    private let batt = CBUUID(string: "2A19")
    override init() {
        super.init()
        if captureMode {
            let sample = ClassicSpeaker(id: "02-00-00-00-00-01", name: "UE BOOM 3", connected: !captureDisconnected)
            classic = [sample]; classicSelected = sample.id; ready = true; battery = captureDisconnected ? nil : 78
            if !captureDisconnected && captureArg("--page") != "speaker-language-unknown" {
                mobileInfo = ["Name":"UE BOOM 3","Model":"BOOM 3","Color":"0x0113","Firmware":"1.4.38","VoiceLanguage":"0","VoiceMask":"15","EQ":"Custom","Bands":"42 · 20 · 0 · -12 · 26"]
            }
            status = L("Dữ liệu minh họa CI · không kết nối Bluetooth", "CI sample data · no Bluetooth connection")
            schedules = [ScheduledJob(id: UUID(), action: .volumeSet, due: Date().addingTimeInterval(3600), target: sample.id, targetName: sample.name, days: [2,3,4,5,6], hour: 20, minute: 0, amount: 40, enabled: true)]
            return
        }
        if let s = UserDefaults.standard.string(forKey: "speaker"), let id = UUID(uuidString: s) { selected = id; devices = [Speaker(id: id, name: UserDefaults.standard.string(forKey: "speakerName") ?? L("Loa đã lưu", "Saved speaker"), rssi: nil)] }
        loadChargeHistory()
        launchWake = MacLaunchWakePolicy(enabled:autoWakeOnLaunch,target:classicSelected,now:Date())
        central = CBCentralManager(delegate: self, queue: .main)
        if launchWake.pending {
            DispatchQueue.main.asyncAfter(deadline:.now()+2) { [weak self] in self?.processLaunchWake() }
        }
    }
    @discardableResult
    private func beginUserAction(_ name: String, cooldown: Double = 0.55) -> Bool {
        if actionCooling {
            log(L("Bỏ qua thao tác quá nhanh: \(name).", "Ignored rapid repeat: \(name)."))
            return false
        }
        actionCooling = true
        actionGateReset?.cancel()
        let work = DispatchWorkItem { [weak self] in self?.actionCooling = false }
        actionGateReset = work
        DispatchQueue.main.asyncAfter(deadline: .now() + cooldown, execute: work)
        return true
    }
    private func endUserActionGate() {
        actionGateReset?.cancel()
        actionGateReset = nil
        actionCooling = false
    }
    var visible: [Speaker] { devices.filter { showAll || $0.id == selected || $0.hint || Self.isUE($0.name) }.sorted { a, b in
        let ap = a.hint || Self.isUE(a.name), bp = b.hint || Self.isUE(b.name)
        if ap != bp { return ap }; return (a.rssi ?? -999) > (b.rssi ?? -999)
    } }
    // Periodic discovery may wait on the Bluetooth daemon. Keep that work
    // off the UI run loop; explicit action refreshes retain immediate semantics.
    private struct ClassicSnapshot {
        let list: [ClassicSpeaker]
        let other: [ClassicSpeaker]
        let devices: [String: IOBluetoothDevice]
        let all: [ClassicSpeaker]
        let pairedCount: Int
    }
    private let classicDiscoveryQueue = DispatchQueue(label: "local.ueboom.control.classic-discovery", qos: .utility)
    private var classicDiscoveryInFlight = false
    private var classicDiscoveryGeneration = UUID()
    private static func collectClassic(selected: String) -> ClassicSnapshot {
        let paired = IOBluetoothDevice.pairedDevices() as? [IOBluetoothDevice] ?? []
        var list: [ClassicSpeaker] = []; var other: [ClassicSpeaker] = []; var map: [String: IOBluetoothDevice] = [:]; var all: [ClassicSpeaker] = []
        for d in paired {
            let name = d.name ?? "Không tên"
            guard let address = d.addressString, Self.macBytes(address) != nil else { continue }
            let speaker = ClassicSpeaker(id: address, name: name, connected: d.isConnected())
            all.append(speaker)
            if Self.isUE(name) || address == selected {
                map[address] = d; list.append(speaker)
            } else if ["jbl", "harman", "sangean", "speaker", "soundbar"].contains(where: { name.lowercased().contains($0) }) {
                other.append(speaker)
            }
        }
        return ClassicSnapshot(list: list, other: other, devices: map, all: all, pairedCount: paired.count)
    }
    private func applyClassic(_ snapshot: ClassicSnapshot, quiet: Bool) {
        let list = snapshot.list
        if !quiet {
            for d in list { log(L("Classic: \(d.name) | \(d.id) | kết nối=\(d.connected)", "Classic: \(d.name) | \(d.id) | connected=\(d.connected)")) }
        }
        classicDevices = snapshot.devices
        if classic != list { classic = list }
        if otherAudio != snapshot.other { otherAudio = snapshot.other }
        pairedSnapshot = snapshot.all
        if !working && !list.contains(where: { $0.id == classicSelected }) {
            let connected = list.filter { $0.connected || audioConnectedIDs.contains($0.id) }
            classicSelected = connected.count == 1 ? connected[0].id : list.count == 1 ? list[0].id : ""
        }
        reconcileConnection()
        refreshAudioOutputs()
        if !quiet { log(L("Classic: \(snapshot.pairedCount) thiết bị ghép đôi, \(list.count) loa UE theo tên.", "Classic: \(snapshot.pairedCount) paired devices, \(list.count) UE name matches.")) }
    }
    func refreshClassic(quiet: Bool = false) {
        classicDiscoveryGeneration = UUID()
        applyClassic(Self.collectClassic(selected: classicSelected), quiet: quiet)
    }
    func refreshClassicInBackground() {
        guard ready, !working, !scanning, !classicDiscoveryInFlight else { return }
        classicDiscoveryInFlight = true
        let selection = classicSelected, generation = classicDiscoveryGeneration
        classicDiscoveryQueue.async { [weak self] in
            let snapshot = Controller.collectClassic(selected: selection)
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.classicDiscoveryInFlight = false
                guard self.classicDiscoveryGeneration == generation, self.classicSelected == selection,
                      self.ready, !self.working, !self.scanning else { return }
                self.applyClassic(snapshot, quiet: true)
            }
        }
    }
    // Run HAL discovery off the main thread, publish results on the main queue.
    func refreshAudioOutputs() {
        guard ready, !audioReadInProgress else { return }
        audioReadInProgress = true; let generation = audioReadGeneration
        DispatchQueue.global(qos: .utility).async { [weak self] in
            let outputs = AudioOutputReader.outputs()
            DispatchQueue.main.async {
                guard let self = self, self.audioReadGeneration == generation else { return }
                self.audioReadInProgress = false
                guard self.ready else { return }
                let snapshot = self.pairedSnapshot
                let ids = Set(snapshot.filter { AudioMatchPolicy.matches($0, outputs: outputs, paired: snapshot) }.map(\.id))
                if ids != self.audioConnectedIDs {
                    self.audioConnectedIDs = ids
                    let matched = snapshot.filter { ids.contains($0.id) }.map(\.name).joined(separator: ", ")
                    self.log("CoreAudio: \(matched.isEmpty ? L("không có loa Bluetooth đã ghép đôi đang là đầu ra", "no paired Bluetooth speaker is an output") : matched)")
                }
                if self.classicSelected.isEmpty && !self.working {
                    let matched = self.classic.filter { ids.contains($0.id) }
                    if matched.count == 1 { self.selectClassic(matched[0]) }
                }
                self.reconcileConnection()
            }
        }
    }
    private func reconcileConnection() {
        let connected = confirmedConnected
        if connected {
            if wakeSent { wakeSent = false }
            if powerEvidence == .onRequested { powerEvidence = .unknown; followup?.cancel() }
            if powerEvidence == .offRequested && !lastClassicConnected { powerEvidence = .unknown }
        } else if lastClassicConnected {
            volumeNeedsHandshake.remove(classicSelected)
            soundRequest = nil; mobileInfoAttempt = ""
            // Losing the Mac connection does not mean that the speaker is off.
            if powerEvidence != .offRequested && powerEvidence != .unknown { powerEvidence = .unknown }
            // Keep the last sent request; disconnect is not evidence of a sound-setting change.
            log(L("Mất kết nối Classic/CoreAudio; không suy ra loa đã tắt.", "Classic/CoreAudio disconnected; physical power unknown."))
        }
        lastClassicConnected = connected
    }
    func connectClassic() {
        guard beginUserAction(L("Kết nối Classic", "Classic connection")), !working, ready, let device = classicDevices[classicSelected] else { return }
        stopScan(); classicBusy = true; let target = classicSelected
        say(L("Đang kết nối loa qua Classic…", "Connecting via Classic…"))
        DispatchQueue.global(qos: .userInitiated).async {
            let result = device.isConnected() ? 0 : device.openConnection()
            DispatchQueue.main.async {
                self.classicBusy = false
                self.endUserActionGate()
                guard self.classicSelected == target else { return }
                self.refreshClassic()
                self.say(self.classicConnected ? L("Classic: đã kết nối.", "Classic: connected.") : self.audioConnected ? L("CoreAudio: loa đang kết nối âm thanh.", "CoreAudio: speaker audio connected.") : L("Classic: chưa xác nhận kết nối (mã \(result)). Kiểm tra Bluetooth và đầu ra âm thanh macOS.", "Classic connection unconfirmed (code \(result)). Check macOS Bluetooth and audio output."))
            }
        }
    }
    func offClassic() { classicWrite([0x02, 0x01, 0xB6], label: L("Tắt loa", "Power off")) { self.powerWasSent(.off) } }
    func setSpeakerSound(_ enabled: Bool) {
        guard ready, activeClassic != nil else { return }
        queuedSound = (classicSelected, enabled, Date().addingTimeInterval(15))
        if passiveVolumeRead { volumeSession?.cancelPassiveReadIfSafe() }
        pollQueuedSound()
    }
    func pollQueuedSound() {
        guard let request = queuedSound else { return }
        guard ready, request.target == classicSelected, request.deadline > Date(), activeClassic != nil else { queuedSound = nil; return }
        guard !working, !scanning, !wakeSent, !actionCooling, queuedPower == nil else { return }
        let enabled = request.enabled
        guard beginUserAction(enabled ? L("Bật âm báo loa", "Enable speaker sounds") : L("Tắt âm báo loa", "Disable speaker sounds")) else { return }
        queuedSound = nil
        // Read back the actual state instead of trusting the request.
        soundRequest = nil
        runMobileLegacy([.write(0x0165, [enabled ? 1 : 0]), .read(0x0163, 0x0164, expected: [enabled ? 1 : 0])], label: L("Âm báo loa", "Speaker sounds"))
    }
    private func runMobileLegacy(_ steps: [MobileLegacyPlan.Step], label: String, silent:Bool = false, complete: ((Bool,[UInt16:[UInt8]]) -> Void)? = nil) {
        guard ready, !working, !scanning, confirmedConnected, let device = classicDevices[classicSelected] else { endUserActionGate(); say(L("Kết nối loa đã chọn và đợi Bluetooth rảnh.", "Connect selected speaker and wait for Bluetooth.")); return }
        let target = classicSelected, plan = MobileLegacyPlan(steps)
        guard !plan.firstPacket.isEmpty else { return }
        classicBusy = true
        var replies: [UInt16: [UInt8]] = [:]
        let session = ClassicCommandSession(device: device, packet: plan.firstPacket, verified: plan, onVerified: { replies = $0 }, report: { [weak self] line in self?.log("\(label): \(line)") }, completion: { [weak self] ok, message in
            guard let self = self else { return }
            self.classicBusy = false; self.classicSession = nil; self.endUserActionGate()
            guard self.classicSelected == target else { return }
            if let color = replies[0x01bf].flatMap(MobileLegacyPlan.color) {
                self.mobileInfo["Model"] = MobileLegacyPlan.model(color)
                self.mobileInfo["Color"] = String(format: "0x%04X", color)
            }
            if let value = replies[0x0004].flatMap(MobileLegacyPlan.firmware) { self.mobileInfo["Firmware"] = value }
            if let value = replies[0x0186].flatMap(MobileLegacyPlan.firmware) { self.mobileInfo["Revision"] = value }
            if let serial = replies[0x017d].flatMap(MobileLegacyPlan.text) { self.mobileInfo["Serial"] = serial; self.mobileInfo["Production"] = MobileLegacyPlan.production(serial) }
            if let name = replies[0x016e].flatMap(MobileLegacyPlan.text) { self.mobileInfo["Name"] = name }
            if ok, let raw = replies[0x0164]?.first { self.soundRequest = raw == 1 }
            if let raw = replies[0x018f]?.first { self.mobileInfo["Volume"] = "\(raw)/31" }
            if let raw = replies[0x0192]?.first { self.mobileInfo["Volume"] = "\(raw)/15" }
            if ok, let raw = replies[0x0178]?.first, raw <= 4 { self.mobileInfo["EQ"] = ["Out Loud","Vocal","Intimate","Bass Boost","Custom"][Int(raw)] }
            if let raw = replies[0x0189] { self.mobileInfo["Bands"] = raw.prefix(5).map { String(Int8(bitPattern: $0)) }.joined(separator: " · ") }
            if let raw = replies[0x0161]?.first { self.mobileInfo["VoiceLanguage"] = String(raw) }
            if let raw = replies[0x0197], raw.count == 2 { self.mobileInfo["VoiceMask"] = String(Int(raw[0])*256+Int(raw[1])) }
            if let raw = replies[0x01b8]?.first { self.mobileInfo["Standby"] = raw == 1 ? L("Bật", "On") : L("Tắt", "Off") }
            if let raw = replies[0x0415] { self.mobileInfo["PartyUp"] = "\(raw[0]) / 0x\(String(raw[1], radix:16))" }
            if !silent { self.mobileInfo["Status"] = message; self.say("\(label): \(message)") }
            self.refreshClassicInBackground()
            complete?(ok,replies)
        })
        classicSession = session; session.start()
    }
    func readSpeakerSound() {
        soundRequest = nil
        runMobileLegacy([.read(0x0163,0x0164)], label: L("Đọc âm báo", "Read sounds"))
    }
    func readMobileInfo() {
        mobileInfo.removeAll()
        runMobileLegacy([.read(0x01be,0x01bf), .read(0x0003,0x0004), .read(0x017c,0x017d), .read(0x016d,0x016e), .read(0x0185,0x0186)], label: L("Thông tin loa", "Speaker information"))
    }
    func pollMobileInfo() {
        guard !captureMode, ready, confirmedConnected, !working, !scanning, !wakeSent, !actionCooling, queuedSound == nil, mobileInfoAttempt != classicSelected, !classicSelected.isEmpty else { return }
        mobileInfoAttempt = classicSelected; readMobileInfo()
    }
    func readMobileVolume() {
        mobileInfo.removeValue(forKey: "Volume")
        runMobileLegacy([.read(0x018e,0x018f)], label: L("Âm lượng 16/32 nấc", "16/32 step volume"))
    }
    func readMobileEQ(_ bands: Bool) {
        mobileInfo.removeValue(forKey: bands ? "Bands" : "EQ")
        runMobileLegacy([.read(0x01be,0x01bf), bands ? .read(0x0188,0x0189) : .read(0x0177,0x0178)], label: L("Đọc EQ", "Read EQ"))
    }
    private func exactMobileProfile(_ model: String, _ fw: String) -> [MobileLegacyPlan.Step]? {
        guard mobileInfo["Model"] == model, mobileInfo["Firmware"] == fw, let code = mobileInfo["Color"], let color = UInt16(code.dropFirst(2), radix:16), let parts = mobileInfo["Firmware"]?.split(separator: ".").map({ UInt8($0) }), parts.count == 3 else { return nil }
        let version = parts.compactMap { $0 }
        guard version.count == 3 else { return nil }
        return [.read(0x01be,0x01bf,expected:[UInt8(color >> 8),UInt8(color & 255)]), .read(0x0003,0x0004,expected:version)]
    }
    var mobileEQWritable: Bool { exactMobileProfile("BOOM 3","1.4.38") != nil || exactMobileProfile("MEGABOOM 3","1.6.45") != nil }
    func setMobilePreset(_ value: UInt8) {
        guard value <= 3, let profile = exactMobileProfile("BOOM 3","1.4.38") ?? exactMobileProfile("MEGABOOM 3","1.6.45") else { return }
        mobileInfo.removeValue(forKey: "EQ")
        runMobileLegacy(profile + [.read(0x0177,0x0178),.write(0x0179,[value]),.read(0x0177,0x0178,expected:[value])], label:L("EQ thử nghiệm", "Experimental EQ"))
    }
    var mobileVoiceWritable: Bool { exactMobileProfile("BOOM 3","1.4.38") != nil }
    var mobileVoiceChoices: [Int] {
        guard let text = mobileInfo["VoiceMask"], let mask = UInt16(text) else { return [] }
        return MobileLegacyPlan.supportedLanguages([UInt8(mask >> 8),UInt8(mask & 255)])
    }
    func readMobileVoice() {
        guard let profile = exactMobileProfile("BOOM 3","1.4.38") else { return }
        runMobileLegacy(profile + [.read(0x0160,0x0161),.read(0x0196,0x0197)], label:L("Ngôn ngữ loa", "Speaker language"))
    }
    func setMobileVoice(_ target: Int) {
        guard let profile = exactMobileProfile("BOOM 3","1.4.38"),
              mobileVoiceChoices.contains(target), let text = mobileInfo["VoiceMask"], let mask = UInt16(text) else { return }
        let value = UInt8(target)
        let supported: [UInt8] = [UInt8(mask >> 8),UInt8(mask & 255)]
        var steps = profile + [.read(0x0196,0x0197,expected:supported),.read(0x0160,0x0161)]
        // Always verify the selected language before playing battery voice. Do not replay.
        steps.append(.write(0x0162,[value]))
        mobileInfo.removeValue(forKey: "VoiceLanguage")
        steps += [.read(0x0160,0x0161,expected:[value]),.write(0x016b,[])]
        runMobileLegacy(steps,label:L("Đổi ngôn ngữ và đọc pin", "Change language and speak battery"),silent:true) { [weak self] ok,_ in
            if ok { UserDefaults.standard.removeObject(forKey:"boom.voice.vi.owner"); self?.voicePack.remove(); self?.objectWillChange.send() }
        }
    }
    func applyMobileCustomEQ(_ bands: [Int]) {
        guard bands.count == 5, bands.allSatisfy({ (-128...127).contains($0) }),
              let profile = exactMobileProfile("BOOM 3","1.4.38") ?? exactMobileProfile("MEGABOOM 3","1.6.45") else { return }
        let bytes = bands.map { UInt8(bitPattern: Int8($0)) }
        mobileInfo.removeValue(forKey: "EQ")
        runMobileLegacy(profile + [.read(0x0177,0x0178),.read(0x0188,0x0189),
            .write(0x018a,bytes),.write(0x0179,[4]),.read(0x0177,0x0178,expected:[4]),
            .read(0x0188,0x0189,expected:bytes)],label:L("Áp dụng EQ Custom", "Apply custom EQ"))
    }
    // Keep the existing verified firmware allowlist. Native preset IDs are
    // not the same as the eight-page display order used by Mobile LAB.
    @discardableResult
    func runGraphEQ(page:Int?, bands:[Int], completion:@escaping(Bool,Int?,[Int]?) -> Void) -> Bool {
        guard !captureMode, ready, confirmedConnected, !working, !scanning, !actionCooling,
              powerTransition == nil, classicDevices[classicSelected] != nil else{return false}
        let steps:[MobileLegacyPlan.Step]
        if let page {
            guard (0..<8).contains(page), bands.count==5, bands.allSatisfy({(-128...127).contains($0)}),
                  let profile=exactMobileProfile("BOOM 3","1.4.38") ?? exactMobileProfile("MEGABOOM 3","1.6.45") else{return false}
            if page<4{
                let id=UInt8(MacEQScale.pagePresets[page])
                steps=profile+[.read(0x0177,0x0178),.write(0x0179,[id]),.read(0x0177,0x0178,expected:[id])]
            }else{
                let bytes=bands.map{UInt8(bitPattern:Int8($0))}
                steps=profile+[.read(0x0177,0x0178),.read(0x0188,0x0189),.write(0x018a,bytes),
                    .write(0x0179,[4]),.read(0x0177,0x0178,expected:[4]),.read(0x0188,0x0189,expected:bytes)]
            }
        }else{
            steps=[.read(0x01be,0x01bf),.read(0x0003,0x0004),.read(0x0177,0x0178),.read(0x0188,0x0189)]
        }
        runMobileLegacy(steps,label:L("EQ của loa","Speaker EQ"),silent:true){ok,replies in
            let preset=replies[0x0178]?.first.map{Int($0)}
            let values=replies[0x0189].flatMap{raw -> [Int]? in
                guard raw.count==5 else{return nil}
                return raw.map{Int(Int8(bitPattern:$0))}
            }
            let confirmed=ok && preset.map{(0...4).contains($0)} == true && (preset != 4 || values != nil)
            completion(confirmed,preset,values)
        }
        return true
    }
    func readMobileStandby() {
        guard let profile = exactMobileProfile("BOOM 2","2.4.7") else { return }
        runMobileLegacy(profile + [.read(0x01b7,0x01b8)], label:"Bluetooth Standby")
    }
    func readMobileGroup() {
        guard let profile = exactMobileProfile("MEGABOOM 3","1.6.45") else { return }
        runMobileLegacy(profile + [.read(0x0414,0x0415)], label:"PartyUp")
    }
    func testSpeakerSound() { guard beginUserAction(L("Thử âm khởi động loa", "Test startup sound")) else { return }; classicWrite(SoundCommandPlan.test, label: L("Thử âm khởi động loa", "Test startup sound")) {} }
    private func clearBatteryVoiceRequest() {
        batteryVoiceRequest = nil
        batteryVoicePending = false
    }
    func processBatteryVoiceRequest() {
        guard var request = batteryVoiceRequest else { return }
        guard request.target == classicSelected, vietnameseVoice else { clearBatteryVoiceRequest(); return }
        guard Date() < request.deadline else {
            clearBatteryVoiceRequest()
            say(L("Đọc pin quá thời gian. Thử lại khi Bluetooth và gói giọng nói sẵn sàng.", "Battery voice timed out. Retry when Bluetooth and voice pack are ready."))
            return
        }
        guard ready, confirmedConnected, !working, !scanning, !actionCooling, !wakeSent,
              queuedPower == nil, queuedSound == nil, powerEvidence != .offRequested else { return }
        guard !voicePack.busy else { return }
        guard voiceRoute() else {
            clearBatteryVoiceRequest()
            say(L("Chọn loa UE làm đầu ra âm thanh Mac để đọc pin tiếng Việt.", "Select the UE speaker as the Mac audio output for Vietnamese battery voice."))
            return
        }
        if !voicePack.ready {
            // An explicit request must not silently disappear if the offline pack is missing.
            voicePack.update(force:true,progress:{ [weak self] in self?.voiceProgress = $0 },finished:{ [weak self] ok in
                guard let self=self, self.batteryVoiceRequest?.target == request.target else { return }
                if !ok && !self.voicePack.ready {
                    self.clearBatteryVoiceRequest(); self.voiceError = true
                    self.say(L("Không tải được gói đọc pin tiếng Việt.", "Could not download Vietnamese battery voice."))
                } else { self.processBatteryVoiceRequest() }
            })
            return
        }
        guard let profile = exactMobileProfile("BOOM 3","1.4.38") else {
            if !request.profileAttempted {
                request.profileAttempted = true; batteryVoiceRequest = request
                runMobileLegacy([.read(0x01be,0x01bf),.read(0x0003,0x0004)],label:"Battery voice profile",silent:true) { [weak self] _,_ in
                    self?.processBatteryVoiceRequest()
                }
            } else {
                clearBatteryVoiceRequest()
                say(L("Chưa xác minh được BOOM 3 firmware 1.4.38 để đọc pin tiếng Việt.", "Could not verify BOOM 3 firmware 1.4.38 for Vietnamese battery voice."))
            }
            return
        }
        batteryVoiceRequest = nil // Keep pending through read and audio playback.
        runMobileLegacy(profile + [.read(0x0175,0x0176)],label:"Battery voice",silent:true) { [weak self] ok,replies in
            guard let self=self else { return }
            guard self.classicSelected == request.target, self.vietnameseVoice else { self.clearBatteryVoiceRequest(); return }
            guard ok, let raw=replies[0x0176], MobileLegacyPlan.valid(0x0176,raw) else {
                self.clearBatteryVoiceRequest(); self.say(L("Không đọc được mức pin mới từ loa.", "Could not read a fresh battery level from the speaker.")); return
            }
            self.battery=Int(raw[4]); self.batteryUpdatedAt=Date()
            self.rememberChargeSample(raw)
            self.say(L("Pin: \(raw[4])%", "Battery: \(raw[4])%"))
            guard self.voiceRoute() else {
                self.clearBatteryVoiceRequest(); self.say(L("Đã cập nhật pin nhưng đầu ra âm thanh đã thay đổi.", "Battery updated but the audio output changed.")); return
            }
            self.speakVietnamese(Int(raw[4]),media:request.media) { [weak self] in
                guard let self=self, self.classicSelected == request.target else { return }
                self.clearBatteryVoiceRequest()
            }
        }
    }
    func announceBattery(media: SystemMediaController? = nil) {
        if vietnameseVoice {
            guard ready, confirmedConnected, !classicSelected.isEmpty else {
                say(L("Kết nối loa trước khi đọc pin.", "Connect the speaker before reading battery.")); return
            }
            guard !batteryVoicePending else { return }
            batteryVoiceRequest=(classicSelected,Date().addingTimeInterval(60),media,false)
            batteryVoicePending=true
            say(L("Đang chuẩn bị đọc pin tiếng Việt…", "Preparing Vietnamese battery voice…"))
            if passiveVolumeRead { volumeSession?.cancelPassiveReadIfSafe() }
            processBatteryVoiceRequest()
            return
        }
        guard ready, !working, !scanning, confirmedConnected else { return }
        guard beginUserAction("Battery voice") else { return }
        classicWrite([0x02,0x01,0x6B],label:"Battery voice",silent:true) {}
    }
    private func classicWrite(_ packet: [UInt8], followUp: [UInt8]? = nil, label: String, silent:Bool = false, sent: @escaping () -> Void) {
        guard !working, ready, let d = classicDevices[classicSelected] else { say(L("Chọn loa UE đã ghép đôi trước.", "Select a paired UE speaker first.")); return }
        stopScan(); classicPowerOff = packet == [0x02, 0x01, 0xB6]; classicBusy = true; if !silent { say(L("\(label): đang chuẩn bị Classic/RFCOMM…", "\(label): preparing Classic/RFCOMM…")) }
        let target = classicSelected
        let session = ClassicCommandSession(device: d, packet: packet, followUp: followUp, report: { [weak self] line in
            self?.log("\(label): \(line)")
        }, completion: { [weak self] success, message in
            guard let self = self else { return }
            self.classicBusy = false; self.classicSession = nil; self.classicPowerOff = false
            self.endUserActionGate()
            guard self.classicSelected == target else { return }
            if success { sent() }
            if !silent { self.say("\(label): \(message)") }
            self.refreshClassic()
        })
        classicSession = session; session.start()
    }
    func retargetDirectVolume(_ level: UInt8) -> Bool {
        guard queuedPower == nil, queuedSound == nil, volumeSession?.retarget(level) == true else { return false }
        retargetedVolume = true
        return true
    }
    var directVolumeReady: Bool { queuedPower == nil && queuedSound == nil && ready && !working && !scanning && !wakeSent && !actionCooling && confirmedConnected && activeClassic != nil }
    @discardableResult
    func runDirectVolume(_ request: DirectVolumeRequest, completion: @escaping (Bool, String, UInt8?, UInt8?) -> Void) -> Bool {
        guard directVolumeReady, let device = classicDevices[classicSelected] else { return false }
        let target = classicSelected
        var retriedOpen = false
        let isRead: Bool
        if case .read = request { isRead = true } else { isRead = false }
        passiveVolumeRead = isRead
        classicBusy = true
        audioVolumeCancelled = false
        retargetedVolume = false
        func finish(_ ok: Bool, _ message: String, _ level: UInt8?, _ initial: UInt8?) {
            self.classicBusy = false; self.volumeSession = nil; self.passiveVolumeRead = false
            guard self.classicSelected == target, self.ready else {
                self.queuedPower = nil
                completion(false, L("Đã đổi loa hoặc Bluetooth không còn sẵn sàng.", "Speaker changed or Bluetooth unavailable."), nil, nil); return
            }
            completion(ok, message, level, initial)
            if let on = self.queuedPower {
                self.queuedPower = nil
                self.performUserPower(on)
            }
        }
        // Physical speaker volume is always read and verified through LWACP.
        // macOS/HAL volume is a distinct quantity and cannot confirm firmware volume.
        func startRFCOMM() {
            guard self.ready, self.classicSelected == target, !self.audioVolumeCancelled else {
                finish(false, L("Kết nối đã thay đổi.", "Connection changed."), nil, nil); return
            }
            let refreshService = retriedOpen
            let needsHandshake = self.volumeNeedsHandshake.contains(target)
            let session = DirectVolumeSession(device: device, action: request, refreshService: refreshService, needsClassicHandshake: needsHandshake, report: { [weak self] line in
                self?.log(L("Âm lượng BOOM: \(line)", "BOOM volume: \(line)"))
            }, completion: { [weak self] ok, message, level, initial in
                guard let self = self else { return }
                self.volumeSession = nil
                if initial != nil && refreshService { self.volumeNeedsHandshake.insert(target) }
                if !ok, initial == nil, !retriedOpen,
                   self.ready, self.classicSelected == target, self.queuedPower == nil,
                   self.queuedSound == nil, !self.audioVolumeCancelled {
                    retriedOpen = true
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) { startRFCOMM() }
                    return
                }
                finish(ok, message, level, initial)
            })
            self.volumeSession = session; session.start()
        }
        startRFCOMM()
        return true
    }
    func selectClassic(_ d: ClassicSpeaker) {
        guard !working, d.id != classicSelected else { return }; stopScan(); classicSelected = d.id
        selected = linkedID; battery = nil; say(L("Đã chọn \(d.name)", "Selected \(d.name)"))
    }
    // Power gets priority over passive reads; an actual write must finish first.
    var powerActionReady: Bool {
        ready && powerTransition == nil && (!working || volumeSession != nil) && !scanning && !wakeSent && !actionCooling && activeClassic != nil && queuedPower == nil
    }
    func togglePower() { forcePower(!wantsOff) }
    func forcePower(_ on: Bool) {
        launchWake.cancel()
        guard powerActionReady else { return }
        if let session = volumeSession {
            queuedPower = on
            if passiveVolumeRead { session.cancelPassiveReadIfSafe() }
            return
        }
        performUserPower(on)
    }
    private func performUserPower(_ on: Bool) {
        guard ready, !working, !scanning, activeClassic != nil,
              beginUserAction(on ? L("Bật loa", "Power on") : L("Tắt loa", "Power off")) else { return }
        wakeSent = false; wakeGeneration = UUID(); followup?.cancel()
        if on { wake() } else { requestOff() }
    }
    func requestOff() {
        guard ready, !working, activeClassic != nil else { return }
        // Pause before disconnecting the Bluetooth audio route. Explicit pause
        // never resumes an already paused track. Never block the power command
        // indefinitely if the media helper is busy or unresponsive.
        if confirmedConnected, let pause = pauseMediaBeforePowerOff {
            let token = UUID(), target = classicSelected
            powerOffPauseToken = token
            let finish: () -> Void = { [weak self] in
                guard let self = self, self.powerOffPauseToken == token else { return }
                self.powerOffPauseToken = nil
                guard self.ready, self.classicSelected == target, !self.working else { return }
                self.sendPowerOff()
            }
            if pause(finish) {
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5, execute: finish)
            } else { finish() }
            return
        }
        sendPowerOff()
    }
    private func sendPowerOff() {
        guard ready, !working, activeClassic != nil else { return }
        if let id = linkedID, let p = known[id] ?? central.retrievePeripherals(withIdentifiers: [id]).first {
            known[id] = p; selected = id; run(.off)
        } else if confirmedConnected { offClassic() }
        else { say(L("Chưa có BLE đã xác minh để tắt loa. Kết nối loa với Mac hoặc xác minh BLE trước.", "No verified BLE link for power-off. Connect to Mac or verify BLE first.")) }
    }
    var batteryReading: Bool { busy && command == .battery }
    func readLinkedBattery() {
        guard ready, !working, !scanning, !wakeSent else { return }
        guard let id = linkedID else { say(L("Cần xác minh BLE của loa trước khi đọc pin.", "Verify the speaker's BLE link before reading battery.")); return }
        guard beginUserAction(L("Đọc pin", "Read battery")) else { return }
        batteryPoll.markAttempt(target: classicSelected, now: Date())
        selected = id; run(.battery)
    }
    func pollBatteryIfDue(now: Date = Date()) {
        guard ready, !working, !scanning, !wakeSent, !actionCooling, confirmedConnected,
              powerEvidence != .offRequested, let id = linkedID,
              timerEnd.map({ $0.timeIntervalSince(now) > 25 }) ?? true,
              batteryPoll.isDue(target: classicSelected, now: now) else { return }
        batteryPoll.markAttempt(target: classicSelected, now: now)
        selected = id; run(.battery)
    }
    func powerWasSent(_ c: Command) {
        guard c != .battery, activeClassic != nil else { return }
        followup?.cancel(); wakeGeneration = UUID()
        let token = wakeGeneration
        powerEvidence = c == .on ? .onRequested : .offRequested
        wakeSent = c == .on
        let target = classicSelected
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            guard let self = self, self.classicSelected == target, self.wakeGeneration == token, self.wakeSent else { return }
            self.wakeSent = false
            self.log(L("Chưa xác nhận kết nối Classic/CoreAudio; tạm giữ trạng thái nguồn dự kiến.", "Classic/CoreAudio connection not confirmed; keeping requested power state temporarily."))
        }
        // An old command is not permanent evidence of the physical power state.
        DispatchQueue.main.asyncAfter(deadline: .now() + 45) { [weak self] in
            guard let self = self, self.classicSelected == target, self.wakeGeneration == token else { return }
            if self.powerEvidence != .unknown {
                self.powerEvidence = .unknown; self.wakeSent = false
                self.log(L("Hết hạn trạng thái lệnh nguồn; dùng kết nối hiện tại, không suy đoán nguồn vật lý.", "Power request expired; showing connection evidence, not guessing physical power."))
            }
        }
        if c == .on && autoConnect { scheduleClassicRetry(target: target, token: token, attempt: 1) }
    }
    private func scheduleClassicRetry(target: String, token: UUID, attempt: Int) {
        followup?.cancel()
        guard attempt <= 3 else { return }
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.classicSelected == target, self.wakeGeneration == token, self.autoConnect, self.ready, self.powerEvidence == .onRequested else { return }
            if self.working || self.scanning { self.scheduleClassicRetry(target: target, token: token, attempt: attempt); return }
            self.refreshClassic(quiet: true)
            guard !self.confirmedConnected, let d = self.classicDevices[target] else { return }
            self.classicBusy = true; self.say(L("Kết nối Classic sau bật loa (lần \(attempt)/3)…", "Connecting Classic after wake (attempt \(attempt)/3)…"))
            DispatchQueue.global(qos: .userInitiated).async {
                let result = d.openConnection()
                DispatchQueue.main.async {
                    self.classicBusy = false
                    guard self.classicSelected == target, self.wakeGeneration == token else { return }
                    self.refreshClassic()
                    self.log(L("Classic lần \(attempt): openConnection=\(result), isConnected=\(self.activeClassic?.connected == true)", "Classic attempt \(attempt): openConnection=\(result), isConnected=\(self.activeClassic?.connected == true)"))
                    if !self.confirmedConnected { self.scheduleClassicRetry(target: target, token: token, attempt: attempt + 1) }
                }
            }
        }
        followup = work; DispatchQueue.main.asyncAfter(deadline: .now() + (attempt == 1 ? 1.5 : 3), execute: work)
    }
    func resetScheduleDraft() {
        editingSchedule = nil; scheduleAction = .on; scheduleDays = []; scheduleAmount = 10
        timerDraft = Date().addingTimeInterval(3600); scheduleMessage = ""
    }
    func editSchedule(_ job: ScheduledJob) {
        guard job.action.isMacVolume || job.target == classicSelected else { return }
        editingSchedule = job.id; scheduleAction = job.action; scheduleDays = Set(job.days)
        scheduleAmount = job.amount; timerDraft = job.due; scheduleMessage = L("Đang sửa lịch.", "Editing schedule.")
    }
    func saveSchedule(now: Date = Date()) {
        guard scheduleAction.isMacVolume || activeClassic != nil else { scheduleMessage = L("Chọn loa UE trước.", "Select a UE speaker first."); return }
        let target = scheduleAction.isMacVolume ? "mac.system" : (activeClassic?.id ?? "")
        let targetName = scheduleAction.isMacVolume ? L("Âm lượng hệ thống Mac", "Mac system volume") : (activeClassic?.name ?? "")
        let calendar = Calendar.current
        let hm = calendar.dateComponents([.hour, .minute], from: timerDraft)
        var job = ScheduledJob(id: editingSchedule ?? UUID(), action: scheduleAction, due: timerDraft, target: target, targetName: targetName, days: scheduleDays.sorted(), hour: hm.hour ?? 0, minute: hm.minute ?? 0, amount: min(100, max(scheduleAction.isSetVolume ? 0 : 1, scheduleAmount)), enabled: true)
        if !job.days.isEmpty {
            guard let next = SchedulePolicy.next(job, after: now, calendar: calendar) else { scheduleMessage = L("Ngày lặp không hợp lệ.", "Invalid repeat days."); return }
            job.due = next
        } else {
            job.due = calendar.date(bySetting: .second, value: 0, of: timerDraft) ?? timerDraft
            guard job.due > now else { scheduleMessage = L("Chọn thời điểm trong tương lai.", "Choose a future time."); return }
        }
        if let index = schedules.firstIndex(where: { $0.id == job.id }) { schedules[index] = job }
        else { schedules.append(job) }
        resetScheduleDraft(); scheduleMessage = L("Đã lưu lịch.", "Schedule saved.")
        log(L("Đã lưu lịch \(job.action.rawValue) cho \(job.targetName).", "Saved schedule \(job.action.displayName) for \(job.targetName)."))
    }
    func removeSchedule(_ id: UUID) { schedules.removeAll { $0.id == id }; if editingSchedule == id { resetScheduleDraft() } }
    func setScheduleEnabled(_ id: UUID, _ enabled: Bool, now: Date = Date()) {
        guard let i = schedules.firstIndex(where: { $0.id == id }) else { return }
        var job = schedules[i]
        if enabled && job.due <= now {
            guard let next = SchedulePolicy.next(job, after: now) else { scheduleMessage = L("Lịch một lần đã qua; sửa thời gian để bật lại.", "One-time schedule is past; edit its time to enable it again."); return }
            job.due = next
        }
        job.enabled = enabled; schedules[i] = job
    }
    func pollSchedules(media: SystemMediaController, speakerVolume: DirectSpeakerVolumeController, macVolume: EndpointVolumeController, now: Date = Date()) {
        // A missed occurrence is never replayed in a burst after sleep/relaunch.
        for job in schedules where job.enabled && now.timeIntervalSince(job.due) > 300 {
            advanceSchedule(job, now: now, result: L("Bỏ qua: quá 5 phút", "Skipped: more than five minutes late"))
        }
        let speakerReady = ready && !working && !scanning && !wakeSent && !actionCooling && activeClassic != nil
        let eligible = schedules.filter { job in
            guard job.enabled, job.due <= now else { return false }
            if job.action.isMacVolume { return macVolume.available && macVolume.hasOutput }
            guard speakerReady, job.target == classicSelected else { return false }
            if job.action.isVolume { return speakerVolume.available && speakerVolume.hasOutput }
            if job.action.isPlayback { return confirmedConnected && media.scheduleAvailable }
            return true
        }
        guard let job = eligible.min(by: { $0.due < $1.due }) else { return }
        if job.action.isVolume {
            if !job.action.isMacVolume {
                guard ready, !working, !scanning, !wakeSent, !actionCooling, activeClassic?.id == job.target else { return }
            }
            let finish: (String) -> Void = { [weak self] result in
                self?.log(L("Lịch \(job.action.displayName): \(result)", "Schedule \(job.action.displayName): \(result)"))
                if let self = self, let i = self.schedules.firstIndex(where: { $0.id == job.id }) { self.schedules[i].lastResult = result }
            }
            let accepted = job.action.isMacVolume ? macVolume.execute(job.action, amount: job.amount, completion: finish) : speakerVolume.execute(job.action, amount: job.amount, completion: finish)
            if accepted { advanceSchedule(job, now: now, result: L("Đang xử lý", "Working")) }
            return
        }
        guard ready, !working, !scanning, !wakeSent, !actionCooling, let speaker = activeClassic else { return }
        if !job.action.isPower {
            guard confirmedConnected, media.scheduleAvailable else { return }
            let accepted = media.executeScheduled(job, speaker: speaker, paired: pairedSnapshot) { [weak self] result in
                self?.log(L("Lịch \(job.action.rawValue): \(result)", "Schedule \(job.action.displayName): \(result)"))
                if let self = self, let i = self.schedules.firstIndex(where: { $0.id == job.id }) { self.schedules[i].lastResult = result }
            }
            if accepted { advanceSchedule(job, now: now, result: L("Đang gửi lệnh", "Sending command")) }
            return
        }
        advanceSchedule(job, now: now, result: L("Đã yêu cầu lệnh nguồn; chưa xác nhận", "Power command requested; unconfirmed"))
        say(L("Đến giờ \(job.action.rawValue) · \(job.targetName)", "Due: \(job.action.displayName) · \(job.targetName)"))
        if job.action == .on { if !confirmedConnected { wake() } else { say(L("Hẹn bật: loa đã kết nối.", "Scheduled wake: speaker already connected.")) } }
        else { wakeGeneration = UUID(); followup?.cancel(); wakeSent = false; requestOff() }
    }
    private func advanceSchedule(_ job: ScheduledJob, now: Date, result: String) {
        guard let i = schedules.firstIndex(where: { $0.id == job.id && $0.due == job.due }) else { return }
        var updated = job; updated.lastResult = result
        if let next = SchedulePolicy.next(job, after: now) { updated.due = next }
        else { updated.enabled = false }
        schedules[i] = updated
        log(L("Lịch \(job.action.rawValue): \(result)", "Schedule \(job.action.displayName): \(result)"))
    }
    static func isUE(_ s: String) -> Bool { let n = s.lowercased(); return n.contains("boom") || n.contains("ultimate ears") || n.hasPrefix("ue ") || n.hasPrefix("ue-") || n.contains("hyperboom") }
    static func macBytes(_ s: String) -> [UInt8]? {
        let raw = s.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ":", with: "").replacingOccurrences(of: "-", with: "")
        guard raw.count == 12, raw.utf8.allSatisfy({ (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0) }) else { return nil }
        var out: [UInt8] = []; var i = raw.startIndex
        for _ in 0..<6 { let j = raw.index(i, offsetBy: 2); guard let v = UInt8(raw[i..<j], radix: 16) else { return nil }; out.append(v); i = j }
        return out
    }
    func log(_ text: @autoclosure () -> String) {
        guard diagnosticsEnabled else { return }
        let t = DateFormatter.localizedString(from: Date(), dateStyle: .none, timeStyle: .medium)
        logs.append("[\(t)] \(text())")
        if logs.count > 300 { logs.removeFirst(logs.count - 300) }
    }
    func say(_ text: String) { status = text; log(text) }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        ready = central.state == .poweredOn
        switch central.state {
        case .poweredOn: say(L("Bluetooth sẵn sàng. Quét để tìm loa.", "Bluetooth ready. Scan for speakers.")); refreshClassic(); if mac.isEmpty { autoMAC() }
        case .poweredOff: say(L("Bluetooth đang tắt. Hãy bật trong Cài đặt hệ thống.", "Bluetooth is off. Enable it in System Settings."))
        case .unauthorized: say(L("Chưa cấp quyền Bluetooth. Mở Quyền riêng tư & Bảo mật.", "Bluetooth permission missing. Open Privacy & Security."))
        case .unsupported: say(L("Thiết bị không hỗ trợ Bluetooth LE.", "Bluetooth LE is not supported."))
        case .resetting: say(L("Bluetooth đang khởi động lại.", "Bluetooth is resetting."))
        default: say(L("Đang chờ Bluetooth…", "Waiting for Bluetooth…"))
        }
        if !ready { classicPowerOff = false; queuedPower = nil; powerOffPauseToken = nil; drainingBLE = nil; drainToken = UUID(); classicSession?.cancel(); volumeSession?.cancel(); audioReadGeneration = UUID(); audioReadInProgress = false; audioConnectedIDs.removeAll(); followup?.cancel(); wakeGeneration = UUID(); wakeSent = false; powerEvidence = .unknown; lastClassicConnected = false; stopScan(); if busy { finish(L("Bluetooth không còn sẵn sàng.", "Bluetooth is no longer ready.")) } }
    }
    func scan() {
        guard ready, !working, !scanning else { return }
        let wake = wakeSearching
        if !wake && !beginUserAction(L("Xác minh BLE", "Verify BLE"), cooldown: 0.35) { return }
        refreshClassic()
        guard activeClassic != nil else { wakeSearching = false; say(L("Kết nối loa đã ghép đôi trong Bluetooth macOS.", "Connect the paired speaker in macOS Bluetooth.")); return }
        wakeClassic = classicSelected; wakeMatches.removeAll(); radioProof.removeAll(); scanSeen.removeAll(); scanning = true
        let generation = UUID(); scanGeneration = generation
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        say(L("Đang tự xác minh BLE của loa đã chọn…", "Automatically verifying selected speaker BLE…"))
        let end = DispatchWorkItem { [weak self] in
            guard let self = self, self.scanning, self.scanGeneration == generation else { return }
            let target = self.wakeClassic, candidates = self.wakeMatches.filter { self.hasRadioProof($0) }
            self.stopScan()
            guard target == self.classicSelected, candidates.count == 1, let id = candidates.first, let device = self.devices.first(where: { $0.id == id }) else {
                self.say(L("Chưa xác minh được duy nhất loa. Bật loa vật lý rồi thử lại; không cần chọn BLE.", "No unique verified speaker. Turn on the physical speaker and retry; no BLE selection needed.")); return
            }
            self.select(device)
            if !wake { self.verifyOnly = true; self.bindingClassic = target }
            self.run(.on)
            if !self.busy { self.verifyOnly = false; self.bindingClassic = "" }
        }
        scanTimeout = end; DispatchQueue.main.asyncAfter(deadline: .now() + (wake ? 60 : 12), execute: end)
    }
    func stopScan() { scanGeneration = UUID(); scanTimeout?.cancel(); scanTimeout = nil; if scanning { central.stopScan() }; scanning = false; wakeSearching = false; wakeMatches.removeAll() }
    func wake() {
        guard ready, !working, let d = classic.first(where: { $0.id == classicSelected }) else { say(L("Chọn loa đã ghép đôi trước.", "Select a paired speaker first.")); return }
        guard Self.macBytes(mac) != nil else { autoMAC(); say(L("Đang đọc địa chỉ Mac tự động; thử bật lại sau khi đọc.", "Reading Mac address automatically; retry wake after it is available.")); return }
        stopScan()
        if let id = linkedID ?? legacyWakeLinkedID(), let p = known[id] ?? central.retrievePeripherals(withIdentifiers: [id]).first {
            known[id] = p
            if !devices.contains(where: { $0.id == id }) { devices.append(Speaker(id: id, name: d.name, rssi: nil, hint: true, detail: L("GATT đã xác minh", "Verified GATT"))) }
            selected = id; say(L("Thử BLE đã xác minh của \(d.name)…", "Trying verified BLE for \(d.name)…")); run(.on); return
        }
        wakeClassic = d.id; wakeSearching = true; scan()
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard scanning else { return }
        let name = (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? peripheral.name ?? L("Thiết bị không tên", "Unnamed device")
        let services = (advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []) + (advertisementData[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []) + Array((advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] ?? [:]).keys)
        let manufacturer = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data
        let chosenClassic = classic.first(where: { $0.id == wakeClassic })
        let fe61 = services.contains(CBUUID(string: "FE61")) || services.contains(CBUUID(string: "0000FE61-0000-1000-8000-00805F9B34FB"))
        let macMatch = chosenClassic.flatMap { Self.macBytes($0.id) }.map { bytes in MobileLegacyPlan.beacon(manufacturer.map { Array($0) } ?? [], classic: bytes, fe61: fe61) } ?? false
        let connectable = (advertisementData[CBAdvertisementDataIsConnectable] as? NSNumber)?.boolValue ?? false
        if connectable && macMatch { wakeMatches.insert(peripheral.identifier); radioProof[peripheral.identifier] = (wakeClassic, Date()) }
        let hint = macMatch || Self.isUE(name)
        let markers = macMatch ? L("Khớp địa chỉ loa", "Matched speaker address") : ""
        let detail = markers.isEmpty ? "BLE" : markers
        known[peripheral.identifier] = peripheral
        let d = Speaker(id: peripheral.identifier, name: name == L("Thiết bị không tên", "Unnamed device") && hint ? L("Ứng viên UE (không tên)", "UE candidate (unnamed)") : name, rssi: RSSI.intValue == 127 ? nil : RSSI.intValue, hint: hint, detail: detail)
        if scanSeen.insert(d.id).inserted { log("BLE: \(name) | \(d.id) | RSSI=\(RSSI) | UUID=\(services.map { $0.uuidString }.joined(separator: ",")) | MFR=\(manufacturer?.map { String(format: "%02X", $0) }.joined() ?? "") | connectable=\(advertisementData[CBAdvertisementDataIsConnectable] ?? "?")") }
        if let index = devices.firstIndex(where: { $0.id == d.id }) {
            var merged = d; let old = devices[index]
            if name == L("Thiết bị không tên", "Unnamed device") && old.name != L("Thiết bị không tên", "Unnamed device") { merged.name = old.name }
            merged.hint = d.hint || old.hint; if detail == "BLE" { merged.detail = old.detail }; devices[index] = merged
        } else { devices.append(d) }
    }
    func select(_ d: Speaker) { if selected != d.id { battery = nil }; selected = d.id; UserDefaults.standard.set(d.name, forKey: "speakerName"); log(L("Đã chọn \(d.name) • \(d.id)", "Selected \(d.name) • \(d.id)")) }
    func autoMAC() {
        log(L("Đang đọc địa chỉ Bluetooth của Mac…", "Reading Mac Bluetooth address…"))
        DispatchQueue.global(qos: .userInitiated).async {
            let p = Process(); p.executableURL = URL(fileURLWithPath: "/usr/sbin/system_profiler"); p.arguments = ["SPBluetoothDataType", "-json"]; let pipe = Pipe(); p.standardOutput = pipe; p.standardError = FileHandle.nullDevice
            var value: String? = nil
            do { try p.run(); let data = pipe.fileHandleForReading.readDataToEndOfFile(); p.waitUntilExit(); if let obj = try? JSONSerialization.jsonObject(with: data) { value = Self.findAddress(obj) } } catch {}
            let found = value
            DispatchQueue.main.async { if let found = found { self.mac = found; self.say(L("Đã điền MAC Bluetooth của Mac. Loa phải từng ghép đôi với Mac này.", "Mac Bluetooth address filled in. The speaker must have been paired with this Mac.")) } else { self.say(L("Không đọc được MAC tự động. Nhập MAC Bluetooth của thiết bị đã ghép đôi.", "Cannot read MAC automatically. Enter the paired host's Bluetooth address.")) } }
        }
    }
    static func findAddress(_ obj: Any) -> String? {
        if let dict = obj as? [String: Any] {
            for key in ["controller_address", "device_address"] where key == "controller_address" { if let s = dict[key] as? String, macBytes(s) != nil { return s } }
            for (key, value) in dict where !key.lowercased().contains("device") { if let s = findAddress(value) { return s } }
        } else if let arr = obj as? [Any] { for item in arr { if let s = findAddress(item) { return s } } }
        return nil
    }
    func verifyLink() {
        guard !working, !scanning, !classicSelected.isEmpty else { return }
        if let id = linkedID {
            guard beginUserAction(L("Xác minh BLE", "Verify BLE")) else { return }
            selected = id; verifyOnly = true; bindingClassic = classicSelected; run(.on)
            if !busy { verifyOnly = false; bindingClassic = "" }
        } else { scan() }
    }
    func run(_ c: Command) {
        guard ready, !working, let id = selected else { return }
        guard linkedID == id || hasRadioProof(id) || allowsLegacyWake(id, c) else { say(L("Chưa có bằng chứng đúng loa; tự xác minh BLE trước.", "Speaker identity unverified; verify BLE first.")); return }
        if c != .battery && !verifyOnly { guard let b = Self.macBytes(mac) else { say(L("MAC không hợp lệ. Cần 6 byte, ví dụ AA:BB:CC:DD:EE:FF.", "Invalid MAC. Six bytes required, e.g. AA:BB:CC:DD:EE:FF.")); return }; payload = Data(b + [c == .on ? UInt8(1) : UInt8(2)]) }
        guard let peripheral = known[id] ?? central.retrievePeripherals(withIdentifiers: [id]).first else { say(L("Không tìm thấy loa đã lưu. Quét lại và chọn loa.", "Saved speaker not found. Scan again and select the speaker.")); return }
        stopScan(); current = peripheral; command = c; wrote = false; submittedPower = false; pending.removeAll(); busy = true; peripheral.delegate = self
        ownsBLEConnection = peripheral.state != .connected
        say(L("\(c.rawValue): đang kết nối BLE với \(peripheral.name ?? "loa")…", "\(c.displayName): connecting BLE to \(peripheral.name ?? "speaker")…"))
        let token = UUID(); operationID = token
        let item = DispatchWorkItem { [weak self] in guard let self = self, self.busy, self.operationID == token else { return }; if self.submittedPower, let c = self.command, c != .battery { self.powerWasSent(c) }; self.finish(L("Hết thời gian. Kiểm tra loa ở gần, standby và quyền Bluetooth.", "Timed out. Check speaker proximity, standby and Bluetooth permission.")) }; timeout = item; DispatchQueue.main.asyncAfter(deadline: .now() + (c == .battery ? 9 : 22), execute: item)
        if peripheral.state == .connected { peripheral.discoverServices(nil) } else { central.connect(peripheral, options: nil) }
    }
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) { guard busy, current === peripheral else { central.cancelPeripheralConnection(peripheral); return }; log(L("BLE đã kết nối; tìm GATT.", "BLE connected; discovering GATT.")); peripheral.discoverServices(nil) }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) { if busy, current === peripheral { finish(L("Kết nối thất bại: \(error?.localizedDescription ?? "không rõ")", "Connection failed: \(error?.localizedDescription ?? "unknown")")) } }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if drainingBLE == peripheral.identifier { drainingBLE = nil; drainToken = UUID(); return }
        guard busy, current === peripheral else { return }
        if submittedPower, let c = command, c != .battery {
            powerWasSent(c)
            finish(L("BLE ngắt sau khi gửi lệnh \(c.rawValue); nguồn chưa xác nhận.", "BLE disconnected after \(c.displayName); power unconfirmed."))
        } else { finish(L("BLE đã ngắt: \(error?.localizedDescription ?? "không rõ")", "BLE disconnected: \(error?.localizedDescription ?? "unknown")")) }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard busy, current === peripheral else { return }
        guard error == nil, let services = peripheral.services, !services.isEmpty else { finish(L("Không đọc được dịch vụ BLE: \(error?.localizedDescription ?? "trống")", "Cannot discover BLE services: \(error?.localizedDescription ?? "empty")")); return }
        pendingServices = Set(services.map { ObjectIdentifier($0) }); usableServices.removeAll(); for service in services { peripheral.discoverCharacteristics(nil, for: service) }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard busy, current === peripheral, !wrote, let command = command, pendingServices.remove(ObjectIdentifier(service)) != nil else { return }
        if error == nil { usableServices.insert(ObjectIdentifier(service)) }
        guard pendingServices.isEmpty else { return }
        guard linkedID == peripheral.identifier || hasRadioProof(peripheral.identifier) || allowsLegacyWake(peripheral.identifier, command) else { finish(L("Bằng chứng BLE hết hạn.", "BLE identity evidence expired.")); return }
        let target = command == .battery ? batt : power
        let candidates: [(CBService, CBCharacteristic)] = (peripheral.services ?? []).filter { usableServices.contains(ObjectIdentifier($0)) }.flatMap { service in
            (service.characteristics ?? []).filter { c in c.uuid == target && (command == .battery ? c.properties.contains(.read) : c.properties.contains(.write) || c.properties.contains(.writeWithoutResponse)) }.map { (service, $0) }
        }
        let preferred = command == .battery ? CBUUID(string: "180F") : CBUUID(string: "61FE")
        let preferredFull = command == .battery ? CBUUID(string: "0000180F-0000-1000-8000-00805F9B34FB") : CBUUID(string: "000061FE-0000-1000-8000-00805F9B34FB")
        let matching = candidates.filter { $0.0.uuid == preferred || $0.0.uuid == preferredFull }
        let pool = matching.isEmpty ? candidates : matching
        guard pool.count == 1, let characteristic = pool.first?.1 else { finish(L("Không xác định duy nhất GATT tương thích.", "No unique compatible GATT characteristic.")); return }
        wrote = true
        if command != .battery { saveVerifiedRadio(peripheral.identifier) }
        if verifyOnly {
            finish(L("Đã xác minh đúng loa và dịch vụ nguồn. Chưa gửi lệnh nguồn.", "Speaker identity and power service verified. No power command sent.")); return
        }
        if command == .battery { peripheral.readValue(for: characteristic); return }
        if characteristic.properties.contains(.write) { submittedPower = true; peripheral.writeValue(payload, for: characteristic, type: .withResponse) }
        else {
            guard peripheral.canSendWriteWithoutResponse else { finish(L("BLE chưa sẵn sàng ghi.", "BLE not ready to write.")); return }
            submittedPower = true; peripheral.writeValue(payload, for: characteristic, type: .withoutResponse)
            let token = operationID
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self, weak peripheral] in
                guard let self = self, let peripheral = peripheral, self.current === peripheral, self.busy, self.operationID == token else { return }
                self.powerWasSent(command); self.finish(L("Đã gửi GATT; nguồn chưa xác nhận.", "GATT sent; physical power unconfirmed."))
            }
        }
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard busy, current === peripheral, characteristic.uuid == power else { return }
        if let error = error { finish(L("GATT không xác nhận: \(error.localizedDescription). Hãy kiểm tra nguồn thực tế và MAC đã ghép đôi.", "GATT not acknowledged: \(error.localizedDescription). Check actual power and paired host address.")) }
        else { if let c = command { powerWasSent(c) }; finish(L("Loa đã ACK lệnh \(command?.rawValue ?? "nguồn"). Kiểm tra nguồn thực tế.", "Speaker ACK for \(command?.displayName ?? "power"). Verify actual power.")) }
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard busy, current === peripheral, characteristic.uuid == batt else { return }
        if let error = error { finish(L("Đọc pin lỗi: \(error.localizedDescription)", "Battery read error: \(error.localizedDescription)")) } else if let data = characteristic.value, data.count == 1, let b = data.first, b <= 100 { battery = Int(b); batteryUpdatedAt = Date(); finish(L("Pin: \(b)%", "Battery: \(b)%")) } else { finish(L("Không nhận được giá trị pin hợp lệ.", "No valid battery value received.")) }
    }
    func finish(_ message: String) {
        operationID = UUID(); submittedPower = false; verifyOnly = false; bindingClassic = ""; autoBinding = ""
        timeout?.cancel(); timeout = nil
        let p = current; let shouldClose = ownsBLEConnection
        current = nil; command = nil; ownsBLEConnection = false; pending.removeAll(); pendingServices.removeAll(); usableServices.removeAll()
        if let p = p, shouldClose, ready, p.state != .disconnected {
            drainingBLE = p.identifier; let token = UUID(); drainToken = token
            central.cancelPeripheralConnection(p)
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
                guard let self = self, self.drainToken == token else { return }
                self.drainingBLE = nil
            }
        }
        busy = false; say(message)
    }
    func cancelCurrent() {
        if scanning { stopScan(); say(L("Đã dừng quét.", "Scan stopped.")) }
        else if busy { finish(L("Đã hủy thao tác; lệnh đã gửi có thể vẫn được thực hiện.", "Operation cancelled; a sent command may still take effect.")) }
        else if let session = classicSession { session.cancel() }
        else if let session = volumeSession { audioVolumeCancelled = true; session.cancel() }
        else if classicBusy {
            audioVolumeCancelled = true
            say(L("Đã yêu cầu hủy; lệnh âm lượng đang gửi có thể vẫn có hiệu lực.", "Cancellation requested; an in-flight volume command may still take effect."))
        }
    }
    func copyLog() { guard diagnosticsEnabled, !logs.isEmpty else { return }; NSPasteboard.general.clearContents(); NSPasteboard.general.setString(logs.joined(separator: "\n"), forType: .string) }
}


// The media bar operates on macOS's active media session and default audio output.
private struct OutputSnapshot: Equatable {
    let id: AudioDeviceID
    let name: String
    let uid: String
    let bluetooth: Bool
    let builtIn: Bool
    let volume: Double?
    let volumeWritable: Bool
    let mute: Bool?
    let muteWritable: Bool
}
private enum VolumeReadbackPolicy {
    static func confirmed(before: Double?, actual: Double, desired: Double) -> Bool {
        guard actual.isFinite, desired.isFinite else { return false }
        let tolerance = 0.04
        if abs(actual - desired) > tolerance { return false }
        if let before = before, abs(before - desired) > 0.005, abs(actual - before) < 0.0005 {
            return abs(before - desired) <= 0.01
        }
        return true
    }
}
private enum OutputControl {
    static func address(_ selector: AudioObjectPropertySelector, scope: AudioObjectPropertyScope = kAudioObjectPropertyScopeOutput, element: AudioObjectPropertyElement = kAudioObjectPropertyElementMain) -> AudioObjectPropertyAddress {
        AudioObjectPropertyAddress(mSelector: selector, mScope: scope, mElement: element)
    }
    static func currentID() -> AudioDeviceID? {
        var a = address(kAudioHardwarePropertyDefaultOutputDevice, scope: kAudioObjectPropertyScopeGlobal)
        var id: AudioDeviceID = 0; var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        guard AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &a, 0, nil, &size, &id) == 0, id != 0 else { return nil }
        return id
    }
    // Standard Additions is the same system volume interface verified in Terminal.
    // It controls the current output only. Never use it for an inactive endpoint.
    static func isDefaultEndpoint(_ id: AudioDeviceID, uid: String?) -> Bool {
        currentID() == id && isSameEndpoint(id, uid: uid)
    }
    static func systemScript(_ script: String, target: AudioDeviceID, uid: String?) -> String? {
        guard isDefaultEndpoint(target, uid: uid) else { return nil }
        let process = Process(); let pipe = Pipe()
        process.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
        process.arguments = ["-e", script]
        process.standardOutput = pipe; process.standardError = FileHandle.nullDevice
        do { try process.run() } catch { return nil }
        // Called only on background audio queues, with short Standard Additions scripts.
        process.waitUntilExit()
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        guard process.terminationStatus == 0, isDefaultEndpoint(target, uid: uid) else { return nil }
        return String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
    }
    static func systemVolume(_ target: AudioDeviceID, uid: String?) -> Double? {
        guard let text = systemScript("output volume of (get volume settings)", target: target, uid: uid),
              let percent = Int(text), (0...100).contains(percent) else { return nil }
        return Double(percent) / 100
    }
    static func systemMute(_ target: AudioDeviceID, uid: String?) -> Bool? {
        guard let text = systemScript("output muted of (get volume settings)", target: target, uid: uid) else { return nil }
        if text == "true" { return true }; if text == "false" { return false }; return nil
    }
    static func writeSystemVolume(_ desired: Double, target: AudioDeviceID, uid: String?) -> (Bool, String) {
        guard let before = systemVolume(target, uid: uid), isDefaultEndpoint(target, uid: uid) else { return (false, L("Không đọc được âm lượng hệ thống hoặc đầu ra đã đổi.", "Cannot read system volume or output changed.")) }
        let percent = Int((desired * 100).rounded())
        guard systemScript("set volume output volume \(percent)", target: target, uid: uid) != nil else { return (false, L("Lệnh âm lượng macOS không thành công hoặc đầu ra đã đổi.", "macOS volume command failed or output changed.")) }
        for delay in [0.08, 0.18, 0.35] {
            Thread.sleep(forTimeInterval: delay)
            guard isDefaultEndpoint(target, uid: uid) else { return (false, L("Đầu ra đã đổi trong khi chỉnh âm lượng.", "Output changed during volume adjustment.")) }
            if let actual = systemVolume(target, uid: uid), VolumeReadbackPolicy.confirmed(before: before, actual: actual, desired: desired) {
                return (true, L("Đã đọc lại \(Int((actual * 100).rounded()))% · osascript (đầu ra hiện tại)", "Read back \(Int((actual * 100).rounded()))% · osascript (current output)"))
            }
        }
        return (false, L("Chưa xác nhận lệnh osascript \(percent)%.", "osascript \(percent)% not confirmed."))
    }
    static func writable(_ id: AudioDeviceID, _ selector: AudioObjectPropertySelector, element: AudioObjectPropertyElement = kAudioObjectPropertyElementMain) -> Bool {
        var a = address(selector, element: element); var flag: DarwinBoolean = false
        return AudioObjectIsPropertySettable(id, &a, &flag) == 0 && flag.boolValue
    }
    static func volumeValue(_ id: AudioDeviceID, _ selector: AudioObjectPropertySelector, element: AudioObjectPropertyElement = kAudioObjectPropertyElementMain) -> Double? {
        var a = address(selector, element: element); var value: Float32 = 0; var size = UInt32(MemoryLayout<Float32>.size)
        guard AudioObjectGetPropertyData(id, &a, 0, nil, &size, &value) == 0, value.isFinite, value >= 0, value <= 1 else { return nil }
        return Double(value)
    }
    // HAL exposes volume on the main element for some devices, and on the
    // preferred stereo channels for others. Never switch the default output.
    static func channels(_ id: AudioDeviceID) -> [AudioObjectPropertyElement] {
        var a = address(kAudioDevicePropertyPreferredChannelsForStereo)
        var pair: [UInt32] = [0, 0]; var size = UInt32(MemoryLayout<UInt32>.size * 2)
        let status = pair.withUnsafeMutableBytes { buffer in
            AudioObjectGetPropertyData(id, &a, 0, nil, &size, buffer.baseAddress!)
        }
        let chosen = status == 0 && pair.allSatisfy { $0 > 0 } ? pair : [1, 2]
        return Array(Set(chosen)).sorted()
    }
    static func volumeRoutes(_ id: AudioDeviceID) -> [(AudioObjectPropertySelector, [AudioObjectPropertyElement])] {
        var routes: [(AudioObjectPropertySelector, [AudioObjectPropertyElement])] = []
        for selector in [kAudioHardwareServiceDeviceProperty_VirtualMainVolume, kAudioDevicePropertyVolumeScalar] {
            if writable(id, selector), volumeValue(id, selector) != nil { routes.append((selector, [kAudioObjectPropertyElementMain])) }
        }
        let stereo = channels(id).filter { volumeValue(id, kAudioDevicePropertyVolumeScalar, element: $0) != nil }
        if !stereo.isEmpty && stereo.allSatisfy({ writable(id, kAudioDevicePropertyVolumeScalar, element: $0) }) {
            routes.append((kAudioDevicePropertyVolumeScalar, stereo))
        }
        return routes
    }
    static func routeValue(_ id: AudioDeviceID, _ selector: AudioObjectPropertySelector, _ elements: [AudioObjectPropertyElement]) -> Double? {
        let values = elements.compactMap { volumeValue(id, selector, element: $0) }
        guard !values.isEmpty, values.count == elements.count else { return nil }
        return values.reduce(0, +) / Double(values.count)
    }
    static func readVolume(_ id: AudioDeviceID) -> Double? {
        for (selector, elements) in volumeRoutes(id) { if let value = routeValue(id, selector, elements) { return value } }
        for selector in [kAudioHardwareServiceDeviceProperty_VirtualMainVolume, kAudioDevicePropertyVolumeScalar] { if let v = volumeValue(id, selector) { return v } }
        return routeValue(id, kAudioDevicePropertyVolumeScalar, channels(id).filter { volumeValue(id, kAudioDevicePropertyVolumeScalar, element: $0) != nil })
    }
    static func muteValue(_ id: AudioDeviceID, element: AudioObjectPropertyElement = kAudioObjectPropertyElementMain) -> Bool? {
        var a = address(kAudioDevicePropertyMute, element: element); var value: UInt32 = 0; var size = UInt32(MemoryLayout<UInt32>.size)
        guard AudioObjectGetPropertyData(id, &a, 0, nil, &size, &value) == 0 else { return nil }
        return value != 0
    }
    static func snapshot() -> OutputSnapshot? { currentID().flatMap { snapshot(id: $0) } }
    static func systemSnapshot() -> OutputSnapshot? {
        guard let id = currentID(), let snap = snapshot(id: id, systemOnly: true), isDefaultEndpoint(id, uid: snap.uid) else { return nil }
        return snap
    }
    static func snapshot(id: AudioDeviceID, systemOnly: Bool = false) -> OutputSnapshot? {
        var aliveAddress = address(kAudioDevicePropertyDeviceIsAlive, scope: kAudioObjectPropertyScopeGlobal)
        var alive: UInt32 = 0; var aliveSize = UInt32(MemoryLayout<UInt32>.size)
        guard AudioObjectGetPropertyData(id, &aliveAddress, 0, nil, &aliveSize, &alive) == 0, alive == 1 else { return nil }
        var streams = address(kAudioDevicePropertyStreams); var streamSize: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(id, &streams, 0, nil, &streamSize) == 0, streamSize > 0 else { return nil }
        var a = address(kAudioObjectPropertyName, scope: kAudioObjectPropertyScopeGlobal)
        var name = L("Đầu ra macOS", "macOS output") as CFString; var size = UInt32(MemoryLayout<CFString>.size)
        _ = AudioObjectGetPropertyData(id, &a, 0, nil, &size, &name)
        var uidAddress = address(kAudioDevicePropertyDeviceUID, scope: kAudioObjectPropertyScopeGlobal)
        var uid = "" as CFString; var uidSize = UInt32(MemoryLayout<CFString>.size)
        _ = AudioObjectGetPropertyData(id, &uidAddress, 0, nil, &uidSize, &uid)
        var transportAddress = address(kAudioDevicePropertyTransportType, scope: kAudioObjectPropertyScopeGlobal)
        var transport: UInt32 = 0; var transportSize = UInt32(MemoryLayout<UInt32>.size)
        _ = AudioObjectGetPropertyData(id, &transportAddress, 0, nil, &transportSize, &transport)
        let bluetooth = transport == kAudioDeviceTransportTypeBluetooth || transport == kAudioDeviceTransportTypeBluetoothLE
        let routes = volumeRoutes(id)
        let builtIn = transport == kAudioDeviceTransportTypeBuiltIn
        let eligibleDefault = !(uid as String).isEmpty && isDefaultEndpoint(id, uid: uid as String)
        let defaultVolume = eligibleDefault ? systemVolume(id, uid: uid as String) : nil
        let defaultMute = eligibleDefault ? systemMute(id, uid: uid as String) : nil
        if systemOnly {
            // Bluetooth HAL gain is the primary readback; Standard Additions can
            // report a detached software volume when the route predates app launch.
            let actualVolume = bluetooth ? (readVolume(id) ?? defaultVolume) : defaultVolume
            return OutputSnapshot(id: id, name: name as String, uid: uid as String, bluetooth: bluetooth, builtIn: builtIn, volume: actualVolume, volumeWritable: defaultVolume != nil || (bluetooth && !routes.isEmpty), mute: defaultMute ?? muteValue(id), muteWritable: defaultMute != nil || writable(id, kAudioDevicePropertyMute))
        }
        let value = defaultVolume ?? readVolume(id)
        let mute = defaultMute ?? muteValue(id)
        return OutputSnapshot(id: id, name: name as String, uid: uid as String, bluetooth: bluetooth, builtIn: builtIn, volume: value, volumeWritable: defaultVolume != nil || !routes.isEmpty, mute: mute, muteWritable: defaultMute != nil || (mute != nil && writable(id, kAudioDevicePropertyMute)))
    }
    static func allOutputs() -> [OutputSnapshot] {
        var a = address(kAudioHardwarePropertyDevices, scope: kAudioObjectPropertyScopeGlobal)
        let system = AudioObjectID(kAudioObjectSystemObject); var size: UInt32 = 0
        guard AudioObjectGetPropertyDataSize(system, &a, 0, nil, &size) == 0, size > 0 else { return [] }
        var ids = [AudioDeviceID](repeating: 0, count: Int(size) / MemoryLayout<AudioDeviceID>.size)
        let result = ids.withUnsafeMutableBytes { buf -> OSStatus in
            guard let ptr = buf.baseAddress else { return -1 }
            return AudioObjectGetPropertyData(system, &a, 0, nil, &size, ptr)
        }
        guard result == 0 else { return [] }
        return ids.prefix(Int(size) / MemoryLayout<AudioDeviceID>.size).compactMap { snapshot(id: $0) }
    }
    static func isSameEndpoint(_ target: AudioDeviceID, uid: String?) -> Bool {
        if let uid = uid {
            var a = address(kAudioDevicePropertyDeviceUID, scope: kAudioObjectPropertyScopeGlobal)
            var actual = "" as CFString; var size = UInt32(MemoryLayout<CFString>.size)
            return !uid.isEmpty && AudioObjectGetPropertyData(target, &a, 0, nil, &size, &actual) == 0 && (actual as String) == uid
        }
        return currentID() == target
    }
    // Execute only on the captured UID, confirm actual HAL readback and log OSStatus.
    // Quantized Bluetooth volume can round to a nearby step, so tolerate 4 points.
    static func writeVolume(_ value: Double, target: AudioDeviceID, uid: String? = nil, preferHAL: Bool = false) -> (Bool, String) {
        guard value.isFinite, isSameEndpoint(target, uid: uid) else { return (false, L("Đầu ra đã đổi hoặc UID không hợp lệ.", "Output changed or invalid UID.")) }
        let desired = min(1, max(0, value)); var details: [String] = []
        if !preferHAL, isDefaultEndpoint(target, uid: uid) {
            let result = writeSystemVolume(desired, target: target, uid: uid)
            if result.0 { return result }
            details.append(result.1)
            // Never fall through after a route change during a system-volume operation.
            guard isDefaultEndpoint(target, uid: uid) else { return (false, L("Đầu ra mặc định đã đổi.", "Default output changed.")) }
        }
        for (selector, elements) in volumeRoutes(target) {
            guard isSameEndpoint(target, uid: uid), !preferHAL || isDefaultEndpoint(target, uid: uid) else { return (false, L("Đầu ra đã đổi.", "Output changed.")) }
            let previous = routeValue(target, selector, elements)
            let codes = elements.map { element -> OSStatus in
                guard isSameEndpoint(target, uid: uid), !preferHAL || isDefaultEndpoint(target, uid: uid) else { return -1 }
                var a = address(selector, element: element); var v = Float32(desired)
                return AudioObjectSetPropertyData(target, &a, 0, nil, UInt32(MemoryLayout<Float32>.size), &v)
            }
            let label = "\(String(format: "%08X", selector))/\(elements): \(codes)"
            details.append(label)
            // Apple HAL may apply property changes asynchronously. Check off the UI thread.
            for delay in [0.06, 0.12, 0.24, 0.40] {
                guard isSameEndpoint(target, uid: uid), !preferHAL || isDefaultEndpoint(target, uid: uid) else { return (false, L("Đầu ra đã đổi.", "Output changed.")) }
                if codes.contains(where: { $0 != 0 }) { break }
                Thread.sleep(forTimeInterval: delay)
                if let actual = routeValue(target, selector, elements), VolumeReadbackPolicy.confirmed(before: previous, actual: actual, desired: desired) {
                    return (true, L("Đã đọc lại \(Int((actual * 100).rounded()))% · \(label)", "Read back \(Int((actual * 100).rounded()))% · \(label)"))
                }
            }
        }
        if preferHAL, isDefaultEndpoint(target, uid: uid) {
            let fallback = writeSystemVolume(desired, target: target, uid: uid)
            if fallback.0 { return fallback }
            details.append(fallback.1)
        }
        return (false, L("Chưa xác nhận âm lượng \(Int((desired * 100).rounded()))% · ", "Volume \(Int((desired * 100).rounded()))% not confirmed · ") + (details.isEmpty ? L("không có thuộc tính ghi", "no writable property") : details.joined(separator: " | ")))
    }
    static func setVolume(_ value: Double, target: AudioDeviceID, uid: String? = nil) -> Bool {
        writeVolume(value, target: target, uid: uid).0
    }
    static func setMute(_ value: Bool, target: AudioDeviceID, uid: String? = nil) -> Bool {
        guard isSameEndpoint(target, uid: uid) else { return false }
        if isDefaultEndpoint(target, uid: uid), systemMute(target, uid: uid) != nil {
            let script = value ? "set volume with output muted" : "set volume without output muted"
            if systemScript(script, target: target, uid: uid) != nil {
                Thread.sleep(forTimeInterval: 0.12)
                if systemMute(target, uid: uid) == value { return true }
            }
            guard isDefaultEndpoint(target, uid: uid) else { return false }
        }
        guard writable(target, kAudioDevicePropertyMute) else { return false }
        var a = address(kAudioDevicePropertyMute); var v: UInt32 = value ? 1 : 0
        return AudioObjectSetPropertyData(target, &a, 0, nil, UInt32(MemoryLayout<UInt32>.size), &v) == 0
    }
}
// System volume follows the default output, including Bluetooth.
// This is not a readback of proprietary firmware volume.
private enum EndpointSelection {
    static func choose(mac: Bool, speaker: ClassicSpeaker?, paired: [ClassicSpeaker], outputs: [OutputSnapshot], defaultID: AudioDeviceID?) -> OutputSnapshot? {
        if mac {
            guard let id = defaultID else { return nil }
            return outputs.first { $0.id == id && !$0.uid.isEmpty }
        }
        guard let speaker = speaker else { return nil }
        let eligible = outputs.filter { $0.bluetooth && !$0.uid.isEmpty }
        let exact = eligible.filter { AudioMatchPolicy.uidMatches($0.uid, mac: speaker.id) }
        if !exact.isEmpty { return exact.first { $0.id == defaultID } ?? (exact.count == 1 ? exact.first : nil) }
        let named = eligible.filter { AudioMatchPolicy.key($0.name) == AudioMatchPolicy.key(speaker.name) }
        guard named.count == 1, let candidate = named.first,
              AudioMatchPolicy.matches(speaker, outputs: eligible.map { BluetoothAudioOutput(name: $0.name, uid: $0.uid) }, paired: paired) else { return nil }
        return candidate
    }
}
// Uses the existing verified HAL path only for the selected speaker when it
// is the current Bluetooth audio endpoint. Nil means no command was sent.
private enum SpeakerAudioVolume {
    struct Result {
        let ok: Bool
        let message: String
        let level: UInt8?
        let initial: UInt8?
    }
    static func perform(_ request: DirectVolumeRequest, speaker: ClassicSpeaker, paired: [ClassicSpeaker]) -> Result? {
        guard let output = EndpointSelection.choose(mac: false, speaker: speaker, paired: paired,
              outputs: OutputControl.allOutputs(), defaultID: OutputControl.currentID()),
              output.bluetooth, !output.uid.isEmpty, let current = output.volume, current.isFinite,
              OutputControl.isSameEndpoint(output.id, uid: output.uid) else { return nil }
        let initial = DirectVolumeRequest.level(Int((min(1, max(0, current)) * 100).rounded()))
        let label = L("Đầu ra Bluetooth của loa qua macOS (không phải xác nhận RFCOMM).", "Speaker Bluetooth output via macOS (not RFCOMM confirmation).")
        if case .read = request { return Result(ok: true, message: label, level: initial, initial: initial) }
        guard output.volumeWritable else { return nil }
        guard let desired = request.desired(from: initial) else {
            return Result(ok: false, message: L("Chưa có mức trước khi tắt tiếng.", "No saved pre-mute level.") + " " + label, level: initial, initial: initial)
        }
        if desired == initial { return Result(ok: true, message: label, level: initial, initial: initial) }
        let write = OutputControl.writeVolume(Double(desired) / 31, target: output.id, uid: output.uid)
        guard let updated = OutputControl.snapshot(id: output.id), updated.id == output.id, updated.uid == output.uid,
              let actual = updated.volume, actual.isFinite else {
            return Result(ok: false, message: L("Đầu ra đã đổi hoặc mất phản hồi; chưa xác nhận.", "Output changed or readback unavailable; unconfirmed."), level: nil, initial: initial)
        }
        let level = DirectVolumeRequest.level(Int((min(1, max(0, actual)) * 100).rounded()))
        let matched = write.0 && level == desired
        return Result(ok: matched, message: (matched ? L("Đã đọc lại mức âm lượng đầu ra Bluetooth.", "Bluetooth output volume read back.") : L("Mức âm lượng chưa khớp.", "Volume target not confirmed.")) + " " + write.1 + " " + label, level: level, initial: initial)
    }
}
protocol VolumeBarControl: AnyObject {
    var volume: Double { get }
    var busy: Bool { get }
    var canVolume: Bool { get }
    var canMute: Bool { get }
    var muted: Bool { get }
    var percent: String { get }
    var endpointName: String { get }
    var message: String { get }
    func toggleMute()
    func changeVolume(_ value: Double)
    func editing(_ value: Bool)
}
final class EndpointVolumeController: ObservableObject, VolumeBarControl {
    private let mac: Bool
    private let queue = DispatchQueue(label: "local.ueboom.endpoint.volume", qos: .userInitiated)
    private var target: ClassicSpeaker?
    private var paired: [ClassicSpeaker] = []
    private var generation = UUID()
    private var refreshInProgress = false
    private var volumeRevision = UUID()
    private var dragging = false
    private var draftDeadline = Date.distantPast
    private var pending: DispatchWorkItem?
    private var feedback: DispatchWorkItem?
    private var restored: [String: Double] = [:]
    @Published private var output: OutputSnapshot?
    @Published private(set) var busy = false
    @Published private(set) var volume: Double = 0
    @Published private(set) var boundary: String?
    @Published private(set) var message = L("Chưa có dữ liệu âm lượng.", "No volume data yet.")
    var report: ((String) -> Void)?
    var onBluetoothVolumeWrite: ((AudioDeviceID, String, String, Double) -> Void)?
    private var logPrefix: String { mac ? L("Âm lượng Mac", "Mac volume") : L("Âm lượng loa", "Speaker volume") }
    init(mac: Bool) {
        self.mac = mac
        if captureMode {
            output = OutputSnapshot(id: 0, name: "Sample output", uid: "sample", bluetooth: true, builtIn: false, volume: 0.52, volumeWritable: true, mute: false, muteWritable: true)
            volume = 0.52
        }
    }
    var available: Bool { !busy && !dragging && pending == nil }
    var hasOutput: Bool { output != nil }
    var canVolume: Bool { output?.volumeWritable == true && output?.volume != nil }
    var canMute: Bool { output?.muteWritable == true || canVolume }
    var muted: Bool { output?.mute == true || output?.volume == 0 }
    var percent: String { output?.volume == nil ? "—" : "\(Int((volume * 100).rounded()))%" }
    var endpointName: String { output?.name ?? (mac ? L("Đầu ra hiện tại của Mac", "Current Mac output") : L("Chưa kết nối loa", "Speaker not connected")) }
    private static func selectedOutput(mac: Bool, speaker: ClassicSpeaker?, paired: [ClassicSpeaker]) -> OutputSnapshot? {
        if mac { return OutputControl.systemSnapshot() }
        return EndpointSelection.choose(mac: false, speaker: speaker, paired: paired, outputs: OutputControl.allOutputs(), defaultID: OutputControl.currentID())
    }
    func configure(_ speaker: ClassicSpeaker?, paired: [ClassicSpeaker]) {
        guard !mac else { return }
        if target?.id != speaker?.id {
            generation = UUID(); pending?.cancel(); pending = nil; feedback?.cancel(); boundary = nil; dragging = false; output = nil; volume = 0; busy = false; refreshInProgress = false
        }
        target = speaker; self.paired = paired
    }
    private func apply(_ snap: OutputSnapshot?) {
        if let old = output, let snap = snap, old.id == snap.id, old.uid == snap.uid, snap.volume == nil, old.volume != nil {
            // A transient system read failure is not a zero-volume report.
            return
        }
        if output?.id != snap?.id || output?.uid != snap?.uid {
            pending?.cancel(); pending = nil; dragging = false; volumeRevision = UUID()
        }
        if output != snap { output = snap }
        if !dragging && pending == nil { let value = snap?.volume ?? 0; if volume != value { volume = value } }
    }
    func refresh() {
        guard !refreshInProgress, available else { return }
        refreshInProgress = true
        let token = generation, revision = volumeRevision, isMac = mac, speaker = target, list = paired
        queue.async { [weak self] in
            let snap = Self.selectedOutput(mac: isMac, speaker: speaker, paired: list)
            DispatchQueue.main.async {
                guard let self = self, self.generation == token else { return }
                self.refreshInProgress = false
                if self.available && self.volumeRevision == revision { self.apply(snap) }
            }
        }
    }
    func editing(_ value: Bool) {
        if value { report?(L("\(logPrefix): nhận kéo thanh trượt", "\(logPrefix): slider drag received")) }
        dragging = value
        if !value, pending != nil { commitDraft() }
    }
    func changeVolume(_ value: Double) {
        guard canVolume, value.isFinite else { return }
        volumeRevision = UUID()
        volume = min(1, max(0, value)); pending?.cancel(); draftDeadline = Date().addingTimeInterval(8)
        let revision = volumeRevision
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.volumeRevision == revision else { return }
            self.commitDraft()
        }; pending = work
        if !dragging { DispatchQueue.main.asyncAfter(deadline: .now() + 0.12, execute: work) }
    }
    private func commitDraft() {
        guard !dragging, pending != nil else { return }
        pending?.cancel()
        if busy {
            if Date() < draftDeadline {
                let retry = DispatchWorkItem { [weak self] in self?.commitDraft() }
                pending = retry
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.12, execute: retry)
                return
            }
            pending = nil; volume = output?.volume ?? 0; return
        }
        pending = nil
        _ = execute(mac ? .macSet : .volumeSet, amount: Int((volume * 100).rounded()), completion: { _ in })
    }
    func step(_ up: Bool) {
        _ = execute(mac ? (up ? .macUp : .macDown) : (up ? .volumeUp : .volumeDown), amount: 5, completion: { _ in })
    }
    func toggleMute() {
        guard canMute, available else { return }
        _ = execute(mac ? (muted ? .macUnmute : .macMute) : (muted ? .unmute : .mute), amount: 0, completion: { _ in })
    }
    private func flash(_ text: String) {
        feedback?.cancel(); boundary = text
        let work = DispatchWorkItem { [weak self] in self?.boundary = nil }; feedback = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.65, execute: work)
    }
    @discardableResult
    func execute(_ action: TimerAction, amount: Int, completion: @escaping (String) -> Void) -> Bool {
        guard available, action.isVolume, action.isMacVolume == mac else { report?(L("\(logPrefix): bỏ qua vì đang xử lý hoặc sai đích", "\(logPrefix): busy or wrong target; skipped")); return false }
        report?(L("\(logPrefix): nhận \(action.rawValue) · \(amount)%", "\(logPrefix): received \(action.displayName) · \(amount)%"))
        busy = true; volumeRevision = UUID()
        let token = generation, revision = volumeRevision, isMac = mac, speaker = target, list = paired, restore = restored
        queue.async { [weak self] in
            let snap = Self.selectedOutput(mac: isMac, speaker: speaker, paired: list)
            var result = L("Không tìm thấy đầu ra phù hợp hoặc chưa hỗ trợ âm lượng.", "No suitable output or volume control unavailable."); var limit: String?; var save: Double?; var bluetoothIntent: Double?
            if let actual = snap {
                var ok = false
                if let value = actual.volume, let desired = SchedulePolicy.desiredVolume(action, current: value, amount: amount) {
                    if [.volumeUp, .macUp].contains(action), value >= 0.999 { limit = L("Đã tối đa", "Maximum"); result = L("Đã đạt âm lượng tối đa.", "Maximum volume reached.") }
                    else if [.volumeDown, .macDown].contains(action), value <= 0.001 { limit = L("Đã tối thiểu", "Minimum"); result = L("Đã đạt âm lượng tối thiểu.", "Minimum volume reached.") }
                    else {
                        let write = isMac && !actual.bluetooth ? OutputControl.writeSystemVolume(desired, target: actual.id, uid: actual.uid) : OutputControl.writeVolume(desired, target: actual.id, uid: actual.uid, preferHAL: isMac && actual.bluetooth)
                        ok = write.0; result = write.1
                        if isMac && actual.bluetooth && OutputControl.isDefaultEndpoint(actual.id, uid: actual.uid) { bluetoothIntent = desired }
                    }
                } else if action.isMute || action.isUnmute {
                    if action.isMute, let v = actual.volume, v > 0 { save = v }
                    if isMac {
                        let script = action.isMute ? "set volume with output muted" : "set volume without output muted"
                        if actual.muteWritable, OutputControl.systemScript(script, target: actual.id, uid: actual.uid) != nil {
                            Thread.sleep(forTimeInterval: 0.12)
                            ok = OutputControl.systemMute(actual.id, uid: actual.uid) == action.isMute
                        }
                    } else if actual.muteWritable { ok = OutputControl.setMute(action.isMute, target: actual.id, uid: actual.uid) }
                    if (!ok || (action.isUnmute && actual.volume == 0)), actual.volumeWritable, let v = actual.volume {
                        func writeLevel(_ desired: Double) -> Bool {
                            isMac ? OutputControl.writeSystemVolume(desired, target: actual.id, uid: actual.uid).0 : OutputControl.setVolume(desired, target: actual.id, uid: actual.uid)
                        }
                        if action.isMute { ok = writeLevel(0) }
                        else if v > 0 { ok = isMac ? OutputControl.systemMute(actual.id, uid: actual.uid) == false : true }
                        else if let old = restore[actual.uid] { ok = writeLevel(old) }
                        else { result = L("Chưa có mức âm lượng trước khi tắt tiếng; chỉnh thanh âm lượng để bật lại.", "No saved pre-mute volume; move the slider to unmute.") }
                    }
                }
                if ok { result = L("Đã xử lý âm lượng macOS · \(actual.name). ", "Adjusted macOS volume · \(actual.name). ") + ((result.hasPrefix("Đã đọc lại") || result.hasPrefix("Read back")) ? result : "") }
            }
            let updated = Self.selectedOutput(mac: isMac, speaker: speaker, paired: list)
            DispatchQueue.main.async {
                guard let self = self else { return }
                guard self.generation == token else { completion(L("Đã đổi loa trong khi xử lý; không cập nhật giao diện loa mới.", "Speaker changed during operation; not updating the new speaker UI.")); return }
                let latest = self.volumeRevision == revision
                self.busy = false; self.apply(updated); self.message = result
                self.report?("\(self.logPrefix): \(result)")
                if latest, let desired = bluetoothIntent, let original = snap,
                   updated?.id == original.id, updated?.uid == original.uid,
                   OutputControl.isDefaultEndpoint(original.id, uid: original.uid) {
                    self.onBluetoothVolumeWrite?(original.id, original.uid, original.name, desired)
                }
                if let save = save, let uid = snap?.uid, (result.hasPrefix("Đã xử lý") || result.hasPrefix("Adjusted macOS volume")) { self.restored[uid] = save }
                if let limit = limit { self.flash(limit) }
                completion(result)
            }
        }
        return true
    }
}

final class DirectSpeakerVolumeController: ObservableObject, VolumeBarControl {
    private weak var model: Controller?
    private var target = ""
    private var generation = UUID()
    private var nextPoll = Date.distantPast
    private var dragging = false
    private var draftDeadline = Date.distantPast
    private var draftDue = Date.distantPast
    private var draft: UInt8?
    private var draftRouteGuard: (() -> Bool)?
    private var draftRevision = UUID()
    private var lastInput = Date.distantPast
    private var disconnectedSince: Date?
    private var pending: DispatchWorkItem?
    private var feedback: DispatchWorkItem?
    private var saved: [String: UInt8] = [:]
    @Published private var level: UInt8?
    @Published private(set) var busy = false
    @Published private(set) var volume: Double = 0
    @Published private(set) var boundary: String?
    @Published private(set) var message = L("Chờ kết nối loa để đọc âm lượng.", "Connect the speaker to read volume.")
    var report: ((String) -> Void)?
    init() { if captureMode && !captureDisconnected { level = 16; volume = 16.0 / 31.0 } }
    var available: Bool { !busy && !dragging && draft == nil && model?.directVolumeReady == true }
    var hasOutput: Bool { model?.directVolumeReady == true }
    var canVolume: Bool { level != nil && (captureMode || (model?.ready == true && (model?.confirmedConnected == true || (disconnectedSince.map { Date().timeIntervalSince($0) < 5 } ?? false)))) }
    var canMute: Bool { canVolume }
    var muted: Bool { level != nil && volume == 0 }
    var percent: String { level == nil ? "—" : "\(Int((volume * 100).rounded()))%" }
    var endpointName: String { model?.activeClassic?.name ?? "BOOM Bluetooth" }
    func configure(_ model: Controller) {
        self.model = model
        if target != model.classicSelected {
            target = model.classicSelected; generation = UUID(); clearDraft(); disconnectedSince = nil
            feedback?.cancel(); boundary = nil; level = nil; volume = 0; busy = false; dragging = false
            nextPoll = .distantPast
        }
        if model.confirmedConnected {
            disconnectedSince = nil
        } else {
            if disconnectedSince == nil { disconnectedSince = Date() }
            // A transient Classic/HAL snapshot must not discard an active user gesture.
            if !model.ready || (!busy && draft == nil && (disconnectedSince.map { Date().timeIntervalSince($0) >= 5 } ?? false)) {
                if draft != nil { clearDraft() }
                dragging = false
                if level != nil { level = nil }
                if volume != 0 { volume = 0 }
                nextPoll = .distantPast
            }
        }
    }
    func refresh(allowPassiveRead: Bool = true) {
        // A slider can lose its end-edit callback when SwiftUI refreshes the view.
        // The latest explicit intent is independent of that callback and of polling.
        if dragging && Date().timeIntervalSince(lastInput) >= 1 { dragging = false }
        if draft != nil { commitDraft(); return }
        guard allowPassiveRead, available, Date() >= nextPoll, model?.powerTransition == nil else { return }
        _ = submit(.read, completion: { _ in })
    }
    func editing(_ value: Bool) {
        dragging = value
        lastInput = Date()
        if value {
            report?(L("Âm lượng loa: bắt đầu kéo thanh trượt.", "Speaker volume: slider drag started."))
        } else if draft != nil {
            draftDue = Date()
            commitDraft()
        }
    }
    private func clearDraft() {
        pending?.cancel(); pending = nil; draft = nil; draftRouteGuard = nil; draftRevision = UUID()
    }
    private func scheduleDraft(after delay: Double) {
        pending?.cancel()
        let revision = draftRevision
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.draftRevision == revision else { return }
            self.commitDraft()
        }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }
    private func queueLevel(_ value: UInt8, routeGuard: (() -> Bool)? = nil) {
        draftRevision = UUID()
        draftRouteGuard = routeGuard
        draft = value
        volume = Double(value) / 31
        lastInput = Date()
        draftDue = lastInput.addingTimeInterval(0.045)
        draftDeadline = lastInput.addingTimeInterval(12)
        report?(L("Âm lượng loa: đã nhận yêu cầu \(value)/31.", "Speaker volume: queued target \(value)/31."))
        scheduleDraft(after: 0.045)
    }
    func changeVolume(_ value: Double) {
        guard canVolume, value.isFinite else { return }
        let targetLevel = UInt8((min(1, max(0, value)) * 31).rounded())
        if draft == targetLevel { return }
        queueLevel(targetLevel)
    }
    // A Mac volume adjustment may require a direct firmware write if Bluetooth
    // absolute-volume forwarding is stale. Only the selected, matching default
    // BOOM can receive this intent; never change a different speaker.
    func syncFromMac(_ value: Double, routeGuard: @escaping () -> Bool) {
        guard value.isFinite, model?.ready == true, routeGuard(), !dragging else { return }
        let requested = UInt8((min(1, max(0, value)) * 31).rounded())
        // Existing direct writes read hardware first and no-op at the target.
        queueLevel(requested, routeGuard: routeGuard)
    }
    private func commitDraft() {
        guard let requested = draft else { return }
        if let check = draftRouteGuard, !check() {
            clearDraft(); volume = Double(level ?? 0) / 31
            return
        }
        guard Date() >= draftDue else { return }
        if Date() >= draftDeadline {
            clearDraft(); dragging = false
            volume = Double(level ?? 0) / 31
            message = L("Hết thời gian chờ gửi âm lượng; chưa xác nhận.", "Volume request expired before sending; unconfirmed.")
            report?(message); nextPoll = .distantPast
            return
        }
        if busy, model?.retargetDirectVolume(requested) == true {
            clearDraft()
            return
        }
        guard !busy, model?.directVolumeReady == true else {
            scheduleDraft(after: 0.045)
            return
        }
        let routeCheck = draftRouteGuard
        clearDraft()
        // A real user write must not be rejected by the idle/dragging poll gate.
        let accepted = submit(.set(DirectVolumeRequest.percent(requested)), userIntent: true, completion: { _ in })
        if !accepted {
            draft = requested; draftRouteGuard = routeCheck; draftDue = Date()
            scheduleDraft(after: 0.25)
        }
    }
    func step(_ up: Bool) {
        guard canVolume else { return }
        let base = Int((volume * 31).rounded())
        let wanted = min(31, max(0, base + (up ? 1 : -1)))
        if base == wanted { flash(up ? L("Đã tối đa", "Maximum") : L("Đã tối thiểu", "Minimum")); return }
        queueLevel(UInt8(wanted))
    }
    func toggleMute() {
        guard canMute else { return }
        let current = UInt8((volume * 31).rounded())
        if current > 0 {
            saved[target] = current
            queueLevel(0)
        } else if let previous = saved[target] {
            queueLevel(previous)
        } else {
            message = L("Chưa có mức trước khi tắt tiếng; chỉnh thanh âm lượng để bật lại.", "No saved level; move the slider to unmute.")
            report?(message)
        }
    }
    private func flash(_ text: String) {
        feedback?.cancel(); boundary = text
        let work = DispatchWorkItem { [weak self] in self?.boundary = nil }; feedback = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.65, execute: work)
    }
    @discardableResult
    func execute(_ action: TimerAction, amount: Int, completion: @escaping (String) -> Void) -> Bool {
        switch action {
        case .volumeUp: return submit(.step(DirectVolumeRequest.delta(amount)), completion: completion)
        case .volumeDown: return submit(.step(-DirectVolumeRequest.delta(amount)), completion: completion)
        case .volumeSet: return submit(.set(amount), completion: completion)
        case .mute: return submit(.mute, completion: completion)
        case .unmute: return submit(.unmute(saved[target]), completion: completion)
        default: return false
        }
    }
    @discardableResult
    private func submit(_ request: DirectVolumeRequest, userIntent: Bool = false, completion: @escaping (String) -> Void) -> Bool {
        guard let model = model, !busy, model.directVolumeReady,
              userIntent || available else { return false }
        let token = generation, id = target
        busy = true
        let accepted = model.runDirectVolume(request) { [weak self] ok, result, value, initial in
            guard let self = self else { return }
            guard self.generation == token, self.target == id else { completion(L("Đã đổi loa.", "Speaker changed.")); return }
            self.busy = false
            if let value = value, self.level != value { self.level = value }
            if self.draft == nil, let last = self.level {
                let actual = Double(last) / 31; if self.volume != actual { self.volume = actual }
            }
            self.nextPoll = Date().addingTimeInterval(ok ? 5 : 8)
            if ok, case .mute = request, let initial = initial, initial > 0 { self.saved[id] = initial }
            if ok, case .step(let n) = request, let initial = initial {
                if n > 0 && initial == 31 { self.flash(L("Đã tối đa", "Maximum")) }
                if n < 0 && initial == 0 { self.flash(L("Đã tối thiểu", "Minimum")) }
            }
            let detail = value.map { " · \($0)/31 (\(DirectVolumeRequest.percent($0))%)" } ?? (self.level == nil ? L(" · chưa có mức xác nhận", " · no confirmed level") : L(" · giữ mức xác nhận gần nhất, chưa cập nhật được", " · retaining last confirmed level; refresh failed"))
            let updatedMessage = result + detail
            if self.message != updatedMessage { self.message = updatedMessage }
            self.report?(L("Âm lượng loa: ", "Speaker volume: ") + self.message)
            completion(self.message)
            if self.draft != nil { self.scheduleDraft(after: 0.08) }
        }
        if !accepted { busy = false; return false }
        return true
    }
}

private enum MediaCommandPolicy {
    static func command(_ code: Int) -> String? {
        switch code {
        case 16: return "toggle-play-pause"
        case 17: return "next-track"
        case 18: return "previous-track"
        case 19: return "pause"
        case 20: return "play"
        default: return nil
        }
    }
}
struct NowPlayingSnapshot: Equatable {
    let title: String, artist: String, bundle: String, identity: String
    let duration: Double?, elapsed: Double?, playing: Bool?, rate: Double
    let received: Double
    static func decode(_ data: Data, wall: Double = Date().timeIntervalSince1970, uptime: Double = ProcessInfo.processInfo.systemUptime) throws -> Self? {
        let obj = try JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
        if obj is NSNull { return nil }
        guard let d = obj as? [String: Any] else { throw CocoaError(.fileReadCorruptFile) }
        func text(_ key: String) -> String { (d[key] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        func num(_ key: String) -> Double? { guard let n = d[key] as? NSNumber, n.doubleValue.isFinite else { return nil }; return n.doubleValue }
        let title = text("title"), artist = text("artist"), bundle = text("bundleIdentifier")
        guard !title.isEmpty else { return nil }
        let playing = d["playing"] as? Bool
        let rate = playing == true ? max(0, min(16, num("playbackRate") ?? 1)) : 0
        let duration = (num("durationMicros").map { $0 / 1_000_000 } ?? num("duration")).flatMap { $0 > 0 && $0 < 31_536_000 ? $0 : nil }
        var elapsed = num("elapsedTimeNowMicros").map { $0 / 1_000_000 } ?? num("elapsedTimeNow")
        if elapsed == nil {
            elapsed = num("elapsedTimeMicros").map { $0 / 1_000_000 } ?? num("elapsedTime")
            if let t = num("timestampEpochMicros"), let e = elapsed, rate > 0 { elapsed = e + max(0, wall - t / 1_000_000) * rate }
        }
        if let e = elapsed { elapsed = max(0, min(duration ?? 31_536_000, e)) }
        let identity = [bundle, text("uniqueIdentifier"), text("contentItemIdentifier"), title, artist, text("album")].joined(separator: "\u{1F}")
        return Self(title: title, artist: artist, bundle: bundle, identity: identity, duration: duration, elapsed: elapsed, playing: playing, rate: rate, received: uptime)
    }
    func position(at uptime: Double = ProcessInfo.processInfo.systemUptime) -> Double? {
        guard let elapsed = elapsed else { return nil }
        return max(0, min(duration ?? 31_536_000, elapsed + max(0, uptime - received) * rate))
    }
    static func clock(_ seconds: Double?) -> String {
        guard let s = seconds, s.isFinite, s >= 0, s <= 31_536_000 else { return "--:--" }
        let n = Int(s)
        return n >= 3600 ? String(format: "%d:%02d:%02d", n/3600, n/60%60, n%60) : String(format: "%d:%02d", n/60, n%60)
    }
}
final class SystemMediaController: ObservableObject {
    @Published private(set) var nowPlaying: NowPlayingSnapshot?
    @Published private(set) var nowPlayingStatus = L("Chưa có nội dung đang phát", "Nothing playing")
    @Published private(set) var seekDraft: Double?
    init() {
        if captureMode && !captureDisconnected {
            nowPlaying = NowPlayingSnapshot(title: "Sample Track", artist: "Demo Artist", bundle: "example.demo", identity: "sample", duration: 240, elapsed: 83, playing: true, rate: 0, received: ProcessInfo.processInfo.systemUptime)
            helperStatus = L("Media: dữ liệu minh họa", "Media: sample data")
        }
    }
    private var seekIdentity: String?
    private var seekDragging = false
    private var seekWork: DispatchWorkItem?
    private var seekRevision = UUID()
    private var seekInFlight = false
    private var seekNeedsCommit = false
    private var metadataPending = false
    private var metadataEpoch = 0
    private var metadataFailures = 0
    var canSeek: Bool { nowPlaying?.duration != nil && nowPlaying?.elapsed != nil && !(nowPlaying?.bundle.isEmpty ?? true) && (mediaPending == 0 || seekInFlight) }

    @Published private(set) var helperStatus = L("Media: đang kiểm tra bộ điều khiển", "Media: checking controller")
    var report: ((String) -> Void)?
    private let mediaQueue = DispatchQueue(label: "local.ueboom.control.media-command", qos: .userInitiated)
    private var mediaPending = 0
    private var helperURL: URL? {
        guard let root = Bundle.main.resourceURL else { return nil }
        #if arch(arm64)
        let major = ProcessInfo.processInfo.operatingSystemVersion.majorVersion
        guard major >= 15 else { return nil }
        let folder = major >= 26 ? "MediaControl26" : "MediaControl"
        let preferred = root.appendingPathComponent(folder + "/bin/media-control")
        let binary = FileManager.default.isExecutableFile(atPath: preferred.path) ? preferred : root.appendingPathComponent("MediaControl/bin/media-control")
        #else
        let binary = root.appendingPathComponent("MediaControl/bin/media-control")
        #endif
        return FileManager.default.isExecutableFile(atPath: binary.path) ? binary : nil
    }
    func checkHelper() {
        let status = helperURL != nil ? L("Media: media-control 0.9.1 · không cần Trợ năng", "Media: media-control 0.9.1 · no Accessibility permission needed") : L("Media: chưa có bộ điều khiển tương thích (Apple Silicon macOS 15+).", "Media: compatible helper unavailable (Apple Silicon, macOS 15+).")
        if helperStatus != status { helperStatus = status }
    }
    private static func queryNowPlaying(_ binary: URL) throws -> NowPlayingSnapshot? {
        let process = Process(); process.executableURL = binary
        process.arguments = ["get", "--micros", "--no-artwork"]
        let done = DispatchSemaphore(value: 0)
        process.terminationHandler = { _ in done.signal() }
        let path = FileManager.default.temporaryDirectory.appendingPathComponent("ue-now-" + UUID().uuidString)
        guard FileManager.default.createFile(atPath: path.path, contents: nil), let handle = try? FileHandle(forWritingTo: path) else { throw CocoaError(.fileWriteUnknown) }
        defer { try? handle.close(); try? FileManager.default.removeItem(at: path) }
        process.standardOutput = handle; process.standardError = FileHandle.nullDevice
        try process.run()
        guard done.wait(timeout: .now() + 5) == .success else { if process.isRunning { process.terminate() }; throw CocoaError(.fileReadUnknown) }
        guard process.terminationStatus == 0 else { throw NSError(domain: "MediaControl", code: Int(process.terminationStatus)) }
        let data = try Data(contentsOf: path)
        return try NowPlayingSnapshot.decode(data)
    }
    func refreshNowPlaying() {
        guard !metadataPending, mediaPending == 0 else { return }
        guard let binary = helperURL else { nowPlaying = nil; nowPlayingStatus = L("Chưa có bộ điều khiển media", "Media helper unavailable"); return }
        metadataPending = true
        let epoch = metadataEpoch
        mediaQueue.async { [weak self] in
            let result = Result { try Self.queryNowPlaying(binary) }
            DispatchQueue.main.async {
                guard let self = self else { return }; self.metadataPending = false
                guard self.metadataEpoch == epoch else { self.refreshNowPlaying(); return }
                switch result {
                case .success(let snapshot):
                    self.metadataFailures = 0
                    if snapshot?.identity != self.nowPlaying?.identity { self.cancelSeek() }
                    self.nowPlaying = snapshot
                    self.nowPlayingStatus = snapshot == nil ? L("Chưa có nội dung đang phát", "Nothing playing") : ""
                case .failure(let error):
                    self.metadataFailures += 1
                    if self.metadataFailures == 1 { self.report?("Now Playing: \(error.localizedDescription)") }
                    if self.metadataFailures >= 2 { self.cancelSeek(); self.nowPlaying = nil; self.nowPlayingStatus = L("Không đọc được thông tin trình phát", "Unable to read playback information") }
                }
            }
        }
    }
    private func cancelSeek() {
        seekWork?.cancel(); seekWork = nil; seekDraft = nil; seekIdentity = nil
        seekDragging = false; seekNeedsCommit = false; seekRevision = UUID()
    }
    func editSeek(_ editing: Bool) {
        seekDragging = editing
        if editing { seekWork?.cancel() }
        else if seekNeedsCommit { commitSeek() }
    }
    func changeSeek(_ value: Double) {
        guard canSeek, value.isFinite, let track = nowPlaying, let duration = track.duration else { return }
        seekIdentity = track.identity
        seekDraft = min(duration, max(0, value))
        seekRevision = UUID(); seekNeedsCommit = true; seekWork?.cancel()
        let revision = seekRevision
        // Debounce even if the platform loses the end-edit event.
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.seekRevision == revision else { return }
            self.commitSeek()
        }
        seekWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + (seekDragging ? 0.65 : 0.12), execute: work)
    }
    func seekBy(_ delta: Double) {
        guard let position = seekDraft ?? nowPlaying?.position() else { return }
        changeSeek(position + delta)
    }
    private func commitSeek() {
        guard seekNeedsCommit, !seekInFlight, canSeek, let binary = helperURL,
              let target = seekDraft, let identity = seekIdentity else { return }
        seekWork?.cancel(); seekWork = nil; seekNeedsCommit = false
        let revision = seekRevision
        seekInFlight = true; metadataEpoch += 1; mediaPending += 1
        mediaQueue.async { [weak self] in
            var result = L("Bỏ qua tua: bài hát hoặc ứng dụng đã thay đổi.", "Seek skipped: track or app changed.")
            var observed: NowPlayingSnapshot?
            if let current = try? Self.queryNowPlaying(binary), current.identity == identity, let duration = current.duration {
                let seconds = min(duration, max(0, target))
                let argument = String(Int(seconds.rounded()))
                result = Self.runMedia(binary, command: "seek", extra: [argument])
                // The media helper reports command delivery, not actual seek completion.
                // Read back the player position, allowing for playback while waiting.
                let sentAt = ProcessInfo.processInfo.systemUptime
                for delay in [0.12, 0.24, 0.45] {
                    Thread.sleep(forTimeInterval: delay)
                    guard let snapshot = try? Self.queryNowPlaying(binary) else { continue }
                    observed = snapshot
                    guard snapshot.identity == identity else { break }
                    if let actual = snapshot.position() {
                        let elapsed = max(0, ProcessInfo.processInfo.systemUptime - sentAt)
                        let expected = min(duration, seconds + elapsed * snapshot.rate)
                        if abs(actual - expected) <= 2.0 || abs(actual - seconds) <= 2.0 {
                            result = L("Đã xác nhận vị trí tua.", "Seek position confirmed.")
                            break
                        }
                    }
                }
            }
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.mediaPending -= 1; self.seekInFlight = false
                if let observed = observed {
                    if observed.identity != identity { self.cancelSeek() }
                    self.nowPlaying = observed
                }
                if self.seekRevision == revision && !self.seekNeedsCommit {
                    self.seekDraft = nil; self.seekIdentity = nil
                }
                self.message = result; self.report?(result)
                if self.seekNeedsCommit { self.commitSeek() }
                else { self.refreshNowPlaying() }
            }
        }
    }
    private static func runMedia(_ url: URL, command: String, extra: [String] = []) -> String {
        let process = Process()
        process.executableURL = url
        process.arguments = [command] + extra
        let done = DispatchSemaphore(value: 0)
        process.terminationHandler = { _ in done.signal() }
        let logURL = FileManager.default.temporaryDirectory.appendingPathComponent("ue-media-" + UUID().uuidString)
        guard FileManager.default.createFile(atPath: logURL.path, contents: nil), let handle = try? FileHandle(forWritingTo: logURL) else { return L("Không tạo được nhật ký media.", "Cannot create media log.") }
        defer { try? handle.close(); try? FileManager.default.removeItem(at: logURL) }
        process.standardOutput = handle
        process.standardError = handle
        do { try process.run() } catch { return L("Không chạy được media-control: \(error.localizedDescription)", "Cannot launch media-control: \(error.localizedDescription)") }
        guard done.wait(timeout: .now() + 8) == .success else {
            if process.isRunning { process.terminate() }
            return L("Media-control quá thời gian; không gửi lại tự động.", "media-control timed out; no automatic retry.")
        }
        let data = (try? Data(contentsOf: logURL, options: .mappedIfSafe)) ?? Data()
        let detail = String(decoding: data.prefix(800), as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        if process.terminationStatus != 0 { return L("Media-control lỗi \(process.terminationStatus)", "media-control error \(process.terminationStatus)") + (detail.isEmpty ? "" : ": " + detail) }
        return L("Đã gửi \(command) qua media-control; chưa xác nhận trình phát thực thi.", "Sent \(command) via media-control; player execution unconfirmed.")
    }

    @Published private var output: OutputSnapshot?
    @Published private(set) var volume: Double = 0
    @Published private(set) var message = L("Media: điều khiển phiên phát của macOS; âm lượng: đầu ra hiện tại.", "Media: macOS playback session; volume: current output.")
    private let queue = DispatchQueue(label: "local.ueboom.control.audio", qos: .userInitiated)
    private var refreshing = false
    private var dragging = false
    private var writePending = false
    private var mutePending = false
    private var writeToken = UUID()
    private var pendingVolume: DispatchWorkItem?
    private var restoreVolume: [AudioDeviceID: Double] = [:]
    var outputName: String { output.map { L("Âm lượng · ", "Volume · ") + $0.name } ?? L("Âm lượng · chưa có đầu ra", "Volume · no output") }
    var scheduleAvailable: Bool { !writePending && !mutePending && !dragging && !refreshing && mediaPending == 0 && helperURL != nil }
    var canVolume: Bool { !mutePending && output?.volumeWritable == true && output?.volume != nil }
    var muted: Bool { output?.mute == true || output?.volume == 0 }
    var canMute: Bool { !mutePending && !writePending && !dragging && (output?.muteWritable == true || canVolume) }
    private func apply(_ snap: OutputSnapshot?) {
        let changed = output?.id != snap?.id
        if changed { pendingVolume?.cancel(); writeToken = UUID(); writePending = false; mutePending = false; dragging = false }
        if output != snap { output = snap }
        if changed || (!dragging && !writePending) { let v = snap?.volume ?? 0; if volume != v { volume = v } }
    }
    func refresh() {
        guard !refreshing, !writePending else { return }
        refreshing = true
        queue.async { [weak self] in
            let snap = OutputControl.snapshot()
            DispatchQueue.main.async { guard let self = self else { return }; self.refreshing = false; if !self.writePending { self.apply(snap) } }
        }
    }
    func editing(_ editing: Bool) { dragging = editing; if !editing && writePending { enqueueVolume(immediate: true) } }
    func changeVolume(_ value: Double) {
        guard canVolume else { return }
        volume = min(1, max(0, value)); enqueueVolume(immediate: false)
    }
    private func enqueueVolume(immediate: Bool) {
        guard let id = output?.id else { return }
        pendingVolume?.cancel(); let token = UUID(); writeToken = token; writePending = true
        let desired = volume
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.writeToken == token else { return }
            self.queue.async {
                let ok = OutputControl.setVolume(desired, target: id)
                let snap = OutputControl.snapshot()
                DispatchQueue.main.async {
                    guard self.writeToken == token else { return }; self.writePending = false
                    if !ok { self.dragging = false; self.message = L("Không chỉnh được âm lượng: đầu ra đã đổi hoặc không hỗ trợ.", "Cannot adjust volume: output changed or unsupported.") }
                    self.apply(snap)
                }
            }
        }
        pendingVolume = work
        DispatchQueue.main.asyncAfter(deadline: .now() + (immediate ? 0 : 0.10), execute: work)
    }
    func toggleMute() {
        guard let snap = output, canMute, !writePending, !dragging else { return }
        let target = snap.id; let isMuted = muted
        let native = snap.muteWritable && (snap.mute == true || (snap.volume ?? 1) > 0 || !canVolume)
        if !isMuted, let v = snap.volume, v > 0 { restoreVolume[target] = v }
        let restore = restoreVolume[target] ?? 0.25
        let token = UUID(); writeToken = token; writePending = true; mutePending = true
        queue.async { [weak self] in
            let ok = native ? OutputControl.setMute(!isMuted, target: target) : OutputControl.setVolume(isMuted ? restore : 0, target: target)
            let updated = OutputControl.snapshot()
            DispatchQueue.main.async {
                guard let self = self, self.writeToken == token else { return }; self.writePending = false; self.mutePending = false
                if !ok { self.message = L("Đầu ra hiện tại không hỗ trợ thao tác tắt tiếng hoặc đã đổi.", "Current output does not support mute or changed.") }
                self.apply(updated)
            }
        }
    }
    @discardableResult
    func executeScheduled(_ job: ScheduledJob, speaker: ClassicSpeaker, paired: [ClassicSpeaker], completion: @escaping (String) -> Void) -> Bool {
        guard scheduleAvailable else { return false }
        writePending = true; mutePending = true
        let token = UUID(); writeToken = token
        let restored = output.flatMap { restoreVolume[$0.id] } ?? 0.25
        queue.async { [weak self] in
            let snap = OutputControl.snapshot()
            guard let actual = snap, actual.bluetooth,
                  AudioMatchPolicy.matches(speaker, outputs: [BluetoothAudioOutput(name: actual.name, uid: actual.uid)], paired: paired) else {
                DispatchQueue.main.async { guard let self = self, self.writeToken == token else { return }; self.writePending = false; self.mutePending = false; self.apply(snap); completion(L("Bỏ qua: loa đã chọn không phải đầu ra Bluetooth mặc định.", "Skipped: selected speaker is not the default Bluetooth output.")) }
                return
            }
            if let code = job.action.mediaCommandCode {
                DispatchQueue.main.async {
                    guard let self = self, self.writeToken == token else { return }
                    self.writePending = false; self.mutePending = false
                    guard OutputControl.isDefaultEndpoint(actual.id, uid: actual.uid) else { completion(L("Bỏ qua: đầu ra đã đổi.", "Skipped: output changed.")); return }
                    if !self.send(code, completion: completion) { completion(L("Không gửi được lệnh phát nhạc: bộ điều khiển chưa sẵn sàng.", "Cannot send playback command: controller unavailable.")) }
                }
                return
            }
            var ok = false
            if let v = actual.volume, let desired = SchedulePolicy.desiredVolume(job.action, current: v, amount: job.amount) {
                ok = OutputControl.setVolume(desired, target: actual.id)
            } else if job.action == .mute || job.action == .unmute {
                let desired = job.action == .mute
                if actual.muteWritable { ok = OutputControl.setMute(desired, target: actual.id) }
                else if actual.volumeWritable { ok = OutputControl.setVolume(desired ? 0 : ((actual.volume ?? 0) > 0 ? (actual.volume ?? restored) : restored), target: actual.id) }
            }
            let updated = OutputControl.snapshot()
            let success = ok
            DispatchQueue.main.async {
                guard let self = self, self.writeToken == token else { return }
                self.writePending = false; self.mutePending = false
                if job.action == .mute, success, let previous = actual.volume, previous > 0 { self.restoreVolume[actual.id] = previous }
                self.apply(updated)
                completion(success ? L("Đã ghi âm lượng/tắt tiếng qua CoreAudio.", "Volume/mute written via CoreAudio.") : L("Không chỉnh được: đầu ra đã đổi hoặc không hỗ trợ.", "Cannot adjust: output changed or unsupported."))
            }
        }
        return true
    }
    @discardableResult
    func pauseForSpeakerPowerOff(completion: @escaping () -> Void) -> Bool {
        // A dedicated pause (never toggle) is safe even if Now Playing is stale.
        return send(19) { _ in completion() }
    }
    @discardableResult
    func send(_ code: Int, completion: ((String) -> Void)? = nil) -> Bool {
        report?(L("Media: nhận nút \(code)", "Media: button \(code) received"))
        guard let command = MediaCommandPolicy.command(code), let binary = helperURL else {
            checkHelper(); message = L("Không có media-control tương thích hoặc lệnh không hợp lệ.", "No compatible media-control or invalid command."); report?(message); return false
        }
        guard mediaPending < 4 else { message = L("Media đang xử lý; thử lại sau.", "Media is busy; try again."); report?(message); return false }
        cancelSeek(); metadataEpoch += 1; mediaPending += 1
        mediaQueue.async { [weak self] in
            let result = Self.runMedia(binary, command: command)
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.mediaPending -= 1
                self.message = result; self.report?(result); completion?(result); self.refreshNowPlaying()
            }
        }
        return true
    }
}

enum TimerAction: String, CaseIterable, Codable, Hashable {
    case on = "Bật loa", off = "Tắt loa", playPause = "Phát / tạm dừng", play = "Phát", pause = "Tạm dừng", volumeUp = "Tăng âm lượng", volumeDown = "Giảm âm lượng", volumeSet = "Đặt âm lượng", mute = "Tắt tiếng", unmute = "Bật tiếng"
    case macUp = "Tăng âm lượng Mac", macDown = "Giảm âm lượng Mac", macSet = "Đặt âm lượng Mac", macMute = "Tắt tiếng Mac", macUnmute = "Bật tiếng Mac"
    var isPower: Bool { self == .on || self == .off }
    var isMacVolume: Bool { [.macUp, .macDown, .macSet, .macMute, .macUnmute].contains(self) }
    var mediaCommandCode: Int? {
        switch self {
        case .playPause: return 16
        case .play: return 20
        case .pause: return 19
        default: return nil
        }
    }
    var isPlayback: Bool { mediaCommandCode != nil }
    var isVolume: Bool { !isPower && !isPlayback }
    var isSetVolume: Bool { self == .volumeSet || self == .macSet }
    var hasAmount: Bool { [.volumeUp, .volumeDown, .volumeSet, .macUp, .macDown, .macSet].contains(self) }
    var isMute: Bool { self == .mute || self == .macMute }
    var isUnmute: Bool { self == .unmute || self == .macUnmute }
    var displayName: String {
        if vietnamese { return isVolume && !isMacVolume ? rawValue + " loa" : rawValue }
        switch self {
        case .on: return "Power on"
        case .off: return "Power off"
        case .playPause: return "Play / pause"
        case .play: return "Play"
        case .pause: return "Pause"
        case .volumeUp: return "Speaker volume up"
        case .volumeDown: return "Speaker volume down"
        case .volumeSet: return "Set speaker volume"
        case .mute: return "Mute speaker"
        case .unmute: return "Unmute speaker"
        case .macUp: return "Mac volume up"
        case .macDown: return "Mac volume down"
        case .macSet: return "Set Mac volume"
        case .macMute: return "Mute Mac"
        case .macUnmute: return "Unmute Mac"
        }
    }

    var icon: String {
        switch self {
        case .on, .off: return "power"
        case .playPause: return "playpause.fill"
        case .play: return "play.fill"
        case .pause: return "pause.fill"
        case .volumeUp, .macUp: return "speaker.wave.3.fill"
        case .volumeDown, .macDown: return "speaker.wave.1.fill"
        case .volumeSet, .macSet: return "speaker.wave.2.fill"
        case .mute, .macMute: return "speaker.slash.fill"
        case .unmute, .macUnmute: return "speaker.wave.2.fill"
        }
    }
}
struct ScheduledJob: Identifiable, Codable, Equatable {
    var id: UUID
    var action: TimerAction
    var due: Date
    var target: String
    var targetName: String
    var days: [Int] // Calendar: 1=Sunday, 2=Monday ... 7=Saturday
    var hour: Int
    var minute: Int
    var amount: Int
    var enabled: Bool
    var lastResult: String? = nil
    var repeatLabel: String {
        if days.isEmpty { return L("Một lần", "Once") }
        if Set(days) == Set(1...7) { return L("Hằng ngày", "Daily") }
        if Set(days) == Set(2...6) { return L("Thứ 2–6", "Mon–Fri") }
        return [2,3,4,5,6,7,1].filter { days.contains($0) }.map { $0 == 1 ? L("CN", "Sun") : L("T\($0)", ["", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][$0]) }.joined(separator: " · ")
    }
}
struct SchedulePolicy {
    static let key = "automationSchedules.v1"
    static func load() -> [ScheduledJob] {
        guard let data = UserDefaults.standard.data(forKey: key), let jobs = try? JSONDecoder().decode([ScheduledJob].self, from: data) else { return [] }
        return jobs
    }
    static func save(_ jobs: [ScheduledJob]) {
        if let data = try? JSONEncoder().encode(jobs) { UserDefaults.standard.set(data, forKey: key) }
    }
    static func next(_ job: ScheduledJob, after now: Date, calendar: Calendar = .current) -> Date? {
        guard (0...23).contains(job.hour), (0...59).contains(job.minute) else { return nil }
        return Set(job.days).filter { (1...7).contains($0) }.compactMap { day in
            calendar.nextDate(after: now, matching: DateComponents(hour: job.hour, minute: job.minute, second: 0, weekday: day), matchingPolicy: .nextTime, repeatedTimePolicy: .first, direction: .forward)
        }.min()
    }
    static func desiredVolume(_ action: TimerAction, current: Double, amount: Int) -> Double? {
        let delta = Double(min(100, max(0, amount))) / 100
        switch action {
        case .volumeUp, .macUp: return min(1, current + delta)
        case .volumeDown, .macDown: return max(0, current - delta)
        case .volumeSet, .macSet: return delta
        default: return nil
        }
    }
}

struct BatteryPollPolicy {
    private var target = ""
    private var nextDue = Date.distantPast
    func isDue(target: String, now: Date) -> Bool {
        !target.isEmpty && (self.target != target || now >= nextDue)
    }
    mutating func markAttempt(target: String, now: Date) {
        self.target = target; nextDue = now.addingTimeInterval(600)
    }
}

enum PowerEvidence { case unknown, onRequested, offRequested }
struct PowerPolicy {
    static func grayscaleAppearance(connected: Bool, evidence: PowerEvidence, turningOff: Bool) -> Bool {
        !connected || turningOff || evidence == .offRequested
    }
    static func wantsOff(connected: Bool, evidence: PowerEvidence) -> Bool { connected && evidence != .offRequested }
    static func status(connected: Bool, evidence: PowerEvidence, waiting: Bool) -> String {
        if connected { return evidence == .offRequested ? L("Đã gửi tắt · vẫn còn kết nối", "Power-off sent · still connected") : L("Đang bật · đã kết nối", "On · connected") }
        if waiting { return L("Đã gửi bật · chờ kết nối", "Power-on sent · waiting for connection") }
        switch evidence {
        case .onRequested: return L("Có thể đang bật · chưa kết nối Mac", "May be on · not connected to Mac")
        case .offRequested: return L("Đã gửi tắt · chưa xác nhận", "Power-off sent · unconfirmed")
        case .unknown: return L("Chưa rõ nguồn · chưa kết nối Mac", "Power unknown · not connected to Mac")
        }
    }
}

private let violet = Color(red: 0.36, green: 0.40, blue: 0.94)
private let muted = Color(red: 0.73, green: 0.74, blue: 0.80)
private let green = Color(red: 0.24, green: 0.92, blue: 0.36)
private let panel = Color(red: 0.145, green: 0.15, blue: 0.225)
private struct SpeakerAccentKey: EnvironmentKey { static let defaultValue = violet }
private extension EnvironmentValues {
    var speakerAccent: Color { get { self[SpeakerAccentKey.self] } set { self[SpeakerAccentKey.self] = newValue } }
}
private struct Panel: ViewModifier {
    @Environment(\.speakerAccent) private var accent
    func body(content: Content) -> some View {
        content.padding(12).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(LinearGradient(colors: [accent.opacity(0.10), accent.opacity(0.055), Color.white.opacity(0.025)], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .allowsHitTesting(false)
            }
    }
}
private extension View { func card() -> some View { modifier(Panel()) } }
// Use the same native rounded overlay scroller in the dashboard as in settings.
private struct RoundedOverlayScroller: NSViewRepresentable {
    final class Probe: NSView {
        func applyStyle() {
            guard let scroll = enclosingScrollView else { return }
            if scroll.scrollerStyle != .overlay { scroll.scrollerStyle = .overlay }
            if scroll.scrollerKnobStyle != .light { scroll.scrollerKnobStyle = .light }
        }
        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            applyStyle()
            DispatchQueue.main.async { [weak self] in self?.applyStyle() }
        }
    }
    func makeNSView(context: Context) -> Probe { Probe(frame: .zero) }
    func updateNSView(_ view: Probe, context: Context) {
        view.applyStyle()
        DispatchQueue.main.async { [weak view] in view?.applyStyle() }
    }
}
private struct PressFeedback: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .contentShape(Rectangle())
            .scaleEffect(configuration.isPressed ? 0.975 : 1)
            .opacity(configuration.isPressed ? 0.82 : 1)
            .animation(.easeOut(duration: 0.13), value: configuration.isPressed)
    }
}
// Coordinates in the approved transparent PNG canvas, not the surrounding card.
// Scale the canvas exactly as SwiftUI's scaledToFit does.
private enum SpeakerImageSizing {
    static let options = [100, 125, 135, 150, 170]
    static func normalized(_ percent: Int) -> Int { options.contains(percent) ? percent : 100 }
    static func canvas(_ percent: Int) -> CGSize {
        let scale = CGFloat(normalized(percent)) / 100
        return CGSize(width: 180 * scale, height: 248.4 * scale)
    }
    // Keep the original window height through 125%; use additional vertical
    // room for larger choices so the battery, device name and power button fit.
    static func panelHeight(_ percent: Int) -> CGFloat {
        476 + max(0, canvas(percent).height - canvas(125).height)
    }
}
private enum SpeakerHotspotLayout {
    static func rect(image: CGSize, canvas: CGSize, up: Bool) -> CGRect {
        guard image.width > 0, image.height > 0, canvas.width > 0, canvas.height > 0 else { return .zero }
        let scale = min(canvas.width / image.width, canvas.height / image.height)
        let w = image.width * scale, h = image.height * scale
        let left = (canvas.width - w) / 2, top = (canvas.height - h) / 2
        // Calibrated against the ten approved solid-color PNGs.
        // Leave a small gap between the two targets to prevent accidental presses.
        let width = w * (up ? 0.46 : 0.24)
        let height = h * (up ? 0.22 : 0.22)
        let center = top + h * (up ? 0.25 : 0.49)
        return CGRect(x: left + (w - width) / 2, y: center - height / 2, width: width, height: height)
    }
}
private final class VolumeHoldRepeater: ObservableObject {
    @Published private(set) var pressed = false
    private var tracking = false
    private var work: DispatchWorkItem?
    private var generation = UUID()
    func update(inside: Bool, enabled: Bool, step: @escaping () -> Void, canRepeat: @escaping () -> Bool) {
        guard inside, enabled else {
            stop(resetTracking: false)
            tracking = true
            return
        }
        guard !tracking else { return }
        tracking = true; pressed = true
        step()
        schedule(after: 0.35, step: step, canRepeat: canRepeat)
    }
    private func schedule(after delay: Double, step: @escaping () -> Void, canRepeat: @escaping () -> Bool) {
        let token = generation
        let next = DispatchWorkItem { [weak self] in
            guard let self = self, self.generation == token, self.pressed else { return }
            // Also stop if mouse-up was consumed by a native window or popover.
            guard NSApp.isActive, (NSEvent.pressedMouseButtons & 1) != 0, canRepeat() else {
                self.stop(resetTracking: false); return
            }
            step()
            self.schedule(after: 0.18, step: step, canRepeat: canRepeat)
        }
        work = next
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: next)
    }
    func stop(resetTracking: Bool = true) {
        generation = UUID(); work?.cancel(); work = nil
        if pressed { pressed = false }
        if resetTracking { tracking = false }
    }
    deinit { work?.cancel() }
}
private struct VolumeHoldHotspot: View {
    @Environment(\.speakerAccent) private var accent
    @StateObject private var hold = VolumeHoldRepeater()
    let up: Bool
    let enabled: Bool
    let visible: Bool
    let size: CGSize
    let step: () -> Void
    let canRepeat: () -> Bool
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 5).fill(visible ? Color.black.opacity(0.65) : Color.white.opacity(0.001))
            if visible { Image(systemName: up ? "plus" : "minus").foregroundStyle(.white) }
            RoundedRectangle(cornerRadius: 5).fill(accent.opacity(hold.pressed && visible ? 0.28 : 0))
        }
        .frame(width: size.width, height: size.height)
        .contentShape(Rectangle())
        .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .local)
            .onChanged { event in
                let inside = CGRect(origin: .zero, size: size).contains(event.location)
                hold.update(inside: inside, enabled: enabled, step: step, canRepeat: canRepeat)
            }
            .onEnded { _ in hold.stop() })
        .onChange(of: enabled) { value in if !value { hold.stop(resetTracking: false) } }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didResignActiveNotification)) { _ in hold.stop() }
        .onDisappear { hold.stop() }
        .help(up ? L("Bấm hoặc giữ để tăng âm lượng loa", "Click or hold to increase speaker volume") : L("Bấm hoặc giữ để giảm âm lượng loa", "Click or hold to decrease speaker volume"))
        .accessibilityLabel(up ? L("Tăng âm lượng loa", "Speaker volume up") : L("Giảm âm lượng loa", "Speaker volume down"))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { if enabled { step() } }
    }
}
private let appBackgroundColor = Color(red: 0.095, green: 0.10, blue: 0.16)

// An opaque, mouse-transparent tint behind the native traffic lights.
// Do not replace the titlebar or the native window buttons.
private final class TitlebarTintView: NSView {
    override func hitTest(_ point: NSPoint) -> NSView? { nil }
}
final class WindowChromeView: NSView {
    private weak var configuredWindow: NSWindow?
    private weak var titlebarTint: TitlebarTintView?
    private weak var titlebarSeamTint: TitlebarTintView?
    override func hitTest(_ point: NSPoint) -> NSView? { nil }
    var themeColor = NSColor(srgbRed: 0.095, green: 0.10, blue: 0.16, alpha: 1)

    private func tintNativeTitlebar(_ window: NSWindow) {
        guard let button = window.standardWindowButton(.closeButton) else { return }
        // Locate the full-width titlebar container via the public native button,
        // rather than depending on private AppKit class names.
        var child: NSView = button
        while let parent = child.superview {
            let bounds = parent.bounds
            if bounds.width >= window.frame.width * 0.85,
               bounds.height >= button.bounds.height, bounds.height <= 100 {
                let tint: TitlebarTintView
                if let existing = titlebarTint, existing.superview === parent {
                    tint = existing
                } else {
                    titlebarTint?.removeFromSuperview()
                    tint = TitlebarTintView(frame: bounds)
                    tint.autoresizingMask = [.width, .height]
                    tint.wantsLayer = true
                    parent.addSubview(tint, positioned: .below, relativeTo: child)
                    titlebarTint = tint
                }
                tint.frame = bounds
                tint.layer?.backgroundColor = themeColor.cgColor
                coverTitlebarSeam(parent)
                return
            }
            child = parent
        }
        // Full-size transparent titlebars can instead reveal the window's background.
        titlebarTint?.removeFromSuperview()
        titlebarTint = nil
        titlebarSeamTint?.removeFromSuperview()
        titlebarSeamTint = nil
    }

    // The system can still draw a one-pixel baseline outside the titlebar's
    // own bounds even with titlebarSeparatorStyle == .none. Cover only that
    // boundary, above both native and hosting views, with the exact header tint.
    private func coverTitlebarSeam(_ titlebar: NSView) {
        var root = titlebar
        while let parent = root.superview { root = parent }
        guard root !== titlebar else { return }
        let barRect = titlebar.convert(titlebar.bounds, to: root)
        guard barRect.width > 0, barRect.height > 0 else { return }
        let seamY = root.isFlipped ? barRect.maxY : barRect.minY
        let stripRect = NSRect(x: barRect.minX, y: seamY - 2,
                               width: barRect.width, height: 4).intersection(root.bounds)
        guard !stripRect.isEmpty else { return }
        let strip: TitlebarTintView
        if let existing = titlebarSeamTint, existing.superview === root {
            strip = existing
        } else {
            titlebarSeamTint?.removeFromSuperview()
            strip = TitlebarTintView(frame: stripRect)
            strip.wantsLayer = true
            strip.autoresizingMask = [.width, root.isFlipped ? .maxYMargin : .minYMargin]
            root.addSubview(strip, positioned: .above, relativeTo: nil)
            titlebarSeamTint = strip
        }
        strip.frame = stripRect
        strip.layer?.backgroundColor = themeColor.cgColor
    }

    func applyIfPossible() {
        guard let window = window else { return }
        if configuredWindow !== window {
            configuredWindow = window
            window.appearance = NSAppearance(named: .darkAqua)
            window.isMovableByWindowBackground = false
        }
        if !window.styleMask.contains(.fullSizeContentView) {
            window.styleMask.insert(.fullSizeContentView)
        }
        window.isOpaque = true
        window.backgroundColor = themeColor
        window.titlebarAppearsTransparent = true
        window.titleVisibility = .hidden
        window.titlebarSeparatorStyle = .none
        window.toolbar?.showsBaselineSeparator = false
        tintNativeTitlebar(window)
    }
    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        NotificationCenter.default.removeObserver(self)
        titlebarTint?.removeFromSuperview(); titlebarTint = nil
        titlebarSeamTint?.removeFromSuperview(); titlebarSeamTint = nil
        configuredWindow = nil
        if let window = window {
            NotificationCenter.default.addObserver(self, selector: #selector(windowChromeChanged(_:)), name: NSWindow.didBecomeKeyNotification, object: window)
            NotificationCenter.default.addObserver(self, selector: #selector(windowChromeChanged(_:)), name: NSWindow.didResignKeyNotification, object: window)
            NotificationCenter.default.addObserver(self, selector: #selector(windowChromeChanged(_:)), name: NSWindow.didResizeNotification, object: window)
        }
        DispatchQueue.main.async { [weak self] in self?.applyIfPossible() }
    }
    @objc private func windowChromeChanged(_ notification: Notification) {
        DispatchQueue.main.async { [weak self] in self?.applyIfPossible() }
    }
    deinit { NotificationCenter.default.removeObserver(self) }
}
struct WindowChromeConfigurator: NSViewRepresentable {
    let themeColor: NSColor
    func makeNSView(context: Context) -> WindowChromeView {
        let view = WindowChromeView(frame: .zero); view.themeColor = themeColor; return view
    }
    func updateNSView(_ nsView: WindowChromeView, context: Context) {
        // Media/volume polling also updates this representable; never touch
        // native window layers for an unchanged theme. Attach/resize/key
        // notifications still handle native titlebar layout.
        guard !nsView.themeColor.isEqual(themeColor) else { return }
        nsView.themeColor = themeColor
        DispatchQueue.main.async { nsView.applyIfPossible() }
    }
}

// Named real BOOM 3 finishes. Colors are original illustrative swatches, not
// official calibrated product photos or reproductions of myBOOM fabric artwork.
// Theme-only saturation adjustment. Preserve the original speaker artwork and
// finish definitions; reduce chroma around the same sRGB luma.
private enum ThemeBackgroundPalette {
    static func saturation(for id: String) -> Double {
        switch id {
        case "love", "sunset", "berry-pink", "ultraviolet": return 0.75
        default: return 1
        }
    }
    static func softened(_ rgb: UInt32, finishID: String) -> UInt32 {
        let factor = saturation(for: finishID)
        guard factor < 1 else { return rgb }
        let r = Double((rgb >> 16) & 255)
        let g = Double((rgb >> 8) & 255)
        let b = Double(rgb & 255)
        let gray = 0.2126 * r + 0.7152 * g + 0.0722 * b
        func channel(_ v: Double) -> UInt32 {
            UInt32((gray + (v - gray) * factor).rounded())
        }
        return (channel(r) << 16) | (channel(g) << 8) | channel(b)
    }
}

private struct SpeakerFinish: Identifiable {
    let id: String
    let name: String
    let localName: String
    let fabric: UInt32
    let cap: UInt32
    let button: UInt32
    let group: String
    var label: String { L(localName, name) }
    static let all: [SpeakerFinish] = [
        .init(id: "night", name: "Night Black", localName: "Đen", fabric: 0x292a2e, cap: 0x151619, button: 0x898b90, group: "retail"),
        .init(id: "lagoon", name: "Lagoon Blue", localName: "Xanh dương", fabric: 0x215aab, cap: 0x183c78, button: 0x4272b1, group: "retail"),
        .init(id: "sunset", name: "Sunset Red", localName: "Đỏ", fabric: 0xb62e3f, cap: 0xb82c35, button: 0xe45650, group: "retail"),
        .init(id: "ultraviolet", name: "Ultraviolet Purple", localName: "Tím", fabric: 0x5b2d5c, cap: 0x6c5d8f, button: 0x625383, group: "retail"),
        .init(id: "forest", name: "Forest Green", localName: "Xanh rừng", fabric: 0x385c43, cap: 0x294839, button: 0x72987c, group: "retail"),
        .init(id: "peach", name: "Seashell Peach", localName: "Hồng đào", fabric: 0xd6b1ac, cap: 0xe8c6bf, button: 0xf4d9d3, group: "retail"),
        .init(id: "denim", name: "Denim", localName: "Denim", fabric: 0x243957, cap: 0x142b48, button: 0x536d8d, group: "exclusive"),
        .init(id: "cloud", name: "Cloud", localName: "Xanh mây", fabric: 0x9dc3d5, cap: 0xb9d9e5, button: 0xf2f3ee, group: "exclusive"),
        .init(id: "storm", name: "Storm", localName: "Xám bão", fabric: 0x777b80, cap: 0x1b2024, button: 0x272b30, group: "exclusive"),
        .init(id: "jungle-grey", name: "Jungle Grey", localName: "Xám rừng", fabric: 0x697170, cap: 0x3b4140, button: 0x393e3d, group: "special"),
        .init(id: "moon", name: "Moon", localName: "Moon", fabric: 0x33373b, cap: 0xe2e5e4, button: 0xf1f2f2, group: "special"),
        .init(id: "dusk", name: "Dusk", localName: "Dusk", fabric: 0x3f334f, cap: 0x2d223b, button: 0x7c6289, group: "special"),
        .init(id: "unicorn", name: "Unicorn", localName: "Unicorn", fabric: 0xaf9fbd, cap: 0xb5b9d9, button: 0x6dbb9c, group: "special"),
        .init(id: "raincloud", name: "Raincloud", localName: "Raincloud", fabric: 0x787b81, cap: 0xe0e3e4, button: 0xf0f1f2, group: "special"),
        .init(id: "jungle-bell", name: "Jungle Bell", localName: "Jungle Bell", fabric: 0x417151, cap: 0x253e34, button: 0xf4e6cf, group: "studio"),
        .init(id: "ny-kitty", name: "NY Kitty", localName: "NY Kitty", fabric: 0xb991af, cap: 0x413349, button: 0xf1d5e6, group: "studio"),
        .init(id: "frozen-kingdom", name: "Frozen Kingdom", localName: "Frozen Kingdom", fabric: 0x83b0c5, cap: 0x466e91, button: 0xe6f4f9, group: "studio"),
        .init(id: "marble-marvel", name: "Marble Marvel", localName: "Marble Marvel", fabric: 0xb5b1bf, cap: 0x4d4b57, button: 0xf1edee, group: "studio"),
        .init(id: "blue-dreams", name: "Blue Dreams", localName: "Blue Dreams", fabric: 0x487ba9, cap: 0x27496e, button: 0xc1e0ec, group: "studio"),
        .init(id: "berry-fun", name: "Berry Fun", localName: "Berry Fun", fabric: 0xa54e83, cap: 0x743256, button: 0xf5b8d1, group: "studio"),
        .init(id: "heather-gray", name: "Heather Gray", localName: "Heather Gray", fabric: 0x495260, cap: 0x292c35, button: 0xe5e5e5, group: "approved"),
        .init(id: "azure-blue", name: "Azure Blue", localName: "Azure Blue", fabric: 0x126d94, cap: 0x153e54, button: 0xe5e5e5, group: "approved"),
        .init(id: "berry-pink", name: "Berry Pink", localName: "Berry Pink", fabric: 0xb01964, cap: 0x641638, button: 0xe5e5e5, group: "approved"),
        .init(id: "cotton-white", name: "Cotton White", localName: "Cotton White", fabric: 0xd2d0cb, cap: 0x3b334b, button: 0xe5e5e5, group: "approved"),
        .init(id: "graphite", name: "Graphite", localName: "Graphite", fabric: 0x333b42, cap: 0x25292e, button: 0xe5e5e5, group: "approved"),
        .init(id: "tropical", name: "Tropical", localName: "Tropical", fabric: 0x1d644e, cap: 0x193a32, button: 0xe5e5e5, group: "approved"),
        .init(id: "avocado", name: "Avocado", localName: "Avocado", fabric: 0x6a7841, cap: 0x303d27, button: 0xe5e5e5, group: "approved"),
        .init(id: "lagoon-waves", name: "Lagoon Waves", localName: "Lagoon Waves", fabric: 0x187eaa, cap: 0x183d66, button: 0xe5e5e5, group: "approved"),
        .init(id: "love", name: "Love", localName: "Love", fabric: 0xd65786, cap: 0x552c44, button: 0xe5e5e5, group: "approved"),
        .init(id: "graffiti", name: "Graffiti", localName: "Graffiti", fabric: 0xc64b2d, cap: 0x2e3656, button: 0xe5e5e5, group: "approved"),
        .init(id: "monochrome-art", name: "Monochrome Art", localName: "Monochrome Art", fabric: 0x77797b, cap: 0x28282a, button: 0xe5e5e5, group: "approved"),
        .init(id: "geo-pacific", name: "Geo Pacific", localName: "Geo Pacific", fabric: 0x3c729b, cap: 0x233950, button: 0xe5e5e5, group: "approved"),
        .init(id: "camo", name: "Camo", localName: "Camo", fabric: 0x575d38, cap: 0x262b25, button: 0xe5e5e5, group: "approved")
    ]
    static func resolve(_ id: String) -> SpeakerFinish { all.first(where: { $0.id == id && ApprovedSpeakerArt.ids.contains(id) }) ?? all[0] }
    static var ordered: [SpeakerFinish] { ApprovedSpeakerArt.ids.map { resolve($0) } }
    static func color(_ rgb: UInt32) -> Color {
        Color(red: Double((rgb >> 16) & 255) / 255, green: Double((rgb >> 8) & 255) / 255, blue: Double(rgb & 255) / 255)
    }
}
// Product image sources, cached on the user's Mac, never synthetically recolored.
// Offline standardized front-facing render. Fabric sample comes from the approved
// AI Night Black preview; rare artwork is illustrative, not manufacturer artwork.
// Load the exact approved AI artwork, never reconstruct the fabric procedurally.
private enum ApprovedSpeakerArt {
    static let ids = ["night","lagoon","ultraviolet","heather-gray","forest","sunset","azure-blue","berry-pink","cotton-white","graphite","unicorn","tropical","avocado","peach","lagoon-waves","love","graffiti","monochrome-art","geo-pacific","camo"]
    // Immutable asset revision. The app fetches only the chosen full PNG, never an archive.
    static let revision = "c3173a6f04da0942bb0df6a436a6138696536ea0"
    private static let previews = NSCache<NSString, NSImage>()
    static func thumbnail(_ id: String) -> NSImage? {
        guard ids.contains(id) else { return nil }
        if let hit = previews.object(forKey: id as NSString) { return hit }
        guard let url = Bundle.main.url(forResource: id, withExtension: "png", subdirectory: "Approved Thumbnails"),
              let image = NSImage(contentsOf: url) else { return nil }
        previews.setObject(image, forKey: id as NSString)
        return image
    }
    private static let captureImages = NSCache<NSString, NSImage>()
    static func captureOriginal(_ id: String) -> NSImage? {
        guard captureMode, ids.contains(id), let folder = captureArg("--artwork-dir") else { return nil }
        if let image = captureImages.object(forKey: id as NSString) { return image }
        let url = URL(fileURLWithPath: folder, isDirectory: true).appendingPathComponent(id + ".png")
        guard let image = NSImage(contentsOf: url) else { return nil }
        captureImages.setObject(image, forKey: id as NSString)
        return image
    }
    static func fullURL(_ id: String) -> URL? {
        guard ids.contains(id) else { return nil }
        return URL(string: "https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-" + revision + "/ue-boom-control/assets/approved/v1/full/" + id + ".png")
    }
    // Remove only the old downloaded speaker-art directories, including every revision.
    // User-imported photos live in Application Support and are not a cache.
    static func purgeLegacyCache() {
        guard let root = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first else { return }
        let appCache = root.appendingPathComponent("UE Boom Control", isDirectory: true)
        for name in ["Approved PNG", "Product Photos v1"] {
            let directory = appCache.appendingPathComponent(name, isDirectory: true)
            try? FileManager.default.removeItem(at: directory)
        }
    }
    // Originals persist across launches; the thumbnail catalog is bundle-only.
    static func selectedFile(_ id: String) throws -> URL {
        guard ids.contains(id) else { throw CocoaError(.fileReadInvalidFileName) }
        let root = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        let folder = root.appendingPathComponent("UE Boom Control/Selected Artwork", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appendingPathComponent(revision + "-" + id + ".png")
    }
    // Prune only after the selected original exists and has been validated.
    // Never remove the last good original if a replacement download fails.
    static func pruneSelectedArtwork(keeping full: URL) throws {
        let folder = full.deletingLastPathComponent()
        for old in try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil) {
            if old.lastPathComponent != full.lastPathComponent && old.pathExtension.lowercased() == "png" {
                try FileManager.default.removeItem(at: old)
            }
        }
    }
    static func validatedImage(_ data: Data) -> NSImage? {
        // Approved PNGs are not subject to a compressed file-size cap.
        guard data.count > 8,
              data.prefix(8).elementsEqual([137,80,78,71,13,10,26,10] as [UInt8]),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width >= 100, height >= 250, width <= 8192, height <= 8192,
              width * height <= 33_554_432,
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        return NSImage(cgImage: image, size: NSSize(width: CGFloat(image.width), height: CGFloat(image.height)))
    }
}

private struct ProductPhotoPreview: View {
    let image: NSImage?
    var body: some View {
        Group {
            if let image = image {
                Image(nsImage: image).resizable().interpolation(.high).scaledToFit()
            } else {
                VStack(spacing: 5) {
                    Image(systemName: "photo").font(.system(size: 24))
                    Text(L("Chưa có ảnh", "No photo")).font(.system(size: 9))
                }.foregroundStyle(muted)
            }
        }
    }
}
private enum SpeakerPhotoStore {
    static func directory() throws -> URL {
        let dir = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true).appendingPathComponent("UE Boom Control/Speaker Photos", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }
    static func image(_ filename: String) -> NSImage? {
        guard UUID(uuidString: String(filename.dropLast(4))) != nil, filename.hasSuffix(".png"),
              let dir = try? directory() else { return nil }
        return NSImage(contentsOf: dir.appendingPathComponent(filename))
    }
    static func save(_ image: NSImage) throws -> String {
        guard let tiff = image.tiffRepresentation, let rep = NSBitmapImageRep(data: tiff), let data = rep.representation(using: .png, properties: [:]) else {
            throw CocoaError(.fileWriteUnknown)
        }
        let filename = UUID().uuidString + ".png"
        try data.write(to: directory().appendingPathComponent(filename), options: .atomic)
        return filename
    }
    static func remove(_ filename: String) {
        guard UUID(uuidString: String(filename.dropLast(4))) != nil, filename.hasSuffix(".png"), let dir = try? directory() else { return }
        try? FileManager.default.removeItem(at: dir.appendingPathComponent(filename))
    }
}
private struct SpeakerArt: View {
    var connected: Bool
    var isBoom3: Bool
    var finish: SpeakerFinish
    var photo: NSImage?
    var canvas: CGSize
    var body: some View {
        Group {
            if let photo = photo {
                Image(nsImage: photo).resizable().interpolation(.high).scaledToFit()
            } else if isBoom3 {
                ProductPhotoPreview(image: nil).padding(18)
            } else { Image(systemName: "hifispeaker.fill").resizable().scaledToFit().padding(18).foregroundStyle(violet) }
        }.frame(width: canvas.width, height: canvas.height)
            .mask(RoundedRectangle(cornerRadius: 8))
    }
}
private struct PairedSpeakerRow: View {
    @Environment(\.speakerAccent) private var violet
    let speaker: ClassicSpeaker
    let isSelected: Bool
    let connected: Bool
    let isBusy: Bool
    let action: () -> Void

    private var rowLabel: some View {
        HStack(spacing: 7) {
            Image(systemName: "hifispeaker")
                .foregroundStyle(muted)
            Circle().fill(connected ? green : Color.gray)
                .frame(width: 6, height: 6)
            Text(speaker.name).lineLimit(1)
            Spacer()
            if isSelected {
                Image(systemName: "checkmark.circle.fill").foregroundStyle(violet)
            }
        }
        .font(.system(size: 12))
        .padding(.horizontal, 9).padding(.vertical, 7)
        .background(RoundedRectangle(cornerRadius: 7).fill(isSelected ? violet.opacity(0.24) : Color.clear))

    }
    var body: some View {
        Button(action: action) { rowLabel }
            .buttonStyle(PressFeedback())
            .disabled(isBusy)
    }
}
// Reference-type storage avoids SwiftUI.StateMacro on SDK 27+ standalone CLT.
private final class SpeakerAppearanceState: ObservableObject {
    @Published var speakerFinishes: [String: String] = UserDefaults.standard.dictionary(forKey: "speakerFinishes.v1") as? [String: String] ?? [:]
    @Published var speakerPhotos: [String: String] = UserDefaults.standard.dictionary(forKey: "speakerPhotos.v1") as? [String: String] ?? [:]
    @Published var loadedSpeakerPhoto: NSImage?
    @Published var photoMessage = ""
    @Published var expanded = false
    @Published var advancedExpanded = false
    @Published var eqExpanded = false
    @Published var chargePanelOpen = false
    @Published var productPhotos: [String: NSImage] = [:]
    @Published var failedPhotos = Set<String>()
    private var selectedProductID: String?
    private var requestGeneration = UUID()
    private var download: URLSessionDataTask?
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        return URLSession(configuration: configuration)
    }()
    init() {
        if !captureMode { ApprovedSpeakerArt.purgeLegacyCache() }
    }
    func clearProduct() {
        requestGeneration = UUID()
        download?.cancel()
        download = nil
        selectedProductID = nil
        if !productPhotos.isEmpty { productPhotos.removeAll() }
        if !failedPhotos.isEmpty { failedPhotos.removeAll() }
    }
    func loadProduct(_ id: String, retry: Bool = false) {
        guard !captureMode, let url = ApprovedSpeakerArt.fullURL(id) else { return }
        // Startup and late paired-device discovery can both call this method.
        // Avoid duplicate requests; allow another attempt if no image was loaded.
        guard retry || selectedProductID != id || (download == nil && productPhotos[id] == nil) else { return }
        if selectedProductID != id {
            clearProduct()
            selectedProductID = id
        } else {
            requestGeneration = UUID()
            download?.cancel()
            download = nil
            if !failedPhotos.isEmpty { failedPhotos.removeAll() }
        }
        let file: URL
        do { file = try ApprovedSpeakerArt.selectedFile(id) }
        catch {
            failedPhotos = [id]
            photoMessage = L("Không mở được thư mục lưu ảnh loa.", "Could not open speaker artwork folder.")
            return
        }
        if let data = try? Data(contentsOf: file), let art = ApprovedSpeakerArt.validatedImage(data) {
            if productPhotos[id] == nil { productPhotos = [id: art] }
            do { try ApprovedSpeakerArt.pruneSelectedArtwork(keeping: file) }
            catch { photoMessage = L("Không dọn được ảnh loa cũ.", "Could not remove old speaker artwork.") }
            if !retry { return }
        }
        let generation = requestGeneration
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
        request.setValue("UEBoomControl/approved-art-v1", forHTTPHeaderField: "User-Agent")
        request.setValue("no-cache, no-store", forHTTPHeaderField: "Cache-Control")
        let task = session.dataTask(with: request) { [weak self] data, response, _ in
            var result: NSImage?
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               let data = data {
                result = ApprovedSpeakerArt.validatedImage(data)
            }
            DispatchQueue.main.async {
                guard let self = self, self.requestGeneration == generation, self.selectedProductID == id else { return }
                self.download = nil
                guard let result = result, let data = data else { self.failedPhotos = [id]; return }
                // Commit the original bytes first; cancelled requests cannot write
                // after a theme change. A failed download leaves the previous file intact.
                do { try data.write(to: file, options: .atomic) }
                catch {
                    self.failedPhotos = [id]
                    self.photoMessage = L("Không lưu được ảnh gốc vào bộ nhớ máy.", "Could not save original artwork to disk.")
                    return
                }
                do { try ApprovedSpeakerArt.pruneSelectedArtwork(keeping: file) }
                catch { self.photoMessage = L("Không dọn được ảnh loa cũ.", "Could not remove old speaker artwork.") }
                self.productPhotos = [id: result]
            }
        }
        download = task
        task.resume()
    }
    deinit { session.invalidateAndCancel() }
}

// Local-only media shortcuts. Left/right tap changes tracks; a hold scrubs, never both.
private final class LocalMediaKeys: ObservableObject {
    private var monitor: Any?
    private var held: UInt16?
    private var holdWork: DispatchWorkItem?
    private var longPress = false
    private var lastStep = Date.distantPast
    private var resignObserver: NSObjectProtocol?
    func start(media: SystemMediaController, volume: DirectSpeakerVolumeController, model: Controller) {
        stop()
        resignObserver = NotificationCenter.default.addObserver(forName: NSApplication.didResignActiveNotification, object: nil, queue: .main) { [weak self, weak media] _ in
            self?.reset(media: media)
        }
        monitor = NSEvent.addLocalMonitorForEvents(matching: [.keyDown, .keyUp]) { [weak self, weak media, weak volume, weak model] event in
            guard let self = self, let media = media, let volume = volume, let model = model else { return event }
            let key = event.keyCode
            if event.type == .keyUp, self.held == key {
                let wasLong = self.longPress
                self.reset(media: media)
                if !wasLong, NSApp.isActive, !model.advanced, !model.scheduleOpen {
                    _ = media.send(key == 123 ? 18 : 17)
                }
                return nil
            }
            guard event.type == .keyDown, NSApp.isActive, event.window?.isKeyWindow == true,
                  !model.advanced, !model.scheduleOpen,
                  !(event.window?.firstResponder is NSTextView),
                  event.modifierFlags.intersection([.command, .option, .control, .shift]).isEmpty else { return event }
            // Space toggles playback once per press; do not toggle on key repeat.
            if key == 49 {
                if !event.isARepeat { _ = media.send(16) }
                return nil
            }
            if key == 125 || key == 126 {
                guard model.confirmedConnected, !model.grayscaleAppearance, volume.canVolume else { return nil }
                volume.step(key == 126)
                return nil
            }
            guard key == 123 || key == 124 else { return event }
            let delta: Double = key == 123 ? -5 : 5
            if self.held != key {
                self.reset(media: media); self.held = key
                let work = DispatchWorkItem { [weak self, weak media] in
                    guard let self = self, let media = media, self.held == key else { return }
                    self.longPress = true; self.lastStep = Date()
                    media.editSeek(true); media.seekBy(delta)
                }
                self.holdWork = work
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: work)
            } else if event.isARepeat, self.longPress, Date().timeIntervalSince(self.lastStep) >= 0.16 {
                self.lastStep = Date(); media.seekBy(delta)
            }
            return nil
        }
    }
    private func reset(media: SystemMediaController?) {
        holdWork?.cancel(); holdWork = nil
        if longPress { media?.editSeek(false) }
        held = nil; longPress = false
    }
    func stop() {
        if let monitor = monitor { NSEvent.removeMonitor(monitor) }; monitor = nil
        if let observer = resignObserver { NotificationCenter.default.removeObserver(observer) }; resignObserver = nil
        reset(media: nil)
    }
    deinit { stop() }
}

// Main-app login item uses macOS 13+ ServiceManagement. No helper or LaunchAgent.
private final class StartupPreferences: ObservableObject {
    @Published private(set) var status: SMAppService.Status = .notRegistered
    @Published private(set) var message = ""
    var requested: Bool { status == .enabled || status == .requiresApproval }
    init() { refresh() }
    func refresh() {
        guard !captureMode else { return }
        status = SMAppService.mainApp.status
    }
    func setLoginItem(_ enabled: Bool) {
        guard !captureMode else { return }
        message = ""
        do {
            if enabled && !requested { try SMAppService.mainApp.register() }
            else if !enabled && requested { try SMAppService.mainApp.unregister() }
        } catch {
            message = error.localizedDescription
        }
        refresh()
    }
}

// Hide once per process launch, not whenever a window reappears.
private final class StartupWindowPolicy {
    static let shared = StartupWindowPolicy()
    private var applied = false
    func apply() {
        guard !captureMode, !applied else { return }
        applied = true
        if UserDefaults.standard.bool(forKey: startHiddenKey) {
            NSApp.hide(nil)
        }
    }
}

private struct UEBoomMenu: View {
    @ObservedObject var model:Controller
    @Environment(\.openWindow) private var openWindow
    @AppStorage(languageKey) private var language = "en"
    var body: some View {
        Button(language == "vi" ? "Mở UE Boom Control" : "Open UE Boom Control") {
            openWindow(id: "main")
            NSApp.unhide(nil)
            NSApp.activate(ignoringOtherApps: true)
        }
        Divider()
        if let transition = model.powerTransition { Text(transition) }
        Button(L("Bật loa", "Power on")) { model.forcePower(true) }
            .disabled(!model.powerActionReady)
        Button(L("Tắt loa", "Power off")) { model.forcePower(false) }
            .disabled(!model.powerActionReady)
        Divider()
        Button(language == "vi" ? "Thoát" : "Quit") { NSApp.terminate(nil) }
    }
}

private final class MacPreviewUpdater: ObservableObject {
    @Published private(set) var busy = false
    @Published private(set) var message = ""
    private var process: Process?
    private var timer: Timer?
    private var quitRequested = false

    func start() {
        guard !busy, !captureMode else { return }
        guard let helper = Bundle.main.url(forResource: "preview-update", withExtension: "sh"),
              let installer = Bundle.main.url(forResource: "install", withExtension: "sh") else {
            message = L("Thiếu bộ cập nhật.", "Updater resources missing."); return
        }
        let fm = FileManager.default
        let work = fm.temporaryDirectory.appendingPathComponent("UEBoomUpdate-" + UUID().uuidString, isDirectory: true)
        do {
            try fm.createDirectory(at: work, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
            let script = work.appendingPathComponent("preview-update.sh")
            try fm.copyItem(at: helper, to: script)
            try fm.copyItem(at: installer, to: work.appendingPathComponent("install.sh"))
            let p = Process()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/nohup")
            p.arguments = ["/bin/bash", script.path, Bundle.main.bundleURL.path, work.path, String(ProcessInfo.processInfo.processIdentifier)]
            p.standardOutput = FileHandle.nullDevice
            p.standardError = FileHandle.nullDevice
            busy = true; quitRequested = false
            message = L("Đang kiểm tra bản mới…", "Checking for updates…")
            p.terminationHandler = { [weak self] child in
                let code = child.terminationStatus
                DispatchQueue.main.async {
                    guard let self = self else { return }
                    self.timer?.invalidate(); self.timer = nil; self.process = nil; self.busy = false
                    self.message = code == 10 ? L("Đã là bản mới nhất.", "Already up to date.") :
                        (code == 0 ? L("Đã cập nhật.", "Updated.") : L("Cập nhật thất bại. Thử lại hoặc kiểm tra quyền thư mục ứng dụng.", "Update failed. Retry or check application-folder permissions."))
                    try? fm.removeItem(at: work)
                }
            }
            try p.run(); process = p
            timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
                guard let self = self, let phase = try? String(contentsOf: work.appendingPathComponent("status"), encoding: .utf8).trimmingCharacters(in: .whitespacesAndNewlines) else { return }
                switch phase {
                case "download": self.message = L("Đang tải bản mới…", "Downloading update…")
                case "install": self.message = L("Đang xác minh bộ cài…", "Verifying update…")
                case "quit":
                    self.message = L("Đang cài đặt và mở lại…", "Installing and reopening…")
                    if !self.quitRequested {
                        self.quitRequested = true
                        NSApp.terminate(nil)
                    }
                default: break
                }
            }
        } catch {
            busy = false; process = nil; timer?.invalidate(); timer = nil
            message = L("Không thể khởi động cập nhật.", "Could not start updater.")
            try? fm.removeItem(at: work)
        }
    }
}

struct ContentView: View {
    @AppStorage(languageKey) private var language = "en"
    @AppStorage(startHiddenKey) private var startHidden = false
    @AppStorage("speakerImageSize.v1") private var speakerImageSize = 100
    private var speakerImagePercent: Int {
        SpeakerImageSizing.normalized((captureMode ? captureArg("--speaker-size").flatMap { Int($0) } : nil) ?? speakerImageSize)
    }
    private var speakerCanvas: CGSize { SpeakerImageSizing.canvas(speakerImagePercent) }
    private var speakerPanelHeight: CGFloat { SpeakerImageSizing.panelHeight(speakerImagePercent) }
    private var rightPanelHeight: CGFloat { (speakerPanelHeight - 12) / 2 }
    @StateObject private var appUpdater = MacPreviewUpdater()
    @StateObject private var startupPreferences = StartupPreferences()
    @StateObject private var appearanceState = SpeakerAppearanceState()
    @ObservedObject private var model:Controller
    init(model:Controller = Controller()){_model=ObservedObject(wrappedValue:model)}
    @StateObject private var media = SystemMediaController()
    @StateObject private var localMediaKeys = LocalMediaKeys()
    @StateObject private var speakerVolume = DirectSpeakerVolumeController()
    @StateObject private var macVolume = EndpointVolumeController(mac: true)
    private let clock = Timer.publish(every: 2, on: .main, in: .common).autoconnect()
    private let connectionClock = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private let volumeClock = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private var connected: Bool { model.confirmedConnected }
    private var appearanceKey: String { model.classicSelected.isEmpty ? "default" : model.classicSelected }
    private var selectedFinish: SpeakerFinish { SpeakerFinish.resolve((captureMode ? captureArg("--finish") : nil) ?? appearanceState.speakerFinishes[appearanceKey] ?? defaultSpeakerFinish) }
    private var selectedArtwork: NSImage? { appearanceState.loadedSpeakerPhoto ?? (isBoom3 ? (appearanceState.productPhotos[selectedFinish.id] ?? (captureMode ? ApprovedSpeakerArt.captureOriginal(selectedFinish.id) : nil) ?? ApprovedSpeakerArt.thumbnail(selectedFinish.id)) : nil) }
    private var grayscaleAppearance: Bool { model.grayscaleAppearance }
    private var themeFabric: UInt32 { grayscaleAppearance ? 0x505050 : ThemeBackgroundPalette.softened(selectedFinish.fabric, finishID: selectedFinish.id) }
    private var themeCap: UInt32 { grayscaleAppearance ? 0x303030 : ThemeBackgroundPalette.softened(selectedFinish.cap, finishID: selectedFinish.id) }
    private var backgroundSaturation: Double { grayscaleAppearance ? 0 : ThemeBackgroundPalette.saturation(for: selectedFinish.id) }
    private var finishColor: Color { SpeakerFinish.color(themeFabric) }
    private var chromeColor: NSColor {
        let rgb = themeFabric
        func component(_ shift: Int) -> CGFloat { 0.075 + CGFloat((rgb >> shift) & 255) / 255 * 0.26 }
        return NSColor(srgbRed: component(16), green: component(8), blue: component(0), alpha: 1)
    }
    private func grayscaleDockArtwork(_ artwork: NSImage) -> NSImage? {
        var proposed = NSRect(origin: .zero, size: artwork.size)
        guard let source = artwork.cgImage(forProposedRect: &proposed, context: nil, hints: nil),
              source.width > 0, source.height > 0 else { return nil }
        let scale = min(1, 512.0 / Double(max(source.width, source.height)))
        let w = max(1, Int(Double(source.width) * scale))
        let h = max(1, Int(Double(source.height) * scale))
        guard let context = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
              space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        context.interpolationQuality = .high
        context.draw(source, in: CGRect(x: 0, y: 0, width: CGFloat(w), height: CGFloat(h)))
        guard let image = context.makeImage() else { return nil }
        return NSImage(cgImage: image, size: NSSize(width: CGFloat(w), height: CGFloat(h)))
    }
    private func refreshDockIcon() {
        guard !captureMode else { return }
        if let original = selectedArtwork {
            let artwork = grayscaleAppearance ? (grayscaleDockArtwork(original) ?? original) : original
            let tint = chromeColor
            let icon = NSImage(size: NSSize(width: 512, height: 512), flipped: false) { rect in
                let tile = NSRect(x: 44, y: 44, width: 424, height: 424)
                tint.setFill(); NSBezierPath(roundedRect: tile, xRadius: 90, yRadius: 90).fill()
                let h: CGFloat = 355
                let w = min(260, h * artwork.size.width / max(artwork.size.height, 1))
                artwork.draw(in: NSRect(x: (512-w)/2, y: (512-h)/2, width: w, height: h), from: .zero, operation: .sourceOver, fraction: 1)
                return true
            }
            NSApplication.shared.applicationIconImage = icon
        } else if let url = Bundle.main.url(forResource: "AppIcon", withExtension: "icns"), let icon = NSImage(contentsOf: url) {
            NSApplication.shared.applicationIconImage = grayscaleAppearance ? (grayscaleDockArtwork(icon) ?? icon) : icon
        }
    }
    private var violet: Color {
        if grayscaleAppearance { return Color(white: 0.72) }
        if selectedFinish.id == "night" { return Color(red: 0.70, green: 0.72, blue: 0.78) }
        let rgb = selectedFinish.fabric
        func light(_ shift: Int) -> Double { 0.42 + 0.58 * Double((rgb >> shift) & 255) / 255 }
        return Color(red: light(16), green: light(8), blue: light(0))
    }
    private var panel: Color { finishColor.opacity(0.16) }
    // Bake the same Gaussian backdrop for isolated bitmap capture: AppKit's
    // cacheDisplay can otherwise omit SwiftUI's compositor blur.
    private static let captureBlurContext = CIContext(options: [.useSoftwareRenderer: true])
    private static let captureBackdrops = NSCache<NSString, NSImage>()
    private func captureBackdrop(_ art: NSImage, size: CGSize) -> NSImage? {
        guard size.width > 0, size.height > 0 else { return nil }
        let key = "\(selectedFinish.id)-\(Int(size.width))x\(Int(size.height))-\(grayscaleAppearance)" as NSString
        if let cached = Self.captureBackdrops.object(forKey: key) { return cached }
        var rect = NSRect(origin: .zero, size: art.size)
        guard let cg = art.cgImage(forProposedRect: &rect, context: nil, hints: nil) else { return nil }
        let input = CIImage(cgImage: cg)
        let scale = max(size.width / input.extent.width, size.height / input.extent.height) * 1.14
        let scaled = input.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        let extent = CGRect(x: scaled.extent.midX - size.width / 2, y: scaled.extent.midY - size.height / 2, width: size.width, height: size.height).integral
        let blurred = scaled.clampedToExtent().applyingFilter("CIColorControls", parameters: [kCIInputSaturationKey: backgroundSaturation]).applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: 42.0]).cropped(to: extent)
        guard let rendered = Self.captureBlurContext.createCGImage(blurred, from: extent) else { return nil }
        let image = NSImage(cgImage: rendered, size: size)
        Self.captureBackdrops.setObject(image, forKey: key)
        return image
    }
    private var themedBackground: some View {
        GeometryReader { proxy in
            ZStack {
                grayscaleAppearance ? Color(white: 0.065) : Color(red: 0.065, green: 0.067, blue: 0.083)
                LinearGradient(colors: [finishColor.opacity(0.62), SpeakerFinish.color(themeCap).opacity(0.38), .black.opacity(0.12)], startPoint: .topLeading, endPoint: .bottomTrailing)
                if let art = selectedArtwork, captureMode {
                    if let backdrop = captureBackdrop(art, size: proxy.size) {
                        Image(nsImage: backdrop).resizable().interpolation(.high).frame(width: proxy.size.width, height: proxy.size.height).opacity(0.35)
                    }
                } else if let art = selectedArtwork {
                    Image(nsImage: art).resizable().scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped().scaleEffect(1.14).saturation(backgroundSaturation).blur(radius: 42).opacity(0.35)
                }
                LinearGradient(colors: [Color.black.opacity(0.25), Color.black.opacity(0.14)], startPoint: .topLeading, endPoint: .bottomTrailing)
                // Match the entire native titlebar width, including the seam.
                // The short plateau covers the titlebar safe area; the blend
                // then runs through the header into the content, without a cut.
                LinearGradient(stops: [
                    .init(color: Color(nsColor: chromeColor), location: 0),
                    .init(color: Color(nsColor: chromeColor), location: min(1, 44 / max(proxy.size.height, 1))),
                    .init(color: Color(nsColor: chromeColor).opacity(0), location: min(1, 140 / max(proxy.size.height, 1)))
                ], startPoint: .top, endPoint: .bottom)
            }.frame(width: proxy.size.width, height: proxy.size.height).clipped()
        }.allowsHitTesting(false)
    }
    private func chooseFinish(_ finish: SpeakerFinish) {
        appearanceState.speakerFinishes[appearanceKey] = finish.id
        UserDefaults.standard.set(appearanceState.speakerFinishes, forKey: "speakerFinishes.v1")
        if let old = appearanceState.speakerPhotos.removeValue(forKey: appearanceKey) { SpeakerPhotoStore.remove(old) }
        UserDefaults.standard.set(appearanceState.speakerPhotos, forKey: "speakerPhotos.v1")
        appearanceState.loadedSpeakerPhoto = nil; appearanceState.photoMessage = ""; appearanceState.loadProduct(finish.id)
        refreshDockIcon()
    }
    private func refreshSpeakerPhoto() {
        appearanceState.loadedSpeakerPhoto = captureMode ? nil : appearanceState.speakerPhotos[appearanceKey].flatMap { SpeakerPhotoStore.image($0) }
        if appearanceState.loadedSpeakerPhoto == nil && isBoom3 { appearanceState.loadProduct(selectedFinish.id) }
        else { appearanceState.clearProduct() }
        refreshDockIcon()
    }
    private func importSpeakerPhoto() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.image]; panel.allowsMultipleSelection = false; panel.canChooseDirectories = false
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do {
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0, size <= 25_000_000, let image = NSImage(contentsOf: url),
                  image.size.width > 0, image.size.height > 0 else { throw CocoaError(.fileReadCorruptFile) }
            let filename = try SpeakerPhotoStore.save(image)
            if let old = appearanceState.speakerPhotos.updateValue(filename, forKey: appearanceKey) { SpeakerPhotoStore.remove(old) }
            UserDefaults.standard.set(appearanceState.speakerPhotos, forKey: "speakerPhotos.v1")
            appearanceState.loadedSpeakerPhoto = SpeakerPhotoStore.image(filename)
            appearanceState.clearProduct()
            appearanceState.photoMessage = L("Đã lưu ảnh riêng của loa.", "Custom speaker photo saved.")
            refreshDockIcon()
        } catch { appearanceState.photoMessage = L("Không đọc được ảnh (tối đa 25 MB).", "Cannot read image (maximum 25 MB).") }
    }
    private var canAct: Bool { model.ready && !model.working && !model.scanning && !model.actionCooling && model.activeClassic != nil }
    private func info(_ title: String, _ value: String, icon: String) -> some View {
        HStack(spacing: 8) { Image(systemName: icon).frame(width: 15).foregroundStyle(.secondary); Text(title); Spacer(minLength: 4); Text(value).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.75).textSelection(.enabled) }.font(.system(size: 12))
    }
    private func heading(_ title: String, _ icon: String) -> some View { Label(title, systemImage: icon).font(.system(size: 14, weight: .semibold)) }
    private var headerPanel: some View {
        HStack(spacing: 12) {
            Group {
                if let art = selectedArtwork {
                    Image(nsImage: art).resizable().interpolation(.high).scaledToFit().saturation(grayscaleAppearance ? 0 : 1).padding(2)
                } else {
                    Image(systemName: "hifispeaker.fill").resizable().scaledToFit().padding(7).foregroundStyle(violet)
                }
            }.frame(width: 44, height: 44).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text("UE Boom Control").font(.system(size: 21, weight: .bold))
                Text(L("Điều khiển loa Bluetooth Ultimate Ears từ Mac", "Control Ultimate Ears Bluetooth speakers from your Mac")).font(.system(size: 12)).foregroundStyle(muted)
            }
            Spacer(minLength: 8)
            Label(model.ready ? L("Bluetooth sẵn sàng", "Bluetooth ready") : L("Bluetooth chưa sẵn sàng", "Bluetooth unavailable"), systemImage: model.ready ? "checkmark.circle.fill" : "exclamationmark.circle").font(.system(size: 11)).foregroundStyle(model.ready ? green : Color.orange)
            Button{model.togglePower()}label:{
                Image(systemName:"power").font(.system(size:16)).frame(width:30,height:30)
                    .background(RoundedRectangle(cornerRadius:7).fill(violet.opacity(0.08)))
                    .contentShape(Rectangle())
            }.buttonStyle(.plain).foregroundStyle(violet).disabled(!model.powerActionReady)
                .help(model.powerTransition ?? (model.wantsOff ? L("Tắt loa","Power off") : L("Bật loa","Power on")))
                .accessibilityLabel(model.wantsOff ? L("Tắt loa","Power off") : L("Bật loa","Power on"))
            Button {
                // Present immediately, without the press-scale layout animation.
                model.scheduleOpen = false
                model.advanced.toggle()
            } label: {
                Image(systemName: "gearshape").font(.system(size: 16)).frame(width: 30, height: 30)
                    .background(RoundedRectangle(cornerRadius: 7).fill(violet.opacity(model.advanced ? 0.23 : 0.08)))
                    .contentShape(Rectangle())
            }.buttonStyle(.plain).foregroundStyle(violet).help(L("Cài đặt", "Settings"))
            .popover(isPresented: $model.advanced, arrowEdge: .bottom) { settingsPanel.preferredColorScheme(.dark) }

        }.padding(.horizontal, 22).frame(height: 58)
    }

    private var speakerPanel: some View {
        VStack(spacing: 8) {
            HStack { batteryRow; Spacer(minLength: 0) }
            Spacer(minLength: 2)
            speakerImageButton
            Text(model.activeClassic?.name ?? L("Chưa chọn loa", "No speaker selected"))
                .font(.system(size: 20, weight: .bold)).lineLimit(1).minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity)
            Spacer(minLength: 2)
            powerButton
        }.padding(14)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(LinearGradient(colors: speakerColors, startPoint: .topLeading, endPoint: .bottomTrailing))
                .allowsHitTesting(false)
        }
        .animation(.easeInOut(duration: 0.22), value: connected)
    }

    private var speakerColors: [Color] {
        [finishColor.opacity(connected ? 0.23 : 0.15), finishColor.opacity(0.14), Color.white.opacity(0.025)]
    }
    private var isBoom3: Bool {
        let name = AudioMatchPolicy.key(model.activeClassic?.name ?? "")
        return name.contains("boom") && !name.contains("megaboom") && !name.contains("hyperboom") && !name.contains("wonderboom")
    }
    private var speakerImageButton: some View {
        ZStack {
            speakerPowerImage
            if isBoom3 && appearanceState.loadedSpeakerPhoto == nil, let art = selectedArtwork,
               ApprovedSpeakerArt.ids.contains(selectedFinish.id) {
                let canvas = speakerCanvas
                let plus = SpeakerHotspotLayout.rect(image: art.size, canvas: canvas, up: true)
                let minus = SpeakerHotspotLayout.rect(image: art.size, canvas: canvas, up: false)
                volumeHotspot(true, size: plus.size).position(x: plus.midX, y: plus.midY).id(selectedFinish.id + "-up")
                volumeHotspot(false, size: minus.size).position(x: minus.midX, y: minus.midY).id(selectedFinish.id + "-down")
            } else if isBoom3 {
                VStack(spacing: 6) {
                    volumeHotspot(true, size: CGSize(width: 24, height: 24), visible: true)
                    volumeHotspot(false, size: CGSize(width: 24, height: 24), visible: true)
                }.position(x: speakerCanvas.width - 16, y: speakerCanvas.height / 2)
            }
            if let notice = speakerVolume.boundary {
                Text(notice).font(.system(size: 9, weight: .semibold)).foregroundStyle(.white)
                    .padding(4).background(violet, in: Capsule()).position(x: speakerCanvas.width / 2, y: speakerCanvas.height - 28.8).allowsHitTesting(false)
            }
        }.frame(width: speakerCanvas.width, height: speakerCanvas.height)
        .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(violet.opacity(speakerVolume.boundary == nil ? 0 : 1), lineWidth: 2).allowsHitTesting(false))
        .scaleEffect(speakerVolume.boundary == nil ? 1 : 1.04)
        .animation(.spring(response: 0.22, dampingFraction: 0.55), value: speakerVolume.boundary)
    }
    private func volumeHotspot(_ up: Bool, size: CGSize, visible: Bool = false) -> some View {
        VolumeHoldHotspot(up: up, enabled: connected && speakerVolume.canVolume && !grayscaleAppearance, visible: visible, size: size,
            step: { if model.confirmedConnected && !model.grayscaleAppearance && speakerVolume.canVolume { speakerVolume.step(up) } },
            canRepeat: {
                model.confirmedConnected && !model.grayscaleAppearance && speakerVolume.canVolume &&
                (up ? speakerVolume.volume < 1 : speakerVolume.volume > 0)
            })
            // While connected, an unavailable volume target must never fall through
            // to the underlying power button. When disconnected, tap the image to wake.
            .allowsHitTesting(connected)
    }
    private var speakerPowerImage: some View {
        Button { model.togglePower() } label: {
            SpeakerArt(connected: connected, isBoom3: isBoom3, finish: selectedFinish, photo: selectedArtwork, canvas: speakerCanvas)
                .colorMultiply(Color(white: grayscaleAppearance ? 0.45 : 1.0))
                .contentShape(Rectangle())
        }
        .buttonStyle(PressFeedback())
        .allowsHitTesting(model.powerActionReady)
        .help(model.wantsOff ? L("Bấm hình loa để tắt", "Click the speaker to turn it off") : L("Bấm hình loa để bật", "Click the speaker to turn it on"))
        .accessibilityLabel(model.wantsOff ? L("Tắt loa", "Power off") : L("Bật loa", "Power on"))
        .contextMenu {
            Button(L("Gửi lệnh bật loa", "Send power-on command")) { model.forcePower(true) }.disabled(!canAct)
            Button(L("Gửi lệnh tắt loa", "Send power-off command")) { model.forcePower(false) }.disabled(!canAct)
        }
    }

    private var batteryRow: some View {
        HStack(spacing: 5) {
            Button { model.announceBattery(media: media) } label: {
                HStack(spacing: 4) {
                    Image(systemName: "battery.75percent").foregroundStyle(model.battery == nil ? muted : green)
                    Text(model.battery.map { "\($0)%" } ?? "—").monospacedDigit().frame(minWidth: 34, alignment: .leading)
                }.contentShape(Rectangle())
            }.buttonStyle(PressFeedback()).disabled(model.vietnameseVoice ? (!model.ready || !connected || model.batteryVoicePending) : !canAct)
                .contextMenu { Button(L("Cập nhật pin BLE", "Refresh BLE battery")) { model.readLinkedBattery() }.disabled(!canAct || model.linkedID == nil) }
                .help(model.batteryUpdatedAt.map { L("Lần đọc gần nhất: \($0.formatted(date: .omitted, time: .shortened)). Bấm để cập nhật.", "Last read: \($0.formatted(date: .omitted, time: .shortened)). Click to refresh.") } ?? L("Bấm để cập nhật pin BLE", "Click to refresh BLE battery"))
            Button { appearanceState.chargePanelOpen.toggle() } label: {
                Image(systemName:"chart.bar.xaxis")
            }.buttonStyle(PressFeedback())
                .help(L("Quản lý pin","Battery management"))
                .popover(isPresented:$appearanceState.chargePanelOpen) { chargePanel }
        }.font(.system(size: 11))
    }
    private var chargePanel: some View {
        VStack(alignment:.leading,spacing:12) {
            HStack {
                Text(L("Quản lý pin","Battery management")).font(.headline)
                Spacer()
                Button { model.pollChargeInfo(force:true) } label: { Image(systemName:"arrow.clockwise") }
                    .buttonStyle(.borderless).help(L("Đọc lại pin","Refresh battery"))
                    .disabled(model.working || !model.confirmedConnected || !model.chargeSupported)
            }
            HStack(alignment:.center,spacing:14) {
                Text(model.battery.map{"\($0)%"} ?? "—").font(.system(size:34,weight:.semibold)).monospacedDigit()
                VStack(alignment:.leading,spacing:4) {
                    if let sample=model.freshChargeSample {
                        Text(String(format:"%.3f V",Double(sample.millivolts)/1000)).monospacedDigit()
                        Text(sample.plugged==true ? L("Đang sạc","Charging") : sample.plugged==false ? L("Đang dùng pin","On battery") : L("Chưa xác nhận trạng thái sạc","Charging state unknown"))
                    } else {
                        Text(L("Chưa có dữ liệu sạc mới","No fresh charging data"))
                    }
                }.font(.caption).foregroundStyle(.secondary)
                Spacer()
            }
            if !model.chargeSupported {
                Text(L("Cần BOOM 3 firmware 1.4.38 đã xác minh","Requires verified BOOM 3 firmware 1.4.38")).font(.caption).foregroundStyle(.secondary)
            }
            MacBatteryDashboard(samples:model.chargeSamples,tint:finishColor)
                .id(model.classicSelected)
            if model.freshChargeSample?.plugged == true {
                HStack {
                    Text(model.chargePower.map{String(format:L("Dòng sạc: ≈ %.0f mA","Charge current: ≈ %.0f mA"),$0.milliamps)} ?? L("Dòng sạc: —","Charge current: —"))
                    Spacer()
                    Text(model.chargePower?.watts.map{String(format:L("Công suất: ≈ %.2f W","Power: ≈ %.2f W"),$0)} ?? L("Công suất: —","Power: —"))
                }.font(.caption).monospacedDigit()
                Text(L("Ước tính từ tốc độ tăng % pin, không phải dòng USB đo trực tiếp.","Estimated from SOC gain, not measured USB current.")).font(.caption2).foregroundStyle(.secondary)
            }
        }.padding(16).frame(width:420).onAppear{model.pollChargeInfo(force:true)}
    }

    private var powerButton: some View {
        Button { model.togglePower() } label: {
            HStack(spacing: 7) {
                ZStack {
                    Image(systemName: "power").font(.system(size: 17))
                }.frame(width: 20, height: 20)
                Text(model.powerTransition ?? (model.wantsOff ? L("Tắt loa", "Power off") : L("Bật loa", "Power on"))).font(.system(size: 14, weight: .medium)).lineLimit(1)
            }.frame(maxWidth: .infinity).frame(height: 35).foregroundStyle(.white)
                .background {
                    RoundedRectangle(cornerRadius: 8).fill(Color(nsColor: chromeColor))
                        .overlay(RoundedRectangle(cornerRadius: 8).fill(LinearGradient(colors: [finishColor.opacity(model.wantsOff ? 0.20 : 0.36), SpeakerFinish.color(themeCap).opacity(0.24)], startPoint: .top, endPoint: .bottom)))
                }

        }.buttonStyle(PressFeedback()).allowsHitTesting(model.powerActionReady)
        .contextMenu {
            Button(L("Gửi lệnh bật loa", "Send power-on command")) { model.forcePower(true) }.disabled(!canAct)
            Button(L("Gửi lệnh tắt loa", "Send power-off command")) { model.forcePower(false) }.disabled(!canAct)
        }
        .help(L("Nguồn và kết nối Mac là hai trạng thái riêng. Bấm chuột phải để chọn lệnh bật/tắt nếu trạng thái chưa rõ.", "Power and Mac connection are separate states. Right-click to send an explicit power command if uncertain."))
    }

    private var pairedContent: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                heading(L("Thiết bị đã ghép đôi", "Paired devices"), "link")
                Spacer()
                Button {
                    if model.scanning { model.stopScan() } else { model.scan() }
                } label: { Image(systemName: model.scanning ? "stop.circle" : "arrow.clockwise") }
                .buttonStyle(PressFeedback())
                .disabled(model.working || model.actionCooling || !model.ready)
                .help(L("Quét hoặc dừng quét", "Start or stop scan"))
            }
            if model.classic.isEmpty && model.otherAudio.isEmpty {
                Text(L("Chưa thấy loa UE đã ghép đôi.", "No paired UE speakers found.")).font(.caption).foregroundStyle(.secondary)
            } else {
                ScrollView {
                    VStack(spacing: 4) {
                        ForEach(model.classic) { d in
                            PairedSpeakerRow(speaker: d, isSelected: d.id == model.classicSelected, connected: model.isConnected(d), isBusy: model.working) {
                                model.selectClassic(d)
                            }
                        }
                        ForEach(model.otherAudio) { d in
                            HStack(spacing: 7) { Image(systemName: "hifispeaker"); Circle().fill(model.isConnected(d) ? green : Color.gray).frame(width: 6, height: 6); Text(d.name).lineLimit(1); Spacer() }.font(.system(size: 12)).foregroundStyle(muted).padding(.horizontal, 9).padding(.vertical, 7).help(L("Loa Bluetooth thường; không hỗ trợ giao thức UE", "Other Bluetooth speaker; UE protocol not supported"))
                        }
                    }.padding(.trailing, 9)
                        .background(RoundedOverlayScroller().frame(width: 0, height: 0).allowsHitTesting(false))
                }.frame(maxHeight: 100)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
            }
        }
    }
    private var pairedPanel: some View { pairedContent.card() }

    private var infoPanel: some View {
        VStack(alignment: .leading, spacing: 6) {
            heading(L("Thông tin thiết bị", "Device information"), "info.circle"); Divider()
            info("BLE", model.linkedID == nil ? L("Chưa xác minh", "Not verified") : L("Đã lưu liên kết", "Link saved"), icon: "antenna.radiowaves.left.and.right")
            Divider()
            HStack(spacing: 8) {
                Image(systemName: "link").frame(width: 15).foregroundStyle(.secondary)
                Text("Classic").fixedSize(); Spacer(minLength: 4)
                if model.activeClassic != nil && !connected {
                    Button { model.connectClassic() } label: { classicStatusLabel }
                        .buttonStyle(PressFeedback()).disabled(!canAct)
                        .help(L("Bấm trạng thái để kết nối Classic", "Click status to connect Classic"))
                        .accessibilityLabel(model.powerStatus + L(" · Kết nối", " · Connect"))
                } else { classicStatusLabel }
            }.font(.system(size: 12))
            Divider()
            info("MAC", model.activeClassic?.id.uppercased().replacingOccurrences(of: "-", with: ":") ?? "—", icon: "number")
            Divider()
            pairedContent
            Spacer(minLength: 0)
        }.card()
    }
    private var classicStatusLabel: some View {
        HStack(spacing: 4) {
            Circle().fill(connected ? green : model.powerEvidence == .onRequested || model.wakeSent ? Color.orange : Color.gray).frame(width: 6, height: 6)
            Text(model.activeClassic == nil ? L("Chưa chọn", "Not selected") : model.powerStatus)
                .foregroundStyle(connected ? green : muted).lineLimit(1).minimumScaleFactor(0.65)
        }
    }

    private var quickPanel: some View {
        VStack(alignment: .leading, spacing: 4) {
            heading(L("Tác vụ nhanh", "Quick actions"), "bolt"); Divider()
            HStack(spacing: 8) {
                Label(L("Tự động kết nối", "Auto-connect"), systemImage: "link"); Spacer()
                Toggle(L("Tự động kết nối", "Auto-connect"), isOn: $model.autoConnect).labelsHidden().toggleStyle(.switch).controlSize(.small)
            }.font(.system(size: 11))
            Divider()
            HStack(spacing: 8) {
                Label(L("Tự bật loa khi mở app", "Wake speaker on launch"), systemImage: "power.circle")
                Spacer(minLength: 4)
                Toggle(L("Tự bật loa khi mở app", "Wake speaker on launch"), isOn: $model.autoWakeOnLaunch)
                    .labelsHidden().toggleStyle(.switch).controlSize(.small)
            }.font(.system(size: 11))
                .help(L("Áp dụng từ lần mở ứng dụng tiếp theo, chỉ với loa đã chọn; không tự bật lại khi bạn tắt loa.", "Applies on the next app launch, only to the selected speaker; never wakes it again after manual power-off."))
            Divider()
            HStack(spacing: 8) {
                Label(L("Khởi động cùng hệ thống", "Launch at login"), systemImage: "power")
                Spacer(minLength: 4)
                Toggle(L("Khởi động cùng hệ thống", "Launch at login"), isOn: Binding(get: { startupPreferences.requested }, set: { startupPreferences.setLoginItem($0) }))
                    .labelsHidden().toggleStyle(.switch).controlSize(.small)
            }.font(.system(size: 11))
                .help(L("Mở UE Boom Control khi đăng nhập macOS.", "Open UE Boom Control when you sign in to macOS."))
            if startupPreferences.status == .requiresApproval {
                Button(L("Cho phép trong Login Items", "Allow in Login Items")) { SMAppService.openSystemSettingsLoginItems() }
                    .buttonStyle(.plain).font(.caption2).foregroundStyle(violet)
            }
            if !startupPreferences.message.isEmpty {
                Text(startupPreferences.message).font(.caption2).foregroundStyle(.orange).lineLimit(1)
                    .help(startupPreferences.message)
            }
            Divider()
            HStack(spacing: 8) {
                Label(L("Ẩn khi khởi động", "Start hidden"), systemImage: "eye.slash")
                Spacer(minLength: 4)
                Toggle(L("Ẩn khi khởi động", "Start hidden"), isOn: $startHidden)
                    .labelsHidden().toggleStyle(.switch).controlSize(.small)
            }.font(.system(size: 11))
                .help(L("Ẩn cửa sổ khi mở app; mở lại từ biểu tượng trên thanh menu.", "Hide the window on launch; reopen from the menu bar icon."))
            Divider()
            soundRow
            Divider()
            timerRow
            Divider()
            HStack(spacing: 6) {
                Label(L("Loa đọc mức pin", "Speak battery level"), systemImage: "speaker.wave.2")
                Spacer(minLength: 4)
                Button(model.batteryVoicePending ? L("Đang đọc…","Reading…") : L("Đọc", "Read")) { model.announceBattery(media: media) }.buttonStyle(PressFeedback()).foregroundStyle(violet).disabled(model.vietnameseVoice ? (!model.ready || !connected || model.batteryVoicePending) : !canAct)
            }.font(.system(size: 12)).frame(height: 19)
            Spacer(minLength: 0)
        }.card()
    }

    private var soundRow: some View {
        HStack(spacing: 6) {
            Label(L("Âm báo bật/tắt", "Power sounds"), systemImage: "bell")
            Spacer(minLength: 4)
            Menu {
                Button(L("Bật âm báo", "Enable sounds")) { model.setSpeakerSound(true) }
                Button(L("Tắt âm báo", "Disable sounds")) { model.setSpeakerSound(false) }
                Button(L("Đọc trạng thái âm báo", "Read sound state")) { model.readSpeakerSound() }
                Button(L("Thử âm báo", "Test sound")) { model.testSpeakerSound() }
            } label: { Text(SoundCommandPlan.label(model.soundRequest)).font(.system(size: 11)).foregroundStyle(violet) }
                // Queue a user request behind an active transaction instead of dimming the menu.
                .menuStyle(.borderlessButton).fixedSize()
                .disabled(!model.ready || model.activeClassic == nil)
                .transaction { $0.animation = nil }
        }.font(.system(size: 12)).help(L("Âm báo qua RFCOMM; xác minh ACK và đọc lại trạng thái thật.", "RFCOMM sound setting with matching ACK and independent readback."))
    }

    private var timerRow: some View {
        HStack(spacing: 6) {
            Label(L("Lịch tự động", "Schedules"), systemImage: "timer")
            Spacer(minLength: 4)
            Button { model.advanced = false; model.scheduleOpen.toggle() } label: {
                HStack(spacing: 4) {
                    Text(model.nextTimer.map { $0.action.displayName + " · " + $0.due.formatted(date: .omitted, time: .shortened) } ?? L("Cài đặt", "Settings"))
                        .lineLimit(1).minimumScaleFactor(0.75)
                    Image(systemName: "chevron.right").font(.system(size: 9))
                }
            }.buttonStyle(PressFeedback()).foregroundStyle(violet)
                .popover(isPresented: $model.scheduleOpen, arrowEdge: .bottom) { schedulePanel.preferredColorScheme(.dark) }
        }.font(.system(size: 12)).frame(height: 19)
    }

    private var settingsPanel: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                heading(L("Cài đặt", "Settings"), "gearshape"); Spacer()
                Text(appVersionLabel).font(.caption.monospacedDigit()).foregroundStyle(muted).textSelection(.enabled)
                Button { appearanceState.expanded = false; appearanceState.advancedExpanded = false; model.advanced = false } label: { Image(systemName: "xmark.circle.fill").font(.system(size: 17)) }.buttonStyle(PressFeedback()).foregroundStyle(muted)
            }
            Divider()
            HStack {
                Text(L("Ngôn ngữ", "Language")); Spacer()
                Picker(L("Ngôn ngữ", "Language"), selection: $language) { ForEach(ExtraUILanguage.choices.map { $0.0 }, id: \.self) { code in Text(ExtraUILanguage.name(code)).tag(code) } }.labelsHidden().frame(width: 150)
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    appUpdateSettings
                    Button {
                        appearanceState.expanded.toggle()
                        // Opening the picker only displays bundled small thumbnails.
                    } label: {
                        HStack { Label(L("Màu và phiên bản loa", "Speaker finish"), systemImage: "paintpalette"); Spacer(); Text(selectedFinish.name).foregroundStyle(muted); Image(systemName: appearanceState.expanded ? "chevron.up" : "chevron.down") }.padding(9)
                    }.buttonStyle(PressFeedback()).background(RoundedRectangle(cornerRadius: 8).fill(panel))
                    if appearanceState.expanded { appearanceSettings }
                    speakerSizeSettings
                    speakerEQSettings
                    speakerVoiceSettings
                    musicLEDSettings
                    advancedSettings
                    aboutSettings
                }.padding(2)
            }.frame(height: captureMode && captureArg("--page") == "settings-full" ? 1000 : 480)
        }.padding(16).frame(width: 460)
            .background {
                // A lightweight fixed gradient avoids recompositing a large
                // blurred speaker image behind native controls on every poll.
                LinearGradient(colors: [Color(nsColor: chromeColor), SpeakerFinish.color(themeCap).opacity(0.42), Color(white: 0.07)],
                               startPoint: .topLeading, endPoint: .bottomTrailing)
            }
            .tint(violet).environment(\.speakerAccent, violet)
            .transaction { $0.animation = nil }
            .onDisappear { appearanceState.expanded = false; appearanceState.advancedExpanded = false; appearanceState.eqExpanded = false }
    }
    private var appUpdateSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button { appUpdater.start() } label: {
                HStack {
                    Label(L("Cập nhật ứng dụng", "Update app"), systemImage: "arrow.triangle.2.circlepath")
                    Spacer()
                    if appUpdater.busy { ProgressView().controlSize(.small) }
                    else { Image(systemName: "arrow.down.circle") }
                }.padding(9)
            }.buttonStyle(PressFeedback()).disabled(appUpdater.busy || captureMode)
            if !appUpdater.message.isEmpty {
                Text(appUpdater.message).font(.caption).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
            }
        }.background(RoundedRectangle(cornerRadius: 8).fill(panel))
    }
    private var advancedSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button { appearanceState.advancedExpanded.toggle() } label: {
                HStack {
                    Label(L("Cài đặt nâng cao", "Advanced settings"), systemImage: "slider.horizontal.3")
                    Spacer()
                    Image(systemName: (appearanceState.advancedExpanded || (captureMode && captureArg("--page") == "settings-advanced")) ? "chevron.up" : "chevron.down")
                }.padding(9)
            }.buttonStyle(PressFeedback()).background(RoundedRectangle(cornerRadius: 8).fill(panel))
            if appearanceState.advancedExpanded || (captureMode && captureArg("--page") == "settings-advanced") {
                bluetoothSettings
                speakerInformationSettings
                diagnosticsSettings
            }
        }
    }
    private var speakerSizeSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Label(L("Kích thước ảnh loa", "Speaker image size"), systemImage: "arrow.up.left.and.arrow.down.right")
                Spacer()
                Text("\(speakerImagePercent)%").monospacedDigit().foregroundStyle(muted)
            }
            Picker(L("Kích thước ảnh loa", "Speaker image size"), selection: $speakerImageSize) {
                ForEach(SpeakerImageSizing.options, id: \.self) { percent in
                    Text("\(percent)%").tag(percent)
                }
            }.pickerStyle(.segmented).labelsHidden()
            Text(L("Thay đổi ngay; ảnh giữ đúng tỷ lệ. Kích thước lớn mở rộng cửa sổ theo chiều dọc.", "Applies immediately; preserves aspect ratio. Larger sizes extend the window vertically."))
                .font(.caption2).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
        }.padding(9).background(RoundedRectangle(cornerRadius: 8).fill(panel))
    }
    private var appVersionLabel: String {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "—"
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "—"
        return "v\(version) (\(build))"
    }
    private var aboutSettings: some View {
        VStack(alignment: .leading, spacing: 10) {
            heading(L("Giới thiệu", "About"), "info.circle")
            Divider()
            HStack {
                Text("UE Boom Control").fontWeight(.semibold)
                Spacer()
                Text(appVersionLabel).monospacedDigit().foregroundStyle(muted).textSelection(.enabled)
            }
            HStack {
                Label("GitHub", systemImage: "chevron.left.forwardslash.chevron.right")
                Spacer()
                Link(destination: URL(string: "https://github.com/trisanghy")!) {
                    HStack(spacing: 5) {
                        Text("github.com/trisanghy")
                        Image(systemName: "arrow.up.right").font(.caption2)
                    }
                }.foregroundStyle(violet)
            }
            HStack {
                Label(L("Trang chủ", "Website"), systemImage: "globe")
                Spacer()
                Link(destination: URL(string: "https://trisanghy.github.io/")!) {
                    HStack(spacing: 5) {
                        Text("trisanghy.github.io")
                        Image(systemName: "arrow.up.right").font(.caption2)
                    }
                }.foregroundStyle(violet)
            }
        }.font(.system(size: 12)).padding(9).background(RoundedRectangle(cornerRadius: 8).fill(panel))
    }
    private var appearanceSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            heading(L("Màu và phiên bản loa", "Speaker finish"), "paintpalette")
            Text(L("20 ảnh PNG đã duyệt. Ảnh nhỏ có sẵn trong app. Mở app chỉ tải ảnh gốc nếu chưa có trên máy; đổi mẫu tải ảnh mới và xóa ảnh gốc cũ sau khi lưu thành công. Ảnh AI chỉ là minh họa.", "20 approved transparent PNGs. Thumbnails are bundled. On launch, the original is downloaded only if missing on disk; switching finishes replaces the old original after a successful save. AI imagery is illustrative."))
                .font(.caption).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
            HStack {
                Button(L("Nhập ảnh loa thật…", "Import real speaker photo…")) { importSpeakerPhoto() }.buttonStyle(.bordered)
                if appearanceState.loadedSpeakerPhoto != nil { Button(L("Dùng hình dựng", "Use render")) { chooseFinish(selectedFinish) }.buttonStyle(.borderless) }
            }
            Button(L("Tải lại ảnh đã chọn", "Retry selected image")) { appearanceState.loadProduct(selectedFinish.id, retry: true) }.buttonStyle(.borderless)
            if !appearanceState.photoMessage.isEmpty { Text(appearanceState.photoMessage).font(.caption).foregroundStyle(muted) }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 6), count: 4), spacing: 6) {
                ForEach(SpeakerFinish.ordered) { finish in
                    Button { chooseFinish(finish) } label: {
                        VStack(spacing: 2) {
                            ProductPhotoPreview(image: ApprovedSpeakerArt.thumbnail(finish.id)).frame(width: 64,height: 85)
                            Text(finish.name).font(.system(size: 9, weight: .medium)).lineLimit(2).multilineTextAlignment(.center).frame(height: 24)
                            Text(appearanceState.failedPhotos.contains(finish.id) ? L("Lỗi tải ảnh lớn", "Full image unavailable") : L("Ảnh đã duyệt", "Approved art")).font(.system(size: 8)).foregroundStyle(muted)
                        }.frame(maxWidth: .infinity).padding(4)
                            .background(RoundedRectangle(cornerRadius: 7).fill(violet.opacity(finish.id == selectedFinish.id && appearanceState.loadedSpeakerPhoto == nil ? 0.23 : 0.04)))

                    }.buttonStyle(PressFeedback()).accessibilityLabel(finish.name)
                }
            }
            Link(L("Tham khảo myBOOM Studio chính thức", "Official myBOOM Studio reference"), destination: URL(string: "https://news.logitech.com/press-releases/news-details/2019/Personalize-Your-Ultimate-Ears-Speaker-with-myBOOM-Studio/default.aspx")!)
                .font(.caption)
        }.padding(9).background(RoundedRectangle(cornerRadius: 8).fill(panel))
    }
    private var schedulePanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                heading(L("Lịch tự động", "Schedules"), "calendar.badge.clock"); Spacer()
                Button { model.scheduleOpen = false } label: { Image(systemName: "xmark.circle.fill").font(.system(size: 17)) }.buttonStyle(PressFeedback()).foregroundStyle(muted)
            }
            Divider()
            ScrollView { timerSettings.padding(2) }.frame(height: 460)
        }.padding(16).frame(width: 480).background(themedBackground).tint(violet).environment(\.speakerAccent, violet)
    }
    private var timerSettings: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(L("Loa: ", "Speaker: ") + (model.activeClassic?.name ?? L("Chưa chọn", "Not selected"))).font(.caption).foregroundStyle(muted)
                Spacer()
                Text(L("\(model.schedules.filter { $0.enabled }.count) đang bật", "\(model.schedules.filter { $0.enabled }.count) enabled")).font(.caption).foregroundStyle(muted)
            }
            scheduleEditor
            Divider()
            HStack { Text(L("Lịch đã lưu", "Saved schedules")).fontWeight(.semibold); Spacer(); Text(L("\(model.schedules.count) lịch", "\(model.schedules.count) schedules")).foregroundStyle(muted) }
            if model.schedules.isEmpty { Text(L("Chưa có lịch. Thêm lịch ở trên để bắt đầu.", "No schedules yet. Add one above.")).foregroundStyle(muted).padding(.vertical, 8) }
            ForEach(model.schedules.sorted { $0.due < $1.due }) { job in scheduleRow(job) }
            Text(L("Giữ app mở và Mac thức. Lịch lưu qua lần mở lại; quá 5 phút sẽ bỏ qua lượt cũ. Lịch âm lượng loa dùng RFCOMM trực tiếp; lịch âm lượng Mac dùng đầu ra hệ thống hiện tại, kể cả Bluetooth. Lịch Mac cũ cũng theo đầu ra hiện tại. Phát, Tạm dừng và Phát / tạm dừng chỉ chạy khi loa đã chọn là đầu ra mặc định.", "Keep the app open and Mac awake. Schedules persist; missed runs older than five minutes are skipped. Speaker volume uses direct RFCOMM; Mac volume uses the current system output, including Bluetooth. Play, Pause and Play/Pause require the selected speaker as the default output.")).font(.caption2).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
        }.font(.system(size: 12))
    }
    private var scheduleEditor: some View {
        VStack(alignment: .leading, spacing: 11) {
            HStack { Text(model.editingSchedule == nil ? L("Thêm lịch", "Add schedule") : L("Sửa lịch", "Edit schedule")).font(.system(size: 14, weight: .semibold)); Spacer(); if model.editingSchedule != nil { Button(L("Hủy sửa", "Cancel edit")) { model.resetScheduleDraft() }.buttonStyle(.borderless) } }
            HStack {
                Label(L("Hành động", "Action"), systemImage: model.scheduleAction.icon); Spacer()
                Picker(L("Hành động", "Action"), selection: $model.scheduleAction) { ForEach(TimerAction.allCases, id: \.self) { action in Text(action.displayName).tag(action) } }.labelsHidden().frame(width: 218)
            }
            if model.scheduleAction.hasAmount {
                HStack { Text(model.scheduleAction.isSetVolume ? L("Mức âm lượng", "Volume level") : L("Thay đổi (điểm %)", "Change (percentage points)")); Spacer(); Stepper("\(model.scheduleAmount)%", value: $model.scheduleAmount, in: (model.scheduleAction.isSetVolume ? 0 : 1)...100).fixedSize() }
            }
            Divider()
            HStack {
                Label(L("Thời gian", "Time"), systemImage: "clock"); Spacer()
                DatePicker(L("Thời gian", "Time"), selection: $model.timerDraft, displayedComponents: model.scheduleDays.isEmpty ? [.date, .hourAndMinute] : [.hourAndMinute]).labelsHidden().datePickerStyle(.compact)
            }
            HStack(spacing: 5) {
                Text(L("Lặp", "Repeat")).foregroundStyle(muted); Spacer()
                Button(L("Một lần", "Once")) { model.scheduleDays = [] }.buttonStyle(.bordered)
                Button(L("T2–T6", "Mon–Fri")) { model.scheduleDays = Set(2...6) }.buttonStyle(.bordered)
                Button(L("Hằng ngày", "Daily")) { model.scheduleDays = Set(1...7) }.buttonStyle(.bordered)
            }.controlSize(.small)
            HStack(spacing: 5) {
                ForEach([2,3,4,5,6,7,1], id: \.self) { day in
                    Button { if model.scheduleDays.contains(day) { model.scheduleDays.remove(day) } else { model.scheduleDays.insert(day) } } label: {
                        Text(day == 1 ? L("CN", "Sun") : L("T\(day)", ["", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"][day])).font(.system(size: 12, weight: .medium)).frame(maxWidth: .infinity).frame(height: 28)
                            .background(RoundedRectangle(cornerRadius: 6).fill(model.scheduleDays.contains(day) ? violet.opacity(0.8) : Color.white.opacity(0.06)))
                    }.buttonStyle(PressFeedback()).accessibilityLabel(day == 1 ? L("Chủ nhật", "Sunday") : L("Thứ \(day)", ["", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"][day]))
                }
            }
            if model.scheduleDays.isEmpty {
                HStack { Text(L("Hẹn nhanh", "Quick timer")); Spacer(); Menu(L("Chọn thời lượng", "Choose duration")) { ForEach([15,30,60,120,180,360,720,1440,2880,4320,10080], id: \.self) { minutes in Button(minutes < 60 ? L("\(minutes) phút", "\(minutes) min") : minutes < 1440 ? L("\(minutes / 60) giờ", "\(minutes / 60) h") : L("\(minutes / 1440) ngày", "\(minutes / 1440) d")) { model.timerDraft = Date().addingTimeInterval(Double(minutes * 60)) } } } }
            }
            Button { model.saveSchedule() } label: { Label(model.editingSchedule == nil ? L("Thêm lịch", "Add schedule") : L("Lưu thay đổi", "Save changes"), systemImage: model.editingSchedule == nil ? "plus" : "checkmark").frame(maxWidth: .infinity).padding(.vertical, 4) }.buttonStyle(.borderedProminent).disabled(model.activeClassic == nil && !model.scheduleAction.isMacVolume)
            if !model.scheduleMessage.isEmpty { Text(model.scheduleMessage).font(.caption).foregroundStyle(muted) }
        }.padding(12).background(RoundedRectangle(cornerRadius: 10).fill(panel))
    }
    private func scheduleRow(_ job: ScheduledJob) -> some View {
        HStack(spacing: 10) {
            Image(systemName: job.action.icon).font(.system(size: 15)).foregroundStyle(violet).frame(width: 32, height: 32).background(violet.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 4) {
                Text(job.action.displayName + (job.action.hasAmount ? " · \(job.amount)%" : "")).fontWeight(.medium)
                Text(job.due.formatted(date: .abbreviated, time: .shortened) + " · " + job.repeatLabel).font(.caption).foregroundStyle(muted)
                Text(job.action.isMacVolume ? L("Đầu ra hiện tại của Mac", "Current Mac output") : job.targetName).font(.caption2).foregroundStyle(muted)
                if let result = job.lastResult { Text(result).font(.caption2).foregroundStyle(muted).lineLimit(2) }
            }
            Spacer(minLength: 4)
            Toggle(L("Bật lịch", "Enable schedule"), isOn: Binding(get: { model.schedules.first { $0.id == job.id }?.enabled ?? false }, set: { model.setScheduleEnabled(job.id, $0) })).labelsHidden().toggleStyle(.switch).controlSize(.small)
            Button { model.editSchedule(job) } label: { Image(systemName: "pencil") }.buttonStyle(PressFeedback()).disabled(!job.action.isMacVolume && job.target != model.classicSelected).help(L("Sửa lịch", "Edit schedule"))
            Button { model.removeSchedule(job.id) } label: { Image(systemName: "trash") }.buttonStyle(PressFeedback()).foregroundStyle(muted).help(L("Xóa lịch", "Delete schedule"))
        }.padding(9).background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 8))
    }
    private var bluetoothSettings: some View {
        VStack(alignment: .leading, spacing: 10) {
            heading("Bluetooth", "antenna.radiowaves.left.and.right")
            Divider()
            Text(L("MAC Bluetooth của Mac đã ghép đôi", "Paired Mac Bluetooth address")).font(.caption).foregroundStyle(muted)
            HStack(spacing: 8) {
                TextField(L("MAC của Mac", "Mac Bluetooth address"), text: $model.mac).textFieldStyle(.roundedBorder).font(.system(.caption, design: .monospaced))
                Button(L("Lấy từ Mac", "Get from Mac")) { model.autoMAC() }.frame(width: 104)
            }.disabled(model.working)
            Divider()
            Text(model.linkedID == nil ? L("BLE chưa xác minh · tự tìm đúng loa", "BLE unverified · automatic discovery") : L("BLE đã xác minh", "BLE verified"))
            bleActions
            Text(L("Tự xác minh địa chỉ loa từ gói BLE đã biết, không chọn thiết bị ngẫu nhiên.", "Verify the selected speaker from a known BLE packet layout; never guess a radio.")).font(.caption2).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
        }.font(.system(size: 12)).controlSize(.regular).card().fixedSize(horizontal: false, vertical: true)
    }
    private var speakerInformationSettings: some View {
        VStack(alignment: .leading, spacing: 8) {
            heading(L("Thông tin loa", "Speaker information"), "info.circle")
            ForEach(["Name","Model","Color","Serial","Production","Firmware","Revision"], id: \.self) { key in
                if let value = model.mobileInfo[key] {
                    HStack { Text(key); Spacer(); Text(value).textSelection(.enabled).multilineTextAlignment(.trailing) }
                }
            }
            Button(L("Đọc thông tin loa", "Read speaker information")) { model.readMobileInfo() }
        }.font(.system(size: 12)).disabled(model.working || !model.confirmedConnected).padding(9).background(RoundedRectangle(cornerRadius: 8).fill(panel))
    }
    private var speakerEQSettings: some View {
        VStack(alignment:.leading,spacing:8){
            Button{
                appearanceState.eqExpanded.toggle()
            }label:{
                HStack{
                    heading(L("EQ của loa","Speaker EQ"),"slider.horizontal.3")
                    Spacer()
                    Image(systemName:appearanceState.eqExpanded ? "chevron.up":"chevron.down")
                }.contentShape(Rectangle())
            }.buttonStyle(.plain)
            if appearanceState.eqExpanded || (captureMode && ["speaker-eq","settings-full"].contains(captureArg("--page") ?? "")){
                MacCustomEQPanel(model:model).id(model.classicSelected)
            }
        }.font(.system(size:12)).padding(9).background(RoundedRectangle(cornerRadius:8).fill(panel))
        .onDisappear{appearanceState.eqExpanded=false}
    }
    private var musicLEDSettings: some View {
        VStack(alignment:.leading,spacing:8){
            Toggle(isOn: Binding(get:{ model.ledWanted },set:{ model.setMusicLED($0) })){
                Label(L("Đèn theo nhạc","Music LED"),systemImage:"lightbulb")
            }.toggleStyle(.switch).disabled(!model.ledWanted && (!model.ledSupported || !model.confirmedConnected || model.ledInFlight))
        }.font(.system(size:12)).padding(9).background(RoundedRectangle(cornerRadius:8).fill(panel))
    }
    private var speakerVoiceSettings: some View {
        HStack {
            Label(L("Ngôn ngữ loa","Speaker language"), systemImage: "speaker.wave.2")
            Spacer()
            Button {
                model.mobileVoicePickerOpen = true
                model.readMobileVoice()
            } label: {
                HStack(spacing: 4) {
                    Text(model.currentMobileVoiceName)
                    Image(systemName: "chevron.right").font(.system(size: 9))
                }.foregroundStyle(violet)
            }.buttonStyle(PressFeedback())
                .disabled(!model.mobileVoiceWritable || model.working || !model.confirmedConnected)
                .popover(isPresented: $model.mobileVoicePickerOpen) {
                    speakerVoicePickerContent
                }
        }.font(.system(size: 12)).padding(9).background(RoundedRectangle(cornerRadius: 8).fill(panel))

    }
    private var speakerVoicePickerContent: some View {
    VStack(alignment: .leading, spacing: 10) {
        Text(L("Ngôn ngữ loa","Speaker language")).font(.headline)
        if let p = model.voiceProgress {
            Text(L("Đang tải gói ngôn ngữ","Downloading voice pack") + " · \(p)%")
            ProgressView(value:Double(p),total:100)
        } else {
            Button { model.selectVietnameseVoice(media) } label: {
                HStack { Text("Tiếng Việt"); Spacer(); if model.vietnameseVoice { Image(systemName:"checkmark") } }
            }.buttonStyle(.plain)
        }
        if model.voiceError { Text(L("Chưa tải được gói ngôn ngữ","Voice pack download failed")).font(.caption) }
        if model.working { ProgressView().controlSize(.small) }
        else if model.mobileVoiceChoices.isEmpty {
            Text(L("Chưa đọc được ngôn ngữ loa","Speaker language unavailable")).font(.caption)
            Button(L("Đọc lại","Retry")) { model.readMobileVoice() }
        } else {
            ForEach(model.mobileVoiceChoices, id: \.self) { index in
                Button {
                    model.mobileVoicePickerOpen = false
                    model.setMobileVoice(index)
                } label: {
                    HStack {
                        Text(MobileLegacyPlan.languages[index]); Spacer()
                        if !model.vietnameseVoice && model.mobileInfo["VoiceLanguage"] == String(index) { Image(systemName: "checkmark") }
                    }
                }.buttonStyle(.plain)
            }
        }
    }.padding(14).frame(width: 220)
    }
    private var diagnosticsSettings: some View {
        VStack(alignment: .leading, spacing: 9) {
            heading(L("Chẩn đoán & quyền", "Diagnostics & permissions"), "wrench.and.screwdriver")
            Divider()
            Toggle(L("Nhật ký chẩn đoán", "Diagnostic logging"), isOn: $model.diagnosticsEnabled).toggleStyle(.switch).tint(violet)
            Text(L("Mặc định tắt mỗi lần mở app. Bật khi cần kiểm tra lỗi; tắt sẽ xóa nhật ký trong bộ nhớ.", "Off at every launch. Enable for troubleshooting; disabling clears the in-memory log.")).font(.caption2).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
            if model.diagnosticsEnabled {
                HStack { Text(L("Nhật ký Bluetooth / Media", "Bluetooth / media log")); Spacer(); Button(L("Sao chép", "Copy")) { model.copyLog() }.frame(width: 104).disabled(model.logs.isEmpty) }
            }
            Divider()
            HStack { Text(L("Thao tác hiện tại", "Current operation")); Spacer(); Button(L("Hủy", "Cancel")) { model.cancelCurrent() }.frame(width: 104).disabled(!model.busy && !model.scanning && !model.classicBusy) }
            Divider()
            HStack { Text(L("Điều khiển media", "Media control")); Spacer(); Button(L("Kiểm tra", "Check")) { media.checkHelper() }.frame(width: 104) }
            Text(media.helperStatus).font(.caption).foregroundStyle(muted).fixedSize(horizontal: false, vertical: true)
            Text(model.status).font(.caption2).foregroundStyle(muted).lineLimit(3, reservesSpace: true).frame(maxWidth: .infinity, alignment: .leading).textSelection(.enabled)
            Text(media.message + L("\nLoa: ", "\nSpeaker: ") + speakerVolume.message + "\nMac: " + macVolume.message).font(.caption2).foregroundStyle(muted).lineLimit(7, reservesSpace: true).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
        }.font(.system(size: 12)).controlSize(.regular).card().fixedSize(horizontal: false, vertical: true)
    }

    private var blePicker: some View {
        Picker("BLE", selection: Binding<UUID?>(get: { model.selected }, set: { id in if let d = model.devices.first(where: { $0.id == id }) { model.select(d) } else { model.selected = nil } })) { Text(L("Chọn BLE", "Select BLE")).tag(nil as UUID?); ForEach(model.visible) { d in Text(d.name + (d.rssi.map { " · \($0) dBm" } ?? "") + " · " + String(d.id.uuidString.prefix(8))).tag(Optional(d.id)) } }.disabled(model.working)
    }

    private var bleActions: some View {
        VStack(spacing: 7) {
            HStack(spacing: 8) {
                Button { model.verifyLink() } label: { Text(L("Tự xác minh BLE", "Auto-verify BLE")).frame(maxWidth: .infinity) }.disabled(model.working || model.scanning || model.activeClassic == nil || !model.ready)
                Button { UserDefaults.standard.removeObject(forKey: "verifiedBLE." + model.classicSelected); UserDefaults.standard.removeObject(forKey: "mobileBLEProof." + model.classicSelected); model.selected = nil; model.battery = nil; model.say(L("Đã bỏ liên kết BLE.", "BLE link removed.")) } label: { Text(L("Bỏ liên kết", "Unlink")).frame(maxWidth: .infinity) }.disabled(model.working || model.activeClassic == nil)
            }
            HStack { Text(L("Cài đặt hệ thống", "System Settings")); Spacer(); Button("Bluetooth macOS") { if let url = URL(string: "x-apple.systempreferences:com.apple.BluetoothSettings") { NSWorkspace.shared.open(url) } } }
        }.buttonStyle(.bordered)
    }

    private func mediaKey(_ icon: String, _ title: String, _ code: Int, primary: Bool = false) -> some View {
        Button { media.send(code) } label: {
            Image(systemName: icon).font(.system(size: primary ? 18 : 15, weight: .semibold))
                .frame(width: primary ? 42 : 34, height: primary ? 42 : 34)
                .background(Circle().fill(primary ? violet.opacity(0.85) : Color.white.opacity(0.06)))
        }.buttonStyle(PressFeedback()).help(title).accessibilityLabel(title)
    }
    private func volumeGroup(_ title: String, controller: any VolumeBarControl, left: Bool) -> some View {
        VStack(alignment: left ? .leading : .trailing, spacing: 3) {
            HStack(spacing: 4) {
                Text(title).font(.system(size: 11, weight: .medium)).foregroundStyle(muted)
                Text(left ? L("· trực tiếp", "· direct") : "· " + controller.endpointName).font(.system(size: 9)).foregroundStyle(muted.opacity(0.7)).lineLimit(1).truncationMode(.tail)
            }
            HStack(spacing: 5) {
                Button { controller.toggleMute() } label: {
                    Image(systemName: controller.muted ? "speaker.slash.fill" : "speaker.wave.2.fill").font(.system(size: 13)).frame(width: 22, height: 23)
                }.buttonStyle(PressFeedback()).disabled(!controller.canMute).help(L("Tắt / bật tiếng ", "Mute / unmute ") + title)
                Slider(value: Binding(get: { controller.volume }, set: { controller.changeVolume($0) }), in: 0...1, onEditingChanged: { controller.editing($0) })
                    .controlSize(.small).frame(width: 112).disabled(!controller.canVolume)
                Text(controller.percent).font(.system(size: 11)).monospacedDigit().frame(width: 34, alignment: .trailing)
            }
        }.frame(width: 218, alignment: left ? .leading : .trailing)
            .help(controller.endpointName + " · " + controller.message + (left ? L(" · Âm lượng vật lý của loa, xác nhận qua RFCOMM.", " · Physical speaker volume, verified via RFCOMM.") : L(" · Đồng bộ Control Center, không tự đổi đầu ra. Nếu BOOM đang phát thì hai mức có thể đồng bộ.", " · Syncs with Control Center, does not change output. Both levels may synchronize when BOOM is active.")))
    }
    private var mediaPanel: some View {
        VStack(spacing: 6) {
            VStack(spacing: 2) {
                Text(media.nowPlaying?.title ?? media.nowPlayingStatus)
                    .font(.system(size: 13, weight: .semibold)).lineLimit(1).truncationMode(.tail)
                    .help(media.nowPlaying?.title ?? media.nowPlayingStatus)
                if let track = media.nowPlaying, !track.artist.isEmpty {
                    Text(track.artist).font(.system(size: 10)).foregroundStyle(muted).lineLimit(1)
                }
            }.frame(height: 31).frame(maxWidth: .infinity)
            HStack(spacing: 0) {
                volumeGroup(L("Âm lượng loa", "Speaker volume"), controller: speakerVolume, left: true)
                Spacer(minLength: 8)
                HStack(spacing: 10) {
                    mediaKey("backward.end.fill", L("Bài trước", "Previous track"), 18)
                    mediaKey(media.nowPlaying?.playing == true ? "pause.fill" : "play.fill", L("Phát / Tạm dừng", "Play / Pause"), 16, primary: true)
                    mediaKey("forward.end.fill", L("Bài tiếp", "Next track"), 17)
                }.foregroundStyle(Color.white)
                Spacer(minLength: 8)
                volumeGroup(L("Âm lượng Mac", "Mac volume"), controller: macVolume, left: false)
            }.frame(height: 48)
            TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                let track = media.nowPlaying
                let position = media.seekDraft ?? track?.position()
                HStack(spacing: 8) {
                    Text(NowPlayingSnapshot.clock(position)).frame(width: 52, alignment: .leading)
                    if let duration = track?.duration, track?.elapsed != nil {
                        GeometryReader { geometry in
                            let width = max(1, geometry.size.width - 14)
                            let fraction = min(1, max(0, (position ?? 0) / duration))
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color.white.opacity(0.12)).frame(height: 4)
                                Capsule().fill(violet).frame(width: max(0, width * fraction + 7), height: 4)
                                Circle().fill(Color.white).frame(width: 14, height: 14).offset(x: width * fraction)
                            }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                                .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .local)
                                    .onChanged { event in
                                        guard media.canSeek else { return }
                                        media.editSeek(true)
                                        media.changeSeek(min(1, max(0, (event.location.x - 7) / width)) * duration)
                                    }
                                    .onEnded { event in
                                        if media.canSeek { media.changeSeek(min(1, max(0, (event.location.x - 7) / width)) * duration) }
                                        media.editSeek(false)
                                    })
                        }.frame(height: 18).opacity(media.canSeek ? 1 : 0.55)
                            .accessibilityLabel(L("Vị trí phát", "Playback position"))
                            .accessibilityValue(NowPlayingSnapshot.clock(position))
                            .accessibilityAdjustableAction { direction in
                                switch direction {
                                case .increment: media.seekBy(5)
                                case .decrement: media.seekBy(-5)
                                @unknown default: break
                                }
                            }
                            .help(L("Bấm hoặc kéo để tua; giữ ← / → để tua", "Click or drag to seek; hold ← / → to scrub"))
                    } else {
                        Capsule().fill(Color.white.opacity(0.12)).frame(height: 4)
                    }
                    Text(NowPlayingSnapshot.clock(track?.duration)).frame(width: 52, alignment: .trailing)
                }.font(.system(size: 10)).monospacedDigit().foregroundStyle(muted).frame(height: 18)
            }
        }.padding(.horizontal, 14).padding(.vertical, 9)
            .background {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(LinearGradient(colors: [panel.opacity(0.82), Color.white.opacity(0.035)], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .allowsHitTesting(false)
            }
    }

    private func refreshVolumeEndpoints() {
        speakerVolume.configure(model)
        macVolume.refresh()
    }
    @ViewBuilder private var captureContent: some View {
        switch captureArg("--page") ?? "main" {
        case "settings", "settings-advanced", "settings-full": settingsPanel
        case "speaker-eq": speakerEQSettings.frame(width: 460).padding(16)
        case "eq-custom-name": MacCustomEQPanel(model: model).frame(width: 420).padding(20)
        case "speaker-language", "speaker-language-unknown": speakerVoiceSettings.frame(width: 460).padding(16)
        case "speaker-language-picker": speakerVoicePickerContent
        case "speaker-info": speakerInformationSettings.frame(width: 460).padding(16)
        case "appearance": appearanceSettings.frame(width: 460)
        case "schedule": schedulePanel
        case "speaker": speakerPanel.frame(width: 347, height: speakerPanelHeight)
        case "device": infoPanel.frame(width: 347, height: rightPanelHeight)
        case "paired": pairedPanel.frame(width: 347, height: 174)
        case "actions": quickPanel.frame(width: 347, height: rightPanelHeight)
        case "media": mediaPanel.frame(width: 706)
        default: dashboard
        }
    }
    var body: some View {
        if captureMode {
            VStack(spacing: 4) {
                captureContent
                Text(L("Ảnh giao diện · dữ liệu minh họa CI", "UI screenshot · CI sample data")).font(.caption2).foregroundStyle(muted)
                    .padding(.bottom, 6)
            }
                .background {
                    // Dashboard already paints its own backdrop; avoid compositing a second copy.
                    if ["main", "main-disconnected"].contains(captureArg("--page") ?? "main") { Color(white: 0.065) }
                    else { themedBackground }
                }.preferredColorScheme(.dark).tint(violet).environment(\.speakerAccent, violet).allowsHitTesting(false)
                .environment(\.locale, Locale(identifier: ExtraUILanguage.normalize(captureArg("--language"))))
                .fixedSize()
        } else { dashboard.environment(\.locale, Locale(identifier: ExtraUILanguage.normalize(language))) }
    }
    // Explicit capture entry: do not depend on SwiftUI Window scene activation
    // or onAppear/terminate callbacks in the hosted CI runner.
    @MainActor static func captureFromCommandLine() {
        guard let path = captureArg("--output") else { exit(2) }
        fputs("Starting isolated SwiftUI hosting capture\n", stderr)
        let app = NSApplication.shared
        _ = app.setActivationPolicy(.accessory)
        let hosting = NSHostingView(rootView: ContentView())
        hosting.appearance = NSAppearance(named: .darkAqua)
        let size = hosting.fittingSize
        guard size.width.isFinite, size.height.isFinite, size.width > 10, size.height > 10,
              size.width < 4096, size.height < 4096 else { exit(3) }
        hosting.frame = CGRect(origin: .zero, size: size)
        let window = NSWindow(contentRect: hosting.frame, styleMask: [.borderless], backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        window.contentView = hosting
        window.orderFront(nil)
        RunLoop.main.run(until: Date().addingTimeInterval(1))
        hosting.layoutSubtreeIfNeeded(); hosting.displayIfNeeded()
        // Explicit Retina raster: independent of the CI runner's backing scale.
        let pixelWidth = Int(ceil(hosting.bounds.width * 2))
        let pixelHeight = Int(ceil(hosting.bounds.height * 2))
        guard let rep = NSBitmapImageRep(
            bitmapDataPlanes: nil, pixelsWide: pixelWidth, pixelsHigh: pixelHeight,
            bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
            colorSpaceName: NSColorSpaceName.deviceRGB, bytesPerRow: 0, bitsPerPixel: 0
        ) else { exit(3) }
        rep.size = hosting.bounds.size
        hosting.cacheDisplay(in: hosting.bounds, to: rep)
        guard rep.pixelsWide == pixelWidth, rep.pixelsHigh == pixelHeight else { exit(3) }
        guard rep.pixelsWide > 10, rep.pixelsHigh > 10 else { exit(4) }
        guard let png: Data = rep.representation(using: NSBitmapImageRep.FileType.png, properties: [:]) else { exit(4) }
        var colors = Set<String>()
        for y in 1...8 {
            let py = pixelHeight * y / 9
            for x in 1...8 {
                let px = pixelWidth * x / 9
                if let color = rep.colorAt(x: px, y: py) { colors.insert(color.description) }
            }
        }
        guard colors.count > 2 else { exit(6) }
        do {
            try png.write(to: URL(fileURLWithPath: path), options: Data.WritingOptions.atomic)
            window.orderOut(nil)
            exit(0)
        } catch {
            fputs("\(error)\n", stderr)
            exit(5)
        }
    }
    private var dashboard: some View {
        VStack(spacing: 0) {
            headerPanel
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top, spacing: 12) {
                    speakerPanel.frame(width: 347, height: speakerPanelHeight)
                    VStack(spacing: 12) {
                        infoPanel.frame(width: 347, height: rightPanelHeight)
                        quickPanel.frame(width: 347, height: rightPanelHeight)
                    }
                }
                mediaPanel.frame(width: 706)
            }.padding(16)
        }
        .frame(width: 738)
        .fixedSize(horizontal: true, vertical: true)
        .background(themedBackground.ignoresSafeArea())
        .background(WindowChromeConfigurator(themeColor: chromeColor).frame(width: 0, height: 0).allowsHitTesting(false))
        .preferredColorScheme(.dark).tint(violet)
        .environment(\.speakerAccent, violet)
        .animation(.easeInOut(duration: 0.28), value: selectedFinish.id)
        .animation(.easeInOut(duration: 0.28), value: grayscaleAppearance)
        .onChange(of: grayscaleAppearance) { _ in refreshDockIcon() }
        .onAppear {
            guard !captureMode else { return }
            DispatchQueue.main.async { StartupWindowPolicy.shared.apply() }
            startupPreferences.refresh()
            model.pauseMediaBeforePowerOff = { [weak media = media] completion in
                media?.pauseForSpeakerPowerOff(completion: completion) ?? false
            }
            media.report = { [weak model = model] line in model?.log(line) }
            speakerVolume.report = { [weak model = model] line in model?.log(line) }
            macVolume.report = { [weak model = model] line in model?.log(line) }
            macVolume.onBluetoothVolumeWrite = { [weak model = model, weak speakerVolume = speakerVolume] id, uid, name, desired in
                guard let model = model, let speaker = model.activeClassic,
                      Controller.isUE(speaker.name),
                      AudioMatchPolicy.matches(speaker, outputs: [BluetoothAudioOutput(name: name, uid: uid)], paired: model.pairedForVolume) else { return }
                speakerVolume?.syncFromMac(desired, routeGuard: { [weak model] in
                    guard let model = model, model.classicSelected == speaker.id, model.confirmedConnected else { return false }
                    return OutputControl.isDefaultEndpoint(id, uid: uid)
                })
            }
            localMediaKeys.start(media: media, volume: speakerVolume, model: model)
            media.refresh(); media.checkHelper(); media.refreshNowPlaying(); refreshVolumeEndpoints(); refreshSpeakerPhoto()
        }
        .onDisappear { localMediaKeys.stop() }
        .onChange(of: appearanceState.productPhotos.keys.sorted()) { _ in refreshDockIcon() }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in if !captureMode { startupPreferences.refresh(); media.checkHelper(); media.refreshNowPlaying(); macVolume.refresh() } }
        .onReceive(volumeClock) { _ in if !captureMode { macVolume.refresh() } }
        .onChange(of: model.classicSelected) { _ in if !captureMode { refreshVolumeEndpoints(); refreshSpeakerPhoto() } }
        // The saved device ID may not change when the paired-device list first
        // arrives. Load its selected artwork once BOOM identification is ready.
        .onChange(of: isBoom3) { detected in
            if !captureMode && detected { refreshSpeakerPhoto() }
        }
        .onChange(of: model.advanced) { opened in
            if !captureMode && !opened && !model.batteryVoicePending { speakerVolume.refresh(); model.pollBatteryIfDue() }
        }
        .onReceive(connectionClock) { _ in
            guard !captureMode else { return }
            if model.ready {
                if !model.working && !model.scanning { model.refreshClassicInBackground() }
                else { model.refreshAudioOutputs() }
            }
            // The dedicated volumeClock already refreshes the Mac output.
            speakerVolume.configure(model)
            model.pollQueuedSound()
            model.processBatteryVoiceRequest()
            if !model.advanced && !model.batteryVoicePending { model.pollMobileInfo() }
            model.pollSchedules(media: media, speakerVolume: speakerVolume, macVolume: macVolume)
            // A background RFCOMM read toggles classicBusy and disables native
            // settings controls. Defer only passive reads while editing settings.
            // Connection detection, schedules and queued user writes stay active.
            speakerVolume.refresh(allowPassiveRead: !model.advanced && !model.batteryVoicePending)
            if appearanceState.chargePanelOpen || !model.advanced { model.pollChargeInfo() }
            if !model.advanced && !model.batteryVoicePending { model.pollBatteryIfDue() }
        }
        .onReceive(clock) { _ in
            model.checkVoiceUpdate()
            model.updateMusicLED()
            guard !captureMode else { return }
            media.refresh(); media.refreshNowPlaying()
        }
    }
}
// Cache two native template images. Baking opacity into the alpha mask keeps
// the inactive icon subdued even when the system renders the menu bar label.

// Battery popover uses measured history, not simulated device data.
private final class MacBatteryDashboardState: ObservableObject {
    @Published var range = 24
    @Published var zoom: Double = 1
    @Published var offset: Double = 1
    @Published var showVoltage = true
}
private struct MacBatteryDashboard: View {
    let samples: [MacChargeSample]
    let tint: Color
    @StateObject private var chart = MacBatteryDashboardState()
    private var range: Int { chart.range }
    private var zoom: Double { get { chart.zoom } nonmutating set { chart.zoom = newValue } }
    private var offset: Double { get { chart.offset } nonmutating set { chart.offset = newValue } }
    private var showVoltage: Bool { chart.showVoltage }
    private func duration(_ hours: Double?) -> String {
        guard let hours = hours else { return "—" }
        let minutes = Int((hours*60).rounded())
        return L("\(minutes/60) giờ \(minutes%60) phút","\(minutes/60) h \(minutes%60) min")
    }
    var body: some View {
        TimelineView(.periodic(from:Date(),by:15)) { timeline in
            let now = timeline.date
            let history = MacBatteryHistory.retained(samples,now:now)
            let points = history.filter { now.timeIntervalSince($0.at) <= Double(range)*3600 }
            let last = history.last
            let remaining = MacBatteryHistory.remaining(history,now:now)
            let charge = MacBatteryHistory.chargeHours(history,now:now)
            let prediction = remaining ?? charge
            let future = last.flatMap { p in prediction.map { p.at.addingTimeInterval($0*3600) } } ?? now
            let end = max(now,future)
            let start = max(now.addingTimeInterval(-Double(range)*3600),min(points.first?.at ?? now,now.addingTimeInterval(-3600)))
            let total = max(1,end.timeIntervalSince(start))
            let span = min(total,max(300,total/zoom))
            let left = start.addingTimeInterval((total-span)*offset)
            let right = left.addingTimeInterval(span)
            VStack(alignment:.leading,spacing:8) {
                HStack {
                    VStack(alignment:.leading,spacing:3) {
                        Text(L("Thời gian dùng còn lại","Remaining runtime")).font(.caption).foregroundStyle(.secondary)
                        Text(duration(remaining)).font(.headline.monospacedDigit())
                    }
                    Spacer()
                    VStack(alignment:.trailing,spacing:3) {
                        Text(L("Đến 100%","To 100%")).font(.caption).foregroundStyle(.secondary)
                        Text(duration(charge)).font(.headline.monospacedDigit())
                    }
                }
                Text(L("Dự báo theo lịch sử % pin; — khi chưa đủ dữ liệu.","SOC history forecast; — when evidence is insufficient.")).font(.caption2).foregroundStyle(.secondary)
                HStack {
                    Picker("",selection:$chart.range) {
                        Text(L("6 giờ","6 h")).tag(6)
                        Text(L("24 giờ","24 h")).tag(24)
                        Text(L("7 ngày","7 days")).tag(168)
                    }.pickerStyle(.segmented).labelsHidden()
                        .onChange(of:range) { _ in zoom=1; offset=1 }
                    Button { zoom=max(1,zoom/2) } label: { Image(systemName:"minus.magnifyingglass") }.disabled(zoom<=1)
                    Button { zoom=min(max(1,total/300),zoom*2) } label: { Image(systemName:"plus.magnifyingglass") }.disabled(span<=300)
                    Button { zoom=1; offset=1 } label: { Image(systemName:"arrow.counterclockwise") }
                }.buttonStyle(.borderless)
                HStack {
                    Label(L("% pin","Battery %"),systemImage:"minus").foregroundStyle(tint)
                    Spacer()
                    Toggle(L("Điện áp","Voltage"),isOn:$chart.showVoltage).toggleStyle(.checkbox).foregroundStyle(Color.orange)
                }.font(.caption)
                if points.isEmpty {
                    Text(L("Chưa có lịch sử pin","No battery history")).font(.caption).foregroundStyle(.secondary)
                        .frame(maxWidth:.infinity,minHeight:140)
                } else {
                    HStack(spacing:5) {
                        VStack {
                            ForEach([100,75,50,25,0],id:\.self) { value in
                                Text("\(value)%").font(.system(size:9)).foregroundStyle(.secondary)
                                if value != 0 { Spacer(minLength:0) }
                            }
                        }.frame(width:29)
                        Canvas { context,size in
                            func x(_ date:Date)->CGFloat { size.width*CGFloat(date.timeIntervalSince(left)/span) }
                            func y(_ fraction:Double)->CGFloat { size.height*(1-CGFloat(fraction)) }
                            for i in 0...4 {
                                var grid=Path(); grid.move(to:CGPoint(x:0,y:y(Double(i)/4)))
                                grid.addLine(to:CGPoint(x:size.width,y:y(Double(i)/4)))
                                context.stroke(grid,with:.color(.secondary.opacity(0.2)),lineWidth:0.6)
                            }
                            for (a,b) in zip(points,points.dropFirst()) where MacBatteryHistory.linked(a,b) && b.at >= left && a.at <= right {
                                var soc=Path()
                                soc.move(to:CGPoint(x:x(a.at),y:y(Double(a.percent)/100)))
                                soc.addLine(to:CGPoint(x:x(b.at),y:y(Double(b.percent)/100)))
                                context.stroke(soc,with:.color(tint),style:StrokeStyle(lineWidth:2,lineCap:.round))
                                if showVoltage {
                                    var volts=Path()
                                    volts.move(to:CGPoint(x:x(a.at),y:y(Double(a.millivolts-2500)/2500)))
                                    volts.addLine(to:CGPoint(x:x(b.at),y:y(Double(b.millivolts-2500)/2500)))
                                    context.stroke(volts,with:.color(.orange),lineWidth:1.4)
                                }
                            }
                            for p in points where p.at >= left && p.at <= right {
                                context.fill(Path(ellipseIn:CGRect(x:x(p.at)-1,y:y(Double(p.percent)/100)-1,width:2,height:2)),with:.color(tint))
                                if showVoltage {
                                    context.fill(Path(ellipseIn:CGRect(x:x(p.at)-1,y:y(Double(p.millivolts-2500)/2500)-1,width:2,height:2)),with:.color(.orange))
                                }
                            }
                            if let p=last, future>now, prediction != nil {
                                var predicted=Path()
                                predicted.move(to:CGPoint(x:x(p.at),y:y(Double(p.percent)/100)))
                                predicted.addLine(to:CGPoint(x:x(future),y:y(remaining != nil ? 0 : 1)))
                                context.stroke(predicted,with:.color(tint.opacity(0.65)),style:StrokeStyle(lineWidth:1.6,dash:[4,3]))
                            }
                        }.clipped().onTapGesture(count:2){zoom=1;offset=1}
                        if showVoltage {
                            VStack {
                                ForEach([5.0,4.375,3.75,3.125,2.5],id:\.self) { value in
                                    Text(String(format:"%.2f",value)).font(.system(size:9)).foregroundStyle(.orange)
                                    if value != 2.5 { Spacer(minLength:0) }
                                }
                            }.frame(width:28)
                        }
                    }.frame(height:140)
                    HStack {
                        Text(left.formatted(date:.numeric,time:.shortened))
                        Spacer()
                        Text(right.formatted(date:.numeric,time:.shortened))
                    }.font(.system(size:9)).foregroundStyle(.secondary)
                    if zoom>1 { Slider(value:$chart.offset,in:0...1).accessibilityLabel(L("Di chuyển biểu đồ","Pan chart")) }
                }
                Divider()
                Text(L("Lịch sử sạc","Charging history")).font(.subheadline.weight(.semibold))
                let sessions=MacBatteryHistory.sessions(history,now:now)
                if sessions.isEmpty {
                    Text(L("Chưa có phiên sạc đủ dữ liệu","No confirmed charging sessions")).font(.caption).foregroundStyle(.secondary)
                } else {
                    ForEach(Array(sessions.prefix(3))) { session in
                        HStack {
                            Text(session.start.at.formatted(date:.abbreviated,time:.shortened)).lineLimit(1)
                            Spacer()
                            Text("\(session.start.percent)% → \(session.end.percent)%").monospacedDigit()
                            if session.active { Image(systemName:"bolt.fill").foregroundStyle(.green) }
                        }.font(.caption)
                    }
                }
            }
        }
    }
}

private enum UEBoomMenuBarArtwork {
    static let inactive = make(active: false)
    static let active = make(active: true)

    private static func make(active: Bool) -> NSImage {
        let name = active ? "speaker.wave.2.fill" : "speaker.wave.2"
        let configuration = NSImage.SymbolConfiguration(pointSize: 16, weight: active ? .semibold : .regular)
        guard let original = NSImage(systemSymbolName: name, accessibilityDescription: "UE Boom Control") else {
            return NSImage(size: NSSize(width: 22, height: 18))
        }
        let symbol = original.withSymbolConfiguration(configuration) ?? original
        let image = NSImage(size: NSSize(width: 22, height: 18), flipped: false) { rect in
            let scale = min(1, rect.width / max(1, symbol.size.width), rect.height / max(1, symbol.size.height))
            let size = NSSize(width: symbol.size.width * scale, height: symbol.size.height * scale)
            let target = NSRect(x: rect.midX - size.width / 2, y: rect.midY - size.height / 2,
                                width: size.width, height: size.height)
            symbol.draw(in: target, from: .zero, operation: .sourceOver, fraction: active ? 1 : 0.42)
            return true
        }
        image.isTemplate = true
        return image
    }
}

private struct UEBoomMenuBarLabel: View {
    @ObservedObject var model: Controller
    var body: some View {
        Image(nsImage: model.grayscaleAppearance ? UEBoomMenuBarArtwork.inactive : UEBoomMenuBarArtwork.active)
            .renderingMode(.template)
            .accessibilityLabel("UE Boom Control")
    }
}

struct UEBoomControlApp: App {
    @StateObject private var model=Controller()
    var body: some Scene {
        Window("UE Boom Control", id: "main") { ContentView(model:model) }.windowResizability(.contentSize)
        MenuBarExtra {
            UEBoomMenu(model:model)
        } label: {
            UEBoomMenuBarLabel(model: model)
        }
    }
}

@main struct UEBoomControlEntry {
    @MainActor static func main() {
        if captureMode { ContentView.captureFromCommandLine() } else { UEBoomControlApp.main() }
    }
}


private enum MacEQScale {
    static let pagePresets=[0,3,2,1]
    static let labels=["Signature","Podcast/Vocal","Cramped Spaces","Bass Boost"]
    static let previews=[[0,0,0,0,0],[-75,0,25,50,25],[0,-25,-75,0,0],[50,75,0,-75,-75]]
    static func db(_ raw:Int)->Double{Double(raw)*15/Double(raw<0 ? 128:127)}
    static func raw(_ db:Double)->Int{
        let value=min(15,max(-15,db))
        return min(127,max(-128,Int((value*Double(value<0 ? 128:127)/15).rounded())))
    }
}
// Reference-backed state supports standalone Swift toolchains without the State macro.
private final class MacGraphEQState: ObservableObject {
    @Published var page: Int = 4
    @Published var lastSlot: Int = 1
    @Published var bands: [Int] = [0,0,0,0,0]
    @Published var name: String = ""
    @Published var renaming: Bool = false
    @Published var alive: Bool = false
    @Published var revision: Int = 0
    @Published var confirmedRevision: Int = -1
    @Published var inFlight: Bool = false
    @Published var initialRead: Bool = true
    @Published var pendingPage: Int? = nil
    @Published var pendingBands: [Int] = []
    @Published var deadline: Date = Date.distantPast
    @Published var status: String = ""
    @Published var gestureMode: Int = 0
    @Published var activeBand: Int? = nil
    @Published var dragOrigin: [Int] = []
    @Published var generation: UUID = UUID()
}
private struct MacCustomEQPanel: View {
    @ObservedObject var model:Controller
    @Environment(\.speakerAccent) private var accent
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @StateObject private var draft = MacGraphEQState()
    private var page: Int { get { draft.page } nonmutating set { draft.page = newValue } }
    private var lastSlot: Int { get { draft.lastSlot } nonmutating set { draft.lastSlot = newValue } }
    private var bands: [Int] { get { draft.bands } nonmutating set { draft.bands = newValue } }
    private var name: String { get { draft.name } nonmutating set { draft.name = newValue } }
    private var renaming: Bool { get { draft.renaming } nonmutating set { draft.renaming = newValue } }
    private var alive: Bool { get { draft.alive } nonmutating set { draft.alive = newValue } }
    private var revision: Int { get { draft.revision } nonmutating set { draft.revision = newValue } }
    private var confirmedRevision: Int { get { draft.confirmedRevision } nonmutating set { draft.confirmedRevision = newValue } }
    private var inFlight: Bool { get { draft.inFlight } nonmutating set { draft.inFlight = newValue } }
    private var initialRead: Bool { get { draft.initialRead } nonmutating set { draft.initialRead = newValue } }
    private var pendingPage: Int? { get { draft.pendingPage } nonmutating set { draft.pendingPage = newValue } }
    private var pendingBands: [Int] { get { draft.pendingBands } nonmutating set { draft.pendingBands = newValue } }
    private var deadline: Date { get { draft.deadline } nonmutating set { draft.deadline = newValue } }
    private var status: String { get { draft.status } nonmutating set { draft.status = newValue } }
    private var gestureMode: Int { get { draft.gestureMode } nonmutating set { draft.gestureMode = newValue } }
    private var activeBand: Int? { get { draft.activeBand } nonmutating set { draft.activeBand = newValue } }
    private var dragOrigin: [Int] { get { draft.dragOrigin } nonmutating set { draft.dragOrigin = newValue } }
    private var generation: UUID { get { draft.generation } nonmutating set { draft.generation = newValue } }
    private let clock=Timer.publish(every:0.25,on:.main,in:.common).autoconnect()
    private var slot:Int{page-3}
    private func key(_ kind:String,_ slot:Int)->String{"mobile.eq."+model.classicSelected+"."+String(slot)+"."+kind}
    private var pageKey:String{"mobile.eq."+model.classicSelected+".page"}
    private var slotKey:String{"mobile.eq."+model.classicSelected+".lastSlot"}
    private func savedName(_ slot:Int)->String{UserDefaults.standard.string(forKey:key("name",slot)) ?? "CUSTOM "+String(slot)}
    private var title:String{page<4 ? MacEQScale.labels[MacEQScale.pagePresets[page]]:savedName(slot)}
    private func values(_ target:Int,fallback:[Int])->[Int]{
        if target<4{return MacEQScale.previews[MacEQScale.pagePresets[target]]}
        let stored=UserDefaults.standard.array(forKey:key("bands",target-3)) as? [Int] ?? []
        return stored.count==5 && stored.allSatisfy{(-128...127).contains($0)} ? stored:fallback
    }
    private func saveSlot(){
        guard page>=4,!model.classicSelected.isEmpty,!captureMode else{return}
        lastSlot=slot
        UserDefaults.standard.set(lastSlot,forKey:slotKey)
        UserDefaults.standard.set(bands,forKey:key("bands",slot))
    }
    private func submit(){
        guard !captureMode else{return}
        revision+=1;confirmedRevision = -1
        initialRead=false;pendingPage=page;pendingBands=bands;deadline=Date().addingTimeInterval(20)
        status=L("Đang áp dụng…","Applying…")
    }
    private func select(_ target:Int){
        let next=(target+8)%8
        let nextBands=values(next,fallback:bands)
        withAnimation(reduceMotion ? nil:.easeInOut(duration:0.18)){page=next;bands=nextBands}
        if page>=4{saveSlot()}
        submit()
    }
    private func begin(){
        alive=true;generation=UUID()
        if captureMode{page=4;bands=[42,20,0,-12,26];status=L("Dữ liệu minh họa CI","CI sample data");return}
        lastSlot=max(1,min(4,UserDefaults.standard.integer(forKey:slotKey)))
        page=max(0,min(7,UserDefaults.standard.integer(forKey:pageKey)))
        bands=values(page,fallback:[0,0,0,0,0]);initialRead=true;pendingPage=nil
        revision=0;confirmedRevision = -1;inFlight=false
        status=L("Đang đọc EQ…","Reading EQ…");deadline=Date().addingTimeInterval(20)
    }
    private func pump(){
        guard alive,!captureMode,!inFlight,activeBand==nil,initialRead || pendingPage != nil else{return}
        if Date()>deadline{
            pendingPage=nil;initialRead=false;confirmedRevision = -1
            status=L("Bluetooth bận hoặc chưa kết nối · thử lại","Bluetooth busy or disconnected · retry")
            return
        }
        guard model.confirmedConnected,!model.working,!model.scanning,!model.actionCooling,model.powerTransition==nil else{return}
        let request=pendingPage, requestBands=pendingBands, rev=revision, token=generation
        if request != nil && !model.mobileEQWritable{
            // Obtain fresh model/firmware proof before attempting any write.
            if model.mobileInfo["Firmware"] != nil && model.mobileInfo["Model"] != nil {
                pendingPage=nil;initialRead=false;confirmedRevision = -1
                status=L("Firmware chưa hỗ trợ ghi EQ","Firmware does not support EQ writes")
                return
            }
            let accepted=model.runGraphEQ(page:nil,bands:[]){ok,_,_ in
                guard alive,generation==token else{return}
                inFlight=false
                if !ok{pendingPage=nil;status=L("Không đọc được EQ","Could not read EQ")}
            }
            inFlight=accepted;return
        }
        let accepted=model.runGraphEQ(page:request,bands:requestBands){ok,preset,readBands in
            guard alive,generation==token else{return}
            inFlight=false
            guard rev==revision else{return}
            if ok,let preset{
                if request==nil{
                    page=MacEQScale.pagePresets.firstIndex(of:preset) ?? (3+lastSlot)
                    bands=preset==4 ? (readBands ?? bands):values(page,fallback:bands)
                }else if preset==4,let readBands{bands=readBands}
                UserDefaults.standard.set(page,forKey:pageKey)
                confirmedRevision=revision;status=L("Loa đã xác nhận","Speaker confirmed")
            }else{
                confirmedRevision = -1
                status=L("Chưa xác nhận EQ · thử lại","EQ not confirmed · retry")
            }
        }
        if accepted{inFlight=true;initialRead=false;pendingPage=nil}
    }
    private func point(_ i:Int,_ size:CGSize)->CGPoint{
        let width=max(1,size.width-48),height=max(1,size.height-36)
        return CGPoint(x:24+width*CGFloat(i)/4,y:8+height*CGFloat((15-MacEQScale.db(bands[i]))/30))
    }
    private var graph:some View{
        GeometryReader{geo in
            let size=geo.size
            ZStack{
                Canvas{context,canvas in
                    for value in [-15,0,15]{
                        let y=8+max(1,canvas.height-36)*CGFloat(15-value)/30
                        var line=Path();line.move(to:CGPoint(x:24,y:y));line.addLine(to:CGPoint(x:canvas.width-24,y:y))
                        context.stroke(line,with:.color(.secondary.opacity(value==0 ? 0.55:0.23)),lineWidth:1)
                    }
                    var curve=Path();curve.move(to:point(0,canvas))
                    for i in 1..<5{
                        let a=point(i-1,canvas),b=point(i,canvas),mid=(a.x+b.x)/2
                        curve.addCurve(to:b,control1:CGPoint(x:mid,y:a.y),control2:CGPoint(x:mid,y:b.y))
                    }
                    context.stroke(curve,with:.color(accent),style:StrokeStyle(lineWidth:2.5,lineCap:.round,lineJoin:.round))
                    for i in 0..<5{
                        let p=point(i,canvas)
                        let node=Path(ellipseIn:CGRect(x:p.x-6,y:p.y-6,width:12,height:12))
                        context.fill(node,with:.color(accent))
                        context.stroke(node,with:.color(.white.opacity(0.8)),lineWidth:1)
                        let label=Text(String(format:"%+.1f",MacEQScale.db(bands[i]))).font(.system(size:10,weight:.medium))
                        context.draw(label,at:CGPoint(x:p.x,y:min(canvas.height-32,max(7,p.y-13))))
                        context.draw(Text(["Bass","Low Mid","Mid","High Mid","Treble"][i]).font(.system(size:9)),at:CGPoint(x:p.x,y:canvas.height-10))
                    }
                }
                Color.clear.contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance:5,coordinateSpace:.local)
                        .onChanged{value in
                            if gestureMode==0{
                                let x=abs(value.translation.width),y=abs(value.translation.height)
                                if x>y*1.2{gestureMode=1;return}
                                let nearest=(0..<5).min{abs(point($0,size).x-value.startLocation.x)<abs(point($1,size).x-value.startLocation.x)} ?? 0
                                let p=point(nearest,size)
                                guard abs(p.x-value.startLocation.x)<25,abs(p.y-value.startLocation.y)<30 else{gestureMode=1;return}
                                gestureMode=2;activeBand=nearest;dragOrigin=bands
                                if page<4{page=3+lastSlot}
                                revision+=1;confirmedRevision = -1;pendingPage=nil;initialRead=false
                            }
                            if gestureMode==2,let i=activeBand{
                                let height=max(1,size.height-36)
                                bands[i]=MacEQScale.raw(15-30*Double((value.location.y-8)/height))
                            }
                        }.onEnded{value in
                            if gestureMode==2{saveSlot();activeBand=nil;submit()}
                            else if abs(value.translation.width)>28 && abs(value.translation.width)>abs(value.translation.height){select(page+(value.translation.width<0 ? 1:-1))}
                            gestureMode=0;activeBand=nil
                        })
            }
        }.frame(height:190).accessibilityLabel(L("Biểu đồ EQ 5 dải","Five-band EQ graph"))
    }
    var body:some View{
        VStack(spacing:9){
            HStack{
                Button{select(page-1)}label:{Image(systemName:"chevron.left")}.buttonStyle(.plain)
                Spacer()
                Text(title).font(.headline)
                if confirmedRevision==revision{Image(systemName:"checkmark.circle.fill").foregroundStyle(accent).accessibilityLabel(L("Loa đã xác nhận EQ","Speaker confirmed EQ"))}
                Spacer()
                Button{select(page+1)}label:{Image(systemName:"chevron.right")}.buttonStyle(.plain)
            }
            graph
            HStack(spacing:8){
                ForEach(0..<8,id:\.self){i in
                    Button{select(i)}label:{Circle().fill(i==page ? accent:Color.secondary.opacity(0.45)).frame(width:8,height:8).padding(3)}.buttonStyle(.plain).accessibilityLabel(String(i+1))
                }
            }
            HStack{
                Button(L("Đổi tên Custom","Rename Custom")){name=savedName(slot);renaming=true}.disabled(page<4)
                Spacer()
                Button{revision+=1;confirmedRevision = -1;pendingPage=nil;initialRead=true;deadline=Date().addingTimeInterval(20);status=L("Đang đọc EQ…","Reading EQ…")}label:{Image(systemName:"arrow.clockwise")}.disabled(inFlight || !model.confirmedConnected).help(L("Đọc EQ","Read EQ"))
            }
            if renaming{
                HStack{
                    TextField(L("Tên EQ","EQ name"),text:$draft.name)
                    Button(L("Lưu tên","Save name")){
                        let cleaned=name.trimmingCharacters(in:.whitespacesAndNewlines)
                        if !cleaned.unicodeScalars.contains(where:{CharacterSet.controlCharacters.contains($0)}){
                            if cleaned.isEmpty{UserDefaults.standard.removeObject(forKey:key("name",slot))}
                            else{UserDefaults.standard.set(String(cleaned.prefix(40)),forKey:key("name",slot))}
                        }
                        renaming=false
                    }.disabled(page<4)
                    Button(L("Hủy","Cancel")){renaming=false}
                }
            }
            Text(status).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Text(L("Vuốt ngang đổi EQ · kéo điểm để tự lưu Custom","Swipe to change EQ · drag points to save Custom")).font(.caption).foregroundStyle(.secondary)
            Text("±15 dB").font(.caption2).foregroundStyle(.secondary).help(L("Thang quy đổi hiển thị, không phải dB đo thực tế","Normalized display scale, not measured acoustic dB"))
        }.onAppear{begin()}.onDisappear{alive=false;generation=UUID();pendingPage=nil}
            .onReceive(clock){_ in pump()}
    }
}

// Offline UI catalog; speaker firmware voice languages remain independent.
enum ExtraUILanguage {
    static let choices: [(String,String)] = [("en","English"),("vi","Tiếng Việt"),("fr","Français"),("es","Español"),("de","Deutsch"),("ja","日本語"),("zh-Hans","简体中文")]
    static func normalize(_ code: String?) -> String { choices.contains(where: { $0.0 == code }) ? (code ?? "en") : "en" }
    static func name(_ code: String) -> String { choices.first(where: { $0.0 == code })?.1 ?? "English" }
    private static let rows: [String:[String]] = {
        let source = """
Settings|Paramètres|Ajustes|Einstellungen|設定|设置
Language|Langue|Idioma|Sprache|言語|语言
App language|Langue de l’application|Idioma de la aplicación|App-Sprache|アプリの言語|应用语言
Speaker language|Langue de l’enceinte|Idioma del altavoz|Lautsprechersprache|スピーカーの言語|音箱语言
Current language|Langue actuelle|Idioma actual|Aktuelle Sprache|現在の言語|当前语言
Connection|Connexion|Conexión|Verbindung|接続|连接
Connect|Connecter|Conectar|Verbinden|接続する|连接
Connected|Connecté|Conectado|Verbunden|接続済み|已连接
Disconnected|Déconnecté|Desconectado|Getrennt|未接続|未连接
Not connected|Non connecté|Sin conexión|Nicht verbunden|未接続|未连接
Bluetooth ready|Bluetooth prêt|Bluetooth listo|Bluetooth bereit|Bluetooth 使用可能|蓝牙就绪
Bluetooth unavailable|Bluetooth indisponible|Bluetooth no disponible|Bluetooth nicht verfügbar|Bluetooth 利用不可|蓝牙不可用
Select speaker|Choisir une enceinte|Elegir altavoz|Lautsprecher auswählen|スピーカーを選択|选择音箱
No speaker selected|Aucune enceinte sélectionnée|Ningún altavoz seleccionado|Kein Lautsprecher ausgewählt|スピーカー未選択|未选择音箱
Not selected|Non sélectionné|Sin seleccionar|Nicht ausgewählt|未選択|未选择
Speaker information|Informations sur l’enceinte|Información del altavoz|Lautsprecherinformationen|スピーカー情報|音箱信息
Device information|Informations sur l’appareil|Información del dispositivo|Geräteinformationen|デバイス情報|设备信息
Speaker name|Nom de l’enceinte|Nombre del altavoz|Lautsprechername|スピーカー名|音箱名称
Name|Nom|Nombre|Name|名前|名称
Rename speaker|Renommer l’enceinte|Cambiar nombre del altavoz|Lautsprecher umbenennen|スピーカー名を変更|重命名音箱
Speaker controls|Commandes de l’enceinte|Controles del altavoz|Lautsprechersteuerung|スピーカー操作|音箱控制
Speaker appearance|Apparence de l’enceinte|Aspecto del altavoz|Lautsprecherdesign|スピーカーの外観|音箱外观
Speaker finish|Finition de l’enceinte|Acabado del altavoz|Lautsprecherdesign|スピーカーのカラー|音箱配色
Speaker image size|Taille de l’image de l’enceinte|Tamaño de imagen del altavoz|Lautsprecherbildgröße|スピーカー画像のサイズ|音箱图片大小
Color|Couleur|Color|Farbe|色|颜色
Model|Modèle|Modelo|Modell|モデル|型号
Firmware|Micrologiciel|Firmware|Firmware|ファームウェア|固件
Battery|Batterie|Batería|Akku|バッテリー|电池
Battery level|Niveau de batterie|Nivel de batería|Akkustand|バッテリー残量|电量
Battery management|Gestion de la batterie|Gestión de batería|Akkuverwaltung|バッテリー管理|电池管理
Battery voltage|Tension de la batterie|Voltaje de batería|Akkuspannung|バッテリー電圧|电池电压
Read battery|Lire la batterie|Leer batería|Akku abfragen|バッテリー残量を取得|读取电量
Speak battery level|Annoncer le niveau de batterie|Anunciar nivel de batería|Akkustand ansagen|バッテリー残量を読み上げる|语音播报电量
Auto-update battery|Actualiser automatiquement la batterie|Actualizar batería automáticamente|Akku automatisch aktualisieren|バッテリー残量を自動更新|自动更新电量
Charging|En charge|Cargando|Wird geladen|充電中|充电中
Volume|Volume|Volumen|Lautstärke|音量|音量
Speaker volume|Volume de l’enceinte|Volumen del altavoz|Lautsprecherlautstärke|スピーカー音量|音箱音量
Mac volume|Volume du Mac|Volumen del Mac|Mac-Lautstärke|Mac の音量|Mac 音量
Power on|Allumer|Encender|Einschalten|電源オン|开机
Power off|Éteindre|Apagar|Ausschalten|電源オフ|关机
On|Activé|Activado|Ein|オン|开启
Off|Désactivé|Desactivado|Aus|オフ|关闭
Unknown|Inconnu|Desconocido|Unbekannt|不明|未知
Unconfirmed|Non confirmé|Sin confirmar|Unbestätigt|未確認|未确认
Unavailable|Indisponible|No disponible|Nicht verfügbar|利用不可|不可用
Speaker EQ|Égaliseur de l’enceinte|Ecualizador del altavoz|Lautsprecher-EQ|スピーカー EQ|音箱均衡器
EQ preset|Préréglage EQ|Preajuste de EQ|EQ-Voreinstellung|EQ プリセット|均衡器预设
EQ name|Nom de l’EQ|Nombre del EQ|EQ-Name|EQ 名称|均衡器名称
Rename Custom|Renommer le profil personnalisé|Renombrar perfil personalizado|Benutzerprofil umbenennen|カスタム名を変更|重命名自定义配置
Save name|Enregistrer le nom|Guardar nombre|Namen speichern|名前を保存|保存名称
Save custom|Enregistrer le profil personnalisé|Guardar perfil personalizado|Benutzerprofil speichern|カスタム設定を保存|保存自定义配置
Read EQ preset|Lire le préréglage EQ|Leer preajuste de EQ|EQ-Voreinstellung lesen|EQ プリセットを取得|读取均衡器预设
Read five EQ bands|Lire les cinq bandes EQ|Leer cinco bandas de EQ|Fünf EQ-Bänder lesen|EQ の5バンドを取得|读取五段均衡器
Apply|Appliquer|Aplicar|Anwenden|適用|应用
Save|Enregistrer|Guardar|Speichern|保存|保存
Cancel|Annuler|Cancelar|Abbrechen|キャンセル|取消
Close|Fermer|Cerrar|Schließen|閉じる|关闭
Done|Terminé|Listo|Fertig|完了|完成
OK|OK|Aceptar|OK|OK|确定
Read|Lire|Leer|Lesen|読み取る|读取
Retry|Réessayer|Reintentar|Erneut versuchen|再試行|重试
Scan|Rechercher|Buscar|Suchen|スキャン|扫描
Stop|Arrêter|Detener|Stopp|停止|停止
Start|Démarrer|Iniciar|Starten|開始|开始
Hide|Masquer|Ocultar|Ausblenden|非表示|隐藏
Show|Afficher|Mostrar|Anzeigen|表示|显示
Copy|Copier|Copiar|Kopieren|コピー|复制
Delete|Supprimer|Eliminar|Löschen|削除|删除
Edit|Modifier|Editar|Bearbeiten|編集|编辑
Add|Ajouter|Añadir|Hinzufügen|追加|添加
Reset|Réinitialiser|Restablecer|Zurücksetzen|リセット|重置
Quick actions|Actions rapides|Acciones rápidas|Schnellaktionen|クイック操作|快捷操作
Quick controls|Commandes rapides|Controles rápidos|Schnellsteuerung|クイック操作|快捷控制
Auto-connect|Connexion automatique|Conexión automática|Automatisch verbinden|自動接続|自动连接
Launch at login|Lancer à la connexion|Iniciar al iniciar sesión|Bei Anmeldung starten|ログイン時に起動|登录时启动
Start hidden|Démarrer masqué|Iniciar oculto|Ausgeblendet starten|非表示で起動|隐藏启动
Power sounds|Sons de mise sous tension|Sonidos de encendido|Ein- und Ausschalttöne|電源音|开关机提示音
Speaker sounds|Sons de l’enceinte|Sonidos del altavoz|Lautsprechertöne|スピーカーの通知音|音箱提示音
Enable sounds|Activer les sons|Activar sonidos|Töne aktivieren|通知音を有効化|启用提示音
Disable sounds|Désactiver les sons|Desactivar sonidos|Töne deaktivieren|通知音を無効化|关闭提示音
Read sound state|Lire l’état des sons|Leer estado de sonidos|Tonstatus lesen|通知音の状態を取得|读取提示音状态
Test sound|Tester le son|Probar sonido|Ton testen|通知音をテスト|测试提示音
Schedules|Programmations|Horarios|Zeitpläne|スケジュール|定时任务
Add schedule|Ajouter une programmation|Añadir horario|Zeitplan hinzufügen|スケジュールを追加|添加定时任务
Edit schedule|Modifier la programmation|Editar horario|Zeitplan bearbeiten|スケジュールを編集|编辑定时任务
Delete schedule|Supprimer la programmation|Eliminar horario|Zeitplan löschen|スケジュールを削除|删除定时任务
Time|Heure|Hora|Uhrzeit|時刻|时间
Repeat|Répétition|Repetir|Wiederholen|繰り返し|重复
Once|Une fois|Una vez|Einmal|一度|一次
Daily|Tous les jours|Diario|Täglich|毎日|每天
Action|Action|Acción|Aktion|操作|操作
Save changes|Enregistrer les modifications|Guardar cambios|Änderungen speichern|変更を保存|保存更改
Advanced settings|Paramètres avancés|Ajustes avanzados|Erweiterte Einstellungen|詳細設定|高级设置
Diagnostics & permissions|Diagnostic et autorisations|Diagnóstico y permisos|Diagnose und Berechtigungen|診断と権限|诊断与权限
Diagnostic logging|Journal de diagnostic|Registro de diagnóstico|Diagnoseprotokoll|診断ログ|诊断日志
Media control|Commande multimédia|Control multimedia|Mediensteuerung|メディア操作|媒体控制
Sound and music|Son et musique|Sonido y música|Ton und Musik|サウンドと音楽|声音与音乐
Previous track|Titre précédent|Pista anterior|Vorheriger Titel|前の曲|上一曲
Next track|Titre suivant|Pista siguiente|Nächster Titel|次の曲|下一曲
Play / Pause|Lecture / Pause|Reproducir / Pausar|Wiedergabe / Pause|再生 / 一時停止|播放 / 暂停
Playback position|Position de lecture|Posición de reproducción|Wiedergabeposition|再生位置|播放进度
No track|Aucun titre|Sin pista|Kein Titel|曲なし|无曲目
Paired devices|Appareils associés|Dispositivos vinculados|Gekoppelte Geräte|ペアリング済みデバイス|已配对设备
About|À propos|Acerca de|Über|アプリ情報|关于
Website|Site web|Sitio web|Webseite|ウェブサイト|网站
App update|Mise à jour de l’application|Actualización de la aplicación|App-Update|アプリの更新|应用更新
Check for updates|Rechercher les mises à jour|Buscar actualizaciones|Nach Updates suchen|アップデートを確認|检查更新
Current version|Version actuelle|Versión actual|Aktuelle Version|現在のバージョン|当前版本
Full screen|Plein écran|Pantalla completa|Vollbild|全画面|全屏
Tap haptics|Retour haptique|Respuesta háptica|Haptisches Feedback|触覚フィードバック|触觉反馈
No photo|Aucune photo|Sin foto|Kein Foto|写真なし|无照片
Read speaker information|Lire les informations de l’enceinte|Leer información del altavoz|Lautsprecherinformationen lesen|スピーカー情報を取得|读取音箱信息
Speaker language unavailable|Langue de l’enceinte indisponible|Idioma del altavoz no disponible|Lautsprechersprache nicht verfügbar|スピーカー言語を取得できません|无法读取音箱语言
Speaker connected.|Enceinte connectée.|Altavoz conectado.|Lautsprecher verbunden.|スピーカーに接続しました。|音箱已连接。
Speaker disconnected.|Enceinte déconnectée.|Altavoz desconectado.|Lautsprecher getrennt.|スピーカーとの接続が切れました。|音箱已断开。
Connect the speaker before testing.|Connectez l’enceinte avant le test.|Conecta el altavoz antes de probar.|Lautsprecher vor dem Test verbinden.|テスト前にスピーカーを接続してください。|测试前请连接音箱。
Grant Bluetooth permission first.|Autorisez d’abord le Bluetooth.|Concede primero permiso de Bluetooth.|Zuerst Bluetooth-Berechtigung erteilen.|先に Bluetooth の権限を許可してください。|请先授予蓝牙权限。
Not verified|Non vérifié|Sin verificar|Nicht verifiziert|未確認|未验证
BLE verified|BLE vérifié|BLE verificado|BLE verifiziert|BLE 確認済み|BLE 已验证
UI screenshot · CI sample data|Capture d’écran · données CI fictives|Captura · datos de ejemplo de CI|Screenshot · CI-Beispieldaten|画面キャプチャ · CI サンプルデータ|界面截图 · CI 示例数据
Not identified|Non identifié|Sin identificar|Nicht identifiziert|未識別|未识别
Compatible speakers|Enceintes compatibles|Altavoces compatibles|Kompatible Lautsprecher|対応スピーカー|兼容音箱
Change appearance|Modifier l’apparence|Cambiar aspecto|Design ändern|外観を変更|更改外观
Artwork matched to speaker color|Image assortie à la couleur de l’enceinte|Imagen del color del altavoz|Bild passend zur Lautsprecherfarbe|スピーカーの色に合わせた画像|与音箱颜色匹配的图片
Hide status and navigation bars|Masquer les barres système|Ocultar barras del sistema|Status- und Navigationsleisten ausblenden|システムバーを非表示|隐藏状态栏和导航栏
Spectrum (experimental)|Spectre (expérimental)|Espectro (experimental)|Spektrum (experimentell)|スペクトル（実験的）|频谱（实验功能）
Spectrum style|Style du spectre|Estilo del espectro|Spektrumstil|スペクトルのスタイル|频谱样式
Album artwork background|Fond avec pochette d’album|Fondo con portada|Albumcover als Hintergrund|アルバムアートの背景|专辑封面背景
Blur current cover; disable to use speaker color|Flouter la pochette ; désactiver pour utiliser la couleur de l’enceinte|Difuminar portada; desactivar para usar el color del altavoz|Cover weichzeichnen; deaktivieren für Lautsprecherfarbe|カバーをぼかす・オフでスピーカー色を使用|模糊封面；关闭后使用音箱颜色
Swap microphone and power buttons|Permuter les boutons micro et marche|Intercambiar botones de micrófono y encendido|Mikrofon- und Einschalttaste tauschen|マイクと電源ボタンを入れ替える|交换麦克风和电源按钮
Power and microphone button size|Taille des boutons marche et micro|Tamaño de botones de encendido y micrófono|Größe der Ein- und Mikrofontasten|電源とマイクボタンのサイズ|电源和麦克风按钮大小
Button size|Taille des boutons|Tamaño de botones|Tastengröße|ボタンのサイズ|按钮大小
Announce battery at 15%|Annoncer la batterie à 15 %|Anunciar batería al 15 %|Akkustand bei 15 % ansagen|残量15%で読み上げ|电量15%时播报
Auto power off when music stops|Arrêt automatique à la fin de la musique|Apagado automático al detener la música|Automatisch ausschalten, wenn Musik stoppt|音楽停止時に自動電源オフ|音乐停止时自动关机
Only while the app is open|Uniquement lorsque l’application est ouverte|Solo con la aplicación abierta|Nur bei geöffneter App|アプリ起動中のみ|仅应用打开时
Never auto power off|Ne jamais éteindre automatiquement|Nunca apagar automáticamente|Nie automatisch ausschalten|自動電源オフなし|从不自动关机
Allow background schedules|Autoriser les programmations en arrière-plan|Permitir horarios en segundo plano|Zeitpläne im Hintergrund erlauben|バックグラウンドのスケジュールを許可|允许后台定时任务
Android battery and alarm permissions|Autorisations de batterie et d’alarmes Android|Permisos de batería y alarmas de Android|Android-Akku- und Alarmberechtigungen|Android のバッテリーとアラーム権限|Android 电池和闹钟权限
Background permissions|Autorisations en arrière-plan|Permisos en segundo plano|Hintergrundberechtigungen|バックグラウンド権限|后台权限
Disable battery optimization|Désactiver l’optimisation de la batterie|Desactivar optimización de batería|Akkuoptimierung deaktivieren|バッテリー最適化を無効にする|关闭电池优化
Allow exact alarms|Autoriser les alarmes exactes|Permitir alarmas exactas|Exakte Alarme erlauben|正確なアラームを許可|允许精确闹钟
Android already supports exact alarms.|Android prend déjà en charge les alarmes exactes.|Android ya admite alarmas exactas.|Android unterstützt bereits exakte Alarme.|Android は正確なアラームに対応済みです。|Android 已支持精确闹钟。
Chart, voltage and battery life|Graphique, tension et autonomie|Gráfico, voltaje y autonomía|Diagramm, Spannung und Akkulaufzeit|グラフ・電圧・駆動時間|图表、电压和续航
Connect a speaker first.|Connectez d’abord une enceinte.|Conecta un altavoz primero.|Zuerst einen Lautsprecher verbinden.|先にスピーカーを接続してください。|请先连接音箱。
Media access|Accès aux médias|Acceso multimedia|Medienzugriff|メディアアクセス|媒体访问权限
Granted|Autorisé|Concedido|Erteilt|許可済み|已授权
Not granted|Non autorisé|No concedido|Nicht erteilt|未許可|未授权
Check and download update|Vérifier et télécharger la mise à jour|Buscar y descargar actualización|Update suchen und herunterladen|更新を確認してダウンロード|检查并下载更新
Project links|Liens du projet|Enlaces del proyecto|Projektlinks|プロジェクトのリンク|项目链接
Contribute / Pull request|Contribuer / Pull request|Contribuir / Pull request|Mitwirken / Pull Request|貢献 / プルリクエスト|贡献 / 拉取请求
Share app|Partager l’application|Compartir aplicación|App teilen|アプリを共有|分享应用
Independent Ultimate Ears speaker controller. Not an official Logitech app.|Contrôleur indépendant pour enceintes Ultimate Ears. Application non officielle de Logitech.|Controlador independiente para altavoces Ultimate Ears. No es una aplicación oficial de Logitech.|Unabhängige Ultimate-Ears-Lautsprechersteuerung. Keine offizielle Logitech-App.|Ultimate Ears スピーカー用の独立した操作アプリです。Logitech 公式アプリではありません。|独立的 Ultimate Ears 音箱控制器，非 Logitech 官方应用。
Battery health|État de santé de la batterie|Salud de batería|Akkuzustand|バッテリーの状態|电池健康
Charger status|État du chargeur|Estado del cargador|Ladegerätstatus|充電器の状態|充电器状态
Reading EQ…|Lecture de l’EQ…|Leyendo EQ…|EQ wird gelesen…|EQ を読み取り中…|正在读取均衡器…
Swipe to change EQ · drag points to save Custom|Balayez pour changer d’EQ · faites glisser les points pour enregistrer le profil|Desliza para cambiar EQ · arrastra puntos para guardar perfil|Wischen für EQ-Wechsel · Punkte ziehen zum Speichern|スワイプで EQ 切替・点をドラッグして保存|滑动切换均衡器 · 拖动节点保存自定义
Language confirmed|Langue confirmée|Idioma confirmado|Sprache bestätigt|言語を確認済み|语言已确认
Test battery announcement|Tester l’annonce de batterie|Probar anuncio de batería|Akkuansage testen|バッテリー読み上げを試す|测试电量播报
Choose another language|Choisir une autre langue|Elegir otro idioma|Andere Sprache wählen|別の言語を選択|选择其他语言
Select a speaker first.|Sélectionnez d’abord une enceinte.|Selecciona un altavoz primero.|Zuerst einen Lautsprecher auswählen.|先にスピーカーを選択してください。|请先选择音箱。
Rename|Renommer|Renombrar|Umbenennen|名前を変更|重命名
Check|Vérifier|Comprobar|Prüfen|確認|检查
Confirm changes|Confirmer les modifications|Confirmar cambios|Änderungen bestätigen|変更を確認|确认更改
Date and time|Date et heure|Fecha y hora|Datum und Uhrzeit|日時|日期和时间
Select action|Choisir une action|Elegir acción|Aktion auswählen|操作を選択|选择操作
Speaker volume unavailable.|Volume de l’enceinte indisponible.|Volumen del altavoz no disponible.|Lautsprecherlautstärke nicht verfügbar.|スピーカー音量を取得できません。|无法读取音箱音量。
Speaker not ready.|Enceinte non prête.|Altavoz no listo.|Lautsprecher nicht bereit.|スピーカーの準備ができていません。|音箱尚未就绪。
Bluetooth busy. Try again later.|Bluetooth occupé. Réessayez plus tard.|Bluetooth ocupado. Inténtalo más tarde.|Bluetooth beschäftigt. Später erneut versuchen.|Bluetooth は使用中です。後で再試行してください。|蓝牙忙，请稍后重试。
No speaker selected.|Aucune enceinte sélectionnée.|Ningún altavoz seleccionado.|Kein Lautsprecher ausgewählt.|スピーカーが選択されていません。|未选择音箱。
No paired UE speakers found.|Aucune enceinte UE associée trouvée.|No se encontraron altavoces UE vinculados.|Keine gekoppelten UE-Lautsprecher gefunden.|ペアリング済みの UE スピーカーがありません。|未找到已配对的 UE 音箱。
Read model, color and firmware|Lire le modèle, la couleur et le micrologiciel|Leer modelo, color y firmware|Modell, Farbe und Firmware lesen|モデル・色・ファームウェアを取得|读取型号、颜色和固件
Select a speaker to save custom EQ.|Sélectionnez une enceinte pour enregistrer un EQ personnalisé.|Selecciona un altavoz para guardar un EQ personalizado.|Lautsprecher wählen, um benutzerdefinierten EQ zu speichern.|カスタム EQ を保存するスピーカーを選択してください。|请选择音箱以保存自定义均衡器。
Saved on this device only; speaker writes are not available.|Enregistré sur cet appareil uniquement ; écriture sur l’enceinte indisponible.|Guardado solo en este dispositivo; no se puede escribir en el altavoz.|Nur auf diesem Gerät gespeichert; Schreiben auf den Lautsprecher nicht verfügbar.|このデバイスにのみ保存されます。スピーカーへの書き込みはできません。|仅保存在本设备，无法写入音箱。
No verified iOS transport for speaker voice.|Aucun transport iOS vérifié pour la voix de l’enceinte.|No hay transporte iOS verificado para la voz del altavoz.|Keine verifizierte iOS-Verbindung für die Lautsprecherstimme.|スピーカー音声用の iOS 通信方式は未確認です。|尚无经过验证的 iOS 音箱语音传输方式。
Save name and EQ on iPhone|Enregistrer le nom et l’EQ sur l’iPhone|Guardar nombre y EQ en iPhone|Name und EQ auf dem iPhone speichern|名前と EQ を iPhone に保存|在 iPhone 上保存名称和均衡器
"""
        return Dictionary(source.split(separator:"\n").map { $0.components(separatedBy:"|") }.filter { $0.count == 6 }.map { ($0[0],$0) }, uniquingKeysWith: { _, new in new })
    }()
    static func text(_ value: String, _ code: String) -> String {
        if let translated = SharedUICatalog.text(value,code) { return translated }
        guard let index = choices.dropFirst(2).firstIndex(where: { $0.0 == code }) else { return value }
        let column = index - 1
        if value.hasPrefix("✓  ") { return "✓  " + text(String(value.dropFirst(3)),code) }
        if value.contains("\n") { return value.components(separatedBy:"\n").map { text($0,code) }.joined(separator:"\n") }
        let aliases = ["Speaker voice language":"Speaker language","Announce battery":"Speak battery level","Audio and music":"Sound and music","Immersive fullscreen":"Full screen","Haptic feedback":"Tap haptics","App updates":"App update","Application language":"App language","Choose speaker":"Select speaker","Read battery level":"Read battery","EQ of speaker":"Speaker EQ","Rename custom EQ":"Rename Custom","Read battery information":"Read battery","Read language":"Speaker language","Current speaker language":"Current language"]
        if let row = rows[aliases[value] ?? value] { return row[column] }
        if let colon = value.range(of:": ") {
            let prefix=String(value[..<colon.lowerBound])
            if let row=rows[aliases[prefix] ?? prefix] { return row[column]+String(value[colon.lowerBound...]) }
        }
        if value == value.uppercased(), let row = rows.first(where: { $0.key.uppercased() == value })?.value { return row[column].uppercased() }
        return value
    }
}

// Shared seven-language UI additions. No network or protocol translation.
enum SharedUICatalog {
    private static let codes = ["vi","en","fr","es","de","ja","zh-Hans"]
    private static let source = """
Bật micro|Enable microphone|Activer le micro|Activar micrófono|Mikrofon einschalten|マイクをオン|开启麦克风
Tắt micro|Disable microphone|Désactiver le micro|Desactivar micrófono|Mikrofon ausschalten|マイクをオフ|关闭麦克风
Bật loa|Turn speaker on|Allumer l’enceinte|Encender altavoz|Lautsprecher einschalten|スピーカーをオン|打开音箱
Tắt loa|Turn speaker off|Éteindre l’enceinte|Apagar altavoz|Lautsprecher ausschalten|スピーカーをオフ|关闭音箱
Đã kết nối âm thanh và điều khiển loa.|Audio and speaker control connected.|Audio et commande connectés.|Audio y control conectados.|Audio und Steuerung verbunden.|音声と操作が接続済み。|音频和控制已连接。
Đã kết nối âm thanh · chưa kết nối điều khiển.|Audio connected · control disconnected.|Audio connecté · commande déconnectée.|Audio conectado · control desconectado.|Audio verbunden · Steuerung getrennt.|音声接続済み・操作未接続。|音频已连接，控制未连接。
Đã nối điều khiển · chưa nối âm thanh Bluetooth.|Control connected · Bluetooth audio disconnected.|Commande connectée · audio Bluetooth déconnecté.|Control conectado · audio Bluetooth desconectado.|Steuerung verbunden · Bluetooth-Audio getrennt.|操作接続済み・Bluetooth音声未接続。|控制已连接，蓝牙音频未连接。
Đã gửi bật · chạm trạng thái để kết nối lại Bluetooth.|Power-on sent · tap status to reconnect Bluetooth.|Allumage envoyé · touchez l’état pour reconnecter Bluetooth.|Encendido enviado · toca el estado para reconectar Bluetooth.|Einschalten gesendet · Status antippen, um Bluetooth neu zu verbinden.|電源オン送信済み・状態をタップして再接続。|已发送开机命令，点击状态重新连接蓝牙。
Bluetooth đang bận. Thử lại sau.|Bluetooth busy. Try again later.|Bluetooth occupé. Réessayez plus tard.|Bluetooth ocupado. Inténtalo más tarde.|Bluetooth beschäftigt. Später erneut versuchen.|Bluetooth は使用中です。後で再試行してください。|蓝牙忙，请稍后重试。
Không mở được cài đặt Bluetooth.|Cannot open Bluetooth settings.|Impossible d’ouvrir les réglages Bluetooth.|No se pueden abrir los ajustes Bluetooth.|Bluetooth-Einstellungen können nicht geöffnet werden.|Bluetooth設定を開けません。|无法打开蓝牙设置。
Chưa kết nối âm thanh. Chọn loa trong Bluetooth.|Audio not connected. Select the speaker in Bluetooth.|Audio non connecté. Sélectionnez l’enceinte dans Bluetooth.|Audio no conectado. Selecciona el altavoz en Bluetooth.|Audio nicht verbunden. Lautsprecher in Bluetooth auswählen.|音声未接続。Bluetoothでスピーカーを選択してください。|音频未连接，请在蓝牙中选择音箱。
Loa có thể đã bật nhưng chưa kết nối với điện thoại này. Không cần xóa ghép đôi.|The speaker may be on but not connected to this phone. No need to unpair.|L’enceinte est peut-être allumée mais non connectée à ce téléphone. Inutile de la dissocier.|El altavoz puede estar encendido pero no conectado a este teléfono. No hace falta desvincularlo.|Der Lautsprecher ist möglicherweise eingeschaltet, aber nicht mit diesem Telefon verbunden. Entkoppeln ist nicht nötig.|スピーカーはオンでもこの端末に未接続の可能性があります。ペアリング解除は不要です。|音箱可能已开机但未连接此手机，无需取消配对。
Đọc lại từ loa, không gửi lệnh bật lần nữa|Read speaker again without resending power-on|Relire l’enceinte sans renvoyer l’allumage|Volver a leer sin reenviar el encendido|Erneut lesen, ohne Einschaltbefehl zu senden|電源オンを再送せず再取得|重新读取音箱，不重复发送开机命令
Chọn đúng loa đã ghép đôi rồi quay lại app|Select the paired speaker, then return to the app|Sélectionnez l’enceinte associée puis revenez à l’application|Selecciona el altavoz vinculado y vuelve a la app|Gekoppelten Lautsprecher auswählen und zur App zurückkehren|ペアリング済みスピーカーを選択してアプリに戻る|选择已配对的音箱后返回应用
Biểu đồ phần trăm pin và điện áp theo thời gian. Chụm để zoom, kéo ngang, chạm đúp đặt lại.|Battery percentage and voltage over time. Pinch to zoom, drag to pan, double-tap to reset.|Pourcentage et tension de la batterie. Pincez pour zoomer, glissez, touchez deux fois pour réinitialiser.|Porcentaje y voltaje de batería. Pellizca para ampliar, arrastra y toca dos veces para restablecer.|Akkustand und Spannung im Zeitverlauf. Zoomen, ziehen, doppelt tippen zum Zurücksetzen.|バッテリー残量と電圧の推移。ピンチで拡大、ドラッグで移動、ダブルタップでリセット。|电量和电压随时间变化。双指缩放，拖动平移，双击重置。
Đọc pin khi mở quản lý pin|Read battery when opening battery management|Lire la batterie à l’ouverture de la gestion|Leer batería al abrir la gestión|Akku beim Öffnen der Akkuverwaltung auslesen|バッテリー管理を開いたときに取得|打开电池管理时读取电量
Đã đầy · đang cắm sạc|Fully charged · plugged in|Charge complète · branché|Carga completa · conectado|Voll geladen · angeschlossen|充電完了・接続中|已充满，充电器已连接
⚡ Đang sạc|⚡ Charging|⚡ En charge|⚡ Cargando|⚡ Wird geladen|⚡ 充電中|⚡ 充电中
Đã đầy|Fully charged|Charge complète|Carga completa|Voll geladen|充電完了|已充满
Chưa có dữ liệu BLE|No BLE data|Aucune donnée BLE|Sin datos BLE|Keine BLE-Daten|BLEデータなし|无 BLE 数据
Đang chờ phản hồi SPP|Waiting for SPP response|En attente de réponse SPP|Esperando respuesta SPP|Warte auf SPP-Antwort|SPP応答待ち|等待 SPP 响应
Còn lại khi rút sạc|Remaining after unplugging|Restant après débranchement|Restante al desconectar|Verbleibend nach Abziehen|充電器を外した後の残量|拔掉充电器后的剩余量
Dòng sạc: —|Charging current: —|Courant de charge : —|Corriente de carga: —|Ladestrom: —|充電電流：—|充电电流：—
Công suất: —|Power: —|Puissance : —|Potencia: —|Leistung: —|電力：—|功率：—
Đã quan sát pin đạt 100%|Battery observed at 100%|Batterie observée à 100 %|Batería observada al 100 %|Akku bei 100 % beobachtet|バッテリー100%を確認|已观察到电量达到 100%
Đang tăng pin|Battery level rising|Niveau de batterie en hausse|Nivel de batería aumentando|Akkustand steigt|バッテリー残量が増加中|电量正在上升
Phiên sạc quan sát được (có thể chưa đầy)|Observed charging session (may not be full)|Session de charge observée (peut être incomplète)|Sesión de carga observada (puede estar incompleta)|Beobachteter Ladevorgang (möglicherweise nicht vollständig)|観測された充電セッション（未完了の場合あり）|观察到的充电过程（可能未充满）
Chọn bản cập nhật|Choose update channel|Choisir le canal de mise à jour|Elegir canal de actualización|Update-Kanal wählen|更新チャネルを選択|选择更新渠道
Ưu tiên bản ổn định. Bạn cũng có thể chọn bản Mobile mới nhất.|Prefer Stable. You can also choose the latest Mobile build.|Privilégiez Stable. Vous pouvez aussi choisir la dernière version Mobile.|Se recomienda Stable. También puedes elegir la última versión Mobile.|Stable bevorzugen. Alternativ die neueste Mobile-Version wählen.|安定版を推奨します。最新Mobile版も選べます。|优先选择稳定版，也可选择最新 Mobile 版。
Kiểm tra Stable (ưu tiên)|Check Stable (recommended)|Vérifier Stable (recommandé)|Buscar Stable (recomendado)|Stable prüfen (empfohlen)|安定版を確認（推奨）|检查稳定版（推荐）
Kiểm tra Mobile mới nhất|Check latest Mobile|Vérifier la dernière version Mobile|Buscar última versión Mobile|Neueste Mobile-Version prüfen|最新Mobile版を確認|检查最新 Mobile 版
Đã hủy cập nhật|Update cancelled|Mise à jour annulée|Actualización cancelada|Update abgebrochen|更新をキャンセル|更新已取消
Nhập tên loa|Enter speaker name|Saisir le nom de l’enceinte|Introduce el nombre del altavoz|Lautsprechername eingeben|スピーカー名を入力|输入音箱名称
Chưa xác minh được thao tác; không tự gửi lại.|Action not verified; no automatic retry.|Action non vérifiée ; pas de nouvel envoi automatique.|Acción no verificada; sin reenvío automático.|Aktion nicht bestätigt; kein automatischer Neuversand.|操作未確認・自動再送しません。|操作未验证，不自动重发。
Đang áp dụng…|Applying…|Application…|Aplicando…|Wird angewendet…|適用中…|正在应用…
Loa đã xác nhận EQ|Speaker confirmed EQ|Égaliseur confirmé par l’enceinte|EQ confirmado por el altavoz|EQ vom Lautsprecher bestätigt|スピーカーがEQを確認|音箱已确认均衡器
Đổi tên Custom|Rename Custom|Renommer le preset personnalisé|Renombrar ajuste personalizado|Custom umbenennen|カスタム名を変更|重命名自定义预设
Vuốt đến một EQ Custom để đổi tên.|Swipe to a Custom EQ to rename it.|Balayez jusqu’à un EQ personnalisé pour le renommer.|Desliza hasta un EQ personalizado para renombrarlo.|Zu einem benutzerdefinierten EQ wischen, um ihn umzubenennen.|カスタムEQまでスワイプして名前を変更。|滑动到自定义均衡器以重命名。
Loa đã xác nhận|Speaker confirmed|Enceinte confirmée|Altavoz confirmado|Vom Lautsprecher bestätigt|スピーカー確認済み|音箱已确认
Đang tải gói ngôn ngữ|Downloading language pack|Téléchargement du pack linguistique|Descargando paquete de idioma|Sprachpaket wird geladen|言語パックをダウンロード中|正在下载语言包
Chưa tải được gói ngôn ngữ|Language pack download failed|Échec du téléchargement du pack linguistique|No se pudo descargar el paquete de idioma|Sprachpaket konnte nicht geladen werden|言語パックを取得できません|语言包下载失败
Kiểm tra mạng rồi chọn lại tiếng Việt.|Check the network and select Vietnamese again.|Vérifiez le réseau puis sélectionnez à nouveau le vietnamien.|Comprueba la red y vuelve a seleccionar vietnamita.|Netzwerk prüfen und Vietnamesisch erneut wählen.|ネットワークを確認してベトナム語を選び直してください。|检查网络后重新选择越南语。
Tự tải gói mới nhất|Automatically download the latest pack|Télécharger automatiquement le dernier pack|Descargar automáticamente el paquete más reciente|Neuestes Paket automatisch laden|最新パックを自動取得|自动下载最新语言包
Tắt Standby|Disable standby|Désactiver la veille|Desactivar espera|Standby deaktivieren|スタンバイを無効化|关闭待机
Bật Standby|Enable standby|Activer la veille|Activar espera|Standby aktivieren|スタンバイを有効化|开启待机
Ghi cài đặt lưu trên loa|Write speaker setting|Enregistrer le réglage sur l’enceinte|Guardar ajuste en el altavoz|Einstellung am Lautsprecher speichern|スピーカー設定を書き込む|写入音箱设置
Phổ tần âm thanh|Audio spectrum|Spectre audio|Espectro de audio|Audiospektrum|音声スペクトラム|音频频谱
Spectrum|Spectrum|Spectre|Espectro|Spektrum|スペクトラム|频谱
Kiểu hiệu ứng spectrum|Spectrum effect|Effet du spectre|Efecto del espectro|Spektrumeffekt|スペクトラム効果|频谱效果
Nguồn Spectrum|Spectrum source|Source du spectre|Fuente del espectro|Spektrumquelle|スペクトラム音源|频谱来源
Chẩn đoán Spectrum|Spectrum diagnostics|Diagnostic du spectre|Diagnóstico del espectro|Spektrumdiagnose|スペクトラム診断|频谱诊断
Micro môi trường|Ambient microphone|Micro ambiant|Micrófono ambiental|Umgebungsmikrofon|周囲音マイク|环境麦克风
Thử micro môi trường|Test ambient microphone|Tester le micro ambiant|Probar micrófono ambiental|Umgebungsmikrofon testen|周囲音マイクをテスト|测试环境麦克风
Thử Visualizer mặc định|Test default visualizer|Tester le visualiseur par défaut|Probar visualizador predeterminado|Standardvisualisierer testen|標準ビジュアライザーをテスト|测试默认可视化器
Cấp quyền micro|Grant microphone permission|Autoriser le micro|Permitir micrófono|Mikrofonberechtigung erteilen|マイクの権限を許可|授予麦克风权限
Tự động · có thể dùng micro khi nghe nhạc|Automatic · may use microphone during playback|Automatique · peut utiliser le micro pendant la lecture|Automático · puede usar el micrófono al reproducir|Automatisch · kann bei Wiedergabe das Mikrofon nutzen|自動・再生中にマイクを使用する場合あり|自动，播放时可能使用麦克风
Đèn theo nhạc|Music-reactive LED|LED réactive à la musique|LED reactivo a la música|Musikreaktive LED|音楽連動LED|音乐律动灯
Mở ứng dụng nguồn đang phát nhạc|Open current music app|Ouvrir l’application de lecture|Abrir aplicación de música actual|Aktuelle Musik-App öffnen|再生中の音楽アプリを開く|打开当前音乐应用
Thông tin ứng dụng|App info|Informations sur l’application|Información de la aplicación|App-Info|アプリ情報|应用信息
Mở quyền thông báo|Open notification access|Ouvrir l’accès aux notifications|Abrir acceso a notificaciones|Benachrichtigungszugriff öffnen|通知アクセスを開く|打开通知访问权限
Cấp quyền đọc bài hát|Grant music access|Autoriser l’accès à la musique|Permitir acceso a la música|Musikzugriff erlauben|音楽情報へのアクセスを許可|授予歌曲读取权限
Chạm để cấp quyền đọc bài hát|Tap to grant music access|Touchez pour autoriser l’accès à la musique|Toca para permitir acceso a la música|Tippen, um Musikzugriff zu erlauben|タップして音楽情報へのアクセスを許可|点击授予歌曲读取权限
Đã cấp quyền|Permission granted|Autorisation accordée|Permiso concedido|Berechtigung erteilt|権限許可済み|已授予权限
Chưa cấp quyền|Permission not granted|Autorisation non accordée|Permiso no concedido|Berechtigung nicht erteilt|権限未許可|未授予权限
Mở cài đặt|Open settings|Ouvrir les réglages|Abrir ajustes|Einstellungen öffnen|設定を開く|打开设置
Mở Bluetooth hệ thống|Open system Bluetooth|Ouvrir Bluetooth système|Abrir Bluetooth del sistema|System-Bluetooth öffnen|システムBluetoothを開く|打开系统蓝牙
Tua bài hát|Seek track|Parcourir la piste|Buscar posición en la pista|Titelposition ändern|再生位置を変更|调整播放进度
Bài trước|Previous track|Piste précédente|Pista anterior|Vorheriger Titel|前の曲|上一首
Bài tiếp|Next track|Piste suivante|Pista siguiente|Nächster Titel|次の曲|下一首
Phát hoặc dừng|Play or pause|Lire ou mettre en pause|Reproducir o pausar|Wiedergabe oder Pause|再生・一時停止|播放或暂停
Tắt hoặc bật tiếng|Mute or unmute|Couper ou rétablir le son|Silenciar o activar sonido|Stumm oder Ton an|ミュート切替|静音或取消静音
Âm lượng loa, 0 đến 31|Speaker volume, 0 to 31|Volume de l’enceinte, 0 à 31|Volumen del altavoz, 0 a 31|Lautsprecherlautstärke, 0 bis 31|スピーカー音量、0〜31|音箱音量，0 至 31
Tăng âm lượng trên loa|Increase speaker volume|Augmenter le volume de l’enceinte|Subir volumen del altavoz|Lautsprecherlautstärke erhöhen|スピーカー音量を上げる|提高音箱音量
Giảm âm lượng trên loa|Decrease speaker volume|Diminuer le volume de l’enceinte|Bajar volumen del altavoz|Lautsprecherlautstärke senken|スピーカー音量を下げる|降低音箱音量
Loa: chạm để bật, giữ 1 giây để tắt|Speaker: tap to turn on, hold 1 second to turn off|Enceinte : toucher pour allumer, maintenir 1 seconde pour éteindre|Altavoz: toca para encender, mantén 1 segundo para apagar|Lautsprecher: antippen zum Einschalten, 1 Sekunde halten zum Ausschalten|タップでオン、1秒長押しでオフ|音箱：点击开机，长按 1 秒关机
Đang tắt loa, chờ ngắt kết nối|Turning off speaker, waiting for disconnection|Extinction, attente de déconnexion|Apagando altavoz, esperando desconexión|Lautsprecher wird ausgeschaltet, warte auf Trennung|電源オフ中・切断待ち|正在关闭音箱，等待断开
Đang bật loa, chờ xác nhận kết nối|Turning on speaker, waiting for connection|Allumage, attente de connexion|Encendiendo altavoz, esperando conexión|Lautsprecher wird eingeschaltet, warte auf Verbindung|電源オン中・接続待ち|正在开启音箱，等待确认连接
Cần quyền Bluetooth|Bluetooth permission required|Autorisation Bluetooth requise|Se requiere permiso Bluetooth|Bluetooth-Berechtigung erforderlich|Bluetooth権限が必要|需要蓝牙权限
Âm lượng tối đa|Maximum volume|Volume maximal|Volumen máximo|Maximale Lautstärke|最大音量|最大音量
Âm lượng tối thiểu|Minimum volume|Volume minimal|Volumen mínimo|Minimale Lautstärke|最小音量|最小音量
Giữ nguyên tỷ lệ ảnh, tự lưu lựa chọn.|Keep image proportions and save the selection automatically.|Conserver les proportions et enregistrer le choix automatiquement.|Mantener proporciones y guardar la selección automáticamente.|Bildproportionen beibehalten und Auswahl automatisch speichern.|画像の比率を保ち、選択を自動保存。|保持图片比例并自动保存选择。
Mã nguồn dự án|Project source code|Code source du projet|Código fuente del proyecto|Projektquellcode|プロジェクトのソースコード|项目源代码
Kiểm tra kết nối loa|Check speaker connection|Vérifier la connexion de l’enceinte|Comprobar conexión del altavoz|Lautsprecherverbindung prüfen|スピーカー接続を確認|检查音箱连接
Sao chép log đầy đủ|Copy full log|Copier le journal complet|Copiar registro completo|Vollständiges Protokoll kopieren|ログ全体をコピー|复制完整日志
Đã sao chép log đầy đủ.|Full log copied.|Journal complet copié.|Registro completo copiado.|Vollständiges Protokoll kopiert.|ログ全体をコピーしました。|已复制完整日志。
Thử kiểm tra lại|Check again|Vérifier à nouveau|Volver a comprobar|Erneut prüfen|再確認|重新检查
Hoàn tất|Completed|Terminé|Completado|Abgeschlossen|完了|已完成
Đã xác nhận|Confirmed|Confirmé|Confirmado|Bestätigt|確認済み|已确认
Mã truy cập GitHub|GitHub access token|Jeton d’accès GitHub|Token de acceso de GitHub|GitHub-Zugriffstoken|GitHubアクセストークン|GitHub 访问令牌
Dừng chế độ test|Stop test mode|Arrêter le mode test|Detener modo de prueba|Testmodus stoppen|テストモードを停止|停止测试模式
Bật chế độ test|Start test mode|Démarrer le mode test|Iniciar modo de prueba|Testmodus starten|テストモードを開始|启动测试模式
Nhập mã GitHub|Enter GitHub token|Saisir le jeton GitHub|Introduce token de GitHub|GitHub-Token eingeben|GitHubトークンを入力|输入 GitHub 令牌
Đổi mã GitHub|Change GitHub token|Modifier le jeton GitHub|Cambiar token de GitHub|GitHub-Token ändern|GitHubトークンを変更|更换 GitHub 令牌
Dừng stress test nút|Stop button stress test|Arrêter le test intensif des boutons|Detener prueba de estrés de botones|Tasten-Stresstest stoppen|ボタン負荷テストを停止|停止按键压力测试
Chạy stress test nút|Run button stress test|Lancer le test intensif des boutons|Ejecutar prueba de estrés de botones|Tasten-Stresstest starten|ボタン負荷テストを実行|运行按键压力测试
Dừng kiểm tra pin nâng cao|Stop advanced battery test|Arrêter le test avancé de batterie|Detener prueba avanzada de batería|Erweiterten Akkutest stoppen|詳細バッテリーテストを停止|停止高级电池测试
Chạy kiểm tra pin nâng cao|Run advanced battery test|Lancer le test avancé de batterie|Ejecutar prueba avanzada de batería|Erweiterten Akkutest starten|詳細バッテリーテストを実行|运行高级电池测试
Đã cắm|Plugged in|Branché|Conectado|Angeschlossen|接続済み|已接入
Đã rút|Unplugged|Débranché|Desconectado|Abgezogen|取り外し済み|已拔出
Chưa đánh dấu|Not marked|Non marqué|Sin marcar|Nicht markiert|未マーク|未标记
Chưa lưu|Not saved|Non enregistré|No guardado|Nicht gespeichert|未保存|未保存
Đã lưu|Saved|Enregistré|Guardado|Gespeichert|保存済み|已保存
Đọc lại|Read again|Relire|Volver a leer|Erneut lesen|再取得|重新读取
Lưu thay đổi|Save changes|Enregistrer les modifications|Guardar cambios|Änderungen speichern|変更を保存|保存更改
Thêm lịch|Add schedule|Ajouter une programmation|Añadir programación|Zeitplan hinzufügen|スケジュールを追加|添加计划
Sửa lịch|Edit schedule|Modifier la programmation|Editar programación|Zeitplan bearbeiten|スケジュールを編集|编辑计划
Xóa lịch|Delete schedule|Supprimer la programmation|Eliminar programación|Zeitplan löschen|スケジュールを削除|删除计划
Hủy sửa|Cancel editing|Annuler la modification|Cancelar edición|Bearbeitung abbrechen|編集をキャンセル|取消编辑
Một lần|Once|Une fois|Una vez|Einmal|1回|一次
Hằng ngày|Daily|Quotidien|Diario|Täglich|毎日|每天
Chủ nhật|Sunday|Dimanche|Domingo|Sonntag|日曜日|星期日
Thời gian|Time|Heure|Hora|Zeit|時刻|时间
Lặp|Repeat|Répéter|Repetir|Wiederholen|繰り返し|重复
Hẹn nhanh|Quick timer|Minuteur rapide|Temporizador rápido|Schnelltimer|クイックタイマー|快捷定时
Chọn thời lượng|Choose duration|Choisir la durée|Elegir duración|Dauer wählen|時間を選択|选择时长
Đầu ra hiện tại của Mac|Current Mac output|Sortie actuelle du Mac|Salida actual del Mac|Aktuelle Mac-Ausgabe|Macの現在の出力|Mac 当前输出
Khởi động cùng hệ thống|Launch at login|Lancer à l’ouverture de session|Iniciar al iniciar sesión|Bei Anmeldung starten|ログイン時に起動|登录时启动
Ẩn khi khởi động|Hide on launch|Masquer au lancement|Ocultar al iniciar|Beim Start ausblenden|起動時に非表示|启动时隐藏
Cho phép trong Login Items|Allow in Login Items|Autoriser dans les éléments d’ouverture|Permitir en ítems de inicio|In Anmeldeobjekten erlauben|ログイン項目で許可|在登录项中允许
Chưa có ảnh|No image|Aucune image|Sin imagen|Kein Bild|画像なし|无图片
Lỗi tải ảnh lớn|Large image download failed|Échec du téléchargement de l’image|Error al descargar imagen grande|Großes Bild konnte nicht geladen werden|大きな画像を取得できません|大图下载失败
Ảnh đã duyệt|Approved image|Image approuvée|Imagen aprobada|Freigegebenes Bild|承認済み画像|已审核图片
Lưu tên|Save name|Enregistrer le nom|Guardar nombre|Namen speichern|名前を保存|保存名称
Lưu Custom|Save Custom|Enregistrer le preset personnalisé|Guardar ajuste personalizado|Custom speichern|カスタムを保存|保存自定义预设
Áp dụng|Apply|Appliquer|Aplicar|Anwenden|適用|应用
Cài đặt nâng cao|Advanced settings|Réglages avancés|Ajustes avanzados|Erweiterte Einstellungen|詳細設定|高级设置
Cài đặt hệ thống|System Settings|Réglages système|Ajustes del sistema|Systemeinstellungen|システム設定|系统设置
Trang chủ|Home|Accueil|Inicio|Startseite|ホーム|主页
Chờ kết nối|Waiting for connection|En attente de connexion|Esperando conexión|Warte auf Verbindung|接続待ち|等待连接
Đang tắt…|Turning off…|Extinction…|Apagando…|Wird ausgeschaltet…|オフにしています…|正在关闭…
Đang bật…|Turning on…|Allumage…|Encendiendo…|Wird eingeschaltet…|オンにしています…|正在开启…
Đang khởi tạo Bluetooth…|Initializing Bluetooth…|Initialisation Bluetooth…|Inicializando Bluetooth…|Bluetooth wird initialisiert…|Bluetooth初期化中…|正在初始化蓝牙…
Dữ liệu minh họa CI · không kết nối Bluetooth|CI sample data · no Bluetooth connection|Données de démonstration CI · sans Bluetooth|Datos de muestra CI · sin Bluetooth|CI-Beispieldaten · keine Bluetooth-Verbindung|CIサンプルデータ・Bluetooth未接続|CI 示例数据，未连接蓝牙
Đang nháy|Pulsing|Clignotement|Pulsando|Pulsiert|点滅中|闪烁中
Đã bật · chờ nhạc|On · waiting for audio|Activé · attente audio|Activado · esperando audio|Aktiv · warte auf Audio|オン・音声待ち|已开启，等待音频
Đã bật · chờ nhịp|On · waiting for beat|Activé · attente du rythme|Activado · esperando ritmo|Aktiv · warte auf Takt|オン・ビート待ち|已开启，等待节拍
Chờ hết nhịp…|Finishing pulse…|Fin de l’impulsion…|Finalizando pulso…|Impuls wird beendet…|点滅終了待ち…|等待闪烁结束…
Cột bo tròn|Rounded bars|Barres arrondies|Barras redondeadas|Abgerundete Balken|丸いバー|圆角柱
Tự động|Automatic|Automatique|Automático|Automatisch|自動|自动
Bật|On|Activé|Activado|Ein|オン|开启
Tắt|Off|Désactivé|Desactivado|Aus|オフ|关闭
Đang phát|Playing|En lecture|Reproduciendo|Wiedergabe läuft|再生中|正在播放
Chưa phát|Not playing|Pas de lecture|Sin reproducción|Keine Wiedergabe|未再生|未播放
Có tín hiệu|Signal present|Signal présent|Hay señal|Signal vorhanden|信号あり|有信号
Chưa có mẫu mới|No recent samples|Aucun échantillon récent|Sin muestras recientes|Keine aktuellen Samples|新しいサンプルなし|无新样本
Kiểm tra quyền và tín hiệu thật|Check permissions and real signal|Vérifier les autorisations et le signal réel|Comprobar permisos y señal real|Berechtigungen und echtes Signal prüfen|権限と実信号を確認|检查权限及真实信号
Cột đối xứng|Symmetric bars|Barres symétriques|Barras simétricas|Symmetrische Balken|対称バー|对称柱
LED phân đoạn|Segmented LED|LED segmentées|LED segmentados|Segmentierte LEDs|分割LED|分段 LED
Chấm nhảy|Bouncing dots|Points rebondissants|Puntos saltarines|Springende Punkte|跳ねるドット|跳动圆点
Cột giữ đỉnh|Peak-hold bars|Barres à crête mémorisée|Barras con retención de pico|Balken mit Spitzenwert|ピーク保持バー|峰值保持柱
Sóng cong|Curved wave|Onde incurvée|Onda curva|Kurvenwelle|曲線波|曲线波
Sóng phủ màu|Filled wave|Onde remplie|Onda rellena|Gefüllte Welle|塗りつぶし波|填充波
Sóng đôi|Double wave|Double onde|Onda doble|Doppelwelle|二重波|双波
Cột đầu chấm|Dot-topped bars|Barres à points|Barras con puntos|Balken mit Punkten|ドット付きバー|圆点顶柱
Vạch viên nang|Capsule bars|Barres capsules|Barras cápsula|Kapselbalken|カプセルバー|胶囊条
Chấm kép|Double dots|Points doubles|Puntos dobles|Doppelpunkte|二重ドット|双圆点
Kim phổ|Spectrum needles|Aiguilles spectrales|Agujas espectrales|Spektrumnadeln|スペクトル針|频谱指针
Cột xen kẽ|Alternating bars|Barres alternées|Barras alternas|Wechselnde Balken|交互バー|交替柱
Bậc thang|Staircase|Escalier|Escalera|Treppenstufen|階段|阶梯
Sóng nhiều lớp|Layered waves|Ondes superposées|Ondas superpuestas|Mehrschichtige Wellen|多層波|多层波
Dải ngang|Horizontal bands|Bandes horizontales|Bandas horizontales|Horizontale Bänder|水平バンド|水平条带
Cột cầu vồng RGB|RGB rainbow bars|Barres arc-en-ciel RGB|Barras arcoíris RGB|RGB-Regenbogenbalken|RGBレインボーバー|RGB 彩虹柱
Cột neon đối xứng|Symmetric neon bars|Barres néon symétriques|Barras neón simétricas|Symmetrische Neonbalken|対称ネオンバー|对称霓虹柱
Chấm cầu vồng|Rainbow dots|Points arc-en-ciel|Puntos arcoíris|Regenbogenpunkte|レインボードット|彩虹圆点
Sóng tím hồng neon|Pink-purple neon wave|Onde néon rose-violet|Onda neón rosa-violeta|Rosa-violette Neonwelle|ピンク紫ネオン波|粉紫霓虹波
Sóng cực quang|Aurora wave|Onde aurore|Onda aurora|Polarlichtwelle|オーロラ波|极光波
Sóng hoàng hôn|Sunset wave|Onde coucher de soleil|Onda atardecer|Sonnenuntergangswelle|夕焼け波|日落波
Đang chọn: |Selected: |Sélection : |Selección: |Ausgewählt: |選択中：|已选择：
Mức âm lượng hẹn giờ|Scheduled volume level|Volume programmé|Volumen programado|Geplante Lautstärke|予約音量|定时音量
Chọn thời điểm trong tương lai.|Choose a future time.|Choisissez une heure future.|Elige una hora futura.|Wählen Sie einen zukünftigen Zeitpunkt.|未来の時刻を選択してください。|请选择未来时间。
Loa chưa bật · Custom đã lưu trong app|Speaker off · Custom saved in app|Enceinte éteinte · preset enregistré dans l’application|Altavoz apagado · ajuste guardado en la app|Lautsprecher aus · Custom in der App gespeichert|スピーカーオフ・カスタムはアプリに保存済み|音箱未开机，自定义预设已保存到应用
Bluetooth bận · vuốt hoặc kéo lại để áp dụng|Bluetooth busy · swipe or drag again to apply|Bluetooth occupé · balayez ou glissez à nouveau|Bluetooth ocupado · desliza o arrastra de nuevo|Bluetooth beschäftigt · erneut wischen oder ziehen|Bluetooth使用中・再度スワイプまたはドラッグ|蓝牙忙，请再次滑动或拖动应用
Biểu đồ phần trăm pin và điện áp theo thời gian. Chụm hai ngón để thu phóng, kéo ngang để xem, chạm đúp để đặt lại.|Battery percentage and voltage over time. Pinch to zoom, drag to pan, double-tap to reset.|Pourcentage et tension de la batterie. Pincez pour zoomer, glissez, touchez deux fois pour réinitialiser.|Porcentaje y voltaje de batería. Pellizca para ampliar, arrastra y toca dos veces para restablecer.|Akkustand und Spannung im Zeitverlauf. Zoomen, ziehen, doppelt tippen zum Zurücksetzen.|バッテリー残量と電圧の推移。ピンチで拡大、ドラッグで移動、ダブルタップでリセット。|电量和电压随时间变化。双指缩放，拖动平移，双击重置。
Để hiện tên bài hát, ảnh bìa và điều khiển nhạc, cần cho phép {app} truy cập thông báo.|To display track names, artwork and music controls, allow {app} to access notifications.|Pour afficher les titres, les pochettes et les commandes, autorisez {app} à accéder aux notifications.|Para mostrar títulos, carátulas y controles, permite a {app} acceder a las notificaciones.|Für Titel, Cover und Musiksteuerung muss {app} auf Benachrichtigungen zugreifen dürfen.|曲名・ジャケット・音楽操作を表示するには、{app}の通知アクセスを許可してください。|要显示歌曲名称、封面及控制，请允许 {app} 访问通知。
Nếu Android báo cài đặt bị hạn chế: chọn Thông tin ứng dụng, bấm ⋮ góc trên, chọn Cho phép cài đặt bị hạn chế (nếu có), xác nhận rồi quay lại. Nếu không bị chặn, bỏ qua bước này.|If Android restricts access, open App info, tap ⋮, select Allow restricted settings if available, confirm and return. Skip this step if unrestricted.|Si Android restreint l’accès, ouvrez les informations de l’application, touchez ⋮, autorisez les paramètres restreints si possible, confirmez et revenez. Sinon, ignorez cette étape.|Si Android restringe el acceso, abre Información de la aplicación, pulsa ⋮, permite los ajustes restringidos si aparecen, confirma y vuelve. Si no hay restricción, omite este paso.|Bei eingeschränktem Zugriff App-Info öffnen, ⋮ antippen, eingeschränkte Einstellungen zulassen (falls vorhanden), bestätigen und zurückkehren. Ohne Einschränkung überspringen.|Androidで制限されている場合はアプリ情報の⋮から制限付き設定を許可し、確認して戻ります。制限がなければスキップしてください。|若 Android 限制访问，请打开应用信息，点击 ⋮，如有选项则允许受限设置，确认后返回。未受限可跳过。
Chọn Mở quyền thông báo, bật quyền truy cập thông báo cho {app} và xác nhận Cho phép.|Open notification access, enable access for {app}, and confirm Allow.|Ouvrez l’accès aux notifications, activez-le pour {app} et confirmez Autoriser.|Abre el acceso a notificaciones, actívalo para {app} y confirma Permitir.|Benachrichtigungszugriff öffnen, für {app} aktivieren und bestätigen.|通知アクセスを開き、{app}を許可して確認します。|打开通知访问权限，为 {app} 启用权限并确认允许。
Quay lại ứng dụng. Khi quyền được cấp, khung nhạc tự cập nhật và thao tác bình thường.|Return to the app. The music panel updates automatically once permission is granted.|Revenez à l’application. Le panneau musical se met à jour automatiquement après autorisation.|Vuelve a la app. El panel musical se actualiza automáticamente al conceder el permiso.|Zur App zurückkehren. Nach Freigabe aktualisiert sich das Musikfeld automatisch.|アプリに戻ると、許可後に音楽パネルが自動更新されます。|返回应用，授权后音乐面板将自动更新。
Chọn Mở quyền thông báo.|Open notification access.|Ouvrez l’accès aux notifications.|Abre el acceso a notificaciones.|Benachrichtigungszugriff öffnen.|通知アクセスを開きます。|打开通知访问权限。
Chọn {app}, bật quyền truy cập thông báo và xác nhận Cho phép.|Select {app}, enable notification access, and confirm Allow.|Sélectionnez {app}, activez l’accès et confirmez Autoriser.|Selecciona {app}, activa el acceso y confirma Permitir.|{app} wählen, Zugriff aktivieren und bestätigen.|{app}を選択し、通知アクセスを許可して確認します。|选择 {app}，开启通知访问权限并确认允许。
Quay lại ứng dụng. Nếu cần kiểm tra cài đặt, chọn Thông tin ứng dụng.|Return to the app. Open App info if you need to check settings.|Revenez à l’application. Ouvrez les informations de l’application si nécessaire.|Vuelve a la app. Abre Información de la aplicación si necesitas revisar ajustes.|Zur App zurückkehren. Bei Bedarf App-Info öffnen.|アプリに戻ります。必要ならアプリ情報を開いて設定を確認してください。|返回应用，如需检查设置请打开应用信息。
Xác nhận đầu ra âm thanh|Confirm audio output|Confirmer la sortie audio|Confirmar salida de audio|Audioausgabe bestätigen|音声出力を確認|确认音频输出
Dùng đầu ra âm thanh này|Use this audio output|Utiliser cette sortie audio|Usar esta salida de audio|Diese Audioausgabe verwenden|この音声出力を使用|使用此音频输出
Chọn loa để lưu EQ Custom.|Select a speaker to save custom EQ.|Sélectionnez une enceinte pour enregistrer l’EQ personnalisé.|Selecciona un altavoz para guardar el EQ personalizado.|Lautsprecher zum Speichern des Custom-EQ wählen.|カスタムEQを保存するスピーカーを選択。|选择音箱以保存自定义均衡器。
Chỉ lưu trong ứng dụng; chưa thể áp dụng lên loa.|Saved in the app only; cannot apply to the speaker yet.|Enregistré dans l’application uniquement ; pas encore applicable à l’enceinte.|Guardado solo en la app; aún no se puede aplicar al altavoz.|Nur in der App gespeichert; noch nicht am Lautsprecher anwendbar.|アプリ内のみ保存・スピーカーへの適用は未対応。|仅保存在应用中，暂无法应用到音箱。
Giọng loa mặc định|Default speaker voice|Voix par défaut de l’enceinte|Voz predeterminada del altavoz|Standardstimme des Lautsprechers|スピーカーの標準音声|默认音箱语音
Tiếng Việt · tải gói mới nhất|Vietnamese · download latest pack|Vietnamien · télécharger le dernier pack|Vietnamita · descargar último paquete|Vietnamesisch · neuestes Paket laden|ベトナム語・最新パックを取得|越南语，下载最新语音包
Tiếng Việt phát qua ứng dụng. iOS chưa hỗ trợ đổi giọng tích hợp trong loa.|Vietnamese voice plays through the app. iOS does not yet support changing built-in speaker voice.|La voix vietnamienne est lue par l’application. iOS ne permet pas encore de changer la voix intégrée.|La voz vietnamita se reproduce desde la app. iOS aún no permite cambiar la voz integrada.|Vietnamesische Stimme über die App. iOS unterstützt noch keinen Wechsel der eingebauten Lautsprecherstimme.|ベトナム語音声はアプリから再生します。iOSは内蔵音声の変更に未対応です。|越南语语音通过应用播放。iOS 暂不支持更改音箱内置语音。
Mở Cài đặt > Bluetooth, chọn loa và kết nối. Sau đó quay lại BOOM Control và chọn loa. Có thể dùng nút chọn đầu ra âm thanh cạnh nút nguồn nếu đã ghép đôi.|Open Settings > Bluetooth, select and connect your speaker. Return to BOOM Control and select it. If paired, use the audio output button next to power.|Ouvrez Réglages > Bluetooth, sélectionnez et connectez l’enceinte. Revenez à BOOM Control et sélectionnez-la. Si elle est associée, utilisez le bouton de sortie audio près de l’alimentation.|Abre Ajustes > Bluetooth, selecciona y conecta el altavoz. Vuelve a BOOM Control y selecciónalo. Si está vinculado, usa el botón de salida junto al de encendido.|Einstellungen > Bluetooth öffnen, Lautsprecher auswählen und verbinden. Zu BOOM Control zurückkehren und auswählen. Bei Kopplung die Audioausgabe neben der Ein/Aus-Taste nutzen.|設定 > Bluetoothでスピーカーを接続し、BOOM Controlに戻って選択します。ペアリング済みなら電源横の音声出力ボタンを使えます。|打开设置 > 蓝牙，选择并连接音箱，返回 BOOM Control 后选择音箱。已配对时可使用电源旁的音频输出按钮。
Đang nghe nhạc · LED thật|Listening to music · physical LED|Écoute de musique · LED réelle|Escuchando música · LED físico|Musik wird erkannt · echte LED|音楽検出中・実LED|正在监听音乐，实体 LED
Chờ nhạc · chỉ xem trước trên màn hình|Waiting for music · screen preview only|Attente de musique · aperçu à l’écran|Esperando música · solo vista previa|Warte auf Musik · nur Bildschirmvorschau|音楽待ち・画面プレビューのみ|等待音乐，仅屏幕预览
Chờ hết nhịp rồi tắt…|Finishing pulse before stopping…|Fin de l’impulsion avant arrêt…|Terminando pulso antes de detener…|Impuls vor dem Ausschalten beenden…|点滅終了後に停止…|闪烁结束后停止…
Tắt chế độ micro trước khi test LED.|Turn off microphone mode before LED testing.|Désactivez le mode micro avant le test LED.|Desactiva el modo micrófono antes de probar LED.|Mikrofonmodus vor dem LED-Test ausschalten.|LEDテスト前にマイクモードをオフにしてください。|测试 LED 前请关闭麦克风模式。
Cấp quyền âm thanh rồi bấm bật nháy theo nhạc.|Grant audio permission, then enable music-reactive LED.|Autorisez l’audio puis activez les LED réactives à la musique.|Permite el audio y activa LED reactivo a la música.|Audioberechtigung erteilen und musikreaktive LED aktivieren.|音声権限を許可して音楽連動LEDをオンにします。|授予音频权限后开启音乐律动灯。
Chưa bật được chế độ chạy nền.|Could not start background mode.|Impossible de démarrer le mode arrière-plan.|No se pudo iniciar el modo en segundo plano.|Hintergrundmodus konnte nicht gestartet werden.|バックグラウンドモードを開始できません。|无法启动后台模式。
Bắt đầu test 5 kiểu · quan sát trực tiếp đèn loa.|Starting five-mode test · watch the physical speaker LED.|Test de cinq modes · observez la LED de l’enceinte.|Iniciando prueba de cinco modos · observa el LED del altavoz.|Fünf-Modi-Test startet · Lautsprecher-LED beobachten.|5モードテスト開始・実LEDを確認。|开始五种模式测试，请观察音箱实体灯。
Đã bật · chờ dữ liệu âm thanh. Không cần nhận diện ứng dụng phát nhạc.|Enabled · waiting for audio data. Music app detection is not required.|Activé · attente de données audio. Pas besoin d’identifier le lecteur.|Activado · esperando datos de audio. No es necesario detectar la app de música.|Aktiviert · warte auf Audiodaten. Musik-App muss nicht erkannt werden.|オン・音声データ待ち。音楽アプリの検出は不要です。|已开启，等待音频数据，无需识别音乐应用。
"""
    private static let rows: [String:[String]] = {
        var result = [String:[String]]()
        for line in source.split(separator: "\n") {
            let row = line.components(separatedBy: "|")
            if row.count == 7 { result[row[0]] = row; result[row[1]] = row }
        }
        return result
    }()
    static func text(_ value: String, _ code: String) -> String? {
        guard let i = codes.firstIndex(of:code), let row = rows[value] else { return nil }
        return row[i]
    }
}
