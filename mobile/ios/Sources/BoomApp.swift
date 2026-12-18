import SwiftUI
import CoreBluetooth
import MediaPlayer
import AVFoundation
import AVKit
import Combine
import UIKit

private let powerUUID = CBUUID(string: "C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
private let batteryUUID = CBUUID(string: "2A19")
private let stateUUID = CBUUID(string: "4356A21C-A599-4B94-A1C8-4B91FCA02A9A")
private let deviceNameUUID = CBUUID(string: "2A00")
private let labColor4 = CBUUID(string: "54F7F292-7EBB-4267-83C2-8E6EE7E881FF")
private let labColor3 = CBUUID(string: "2A24")
private let labInfoService = CBUUID(string: "180A")
private let basService = CBUUID(string: "180F")
private let basHealthUUID = CBUUID(string: "2BEA")
private let labInfoFields: [CBUUID: String] = [
    CBUUID(string: "2A25"): "Serial", CBUUID(string: "2A26"): "Firmware",
    CBUUID(string: "2A28"): "Phần mềm", CBUUID(string: "2A27"): "Phần cứng",
    CBUUID(string: "2A29"): "Nhà sản xuất"
]
private let ueScanServices = [CBUUID(string: "61FE"), CBUUID(string: "FE61"), CBUUID(string: "FE9F")]
private let hints = ueScanServices + [CBUUID(string: "180F")]

final class BoomBLE: NSObject, ObservableObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    private struct ScanSnapshot {
        var devices: [CBPeripheral] = []
        var nearby: [CBPeripheral] = []
        var details: [UUID: String] = [:]
    }
    @Published private var scanSnapshot = ScanSnapshot()
    var devices: [CBPeripheral] { scanSnapshot.devices }
    var nearby: [CBPeripheral] { scanSnapshot.nearby }
    var details: [UUID: String] { scanSnapshot.details }
    private var scanBuffer = ScanSnapshot()
    private var scanFlushScheduled = false
    private weak var drainingPeripheral: CBPeripheral?
    private func publishScan() {
        scanFlushScheduled = false
        guard scanSnapshot.devices.map(\.identifier) != scanBuffer.devices.map(\.identifier)
                || scanSnapshot.nearby.map(\.identifier) != scanBuffer.nearby.map(\.identifier)
                || scanSnapshot.details != scanBuffer.details else { return }
        scanSnapshot = scanBuffer
    }
    private func scheduleScanPublish() {
        guard !scanFlushScheduled else { return }
        scanFlushScheduled = true
        let token = scanToken
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.publishScan()
        }
    }
    @Published var name = "BOOM 3"
    @Published var status = "Chưa chọn loa"
    @Published var battery: Int?
    private var lowBatteryTarget: UUID?
    private var lowBatteryPrevious: Int?
    private var lowBatteryDischarging = false
    private let lowBatterySpeech = AVSpeechSynthesizer()
    @Published private(set) var advancedStatus = "Chưa kiểm tra kênh Classic"
    @Published private(set) var advancedBusy = false
    @Published private(set) var verifiedEQ: [Int]?
    @Published private(set) var verifiedPreset: Int?
    @Published private(set) var chargingReading: MobileLabProtocol.ChargingReading?
    @Published private(set) var chargingReadAt: Date?
    @Published private(set) var batteryHealth: MobileLabProtocol.BatteryHealth?
    @Published private(set) var speakerSound: Bool?
    @Published private(set) var speakerStandby: Bool?
    @Published private(set) var speakerLanguage: Int?
    @Published private(set) var speakerLanguages: [Int] = []
    private var freshCharging: Bool? {
        guard let at = chargingReadAt, Date().timeIntervalSince(at) <= 90 else { return nil }
        return chargingReading?.plugged
    }
    @Published private(set) var displayAlias = ""
    var displayName: String { displayAlias.isEmpty ? name : displayAlias }
    func setDisplayAlias(_ value: String) {
        guard let id = savedID else { return }
        let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.isEmpty || MobileLabProtocol.renameBytes(clean) != nil else { return }
        displayAlias = clean; UserDefaults.standard.set(clean, forKey: "boom.alias." + id.uuidString)
    }
    private func observeLowBattery(_ value: Int, id: UUID) {
        if lowBatteryTarget != id {
            lowBatteryTarget = id; lowBatteryPrevious = nil; lowBatteryDischarging = false
        }
        if let previous = lowBatteryPrevious, previous != value { lowBatteryDischarging = value < previous }
        lowBatteryPrevious = value
        let key = "voiceLowBattery.mask." + id.uuidString
        let mask = UserDefaults.standard.integer(forKey: key)
        let decision = MobileLowBatteryPolicy.decide(percent: value, mask: mask, charging: freshCharging,
            discharging: lowBatteryDischarging, enabled: UserDefaults.standard.bool(forKey: "voiceLowBattery") &&
                matchedAudioRoute && savedID == id && !lowBatterySpeech.isSpeaking)
        if decision.mask != mask { UserDefaults.standard.set(decision.mask, forKey: key) }
        guard decision.announce else { return }
        let utterance = AVSpeechUtterance(string: "Pin loa còn \(value) phần trăm")
        utterance.voice = AVSpeechSynthesisVoice(language: "vi-VN")
        lowBatterySpeech.speak(utterance)
        // Threshold mask was persisted before playback.
    }
    private let voicePack = BoomVoicePack()
    @Published private(set) var voiceProgress: Int?
    @Published private(set) var voiceError = false
    @Published private(set) var vietnameseVoice = UserDefaults.standard.bool(forKey: "boom.voice.vi")
    private var speakTarget: UUID?
    func selectVietnameseVoice() {
        voiceError = false
        voicePack.update(force: true, progress: { [weak self] in self?.voiceProgress = $0 }, finished: { [weak self] ok in
            guard let self = self else { return }
            self.voiceError = !ok && !self.voicePack.ready
            if ok || self.voicePack.ready {
                self.vietnameseVoice = true; UserDefaults.standard.set(true, forKey: "boom.voice.vi")
                self.speakBattery()
            }
        })
    }
    func disableVoice() {
        vietnameseVoice = false; UserDefaults.standard.set(false, forKey: "boom.voice.vi")
        voicePack.stop(); voicePack.remove()
    }
    func checkVoiceUpdate() {
        if vietnameseVoice { voicePack.update(force: false, progress: { _ in }, finished: { _ in }) }
    }
    func speakBattery() {
        guard vietnameseVoice, voicePack.ready, !voicePack.busy, let id = savedID,
              matchedAudioRoute, !writing, !scanning, draining == nil, !powerBusy, !retryPending, foreground, central.state == .poweredOn else { return }
        speakTarget = id; refreshBattery()
    }
    @Published private(set) var batteryHistory: [BatteryObservation] = []
    private func historyKey(_ id: UUID) -> String { "boom.battery.history." + id.uuidString }
    private func loadHistory(_ id: UUID) {
        displayAlias = UserDefaults.standard.string(forKey: "boom.alias." + id.uuidString) ?? ""
        verifiedEQ = nil; verifiedPreset = nil
        chargingReading = nil; chargingReadAt = nil; batteryHealth = nil
        speakerSound = nil; speakerStandby = nil; speakerLanguage = nil; speakerLanguages = []
        let data = UserDefaults.standard.data(forKey: historyKey(id))
        batteryHistory = BatteryHistoryPolicy.retained(data.flatMap { try? JSONDecoder().decode([BatteryObservation].self, from: $0) } ?? [], now: Date())
    }
    private func recordBattery(_ value: Int, id: UUID, at: Date) {
        guard savedID == id else { return }
        batteryHistory = BatteryHistoryPolicy.append(BatteryObservation(at: at, percent: value), to: batteryHistory)
        if let data = try? JSONEncoder().encode(batteryHistory) { UserDefaults.standard.set(data, forKey: historyKey(id)) }
    }
    @Published var ready = false
    @Published var scanning = false
    @Published var writing = false
    @Published var bluetoothInfo = "Đang khởi tạo Bluetooth…"
    @Published var showAllDevices = false
    @Published private(set) var audioSpeaker: String?
    @Published private(set) var selectedVerified = false
    // iOS public APIs do not expose the paired host's Bluetooth MAC.
    // Keep the user-entered address local; never include it in diagnostic logs.
    @Published var hostMAC = UserDefaults.standard.string(forKey: "boom.power.hostMAC") ?? "" {
        didSet { UserDefaults.standard.set(hostMAC, forKey: "boom.power.hostMAC") }
    }
    var hasValidHostMAC: Bool { PowerIntent.hostMACBytes(hostMAC) != nil }
    @Published var useLastHost = UserDefaults.standard.object(forKey: "boom.power.lastHost") as? Bool ?? true {
        didSet { UserDefaults.standard.set(useLastHost, forKey: "boom.power.lastHost") }
    }
    var hasPowerDestination: Bool { hasValidHostMAC || useLastHost }
    private var standbyAddress: (id: UUID, address: String, at: TimeInterval)?
    @Published private(set) var standbyHostDetected = false
    @Published private(set) var reportedPower: Bool?
    private var reportedPowerAt: TimeInterval = 0
    private var stateChar: CBCharacteristic?
    private var stateReadStarted = false
    private var powerReadbackAt: TimeInterval?
    private var powerReadbackID: UUID?
    private var freshPower: Bool? { now - reportedPowerAt <= 30 ? reportedPower : nil }
    private var lastHostFresh: String? {
        guard let seen = standbyAddress, seen.id == savedID, now - seen.at <= 30 else { return nil }
        return seen.address
    }
    private func powerPayload(_ on: Bool) -> (Data, String)? {
        if let bytes = PowerIntent.payload(on: on, hostMAC: hostMAC) { return (bytes, "configured host") }
        guard useLastHost else { return nil }
        if on, let address = lastHostFresh, let bytes = PowerIntent.payload(on: on, hostMAC: address) {
            return (bytes, "advertised last host")
        }
        return (PowerIntent.lastHostPayload(on: on), "speaker last-host mode")
    }
    private let hostProbe = UEHostAddressProbe()
    private var nextHostProbe: TimeInterval = 0
    private var learnedRoute: String?
    @Published private(set) var hostProbeStatus = "Chờ kết nối loa để tự lấy MAC"
    func refreshHostMAC(force: Bool = false) {
        guard foreground, selectedVerified, matchedAudioRoute, let route = currentBluetoothRoute,
              let id = savedID, !writing, !scanning, !powerBusy, !hostProbe.active else { return }
        if !force && (learnedRoute == route || now < nextHostProbe || hostProbeStatus.hasPrefix("EA không trả MAC")) { return }
        nextHostProbe = now + 120
        hostProbeStatus = "Đang hỏi MAC từ loa qua Bluetooth Classic…"
        hostProbe.request(route: route, speakerName: name) { [weak self] address, detail in
            guard let self = self else { return }
            self.trace(detail)
            guard self.foreground, self.savedID == id, self.currentBluetoothRoute == route, self.matchedAudioRoute else { return }
            if let address = address {
                self.hostMAC = address
                self.learnedRoute = route
                self.hostProbeStatus = "Đã tự lấy MAC từ loa"
            } else {
                self.hostProbeStatus = self.hasValidHostMAC ? "Chưa tự xác minh MAC • đang dùng địa chỉ đã lưu" : "EA không trả MAC • có thể dùng host cuối của loa"
            }
        }
    }
    private let advancedTransport = UEAdvancedClassicTransport()
    private var previousAdvancedRoute: [String] = []
    private func runAdvanced(_ steps: [MobileLabProtocol.Step], done: @escaping ([Data]) -> Void) {
        guard foreground, selectedVerified, matchedAudioRoute, let route = currentBluetoothRoute, let id = savedID,
              !writing, !scanning, draining == nil, !retryPending, !powerBusy, !advancedBusy else {
            advancedStatus = "Cần loa đã xác minh, đúng đầu ra và Bluetooth rảnh."; return
        }
        hostProbe.cancel()
        previousAdvancedRoute = audioRouteNames
        advancedBusy = true; advancedStatus = "Đang kiểm tra và trao đổi Classic…"
        advancedTransport.execute(route: route, speakerName: name, steps: steps) { [weak self] data, detail in
            guard let self = self else { return }
            self.advancedBusy = false; self.trace(detail)
            guard self.savedID == id, self.foreground, self.currentBluetoothRoute == route, self.matchedAudioRoute else {
                self.advancedStatus = "Đầu ra đã đổi; chưa xác nhận."; return
            }
            guard let data = data else { self.advancedStatus = detail; return }
            done(data); self.advancedStatus = "Đã nhận phản hồi xác minh từ loa"
        }
    }
    private func modelSteps(_ firmwareRequired: Bool) -> [MobileLabProtocol.Step] {
        var model: String?
        var plan = [MobileLabProtocol.Step(.colorQuery, response: .colorResult) { data in
            model = MobileLabProtocol.colorModel(data); return model != nil
        }]
        if firmwareRequired {
            plan.append(MobileLabProtocol.Step(.firmwareQuery, response: .firmwareResult) { data in
                guard let model = model, data.count == 3 else { return false }
                return MobileLabProtocol.canWriteEQ(model: model, firmware: data.map { String($0) }.joined(separator: "."))
            })
        }
        return plan
    }
    func renameReal(_ value: String) {
        guard let bytes = MobileLabProtocol.renameBytes(value) else { advancedStatus = "Tên tối đa 40 byte UTF-8, không ký tự điều khiển."; return }
        var plan = modelSteps(false)
        plan.append(.init(.nameQuery, response: .nameResult) { MobileLabProtocol.legacyName($0) != nil })
        plan.append(.init(.nameWrite, response: .nameWrite, payload: bytes, write: true) { $0 == Data([0]) })
        plan.append(.init(.nameQuery, response: .nameResult) { MobileLabProtocol.legacyName($0) == value })
        runAdvanced(plan) { [weak self] _ in
            guard let self = self else { return }
            if let key = self.routeAliasKey, let route = self.currentBluetoothRoute { UserDefaults.standard.set(route, forKey: key) }
            self.name = value; UserDefaults.standard.set(value, forKey: "verifiedBoomName")
            self.setDisplayAlias(""); self.updateAudioRoute(self.audioRouteNames)
        }
    }
    private func eqReadSteps() -> [MobileLabProtocol.Step] {
        [.init(.presetQuery, response: .presetResult) { $0.count == 1 && ($0.first ?? 255) <= 4 },
         .init(.eqQuery, response: .eqResult) { MobileLabProtocol.eqValues($0) != nil }]
    }
    func readHardwareEQ() {
        runAdvanced(modelSteps(false) + eqReadSteps()) { [weak self] values in
            guard values.count >= 2 else { return }
            self?.verifiedPreset = values[values.count-2].first.map(Int.init)
            self?.verifiedEQ = MobileLabProtocol.eqValues(values[values.count-1])
        }
    }
    func applyHardwareEQ(preset: Int, bands: [Int]) {
        guard (0...4).contains(preset), let bytes = MobileLabProtocol.eqBytes(bands) else { return }
        var plan = modelSteps(true) + eqReadSteps()
        if preset == 4 { plan.append(.init(.eqWrite, response: .eqWrite, payload: bytes, write: true) { $0 == Data([0]) }) }
        plan.append(.init(.presetWrite, response: .presetWrite, payload: [UInt8(preset)], write: true) { $0 == Data([0]) })
        plan.append(.init(.presetQuery, response: .presetResult) { $0 == Data([UInt8(preset)]) })
        plan.append(.init(.eqQuery, response: .eqResult) { data in
            guard let actual = MobileLabProtocol.eqValues(data) else { return false }
            return preset != 4 || actual == bands
        })
        runAdvanced(plan) { [weak self] values in
            self?.verifiedPreset = preset; self?.verifiedEQ = values.last.flatMap(MobileLabProtocol.eqValues)
        }
    }
    private func capturedBoom3Steps() -> [MobileLabProtocol.Step] {
        [.init(.colorQuery, response: .colorResult) { MobileLabProtocol.colorModel($0) == "BOOM 3" },
         .init(.firmwareQuery, response: .firmwareResult) { $0 == Data([1,4,38]) }]
    }
    func readChargingDetails() {
        var plan = capturedBoom3Steps()
        plan.append(.init(.chargingQuery, response: .chargingResult) { MobileLabProtocol.charging($0) != nil })
        runAdvanced(plan) { [weak self] values in
            guard let self = self, let data = values.last, let reading = MobileLabProtocol.charging(data), let id = self.savedID else { return }
            let at = Date()
            self.chargingReading = reading; self.chargingReadAt = at
            self.battery = reading.percent; self.batteryUpdatedAt = at
            self.batteryPoll.markSuccess(target: id, now: at)
            self.recordBattery(reading.percent, id: id, at: at)
            self.observeLowBattery(reading.percent, id: id)
        }
    }
    func readSpeakerSound() {
        runAdvanced(modelSteps(false) + [.init(.soundQuery, response: .soundResult) { MobileLabProtocol.boolean($0) != nil }]) { [weak self] values in
            self?.speakerSound = values.last.flatMap(MobileLabProtocol.boolean)
        }
    }
    func setSpeakerSound(_ enabled: Bool) {
        let value: UInt8 = enabled ? 1 : 0
        let plan = modelSteps(true) + [
            .init(.soundQuery, response: .soundResult) { MobileLabProtocol.boolean($0) != nil },
            .init(.soundWrite, response: .soundWrite, payload: [value], write: true) { $0 == Data([0]) },
            .init(.soundQuery, response: .soundResult) { $0 == Data([value]) }]
        runAdvanced(plan) { [weak self] _ in self?.speakerSound = enabled }
    }
    func readSpeakerStandby() {
        runAdvanced(capturedBoom3Steps() + [.init(.standbyQuery, response: .standbyResult) { MobileLabProtocol.boolean($0) != nil }]) { [weak self] values in
            self?.speakerStandby = values.last.flatMap(MobileLabProtocol.boolean)
        }
    }
    func enableSpeakerStandby() {
        // Preserve remote wake; never disable the standby radio on BOOM 3.
        let plan = capturedBoom3Steps() + [
            .init(.standbyQuery, response: .standbyResult) { MobileLabProtocol.boolean($0) != nil },
            .init(.standbyWrite, response: .standbyWrite, payload: [1], write: true) { $0 == Data([0]) },
            .init(.standbyQuery, response: .standbyResult) { $0 == Data([1]) }]
        runAdvanced(plan) { [weak self] _ in self?.speakerStandby = true }
    }
    private func languageSteps(target: Int? = nil) -> [MobileLabProtocol.Step] {
        var current: Int?
        return [
            .init(.languageQuery, response: .languageResult) { data in
                guard data.count == 1, let b = data.first else { return false }
                current = Int(b); return target == nil || current == target
            },
            .init(.languageMaskQuery, response: .languageMaskResult) { data in
                let supported = MobileLabProtocol.supportedLanguages(data)
                guard let value = current, supported.contains(value) else { return false }
                return target.map { supported.contains($0) } ?? true
            }]
    }
    func readSpeakerLanguage() {
        runAdvanced(capturedBoom3Steps() + languageSteps()) { [weak self] values in
            guard values.count >= 2 else { return }
            self?.speakerLanguage = values[values.count-2].first.map(Int.init)
            self?.speakerLanguages = MobileLabProtocol.supportedLanguages(values[values.count-1])
        }
    }
    func changeSpeakerLanguage(_ target: Int) {
        guard MobileLabProtocol.languages.indices.contains(target) else { return }
        var plan = capturedBoom3Steps()
        plan += languageSteps()
        plan.append(.init(.languageMaskQuery, response: .languageMaskResult) { MobileLabProtocol.supportedLanguages($0).contains(target) })
        plan.append(.init(.languageWrite, response: .languageWrite, payload: [UInt8(target)], write: true) { $0 == Data([0]) })
        plan += languageSteps(target: target)
        runAdvanced(plan) { [weak self] values in
            self?.speakerLanguage = target
            if let mask = values.last { self?.speakerLanguages = MobileLabProtocol.supportedLanguages(mask) }
        }
    }
    func announceSpeakerBattery() {
        runAdvanced(capturedBoom3Steps() + [.init(.batteryAnnounce, response: .batteryAnnounce, write: true) { $0 == Data([0]) }]) { _ in }
    }
    private var scanCompleted = false
    private var targetedScan = false
    @Published private(set) var ueAdvertisementIDs = Set<UUID>()
    @Published private(set) var ueConnectedIDs = Set<UUID>()
    var hasDetectedUE: Bool { !ueAdvertisementIDs.isEmpty || !ueConnectedIDs.isEmpty }
    var scanSummary: String {
        "UE BLE: \(ueAdvertisementIDs.count) • GATT: \(ueConnectedIDs.count) • BLE: \(scanCount)"
    }
    private var verifiedNames: [UUID: String] = [:]
    private var rejected = Set<UUID>()
    private var signals: [UUID: Int] = [:]
    var unidentifiedCandidates: [CBPeripheral] {
        nearby.filter { p in !devices.contains(where: { $0.identifier == p.identifier }) && !rejected.contains(p.identifier) }
            .sorted { (signals[$0.identifier] ?? -127) > (signals[$1.identifier] ?? -127) }
    }
    func candidateLabel(_ p: CBPeripheral) -> String {
        verifiedNames[p.identifier] ?? advertisedNames[p.identifier] ?? p.name ?? (fe61Candidates.contains(p.identifier) ? "Ứng viên UE BOOM • " : "BLE ") + p.identifier.uuidString.suffix(6)
    }
    func isSaved(_ p: CBPeripheral) -> Bool { savedID == p.identifier }
    @Published private(set) var scanCount = 0
    private var advertisedNames: [UUID: String] = [:]
    private var audioRouteNames: [String] = []
    private var routeAliasKey: String? { savedID.map { "boom.audio.route." + $0.uuidString } }
    private var routeAlias: String? { routeAliasKey.flatMap { UserDefaults.standard.string(forKey: $0) } }
    var currentBluetoothRoute: String? { audioRouteNames.count == 1 ? audioRouteNames.first : nil }
    var canBindAudioRoute: Bool { selectedVerified && savedID != nil && currentBluetoothRoute != nil && !matchedAudioRoute }
    func bindCurrentAudioRoute() {
        guard canBindAudioRoute, let key = routeAliasKey, let output = currentBluetoothRoute else { return }
        UserDefaults.standard.set(output, forKey: key)
        updateAudioRoute(audioRouteNames)
    }
    var connectionLabel: String {
        if repeatingPower == false || powerInFlight == false || queuedPower == false { return "Đang tắt loa…" }
        if repeatingPower == true || powerInFlight == true || queuedPower == true { return "Đang bật loa…" }
        if retryPending { return "Đang kết nối lại BLE…" }
        if matchedAudioRoute { return selectedVerified ? "Âm thanh + BLE" : "Âm thanh • BLE chưa xác minh" }
        if writing { return selectedVerified ? "BLE • Đang đọc dữ liệu" : "Đang kết nối BLE" }
        if audioSpeaker != nil && !selectedVerified { return "Âm thanh • BLE chưa xác minh" }
        if selectedVerified { return "BLE • Chọn đầu ra âm thanh" }
        return status
    }
    var diagnosticText: String { logs.joined(separator: "\n") }
    @Published var note = "Chọn loa để bắt đầu."
    @Published private(set) var intent = PowerIntent()
    @Published private(set) var matchedAudioRoute = false
    @Published private(set) var powerInFlight: Bool? = nil
    @Published private(set) var queuedPower: Bool? = nil
    @Published private(set) var draining: UUID?
    @Published private(set) var retryPending = false
    private func cancelRetry() {
        if retryPending { retryPending = false; operationToken = UUID() }
    }
    private var queuedTarget: UUID?
    private var queuedAttempt = 0
    private var queuedNeedsLive = false
    private var queuedDeadline: TimeInterval = 0
    @Published private(set) var repeatingPower: Bool?
    private var repeatID: UUID?
    private var repeatWrites = 0
    private var repeatDeadline: TimeInterval = 0
    private var repeatCheckAt: TimeInterval?
    private var repeatSubmittedAt: TimeInterval?
    private var drainToken = UUID()
    private var foreground = true
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }
    var powerOffRequested: Bool { intent.on == false && intent.fresh(now: now) }
    var wantsPowerOn: Bool {
        PowerIntent.nextPowerAction(physical: freshPower, matchedRoute: matchedAudioRoute,
                                    lastIntent: intent.on, waiting: waking)
    }
    var waking: Bool { powerInFlight == true || queuedPower == true || intent.waiting(now: now, matchedRoute: matchedAudioRoute) }
    var powerBusy: Bool { repeatingPower != nil || powerInFlight != nil || queuedPower != nil || waking }
    var powerStatus: String {
        if repeatingPower == false || powerInFlight == false || queuedPower == false { return "Đang tắt loa…" }
        if repeatingPower == true { return "Đang bật loa…" }
        if let physical = freshPower { return physical ? "GATT: loa đang bật" : "GATT: loa standby" }
        if powerOffRequested { return "Đã gửi tắt • chưa xác nhận nguồn" }
        if matchedAudioRoute { return "Đã kết nối âm thanh" }
        if waking { return "Đang bật loa…" }
        if intent.bleReadback { return "BLE phản hồi • chưa xác nhận nguồn" }
        if intent.lastRouteOn { return "Mất kết nối âm thanh • chưa rõ nguồn" }
        if intent.on == true { return "Đã gửi bật • chưa xác nhận nguồn" }
        if intent.on == false { return "Đã gửi tắt • chưa xác nhận nguồn" }
        return "Chưa xác nhận nguồn"
    }
    private var batteryInFlight: Bool { switch task { case .battery, .wakeRead, .identity: return writing; default: return false } }
    var powerReady: Bool {
        foreground && central.state == .poweredOn && !powerBusy &&
            (!writing || (!submitted && target?.identifier == savedID))
    }
    func tick() {
        if advancedBusy { return }
        if foreground { checkVoiceUpdate(); if queuedPower == nil && !powerBusy { refreshHostMAC() } }
        var nextIntent = intent
        nextIntent.advance(now: now, matchedRoute: matchedAudioRoute)
        if nextIntent != intent { intent = nextIntent }
        if let _ = draining, drainingPeripheral?.state == .disconnected { drainToken = UUID(); draining = nil; drainingPeripheral = nil }
        if repeatingPower != nil && now >= repeatDeadline {
            clearQueuedPower(); stopPowerRepeat("Hết thời gian xác nhận nguồn; không gửi thêm.")
            if scanning { stopScan() }
        }
        if retryPending { return }
        if queuedPower != nil { runQueuedPower(); return }
        if foreground, central.state == .poweredOn, !writing, !scanning, draining == nil,
           let due = powerReadbackAt, now >= due, powerReadbackID == savedID {
            powerReadbackAt = nil; powerReadbackID = nil
            if let id = savedID, let p = savedDevice() ?? central.retrievePeripherals(withIdentifiers: [id]).first, p.state != .disconnecting {
                begin(p, task: .wakeRead)
            }
        }
        if repeatingPower != nil { servicePowerRepeat(); return }
        if scanRequested && foreground && central.state == .poweredOn && !writing && draining == nil && queuedPower == nil { scan() }
        // Same bounded, read-only wake recovery principle as Android LAB.53.
        // iOS has no verified Classic RFCOMM state query; BLE battery only
        // proves the selected BLE device responded, not that its amplifier is on.
        if foreground, central.state == .poweredOn, !writing, !scanning, draining == nil,
           queuedPower == nil, !scanRequested, intent.wakeProbeDue(now: now, matchedRoute: matchedAudioRoute),
           let p = savedDevice(), p.identifier == savedID, p.state != .disconnecting {
            intent.markWakeProbe(now: now)
            begin(p, task: .wakeRead)
        }
    }
    func updateAudioRoute(_ names: [String]) {
        audioRouteNames = names
        let speaker = PowerIntent.ueAudioRoute(names)
        if audioSpeaker != speaker { audioSpeaker = speaker }
        let matched = savedID != nil && PowerIntent.matchesRoute(name: name, outputs: names, alias: routeAlias)
        let wasMatched = matchedAudioRoute
        if matched != matchedAudioRoute { matchedAudioRoute = matched }
        if advancedBusy && (!matched || names != previousAdvancedRoute) { advancedTransport.cancel() }
        if repeatingPower != nil && speaker != nil && !matched {
            clearQueuedPower(); stopPowerRepeat("Đầu ra Bluetooth đã đổi; dừng gửi lại nguồn.")
        }
        var nextIntent = intent
        nextIntent.observeRoute(matched, wasMatched: wasMatched, now: now)
        if nextIntent != intent { intent = nextIntent }
        // Retry the control channel once per active audio route, even when the
        // saved CoreBluetooth UUID or the default name is stale. No power writes.
        if speaker == nil { autoRecoveryRoute = nil; learnedRoute = nil; hostProbe.cancel() }
        if speaker != nil && !wasMatched && matched { nextHostProbe = 0; hostProbeStatus = "Chờ kết nối loa để tự lấy MAC" }
        if let speaker = speaker, autoRecoveryRoute != speaker, foreground,
           central.state == .poweredOn, !selectedVerified, !writing, !scanning,
           draining == nil, !retryPending, !powerBusy, !powerOffRequested {
            autoRecoveryRoute = speaker
            triedDuringRecovery.removeAll()
            reconnectSelected()
        }
    }
    func setForeground(_ active: Bool) {
        guard foreground != active else { return }
        foreground = active
        trace("Lifecycle foreground=\(active); retained=\(retainedPeripheral?.state.rawValue ?? -1)")
        if !active {
            advancedTransport.cancel()
            lowBatterySpeech.stopSpeaking(at: .immediate)
            hostProbe.cancel(); learnedRoute = nil; nextHostProbe = 0
            let resume = recoveringSelection && (scanning || scanRequested)
            cancelRetry()
            stopScan(); clearQueuedPower(); stopPowerRepeat()
            scanRequested = resume
            // Do not tear down the verified idle BLE link on every app switch.
            // No new commands or polling are started in the background.
            if writing && !submitted {
                finish("Đã dừng thao tác khi rời ứng dụng.", retain: true)
            }
            if retainedPeripheral?.state != .connected { selectedVerified = false }
        } else if retainedPeripheral?.state != .connected {
            selectedVerified = false
        }
    }
    private func stopPowerRepeat(_ message: String? = nil) {
        repeatingPower = nil; repeatID = nil; repeatWrites = 0
        repeatDeadline = 0; repeatCheckAt = nil; repeatSubmittedAt = nil
        if let message = message { note = message; trace(message) }
    }
    private func servicePowerRepeat() {
        guard let on = repeatingPower, let id = repeatID else { return }
        guard foreground, central.state == .poweredOn, savedID == id,
              audioSpeaker == nil || matchedAudioRoute else {
            clearQueuedPower(); stopPowerRepeat("Dừng gửi lại nguồn vì loa hoặc đầu ra đã thay đổi."); return
        }
        guard !writing, !scanning, draining == nil, queuedPower == nil, !retryPending else { return }
        guard repeatWrites > 0 else { stopPowerRepeat("Chưa gửi được lệnh nguồn sau khi thử kết nối lại."); return }
        guard let due = repeatCheckAt, now >= due else { return }
        let physical = repeatSubmittedAt.map { reportedPowerAt >= $0 } == true ? freshPower : nil
        switch PowerRepeatPolicy.decide(on: on, physical: physical, matchedRoute: matchedAudioRoute, writes: repeatWrites) {
        case .confirmed:
            stopPowerRepeat("Đã xác nhận \(on ? "bật" : "tắt") qua trạng thái hoặc đầu ra.")
        case .unconfirmed:
            stopPowerRepeat(!on && !matchedAudioRoute && physical == nil ?
                "Đã ngắt đầu ra loa; chưa xác nhận nguồn GATT, không gửi thêm." :
                "Chưa xác nhận nguồn sau \(repeatWrites) lần gửi.")
        case .retry:
            repeatCheckAt = nil
            powerReadbackAt = nil; powerReadbackID = nil
            trace("Power repeat: same action=\(on ? "on" : "off"), next write=\(repeatWrites + 1)/\(PowerRepeatPolicy.maxWrites)")
            queuePower(on, id: id)
            runQueuedPower()
        }
    }
    private func markPowerRepeatSubmitted(_ peripheral: CBPeripheral, on: Bool) {
        guard repeatID == peripheral.identifier, repeatingPower == on else { return }
        repeatWrites += 1; repeatSubmittedAt = now
        repeatCheckAt = now + PowerRepeatPolicy.delay(on: on)
        trace("Power write attempt \(repeatWrites)/\(PowerRepeatPolicy.maxWrites)")
    }
    private func schedulePowerRepeatCheck(_ on: Bool) {
        guard repeatingPower == on, repeatID == savedID else { return }
        repeatCheckAt = now + PowerRepeatPolicy.delay(on: on)
    }
    private func clearQueuedPower() {
        if queuedPower != nil { queuedPower = nil }
        queuedTarget = nil; queuedAttempt = 0; queuedNeedsLive = false; queuedDeadline = 0
    }
    private func queuePower(_ on: Bool, id: UUID, attempt: Int = 0, needsLive: Bool = false) {
        queuedTarget = id; queuedAttempt = attempt; queuedNeedsLive = needsLive
        queuedDeadline = now + 35; queuedPower = on
    }
    private func runQueuedPower() {
        guard let on = queuedPower, let id = queuedTarget else { return }
        guard foreground, central.state == .poweredOn else { return }
        if now >= queuedDeadline {
            clearQueuedPower(); stopPowerRepeat(); if scanning { stopScan() }
            note = "Hết thời gian tìm lại loa để gửi lệnh nguồn."; trace("Power queue expired before write")
            return
        }
        guard !writing, draining == nil else { return }
        guard repeatingPower == on, repeatID == id, now < repeatDeadline,
              savedID == id, hasPowerDestination,
              audioSpeaker == nil || matchedAudioRoute else {
            clearQueuedPower(); stopPowerRepeat(); note = "Loa hoặc đầu ra đã thay đổi; chưa gửi lệnh."; trace(note); return
        }
        let p = queuedNeedsLive ? liveDevice(id) : (savedDevice() ?? central.retrievePeripherals(withIdentifiers: [id]).first)
        guard let p = p, p.identifier == id, p.state != .disconnecting else {
            queuedNeedsLive = true
            if !scanning { recoveringSelection = false; scan() }
            return
        }
        let attempt = queuedAttempt
        clearQueuedPower(); if scanning { stopScan() }
        failedIDs.remove(id)
        begin(p, task: .power(on), attempt: attempt)
    }
    private func retryUnsentPower(_ oldTask: Task, peripheral: CBPeripheral, attempt: Int, submitted: Bool) -> Bool {
        guard case .power(let on) = oldTask,
              repeatingPower == on, repeatID == peripheral.identifier, now < repeatDeadline,
              PowerIntent.mayRetryPower(attempt: attempt, submitted: submitted, sameSpeaker: savedID == peripheral.identifier),
              foreground, central.state == .poweredOn else { return false }
        markConnectionFailure(peripheral)
        queuePower(on, id: peripheral.identifier, attempt: 1, needsLive: true)
        trace("Power retry: wait for same saved BLE advertisement; no prior write")
        return true
    }
    private func recordPower(_ on: Bool) {
        intent.record(on, now: now, matchedRoute: matchedAudioRoute)
        reportedPower = nil; powerReadbackID = savedID; powerReadbackAt = now + 3
        schedulePowerRepeatCheck(on)
    }
    private var logs: [String] = []
    private enum Task { case verify, probe, battery, wakeRead, power(Bool), identity }
    @Published private(set) var identityDescription = "Chưa đọc model/màu"
    @Published private(set) var detectedArtworkID: String?
    @Published private(set) var identityFields: [String: String] = [:]
    private var identityReads: [CBCharacteristic] = []
    private var identityReading: CBCharacteristic?
    private var identityCode: Int?
    private func clearIdentity() {
        identityDescription = "Chưa đọc model/màu"; detectedArtworkID = nil; identityFields = [:]
    }
    func readIdentity() {
        guard foreground, !writing, !scanning, draining == nil, !powerBusy, !retryPending, !advancedBusy,
              central.state == .poweredOn, let p = savedDevice() else { note = "Chọn loa BLE đã xác minh và thử lại."; return }
        begin(p, task: .identity)
    }
    private func nextIdentityRead(_ p: CBPeripheral) {
        if identityCode != nil { identityReads.removeAll { $0.uuid == labColor4 || $0.uuid == labColor3 } }
        if !identityReads.isEmpty {
            let c = identityReads.removeFirst()
            identityReading = c; p.readValue(for: c); return
        }
        identityReading = nil
        readVerifiedBattery(p)
    }
    private var task: Task = .verify
    private var central: CBCentralManager!
    private var target: CBPeripheral?
    private var power: CBCharacteristic?
    private var batteryChar: CBCharacteristic?
    private var deviceNameChar: CBCharacteristic?
    private var readingDeviceName = false
    private var fe61Candidates = Set<UUID>()
    private var autoRecoveryRoute: String?
    private var pendingServices = Set<ObjectIdentifier>()
    private var serviceQueue: [CBService] = []
    private var discoveryComplete = false
    private var scanToken = UUID()
    private var operationToken = UUID()
    private var scanRequested = false
    // retrievePeripherals returns cached identities, not proof of reachability.
    private var failedIDs = Set<UUID>()
    private var liveAdvertisements: [UUID: (peripheral: CBPeripheral, at: TimeInterval)] = [:]
    private var triedDuringRecovery = Set<UUID>()
    private var recoveryAutoScheduled = false
    private var recoveringSelection = false
    private func liveDevice(_ id: UUID) -> CBPeripheral? {
        if let p = central.retrieveConnectedPeripherals(withServices: hints).first(where: { $0.identifier == id }) { return p }
        if let seen = liveAdvertisements[id], now - seen.at <= 20, seen.peripheral.state != .disconnecting { return seen.peripheral }
        return nil
    }
    private func markConnectionFailure(_ p: CBPeripheral) {
        failedIDs.insert(p.identifier)
        liveAdvertisements.removeValue(forKey: p.identifier)
        triedDuringRecovery.insert(p.identifier)
        trace("No BLE connection for \(p.identifier.uuidString.suffix(6)); state=\(p.state.rawValue)")
    }
    func isUnavailable(_ p: CBPeripheral) -> Bool {
        failedIDs.contains(p.identifier) && liveDevice(p.identifier) == nil
    }
    private func recoverSelection() {
        recoveringSelection = true
        scan(force: true)
    }
    private var submitted = false
    private var ownsConnection = false
    // Retain the selected peripheral across successful operations. Never reuse a
    // timed-out operation or retain a different speaker selected for probing.
    private var retainedPeripheral: CBPeripheral?
    private var retainedOwned = false
    private func releaseRetained() {
        let p = retainedPeripheral; let close = retainedOwned
        retainedPeripheral = nil; retainedOwned = false
        if let p = p, close, p !== target, p.state != .disconnected {
            central.cancelPeripheralConnection(p)
        }
    }
    private var attempt = 0
    private var batteryPoll = BatteryPollPolicy()
    @Published private(set) var batteryUpdatedAt: Date?
    private let savedPeripheralKey = "verifiedBoomPeripheralUUID"
    private var savedID: UUID? { UserDefaults.standard.string(forKey: savedPeripheralKey).flatMap(UUID.init(uuidString:)) }
    var hasSelection: Bool { ready || savedID != nil }
    var selectedSpeakerID: UUID? { savedID }
    var selectedEQStorageID: String? { savedID?.uuidString }
    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        name = UserDefaults.standard.string(forKey: "verifiedBoomName") ?? "BOOM 3"
        if let id = savedID { loadHistory(id) }
    }
    private func trace(_ line: String) {
        logs.append(line)
        if logs.count > 120 { logs.removeFirst(logs.count - 120) }
    }
    private func addCandidate(_ p: CBPeripheral) {
        if !scanBuffer.devices.contains(where: { $0.identifier == p.identifier }) { scanBuffer.devices.append(p) }
    }
    private func savedDevice() -> CBPeripheral? {
        guard let id = savedID else { return nil }
        if let p = retainedPeripheral, p.identifier == id, p.state == .connected { return p }
        if let p = liveDevice(id) { return p }
        guard !failedIDs.contains(id) else { return nil }
        return central.retrievePeripherals(withIdentifiers: [id]).first
            ?? devices.first(where: { $0.identifier == id })
    }
    private func recoverKnownDevices() {
        let knownUE = central.retrieveConnectedPeripherals(withServices: ueScanServices)
        let ids = Set(knownUE.map(\.identifier))
        if ueConnectedIDs != ids { ueConnectedIDs = ids }
        for p in knownUE {
            addCandidate(p)
            scanBuffer.details[p.identifier] = "BLE dịch vụ UE đang kết nối"
        }
        for p in central.retrieveConnectedPeripherals(withServices: hints) {
            let n = p.name ?? ""
            if p.identifier == savedID || PowerIntent.ueAudioRoute([n]) != nil || PowerIntent.matchesRoute(name: n, outputs: audioRouteNames) { addCandidate(p) }
            else if !scanBuffer.nearby.contains(where: { $0.identifier == p.identifier }) { scanBuffer.nearby.append(p) }
        }
        if let p = savedDevice() { addCandidate(p) }
        else if let id = savedID, let cached = central.retrievePeripherals(withIdentifiers: [id]).first { addCandidate(cached) }
        publishScan()
    }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: bluetoothInfo = "Bluetooth đã bật"
        case .poweredOff: bluetoothInfo = "Bluetooth đang tắt"
        case .unauthorized: bluetoothInfo = "Chưa cấp quyền Bluetooth (kiểm tra cả LiveContainer)"
        case .unsupported: bluetoothInfo = "Thiết bị không hỗ trợ BLE"
        case .resetting: bluetoothInfo = "Bluetooth đang khởi động lại"
        default: bluetoothInfo = "Đang khởi tạo Bluetooth"
        }
        bluetoothInfo += CBManager.authorization == .allowedAlways ? " • Đã cấp quyền" : " • Kiểm tra quyền"
        if central.state == .poweredOn {
            ready = savedID != nil
            trace("Central poweredOn; authorization=\(CBManager.authorization.rawValue); power pipeline 0.3.41")
            status = ready ? "Loa đã lưu" : "Chưa chọn loa"
            recoverKnownDevices()
            if scanRequested && foreground { scan() }
            else if UserDefaults.standard.object(forKey: "autoBattery") == nil || UserDefaults.standard.bool(forKey: "autoBattery") { pollBattery() }
        } else {
            trace("Central state=\(central.state.rawValue)")
            failedIDs.removeAll(); liveAdvertisements.removeAll(); triedDuringRecovery.removeAll(); recoveringSelection = false
            cancelRetry(); clearQueuedPower(); stopPowerRepeat(); intent.reset(); matchedAudioRoute = false
            hostProbe.cancel(); learnedRoute = nil; nextHostProbe = 0; reportedPower = nil; standbyAddress = nil; standbyHostDetected = false
            powerReadbackAt = nil; powerReadbackID = nil
            releaseRetained()
            let resumeScan = scanRequested || scanning
            stopScan(); finish("Bluetooth chưa sẵn sàng")
            scanRequested = resumeScan
            ready = false; selectedVerified = false; status = "Bluetooth chưa sẵn sàng"; draining = nil; drainingPeripheral = nil
        }
    }
    func stopScan() {
        scanRequested = false
        if scanning { central.stopScan(); scanning = false }
        targetedScan = false
        scanToken = UUID(); publishScan()
    }
    func openSelection() {
        guard !scanning, !writing else { return }
        guard central.state == .poweredOn else { scan(); return }
        recoverKnownDevices()
        if savedID != nil {
            if !selectedVerified && !retryPending { reconnectSelected() }
            else { note = "Chạm loa đã lưu để kết nối lại BLE." }
            return
        }
        if !selectedVerified { scan() }
    }
    func reconnectSelected() {
        guard foreground, central.state == .poweredOn, !writing, draining == nil, queuedPower == nil, !powerBusy, !retryPending else { return }
        recoverKnownDevices()
        if selectedVerified, retainedPeripheral?.state == .connected {
            note = "BLE đã xác minh"
            return
        }
        if let id = savedID, let p = liveDevice(id), p.state != .disconnecting {
            triedDuringRecovery.remove(id)
            begin(p, task: .verify)
        } else {
            triedDuringRecovery.removeAll()
            recoverSelection()
        }
    }
    func cancelReadOnlyOperation() {
        cancelRetry()
        guard writing, !submitted else { return }
        if case .power = task { return }
        finish("Đã hủy xác minh BLE.")
    }
    func scan(force: Bool = false) {
        guard !scanning || force else { return }
        if force { cancelReadOnlyOperation() }
        guard !retryPending else { return }
        scanRequested = true
        guard foreground, central.state == .poweredOn else { note = bluetoothInfo + " • Sẽ quét khi sẵn sàng."; return }
        guard !writing, draining == nil, queuedPower == nil || queuedNeedsLive else { note = "Đang xử lý BLE; sẽ tự quét tiếp."; return }
        scanRequested = false
        stopScan(); scanCompleted = false; scanBuffer = ScanSnapshot(); scanCount = 0; advertisedNames.removeAll(); signals.removeAll(); rejected.removeAll(); verifiedNames.removeAll(); fe61Candidates.removeAll()
        recoverKnownDevices()
        ueAdvertisementIDs.removeAll()
        scanning = true; targetedScan = false
        note = "Đang quét tất cả BLE để tìm loa UE BOOM…"
        recoveryAutoScheduled = false
        trace("Start scan; recovered=\(scanBuffer.devices.count), route=\(audioRouteNames.joined(separator: ","))")
        let token = UUID(); scanToken = token
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        trace("Unfiltered scan (macOS discovery strategy)")
        DispatchQueue.main.asyncAfter(deadline: .now() + 30) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.stopScan(); self.scanCompleted = true; self.recoverKnownDevices()
            self.recoveringSelection = false
            self.trace("Scan ended; UE advertisements=\(self.ueAdvertisementIDs.count), connected UE=\(self.ueConnectedIDs.count), connectable=\(self.scanCount), candidates=\(self.devices.count)")
            if self.queuedPower != nil { self.runQueuedPower(); return }
            if self.recoverFromScan() { return }
            self.note = !self.hasDetectedUE && !self.selectedVerified ? "Chưa tìm thấy BLE của UE BOOM. Thử bật chế độ ghép đôi trên loa rồi quét lại." : "Chọn loa để xác minh GATT nguồn UE."
        }
        scheduleSavedRecovery()
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard scanning else { return }
        let advertisedName = (advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? "").trimmingCharacters(in: .controlCharacters.union(.whitespacesAndNewlines))
        let cachedName = (peripheral.name ?? "").trimmingCharacters(in: .controlCharacters.union(.whitespacesAndNewlines))
        let n = advertisedName.isEmpty ? cachedName : advertisedName
        if !n.isEmpty { advertisedNames[peripheral.identifier] = n }
        let advertised = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let overflow = advertisementData[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []
        let data = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] ?? [:]
        let uuids = advertised + overflow + Array(data.keys)
        let manufacturer = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data
        if peripheral.identifier == savedID, let manufacturer = manufacturer,
           let address = PowerIntent.standbyHost(from: manufacturer) {
            if standbyAddress?.address != address { trace("UE standby advertisement: last host available (address hidden)") }
            standbyAddress = (peripheral.identifier, address, now); standbyHostDetected = true
        }
        let logitech = manufacturer.map { Array($0.prefix(2)) == [0xE0, 0x00] } ?? false
        let markers = (logitech ? ["Logitech 00E0"] : []) + uuids.map { $0.uuidString }
        let connectable = (advertisementData[CBAdvertisementDataIsConnectable] as? NSNumber)?.boolValue ?? true
        let ueHint = targetedScan || PowerIntent.hasObservedBoomAdvertisement(uuids.map { $0.uuidString }) || uuids.contains(CBUUID(string: "FE9F"))
        if ueHint && !ueAdvertisementIDs.contains(peripheral.identifier) {
            ueAdvertisementIDs.insert(peripheral.identifier)
            trace("UE service candidate \(peripheral.identifier.uuidString.suffix(6)); connectable=\(connectable); targeted=\(targetedScan)")
        }
        let likely = ueHint || peripheral.identifier == savedID || n.lowercased().contains("boom") || n.lowercased().contains("ultimate ears") || PowerIntent.matchesRoute(name: n, outputs: audioRouteNames) || logitech || PowerIntent.hasObservedBoomAdvertisement(uuids.map { $0.uuidString }) || uuids.contains(CBUUID(string: "FE9F"))
        if !connectable {
            if likely && scanBuffer.details[peripheral.identifier] == nil {
                scanBuffer.details[peripheral.identifier] = "BLE không nhận kết nối"
                trace("Advertisement \(peripheral.identifier.uuidString.suffix(6)) \(n) \(markers.joined(separator: "/")) nonconnectable")
            }
            return
        }
        liveAdvertisements[peripheral.identifier] = (peripheral, now)
        guard likely || scanBuffer.nearby.count < 160 || scanBuffer.nearby.contains(where: { $0.identifier == peripheral.identifier }) else { return }
        if !scanBuffer.nearby.contains(where: { $0.identifier == peripheral.identifier }) {
            scanBuffer.nearby.append(peripheral)
            scanCount = scanBuffer.nearby.count
            trace("Scan \(peripheral.identifier.uuidString.suffix(6)) \(n) \(markers.joined(separator: "/")) RSSI=\(RSSI) connectable=\(connectable)")
        }
        let signal = Int((Double(truncating: RSSI) / 5).rounded()) * 5
        signals[peripheral.identifier] = signal
        scanBuffer.details[peripheral.identifier] = [n, markers.joined(separator: "/"), "\(signal) dBm"].filter { !$0.isEmpty }.joined(separator: " · ")
        if PowerIntent.hasObservedBoomAdvertisement(uuids.map { $0.uuidString }) { fe61Candidates.insert(peripheral.identifier) }
        if likely { addCandidate(peripheral) }
        scheduleScanPublish()
        if queuedTarget == peripheral.identifier { runQueuedPower() }
        else { scheduleSavedRecovery() }
    }
    private func scheduleSavedRecovery() {
        guard recoveringSelection, scanning, queuedPower == nil, !recoveryAutoScheduled,
              let id = savedID, !triedDuringRecovery.contains(id), liveDevice(id) != nil else { return }
        recoveryAutoScheduled = true
        let token = scanToken
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.recoveryAutoScheduled = false
            guard self.scanning, !self.writing, self.savedID == id,
                  !self.triedDuringRecovery.contains(id), let p = self.liveDevice(id) else { return }
            self.triedDuringRecovery.insert(id)
            self.begin(p, task: .verify)
        }
    }
    // Use current reachability, not the existence of a cached UUID, to decide
    // whether discovery may recover a stale selection. Names/advertisements
    // alone never authorize commands; begin(.verify/.probe) must find UE GATT.
    @discardableResult
    private func recoverFromScan() -> Bool {
        guard foreground, central.state == .poweredOn, !writing, !scanning,
              draining == nil, !selectedVerified, !retryPending, !powerBusy,
              audioSpeaker != nil else { return false }
        if let id = savedID, !triedDuringRecovery.contains(id), let p = liveDevice(id) {
            triedDuringRecovery.insert(id)
            begin(p, task: .verify)
            return true
        }
        let available = scanBuffer.devices.filter { p in
            p.identifier != savedID && !triedDuringRecovery.contains(p.identifier) &&
                !rejected.contains(p.identifier) && liveDevice(p.identifier) != nil
        }
        let named = available.filter { p in
            let label = advertisedNames[p.identifier] ?? p.name ?? ""
            return PowerIntent.matchesRoute(name: label, outputs: audioRouteNames)
        }
        if named.count == 1, let p = named.first {
            triedDuringRecovery.insert(p.identifier)
            // Exact current audio-route name plus unique candidate; GATT is
            // still verified before changing the saved selection.
            begin(p, task: .verify)
            return true
        }
        let hinted = available.filter { p in
            fe61Candidates.contains(p.identifier) || ueConnectedIDs.contains(p.identifier) ||
                ueAdvertisementIDs.contains(p.identifier)
        }
        if named.isEmpty, hinted.count == 1, let p = hinted.first {
            triedDuringRecovery.insert(p.identifier)
            // Anonymous UE: only discover GATT, then let the user select it.
            probe(p)
            return true
        }
        // A cached peripheral may be connectable without advertising. Try the
        // saved identity once, including after a previous session's timeout.
        if let id = savedID, !triedDuringRecovery.contains(id),
           let p = central.retrievePeripherals(withIdentifiers: [id]).first,
           p.state != .disconnecting {
            triedDuringRecovery.insert(id)
            begin(p, task: .verify)
            return true
        }
        return false
    }
    func disconnect() {
        guard !writing else { return }
        advancedTransport.cancel(); stopPowerRepeat()
        failedIDs.removeAll(); triedDuringRecovery.removeAll(); liveAdvertisements.removeAll(); recoveringSelection = false
        autoRecoveryRoute = audioSpeaker
        hostProbe.cancel(); learnedRoute = nil; nextHostProbe = 0
        standbyAddress = nil; standbyHostDetected = false; reportedPower = nil; powerReadbackAt = nil; powerReadbackID = nil
        cancelRetry(); clearQueuedPower(); stopScan(); releaseRetained(); finish("Đã xóa lựa chọn BLE."); intent.reset(); matchedAudioRoute = false
        UserDefaults.standard.removeObject(forKey: "boom.audio.route." + (savedID?.uuidString ?? ""))
        UserDefaults.standard.removeObject(forKey: savedPeripheralKey)
        UserDefaults.standard.removeObject(forKey: "verifiedBoomName")
        batteryPoll = BatteryPollPolicy(); batteryUpdatedAt = nil; batteryHistory = []; clearIdentity()
        displayAlias = ""; verifiedEQ = nil; verifiedPreset = nil
        chargingReading = nil; chargingReadAt = nil; batteryHealth = nil
        speakerSound = nil; speakerStandby = nil; speakerLanguage = nil; speakerLanguages = []
        ready = false; selectedVerified = false; scanCompleted = false; battery = nil; name = "BOOM 3"; status = "Chưa chọn loa"
    }
    func connect(_ p: CBPeripheral) {
        guard !writing, draining == nil, queuedPower == nil else { note = "Đang xử lý BLE."; return }
        if repeatID != nil && repeatID != p.identifier { stopPowerRepeat() }
        if isSaved(p), selectedVerified, retainedPeripheral?.state == .connected {
            note = "BLE đã xác minh"
            return
        }
        triedDuringRecovery.removeAll()
        // An explicit tap may retry a cached peripheral even if it was marked
        // unavailable. Do not send a power command until GATT is rediscovered.
        failedIDs.remove(p.identifier)
        triedDuringRecovery.insert(p.identifier)
        begin(liveDevice(p.identifier) ?? p, task: .verify)
    }
    func probe(_ p: CBPeripheral) {
        guard !writing, draining == nil, queuedPower == nil else { note = "Đang xử lý BLE."; return }
        begin(p, task: .probe)
    }
    private func begin(_ p: CBPeripheral, task: Task, attempt: Int = 0) {
        guard foreground, central.state == .poweredOn, !writing else { note = bluetoothInfo; return }
        guard draining == nil, p.state != .disconnecting else { note = "Đang giải phóng BLE; hãy thử lại."; return }
        cancelRetry(); stopScan(); scanCompleted = true; self.task = task; self.attempt = attempt
        target = p; submitted = false; writing = true
        identityReads = []; identityReading = nil; identityCode = nil
        if case .power(let on) = task { powerInFlight = on } else { powerInFlight = nil }
        power = nil; batteryChar = nil; deviceNameChar = nil; stateChar = nil; stateReadStarted = false; readingDeviceName = false; pendingServices = []; serviceQueue.removeAll(); discoveryComplete = false
        if let old = retainedPeripheral, old !== p { releaseRetained(); selectedVerified = false; hostProbe.cancel(); learnedRoute = nil; nextHostProbe = 0 }
        ownsConnection = p.state != .connected || (retainedPeripheral === p && retainedOwned)
        p.delegate = self
        if !selectedVerified || savedID != p.identifier { status = "Đang kết nối BLE" }
        note = "Đang kết nối BLE…"
        trace("Connect \(p.identifier.uuidString.suffix(6)) task=\(task) state=\(p.state.rawValue) attempt=\(attempt) live=\(liveDevice(p.identifier) != nil)")
        let token = UUID(); operationToken = token
        if p.state == .connected {
            if case .power(let on) = task, retainedPeripheral === p, selectedVerified,
               let c = p.services?.flatMap({ $0.characteristics ?? [] }).first(where: { $0.uuid == powerUUID && $0.properties.contains(.write) }) {
                power = c; discoveryComplete = true
                trace("Power: use verified characteristic on existing BLE link")
                sendPower(p, characteristic: c, on: on)
            } else { discoverServices(p) }
        } else { central.connect(p, options: nil) }
        let timeout: TimeInterval = { switch task { case .battery, .wakeRead: return 10; case .probe, .power, .verify: return 22; case .identity: return 22 } }()
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout) { [weak self] in
            guard let self = self, self.operationToken == token, self.writing else { return }
            let oldTask = self.task
            let noLink = p.state != .connected
            let wasSubmitted = self.submitted
            let oldAttempt = self.attempt
            let mayRetry = !wasSubmitted && oldAttempt == 0 && self.queuedPower == nil
            if noLink && !wasSubmitted { self.markConnectionFailure(p) }
            if wasSubmitted, case .power(let on) = oldTask { self.recordPower(on) }
            self.finish(wasSubmitted ? "Đã gửi lệnh; chưa xác nhận nguồn." : noLink ? "Không nhận được phản hồi kết nối BLE." : "Hết thời gian đọc GATT.")
            if self.retryUnsentPower(oldTask, peripheral: p, attempt: oldAttempt, submitted: wasSubmitted) { return }
            if case .power = oldTask { if !wasSubmitted { self.stopPowerRepeat("Không kết nối được BLE để gửi nguồn.") }; return }
            if self.queuedPower != nil { return }
            if noLink && self.savedID == p.identifier { self.recoverSelection() }
            else if case .verify = oldTask { self.recoverSelection() }
            else if mayRetry && !noLink { self.retryConnection(p, task: oldTask) }
        }
    }
    private func finish(_ message: String, retain: Bool = false) {
        speakTarget = nil
        operationToken = UUID(); let p = target
        let keep = retain && central.state == .poweredOn && discoveryComplete &&
            (power != nil || batteryChar != nil) && p?.identifier == savedID && p?.state == .connected
        let close = ownsConnection && !keep
        if !keep, p?.identifier == savedID { selectedVerified = false }
        if keep, let p = p {
            retainedPeripheral = p; retainedOwned = ownsConnection
            selectedVerified = power != nil
            trace("Retain BLE \(p.identifier.uuidString.suffix(6)); power=\(selectedVerified)")
        } else if let p = p, retainedPeripheral === p {
            retainedPeripheral = nil; retainedOwned = false
        }
        target = nil; ownsConnection = false; submitted = false; writing = false; powerInFlight = nil
        identityReads = []; identityReading = nil; identityCode = nil
        power = nil; batteryChar = nil; deviceNameChar = nil; stateChar = nil; stateReadStarted = false; readingDeviceName = false; pendingServices = []; serviceQueue.removeAll(); discoveryComplete = false
        ready = central.state == .poweredOn && savedID != nil
        status = ready ? (selectedVerified ? "BLE đã xác minh" : "Loa đã lưu") : (audioSpeaker != nil ? "Đã kết nối âm thanh • chưa xác minh BLE" : "Chưa chọn loa")
        note = message.isEmpty && keep ? (selectedVerified ? "BLE đã xác minh" : "BLE đọc pin • chưa có GATT nguồn") : message
        if !message.isEmpty { trace(message) }
        if let p = p, close, p.state != .disconnected {
            draining = p.identifier; drainingPeripheral = p; let token = UUID(); drainToken = token
            central.cancelPeripheralConnection(p)
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self, weak p] in
                guard let self = self, self.drainToken == token else { return }
                // Do not reuse a peripheral still disconnecting.
                if p?.state == .disconnected || p == nil {
                    self.draining = nil; self.drainingPeripheral = nil; self.runQueuedPower()
                } else {
                    self.clearQueuedPower()
                    self.note = "BLE đang ngắt kết nối. Chờ Bluetooth sẵn sàng rồi thử lại."
                }
            }
        } else { DispatchQueue.main.async { [weak self] in self?.runQueuedPower() } }
    }
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard writing, target === peripheral else { return }
        discoverServices(peripheral)
    }
    private func discoverServices(_ peripheral: CBPeripheral) {
        failedIDs.remove(peripheral.identifier)
        note = "Đã nối BLE • Đang tìm dịch vụ GATT…"
        trace("Connected; discovering services")
        peripheral.discoverServices(nil)
    }
    private func retryConnection(_ peripheral: CBPeripheral, task: Task) {
        switch task { case .verify, .power: break; default: return }
        let token = operationToken
        let selection = savedID
        retryPending = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) { [weak self] in
            guard let self = self, self.operationToken == token, self.retryPending else { return }
            self.retryPending = false
            guard self.savedID == selection, !self.writing, !self.scanning, !self.scanRequested,
                  self.draining == nil, self.foreground, self.queuedPower == nil,
                  self.central.state == .poweredOn, peripheral.state != .disconnecting else { return }
            self.begin(peripheral, task: task, attempt: 1)
        }
    }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard target === peripheral else { return }
        let oldTask = task, oldAttempt = attempt, wasSubmitted = submitted
        markConnectionFailure(peripheral)
        finish("Kết nối thất bại: \(error?.localizedDescription ?? "không rõ")")
        if retryUnsentPower(oldTask, peripheral: peripheral, attempt: oldAttempt, submitted: wasSubmitted) { return }
        if case .power = oldTask { if !wasSubmitted { stopPowerRepeat("Không kết nối được BLE để gửi nguồn.") }; return }
        if queuedPower != nil { return }
        if savedID == peripheral.identifier { recoverSelection() }
        else if case .verify = oldTask { recoverSelection() }
    }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        trace("Disconnected \(peripheral.identifier.uuidString.suffix(6)); error=\(error?.localizedDescription ?? "none")")
        if retainedPeripheral === peripheral { retainedPeripheral = nil; retainedOwned = false }
        if savedID == peripheral.identifier { selectedVerified = false }
        if draining == peripheral.identifier { drainToken = UUID(); draining = nil; drainingPeripheral = nil; runQueuedPower(); return }
        guard target === peripheral else {
            if savedID == peripheral.identifier && foreground && audioSpeaker != nil && !powerOffRequested && !powerBusy && powerReadbackAt == nil && !scanning && !writing {
                markConnectionFailure(peripheral)
                recoverSelection()
            }
            return
        }
        let oldTask = task, oldAttempt = attempt, wasSubmitted = submitted
        if wasSubmitted, case .power(let on) = oldTask { recordPower(on) }
        finish(wasSubmitted ? "BLE ngắt sau khi gửi lệnh; kiểm tra nguồn thực tế." : "BLE đã ngắt: \(error?.localizedDescription ?? "không rõ")")
        if !retryUnsentPower(oldTask, peripheral: peripheral, attempt: oldAttempt, submitted: wasSubmitted), case .power = oldTask, !wasSubmitted { stopPowerRepeat("BLE ngắt trước khi gửi nguồn.") }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard writing, target === peripheral else { return }
        guard error == nil, let services = peripheral.services, !services.isEmpty else {
            let wasVerify: Bool = { if case .verify = task { return true }; return false }()
            finish("Không tìm thấy dịch vụ BLE.")
            if wasVerify && queuedPower == nil { scan(force: true) }
            return
        }
        trace("Services: " + services.map { $0.uuid.uuidString }.joined(separator: ", "))
        guard !discoveryComplete, pendingServices.isEmpty, serviceQueue.isEmpty else { return }
        func priority(_ service: CBService) -> Int {
            let id = service.uuid
            if id == CBUUID(string: "61FE") || id == CBUUID(string: "FE61") { return 0 }
            if id == CBUUID(string: "180F") { return 1 }
            return 2
        }
        serviceQueue = services.sorted { priority($0) < priority($1) }
        discoverNextService(peripheral)
    }
    private func discoverNextService(_ peripheral: CBPeripheral) {
        guard writing, target === peripheral, let service = serviceQueue.first else { return }
        serviceQueue.removeFirst()
        pendingServices = [ObjectIdentifier(service)]
        note = "Đang đọc GATT " + service.uuid.uuidString
        trace("Discover characteristics: " + service.uuid.uuidString)
        peripheral.discoverCharacteristics(nil, for: service)
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard writing, target === peripheral, !discoveryComplete, pendingServices.remove(ObjectIdentifier(service)) != nil else { return }
        if error == nil {
            for c in service.characteristics ?? [] {
                trace("GATT \(c.uuid.uuidString)/\(c.properties.rawValue)")
                if c.uuid == powerUUID && (c.properties.contains(.write) || c.properties.contains(.writeWithoutResponse)) { power = c }
                if c.uuid == batteryUUID && c.properties.contains(.read) { batteryChar = c }
                if c.uuid == stateUUID && c.properties.contains(.read) { stateChar = c }
                if c.uuid == deviceNameUUID && c.properties.contains(.read) { deviceNameChar = c }
                if c.properties.contains(.read) && (c.uuid == labColor4 || c.uuid == labColor3 || (service.uuid == labInfoService && labInfoFields[c.uuid] != nil) || (service.uuid == basService && c.uuid == basHealthUUID)) {
                    identityReads.append(c)
                }
            }
        }
        guard pendingServices.isEmpty else { return }
        // Verify and power need only the proven writable UE characteristic.
        // Optional identity reads must not hold the connection UI hostage.
        let enough: Bool
        switch task {
        case .verify, .probe, .power: enough = power != nil
        case .battery, .wakeRead: enough = power != nil && batteryChar != nil
        case .identity: enough = false
        }
        if !enough && !serviceQueue.isEmpty { discoverNextService(peripheral); return }
        serviceQueue.removeAll()
        discoveryComplete = true
        let verified = power != nil
        if case .probe = task {
            if verified {
                verifiedNames[peripheral.identifier] = "Loa UE đã xác minh • " + peripheral.identifier.uuidString.suffix(6)
                addCandidate(peripheral); publishScan()
                finish("Đã tìm thấy GATT nguồn UE. Chạm loa đã xác minh để chọn.")
            } else {
                rejected.insert(peripheral.identifier)
                finish("Thiết bị này không có GATT nguồn UE. Hãy thử ứng viên khác.")
            }
            return
        }
        if case .battery = task {
            guard verified || (savedID == peripheral.identifier && batteryChar != nil) else { finish("Không xác minh được loa UE."); return }
        } else if !verified {
            let wasVerify: Bool = { if case .verify = task { return true }; return false }()
            finish("Không có GATT nguồn UE.")
            if wasVerify && queuedPower == nil { scan(force: true) }
            return
        }
        if verified {
            if savedID != peripheral.identifier { battery = nil; batteryUpdatedAt = nil; batteryPoll = BatteryPollPolicy(); intent.reset(); matchedAudioRoute = false }
            let same = savedID == peripheral.identifier
            if !same { loadHistory(peripheral.identifier); clearIdentity(); standbyAddress = nil; standbyHostDetected = false; reportedPower = nil; powerReadbackAt = nil; powerReadbackID = nil }
            UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: savedPeripheralKey)
            let cleanName = advertisedNames[peripheral.identifier] ?? peripheral.name?.trimmingCharacters(in: .controlCharacters.union(.whitespacesAndNewlines)) ?? ""
            if !same || name == "BOOM 3" || PowerIntent.matchesRoute(name: cleanName, outputs: audioRouteNames) {
                name = cleanName.isEmpty ? (same ? name : "BOOM 3") : cleanName
            }
            UserDefaults.standard.set(name, forKey: "verifiedBoomName")
            selectedVerified = true
            trace("Verified UE power characteristic; id=\(peripheral.identifier.uuidString.suffix(6))")
            recoveringSelection = false
            triedDuringRecovery.removeAll()
            ready = true
            updateAudioRoute(audioRouteNames)
        }
        switch task {
        case .probe: return
        case .verify:
            if let c = deviceNameChar { readingDeviceName = true; peripheral.readValue(for: c) }
            else if batteryChar != nil { readVerifiedBattery(peripheral) }
            else { finish("BLE đã xác minh", retain: true) }
        case .identity:
            identityReads.sort { ($0.uuid == labColor4 ? 0 : $0.uuid == labColor3 ? 1 : 2) < ($1.uuid == labColor4 ? 0 : $1.uuid == labColor3 ? 1 : 2) }
            if let c = deviceNameChar { readingDeviceName = true; peripheral.readValue(for: c) }
            else { nextIdentityRead(peripheral) }
        case .battery, .wakeRead:
            if case .battery = task, !matchedAudioRoute, let c = deviceNameChar { readingDeviceName = true; peripheral.readValue(for: c) }
            else { readVerifiedBattery(peripheral) }
        case .power(let on):
            guard let c = power else { finish("Không có đặc tính nguồn."); stopPowerRepeat(); return }
            sendPower(peripheral, characteristic: c, on: on)
        }
    }
    private func sendPower(_ peripheral: CBPeripheral, characteristic: CBCharacteristic, on: Bool) {
        guard writing, !submitted, target === peripheral, power === characteristic, discoveryComplete else { return }
        guard savedID == peripheral.identifier, let (payload, source) = powerPayload(on) else {
            finish("Chọn MAC hợp lệ hoặc chế độ host cuối trước khi điều khiển nguồn.", retain: true); return
        }
        trace("Power write: \(source); action=\(on ? "on" : "off")")
        if characteristic.properties.contains(.write) {
            markPowerRepeatSubmitted(peripheral, on: on)
            submitted = true; peripheral.writeValue(payload, for: characteristic, type: .withResponse)
        } else if characteristic.properties.contains(.writeWithoutResponse) && peripheral.canSendWriteWithoutResponse {
            markPowerRepeatSubmitted(peripheral, on: on)
            submitted = true; peripheral.writeValue(payload, for: characteristic, type: .withoutResponse)
            let token = operationToken
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self = self, self.operationToken == token, self.writing, self.submitted else { return }
                self.recordPower(on)
                self.finish("Đã gửi lệnh không phản hồi; kiểm tra nguồn thực tế.", retain: on)
            }
        } else { note = "Đang chờ Bluetooth sẵn sàng gửi lệnh…" }
    }
    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        guard foreground, writing, !submitted, target === peripheral, let characteristic = power,
              case .power(let on) = task else { return }
        sendPower(peripheral, characteristic: characteristic, on: on)
    }
    func refreshBattery() {
        guard foreground, !writing, !scanning, draining == nil, !powerBusy, !retryPending, !advancedBusy, central.state == .poweredOn else { return }
        guard let p = savedDevice() else { note = "Chọn loa để đọc pin."; return }
        batteryPoll.markAttempt(target: p.identifier, now: Date())
        begin(p, task: .battery)
    }
    func pollBattery() {
        guard foreground, central.state == .poweredOn, !writing, !scanning, draining == nil, !powerBusy, !retryPending, !advancedBusy, !powerOffRequested, let id = savedID,
              !failedIDs.contains(id), batteryPoll.isDue(target: id, now: Date()) else { return }
        batteryPoll.markAttempt(target: id, now: Date())
        refreshBattery()
    }
    private func readVerifiedBattery(_ peripheral: CBPeripheral) {
        if !stateReadStarted, let c = stateChar { stateReadStarted = true; peripheral.readValue(for: c); return }
        guard let c = batteryChar else { finish("BLE đã xác minh nhưng không có đặc tính pin.", retain: true); return }
        peripheral.readValue(for: c)
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard writing, target === peripheral else { return }
        if characteristic === stateChar, stateReadStarted {
            if error == nil, let value = characteristic.value, let physical = PowerIntent.reportedPower(from: value) {
                reportedPower = physical; reportedPowerAt = now
                trace("GATT power state: \(physical ? "on" : "standby")")
            } else { trace("GATT power state: unavailable or unknown") }
            readVerifiedBattery(peripheral); return
        }
        if readingDeviceName, characteristic === deviceNameChar {
            readingDeviceName = false
            if error == nil, let data = characteristic.value, let actual = LabBLEIdentity.name(data) {
                let clean = actual.trimmingCharacters(in: .controlCharacters.union(.whitespacesAndNewlines))
                if !clean.isEmpty, clean.count <= 128 {
                    name = clean; UserDefaults.standard.set(clean, forKey: "verifiedBoomName")
                    updateAudioRoute(audioRouteNames); trace("GATT name: " + clean)
                }
            }
            if case .identity = task { nextIdentityRead(peripheral) }
            else { readVerifiedBattery(peripheral) }
            return
        }
        if characteristic === identityReading {
            identityReading = nil
            if error == nil, let data = characteristic.value {
                if characteristic.uuid == labColor4 || characteristic.uuid == labColor3 {
                    if let code = LabBLEIdentity.code(data), let item = LabBLEIdentity.catalog[code] {
                        identityCode = code
                        identityDescription = item.model + " · " + item.color
                        detectedArtworkID = item.artwork
                    }
                } else if characteristic.uuid == basHealthUUID {
                    batteryHealth = MobileLabProtocol.batteryHealth(data)
                } else if let field = labInfoFields[characteristic.uuid], let value = MobileLabProtocol.deviceInfo(field: field, data: data) {
                    identityFields[field] = value
                }
            }
            nextIdentityRead(peripheral); return
        }
        guard characteristic === batteryChar else { return }
        if case .power = task { return }
        if error == nil, let value = characteristic.value, value.count == 1, let v = value.first, v <= 100 {
            let readAt = Date()
            battery = Int(v); observeLowBattery(Int(v), id: peripheral.identifier); batteryUpdatedAt = readAt; batteryPoll.markSuccess(target: peripheral.identifier, now: readAt)
            trace("Battery read OK: \(v)%")
            recordBattery(Int(v), id: peripheral.identifier, at: readAt)
            if case .wakeRead = task {
                guard savedID == peripheral.identifier else { finish(""); return }
                intent.markBLEReadback(now: now)
                finish("", retain: true); return
            }
            let speak = speakTarget == peripheral.identifier
            speakTarget = nil
            if speak {
                finish("", retain: true)
                voicePack.speak(Int(v), route: { [weak self] in self?.matchedAudioRoute == true && self?.savedID == peripheral.identifier })
            } else { finish("", retain: true) }
        } else {
            let silent = speakTarget != nil; speakTarget = nil
            finish(silent ? "" : "Đọc pin thất bại: \(error?.localizedDescription ?? "dữ liệu không hợp lệ")", retain: true)
        }
    }
    func cancelAdvancedForPower() { if advancedBusy { advancedTransport.cancel() } }
    func setPower(_ on: Bool) {
        trace("Power request from UI: \(on ? "on" : "off")")
        guard hasPowerDestination else { note = "Chọn MAC hoặc chế độ host cuối."; trace(note); return }
        guard powerReady else { note = "Đang xử lý lệnh nguồn."; trace(note); return }
        guard let id = savedID else { note = "Chọn và xác minh loa BLE trước."; trace(note); recoverSelection(); return }
        guard audioSpeaker == nil || matchedAudioRoute else { note = "Đầu ra âm thanh chưa khớp loa đã lưu."; trace(note); return }
        hostProbe.cancel(); cancelRetry(); if scanning { stopScan() }
        powerReadbackAt = nil; powerReadbackID = nil
        repeatingPower = on; repeatID = id; repeatWrites = 0
        repeatDeadline = now + PowerRepeatPolicy.deadline; repeatCheckAt = nil; repeatSubmittedAt = nil
        queuePower(on, id: id)
        note = "Đã nhận yêu cầu nguồn • ưu tiên BLE"
        runQueuedPower()
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard writing, target === peripheral, characteristic === power, submitted, case .power(let on) = task else { return }
        if error == nil { trace("Power ATT ACK: \(on ? "on" : "off")"); recordPower(on); finish("Loa đã ACK lệnh \(on ? "bật" : "tắt"); đang xác nhận trạng thái.", retain: on) }
        else {
            reportedPower = nil; powerReadbackID = savedID; powerReadbackAt = now + 3
            schedulePowerRepeatCheck(on)
            finish("Gửi nguồn chưa thành công: \(error?.localizedDescription ?? "không rõ")")
        }
    }
}

