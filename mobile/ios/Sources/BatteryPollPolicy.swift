import Foundation

struct BatteryPollPolicy {
    private var target: UUID?
    private var attempt: Date?
    private var success: Date?
    mutating func markAttempt(target id: UUID, now: Date) {
        if target != id { target = id; success = nil }
        attempt = now
    }
    mutating func markSuccess(target id: UUID, now: Date) {
        if target != id { target = id; attempt = nil }
        success = now
    }
    func isDue(target id: UUID, now: Date) -> Bool {
        guard target == id else { return true }
        return [attempt, success].compactMap { $0 }.allSatisfy { now.timeIntervalSince($0) >= 60 }
    }
    static func fraction(_ value: Int?) -> CGFloat {
        CGFloat(min(100, max(0, value ?? 0))) / 100
    }
}
