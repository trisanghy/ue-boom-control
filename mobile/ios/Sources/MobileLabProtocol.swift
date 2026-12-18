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