struct SystemVolume: UIViewRepresentable {
    func makeUIView(context: Context) -> MPVolumeView {
        let v = MPVolumeView(); v.showsRouteButton = false; v.tintColor = UIColor.white
        return v
    }
    func updateUIView(_ uiView: MPVolumeView, context: Context) {}
}

struct RoutePicker: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView { let v = AVRoutePickerView(); v.tintColor = .white; v.activeTintColor = .systemGreen; return v }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

private struct PressFeedback: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.86 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.12), value: configuration.isPressed)
    }
}
struct Home: View {
    @StateObject private var ble = BoomBLE()
    @AppStorage(AppLanguage.key) private var appLanguage = "en"
    private func tr(_ value: String) -> String { AppLanguage.text(value, appLanguage) }
    @StateObject private var updater = IPAUpdater()
    @AppStorage("speakerFinishID") private var finishID = "tropical"
    @AppStorage("speakerImagePercent") private var size = 125
    @AppStorage("autoBattery") private var autoBattery = true
    @AppStorage("voiceLowBattery") private var voiceLowBattery = false
    @AppStorage("batteryPercentInside") private var batteryInside = true
    @AppStorage("tapHaptic") private var haptic = true
    @AppStorage("hideSystemBars") private var hideBars = false
    @AppStorage("swapMainButtons") private var swapMainButtons = false
    @State private var nameDraft = ""
    @State private var dashboardSpectrum = false
    @State private var originalArtwork: UIImage?
    @State private var originalID: String?
    @State private var artworkFailed = false
    @State private var artworkRetry = 0
    @State private var expanded = true
    @State private var modeSwitching = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private let routePoll = Timer.publish(every: 5, on: .main, in: .common).autoconnect()
    @State private var route = ""
    @State private var outputVolume: Float = 0
    @State private var sheet: Panel?
    @State private var bluetoothHelp = false
    @State private var manualWakeToken = UUID()
    @AppStorage("systemBluetoothSetupShown") private var systemBluetoothSetupShown = false
    @Environment(\.scenePhase) private var scenePhase
    private let poll = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private enum Panel: String, Identifiable { case settings, appearance, devices, size; var id: String { rawValue } }
    private var finish: SpeakerFinish { SpeakerFinish.resolve(finishID) }
    private func mixed(_ rgb: UInt32, _ other: UInt32, _ fraction: Double) -> Color {
        func component(_ shift: UInt32) -> Double {
            (Double((rgb >> shift) & 255) * (1 - fraction) + Double((other >> shift) & 255) * fraction) / 255
        }
        return Color(red: component(16), green: component(8), blue: component(0))
    }
    private var tint: Color { mixed(finish.fabric, 0xffffff, 0.56) }
    private var controlFill: Color { mixed(finish.fabric, 0x32343f, 0.82) }
    private var wantsPowerOn: Bool { ble.wantsPowerOn }
    private var dimmed: Bool { ble.powerOffRequested && !ble.matchedAudioRoute }
    private var sizes: [Int] { [100,125,135,150,170] }
    private func tap() { if haptic { UIImpactFeedbackGenerator(style: .light).impactOccurred() } }
    private func power(_ on: Bool) {
        if !ble.hasPowerDestination { tap(); openDevices(); return }
        if !ble.hasSelection || (ble.audioSpeaker != nil && !ble.matchedAudioRoute) {
            tap(); openDevices(); return
        }
        guard ble.powerReady else { return }
        let token = UUID(), target = ble.selectedSpeakerID
        manualWakeToken = token
        tap(); ble.cancelAdvancedForPower(); ble.setPower(on)
        if on {
            DispatchQueue.main.asyncAfter(deadline: .now() + 15) {
                guard manualWakeToken == token, ble.selectedSpeakerID == target,
                      scenePhase == .active, sheet == nil, !ble.matchedAudioRoute else { return }
                bluetoothHelp = true
            }
        }
    }
    private func prepareAudioSession() {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            try session.setActive(true)
        } catch { NSLog("BOOM audio session: %@", String(describing:error)) }
    }
    private func updateRoute() {
        let session = AVAudioSession.sharedInstance()
        // HFP is a call route, not a music output.
        let names = session.currentRoute.outputs.filter { $0.portType == .bluetoothA2DP || $0.portType == .bluetoothLE }.map(\.portName)
        let next = names.joined(separator: ", ")
        if route != next { route = next }
        ble.updateAudioRoute(names)
        setVolume(session.outputVolume)
    }
    private func setVolume(_ value: Float) { let v = min(1, max(0, value)); if outputVolume != v { outputVolume = v } }
    private func switchMode(_ next: Bool) {
        guard !modeSwitching, expanded != next, sheet == nil else { return }
        tap(); modeSwitching = true
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.18)) { expanded = next }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.20) { modeSwitching = false }
    }
    private var background: some View {
        GeometryReader { geo in
            ZStack {
                Color(white: dimmed ? 0.067 : 0.075)
                LinearGradient(colors: [dimmed ? Color(white: 0.31).opacity(0.62) : finish.tint.opacity(0.62), dimmed ? Color(white: 0.19).opacity(0.38) : mixed(finish.cap, 0x000000, 0).opacity(0.38), .black.opacity(0.12)], startPoint: .topLeading, endPoint: .bottomTrailing)
                Image("speaker-" + finish.id + "-backdrop").resizable().scaledToFill()
                    .frame(width: geo.size.width, height: geo.size.height).clipped().saturation(dimmed ? 0 : 1).opacity(0.35)
                LinearGradient(colors: [.black.opacity(0.24), .black.opacity(0.14)], startPoint: .topLeading, endPoint: .bottomTrailing)
                            VStack {
                    LinearGradient(colors: [dimmed ? Color(white: 0.15) : mixed(finish.fabric, 0x151720, 0.84), .clear], startPoint: .top, endPoint: .bottom).frame(height: 140)
                    Spacer(minLength: 0)
                }
            }.clipped()
        }.ignoresSafeArea().allowsHitTesting(false)
    }
    private func card<V: View>(@ViewBuilder _ body: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 10, content: body)
            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(.white.opacity(0.09)))
    }
    private var battery: some View {
        let level = ble.battery
        let color = level == nil ? Color(red: 0.65, green: 0.69, blue: 0.76) : tint
        return Button {
            tap()
            if !ble.hasSelection { openDevices() }
            else { if ble.vietnameseVoice { ble.speakBattery() } else { ble.refreshBattery() } }
        } label: {
            HStack(spacing: 4) {
                HStack(spacing: 1) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 3).strokeBorder(color, lineWidth: 1)
                        GeometryReader { g in
                            RoundedRectangle(cornerRadius: 1.5).fill(color.opacity(batteryInside ? 0.28 : 0.8))
                                .frame(width: g.size.width * BatteryPollPolicy.fraction(level))
                        }.padding(2)
                        if batteryInside {
                            Text(level.map { "\($0)%" } ?? "—").font(.system(size: 9, weight: .bold)).monospacedDigit()
                                .foregroundStyle(color)
                        }
                    }.frame(width: batteryInside ? 32 : 18, height: 16)
                    Capsule().fill(color).frame(width: 2, height: 7)
                }
                if !batteryInside { Text(level.map { "\($0)%" } ?? "—").font(.system(size: 11, weight: .bold)).monospacedDigit().foregroundStyle(color) }
            }.frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
        }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Đọc lại pin"))
            .accessibilityValue(level.map { "\($0) phần trăm" } ?? "Chưa rõ")
            .accessibilityHint(ble.batteryUpdatedAt.map { "Lần đọc gần nhất \($0.formatted(date: .omitted, time: .shortened))" } ?? "Chạm để cập nhật")
            .disabled(ble.writing || ble.scanning)
    }
    private var header: some View {
        HStack {
            Button { tap(); sheet = .settings } label: { Image(systemName: "gearshape").font(.system(size: 20, weight: .medium)).frame(width: 44, height: 44).background(.white.opacity(0.10), in: Circle()) }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Cài đặt"))
            Spacer()
            Button { openDevices() } label: {
                Text(tr(ble.hasSelection ? ble.connectionLabel : "Chưa chọn loa"))
                    .font(.system(size: 11, weight: .semibold)).foregroundStyle(.white)
                    .lineLimit(2).multilineTextAlignment(.center)
            }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Chọn loa"))
            Spacer()
            battery
        }
    }
    private func speaker(width: CGFloat, height: CGFloat) -> some View {
        SpeakerInteraction(
            image: originalID == finish.id ? originalArtwork : nil,
            asset: "speaker-" + finish.id,
            width: width, height: height, dimmed: dimmed, expanded: expanded,
            enabled: !modeSwitching && sheet == nil,
            onTap: { if wantsPowerOn { power(true) } },
            onHold: { if !ble.powerOffRequested { power(false) } },
            onSwipe: { }
        )
    }
    private var powerButton: some View {
        Button { power(wantsPowerOn) } label: {
            ZStack {
                Circle().fill(.white.opacity(0.10)).frame(width: 48, height: 48)
                if ble.powerBusy || ble.retryPending { ProgressView().tint(tint) }
                else { Image(systemName: "power").font(.system(size: 23, weight: .medium)).foregroundStyle(tint) }
            }
        }.buttonStyle(PressFeedback()).disabled(!ble.powerReady && ble.hasSelection)
            .contextMenu {
                Button { power(true) } label: { Label(tr("Bật loa"), systemImage: "power") }
                Button { power(false) } label: { Label(tr("Tắt loa"), systemImage: "power") }
                Button { openDevices() } label: { Label(tr("Chọn loa"), systemImage: "speaker.wave.2") }
                Button { ble.reconnectSelected() } label: { Label(tr("Kết nối lại BLE"), systemImage: "arrow.clockwise") }
                Button { bluetoothHelp = true } label: { Label(tr("Kết nối Bluetooth"), systemImage: "gear") }
            }.accessibilityLabel(tr("Nguồn loa"))
    }
    private var powerWide: some View {
        Button { power(wantsPowerOn) } label: {
            HStack(spacing: 8) {
                if ble.powerBusy { ProgressView().tint(.white) }
                Text(tr(ble.powerBusy ? (ble.repeatingPower == false || ble.powerInFlight == false || ble.queuedPower == false ? "Đang tắt loa…" : "Đang bật loa…") : wantsPowerOn ? "Bật loa" : "Tắt loa")).font(.system(size: 15, weight: .semibold))
            }.frame(maxWidth: .infinity).frame(height: 46)
                .background(LinearGradient(colors: [mixed(finish.fabric, 0x151720, 0.38), mixed(finish.cap, 0x151720, 0.66)], startPoint: .top, endPoint: .bottom), in: RoundedRectangle(cornerRadius: 10))
        }.buttonStyle(PressFeedback()).disabled(!ble.powerReady && ble.hasSelection)
    }
    private var volumeTrack: some View {
        #if targetEnvironment(simulator)
        // Simulator has no hardware volume slider. Show a read-only real value.
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.22)).frame(height: 5)
                Capsule().fill(tint).frame(width: max(0, g.size.width * CGFloat(outputVolume)), height: 5)
                Circle().fill(tint).frame(width: 13, height: 13)
                    .offset(x: max(0, (g.size.width - 13) * CGFloat(outputVolume)))
            }.frame(maxHeight: .infinity)
        }.frame(height: 48).accessibilityLabel(tr("Âm lượng mô phỏng, chỉ xem"))
        #else
        SystemVolume().frame(height: 48)
        #endif
    }
    private var volumePanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(tr("ÂM LƯỢNG ĐIỆN THOẠI")).font(.system(size: 10, weight: .bold)).tracking(1.2).foregroundStyle(.secondary)
                Spacer()
                Text("\(Int((outputVolume * 100).rounded()))%").font(.system(size: 29, weight: .bold)).monospacedDigit()
            }
            volumeTrack
            HStack(spacing: 8) {
                Image(systemName: "speaker.wave.2.fill").foregroundStyle(tint).frame(width: 44, height: 44)
                    .background(controlFill, in: RoundedRectangle(cornerRadius: 10)).accessibilityHidden(true)
                Text(tr(route.isEmpty ? "Chọn đầu ra Bluetooth" : route)).font(.system(size: 13, weight: .medium)).lineLimit(2)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background(controlFill, in: RoundedRectangle(cornerRadius: 10))
                RoutePicker().frame(width: 44, height: 44).background(controlFill, in: RoundedRectangle(cornerRadius: 10))
            }
        }
    }
    private var utilities: some View {
        card {
            section("Tiện ích loa")
            action("Đọc % pin") { if ble.vietnameseVoice { ble.speakBattery() } else { ble.refreshBattery() } }
            action("Đổi giao diện loa", detail: finish.name) { sheet = .appearance }
            action("Mở giao diện mở rộng") { switchMode(true) }
        }
    }
    private var advancedAvailable: Bool {
        ble.selectedVerified && ble.matchedAudioRoute && !ble.advancedBusy && !ble.writing && !ble.scanning && !ble.powerBusy
    }
    private var batteryDetails: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button("Đọc điện áp và trạng thái sạc") { ble.readChargingDetails() }.disabled(!advancedAvailable)
            if let r = ble.chargingReading, let at = ble.chargingReadAt {
                Text("Điện áp loa: " + String(format: "%.3f V", Double(r.millivolts)/1000)).font(.caption)
                Text("Nguồn sạc: " + (r.plugged.map { $0 ? "Đã cắm" : "Chưa cắm" } ?? "Chưa xác định")).font(.caption)
                Text("Dòng thô: " + String(r.rawCurrent) + " · chưa xác nhận đơn vị").font(.caption2)
                Text("Lần đo: " + at.formatted(date: .omitted, time: .standard)).font(.caption2).foregroundStyle(.secondary)
            } else { Text("Chưa có dữ liệu điện áp / dòng thực từ loa.").font(.caption2).foregroundStyle(.secondary) }
            if let h = ble.batteryHealth {
                if let summary = h.summary { Text("Chỉ số sức khỏe BAS: " + String(summary) + " (không phải SOH dung lượng)").font(.caption2) }
                if let cycles = h.cycles { Text("Chu kỳ: " + String(cycles)).font(.caption2) }
                if let temperature = h.temperature { Text("Nhiệt độ: " + temperature).font(.caption2) }
                if let deep = h.deepDischarges { Text("Lần xả sâu: " + String(deep)).font(.caption2) }
            }
            Text(tr(ble.advancedStatus)).font(.caption2).foregroundStyle(.secondary)
        }
    }
    private var speakerControls: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button("Đọc trạng thái âm báo") { ble.readSpeakerSound() }
            if let sound = ble.speakerSound {
                Button(sound ? "Tắt âm báo loa" : "Bật âm báo loa") { ble.setSpeakerSound(!sound) }
            }
            Button("Loa tự đọc % pin") { ble.announceSpeakerBattery() }
            Button("Kiểm tra Bluetooth Standby") { ble.readSpeakerStandby() }
            if let standby = ble.speakerStandby {
                Text(standby ? "Standby đang bật" : "Standby đang tắt").font(.caption)
                if !standby { Button("Bật Standby để đánh thức từ xa") { ble.enableSpeakerStandby() } }
            }
            Text(tr(ble.advancedStatus)).font(.caption2).foregroundStyle(.secondary)
        }.disabled(!advancedAvailable)
    }
    private var batteryChart: some View {
        MobileBatteryChart(samples: ble.batteryHistory, percent: ble.battery, tint: tint)
            .id(ble.name)
    }
    private func legacyDashboard(width: CGFloat) -> some View {
        let canvas = DashboardMetrics.canvasWidth(available: max(0, min(width, 510) - 76), percent: size, expanded: false)
        return VStack(spacing: 12) {
            VStack(spacing: 4) {
                header
                batteryChart.padding(.top, 4)
                speaker(width: canvas, height: DashboardMetrics.legacyHeight(width: canvas)).padding(.top, 8)
                Text(ble.displayName).font(.system(size: 24, weight: .bold)).lineLimit(1).padding(.top, 4)
                Button { tap(); sheet = .appearance } label: {
                    Text(tr(finish.name.uppercased() + "  ·  ĐỔI MÀU")).font(.system(size: 10, weight: .bold)).tracking(1.1)
                        .foregroundStyle(tint).frame(maxWidth: .infinity, minHeight: 36)
                }.buttonStyle(PressFeedback())
                HStack(spacing: 8) {
                    RoutePicker().frame(width: 46, height: 46).background(.white.opacity(0.10), in: RoundedRectangle(cornerRadius: 10))
                        .accessibilityLabel(tr("Chọn đầu ra Bluetooth"))
                    powerWide
                }
                HStack(spacing: 8) {
                    Button { tap(); openDevices() } label: {
                        Text(tr("Đổi loa")).font(.system(size: 14, weight: .semibold)).foregroundStyle(tint)
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }.buttonStyle(PressFeedback())
                    Button { switchMode(true) } label: {
                        Image(systemName: "arrow.down.right.and.arrow.up.left").font(.system(size: 18, weight: .medium))
                            .frame(width: 44, height: 44).background(.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 12))
                    }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Mở giao diện mở rộng")).accessibilityIdentifier("dashboard-expand")
                }
                Rectangle().fill(.white.opacity(0.12)).frame(height: 1).padding(.vertical, 12)
                volumePanel
            }.padding(16)
                .background(LinearGradient(colors: [dimmed ? Color.white.opacity(0.065) : finish.tint.opacity(0.23), .white.opacity(0.025)], startPoint: .topLeading, endPoint: .bottomTrailing), in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(.white.opacity(0.10)))
            utilities
            Text(tr(ble.note)).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Text((Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "—") + " • BOOM Control").font(.caption2).foregroundStyle(.secondary)
        }.padding(.horizontal, 20).padding(.top, 10).padding(.bottom, 24)
            .frame(maxWidth: 510).frame(maxWidth: .infinity)
    }
    private var expandedAudio: some View { IOSMusicCard(tint: tint) }
    private var dashboardRoutePicker: some View {
        RoutePicker().frame(width: 48, height: 48).background(.white.opacity(0.10), in: Circle())
            .accessibilityLabel(tr("Chọn đầu ra Bluetooth"))
    }
    private func expandedDashboard(width: CGFloat, height: CGFloat) -> some View {
        let canvas = DashboardMetrics.canvasWidth(available: max(0, min(width, 510) - 32), percent: size, expanded: true)
        let artHeight = max(100, height - (ble.matchedAudioRoute ? 350 : 400))
        return VStack(spacing: 8) {
            header
            speaker(width: canvas, height: artHeight)
            HStack(spacing: 8) {
                if swapMainButtons { powerButton } else { dashboardRoutePicker }
                Button { openDevices() } label: {
                    Text(ble.hasSelection ? ble.displayName : (ble.audioSpeaker ?? ble.name)).font(.system(size: 21, weight: .bold)).foregroundStyle(.white).lineLimit(1).frame(maxWidth: .infinity)
                }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Chọn loa"))
                if swapMainButtons { dashboardRoutePicker } else { powerButton }
            }
            expandedAudio
            if dashboardSpectrum && sheet == nil && !ble.powerBusy { IOSLiveSpectrum(tint: tint) }
            if !ble.matchedAudioRoute {
                HStack {
                    Text(tr(ble.currentBluetoothRoute == nil ? "Chọn đầu ra Bluetooth" : ble.canBindAudioRoute ? "Xác nhận đầu ra âm thanh" : "Âm thanh đã nối • Chọn BLE")).font(.caption)
                    Spacer()
                    if ble.canBindAudioRoute { Button(tr("Dùng loa này")) { ble.bindCurrentAudioRoute() }.font(.caption.weight(.semibold)) }
                    else if ble.currentBluetoothRoute != nil { Button(tr("Chọn loa")) { openDevices() }.font(.caption.weight(.semibold)) }
                    else { RoutePicker().frame(width:32,height:32) }
                }.foregroundStyle(tint)
            }
            HStack(spacing: 12) {
                Image(systemName: "speaker.wave.2.fill").foregroundStyle(.white).frame(width: 32)
                volumeTrack
                Text("\(Int((outputVolume * 100).rounded()))%").font(.system(size: 15, weight: .bold)).monospacedDigit().frame(width: 48, alignment: .trailing)
            }.accessibilityElement(children: .contain).accessibilityLabel(tr("Âm lượng đầu ra iOS"))
        }.padding(.horizontal, 16).padding(.vertical, 4).frame(maxWidth: 510).frame(maxWidth: .infinity)
    }
    private func section(_ title: String) -> some View { Text(tr(title).uppercased()).font(.caption.weight(.semibold)).tracking(1).foregroundStyle(tint).frame(maxWidth: .infinity, alignment: .leading) }
    private func action(_ title: String, detail: String = "", run: @escaping () -> Void) -> some View {
        Button { tap(); run() } label: {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr(title)).font(.subheadline.weight(.semibold))
                    if !detail.isEmpty { Text(tr(detail)).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer(); Image(systemName: "chevron.right").font(.caption.weight(.medium)).foregroundStyle(.secondary)
            }.padding(12).frame(minHeight: 52).background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14))
        }.buttonStyle(PressFeedback())
    }
    private func open(_ url: String) { if let u = URL(string: url) { UIApplication.shared.open(u) } }
    private var powerHostConfiguration: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text(tr("MAC Bluetooth của iPhone")).font(.subheadline.weight(.semibold))
            Text(tr(ble.hostProbeStatus)).font(.caption).foregroundStyle(.secondary)
            Toggle(tr("Tự động dùng host cuối của loa"), isOn: $ble.useLastHost).disabled(ble.writing || ble.powerBusy)
            if ble.useLastHost {
                Text(tr(ble.standbyHostDetected ? "Đã thấy địa chỉ host cuối trong quảng bá BLE." : "Khi chưa có MAC iPhone, loa sẽ thử kết nối thiết bị đã phát gần nhất; có thể là thiết bị khác.")).font(.caption).foregroundStyle(.secondary)
            }
            Button { ble.refreshHostMAC(force: true) } label: { Label(tr("Tự lấy MAC từ loa"), systemImage: "arrow.clockwise") }
                .disabled(!ble.selectedVerified || !ble.matchedAudioRoute || ble.writing || ble.powerBusy)
            TextField("AA:BB:CC:DD:EE:FF", text: $ble.hostMAC)
                .font(.system(.body, design: .monospaced))
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled(true)
                .keyboardType(.asciiCapable)
                .textFieldStyle(.roundedBorder)
                .disabled(ble.writing || ble.powerBusy)
            Text(ble.hasValidHostMAC
                 ? tr("Địa chỉ hợp lệ • chỉ lưu trên thiết bị")
                 : tr("Cài đặt iPhone → Cài đặt chung → Giới thiệu → Bluetooth. Nhập MAC của iPhone đã ghép đôi với loa, không phải MAC loa hay Wi-Fi."))
                .font(.caption).foregroundStyle(.secondary)
        }.padding(8)
    }
    private var settingsContent: some View {
        VStack(spacing: 12) {
            section("Ngôn ngữ ứng dụng")
            card {
                Picker(tr("Ngôn ngữ"), selection: $appLanguage) {
                    ForEach(AppLanguage.choices,id: \.self) { code in Text(ExtraUILanguage.name(code)).tag(code) }
                }.pickerStyle(.menu)
            }
            section("Kết nối")
            card {
                action("Chọn loa", detail: ble.hasSelection ? ble.name : "Chưa chọn") { openDevices() }
                action("Kết nối lại BLE") { ble.reconnectSelected() }.disabled(!ble.hasSelection || ble.writing)
                powerHostConfiguration
                action("Kết nối Bluetooth") { bluetoothHelp = true }
                HStack {
                    Text(ble.currentBluetoothRoute ?? tr("Chọn đầu ra Bluetooth")).font(.subheadline)
                    Spacer()
                    RoutePicker().frame(width:44,height:44)
                }
                if ble.canBindAudioRoute, let output = ble.currentBluetoothRoute {
                    action("Dùng đầu ra âm thanh này", detail: output + " → " + ble.name) { ble.bindCurrentAudioRoute() }
                }
            }
            section("Giao diện loa")
            card {
                action("Mẫu loa", detail: finish.name) { sheet = .appearance }
                action("Kích thước hình loa", detail: "\(size)%") { sheet = .size }
                if artworkFailed {
                    action("Tải lại ảnh gốc", detail: "Đang dùng ảnh dự phòng") { artworkRetry += 1 }
                } else if originalID == finish.id, let image = originalArtwork, let cg = image.cgImage {
                    Text(tr("PNG gốc: \(cg.width) × \(cg.height) px")).font(.caption).foregroundStyle(.secondary)
                } else {
                    Text(tr("Ảnh nhẹ dự phòng · đang tải PNG gốc nếu cần")).font(.caption).foregroundStyle(.secondary)
                }
                Toggle(tr("Full màn hoàn toàn"), isOn: $hideBars)
                Toggle(tr("% pin trong biểu tượng"), isOn: $batteryInside)
                Toggle(tr("Rung khi ấn"), isOn: $haptic)
                Toggle(tr("Đổi vị trí hai nút chính"), isOn: $swapMainButtons)
            }
            section("Điều khiển loa")
            card {
                Toggle(tr("Tự cập nhật pin"), isOn: $autoBattery)
       	        Toggle(tr("Loa báo khi pin yếu"), isOn: $voiceLowBattery)
                Text("20%, 15%, 10%, 5%, 2%, 1% · theo dõi khi ứng dụng hoạt động").font(.caption2).foregroundStyle(.secondary)
                action("Đọc pin") { if ble.vietnameseVoice { ble.speakBattery() } else { ble.refreshBattery() } }
                action("Đọc model, màu và firmware", detail: ble.identityDescription) { ble.readIdentity() }
                ForEach(ble.identityFields.keys.sorted(), id: \.self) { field in
                    Text(tr(field + ": " + (ble.identityFields[field] ?? "—"))).font(.caption).foregroundStyle(.white)
                }
                batteryChart
                batteryDetails
                if let at = ble.batteryUpdatedAt { Text("Đọc pin gần nhất: " + at.formatted(date: .omitted, time: .standard)).font(.caption2).foregroundStyle(.secondary) }
                Text(tr("Nguồn và pin qua BLE. Âm lượng qua đầu ra iOS. EQ và âm báo cần kênh điều khiển được xác minh, chưa hỗ trợ SPP trên iOS.")).font(.caption).foregroundStyle(.secondary)
            }
            section("Âm báo và standby")
            card { speakerControls }
            section("Tên loa")
            card {
                TextField(tr("Tên mới"), text: $nameDraft).textFieldStyle(.roundedBorder)
                Button(tr("Lưu tên hiển thị")) { ble.setDisplayAlias(nameDraft) }.disabled(!ble.hasSelection)
                Button(tr("Đổi tên thật trên loa")) { ble.renameReal(nameDraft.trimmingCharacters(in: .whitespacesAndNewlines)) }.disabled(!ble.selectedVerified || ble.advancedBusy || ble.powerBusy || ble.writing)
                Button(tr("Khôi phục tên hiển thị")) { ble.setDisplayAlias(""); nameDraft = ble.name }.disabled(!ble.hasSelection)
                Text(tr(ble.advancedStatus)).font(.caption).foregroundStyle(.secondary)
            }.onAppear { nameDraft = ble.displayName }
            section("Spectrum")
            card {
                Toggle("Hiện spectrum ở màn hình chính", isOn: $dashboardSpectrum)
                IOSLiveSpectrum(tint: tint)
            }
            section("EQ Custom")
            card {
                if let id = ble.selectedEQStorageID {
                    IOSCustomEQDraft(speakerID: id, language: appLanguage, verifiedBands: ble.verifiedEQ, verifiedPreset: ble.verifiedPreset, busy: ble.advancedBusy || ble.writing || ble.powerBusy, read: { ble.readHardwareEQ() }, apply: { ble.applyHardwareEQ(preset: $0, bands: $1) }).id(id)
                } else {
                    Text(appLanguage == "vi" ? "Chọn loa để lưu EQ Custom." : ExtraUILanguage.text("Select a speaker to save custom EQ.", appLanguage)).font(.caption)
                }
                Text(tr(ble.advancedStatus)).font(.caption).foregroundStyle(.secondary)
                Text("EQ thật chỉ gửi qua EA có phản hồi và model/firmware được xác minh. Preset lưu trên iPhone không phải EQ đã áp dụng.").font(.caption2).foregroundStyle(.secondary)
            }
            section("Ngôn ngữ loa")
            card {
                HStack {
                    Text(tr("Ngôn ngữ hiện tại"))
                    Spacer()
                    Text(ble.vietnameseVoice ? "Tiếng Việt" : tr("Giọng loa mặc định")).foregroundStyle(.secondary)
                }.font(.caption)
                if let value = ble.voiceProgress {
                    Text(tr("Đang tải gói ngôn ngữ") + " · \(value)%").font(.caption.monospacedDigit())
                    ProgressView(value: Double(value), total: 100)
                } else {
                    action("Tiếng Việt · tải gói mới nhất") { ble.selectVietnameseVoice() }
                    action("Giọng loa mặc định") { ble.disableVoice() }
                }
                if ble.voiceError { Text(tr("Chưa tải được gói ngôn ngữ")).font(.caption).foregroundStyle(.secondary) }
                Text("Tiếng Việt phát qua ứng dụng, không ghi firmware loa.").font(.caption2).foregroundStyle(.secondary)
                Button("Đọc ngôn ngữ tích hợp") { ble.readSpeakerLanguage() }.disabled(!advancedAvailable)
                if let active = ble.speakerLanguage, MobileLabProtocol.languages.indices.contains(active) {
                    Text("Ngôn ngữ loa: " + MobileLabProtocol.languages[active]).font(.caption)
                }
                ForEach(ble.speakerLanguages, id: \.self) { index in
                    Button(MobileLabProtocol.languages[index]) { ble.changeSpeakerLanguage(index) }.disabled(!advancedAvailable || ble.speakerLanguage == index)
                }
                Text(tr(ble.advancedStatus)).font(.caption2).foregroundStyle(.secondary)
            }
            section("Cập nhật ứng dụng")
            card {
                Text(tr("Phiên bản hiện tại: \(IPAUpdater.installed)")).font(.caption).foregroundStyle(.secondary)
                if updater.busy {
                    if let value = updater.progress {
                        ProgressView(value: value)
                        Text("\(Int(value * 100))%").font(.caption.monospacedDigit())
                    } else { ProgressView() }
                    action("Hủy tải cập nhật") { updater.cancel() }
                } else {
                    action("Kiểm tra và tải IPA mới nhất") { updater.start() }
                }
                if !updater.message.isEmpty { Text(tr(updater.message)).font(.caption).foregroundStyle(.secondary) }
                if let file = updater.file {
                    ShareLink(item: file) {
                        Label(tr("Lưu IPA vào Tệp / Chia sẻ"), systemImage: "square.and.arrow.up").padding(12)
                    }
                }
                Text(tr("IPA cần được ký và cài bằng phương thức iOS hỗ trợ. Không tự cài đè trong ứng dụng.")).font(.caption2).foregroundStyle(.secondary)
            }
            section("Giới thiệu")
            card {
                Text("BOOM Control • " + IPAUpdater.installed).font(.headline)
                Text(tr("Phát triển bởi Nguyễn Trí Sang · trisanghy")).font(.caption)
                action("Website", detail: "trisanghy.github.io") { open("https://trisanghy.github.io/") }
                action("GitHub") { open("https://github.com/trisanghy/ue-boom-control") }
                MobileEcosystemCredits(vietnamese: AppLanguage.normalize(appLanguage) == "vi")
                action("Đóng góp / Pull request") { open("https://github.com/trisanghy/ue-boom-control/pulls") }
                ShareLink(item: URL(string: "https://github.com/trisanghy/ue-boom-control")!) { Label(tr("Chia sẻ ứng dụng"), systemImage: "square.and.arrow.up") }.padding(12)
            }
        }.padding(16)
    }
    private func openDevices() { updateRoute(); sheet = .devices; ble.openSelection() }
    private var deviceContent: some View {
        VStack(spacing: 10) {
            Text(tr(ble.bluetoothInfo)).font(.caption).foregroundStyle(.secondary)
            if let speaker = ble.audioSpeaker {
                Text(tr("Đã kết nối âm thanh: " + speaker)).font(.subheadline.weight(.semibold)).foregroundStyle(tint)
                if !ble.hasSelection { Text(tr("Chọn loa UE đã nhận diện để kết nối điều khiển.")).font(.caption).foregroundStyle(.secondary) }
            } else if !route.isEmpty { Text(tr("Đầu ra âm thanh: " + route)).font(.caption).foregroundStyle(tint) }
            if ble.scanning { ProgressView("Đang tìm loa… \(ble.scanCount) BLE") }
            Text(ble.scanSummary).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
            if ble.hasSelection {
                HStack {
                    Button(tr("Bật loa")) { power(true) }.buttonStyle(.borderedProminent)
                    Button(tr("Tắt loa")) { power(false) }.buttonStyle(.bordered)
                }.disabled(!ble.powerReady || !ble.hasPowerDestination || (ble.audioSpeaker != nil && !ble.matchedAudioRoute))
                Text(tr(ble.powerStatus)).font(.caption).foregroundStyle(.secondary)
            }
            if !ble.scanning && !ble.writing && !ble.selectedVerified && !ble.hasDetectedUE {
                Text(tr("Chưa thấy BLE của UE BOOM. Giữ nút Bluetooth trên loa đến khi đèn nháy, sau đó quét lại. Tắt ứng dụng UE chính thức hoặc ngắt kết nối điều khiển trên máy khác nếu đang dùng.")).font(.caption).foregroundStyle(.secondary)
            }
            if ble.writing || ble.retryPending {
                ProgressView(tr(ble.retryPending ? "Đang kết nối lại BLE…" : "Đang xác minh GATT…"))
                action("Hủy xác minh BLE") { ble.cancelReadOnlyOperation() }
            }
            if ble.devices.isEmpty && !ble.writing && !ble.hasSelection { Text(tr("Chưa nhận diện BLE điều khiển. Có thể kiểm tra các ứng viên gần nhất bên dưới, không gửi lệnh nguồn.")).font(.caption).foregroundStyle(.secondary) }
            ForEach(ble.devices, id: \.identifier) { p in
                action(ble.isSaved(p) ? "Kết nối lại: " + ble.name : ble.candidateLabel(p), detail: ble.isUnavailable(p) ? "BLE đã lưu • chưa tìm thấy" : ble.details[p.identifier] ?? "BLE đã lưu / kết nối") { ble.connect(p) }.disabled(ble.writing || ble.draining != nil)
            }
            if !ble.showAllDevices && !ble.unidentifiedCandidates.isEmpty && (!ble.hasSelection || !ble.selectedVerified) {
                section("Kiểm tra BLE gần nhất")
                ForEach(Array(ble.unidentifiedCandidates.prefix(4)), id: \.identifier) { p in
                    action(ble.candidateLabel(p), detail: ble.details[p.identifier] ?? "Kiểm tra GATT chỉ đọc") { ble.probe(p) }.disabled(ble.writing)
                }
            }
            powerHostConfiguration
            Toggle(tr("Hiện tất cả BLE"), isOn: $ble.showAllDevices).padding(12)
            if ble.showAllDevices {
                section("Tất cả BLE gần đây")
                ForEach(ble.unidentifiedCandidates, id: \.identifier) { p in
                    action(ble.candidateLabel(p), detail: ble.details[p.identifier] ?? "") { ble.probe(p) }.disabled(ble.writing)
                }
            }
            HStack {
                Text(tr("Chọn đầu ra Bluetooth")).font(.caption)
                Spacer()
                dashboardRoutePicker
            }
            if ble.canBindAudioRoute { action("Dùng đầu ra âm thanh này", detail: ble.currentBluetoothRoute ?? "") { ble.bindCurrentAudioRoute() } }
            action("Kết nối Bluetooth") { bluetoothHelp = true }
            action("Quét lại") { ble.scan(force: true) }.disabled(ble.powerBusy || ble.writing || ble.draining != nil)
            action("Sao chép nhật ký BLE") { UIPasteboard.general.string = ble.diagnosticText }
            if ble.hasSelection { Text(tr("Loa đã lưu: " + ble.name)).font(.caption).foregroundStyle(tint) }
            if ble.hasSelection { action("Xóa loa đã lưu") { ble.disconnect(); sheet = nil } }
            Text(tr(ble.note)).font(.caption).foregroundStyle(.secondary)
        }.padding(16)
    }
    private var appearanceContent: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 10)], spacing: 10) {
            ForEach(SpeakerFinish.all) { item in
                Button { tap(); finishID = item.id } label: {
                    VStack(spacing: 6) {
                        Image("speaker-" + item.id + "-thumb").resizable().scaledToFit().frame(height: 100)
                        Text(item.name).font(.caption).lineLimit(2).multilineTextAlignment(.center)
                    }.padding(10).frame(maxWidth: .infinity)
                        .background(item.tint.opacity(0.2), in: RoundedRectangle(cornerRadius: 16))
                        .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(finishID == item.id ? Color.white : Color.clear, lineWidth: 2))
                }.buttonStyle(PressFeedback())
            }
        }.padding(16)
    }
    private func popup(_ panel: Panel) -> some View {
        ZStack {
            background
            VStack(spacing: 0) {
                HStack {
                    if panel != .settings { Button { sheet = .settings; ble.stopScan() } label: { Image(systemName: "chevron.left").frame(width: 44, height: 44) }.buttonStyle(PressFeedback()) }
                    Text(tr(panel == .settings ? "Cài đặt" : panel == .appearance ? "20 giao diện loa" : panel == .devices ? "Chọn loa" : "Kích thước hình loa")).font(.headline)
                    Spacer()
                    Button(tr("Xong")) { if panel == .devices { ble.stopScan() }; sheet = nil }.padding(12).buttonStyle(PressFeedback())
                }.padding(.horizontal, 12)
                ScrollView {
                    switch panel {
                    case .settings: settingsContent
                    case .appearance: appearanceContent
                    case .devices: deviceContent
                    case .size: VStack { ForEach(sizes, id: \.self) { n in action("\(n)%", detail: n == size ? "Đang chọn" : "") { size = n; sheet = .settings } } }.padding(16)
                    }
                }
            }
        }.preferredColorScheme(.dark).tint(tint).presentationDetents([.large])
    }
    var body: some View {
        ZStack {
            background
            GeometryReader { geo in
                if expanded {
                    Group {
                        ScrollView {
                            expandedDashboard(width: geo.size.width, height: max(510, geo.size.height))
                        }
                    }.transition(.opacity)
                } else {
                    ScrollView { legacyDashboard(width: geo.size.width) }.transition(.opacity)
                }
            }
        }
        .foregroundStyle(.white).preferredColorScheme(.dark).tint(tint)
        .environment(\.locale, Locale(identifier: AppLanguage.normalize(appLanguage)))
        .statusBarHidden(expanded && hideBars)
        .persistentSystemOverlays(expanded && hideBars ? .hidden : .automatic)
        .allowsHitTesting(!modeSwitching || sheet != nil)
        .sheet(isPresented: Binding(get: { sheet != nil }, set: { if !$0 { sheet = nil } }), onDismiss: { ble.stopScan() }) { if let panel = sheet { popup(panel) } }
        .alert(tr("Kết nối Bluetooth"), isPresented: $bluetoothHelp) {
            Button(tr("Chọn loa")) { openDevices() }
            Button(tr("Cài đặt quyền ứng dụng")) { open(UIApplication.openSettingsURLString) }
            Button(tr("Xong"), role: .cancel) {}
        } message: {
            Text(tr("Mở Cài đặt > Bluetooth, chọn loa và kết nối. Sau đó quay lại BOOM Control và chọn loa. Có thể dùng nút chọn đầu ra âm thanh cạnh nút nguồn nếu đã ghép đôi."))
        }
        .onAppear {
            #if !targetEnvironment(simulator)
            if !systemBluetoothSetupShown {
                systemBluetoothSetupShown = true
                if !ble.hasSelection { bluetoothHelp = true }
            }
            #endif
            UserDefaults.standard.removeObject(forKey: "hostMAC")
            prepareAudioSession(); updateRoute()
            #if targetEnvironment(simulator)
            let args = ProcessInfo.processInfo.arguments
            if args.contains("--capture-expanded") { expanded = true }
            if args.contains("--capture-settings") { sheet = .settings }
            if args.contains("--capture-appearance") { sheet = .appearance }
            if args.contains("--capture-size") { sheet = .size }
            #endif
        }
        .task(id: finish.id + "-" + String(artworkRetry)) {
            let id = finish.id
            originalArtwork = nil; originalID = nil; artworkFailed = false
            #if targetEnvironment(simulator)
            if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--capture-") }) { return }
            #endif
            do {
                let data = try await OriginalArtworkStore.shared.load(id)
                try Task.checkCancellation()
                let image = await Task.detached(priority: .utility) { SpeakerImageDecoder.decode(data) }.value
                try Task.checkCancellation()
                guard id == finish.id, let image = image else { return }
                originalArtwork = image; originalID = id
            } catch {
                guard !Task.isCancelled, id == finish.id else { return }
                artworkFailed = true
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in updateRoute() }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { n in
            if let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
               raw == AVAudioSession.InterruptionType.ended.rawValue, scenePhase == .active {
                prepareAudioSession(); updateRoute()
            }
        }
        .onReceive(AVAudioSession.sharedInstance().publisher(for: \.outputVolume, options: [.initial, .new]).removeDuplicates().receive(on: RunLoop.main)) { value in setVolume(value) }
        .onReceive(routePoll) { _ in if scenePhase == .active { updateRoute() } }
        .onReceive(poll) { _ in if scenePhase == .active { ble.tick(); if autoBattery && sheet == nil { ble.pollBattery() } } }
        .onChange(of: ble.name) { _ in updateRoute() }
        .onChange(of: ble.detectedArtworkID) { id in if let id = id { finishID = id } }
        .onChange(of: ble.ready) { _ in updateRoute() }
        .onChange(of: scenePhase) { phase in
            if phase == .background { ble.setForeground(false) }
            else if phase == .active {
                ble.setForeground(true); prepareAudioSession(); updateRoute(); ble.tick()
                if sheet == .devices && !ble.scanning && !ble.writing { ble.openSelection() }
                if ble.hasSelection && ble.matchedAudioRoute && !ble.selectedVerified && !ble.writing && !ble.scanning { ble.reconnectSelected() }
            }
        }
    }
}
@main struct BoomApp: App { var body: some Scene { WindowGroup { Home() } } }

