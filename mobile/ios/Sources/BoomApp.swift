import SwiftUI
import CoreBluetooth
import MediaPlayer
import AVFoundation
import AVKit
import Combine
import UIKit

private let powerUUID = CBUUID(string: "C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
private let batteryUUID = CBUUID(string: "2A19")
private let hints = [CBUUID(string: "61FE"), CBUUID(string: "FE9F"), CBUUID(string: "180F")]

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
    private func observeLowBattery(_ value: Int, id: UUID) {
        if lowBatteryTarget != id {
            lowBatteryTarget = id; lowBatteryPrevious = nil; lowBatteryDischarging = false
        }
        if let previous = lowBatteryPrevious, previous != value { lowBatteryDischarging = value < previous }
        lowBatteryPrevious = value
        let key = "voiceLowBattery.mask." + id.uuidString
        if value > 20 { UserDefaults.standard.removeObject(forKey: key); return }
        guard UserDefaults.standard.bool(forKey: "voiceLowBattery"), lowBatteryDischarging,
              matchedAudioRoute, savedID == id, !lowBatterySpeech.isSpeaking else { return }
        let reached = [20,15,10,5,2,1].enumerated().reduce(0) { $0 | (value <= $1.element ? (1 << $1.offset) : 0) }
        let mask = UserDefaults.standard.integer(forKey: key)
        guard (reached & ~mask) != 0 else { return }
        let utterance = AVSpeechUtterance(string: "Pin loa còn \(value) phần trăm")
        utterance.voice = AVSpeechSynthesisVoice(language: "vi-VN")
        lowBatterySpeech.speak(utterance)
        UserDefaults.standard.set(mask | reached, forKey: key)
    }
    @Published var ready = false
    @Published var scanning = false
    @Published var writing = false
    @Published var bluetoothInfo = "Đang khởi tạo Bluetooth…"
    @Published var showAllDevices = true
    @Published private(set) var scanCount = 0
    private var advertisedNames: [UUID: String] = [:]
    private var audioRouteNames: [String] = []
    var diagnosticText: String { logs.joined(separator: "\n") }
    @Published var note = "Chọn loa để bắt đầu."
    @Published private(set) var intent = PowerIntent()
    @Published private(set) var matchedAudioRoute = false
    @Published private(set) var powerInFlight: Bool? = nil
    @Published private(set) var queuedPower: Bool? = nil
    @Published private(set) var draining: UUID?
    private var queuedTarget: UUID?
    private var drainToken = UUID()
    private var foreground = true
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }
    var powerOffRequested: Bool { intent.on == false && intent.fresh(now: now) }
    var wantsPowerOn: Bool { intent.wantsOn(now: now, matchedRoute: matchedAudioRoute) }
    var waking: Bool { powerInFlight == true || queuedPower == true || intent.waiting(now: now, matchedRoute: matchedAudioRoute) }
    var powerBusy: Bool { powerInFlight != nil || queuedPower != nil || waking }
    private var batteryInFlight: Bool { if case .battery = task { return writing }; return false }
    var powerReady: Bool {
        foreground && central.state == .poweredOn && !scanning && !powerBusy &&
        ((!writing && draining == nil) || batteryInFlight || (!writing && draining != nil))
    }
    func tick() {
        if intent.sentAt != nil && !intent.fresh(now: now) { intent.reset() }
        if let _ = draining, drainingPeripheral?.state == .disconnected { drainToken = UUID(); draining = nil; drainingPeripheral = nil }
        if !writing && draining == nil && queuedPower != nil { runQueuedPower() }
        if scanRequested && foreground && central.state == .poweredOn && !writing && draining == nil && queuedPower == nil { scan() }
    }
    func updateAudioRoute(_ names: [String]) {
        audioRouteNames = names
        let matched = savedID != nil && PowerIntent.matchesRoute(name: name, outputs: names)
        let wasMatched = matchedAudioRoute
        if matched != matchedAudioRoute { matchedAudioRoute = matched }
        if matched && intent.on == true { intent.reset() }
        if !matched && intent.on == false && wasMatched { intent.reset() }
    }
    func setForeground(_ active: Bool) {
        foreground = active
        if !active { stopScan(); clearQueuedPower(); if writing && !submitted { finish("Đã dừng thao tác khi rời ứng dụng.") } }
    }
    private func clearQueuedPower() { if queuedPower != nil { queuedPower = nil }; queuedTarget = nil }
    private func runQueuedPower() {
        guard foreground, central.state == .poweredOn, !writing, !scanning, draining == nil,
              let on = queuedPower, let id = queuedTarget else { return }
        clearQueuedPower()
        guard savedID == id, let p = savedDevice(), p.identifier == id else { note = "Loa đã thay đổi; chưa gửi lệnh."; return }
        begin(p, task: .power(on))
    }
    private func recordPower(_ on: Bool) { intent.record(on, now: now) }
    private var logs: [String] = []
    private enum Task { case verify, battery, power(Bool), identity }
    @Published private(set) var identityDescription = "Chưa đọc model/màu"
    @Published private(set) var detectedArtworkID: String?
    private let labColor4 = CBUUID(string: "54F7F292-7EBB-4267-83C2-8E6EE7E881FF")
    private let labColor3 = CBUUID(string: "2A24")
    private let labName = CBUUID(string: "2A00")
    private var labReads: [CBCharacteristic] = []
    private var labReading: CBCharacteristic?
    private var labCode: Int?
    private var labRealName: String?
    func readIdentity() {
        guard foreground, !writing, !scanning, draining == nil, !powerBusy, central.state == .poweredOn, let p = savedDevice() else {
            note = "Chọn loa BLE đã xác minh và thử lại."; return
        }
        begin(p, task: .identity)
    }
    private func nextLabRead(_ p: CBPeripheral) {
        if labCode != nil { labReads.removeAll { $0.uuid == labColor4 || $0.uuid == labColor3 } }
        if !labReads.isEmpty {
            let c = labReads.removeFirst()
            labReading = c; p.readValue(for: c); return
        }
        let info = labCode.flatMap { LabBLEIdentity.catalog[$0] }
        if let code = labCode, let item = info {
            identityDescription = item.model + " · " + item.color + " · 0x" + String(code, radix: 16)
            detectedArtworkID = item.artwork
            UserDefaults.standard.set(code, forKey: "labColor." + p.identifier.uuidString)
        }
        if let value = labRealName {
            name = value
            UserDefaults.standard.set(value, forKey: "labName." + p.identifier.uuidString)
            UserDefaults.standard.set(value, forKey: "verifiedBoomName")
        }
        finish(info != nil ? identityDescription : (labRealName != nil ? "Đã đọc tên thật; chưa nhận diện màu" : "Không đọc được model/màu qua BLE"))
    }
    private var task: Task = .verify
    private var central: CBCentralManager!
    private var target: CBPeripheral?
    private var power: CBCharacteristic?
    private var batteryChar: CBCharacteristic?
    private var pendingServices = Set<ObjectIdentifier>()
    private var discoveryComplete = false
    private var scanToken = UUID()
    private var operationToken = UUID()
    private var scanRequested = false
    private var submitted = false
    private var ownsConnection = false
    private var attempt = 0
    private var batteryPoll = BatteryPollPolicy()
    @Published private(set) var batteryUpdatedAt: Date?
    private let savedPeripheralKey = "verifiedBoomPeripheralUUID"
    private var savedID: UUID? { UserDefaults.standard.string(forKey: savedPeripheralKey).flatMap(UUID.init(uuidString:)) }
    var hasSelection: Bool { ready || savedID != nil }
    var selectedSpeakerID: UUID? { savedID }
    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
        name = UserDefaults.standard.string(forKey: "verifiedBoomName") ?? "BOOM 3"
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
        return central.retrievePeripherals(withIdentifiers: [id]).first
            ?? central.retrieveConnectedPeripherals(withServices: hints).first(where: { $0.identifier == id })
            ?? devices.first(where: { $0.identifier == id })
    }
    private func recoverKnownDevices() {
        for p in central.retrieveConnectedPeripherals(withServices: hints) { addCandidate(p) }
        if let p = savedDevice() { addCandidate(p) }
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
            status = ready ? "Loa đã lưu" : "Chưa chọn loa"
            recoverKnownDevices()
            if scanRequested && foreground { scan() }
            else if UserDefaults.standard.object(forKey: "autoBattery") == nil || UserDefaults.standard.bool(forKey: "autoBattery") { pollBattery() }
        } else {
            clearQueuedPower(); intent.reset(); matchedAudioRoute = false
            let resumeScan = scanRequested || scanning
            stopScan(); finish("Bluetooth chưa sẵn sàng")
            scanRequested = resumeScan
            ready = false; status = "Bluetooth chưa sẵn sàng"; draining = nil; drainingPeripheral = nil
        }
    }
    func stopScan() {
        scanRequested = false
        if scanning { central.stopScan(); scanning = false }
        scanToken = UUID(); publishScan()
    }
    func scan() {
        scanRequested = true
        guard foreground, central.state == .poweredOn else { note = bluetoothInfo + " • Sẽ quét khi sẵn sàng."; return }
        guard !writing, draining == nil, queuedPower == nil else { note = "Đang xử lý BLE; sẽ tự quét tiếp."; return }
        scanRequested = false
        stopScan(); scanBuffer = ScanSnapshot(); scanCount = 0; advertisedNames.removeAll()
        recoverKnownDevices()
        scanning = true; note = "Đang quét BLE trong 60 giây. Bật loa bằng nút vật lý nếu cần."
        trace("Start scan; recovered=\(scanBuffer.devices.count), route=\(audioRouteNames.joined(separator: ","))")
        let token = UUID(); scanToken = token
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        DispatchQueue.main.asyncAfter(deadline: .now() + 60) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.stopScan(); self.recoverKnownDevices()
            self.note = self.devices.isEmpty ? (self.nearby.isEmpty ? "Không nhận được BLE có thể kết nối. Bật loa, để gần iPhone và quét lại." : "Chưa nhận diện được UE. Kiểm tra thiết bị không tên bên dưới.") : "Chọn loa để xác minh GATT nguồn UE."
        }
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
        let logitech = manufacturer.map { Array($0.prefix(2)) == [0xE0, 0x00] } ?? false
        let markers = (logitech ? ["Logitech 00E0"] : []) + uuids.map { $0.uuidString }
        let connectable = (advertisementData[CBAdvertisementDataIsConnectable] as? NSNumber)?.boolValue ?? true
        let likely = peripheral.identifier == savedID || n.lowercased().contains("boom") || n.lowercased().contains("ultimate ears") || PowerIntent.matchesRoute(name: n, outputs: audioRouteNames) || logitech || hints.contains(where: { uuids.contains($0) })
        guard connectable else { return }
        guard likely || scanBuffer.nearby.count < 160 || scanBuffer.nearby.contains(where: { $0.identifier == peripheral.identifier }) else { return }
        if !scanBuffer.nearby.contains(where: { $0.identifier == peripheral.identifier }) {
            scanBuffer.nearby.append(peripheral)
            scanCount = scanBuffer.nearby.count
            trace("Scan \(peripheral.identifier.uuidString.suffix(6)) \(n) \(markers.joined(separator: "/")) RSSI=\(RSSI) connectable=\(connectable)")
        }
        let signal = Int((Double(truncating: RSSI) / 5).rounded()) * 5
        scanBuffer.details[peripheral.identifier] = [n, markers.joined(separator: "/"), "\(signal) dBm"].filter { !$0.isEmpty }.joined(separator: " · ")
        if likely { addCandidate(peripheral) }
        scheduleScanPublish()
    }
    func disconnect() {
        guard !writing else { return }
        clearQueuedPower(); stopScan(); finish("Đã xóa lựa chọn BLE."); intent.reset(); matchedAudioRoute = false
        UserDefaults.standard.removeObject(forKey: savedPeripheralKey)
        UserDefaults.standard.removeObject(forKey: "verifiedBoomName")
        batteryPoll = BatteryPollPolicy(); batteryUpdatedAt = nil
        ready = false; battery = nil; name = "BOOM 3"; status = "Chưa chọn loa"; identityDescription = "Chưa đọc model/màu"; detectedArtworkID = nil
    }
    func connect(_ p: CBPeripheral) {
        guard !writing, draining == nil, queuedPower == nil else { note = "Đang xử lý BLE."; return }
        begin(p, task: .verify)
    }
    private func begin(_ p: CBPeripheral, task: Task, attempt: Int = 0) {
        guard foreground, central.state == .poweredOn, !writing else { note = bluetoothInfo; return }
        guard draining == nil, p.state != .disconnecting else { note = "Đang giải phóng BLE; hãy thử lại."; return }
        stopScan(); self.task = task; self.attempt = attempt
        target = p; submitted = false; writing = true
        if case .power(let on) = task { powerInFlight = on } else { powerInFlight = nil }
        power = nil; batteryChar = nil; pendingServices = []; discoveryComplete = false
        labReads = []; labReading = nil; labCode = nil; labRealName = nil
        ownsConnection = p.state != .connected
        p.delegate = self
        status = "Đang kết nối BLE"; note = "Đang xác minh dịch vụ 61FE…"
        trace("Connect \(p.identifier.uuidString.suffix(6)) attempt=\(attempt)")
        let token = UUID(); operationToken = token
        if p.state == .connected { p.discoverServices(nil) }
        else { central.connect(p, options: nil) }
        let timeout: TimeInterval = { if case .battery = task { return 9 }; return 22 }()
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout) { [weak self] in
            guard let self = self, self.operationToken == token, self.writing else { return }
            if self.submitted, case .power(let on) = self.task { self.recordPower(on) }
            self.finish(self.submitted ? "Đã gửi lệnh; chưa xác nhận nguồn." : "Hết thời gian BLE. Thử lại khi loa ở gần.")
        }
    }
    private func finish(_ message: String) {
        operationToken = UUID(); let p = target; let close = ownsConnection
        target = nil; ownsConnection = false; submitted = false; writing = false; powerInFlight = nil
        power = nil; batteryChar = nil; pendingServices = []; discoveryComplete = false
        labReads = []; labReading = nil; labCode = nil; labRealName = nil
        ready = central.state == .poweredOn && savedID != nil
        status = ready ? "BLE đã xác minh" : "Chưa chọn loa"
        note = message; trace(message)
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
        peripheral.discoverServices(nil)
    }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard target === peripheral else { return }
        let oldTask = task; let retry = attempt == 0 && !submitted && queuedPower == nil && foreground
        finish("Kết nối thất bại: \(error?.localizedDescription ?? "không rõ")")
        if retry {
            let token = operationToken
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
                guard let self = self, self.operationToken == token, !self.writing, self.foreground, self.queuedPower == nil else { return }
                self.begin(peripheral, task: oldTask, attempt: 1)
            }
        }
    }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if draining == peripheral.identifier { drainToken = UUID(); draining = nil; drainingPeripheral = nil; runQueuedPower(); return }
        guard target === peripheral else { return }
        if submitted, case .power(let on) = task { recordPower(on) }
        finish(submitted ? "BLE ngắt sau khi gửi lệnh; kiểm tra nguồn thực tế." : "BLE đã ngắt: \(error?.localizedDescription ?? "không rõ")")
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard target === peripheral else { return }
        guard error == nil, let services = peripheral.services, !services.isEmpty else { finish("Không tìm thấy dịch vụ BLE."); return }
        trace("Services: " + services.map { $0.uuid.uuidString }.joined(separator: ", "))
        guard !discoveryComplete, pendingServices.isEmpty else { return }
        pendingServices = Set(services.map { ObjectIdentifier($0) })
        for service in services { peripheral.discoverCharacteristics(nil, for: service) }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard writing, target === peripheral, !discoveryComplete, pendingServices.remove(ObjectIdentifier(service)) != nil else { return }
        if error == nil {
            for c in service.characteristics ?? [] {
                trace("GATT \(c.uuid.uuidString)/\(c.properties.rawValue)")
                if c.uuid == powerUUID && (c.properties.contains(.write) || c.properties.contains(.writeWithoutResponse)) { power = c }
                if c.uuid == batteryUUID && c.properties.contains(.read) { batteryChar = c }
                if c.properties.contains(.read), [labColor4, labColor3, labName].contains(c.uuid) { labReads.append(c) }
            }
        }
        guard pendingServices.isEmpty else { return }
        discoveryComplete = true
        let verified = power != nil
        if case .battery = task {
            guard verified || (savedID == peripheral.identifier && batteryChar != nil) else { finish("Không xác minh được loa UE."); return }
        } else if !verified { finish("Không có GATT nguồn UE."); return }
        if verified {
            if savedID != peripheral.identifier { battery = nil; batteryUpdatedAt = nil; batteryPoll = BatteryPollPolicy(); intent.reset(); matchedAudioRoute = false; identityDescription = "Chưa đọc model/màu"; detectedArtworkID = nil }
            let same = savedID == peripheral.identifier
            UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: savedPeripheralKey)
            let cleanName = advertisedNames[peripheral.identifier] ?? peripheral.name?.trimmingCharacters(in: .controlCharacters.union(.whitespacesAndNewlines)) ?? ""
            name = UserDefaults.standard.string(forKey: "labName." + peripheral.identifier.uuidString) ?? (cleanName.isEmpty ? (same ? name : "BOOM 3") : cleanName)
            UserDefaults.standard.set(name, forKey: "verifiedBoomName")
            ready = true
        }
        switch task {
        case .identity:
            labReads.sort { a, b in
                let order = [labColor4, labColor3, labName]
                return (order.firstIndex(of: a.uuid) ?? 3) < (order.firstIndex(of: b.uuid) ?? 3)
            }
            nextLabRead(peripheral)
        case .verify, .battery:
            guard let c = batteryChar else { finish("BLE đã xác minh nhưng không có đặc tính pin."); return }
            peripheral.readValue(for: c)
        case .power(let on):
            guard let c = power else { finish("Không có đặc tính nguồn."); return }
            sendPower(peripheral, characteristic: c, on: on)
        }
    }
    private func sendPower(_ peripheral: CBPeripheral, characteristic: CBCharacteristic, on: Bool) {
        guard writing, !submitted, target === peripheral, power === characteristic, discoveryComplete else { return }
        let payload = PowerIntent.payload(on: on)
        if characteristic.properties.contains(.write) {
            submitted = true; peripheral.writeValue(payload, for: characteristic, type: .withResponse)
        } else if characteristic.properties.contains(.writeWithoutResponse) && peripheral.canSendWriteWithoutResponse {
            submitted = true; peripheral.writeValue(payload, for: characteristic, type: .withoutResponse)
            let token = operationToken
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                guard let self = self, self.operationToken == token, self.writing, self.submitted else { return }
                self.recordPower(on)
                self.finish("Đã gửi lệnh không phản hồi; kiểm tra nguồn thực tế.")
            }
        } else { note = "Đang chờ Bluetooth sẵn sàng gửi lệnh…" }
    }
    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        guard foreground, writing, !submitted, target === peripheral, let characteristic = power,
              case .power(let on) = task else { return }
        sendPower(peripheral, characteristic: characteristic, on: on)
    }
    func refreshBattery() {
        guard foreground, !writing, !scanning, draining == nil, !powerBusy, central.state == .poweredOn else { return }
        guard let p = savedDevice() else { note = "Chọn loa để đọc pin."; return }
        batteryPoll.markAttempt(target: p.identifier, now: Date())
        begin(p, task: .battery)
    }
    func pollBattery() {
        guard foreground, central.state == .poweredOn, !writing, !scanning, draining == nil, !powerBusy, !powerOffRequested, let id = savedID, batteryPoll.isDue(target: id, now: Date()) else { return }
        batteryPoll.markAttempt(target: id, now: Date())
        refreshBattery()
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral else { return }
        if case .identity = task {
            guard characteristic === labReading else { return }
            if error == nil, let value = characteristic.value {
                if characteristic.uuid == labName { labRealName = LabBLEIdentity.name(value) }
                else { labCode = LabBLEIdentity.code(value) }
            }
            nextLabRead(peripheral); return
        }
        guard characteristic === batteryChar else { return }
        if case .power = task { return }
        if error == nil, let value = characteristic.value, value.count == 1, let v = value.first, v <= 100 {
            battery = Int(v); observeLowBattery(Int(v), id: peripheral.identifier); batteryUpdatedAt = Date(); batteryPoll.markSuccess(target: peripheral.identifier, now: Date()); finish("Pin loa: \(v)% (BLE)")
        } else { finish("Đọc pin thất bại: \(error?.localizedDescription ?? "dữ liệu không hợp lệ")") }
    }
    func setPower(_ on: Bool) {
        guard powerReady else { note = "Đang xử lý lệnh nguồn."; return }
        guard let id = savedID, let p = savedDevice(), p.identifier == id else { note = "Chọn và xác minh loa BLE trước."; return }
        if batteryInFlight || draining != nil {
            queuedTarget = id; queuedPower = on; note = "Lệnh nguồn sẽ gửi sau thao tác BLE hiện tại."
            return
        }
        begin(p, task: .power(on))
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard writing, target === peripheral, characteristic === power, submitted, case .power(let on) = task else { return }
        if error == nil { recordPower(on); finish("Đã gửi lệnh \(on ? "bật" : "tắt"); kiểm tra nguồn thực tế.") }
        else { finish("Gửi nguồn thất bại: \(error?.localizedDescription ?? "không rõ")") }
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
    @AppStorage("speakerFinishID") private var finishID = "tropical"
    @AppStorage("labAutoColor") private var labAutoColor = true
    @AppStorage("speakerImagePercent") private var size = 125
    @AppStorage("autoBattery") private var autoBattery = true
    @AppStorage("voiceLowBattery") private var voiceLowBattery = false
    @AppStorage("batteryPercentInside") private var batteryInside = true
    @AppStorage("tapHaptic") private var haptic = true
    @AppStorage("hideSystemBars") private var hideBars = false
    @State private var originalArtwork: UIImage?
    @State private var originalID: String?
    @State private var artworkFailed = false
    @State private var artworkRetry = 0
    @State private var expanded = false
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
    private var dimmed: Bool { ble.powerOffRequested || (!ble.waking && ble.wantsPowerOn) }
    private var sizes: [Int] { [100,125,135,150,170] }
    private func tap() { if haptic { UIImpactFeedbackGenerator(style: .light).impactOccurred() } }
    private func power(_ on: Bool) {
        if !ble.hasSelection { tap(); bluetoothHelp = true; return }
        guard ble.powerReady else { return }
        let token = UUID(), target = ble.selectedSpeakerID
        manualWakeToken = token
        tap(); ble.setPower(on)
        if on {
            DispatchQueue.main.asyncAfter(deadline: .now() + 15) {
                guard manualWakeToken == token, ble.selectedSpeakerID == target,
                      scenePhase == .active, sheet == nil, !ble.matchedAudioRoute else { return }
                bluetoothHelp = true
            }
        }
    }
    private func updateRoute() {
        let session = AVAudioSession.sharedInstance()
        let names = session.currentRoute.outputs.filter { $0.portType == .bluetoothA2DP || $0.portType == .bluetoothLE || $0.portType == .bluetoothHFP }.map(\.portName)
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
            else { ble.refreshBattery() }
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
            Text(tr(expanded ? "" : (ble.hasSelection ? ble.status : "◦ Chưa chọn loa"))).font(.caption2.weight(.semibold)).foregroundStyle(tint).lineLimit(2).multilineTextAlignment(.center)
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
            onSwipe: { switchMode(!expanded) }
        )
    }
    private var powerButton: some View {
        Button { power(wantsPowerOn) } label: {
            ZStack {
                Circle().fill(.white.opacity(0.10)).frame(width: 48, height: 48)
                if ble.powerBusy { ProgressView().tint(tint) }
                else { Image(systemName: "power").font(.system(size: 23, weight: .medium)).foregroundStyle(tint) }
            }
        }.buttonStyle(PressFeedback()).disabled(!ble.powerReady && ble.hasSelection).accessibilityLabel(tr("Nguồn loa"))
    }
    private var powerWide: some View {
        Button { power(wantsPowerOn) } label: {
            HStack(spacing: 8) {
                if ble.powerBusy { ProgressView().tint(.white) }
                Text(tr(ble.powerBusy ? (ble.powerInFlight == false || ble.queuedPower == false ? "Đang tắt loa…" : "Đang bật loa…") : wantsPowerOn ? "Bật loa" : "Tắt loa")).font(.system(size: 15, weight: .semibold))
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
            action("Đọc % pin") { ble.refreshBattery() }
            action("Đổi giao diện loa", detail: finish.name) { sheet = .appearance }
            action("Mở giao diện mở rộng") { switchMode(true) }
        }
    }
    private func legacyDashboard(width: CGFloat) -> some View {
        let canvas = DashboardMetrics.canvasWidth(available: max(0, min(width, 510) - 76), percent: size, expanded: false)
        return VStack(spacing: 12) {
            VStack(spacing: 4) {
                header
                speaker(width: canvas, height: DashboardMetrics.legacyHeight(width: canvas)).padding(.top, 8)
                Text(ble.name).font(.system(size: 24, weight: .bold)).lineLimit(1).padding(.top, 4)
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
    private var expandedAudio: some View {
        card {
            HStack {
                VStack(alignment: .leading, spacing: 5) {
                    Text(tr(route.isEmpty ? "Chưa kết nối đầu ra" : route)).font(.system(size: 15, weight: .bold)).lineLimit(1)
                    Text(tr("Đầu ra phát nhạc iOS")).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                RoutePicker().frame(width: 44, height: 44)
            }
            HStack {
                Image(systemName: "music.note").font(.system(size: 24)).foregroundStyle(tint)
                Text(tr("Điều khiển bài hát trong ứng dụng phát nhạc")).font(.caption).foregroundStyle(.secondary)
                Spacer()
            }.frame(minHeight: 44)
        }
    }
    private func expandedDashboard(width: CGFloat, height: CGFloat) -> some View {
        let canvas = DashboardMetrics.canvasWidth(available: max(0, min(width, 510) - 32), percent: size, expanded: true)
        let artHeight = max(100, height - 288)
        return VStack(spacing: 8) {
            header
            speaker(width: canvas, height: artHeight).frame(maxHeight: .infinity)
            HStack {
                Button { switchMode(false) } label: {
                    Image(systemName: "chevron.up").font(.system(size: 22, weight: .medium)).frame(width: 48, height: 48)
                        .background(.white.opacity(0.10), in: Circle())
                }.buttonStyle(PressFeedback()).accessibilityLabel(tr("Về giao diện chính")).accessibilityIdentifier("dashboard-collapse")
                Text(ble.name).font(.system(size: 21, weight: .bold)).lineLimit(1).frame(maxWidth: .infinity)
                RoutePicker().frame(width: 48, height: 48).background(.white.opacity(0.10), in: Circle())
                    .accessibilityLabel(tr("Chọn đầu ra Bluetooth"))
                powerButton
            }
            expandedAudio
            HStack(spacing: 12) {
                Image(systemName: "speaker.wave.2.fill").foregroundStyle(.secondary).frame(width: 32)
                volumeTrack
                Text("\(Int((outputVolume * 100).rounded()))%").font(.system(size: 15, weight: .bold)).monospacedDigit().frame(width: 48, alignment: .trailing)
            }.accessibilityElement(children: .contain)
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
                action("Đọc model, màu, tên thật (LAB)", detail: ble.identityDescription) { ble.readIdentity() }
                Toggle(tr("Tự chọn màu loa"), isOn: $labAutoColor)
                Text(tr("iOS chỉ đọc BLE; đổi tên SPP chưa được hỗ trợ.")).font(.caption).foregroundStyle(.secondary)
            }
            section("Giao diện loa")
            card {
                action("Mẫu loa", detail: finish.name) { sheet = .appearance }
                action("Kích thước hình loa", detail: "\(size)%") { sheet = .size }
                if artworkFailed {
                    action("Tải lại ảnh gốc", detail: "Đang dùng ảnh dự phòng") { artworkRetry += 1 }
                } else if originalID == finish.id, let image = originalArtwork, let cg = image.cgImage {
                    Text(tr("PNG gốc: \(cg.width) × \(cg.height) px")).font(.caption).foregroundStyle(.secondary)
                }
                Toggle(tr("Full màn hoàn toàn"), isOn: $hideBars)
                Toggle(tr("% pin trong biểu tượng"), isOn: $batteryInside)
                Toggle(tr("Rung khi ấn"), isOn: $haptic)
            }
            section("Điều khiển loa")
            card {
                Toggle(tr("Tự cập nhật pin"), isOn: $autoBattery)
                Toggle(tr("Loa báo khi pin yếu"), isOn: $voiceLowBattery)
                action("Đọc pin") { ble.refreshBattery() }
                Text(tr("Nguồn và pin qua BLE. Âm lượng đầu ra iOS qua điều khiển hệ thống.")).font(.caption).foregroundStyle(.secondary)
            }
            section("Giới thiệu")
            card {
                Text("BOOM Control • " + (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "—")).font(.headline)
                Text(tr("Phát triển bởi Nguyễn Trí Sang · trisanghy")).font(.caption)
                action("Website", detail: "trisanghy.github.io") { open("https://trisanghy.github.io/") }
                action("GitHub") { open("https://github.com/trisanghy/ue-boom-control") }
                MobileEcosystemCredits(vietnamese: AppLanguage.normalize(appLanguage) == "vi")
                action("Đóng góp / Pull request") { open("https://github.com/trisanghy/ue-boom-control/pulls") }
                ShareLink(item: URL(string: "https://github.com/trisanghy/ue-boom-control")!) { Label(tr("Chia sẻ ứng dụng"), systemImage: "square.and.arrow.up") }.padding(12)
            }
        }.padding(16)
    }
    private func openDevices() { sheet = .devices; ble.scan() }
    private var deviceContent: some View {
        VStack(spacing: 10) {
            Text(tr(ble.bluetoothInfo)).font(.caption).foregroundStyle(.secondary)
            if !route.isEmpty { Text(tr("Đầu ra âm thanh: " + route)).font(.caption).foregroundStyle(tint) }
            if ble.scanning { ProgressView("Đang tìm loa… \(ble.scanCount) BLE") }
            if ble.writing { ProgressView("Đang xác minh GATT…") }
            if ble.devices.isEmpty && !ble.writing { Text(tr("Chưa nhận diện loa UE. Thiết bị BLE không tên vẫn có thể là loa; chọn để kiểm tra GATT trước khi lưu.")).font(.caption).foregroundStyle(.secondary) }
            ForEach(ble.devices, id: \.identifier) { p in
                action(p.name ?? "Ứng viên UE", detail: ble.details[p.identifier] ?? "BLE đã lưu / kết nối") { ble.connect(p) }.disabled(ble.writing)
            }
            Toggle(tr("Hiện tất cả BLE"), isOn: $ble.showAllDevices).padding(12)
            if ble.showAllDevices {
                ForEach(ble.nearby.filter { p in !ble.devices.contains(where: { $0.identifier == p.identifier }) }, id: \.identifier) { p in
                    action(p.name ?? "Thiết bị không tên", detail: ble.details[p.identifier] ?? "") { ble.connect(p) }.disabled(ble.writing)
                }
            }
            action("Quét lại") { ble.scan() }
            action("Sao chép nhật ký BLE") { UIPasteboard.general.string = ble.diagnosticText }
            if ble.hasSelection { Text(tr("Loa đã lưu: " + ble.name)).font(.caption).foregroundStyle(tint) }
            if ble.hasSelection { action("Xóa loa đã lưu") { ble.disconnect(); sheet = nil } }
            Text(tr(ble.note)).font(.caption).foregroundStyle(.secondary)
        }.padding(16)
    }
    private var appearanceContent: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 95), spacing: 10)], spacing: 10) {
            ForEach(SpeakerFinish.all) { item in
                Button { tap(); labAutoColor = false; finishID = item.id } label: {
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
                        if geo.size.height < 440 { ScrollView { expandedDashboard(width: geo.size.width, height: 440) } }
                        else { expandedDashboard(width: geo.size.width, height: geo.size.height) }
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
            updateRoute()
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
        .onReceive(AVAudioSession.sharedInstance().publisher(for: \.outputVolume, options: [.initial, .new]).removeDuplicates().receive(on: RunLoop.main)) { value in setVolume(value) }
        .onReceive(routePoll) { _ in if scenePhase == .active { updateRoute() } }
        .onReceive(poll) { _ in if scenePhase == .active { ble.tick(); if autoBattery && sheet == nil { ble.pollBattery() } } }
        .onChange(of: ble.name) { _ in updateRoute() }
        .onChange(of: ble.detectedArtworkID) { id in if labAutoColor, let id = id { finishID = id } }
        .onChange(of: labAutoColor) { enabled in if enabled, let id = ble.detectedArtworkID { finishID = id } }
        .onChange(of: ble.ready) { _ in updateRoute() }
        .onChange(of: scenePhase) { phase in
            if phase == .background { ble.setForeground(false) }
            else if phase == .active {
                ble.setForeground(true); updateRoute(); ble.tick()
                if sheet == .devices && !ble.scanning && !ble.writing { ble.scan() }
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
