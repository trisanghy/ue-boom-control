import SwiftUI
import CoreBluetooth
import MediaPlayer
import AVFoundation

private let powerUUID = CBUUID(string: "C6D6DC0D-07F5-47EF-9B59-630622B01FD3")
private let batteryUUID = CBUUID(string: "2A19")
private let hints = [CBUUID(string: "61FE"), CBUUID(string: "FE9F")]

final class BoomBLE: NSObject, ObservableObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    @Published var devices: [CBPeripheral] = []
    @Published var name = "BOOM 3"
    @Published var status = "Chưa kết nối"
    @Published var battery: Int?
    @Published var ready = false
    @Published var scanning = false
    @Published var writing = false
    @Published var note = "Chọn loa để bắt đầu."
    private var central: CBCentralManager!
    private var target: CBPeripheral?
    private var power: CBCharacteristic?
    private var batteryChar: CBCharacteristic?
    private var pendingServices = Set<CBUUID>()
    private var scanToken = UUID()
    private var connectionToken = UUID()
    private var writeToken = UUID()
    private var pendingPowerOn = false
    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
    }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state != .poweredOn {
            clear()
            target = nil
            scanning = false
            scanToken = UUID()
            status = central.state == .unauthorized ? "Chưa cấp quyền Bluetooth" : "Bluetooth chưa sẵn sàng"
        } else if target == nil { status = "Chưa kết nối" }
    }
    func scan() {
        guard central.state == .poweredOn else { note = "Bật Bluetooth và cấp quyền trong Cài đặt."; return }
        central.stopScan()
        devices = []
        scanning = true
        let token = UUID(); scanToken = token
        central.scanForPeripherals(withServices: nil, options: nil)
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.central.stopScan(); self.scanning = false
            if self.devices.isEmpty { self.note = "Không thấy loa. Hãy bật loa rồi thử lại." }
        }
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let n = (advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name ?? "").lowercased()
        let uuids = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        guard n.contains("boom") || hints.contains(where: { uuids.contains($0) }) else { return }
        if !devices.contains(where: { $0.identifier == peripheral.identifier }) { devices.append(peripheral) }
    }
    private func clear() {
        ready = false; writing = false; battery = nil; power = nil; batteryChar = nil
        pendingServices = []; writeToken = UUID(); connectionToken = UUID()
    }
    func disconnect() {
        if let p = target { central.cancelPeripheralConnection(p) }
        target = nil; clear(); status = "Chưa kết nối"
    }
    func connect(_ p: CBPeripheral) {
        disconnect()
        central.stopScan(); scanning = false; scanToken = UUID()
        target = p; name = p.name ?? "BOOM 3"; status = "Đang xác minh…"; note = "Đang tìm đặc tính điều khiển."
        p.delegate = self
        central.connect(p)
        let token = connectionToken
        DispatchQueue.main.asyncAfter(deadline: .now() + 18) { [weak self] in
            guard let self = self, self.connectionToken == token, !self.ready else { return }
            self.disconnect(); self.note = "Hết thời gian xác minh. Hãy thử lại."
        }
    }
    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard target === peripheral else { return }
        peripheral.discoverServices(nil)
    }
    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard target === peripheral else { return }
        disconnect(); note = "Kết nối thất bại."
    }
    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard target === peripheral else { return }
        target = nil; clear(); status = "Mất kết nối BLE"; note = "Không suy ra loa đã tắt từ việc mất kết nối."
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard target === peripheral else { return }
        guard error == nil, let services = peripheral.services, !services.isEmpty else { disconnect(); note = "Không tìm thấy dịch vụ."; return }
        pendingServices = Set(services.map { $0.uuid })
        for service in services { peripheral.discoverCharacteristics(nil, for: service) }
    }
    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard target === peripheral else { return }
        if error == nil {
            for c in service.characteristics ?? [] {
                if c.uuid == powerUUID && c.properties.contains(.write) { power = c }
                if c.uuid == batteryUUID && c.properties.contains(.read) { batteryChar = c }
            }
        }
        pendingServices.remove(service.uuid)
        if pendingServices.isEmpty {
            guard power != nil else { disconnect(); note = "Thiết bị không có đặc tính nguồn BOOM đã xác minh."; return }
            ready = true; status = "BLE đã xác minh"; note = "Kết nối BLE không đồng nghĩa đầu ra âm thanh đã ghép đôi."
            refreshBattery()
        }
    }
    func refreshBattery() {
        guard ready, let p = target, let c = batteryChar, !writing else { return }
        p.readValue(for: c)
    }
    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == batteryUUID else { return }
        if error == nil, let value = characteristic.value, value.count == 1, let v = value.first, v <= 100 { battery = Int(v) }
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
        guard ready, !writing, let p = target, let c = power else { return }
        guard let mac = Self.macBytes(host) else { note = "Cần MAC Bluetooth của thiết bị chủ đã ghép đôi, không phải MAC loa."; return }
        writing = true; pendingPowerOn = on
        let token = UUID(); writeToken = token
        p.writeValue(Data(mac + [on ? 1 : 2]), for: c, type: .withResponse)
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in
            guard let self = self, self.writing, self.writeToken == token else { return }
            self.disconnect(); self.note = "Không nhận được xác nhận GATT. Không tự gửi lại."
        }
    }
    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard target === peripheral, characteristic.uuid == powerUUID, writing else { return }
        writing = false; writeToken = UUID()
        note = error == nil ? "Đã gửi lệnh " + (pendingPowerOn ? "bật" : "tắt") + "; chưa xác minh nguồn vật lý." : "Gửi lệnh nguồn thất bại."
    }
}

