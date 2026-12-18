import Foundation
// Lab Legacy SPP catalog, encoding only. Never send over a guessed BLE characteristic.
enum MobileLabProtocol {
    enum Command: UInt16, CaseIterable {
        case firmwareQuery = 0x0003, firmwareResult = 0x0004
        case languageQuery = 0x0160, languageResult = 0x0161, languageWrite = 0x0162
        case languageMaskQuery = 0x0196, languageMaskResult = 0x0197
        case soundQuery = 0x0163, soundResult = 0x0164, soundWrite = 0x0165
        case batteryAnnounce = 0x016b, soundTest = 0x016c
        case nameQuery = 0x016d, nameResult = 0x016e, nameWrite = 0x016f
        case chargingQuery = 0x0175, chargingResult = 0x0176
        case presetQuery = 0x0177, presetResult = 0x0178, presetWrite = 0x0179
        case serialQuery = 0x017c, serialResult = 0x017d
        case eqQuery = 0x0188, eqResult = 0x0189, eqWrite = 0x018a
        case volumeWrite = 0x018d, volumeQuery = 0x018e, volumeResult = 0x018f
        case volumeLegacyWrite = 0x0190, volumeLegacyQuery = 0x0191, volumeLegacyResult = 0x0192
        case standbyQuery = 0x01b7, standbyResult = 0x01b8, standbyWrite = 0x01b9
        case relativeVolume = 0x01bb, colorQuery = 0x01be, colorResult = 0x01bf
        case groupQuery = 0x0414, groupResult = 0x0415
        case magicEvent = 0x0440, magicQuery = 0x0444, magicResult = 0x0445
    }
    static func frame(_ command: Command, payload: [UInt8] = []) -> Data? {
        guard payload.count <= 253 else { return nil }
        return Data([UInt8(payload.count + 2), UInt8(command.rawValue >> 8), UInt8(truncatingIfNeeded: command.rawValue)] + payload)
    }
    static func ack(_ frame: Data, for command: Command) -> UInt8? {
        let b = Array(frame)
        guard b.count == 6, b[0] == 5, b[1] == 0, b[2] == 0,
              b[3] == UInt8(command.rawValue >> 8), b[4] == UInt8(truncatingIfNeeded: command.rawValue) else { return nil }
        return b[5]
    }
    static let languages = ["English", "Français", "Español", "Deutsch"]
    static func supportedLanguages(_ data: Data) -> [Int] {
        let b = Array(data)
        guard b.count == 2 else { return [] }
        let mask = Int(b[0])*256 + Int(b[1])
        return languages.indices.filter { mask & (1 << $0) != 0 }
    }
    static func customName(_ input: String, slot: Int) -> String {
        let value = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, !value.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) else { return "CUSTOM " + String(slot) }
        return String(value.prefix(40))
    }
    static func eqDisplay(_ raw: Int) -> Double? {
        guard (-128...127).contains(raw) else { return nil }
        return Double(raw) * 15 / (raw < 0 ? 128 : 127)
    }
    static func canWriteEQ(model: String, firmware: String) -> Bool {
        (model == "BOOM 3" && firmware == "1.4.38") || (model == "MEGABOOM 3" && firmware == "1.6.45")
    }
    static func deviceInfo(field: String, data: Data) -> String? {
        if field == "Phần mềm", data.count == 3 { return data.map { String($0) }.joined(separator: ".") }
        if field == "Phần cứng", data.count == 1, let byte = data.first { return String(byte) }
        guard let text = LabBLEIdentity.name(data), text.utf8.count <= 128,
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return text
    }
}

