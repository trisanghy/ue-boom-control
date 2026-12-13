import Foundation

struct PowerIntent {
    private(set) var on: Bool?
    private(set) var sentAt: TimeInterval?
    mutating func record(_ value: Bool, now: TimeInterval) { on = value; sentAt = now }
    mutating func reset() { on = nil; sentAt = nil }
    func fresh(now: TimeInterval) -> Bool {
        guard let at = sentAt else { return false }
        return now >= at && now - at < 45
    }
    func waiting(now: TimeInterval, matchedRoute: Bool) -> Bool {
        guard on == true, !matchedRoute, let at = sentAt else { return false }
        return now >= at && now - at < 12
    }
    func wantsOn(now: TimeInterval, matchedRoute: Bool) -> Bool {
        if fresh(now: now), let on = on { return !on }
        return !matchedRoute
    }
    static func matchesRoute(name: String, outputs: [String]) -> Bool {
        func normalized(_ value: String) -> String {
            value.trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
                .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
        }
        let selected = normalized(name)
        return !selected.isEmpty && outputs.filter { normalized($0) == selected }.count == 1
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
    static func payload(on: Bool) -> Data { Data([0, 0, 0, 0, 0, 0, on ? 1 : 2]) }
}