struct SystemVolume: UIViewRepresentable {
    func makeUIView(context: Context) -> MPVolumeView {
        let v = MPVolumeView(); v.showsRouteButton = false; v.tintColor = UIColor.white
        return v
    }
    func updateUIView(_ uiView: MPVolumeView, context: Context) {}
}

struct SpeakerArt: View {
    let tint: Color
    var body: some View {
        ZStack {
            Circle().fill(tint.opacity(0.16)).frame(width: 230).blur(radius: 12)
            Capsule().fill(LinearGradient(colors: [tint.opacity(0.7), tint, tint.opacity(0.6)], startPoint: .leading, endPoint: .trailing))
                .frame(width: 106, height: 196).overlay {
                    Canvas { ctx, size in
                        for y in stride(from: 3.0, to: size.height, by: 4) {
                            for x in stride(from: 3.0, to: size.width, by: 4) {
                                ctx.fill(Path(ellipseIn: CGRect(x: x, y: y, width: 1.4, height: 1.4)), with: .color(.black.opacity(0.22)))
                            }
                        }
                    }.clipShape(Capsule())
                }.shadow(color: .black.opacity(0.6), radius: 24, x: 8, y: 16)
            VStack(spacing: 20) {
                Image(systemName: "plus").font(.system(size: 39, weight: .black))
                Image(systemName: "minus").font(.system(size: 39, weight: .black))
            }.foregroundStyle(.white.opacity(0.9))
            VStack { Capsule().fill(.black.opacity(0.5)).frame(width: 62, height: 12); Spacer(); Capsule().fill(.black.opacity(0.4)).frame(width: 62, height: 12) }.frame(height: 196)
        }.frame(height: 238).accessibilityHidden(true)
    }
}

