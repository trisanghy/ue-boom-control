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
    @Published var logs: [String] = []
    @Published var details: [UUID: String] = [:]
    private enum Task { case verify, battery, power(Bool, [UInt8]) }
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
    private func stopScan() {
        central.stopScan(); scanToken = UUID(); scanning = false
    }
    func scan() {
        scanRequested = true
        guard central.state == .poweredOn else { note = bluetoothInfo; return }
        guard !writing else { note = "Đang xử lý BLE."; return }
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
        if peripheral.identifier == savedID || n.lowercased().contains("boom") || n.lowercased().contains("ultimate ears") || logitech || hints.contains(where: { uuids.contains($0) }) { addCandidate(peripheral) }
    }
    func disconnect() {
        stopScan(); finish("Đã xóa lựa chọn BLE.")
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
            self.finish(self.submitted ? "Đã gửi lệnh; chưa xác nhận nguồn." : "Hết thời gian BLE. Thử lại khi loa ở gần.")
        }
    }
    private func finish(_ message: String) {
        operationToken = UUID(); let p = target; let close = ownsConnection
        target = nil; ownsConnection = false; submitted = false; writing = false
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
        case .power(let on, let mac):
            guard let c = power else { finish("Không có đặc tính nguồn."); return }
            let payload = Data(mac + [on ? UInt8(1) : UInt8(2)])
            if c.properties.contains(.write) {
                submitted = true; peripheral.writeValue(payload, for: c, type: .withResponse)
            } else if peripheral.canSendWriteWithoutResponse {
                submitted = true; peripheral.writeValue(payload, for: c, type: .withoutResponse)
                let token = operationToken
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { [weak self] in
                    guard let self = self, self.operationToken == token else { return }
                    self.powerOffRequested = !on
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
        guard !writing, !scanning, !powerOffRequested, savedID != nil, Date().timeIntervalSince(lastBattery) >= 60, Date().timeIntervalSince(lastAutoAttempt) >= 60 else { return }
        lastAutoAttempt = Date(); refreshBattery()
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == batteryUUID else { return }
        if error == nil, let value = characteristic.value, value.count == 1, let v = value.first, v <= 100 {
            battery = Int(v); lastBattery = Date(); finish("Pin loa: \(v)% (BLE)")
        } else { finish("Đọc pin thất bại: \(error?.localizedDescription ?? "dữ liệu không hợp lệ")") }
    }
    static func macBytes(_ value: String) -> [UInt8]? {
        let s = value.replacingOccurrences(of: ":", with: "").replacingOccurrences(of: "-", with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard s.count == 12, s.utf8.count == 12 else { return nil }
        var result: [UInt8] = []
        var i = s.startIndex
        for _ in 0..<6 {
            let j = s.index(i, offsetBy: 2)
            guard let byte = UInt8(s[i..<j], radix: 16) else { return nil }
            result.append(byte); i = j
        }
        guard result != [0,0,0,0,0,0], result != [2,0,0,0,0,0], result != [255,255,255,255,255,255] else { return nil }
        return result
    }
    func setPower(_ on: Bool, host: String) {
        guard !writing else { return }
        guard let mac = Self.macBytes(host) else { note = "Cần MAC Bluetooth của host đã ghép đôi. Mở Cài đặt."; return }
        guard central.state == .poweredOn, let p = savedDevice() else { note = "Chọn và xác minh loa BLE trước."; return }
        begin(p, task: .power(on, mac))
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == powerUUID, submitted, case .power(let on, _) = task else { return }
        if error == nil { powerOffRequested = !on; finish("Đã gửi lệnh \(on ? "bật" : "tắt"); kiểm tra nguồn thực tế.") }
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

struct SpeakerArt: View {
    let finish: SpeakerFinish
    let large: Bool
    let dimmed: Bool
    var body: some View {
        ZStack {
            Circle().fill(finish.tint.opacity(0.32)).frame(width: 220).blur(radius: 38)
            Image("speaker-" + finish.id).resizable().scaledToFit()
                .frame(maxWidth: large ? 260 : 200, maxHeight: large ? 260 : 180)
                .opacity(dimmed ? 0.42 : 1)
                .shadow(color: .black.opacity(0.42), radius: 18, x: 0, y: 12)
        }.frame(maxWidth: .infinity).frame(height: large ? 280 : 190).background(LinearGradient(colors: [finish.tint.opacity(0.18), .clear], startPoint: .top, endPoint: .bottom), in: RoundedRectangle(cornerRadius: 18)).accessibilityHidden(true)
    }
}

struct Home: View {
    @StateObject private var ble = BoomBLE()
    @AppStorage("hostMAC") private var host = ""
    @AppStorage("speakerFinishID") private var finishID = "tropical"
    @State private var showDevices = false
    @State private var settings = false
    @State private var appearance = false
    @State private var showPower = false
    @State private var route = ""
    @State private var outputVolume: Float = 0
    @State private var showDiagnostics = false
    @State private var pulsing = false
    @AppStorage("largeSpeaker") private var largeSpeaker = true
    @AppStorage("autoBattery") private var autoBattery = true
    @Environment(\.scenePhase) private var scenePhase
    private let poll = Timer.publish(every: 15, on: .main, in: .common).autoconnect()
    private var finish: SpeakerFinish { SpeakerFinish.resolve(finishID) }
    private var tint: Color {
        let f = finish.fabric
        let mix: (UInt32) -> Double = { 0.56 + 0.44 * Double($0 & 255) / 255 }
        return Color(red: mix(f >> 16), green: mix(f >> 8), blue: mix(f))
    }
    private var surface: Color {
        let f = finish.fabric
        return Color(red: 0.94 * 23 / 255 + 0.06 * Double((f >> 16) & 255) / 255,
                     green: 0.94 * 25 / 255 + 0.06 * Double((f >> 8) & 255) / 255,
                     blue: 0.94 * 35 / 255 + 0.06 * Double(f & 255) / 255)
    }
    private func card<V: View>(@ViewBuilder _ contents: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 9) { contents() }.padding(15).frame(maxWidth: .infinity, alignment: .leading)
            .background(surface, in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(tint.opacity(0.12)))
    }
    private func updateRoute() {
        route = AVAudioSession.sharedInstance().currentRoute.outputs.map { $0.portName }.joined(separator: ", ")
        outputVolume = AVAudioSession.sharedInstance().outputVolume
    }
    private func powerAction(_ on: Bool) {
        if !ble.hasSelection { showDevices = true; ble.scan(); return }
        if BoomBLE.macBytes(host) == nil { settings = true; return }
        ble.setPower(on, host: host)
    }
    var body: some View {
        ZStack {
            LinearGradient(colors: [tint.opacity(0.36), Color(red: 0.04, green: 0.07, blue: 0.09), .black], startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea()
            ScrollView {
                VStack(spacing: 10) {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("BOOM").font(.system(size: 27, weight: .bold)).tracking(-1)
                            Text("CONTROL").font(.system(size: 9, weight: .bold)).tracking(2.1).foregroundStyle(tint)
                        }
                        Spacer()
                        Button { settings = true } label: { Image(systemName: "gearshape").font(.system(size: 20)).frame(width: 44, height: 44).background(.white.opacity(0.09), in: Circle()) }.accessibilityLabel("Cài đặt")
                    }
                    card {
                        HStack {
                            Label(ble.status, systemImage: ble.ready ? "checkmark.circle.fill" : "antenna.radiowaves.left.and.right").font(.caption.weight(.semibold)).foregroundStyle(ble.ready ? tint : .white.opacity(0.7))
                            Spacer()
                            Button { ble.refreshBattery() } label: { Label(ble.battery.map { "\($0)%" } ?? "—", systemImage: "battery.75").font(.subheadline.monospacedDigit()) }.accessibilityLabel("Đọc lại pin")
                        }
                        Text(ble.name).font(.system(size: 22, weight: .bold)).frame(maxWidth: .infinity)
                        Button {
                            withAnimation(.spring(response: 0.22, dampingFraction: 0.55)) { pulsing = true }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { withAnimation(.spring()) { pulsing = false } }
                            showPower = true
                        } label: { SpeakerArt(finish: finish, large: largeSpeaker, dimmed: ble.powerOffRequested).scaleEffect(pulsing ? 0.96 : 1) }.buttonStyle(.plain).accessibilityLabel("Chạm thân loa để điều khiển nguồn").disabled(ble.writing)
                        Text("Chạm loa để điều khiển").font(.caption2).foregroundStyle(.secondary).frame(maxWidth: .infinity)
                        Button { appearance = true } label: { Text(finish.name + " · Đổi màu").font(.system(size: 12, weight: .semibold)).foregroundStyle(.white.opacity(0.85)).frame(maxWidth: .infinity) }.buttonStyle(.plain)
                        HStack(spacing: 8) {
                            Button { powerAction(true) } label: { Text("Bật loa").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity).padding(.vertical, 14).background(tint, in: RoundedRectangle(cornerRadius: 17)).foregroundStyle(.black) }.disabled(ble.writing)
                            Button { powerAction(false) } label: { Text("Tắt loa").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity).padding(.vertical, 14).background(.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 17)) }.disabled(ble.writing)
                            Button { showDevices = true; ble.scan() } label: { Text("Chọn loa").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity).padding(.vertical, 14).background(.white.opacity(0.12), in: RoundedRectangle(cornerRadius: 17)) }
                        }.buttonStyle(.plain)
                    }
                    card {
                        HStack { Text("Âm lượng điện thoại").font(.system(size: 15, weight: .semibold)); Spacer(); Text("\(Int((outputVolume * 100).rounded()))%").font(.title2.monospacedDigit()).foregroundStyle(tint) }
                        HStack { Text(route.isEmpty ? "Đầu ra hệ thống" : route).font(.caption).foregroundStyle(.secondary); Spacer(); RoutePicker().frame(width: 34, height: 34) }
                        SystemVolume().frame(height: 42)
                        Text("Âm lượng đầu ra iOS, không phải âm lượng firmware trực tiếp.").font(.caption).foregroundStyle(.secondary)
                    }
                    card {
                        Text("Chức năng loa").font(.headline)
                        HStack {
                            Button { if ble.hasSelection { ble.refreshBattery() } else { showDevices = true; ble.scan() } } label: { Label("Đọc % pin", systemImage: "battery.75").frame(maxWidth: .infinity).padding(12).background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 14)) }.disabled(ble.writing)
                            Button { showDiagnostics = true } label: { Label("Chẩn đoán", systemImage: "waveform.path.ecg").frame(maxWidth: .infinity).padding(12).background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 14)) }
                        }.font(.subheadline).buttonStyle(.plain)
                        Text("Loa đọc pin, âm báo và âm lượng trực tiếp cần Classic RFCOMM; iOS chưa hỗ trợ qua API công khai.").font(.caption).foregroundStyle(.secondary)
                    }
                    Text(ble.note).font(.footnote).foregroundStyle(.white.opacity(0.68)).frame(maxWidth: .infinity, alignment: .leading)
                    Text("0.2.3  •  BOOM Control").font(.caption2).foregroundStyle(.white.opacity(0.4))
                }.padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 24).frame(maxWidth: 510).frame(maxWidth: .infinity)
            }
        }.preferredColorScheme(.dark)
        .tint(.white)
        .onAppear {
            updateRoute()
            #if targetEnvironment(simulator)
            if ProcessInfo.processInfo.arguments.contains("--capture-settings") { settings = true }
            if ProcessInfo.processInfo.arguments.contains("--capture-appearance") { appearance = true }
            #endif
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in updateRoute() }
        .onReceive(poll) { _ in if scenePhase == .active { updateRoute(); if autoBattery { ble.pollBattery() } } }
        .sheet(isPresented: $showDiagnostics) { NavigationStack { ScrollView { Text(ble.logs.joined(separator: "\n").isEmpty ? "Chưa có nhật ký." : ble.logs.joined(separator: "\n")).font(.caption.monospaced()).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading).padding() }.navigationTitle("Chẩn đoán BLE").toolbar { ToolbarItem(placement: .confirmationAction) { Button("Sao chép") { UIPasteboard.general.string = ble.logs.joined(separator: "\n") } }; ToolbarItem(placement: .cancellationAction) { Button("Đóng") { showDiagnostics = false } } } } }
        .sheet(isPresented: $showDevices) {
            NavigationStack {
                List {
                    Section("Chẩn đoán Bluetooth") {
                        Text(ble.bluetoothInfo).font(.footnote)
                        Text("Đầu ra âm thanh: " + (route.isEmpty ? "Chưa xác định" : route)).font(.footnote)
                        Text("BLE phát hiện: \(ble.nearby.count) • Ứng viên BOOM: \(ble.devices.count)").font(.footnote.monospacedDigit())
                        Text(ble.note).font(.footnote)
                        Toggle("Hiện tất cả BLE", isOn: $ble.showAllDevices)
                        if ble.scanning { HStack { ProgressView(); Text("Đang tìm loa…") } }
                    }
                    ForEach(ble.devices, id: \.identifier) { p in
                        Button { ble.connect(p); showDevices = false } label: { VStack(alignment: .leading) { Text(p.name ?? "Ứng viên UE (\(p.identifier.uuidString.suffix(4)))"); Text(ble.details[p.identifier] ?? "BLE đã lưu / kết nối").font(.caption2).foregroundStyle(.secondary) } }
                    }
                    if ble.showAllDevices {
                        Section("BLE khác — chọn đúng loa để xác minh") {
                            ForEach(ble.nearby.filter { p in !ble.devices.contains(where: { $0.identifier == p.identifier }) }, id: \.identifier) { p in
                                Button { ble.connect(p); showDevices = false } label: { VStack(alignment: .leading) { Text(p.name ?? "Không tên (\(p.identifier.uuidString.suffix(4)))"); Text(ble.details[p.identifier] ?? "").font(.caption2).foregroundStyle(.secondary) } }
                            }
                        }
                    }
                    Button("Quét lại") { ble.scan() }
                    if ble.hasSelection { Button("Xóa loa đã lưu", role: .destructive) { ble.disconnect(); showDevices = false } }
                }.navigationTitle("Chọn loa").toolbar { ToolbarItem(placement: .cancellationAction) { Button("Đóng") { showDevices = false } } }
            }.presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $settings) {
            NavigationStack {
                Form {
                    Section("Giao diện loa") {
                        Toggle("Hình loa cỡ lớn", isOn: $largeSpeaker)
                        Toggle("Tự cập nhật pin BLE", isOn: $autoBattery)
                        Button { settings = false; DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { appearance = true } } label: { HStack { Text("Chọn 1 trong 20 mẫu loa"); Spacer(); Text(finish.name).foregroundStyle(.secondary) } }
                    }
                    Section("Nguồn BLE nâng cao") {
                        TextField("MAC Bluetooth thiết bị chủ", text: $host).textInputAutocapitalization(.characters).autocorrectionDisabled()
                        Button("Dán MAC đã xác minh") { if let v = UIPasteboard.general.string, BoomBLE.macBytes(v) != nil { host = v } }
                        Text("iOS không cung cấp MAC Bluetooth của máy qua API công khai. Chỉ nhập MAC đã xác minh của host từng ghép đôi. Không nhập MAC loa.").font(.footnote)
                    }
                    Section("Khả năng tương thích") { Text("Pin và nguồn qua BLE. RFCOMM SPP trực tiếp chưa được hỗ trợ trên iOS. Hãy ghép đôi âm thanh trong Cài đặt Bluetooth.").font(.footnote) }
                }.navigationTitle("Cài đặt").toolbar { ToolbarItem(placement: .confirmationAction) { Button("Xong") { settings = false } } }
            }
        }
        .sheet(isPresented: $appearance) {
            NavigationStack {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 105), spacing: 12)], spacing: 12) {
                        ForEach(SpeakerFinish.all) { item in
                            Button {
                                finishID = item.id
                            } label: {
                                VStack(spacing: 8) {
                                    Image("speaker-" + item.id + "-thumb").resizable().scaledToFit().frame(height: 102)
                                    Text(item.name).font(.caption.weight(.medium)).lineLimit(2).multilineTextAlignment(.center).frame(minHeight: 30)
                                }.frame(maxWidth: .infinity).padding(10)
                                    .background(item.tint.opacity(0.22), in: RoundedRectangle(cornerRadius: 18))
                                    .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(finishID == item.id ? .white : .white.opacity(0.09), lineWidth: finishID == item.id ? 2 : 1))
                                    .overlay(alignment: .topTrailing) { if finishID == item.id { Image(systemName: "checkmark.circle.fill").foregroundStyle(.white).padding(7) } }
                            }.buttonStyle(.plain).accessibilityAddTraits(finishID == item.id ? .isSelected : [])
                        }
                    }.padding(16)
                }.navigationTitle("20 giao diện loa").toolbar { ToolbarItem(placement: .confirmationAction) { Button("Xong") { appearance = false } } }
            }.preferredColorScheme(.dark)
        }
        .confirmationDialog("Chọn lệnh nguồn", isPresented: $showPower, titleVisibility: .visible) {
            Button("Bật loa") { powerAction(true) }
            Button("Tắt loa", role: .destructive) { powerAction(false) }
            Button("Hủy", role: .cancel) {}
        }
    }
}
@main struct BoomApp: App { var body: some Scene { WindowGroup { Home() } } }
