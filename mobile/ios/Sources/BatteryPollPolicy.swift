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

struct BatteryObservation: Codable, Equatable {
    let at: Date
    let percent: Int
}

enum BatteryHistoryPolicy {
    static func retained(_ samples: [BatteryObservation], now: Date) -> [BatteryObservation] {
        Array(samples.filter { (0...100).contains($0.percent) && now.timeIntervalSince($0.at) >= 0 && now.timeIntervalSince($0.at) <= 86400 }
            .sorted { $0.at < $1.at }.suffix(1440))
    }

    static func append(_ sample: BatteryObservation, to samples: [BatteryObservation]) -> [BatteryObservation] {
        var result = retained(samples, now: sample.at)
        guard (0...100).contains(sample.percent) else { return result }
        if let last = result.last, sample.at.timeIntervalSince(last.at) < 30 {
            if last.percent == sample.percent { return result }
            result.removeLast()
        }
        result.append(sample)
        return Array(result.suffix(1440))
    }

    static func linked(_ a: BatteryObservation, _ b: BatteryObservation) -> Bool {
        let elapsed = b.at.timeIntervalSince(a.at)
        return elapsed > 0 && elapsed <= 900
    }

    // SOC trend only: not the Android RFCOMM current-based forecast.
    // Require a recent, contiguous, non-increasing interval.
    static func trendHours(_ samples: [BatteryObservation], now: Date) -> Double? {
        let points = retained(samples, now: now)
        guard let last = points.last, now.timeIntervalSince(last.at) <= 900 else { return nil }
        if last.percent == 0 { return 0 }
        var first = last
        for point in points.dropLast().reversed() {
            guard linked(point, first), point.percent >= first.percent,
                  last.at.timeIntervalSince(point.at) <= 7200 else { break }
            first = point
        }
        let elapsed = last.at.timeIntervalSince(first.at) / 3600
        let drop = Double(first.percent - last.percent)
        guard elapsed >= 0.5, drop >= 3, (0.5...20).contains(drop / elapsed) else { return nil }
        let hours = Double(last.percent) * elapsed / drop
        return (0...240).contains(hours) ? hours : nil
    }
}
