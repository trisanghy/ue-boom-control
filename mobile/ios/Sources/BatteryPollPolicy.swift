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
    func isDue(target id: UUID, now: Date, interval: TimeInterval = 60) -> Bool {
        guard target == id else { return true }
        return [attempt, success].compactMap { $0 }.allSatisfy { now.timeIntervalSince($0) >= max(5, interval) }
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
    static func retained(_ samples: [BatteryObservation], now: Date, horizon: TimeInterval = 7 * 86400) -> [BatteryObservation] {
        Array(samples.filter { (0...100).contains($0.percent) && now.timeIntervalSince($0.at) >= 0 && now.timeIntervalSince($0.at) <= horizon }
            .sorted { $0.at < $1.at }.suffix(10080))
    }

    static func append(_ sample: BatteryObservation, to samples: [BatteryObservation]) -> [BatteryObservation] {
        var result = retained(samples, now: sample.at)
        guard (0...100).contains(sample.percent) else { return result }
        if let last = result.last, sample.at.timeIntervalSince(last.at) < 30 {
            if last.percent == sample.percent { return result }
            result.removeLast()
        }
        result.append(sample)
        return Array(result.suffix(10080))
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

struct BatteryTrendSegment {
    let start: BatteryObservation
    let end: BatteryObservation
    let c1: Double
    let c2: Double
    func value(_ t: Double) -> Double {
        let u = 1 - t
        return u*u*u*Double(start.percent) + 3*u*u*t*c1 + 3*u*t*t*c2 + t*t*t*Double(end.percent)
    }
}
enum BatteryTrendCurve {
    // Display-only time-aware anchor simplification, then monotone shared tangents.
    static func segments(_ input: [BatteryObservation]) -> [BatteryTrendSegment] {
        var points: [BatteryObservation] = []
        for p in input.sorted(by: { $0.at < $1.at }) where (0...100).contains(p.percent) {
            if points.last?.at != p.at { points.append(p) }
        }
        guard points.count > 1 else { return [] }
        var keep = Set([0, points.count-1])
        var pending = [(0, points.count-1)]
        while let (first,last) = pending.popLast() {
            guard last-first > 1 else { continue }
            let a = points[first], b = points[last]
            var error = 1.2, split: Int? = nil
            for i in (first+1)..<last {
                let f = points[i].at.timeIntervalSince(a.at) / b.at.timeIntervalSince(a.at)
                let e = abs(Double(points[i].percent) - (Double(a.percent) + Double(b.percent-a.percent)*f))
                if e > error { error = e; split = i }
            }
            if let k = split { keep.insert(k); pending.append((first,k)); pending.append((k,last)) }
        }
        let a = keep.sorted().map { points[$0] }
        let n = a.count
        let h = (0..<(n-1)).map { a[$0+1].at.timeIntervalSince(a[$0].at) }
        let d = (0..<(n-1)).map { Double(a[$0+1].percent-a[$0].percent)/h[$0] }
        var m = Array(repeating: 0.0, count: n)
        m[0] = d[0]; m[n-1] = d[n-2]
        if n > 2 {
            for i in 1..<(n-1) where d[i-1]*d[i] > 0 {
                let w1 = 2*h[i]+h[i-1], w2 = h[i]+2*h[i-1]
                m[i] = (w1+w2)/(w1/d[i-1]+w2/d[i])
            }
        }
        for i in d.indices {
            if d[i] == 0 { m[i] = 0; m[i+1] = 0; continue }
            if m[i]/d[i] < 0 { m[i] = 0 }
            if m[i+1]/d[i] < 0 { m[i+1] = 0 }
            let total = m[i]/d[i]+m[i+1]/d[i]
            if total > 3 { m[i] *= 3/total; m[i+1] *= 3/total }
        }
        if n > 2 { m = m.map { $0*0.38 } }
        return d.indices.map { i in
            BatteryTrendSegment(start: a[i], end: a[i+1],
                c1: Double(a[i].percent)+h[i]*m[i]/3,
                c2: Double(a[i+1].percent)-h[i]*m[i+1]/3)
        }
    }
}
struct BatteryChartWindow: Equatable {
    let start: Date
    let end: Date
    var span: Double { max(1, end.timeIntervalSince(start)) }
    func bounded(to full: Self) -> Self {
        let duration = min(full.span, max(min(300, full.span), span))
        let left = min(max(start, full.start), full.end.addingTimeInterval(-duration))
        return Self(start: left, end: left.addingTimeInterval(duration))
    }
    func zoom(_ factor: Double, within full: Self) -> Self {
        guard factor.isFinite, factor > 0 else { return self }
        let duration = min(full.span, max(min(300,full.span),span/factor))
        let left = start.addingTimeInterval((span-duration)/2)
        return Self(start: left,end:left.addingTimeInterval(duration)).bounded(to:full)
    }
    func pan(_ fraction: Double, within full: Self) -> Self {
        guard fraction.isFinite else { return self }
        let delta = fraction*span
        return Self(start:start.addingTimeInterval(delta),end:end.addingTimeInterval(delta)).bounded(to:full)
    }
}

enum MobileLowBatteryPolicy {
    static func reached(_ value: Int) -> Int {
        [20,15,10,5,2,1].enumerated().reduce(0) { $0 | (value <= $1.element ? (1 << $1.offset) : 0) }
    }
    static func decide(percent: Int, mask: Int, charging: Bool?, discharging: Bool, enabled: Bool) -> (mask: Int, announce: Bool) {
        guard (0...100).contains(percent) else { return (mask,false) }
        let bits = reached(percent)
        if charging == true { return (mask & bits,false) }
        if percent > 20 { return (0,false) }
        guard enabled, charging == false || discharging else { return (mask,false) }
        return (mask | bits, (bits & ~mask) != 0)
    }
}
enum MobileBatteryAnalytics {
    static func trend(_ samples: [BatteryObservation], now: Date, rising: Bool) -> Double? {
        let points = BatteryHistoryPolicy.retained(samples, now: now)
        guard let last = points.last, now.timeIntervalSince(last.at) <= 900 else { return nil }
        var first = last
        for p in points.dropLast().reversed() {
            guard BatteryHistoryPolicy.linked(p, first), last.at.timeIntervalSince(p.at) <= 7200,
                  rising ? p.percent <= first.percent : p.percent >= first.percent else { break }
            first = p
        }
        let elapsed = last.at.timeIntervalSince(first.at) / 3600
        let change = Double(abs(last.percent-first.percent))
        guard elapsed >= 0.5, change >= 3 else { return nil }
        let rate = change/elapsed
        guard (0.5...100).contains(rate) else { return nil }
        return rate
    }
    static func chargeHours(_ samples: [BatteryObservation], now: Date) -> Double? {
        guard let last = samples.last, let rate = trend(samples, now: now, rising: true) else { return nil }
        return Double(100-last.percent)/rate
    }
}
