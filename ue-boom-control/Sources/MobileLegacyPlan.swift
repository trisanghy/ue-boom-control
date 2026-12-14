import Foundation

/// Independent framing and validation of the readback operations shared with Mobile.
struct MobileLegacyPlan {
    struct Step {
        let packet: [UInt8]
        let reply: UInt16?
        var expected: [UInt8]? = nil
        var delayAfter: Double = 0
        static func read(_ opcode: UInt16, _ reply: UInt16, expected: [UInt8]? = nil) -> Step {
            Step(packet: [2, UInt8(opcode >> 8), UInt8(opcode & 255)], reply: reply, expected: expected)
        }
        static func write(_ opcode: UInt16, _ data: [UInt8], delayAfter: Double = 0) -> Step {
            Step(packet: [UInt8(data.count + 2), UInt8(opcode >> 8), UInt8(opcode & 255)] + data, reply: nil, delayAfter: delayAfter)
        }
    }
    enum Event: Equatable { case waiting, next([UInt8]), complete, rejected(String) }
    private var steps: [Step]
    private var index = 0
    private var buffer: [UInt8] = []
    private(set) var values: [UInt16: [UInt8]] = [:]
    private(set) var responseACK: [UInt8]?
    private(set) var nextDelay: Double = 0
    // Video IMG_9278: trial calibration; residual light at old 1s OFF edge.
    static func ledHold(slow: Bool) -> Double { slow ? 3.0 : 1.2 }
    static let ledQuietAfterOff = 0.2
    static let languages = ["English", "Français", "Español", "Deutsch"]
    static func supportedLanguages(_ data: [UInt8]) -> [Int] {
        guard data.count == 2 else { return [] }
        let mask = Int(data[0])*256+Int(data[1])
        return languages.indices.filter { mask & (1 << $0) != 0 }
    }
    init(_ steps: [Step]) { self.steps = steps }
    var firstPacket: [UInt8] { steps.first?.packet ?? [] }
    static func model(_ color: Int) -> String? {
        switch color {
        case 0x03...0x08, 0x1b, 0x1d...0x1f: return "BOOM"
        case 0x30...0x33, 0x3f: return "MEGABOOM"
        case 0x60...0x66, 0x82: return "BOOM 2"
        case 0x110...0x115, 0x11c, 0x11d: return "BOOM 3"
        case 0x116...0x11b, 0x11e, 0x11f: return "MEGABOOM 3"
        default: return nil
        }
    }
    static func color(_ data: [UInt8]) -> Int? { data.count == 2 ? Int(data[0]) * 256 + Int(data[1]) : nil }
    static func text(_ data: [UInt8]) -> String? {
        let bytes = Array(data.prefix { $0 != 0 })
        guard !bytes.isEmpty, bytes.count <= 128, let value = String(bytes: bytes, encoding: .utf8), !value.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) else { return nil }
        return value
    }
    static func firmware(_ data: [UInt8]) -> String? { data.count == 3 ? data.map(String.init).joined(separator: ".") : nil }
    static func production(_ serial: String, now: Date = Date()) -> String? {
        let p = Array(serial.trimmingCharacters(in: .whitespacesAndNewlines).utf8.prefix(4))
        guard p.count == 4, p.allSatisfy({ (48...57).contains($0) }) else { return nil }
        let y = 2000 + Int(p[0]-48)*10 + Int(p[1]-48), w = Int(p[2]-48)*10 + Int(p[3]-48)
        var cal = Calendar(identifier: .iso8601); cal.timeZone = TimeZone(secondsFromGMT: 0)!
        guard (1...53).contains(w), y <= cal.component(.year, from: now), let day = cal.date(from: DateComponents(weekday: 5, weekOfYear: w, yearForWeekOfYear: y)), cal.component(.yearForWeekOfYear, from: day) == y, cal.component(.weekOfYear, from: day) == w, let monday = cal.date(byAdding: .day, value: -3, to: day), monday <= now else { return nil }
        return "\(cal.component(.month, from: day))/\(cal.component(.year, from: day))"
    }
    static func beacon(_ data: [UInt8], classic: [UInt8], fe61: Bool) -> Bool {
        // CoreBluetooth includes the two-byte little-endian company ID.
        guard data.count == 21, Array(data.prefix(2)) == [3,0], classic.count == 6, classic.contains(where: { $0 != 0 }), classic.contains(where: { $0 != 255 }), Array(data[14...19]) == classic else { return false }
        let code = Int(data[2])*256 + Int(data[3])
        switch model(code) {
        case "BOOM 3": return data[20] == 0x28
        case "MEGABOOM 3": return fe61 && data[20] == 0x22
        default: return false
        }
    }
    static func valid(_ opcode: UInt16, _ data: [UInt8]) -> Bool {
        switch opcode {
        case 0x01bf: return color(data).flatMap(model) != nil
        case 0x0004, 0x0186: return firmware(data) != nil
        case 0x017d, 0x016e: return text(data) != nil
        case 0x0176: return data.count >= 12 && data.count <= 62 && data[4] <= 100
        case 0x0161: return data.count == 1 && data[0] < 4
        case 0x0197: return data.count == 2 && !supportedLanguages(data).isEmpty
        case 0x0164, 0x01b8: return data.count == 1 && data[0] <= 1
        case 0x018f: return data.count == 1 && data[0] <= 31
        case 0x0192: return data.count == 1 && data[0] <= 15
        case 0x0178: return data.count == 1 && data[0] <= 4
        case 0x0189: return data.count >= 5
        case 0x0415: return data.count == 2 && data[0] <= 3
        default: return false
        }
    }
    mutating func ingest(_ bytes: [UInt8]) -> Event {
        responseACK = nil; nextDelay = 0
        guard index < steps.count, buffer.count + bytes.count <= 4096 else { return .rejected("Invalid RFCOMM buffer") }
        buffer += bytes
        while let count = buffer.first {
            guard count >= 2 else { return .rejected("Invalid RFCOMM length") }
            let size = Int(count)+1
            if buffer.count < size { return .waiting }
            let frame = Array(buffer.prefix(size)); buffer.removeFirst(size)
            let step = steps[index], opcode = UInt16(frame[1])*256 + UInt16(frame[2]), sent = UInt16(step.packet[1])*256 + UInt16(step.packet[2])
            if opcode == 0 && frame.count == 6 && UInt16(frame[3])*256 + UInt16(frame[4]) == sent {
                if frame[5] != 0 {
                    if sent == 0x018e && step.reply == 0x018f && frame[5] == 1 {
                        steps[index] = .read(0x0191, 0x0192); buffer.removeAll(); return .next(steps[index].packet)
                    }
                    return .rejected("Opcode \(String(sent, radix:16)): ACK \(frame[5])")
                }
                if step.reply != nil { continue }
            } else if opcode == step.reply {
                let payload = Array(frame.dropFirst(3))
                guard Self.valid(opcode, payload), step.expected.map({ opcode == 0x0189 ? $0 == Array(payload.prefix(5)) : $0 == payload }) ?? true else { return .rejected("Invalid or mismatched readback \(String(opcode, radix:16))") }
                values[opcode] = payload
                responseACK = [5,0,0,UInt8(opcode >> 8),UInt8(opcode & 255),0]
            } else { continue }
            nextDelay = step.delayAfter
            index += 1; buffer.removeAll()
            return index == steps.count ? .complete : .next(steps[index].packet)
        }
        return .waiting
    }
}

 
// Same BOOM 3 / 1.4.38 observed ChargingInfo states as Android.
// Compute net battery charging from SOC over time, never raw load or USB input.
struct MacChargeSample: Codable {
    let at: Date
    let percent: Int
    let millivolts: Int
    let plugged: Bool?
    static func decode(_ raw: [UInt8], at: Date) -> MacChargeSample? {
        guard raw.count == 12, raw[4] <= 100 else { return nil }
        let mv = Int(raw[2]) * 256 + Int(raw[3])
        guard (2500...5000).contains(mv) else { return nil }
        let plugged: Bool?
        switch raw[5] {
        case 7,15: plugged = true
        case 0,8: plugged = false
        default: plugged = nil
        }
        return MacChargeSample(at:at, percent:Int(raw[4]), millivolts:mv, plugged:plugged)
    }
    struct Result {
        let milliamps: Double
        let watts: Double?
        let hours: Double
    }
    static func estimate(_ history: [MacChargeSample], now: Date, capacity: Double = 3200) -> Result? {
        guard capacity.isFinite, (100...50000).contains(capacity),
              let last = history.last, last.plugged == true, (0..<100).contains(last.percent),
              (0...120).contains(now.timeIntervalSince(last.at)) else { return nil }
        let recent = history.filter { (0...3600).contains(now.timeIntervalSince($0.at)) }
        var first = last
        for sample in recent.dropLast().reversed() {
            guard sample.plugged == true, sample.percent <= first.percent,
                  first.at.timeIntervalSince(sample.at) > 0,
                  first.at.timeIntervalSince(sample.at) <= 900 else { break }
            first = sample
        }
        let elapsed = last.at.timeIntervalSince(first.at)
        let gain = last.percent-first.percent
        guard elapsed >= 300, gain >= 2 else { return nil }
        let rate = Double(gain)*3600/elapsed
        guard (0.1...100).contains(rate) else { return nil }
        let ma = capacity*rate/100
        let watts = (2500...4250).contains(last.millivolts) ? ma*Double(last.millivolts)/1_000_000 : nil
        return Result(milliamps:ma, watts:watts, hours:Double(100-last.percent)/rate)
    }
}
