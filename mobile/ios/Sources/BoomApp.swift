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
    @Published var nearby: [CBPeripheral] = []
    @Published var bluetoothInfo = "Đang khởi tạo Bluetooth…"
    @Published var showAllDevices = false
    private var scanRequested = false
    private let savedPeripheralKey = "verifiedBoomPeripheralUUID"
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
    private func addCandidate(_ p: CBPeripheral) {
        if !devices.contains(where: { $0.identifier == p.identifier }) { devices.append(p) }
    }
    private func recoverKnownDevices() {
        for p in central.retrieveConnectedPeripherals(withServices: hints) { addCandidate(p) }
        if let value = UserDefaults.standard.string(forKey: savedPeripheralKey), let id = UUID(uuidString: value) {
            for p in central.retrievePeripherals(withIdentifiers: [id]) { addCandidate(p) }
        }
    }
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: bluetoothInfo = "Bluetooth đã bật"
        case .poweredOff: bluetoothInfo = "Bluetooth đang tắt"
        case .unauthorized: bluetoothInfo = "Chưa cấp quyền Bluetooth (kiểm tra cả LiveContainer)"
        case .unsupported: bluetoothInfo = "Thiết bị không hỗ trợ BLE"
        case .resetting: bluetoothInfo = "Bluetooth đang khởi động lại"
        case .unknown: bluetoothInfo = "Đang khởi tạo Bluetooth"
        @unknown default: bluetoothInfo = "Trạng thái Bluetooth chưa xác định"
        }
        switch CBManager.authorization {
        case .allowedAlways: bluetoothInfo += " • Đã cấp quyền"
        case .denied: bluetoothInfo += " • Bị từ chối"
        case .restricted: bluetoothInfo += " • Bị giới hạn"
        case .notDetermined: bluetoothInfo += " • Chưa xác định quyền"
        @unknown default: break
        }
        if central.state != .poweredOn {
            clear()
            target = nil
            scanning = false
            scanToken = UUID()
            status = central.state == .unauthorized ? "Chưa cấp quyền Bluetooth" : "Bluetooth chưa sẵn sàng"
        } else {
            if target == nil { status = "Chưa kết nối" }
            if scanRequested { scan() }
        }
    }
    func scan() {
        scanRequested = true
        guard central.state == .poweredOn else {
            note = bluetoothInfo + ". Kiểm tra Cài đặt > Quyền riêng tư & Bảo mật > Bluetooth."
            return
        }
        scanRequested = false
        central.stopScan()
        devices = []; nearby = []
        recoverKnownDevices()
        scanning = true
        note = "Đang tìm loa đã kết nối và thiết bị BLE ở gần…"
        let token = UUID(); scanToken = token
        central.scanForPeripherals(withServices: nil, options: nil)
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            guard let self = self, self.scanToken == token else { return }
            self.central.stopScan(); self.scanning = false
            self.recoverKnownDevices()
            if self.devices.isEmpty {
                self.note = self.nearby.isEmpty ? "Không nhận được quảng bá BLE. Kiểm tra quyền LiveContainer hoặc thử IPA cài trực tiếp." : "Có thiết bị BLE nhưng chưa nhận diện được BOOM. Bật Hiện tất cả BLE để kiểm tra thủ công."
            } else { self.note = "Tìm thấy thiết bị ứng viên. Chọn loa để xác minh dịch vụ." }
        }
    }
    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let n = (advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name ?? "").lowercased()
        let advertised = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let overflow = advertisementData[CBAdvertisementDataOverflowServiceUUIDsKey] as? [CBUUID] ?? []
        let serviceData = advertisementData[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data] ?? [:]
        let uuids = advertised + overflow + Array(serviceData.keys)
        if !nearby.contains(where: { $0.identifier == peripheral.identifier }) { nearby.append(peripheral) }
        if n.contains("boom") || n.contains("ultimate ears") || hints.contains(where: { uuids.contains($0) }) { addCandidate(peripheral) }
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
        guard central.state == .poweredOn else { note = bluetoothInfo; return }
        if target === p && ready { return }
        disconnect()
        central.stopScan(); scanning = false; scanRequested = false; scanToken = UUID()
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
            UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: savedPeripheralKey)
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
    let finish: SpeakerFinish
    var body: some View {
        ZStack {
            Circle().fill(finish.tint.opacity(0.32)).frame(width: 220).blur(radius: 38)
            Image("speaker-" + finish.id).resizable().scaledToFit()
                .frame(maxWidth: 215, maxHeight: 235)
                .shadow(color: .black.opacity(0.42), radius: 18, x: 0, y: 12)
        }.frame(maxWidth: .infinity).frame(height: 255).accessibilityHidden(true)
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
    private var finish: SpeakerFinish { SpeakerFinish.resolve(finishID) }
    private var tint: Color { finish.tint }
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
                        Button { appearance = true } label: { SpeakerArt(finish: finish) }.buttonStyle(.plain).accessibilityLabel("Đổi hình loa")
                        Text(ble.name).font(.system(size: 30, weight: .bold, design: .rounded)).frame(maxWidth: .infinity)
                        Button { appearance = true } label: { Label(finish.name, systemImage: "paintpalette").font(.subheadline.weight(.medium)).foregroundStyle(.white.opacity(0.85)).frame(maxWidth: .infinity) }.buttonStyle(.plain)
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
                    Text("0.2.1  •  Bản thử nghiệm độc lập").font(.caption2).foregroundStyle(.white.opacity(0.4))
                }.padding(20).frame(maxWidth: 510).frame(maxWidth: .infinity)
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
                        Button(p.name ?? "Thiết bị BOOM (\(p.identifier.uuidString.suffix(4)))") { ble.connect(p); showDevices = false }
                    }
                    if ble.showAllDevices {
                        Section("BLE khác — chọn đúng loa để xác minh") {
                            ForEach(ble.nearby.filter { p in !ble.devices.contains(where: { $0.identifier == p.identifier }) }, id: \.identifier) { p in
                                Button(p.name ?? "Không tên (\(p.identifier.uuidString.suffix(4)))") { ble.connect(p); showDevices = false }
                            }
                        }
                    }
                    Button("Quét lại") { ble.scan() }
                    if ble.ready { Button("Ngắt kết nối", role: .destructive) { ble.disconnect(); showDevices = false } }
                }.navigationTitle("Chọn loa").toolbar { ToolbarItem(placement: .cancellationAction) { Button("Đóng") { showDevices = false } } }
            }.presentationDetents([.medium, .large])
        }
        .sheet(isPresented: $settings) {
            NavigationStack {
                Form {
                    Section("Giao diện loa") {
                        Button { settings = false; DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { appearance = true } } label: { HStack { Text("Chọn 1 trong 20 mẫu loa"); Spacer(); Text(finish.name).foregroundStyle(.secondary) } }
                    }
                    Section("Nguồn BLE nâng cao") {
                        TextField("MAC Bluetooth thiết bị chủ", text: $host).textInputAutocapitalization(.characters).autocorrectionDisabled()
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
            Button("Bật loa") { ble.setPower(true, host: host) }
            Button("Tắt loa", role: .destructive) { ble.setPower(false, host: host) }
            Button("Hủy", role: .cancel) {}
        }
    }
}
@main struct BoomApp: App { var body: some Scene { WindowGroup { Home() } } }