private struct MobileEcosystemCredits: View {
    let vietnamese: Bool
    @State private var expanded = false
    @State private var selected: String? = nil
    @State private var copied = ""
    private struct CreditsApp {
        let name, repo, icon, vi, en, home: String
        let mac, win: String?
        init(_ name:String,_ repo:String,_ icon:String,_ vi:String,_ en:String,_ home:String,_ mac:String?,_ win:String?) {
            self.name=name; self.repo=repo; self.icon=icon; self.vi=vi; self.en=en; self.home=home; self.mac=mac; self.win=win
        }
    }
    private let apps: [CreditsApp] = [
        CreditsApp("Open Media Player", "open-media-player", "music.note", "Trình phát nhạc và quản lý thư viện", "Media player and library", "https://trisanghy.github.io/#du-an", "/bin/bash -c 'set -e; p=$(mktemp); trap \"rm -f \\\"$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-media-player/main/open-media-player/install-mac-stable.sh -o \"$p\"; /bin/bash \"$p\"'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-media-player/main/open-media-player/install-windows-stable.ps1').Content))\""),
        CreditsApp("Open IPTV Pro", "open-iptv-pro", "tv", "Xem truyền hình trực tuyến", "Online television", "https://trisanghy.github.io/projects/open-iptv-pro/", "/bin/bash -c 'set -e; p=$(mktemp); trap \"rm -f \\\"$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-iptv-pro/main/scripts/install-mac-stable.sh -o \"$p\"; /bin/bash \"$p\" electron'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-iptv-pro/main/scripts/install-windows-stable.ps1').Content)) -Edition electron\""),
        CreditsApp("Keep Screen On", "keep-screen-on-apps-schedule", "display", "Quản lý màn hình và lịch trình", "Screen and schedule management", "https://trisanghy.github.io/projects/open-awake/", "/bin/bash -c 'set -e; p=$(mktemp); trap \"rm -f \\\"$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/keep-screen-on-apps-schedule/main/scripts/INSTALL_MAC_STABLE.sh -o \"$p\"; /bin/bash \"$p\"'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/keep-screen-on-apps-schedule/main/scripts/INSTALL_WINDOWS_STABLE.ps1').Content))\""),
        CreditsApp("UE BOOM Control", "ue-boom-control", "speaker.wave.2", "Quản lý và điều khiển loa", "Speaker control", "https://trisanghy.github.io/ue/", "/bin/bash -c 'set -e; p=$(mktemp); trap \"rm -f \\\"$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/ue-boom-control/main/ue-boom-control/scripts/install-mac-stable.sh -o \"$p\"; /bin/bash \"$p\"'", nil),
        CreditsApp("Open Clipboard Pro", "open-clipboard-pro", "clipboard", "Lịch sử và đồng bộ clipboard", "Clipboard history and sync", "https://trisanghy.github.io/projects/open-clipboard-pro/", "/bin/bash -c 'set -e; p=$(mktemp); trap \"rm -f \\\"$p\\\"\" EXIT; curl -fsSL https://raw.githubusercontent.com/trisanghy/open-clipboard-pro/main/install/macos.sh -o \"$p\"; /bin/bash \"$p\" --stable'", "powershell.exe -NoProfile -Command \"& ([scriptblock]::Create((Invoke-WebRequest -UseBasicParsing 'https://raw.githubusercontent.com/trisanghy/open-clipboard-pro/main/install/windows.ps1').Content))\"")
    ]
    private func t(_ vi:String,_ en:String)->String { vietnamese ? vi : en }
    private func header(_ title:String,_ icon:String,_ open:Bool,_ action:@escaping ()->Void)->some View {
        Button(action:action) {
            HStack(spacing:10) {
                Image(systemName:icon).frame(width:24)
                Text(title).font(.subheadline.weight(.semibold)).multilineTextAlignment(.leading)
                Spacer(minLength:4)
                Image(systemName:open ? "chevron.down" : "chevron.right").font(.caption)
            }.padding(12).frame(maxWidth:.infinity,minHeight:44,alignment:.leading)
                .background(Color.primary.opacity(0.08),in:RoundedRectangle(cornerRadius:10))
                .contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
    private func link(_ title:String,_ address:String)->some View {
        Link(destination:URL(string:address)!) { Label(title,systemImage:"arrow.up.right").font(.subheadline).padding(.vertical,5) }
    }
    private func install(_ platform:String,_ command:String?)->some View {
        VStack(alignment:.leading,spacing:6) {
            Text(platform+" · Stable").font(.caption.weight(.semibold))
            if let command=command {
                Button {
                    UIPasteboard.general.string=command; copied=command
                } label: {
                    Label(copied==command ? t("Đã sao chép","Copied") : t("Sao chép lệnh","Copy command"),systemImage:"doc.on.doc").font(.subheadline)
                }.buttonStyle(.bordered)
                Text(platform=="macOS" ? t("Trên máy Mac: mở Terminal bằng ⌘ + Space. Gửi lệnh đã sao chép sang máy Mac, dán bằng ⌘ + V, nhấn Return và làm theo thông báo.","On your Mac: open Terminal with ⌘ + Space. Transfer the copied command to your Mac, paste with ⌘ + V, press Return and follow the prompts.") : t("Trên PC: mở Start và tìm Windows PowerShell. Gửi lệnh đã sao chép sang PC, dán bằng Ctrl + V, nhấn Enter và làm theo thông báo.","On your PC: open Start and search for Windows PowerShell. Transfer the copied command to the PC, paste with Ctrl + V, press Enter and follow the prompts.")).font(.caption).foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
            } else {
                Text(t("Chưa có lệnh cài cho nền tảng này","No installation command for this platform")).font(.caption).foregroundStyle(.secondary)
            }
        }.padding(10).frame(maxWidth:.infinity,alignment:.leading).background(Color.primary.opacity(0.04),in:RoundedRectangle(cornerRadius:8))
    }
    var body: some View {
        VStack(alignment:.leading,spacing:8) {
            header(t("Credits & Khám phá ứng dụng","Credits & Discover apps"),"info.circle",expanded) {
                expanded.toggle(); if !expanded { selected=nil }
            }
            if expanded {
                Text("Developed by Trisanghy").font(.caption).foregroundStyle(.secondary)
                HStack { link("GitHub","https://github.com/trisanghy"); link(t("Trang chủ","Homepage"),"https://trisanghy.github.io/") }
                ForEach(apps,id:\.repo) { app in
                    header(app.name,app.icon,selected==app.repo) { selected=selected==app.repo ? nil : app.repo }
                    if selected==app.repo {
                        VStack(alignment:.leading,spacing:6) {
                            Text(t(app.vi,app.en)).font(.caption).foregroundStyle(.secondary)
                            link("GitHub","https://github.com/trisanghy/"+app.repo)
                            link(t("Trang chủ","Homepage"),app.home)
                            link("GitHub Releases","https://github.com/trisanghy/"+app.repo+"/releases")
                            if app.repo=="open-iptv-pro" {
                                link(t("Mở bản Web trên điện thoại","Open mobile Web player"),"https://trisanghy.github.io/open-iptv-pro/")
                            }
                            if app.repo=="ue-boom-control" || app.repo=="open-iptv-pro" {
                                link(t("Hướng dẫn cài đặt Android / iOS","Android / iOS installation guide"),"https://github.com/trisanghy/"+app.repo+"/blob/main/"+(app.repo=="ue-boom-control" ? "README.md" : "docs/MOBILE_ANDROID_IOS.md"))
                                Text(app.repo=="ue-boom-control" ? t("Android 8+: mở Releases, chọn APK Stable phù hợp, tải và mở file. Chỉ cho phép nguồn tải chính thức nếu hệ thống yêu cầu, rồi làm theo hướng dẫn.","Android 8+: open Releases, choose the compatible Stable APK, download and open it. Allow the official download source only if prompted, then follow system instructions.") : t("Android: bản Mobile là Beta, APK debug; xem hướng dẫn để tải và kiểm tra đúng gói. Hoặc mở bản Web không cần cài.","Android: Mobile is a Beta with a debug APK. Follow the guide to download and verify the correct package, or use the Web player.")).font(.caption).foregroundStyle(.secondary)
                                Text(t("iPhone / iPad: IPA phát hành là gói chưa ký, không cài trực tiếp bằng cách mở file. Cần ký và provisioning hợp lệ theo hướng dẫn. Không chạy lệnh Terminal hoặc PowerShell trên điện thoại.","iPhone / iPad: the published IPA is unsigned and cannot be installed just by opening the file. Follow the guide for valid signing and provisioning. Do not run Terminal or PowerShell commands on a phone.")).font(.caption).foregroundStyle(.secondary)
                            }
                            install("macOS",app.mac)
                            install("Windows",app.win)
                        }.padding(.horizontal,4)
                    }
                }
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }
}
