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
    @Published var devices: [CBPeripheral] = []
    @Published var nearby: [CBPeripheral] = []
    @Published var name = "BOOM 3"
    @Published var status = "Chưa chọn loa"
    @Published var battery: Int?
    @Published var ready = false
    @Published var scanning = false
    @Published var writing = false
    @Published var bluetoothInfo = "Đang khởi tạo Bluetooth…"
    @Published var showAllDevices = false
    @Published var note = "Chọn loa để bắt đầu."
    @Published var powerOffRequested = false
    @Published private(set) var wakeUntil: Date? = nil
    @Published private(set) var powerInFlight: Bool? = nil
    var waking: Bool { powerInFlight == true || (wakeUntil.map { $0 > Date() } ?? false) }
    var powerReady: Bool { !writing && !scanning && draining == nil && !waking }
    func tick() { if let until = wakeUntil, until <= Date() { wakeUntil = nil; note = "Chưa xác nhận loa đã bật. Kiểm tra kết nối Bluetooth." } }
    private func recordPower(_ on: Bool) { powerOffRequested = !on; wakeUntil = on ? Date().addingTimeInterval(45) : nil }
    @Published var logs: [String] = []
    @Published var details: [UUID: String] = [:]
    private enum Task { case verify, battery, power(Bool) }
    private var task: Task = .verify
    private var central: CBCentralManager!
    private var target: CBPeripheral?
    private var power: CBCharacteristic?
    private var batteryChar: CBCharacteristic?
    private var pendingServices = Set<CBUUID>()
    private var scanToken = UUID()
    private var operationToken = UUID()
    private var scanRequested = false
    private var submitted = false
    private var ownsConnection = false
    private var attempt = 0
    private var draining: UUID?
    private var lastBattery = Date.distantPast
    private var lastAutoAttempt = Date.distantPast
    private let savedPeripheralKey = "verifiedBoomPeripheralUUID"
    private var savedID: UUID? { UserDefaults.standard.string(forKey: savedPeripheralKey).flatMap(UUID.init(uuidString:)) }
    var hasSelection: Bool { ready || savedID != nil }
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
        if !devices.contains(where: { $0.identifier == p.identifier }) { devices.append(p) }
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
            if scanRequested { scan() }
            else if UserDefaults.standard.object(forKey: "autoBattery") == nil || UserDefaults.standard.bool(forKey: "autoBattery") { pollBattery() }
        } else {
            stopScan(); finish("Bluetooth chưa sẵn sàng")
            ready = false; status = "Bluetooth chưa sẵn sàng"; draining = nil
        }
    }
    func stopScan() {
        central.stopScan(); scanToken = UUID(); scanning = false
    }
    func scan() {
        scanRequested = true
        guard central.state == .poweredOn else { note = bluetoothInfo; return }
        guard !writing, draining == nil else { note = "Đang xử lý BLE."; return }
        scanRequested = false
        stopScan(); devices = []; nearby = []; details = [:]
        recoverKnownDevices()
        scanning = true; note = "Quét toàn bộ BLE trong 60 giây. Có thể bật loa bằng nút vật lý."
        let token = UUID(); scanToken = token
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        DispatchQueue.main.asyncAfter(deadline: .now() + 60) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.stopScan(); self.recoverKnownDevices()
            self.note = self.devices.isEmpty ? "Chưa thấy ứng viên UE. Kiểm tra Bluetooth Standby hoặc Hiện tất cả BLE." : "Chọn loa để xác minh GATT nguồn UE."
        }
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard scanning else { return }
        let n = (advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name ?? "").trimmingCharacters(in: .controlCharacters)
        let advertised = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let overflow = advertisementData[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []
        let data = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] ?? [:]
        let uuids = advertised + overflow + Array(data.keys)
        let manufacturer = advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data
        let logitech = manufacturer.map { Array($0.prefix(2)) == [0xE0, 0x00] } ?? false
        let markers = (logitech ? ["Logitech 00E0"] : []) + uuids.map { $0.uuidString }
        let connectable = (advertisementData[CBAdvertisementDataIsConnectable] as? NSNumber)?.boolValue ?? true
        if !nearby.contains(where: { $0.identifier == peripheral.identifier }) {
            nearby.append(peripheral)
            trace("Scan \(peripheral.identifier.uuidString.suffix(6)) \(n) \(markers.joined(separator: "/")) RSSI=\(RSSI) connectable=\(connectable)")
        }
        details[peripheral.identifier] = [n, markers.joined(separator: "/"), "\(RSSI) dBm", connectable ? "" : "Không kết nối"].filter { !$0.isEmpty }.joined(separator: " · ")
        if connectable && (peripheral.identifier == savedID || n.lowercased().contains("boom") || n.lowercased().contains("ultimate ears") || logitech || hints.contains(where: { uuids.contains($0) })) { addCandidate(peripheral) }
    }
    func disconnect() {
        guard !writing else { return }
        stopScan(); finish("Đã xóa lựa chọn BLE."); wakeUntil = nil
        UserDefaults.standard.removeObject(forKey: savedPeripheralKey)
        UserDefaults.standard.removeObject(forKey: "verifiedBoomName")
        ready = false; battery = nil; name = "BOOM 3"; status = "Chưa chọn loa"; powerOffRequested = false
    }
    func connect(_ p: CBPeripheral) {
        guard !writing else { return }
        begin(p, task: .verify)
    }
    private func begin(_ p: CBPeripheral, task: Task, attempt: Int = 0) {
        guard central.state == .poweredOn, !writing else { note = bluetoothInfo; return }
        guard draining == nil, p.state != .disconnecting else { note = "Đang giải phóng BLE; hãy thử lại."; return }
        stopScan(); self.task = task; self.attempt = attempt
        target = p; submitted = false; writing = true
        if case .power(let on) = task { powerInFlight = on } else { powerInFlight = nil }
        power = nil; batteryChar = nil; pendingServices = []
        ownsConnection = p.state != .connected
        p.delegate = self
        status = "Đang kết nối BLE"; note = "Đang xác minh dịch vụ 61FE…"
        trace("Connect \(p.identifier.uuidString.suffix(6)) attempt=\(attempt)")
        let token = UUID(); operationToken = token
        if p.state == .connected { p.discoverServices(nil) }
        else { central.connect(p, options: nil) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 22) { [weak self] in
            guard let self = self, self.operationToken == token, self.writing else { return }
            if self.submitted, case .power(let on) = self.task { self.recordPower(on) }
            self.finish(self.submitted ? "Đã gửi lệnh; chưa xác nhận nguồn." : "Hết thời gian BLE. Thử lại khi loa ở gần.")
        }
    }
    private func finish(_ message: String) {
        operationToken = UUID(); let p = target; let close = ownsConnection
        target = nil; ownsConnection = false; submitted = false; writing = false; powerInFlight = nil
        power = nil; batteryChar = nil; pendingServices = []
        ready = central.state == .poweredOn && savedID != nil
        status = ready ? "BLE đã xác minh" : "Chưa chọn loa"
        note = message; trace(message)
        if let p = p, close, p.state != .disconnected {
            draining = p.identifier; central.cancelPeripheralConnection(p)
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
                if self?.draining == p.identifier { self?.draining = nil }
            }
        }
    }
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard target === peripheral else { return }
        peripheral.discoverServices(nil)
    }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard target === peripheral else { return }
        let oldTask = task; let retry = attempt == 0 && !submitted
        finish("Kết nối thất bại: \(error?.localizedDescription ?? "không rõ")")
        if retry {
            let token = operationToken
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
                guard let self = self, self.operationToken == token, !self.writing else { return }
                self.begin(peripheral, task: oldTask, attempt: 1)
            }
        }
    }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if draining == peripheral.identifier { draining = nil; return }
        guard target === peripheral else { return }
        if submitted, case .power(let on) = task { recordPower(on) }
        finish(submitted ? "BLE ngắt sau khi gửi lệnh; kiểm tra nguồn thực tế." : "BLE đã ngắt: \(error?.localizedDescription ?? "không rõ")")
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard target === peripheral else { return }
        guard error == nil, let services = peripheral.services, !services.isEmpty else { finish("Không tìm thấy dịch vụ BLE."); return }
        trace("Services: " + services.map { $0.uuid.uuidString }.joined(separator: ", "))
        pendingServices = Set(services.map { $0.uuid })
        for service in services { peripheral.discoverCharacteristics(nil, for: service) }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard target === peripheral else { return }
        if error == nil {
            for c in service.characteristics ?? [] {
                trace("GATT \(c.uuid.uuidString)/\(c.properties.rawValue)")
                if c.uuid == powerUUID && (c.properties.contains(.write) || c.properties.contains(.writeWithoutResponse)) { power = c }
                if c.uuid == batteryUUID && c.properties.contains(.read) { batteryChar = c }
            }
        }
        pendingServices.remove(service.uuid)
        guard pendingServices.isEmpty else { return }
        let verified = power != nil
        if case .battery = task {
            guard verified || (savedID == peripheral.identifier && batteryChar != nil) else { finish("Không xác minh được loa UE."); return }
        } else if !verified { finish("Không có GATT nguồn UE."); return }
        if verified {
            if savedID != peripheral.identifier { battery = nil; lastBattery = .distantPast; powerOffRequested = false }
            let same = savedID == peripheral.identifier
            UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: savedPeripheralKey)
            let cleanName = peripheral.name?.trimmingCharacters(in: .controlCharacters) ?? ""
            name = cleanName.isEmpty ? (same ? name : "BOOM 3") : cleanName
            UserDefaults.standard.set(name, forKey: "verifiedBoomName")
            ready = true
        }
        switch task {
        case .verify, .battery:
            guard let c = batteryChar else { finish("BLE đã xác minh nhưng không có đặc tính pin."); return }
            peripheral.readValue(for: c)
        case .power(let on):
            guard let c = power else { finish("Không có đặc tính nguồn."); return }
            let payload = Data([0, 0, 0, 0, 0, 0, on ? UInt8(1) : UInt8(2)])
            if c.properties.contains(.write) {
                submitted = true; peripheral.writeValue(payload, for: c, type: .withResponse)
            } else if peripheral.canSendWriteWithoutResponse {
                submitted = true; peripheral.writeValue(payload, for: c, type: .withoutResponse)
                let token = operationToken
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                    guard let self = self, self.operationToken == token else { return }
                    self.recordPower(on)
                    self.finish("Đã gửi lệnh không phản hồi; kiểm tra nguồn thực tế.")
                }
            } else { finish("BLE chưa sẵn sàng ghi.") }
        }
    }
    func refreshBattery() {
        guard !writing, central.state == .poweredOn else { return }
        guard let p = savedDevice() else { scan(); return }
        begin(p, task: .battery)
    }
    func pollBattery() {
        guard !writing, !scanning, draining == nil, !waking, !powerOffRequested, savedID != nil, Date().timeIntervalSince(lastBattery) >= 60, Date().timeIntervalSince(lastAutoAttempt) >= 60 else { return }
        lastAutoAttempt = Date(); refreshBattery()
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == batteryUUID else { return }
        if error == nil, let value = characteristic.value, value.count == 1, let v = value.first, v <= 100 {
            battery = Int(v); lastBattery = Date(); finish("Pin loa: \(v)% (BLE)")
        } else { finish("Đọc pin thất bại: \(error?.localizedDescription ?? "dữ liệu không hợp lệ")") }
    }
    func setPower(_ on: Bool) {
        guard powerReady else { note = "Đang xử lý lệnh nguồn."; return }
        guard central.state == .poweredOn, let p = savedDevice() else { note = "Chọn và xác minh loa BLE trước."; return }
        begin(p, task: .power(on))
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == powerUUID, submitted, case .power(let on) = task else { return }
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
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.95 : 1)
            .opacity(configuration.isPressed ? 0.78 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}
