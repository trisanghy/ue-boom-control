import Foundation

struct PowerIntent: Equatable {
    private(set) var on: Bool?
    private(set) var sentAt: TimeInterval?
    private(set) var lastRouteOn = false
    private(set) var bleReadback = false
    private(set) var waitingExpired = false
    private var offSawRouteLoss = false
    private var probeAttempts = 0
    private var lastProbeAt: TimeInterval?

    // Submission is intent, not a physical power acknowledgement. Keep the
    // last requested action even when the short verification window expires.
    mutating func record(_ value: Bool, now: TimeInterval, matchedRoute: Bool = false) {
        on = value; sentAt = now; lastRouteOn = matchedRoute
        bleReadback = false; waitingExpired = false; offSawRouteLoss = false
        probeAttempts = 0; lastProbeAt = nil
    }
    mutating func reset() { self = PowerIntent() }
    mutating func observeRoute(_ matched: Bool, wasMatched: Bool, now: TimeInterval) {
        if on == false {
            if wasMatched && !matched { offSawRouteLoss = true }
            if matched && !wasMatched && offSawRouteLoss { reset() }
            else if matched && !fresh(now: now) { reset() }
        }
        if matched && on != false { lastRouteOn = true }
    }
    mutating func advance(now: TimeInterval, matchedRoute: Bool) {
        if on == true && !waiting(now: now, matchedRoute: matchedRoute) { waitingExpired = true }
        if !fresh(now: now) { bleReadback = false }
        if on == false && matchedRoute && !fresh(now: now) {
            reset(); lastRouteOn = true
        }
    }
    func wakeProbeDue(now: TimeInterval, matchedRoute: Bool) -> Bool {
        guard on == true, !matchedRoute, !lastRouteOn, !bleReadback, fresh(now: now),
              probeAttempts < 3, let at = sentAt, now - at >= 1.2 else { return false }
        return lastProbeAt.map { now - $0 >= 2 } ?? true
    }
    mutating func markWakeProbe(now: TimeInterval) { probeAttempts += 1; lastProbeAt = now }
    mutating func markBLEReadback(now: TimeInterval) {
        if on == true && fresh(now: now) { bleReadback = true }
    }
    func fresh(now: TimeInterval) -> Bool {
        guard let at = sentAt else { return false }
        return now >= at && now - at < 45
    }
    func waiting(now: TimeInterval, matchedRoute: Bool) -> Bool {
        guard on == true, !matchedRoute, !waitingExpired, let at = sentAt else { return false }
        return now >= at && now - at < 12
    }
    func wantsOn(now: TimeInterval, matchedRoute: Bool) -> Bool {
        if on == true { return false }
        if on == false { return fresh(now: now) || !matchedRoute }
        return !matchedRoute && !lastRouteOn
    }
    static func matchesRoute(name: String, outputs: [String], alias: String? = nil) -> Bool {
        func normalized(_ value: String) -> String {
            value.trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
                .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
        }
        let selected = normalized(name)
        let confirmed = alias.map(normalized) ?? ""
        let matches = outputs.filter {
            let output = normalized($0)
            return !output.isEmpty && ((!selected.isEmpty && output == selected) || (!confirmed.isEmpty && output == confirmed))
        }
        return matches.count == 1 && outputs.count == 1
    }
    // FE61 advertisement and 61FE GATT service observed on the user’s BOOM 3.
    // Advertisement is a discovery hint only, never proof of identity.
    static func hasObservedBoomAdvertisement(_ services: [String]) -> Bool {
        services.contains { value in
            let upper = value.uppercased()
            return upper == "FE61" || upper == "61FE" || upper == "0000FE61-0000-1000-8000-00805F9B34FB" || upper == "000061FE-0000-1000-8000-00805F9B34FB"
        }
    }
    static func ueAudioRoute(_ outputs: [String]) -> String? {
        let candidates = outputs.filter {
            let name = $0.lowercased()
            return name.contains("boom") || name.contains("ultimate ears")
        }
        return candidates.count == 1 ? candidates[0] : nil
    }
    // The host address is the paired iPhone's Bluetooth address, not the
    // speaker address, Wi-Fi address, CoreBluetooth UUID or a guessed value.
    static func hostMACBytes(_ address: String) -> [UInt8]? {
        let raw = address.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: ":", with: "")
            .replacingOccurrences(of: "-", with: "")
        guard raw.utf8.count == 12,
              raw.utf8.allSatisfy({ (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0) }) else { return nil }
        var bytes: [UInt8] = []
        var index = raw.startIndex
        for _ in 0..<6 {
            let end = raw.index(index, offsetBy: 2)
            guard let byte = UInt8(raw[index..<end], radix: 16) else { return nil }
            bytes.append(byte); index = end
        }
        guard bytes != [0,0,0,0,0,0], bytes != [255,255,255,255,255,255],
              bytes != [2,0,0,0,0,0], let first = bytes.first, first & 1 == 0 else { return nil }
        return bytes
    }
    // Legacy QuerySourceBluetoothAddress 01AC / ReturnSourceBluetoothAddress 01AD.
    // The returned address is meaningful only on a matched active audio source.
    static let sourceAddressQuery = Data([0x02, 0x01, 0xAC])
    static func sourceAddress(from frame: Data) -> String? {
        let bytes = Array(frame)
        guard bytes.count == 9, bytes[0] == 8, bytes[1] == 1, bytes[2] == 0xAD else { return nil }
        let address = bytes.dropFirst(3).map { String(format: "%02X", $0) }.joined(separator: ":")
        return hostMACBytes(address) == nil ? nil : address
    }
    // BOOM 3 manufacturer data (company 0003, little endian in CoreBluetooth).
    // Reference: milliamp/pyueboom, captured BOOM 3 firmware 1.1.0.24.
    // The last host is not proof of the local iPhone's identity.
    static func standbyHost(from manufacturer: Data) -> String? {
        let b = Array(manufacturer)
        guard b.count == 21, b[0] == 3, b[1] == 0,
              b[2] == 1, b[3] == 0x10, b[4] <= 100, b[6] == 0 else { return nil }
        let host = b[8..<14].map { String(format: "%02X", $0) }.joined(separator: ":")
        let speaker = b[14..<20].map { String(format: "%02X", $0) }.joined(separator: ":")
        guard host != speaker, hostMACBytes(host) != nil, hostMACBytes(speaker) != nil else { return nil }
        return host
    }
    static func lastHostPayload(on: Bool) -> Data { Data([0,0,0,0,0,0,on ? 1 : 2]) }
    // Retry only when no ATT power write has been submitted, never after an
    // ambiguous disconnect, timeout or write acknowledgement.
    static func mayRetryPower(attempt: Int, submitted: Bool, sameSpeaker: Bool) -> Bool {
        attempt == 0 && !submitted && sameSpeaker
    }
    static func nextPowerAction(physical: Bool?, matchedRoute: Bool, lastIntent: Bool?, waiting: Bool) -> Bool {
        if matchedRoute { return false }
        if let physical = physical { return !physical }
        if waiting { return false }
        // An unconfirmed old request is not evidence that the amplifier is on.
        return true
    }
    static func reportedPower(from data: Data) -> Bool? {
        guard data.count == 1, let byte = data.first, [UInt8(0),0x20,0x40,0x60].contains(byte) else { return nil }
        return byte != 0
    }
    static func payload(on: Bool, hostMAC: String) -> Data? {
        guard let bytes = hostMACBytes(hostMAC) else { return nil }
        return Data(bytes + [on ? UInt8(1) : UInt8(2)])
    }
}

/// One explicit user action permits at most three absolute writes, never toggles.
enum PowerRepeatPolicy {
    static let maxWrites = 3
    static let deadline: TimeInterval = 60
    static func delay(on: Bool) -> TimeInterval { on ? 6 : 5 }
    enum Decision: Equatable { case confirmed, retry, unconfirmed }
    static func decide(on: Bool, physical: Bool?, matchedRoute: Bool, writes: Int) -> Decision {
        if on {
            if matchedRoute || physical == true { return .confirmed }
            return writes < maxWrites ? .retry : .unconfirmed
        }
        if physical == false { return .confirmed }
        if physical == true || matchedRoute {
            return writes < maxWrites ? .retry : .unconfirmed
        }
        return .unconfirmed
    }
}