extension MobileLabProtocol {
    struct Step {
        let packet: Data
        let response: Command
        let accepts: (Data) -> Bool
        let write: Bool
        init(_ command: Command, response: Command, payload: [UInt8] = [], write: Bool = false, accepts: @escaping (Data) -> Bool) {
            self.packet = frame(command, payload: payload) ?? Data()
            self.response = response; self.accepts = accepts; self.write = write
        }
        func body(_ received: Data) -> Data? {
            if write {
                let b = Array(received), tx = Array(packet)
                guard b.count == 6, tx.count >= 3, b[0] == 5, b[1] == 0, b[2] == 0, b[3] == tx[1], b[4] == tx[2] else { return nil }
                return Data([b[5]])
            }
            let b = Array(received)
            guard b.count >= 3, Int(b[0])+1 == b.count, b[1] == UInt8(response.rawValue >> 8), b[2] == UInt8(truncatingIfNeeded: response.rawValue) else { return nil }
            return Data(b.dropFirst(3))
        }
    }
    static func renameBytes(_ name: String) -> [UInt8]? {
        let value = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, value == name, value.utf8.count <= 40,
              !value.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) else { return nil }
        return Array(value.utf8) + [0]
    }
    static func eqBytes(_ bands: [Int]) -> [UInt8]? {
        guard bands.count == 5, bands.allSatisfy({ (-128...127).contains($0) }) else { return nil }
        return bands.map { UInt8(bitPattern: Int8($0)) }
    }
    static func eqValues(_ data: Data) -> [Int]? {
        guard data.count >= 5 else { return nil }
        return data.prefix(5).map { Int(Int8(bitPattern: $0)) }
    }
    static func legacyName(_ data: Data) -> String? {
        let bytes = Array(data.prefix(while: { $0 != 0 }))
        guard !bytes.isEmpty, bytes.count <= 128, let name = String(bytes: bytes, encoding: .utf8),
              !name.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) else { return nil }
        return name
    }
    static func colorModel(_ data: Data) -> String? {
        let b = Array(data)
        guard b.count == 2 else { return nil }
        let code = Int(b[0])*256+Int(b[1])
        if (0x110...0x115).contains(code) || [0x11c,0x11d].contains(code) { return "BOOM 3" }
        if (0x116...0x11b).contains(code) || [0x11e,0x11f].contains(code) { return "MEGABOOM 3" }
        return nil
    }
}

extension MobileLabProtocol {
    // Android SpeakerBatteryTelemetry/LabDiagnostics; verified layout only on BOOM 3 1.4.38.
    struct ChargingReading: Equatable {
        let percent: Int
        let millivolts: Int
        let plugged: Bool?
        let playing: Bool?
        let rawCurrent: Int
    }
    static func charging(_ data: Data) -> ChargingReading? {
        let b = Array(data)
        guard b.count == 12, b[4] <= 100 else { return nil }
        let voltage = Int(b[2]) * 256 + Int(b[3])
        guard (2500...5000).contains(voltage) else { return nil }
        let state: (Bool?, Bool?)
        switch b[5] {
        case 0: state = (false,false)
        case 7: state = (true,false)
        case 8: state = (false,true)
        case 15: state = (true,true)
        default: state = (nil,nil)
        }
        return ChargingReading(percent: Int(b[4]), millivolts: voltage, plugged: state.0, playing: state.1, rawCurrent: Int(b[6])*256+Int(b[7]))
    }
    // BAS 1.1 0x2BEA only, from service 180F. Summary is not capacity SOH.
    struct BatteryHealth: Equatable {
        let summary: Int?
        let cycles: Int?
        let temperature: String?
        let deepDischarges: Int?
    }
    static func batteryHealth(_ data: Data) -> BatteryHealth? {
        let b = Array(data)
        guard let flags = b.first, flags & 0xf0 == 0 else { return nil }
        let length = 1 + (flags & 1 != 0 ? 1 : 0) + (flags & 2 != 0 ? 2 : 0) + (flags & 4 != 0 ? 1 : 0) + (flags & 8 != 0 ? 2 : 0)
        guard b.count == length else { return nil }
        var i = 1
        func byte() -> Int { defer { i += 1 }; return Int(b[i]) }
        func word() -> Int { let lo = byte(); return lo + 256 * byte() }
        let rawSummary = flags & 1 != 0 ? byte() : nil
        let summary = rawSummary.flatMap { $0 <= 100 ? $0 : nil }
        let cycles = flags & 2 != 0 ? word() : nil
        var temperature: String?
        if flags & 4 != 0 {
            let value = Int(Int8(bitPattern: UInt8(byte())))
            temperature = value == 127 ? ">126 °C" : value == -128 ? "<-127 °C" : String(value) + " °C"
        }
        let deep = flags & 8 != 0 ? word() : nil
        return BatteryHealth(summary: summary, cycles: cycles, temperature: temperature, deepDischarges: deep)
    }
    static func boolean(_ data: Data) -> Bool? {
        guard data.count == 1, let b = data.first, b <= 1 else { return nil }
        return b == 1
    }
}