struct Home: View {
    @StateObject private var ble = BoomBLE()
    @AppStorage("speakerFinishID") private var finishID = "tropical"
    @AppStorage("speakerImagePercent") private var size = 125
    @AppStorage("autoBattery") private var autoBattery = true
    @AppStorage("batteryPercentInside") private var batteryInside = true
    @AppStorage("tapHaptic") private var haptic = true
    @AppStorage("hideSystemBars") private var hideBars = false
    @State private var originalArtwork: UIImage?
    @State private var originalID: String?
    @State private var artworkFailed = false
    @State private var artworkRetry = 0
    @State private var expanded = false
    @State private var route = ""
    @State private var outputVolume: Float = 0
    @State private var sheet: Panel?
    @Environment(\.scenePhase) private var scenePhase
    private let poll = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
    private enum Panel: String, Identifiable { case settings, appearance, devices, size; var id: String { rawValue } }
    private var finish: SpeakerFinish { SpeakerFinish.resolve(finishID) }
    private var tint: Color { finish.tint }
    private var dimmed: Bool { ble.powerOffRequested || (!ble.waking && route.isEmpty) }
    private var sizes: [Int] { [100,125,135,150,170] }
    private func tap() { if haptic { UIImpactFeedbackGenerator(style: .light).impactOccurred() } }
    private func power(_ on: Bool) {
        tap()
        if !ble.hasSelection { sheet = .devices; ble.scan(); return }
        ble.setPower(on)
    }
    private func updateRoute() {
        let session = AVAudioSession.sharedInstance()
        route = session.currentRoute.outputs.filter { $0.portType == .bluetoothA2DP || $0.portType == .bluetoothLE || $0.portType == .bluetoothHFP }.map(\.portName).joined(separator: ", ")
        outputVolume = session.outputVolume
    }
    private var background: some View {
        GeometryReader { geo in
            ZStack {
                Color(red: 0.065, green: 0.067, blue: 0.083)
                LinearGradient(colors: [tint.opacity(0.62), .black.opacity(0.25)], startPoint: .topLeading, endPoint: .bottomTrailing)
                Image("speaker-" + finish.id + "-backdrop").resizable().scaledToFill()
                    .frame(width: geo.size.width, height: geo.size.height).clipped().opacity(0.35)
                LinearGradient(colors: [.black.opacity(0.24), .black.opacity(0.14)], startPoint: .topLeading, endPoint: .bottomTrailing)
            }.saturation(dimmed ? 0.15 : 1).clipped()
        }.ignoresSafeArea().allowsHitTesting(false)
    }
    private func card<V: View>(@ViewBuilder _ body: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 10, content: body)
            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(.white.opacity(0.09)))
    }
    private var battery: some View {
        Button { tap(); ble.refreshBattery() } label: {
            HStack(spacing: 4) {
                if batteryInside {
                    ZStack {
                        RoundedRectangle(cornerRadius: 4).strokeBorder(.white.opacity(0.8), lineWidth: 1)
                        GeometryReader { g in RoundedRectangle(cornerRadius: 3).fill(tint.opacity(0.65)).frame(width: g.size.width * CGFloat(ble.battery ?? 0) / 100) }.padding(2)
                        Text(ble.battery.map { "\($0)%" } ?? "—").font(.system(size: 10, weight: .bold, design: .monospaced))
                    }.frame(width: 37, height: 19)
                    Capsule().fill(.white.opacity(0.7)).frame(width: 3, height: 9)
                } else { Image(systemName: "battery.75"); Text(ble.battery.map { "\($0)%" } ?? "—").font(.caption.monospacedDigit()) }
            }.frame(minWidth: 44, minHeight: 44)
        }.buttonStyle(PressFeedback()).accessibilityLabel("Đọc lại pin").disabled(ble.writing)
    }
    private var header: some View {
        HStack {
            Button { tap(); sheet = .settings } label: { Image(systemName: "gearshape.fill").font(.system(size: 17)).frame(width: 44, height: 44) }.buttonStyle(PressFeedback()).accessibilityLabel("Cài đặt")
            Spacer()
            Text(ble.status).font(.caption2.weight(.medium)).lineLimit(2).multilineTextAlignment(.center)
            Spacer()
            battery
        }
    }
    private var speaker: some View {
        Group {
            if originalID == finish.id, let image = originalArtwork {
                Image(uiImage: image).resizable().scaledToFit()
            } else {
                Image("speaker-" + finish.id).resizable().scaledToFit()
            }
        }
            .frame(maxWidth: CGFloat(size) * 2.0, maxHeight: expanded ? 330 : 270)
            .saturation(dimmed ? 0.2 : 1).opacity(dimmed ? 0.55 : 1)
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
            .gesture(LongPressGesture(minimumDuration: 1, maximumDistance: 12).exclusively(before: TapGesture()).onEnded { result in
                switch result { case .first: power(false); case .second: if !ble.waking { power(true) } }
            })
            .accessibilityLabel("Loa, chạm bật, giữ một giây tắt")
            .accessibilityAction(named: Text("Bật loa")) { power(true) }
            .accessibilityAction(named: Text("Tắt loa")) { power(false) }
    }
    private var powerButton: some View {
        Button { power(ble.powerOffRequested || route.isEmpty) } label: {
            ZStack {
                Circle().fill(.white.opacity(0.10)).frame(width: 48, height: 48)
                if ble.waking { ProgressView().tint(tint) }
                else { Image(systemName: "power").font(.system(size: 23, weight: .medium)).foregroundStyle(tint) }
            }
        }.buttonStyle(PressFeedback()).disabled(!ble.powerReady && ble.hasSelection).accessibilityLabel("Nguồn loa")
    }
    private var audioPanel: some View {
        card {
            HStack { Text("Âm lượng điện thoại").font(.subheadline.weight(.semibold)); Spacer(); Text("\(Int((outputVolume * 100).rounded()))%").font(.title3.monospacedDigit()) }
            SystemVolume().frame(height: 52)
            HStack {
                Text(route.isEmpty ? "Chọn đầu ra Bluetooth" : route).font(.caption).foregroundStyle(.secondary)
                Spacer(); RoutePicker().frame(width: 44, height: 44)
            }
        }
    }
    private var dashboard: some View {
        VStack(spacing: 10) {
            header
            if expanded { Spacer(minLength: 0) }
            speaker
            HStack {
                if expanded { Color.clear.frame(width: 48, height: 48) }
                Text(ble.name).font(.system(size: 23, weight: .bold)).frame(maxWidth: .infinity)
                if expanded { powerButton }
            }
            if !expanded {
                Button { sheet = .appearance } label: { Text(finish.name + " · Đổi màu").font(.caption.weight(.semibold)) }.buttonStyle(PressFeedback())
                HStack {
                    Button { sheet = .devices; ble.scan() } label: { Text("Chọn loa").frame(maxWidth: .infinity).padding(13).background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 14)) }.buttonStyle(PressFeedback())
                    powerButton
                }
            }
            if expanded { Spacer(minLength: 0) }
            audioPanel
            Text(ble.note).font(.caption).foregroundStyle(.secondary).lineLimit(3).frame(maxWidth: .infinity, alignment: .center)
            if !expanded { Text("0.2.5 • BOOM Control").font(.caption2).foregroundStyle(.secondary) }
        }.padding(.horizontal, 16).padding(.vertical, 8).frame(maxWidth: 510).frame(maxWidth: .infinity)
    }
    private func section(_ title: String) -> some View { Text(title.uppercased()).font(.caption.weight(.semibold)).tracking(1).foregroundStyle(tint).frame(maxWidth: .infinity, alignment: .leading) }
    private func action(_ title: String, detail: String = "", run: @escaping () -> Void) -> some View {
        Button { tap(); run() } label: {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.subheadline.weight(.semibold))
                    if !detail.isEmpty { Text(detail).font(.caption).foregroundStyle(.secondary) }
                }
                Spacer(); Image(systemName: "chevron.right").font(.caption.weight(.medium)).foregroundStyle(.secondary)
            }.padding(12).frame(minHeight: 52).background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14))
        }.buttonStyle(PressFeedback())
    }
    private func open(_ url: String) { if let u = URL(string: url) { UIApplication.shared.open(u) } }
    private var settingsContent: some View {
        VStack(spacing: 12) {
            section("Kết nối")
            card { action("Chọn loa", detail: ble.hasSelection ? ble.name : "Chưa chọn") { sheet = .devices; ble.scan() } }
            section("Giao diện loa")
            card {
                action("Mẫu loa", detail: finish.name) { sheet = .appearance }
                action("Kích thước hình loa", detail: "\(size)%") { sheet = .size }
                if artworkFailed {
                    action("Tải lại ảnh gốc", detail: "Đang dùng ảnh dự phòng") { artworkRetry += 1 }
                } else if originalID == finish.id, let image = originalArtwork, let cg = image.cgImage {
                    Text("PNG gốc: \(cg.width) × \(cg.height) px").font(.caption).foregroundStyle(.secondary)
                }
                Toggle("Full màn hoàn toàn", isOn: $hideBars)
                Toggle("% pin trong biểu tượng", isOn: $batteryInside)
                Toggle("Rung khi ấn", isOn: $haptic)
            }
            section("Điều khiển loa")
            card {
                Toggle("Tự cập nhật pin", isOn: $autoBattery)
                action("Đọc pin") { ble.refreshBattery() }
                Text("Nguồn và pin qua BLE. Âm lượng đầu ra iOS qua điều khiển hệ thống.").font(.caption).foregroundStyle(.secondary)
            }
            section("Giới thiệu")
            card {
                Text("BOOM Control • 0.2.5").font(.headline)
                Text("Phát triển bởi Nguyễn Trí Sang · trisanghy").font(.caption)
                action("Website", detail: "trisanghy.github.io") { open("https://trisanghy.github.io/") }
                action("GitHub") { open("https://github.com/trisanghy/ue-boom-control") }
                action("Đóng góp / Pull request") { open("https://github.com/trisanghy/ue-boom-control/pulls") }
                ShareLink(item: URL(string: "https://github.com/trisanghy/ue-boom-control")!) { Label("Chia sẻ ứng dụng", systemImage: "square.and.arrow.up") }.padding(12)
            }
        }.padding(16)
    }
    private var deviceContent: some View {
        VStack(spacing: 10) {
            Text(ble.bluetoothInfo).font(.caption).foregroundStyle(.secondary)
            if ble.scanning { ProgressView("Đang tìm loa…") }
            ForEach(ble.devices, id: \.identifier) { p in
                action(p.name ?? "Ứng viên UE", detail: ble.details[p.identifier] ?? "BLE đã lưu / kết nối") { ble.connect(p); sheet = nil }
            }
            Toggle("Hiện tất cả BLE", isOn: $ble.showAllDevices).padding(12)
            if ble.showAllDevices {
                ForEach(ble.nearby.filter { p in !ble.devices.contains(where: { $0.identifier == p.identifier }) }, id: \.identifier) { p in
                    action(p.name ?? "Thiết bị không tên", detail: ble.details[p.identifier] ?? "") { ble.connect(p); sheet = nil }
                }
            }
            action("Quét lại") { ble.scan() }
            if ble.hasSelection { action("Xóa loa đã lưu") { ble.disconnect(); sheet = nil } }
            Text(ble.note).font(.caption).foregroundStyle(.secondary)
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
                    Text(panel == .settings ? "Cài đặt" : panel == .appearance ? "20 giao diện loa" : panel == .devices ? "Chọn loa" : "Kích thước hình loa").font(.headline)
                    Spacer()
                    Button("Xong") { if panel == .devices { ble.stopScan() }; sheet = nil }.padding(12).buttonStyle(PressFeedback())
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
            if expanded { dashboard.transition(.opacity.combined(with: .offset(y: 8))) }
            else { ScrollView { dashboard }.transition(.opacity.combined(with: .offset(y: -8))) }
        }
        .foregroundStyle(.white).preferredColorScheme(.dark).tint(tint)
        .statusBarHidden(expanded && hideBars)
        .persistentSystemOverlays(expanded && hideBars ? .hidden : .automatic)
        .simultaneousGesture(DragGesture(minimumDistance: 30).onEnded { value in
            let dy = value.translation.height, dx = value.translation.width
            guard abs(dy) > abs(dx) * 1.5, expanded ? dy < -130 : dy > 65 else { return }
            tap(); withAnimation(.easeInOut(duration: 0.25)) { expanded.toggle() }
        })
        .sheet(isPresented: Binding(get: { sheet != nil }, set: { if !$0 { sheet = nil } }), onDismiss: { ble.stopScan() }) { if let panel = sheet { popup(panel) } }
        .onAppear {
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
                guard id == finish.id, let image = UIImage(data: data) else { return }
                originalArtwork = image; originalID = id
            } catch {
                guard !Task.isCancelled, id == finish.id else { return }
                artworkFailed = true
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in updateRoute() }
        .onReceive(poll) { _ in if scenePhase == .active { updateRoute(); ble.tick(); if autoBattery && sheet == nil { ble.pollBattery() } } }
        .onChange(of: scenePhase) { phase in if phase != .active { ble.stopScan() } }
    }
}
@main struct BoomApp: App { var body: some Scene { WindowGroup { Home() } } }