struct Home: View {
    @StateObject private var ble = BoomBLE()
    @AppStorage("hostMAC") private var host = ""
    @AppStorage("accentIndex") private var accentIndex = 0
    @State private var showDevices = false
    @State private var settings = false
    @State private var showPower = false
    @State private var route = ""
    private let colors: [Color] = [Color(red: 0.12, green: 0.72, blue: 0.66), .blue, .pink, .purple, .gray]
    private var tint: Color { colors[max(0, min(accentIndex, colors.count - 1))] }
    private func card<V: View>(@ViewBuilder _ contents: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 12) { contents() }.padding(18).frame(maxWidth: .infinity, alignment: .leading)
            .background(.white.opacity(0.075), in: RoundedRectangle(cornerRadius: 24))
            .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(.white.opacity(0.09)))
    }
    private func updateRoute() {
        route = AVAudioSession.sharedInstance().currentRoute.outputs.map { $0.portName }.joined(separator: ", ")
    }
    var body: some View {
        ZStack {
            LinearGradient(colors: [tint.opacity(0.36), Color(red: 0.04, green: 0.07, blue: 0.09), .black], startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea()
            ScrollView {
                VStack(spacing: 15) {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("BOOM").font(.system(size: 30, weight: .black, design: .rounded))
                            Text("CONTROL / MOBILE").font(.system(size: 10, weight: .bold)).tracking(2).foregroundStyle(.white.opacity(0.55))
                        }
                        Spacer()
                        Button { settings = true } label: { Image(systemName: "gearshape").font(.title2).frame(width: 48, height: 48).background(.white.opacity(0.09), in: Circle()) }.accessibilityLabel("Cài đặt")
                    }
                    card {
                        HStack {
                            Label(ble.status, systemImage: ble.ready ? "checkmark.circle.fill" : "antenna.radiowaves.left.and.right").font(.caption.weight(.semibold)).foregroundStyle(ble.ready ? tint : .white.opacity(0.7))
                            Spacer()
                            Button { ble.refreshBattery() } label: { Label(ble.battery.map { "\($0)%" } ?? "—", systemImage: "battery.75").font(.subheadline.monospacedDigit()) }.accessibilityLabel("Đọc lại pin")
                        }
                        SpeakerArt(tint: tint).frame(maxWidth: .infinity)
                        Text(ble.name).font(.system(size: 30, weight: .bold, design: .rounded)).frame(maxWidth: .infinity)
                        HStack(spacing: 12) {
                            Button { showPower = true } label: {
                                Label("Nguồn", systemImage: "power").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 15).background(tint, in: Capsule()).foregroundStyle(.black)
                            }.disabled(!ble.ready || ble.writing)
                            Button { showDevices = true; ble.scan() } label: {
                                Label("Chọn loa", systemImage: "dot.radiowaves.left.and.right").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 15).background(.white.opacity(0.12), in: Capsule())
                            }
                        }.buttonStyle(.plain)
                    }
                    card {
                        Text("Âm lượng điện thoại").font(.headline)
                        Text(route.isEmpty ? "Đầu ra hệ thống" : route).font(.caption).foregroundStyle(.secondary)
                        SystemVolume().frame(height: 42)
                        Text("Điều khiển âm lượng đầu ra đang phát, không phải lệnh RFCOMM trực tiếp.").font(.caption).foregroundStyle(.secondary)
                    }
                    Text(ble.note).font(.footnote).foregroundStyle(.white.opacity(0.68)).frame(maxWidth: .infinity, alignment: .leading)
                    Text("0.1.0  •  Bản thử nghiệm độc lập").font(.caption2).foregroundStyle(.white.opacity(0.4))
                }.padding(20).frame(maxWidth: 510).frame(maxWidth: .infinity)
            }
        }.preferredColorScheme(.dark)
        .onAppear {
            updateRoute()
            #if targetEnvironment(simulator)
            if ProcessInfo.processInfo.arguments.contains("--capture-settings") { settings = true }
            #endif
        }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in updateRoute() }
        .sheet(isPresented: $showDevices) {
            NavigationStack {
                List {
                    if ble.scanning { HStack { ProgressView(); Text("Đang tìm loa…") } }
                    ForEach(ble.devices, id: \.identifier) { p in
                        Button(p.name ?? "Thiết bị BOOM (\(p.identifier.uuidString.suffix(4)))") { ble.connect(p); showDevices = false }
                    }
                    Button("Quét lại") { ble.scan() }
                    if ble.ready { Button("Ngắt kết nối", role: .destructive) { ble.disconnect(); showDevices = false } }
                }.navigationTitle("Chọn loa").toolbar { ToolbarItem(placement: .cancellationAction) { Button("Đóng") { showDevices = false } } }
            }.presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $settings) {
            NavigationStack {
                Form {
                    Section("Màu giao diện") {
                        HStack { ForEach(colors.indices, id: \.self) { i in Button { accentIndex = i } label: { Circle().fill(colors[i]).frame(width: 38, height: 38).overlay { if i == accentIndex { Image(systemName: "checkmark").foregroundStyle(.white) } } }.buttonStyle(.plain).accessibilityLabel("Màu \(i+1)") } }
                    }
                    Section("Nguồn BLE nâng cao") {
                        TextField("MAC Bluetooth thiết bị chủ", text: $host).textInputAutocapitalization(.characters).autocorrectionDisabled()
                        Text("iOS không cung cấp MAC Bluetooth của máy qua API công khai. Chỉ nhập MAC đã xác minh của host từng ghép đôi. Không nhập MAC loa.").font(.footnote)
                    }
                    Section("Khả năng tương thích") { Text("Pin và nguồn qua BLE. RFCOMM SPP trực tiếp chưa được hỗ trợ trên iOS. Hãy ghép đôi âm thanh trong Cài đặt Bluetooth.").font(.footnote) }
                }.navigationTitle("Cài đặt").toolbar { ToolbarItem(placement: .confirmationAction) { Button("Xong") { settings = false } } }
            }
        }
        .confirmationDialog("Chọn lệnh nguồn", isPresented: $showPower, titleVisibility: .visible) {
            Button("Bật loa") { ble.setPower(true, host: host) }
            Button("Tắt loa", role: .destructive) { ble.setPower(false, host: host) }
            Button("Hủy", role: .cancel) {}
        }
    }
}
@main struct BoomApp: App { var body: some Scene { WindowGroup { Home() } } }
