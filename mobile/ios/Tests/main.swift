import Foundation

let args = CommandLine.arguments
guard args.count == 3,
      let entry = OriginalArtworkCatalog.entries.first(where: { $0.id == args[1] }) else {
    fatalError("Missing fixture entry")
}
let data = try Data(contentsOf: URL(fileURLWithPath: args[2]))
precondition(entry.validates(data), "Original fixture must pass")
precondition(!entry.validates(Data(data.dropLast())), "Truncated fixture must fail")
var modified = data
modified[modified.count - 1] ^= 1
precondition(!entry.validates(modified), "Corrupt fixture must fail")
let wrongDimensions = OriginalArtworkEntry(id: entry.id, originalWidth: entry.originalWidth + 1, originalHeight: entry.originalHeight, originalBytes: entry.originalBytes, originalSha256: entry.originalSha256)
precondition(!wrongDimensions.validates(data), "Wrong dimensions must fail")
print("Original artwork verification passed")

precondition(DashboardMetrics.canvasWidth(available: 300, percent: 125, expanded: false) == 225)
precondition(DashboardMetrics.canvasWidth(available: 200, percent: 170, expanded: false) == 200)
precondition(DashboardMetrics.canvasWidth(available: 350, percent: 125, expanded: true) == 220)
precondition(DashboardMetrics.canvasWidth(available: 350, percent: 999, expanded: true) == 220)
precondition(DashboardMetrics.canvasWidth(available: -10, percent: 125, expanded: false) == 0)
precondition(abs(DashboardMetrics.legacyHeight(width: 225) - 310.5) < 0.01)
print("Dashboard geometry checks passed")

let first = UUID(), second = UUID(), now = Date(timeIntervalSince1970: 1000)
var poll = BatteryPollPolicy()
precondition(poll.isDue(target: first, now: now))
poll.markAttempt(target: first, now: now)
precondition(!poll.isDue(target: first, now: now.addingTimeInterval(59)))
precondition(poll.isDue(target: first, now: now.addingTimeInterval(60)))
precondition(poll.isDue(target: second, now: now))
poll.markSuccess(target: first, now: now.addingTimeInterval(20))
precondition(!poll.isDue(target: first, now: now.addingTimeInterval(60)))
precondition(poll.isDue(target: first, now: now.addingTimeInterval(80)))
poll.markAttempt(target: second, now: now)
precondition(poll.isDue(target: first, now: now))
precondition(BatteryPollPolicy.fraction(nil) == 0)
precondition(BatteryPollPolicy.fraction(-1) == 0)
precondition(BatteryPollPolicy.fraction(75) == 0.75)
precondition(BatteryPollPolicy.fraction(101) == 1)
print("Battery polling and display checks passed")

var intent = PowerIntent()
precondition(intent.wantsOn(now: 0, matchedRoute: false))
intent.record(true, now: 100)
precondition(intent.waiting(now: 111, matchedRoute: false))
precondition(!intent.waiting(now: 112, matchedRoute: false))
precondition(!intent.waiting(now: 101, matchedRoute: true))
precondition(!intent.wantsOn(now: 144, matchedRoute: false))
precondition(intent.wantsOn(now: 145, matchedRoute: false))
intent.record(false, now: 200)
precondition(intent.wantsOn(now: 201, matchedRoute: true))
precondition(!intent.wantsOn(now: 245, matchedRoute: true))
precondition(PowerIntent.matchesRoute(name: "BOOM 3", outputs: ["boom 3"]))
precondition(!PowerIntent.matchesRoute(name: "BOOM 3", outputs: ["AirPods"]))
precondition(!PowerIntent.matchesRoute(name: "BOOM 3", outputs: ["BOOM 3", "BOOM 3"]))
precondition(PowerIntent.payload(on: true) == Data([0,0,0,0,0,0,1]))
precondition(PowerIntent.payload(on: false) == Data([0,0,0,0,0,0,2]))
print("Power intent and route checks passed")

precondition(DashboardMetrics.shouldSwitch(dx: 0, dy: 65, expanded: false, atTop: true))
precondition(!DashboardMetrics.shouldSwitch(dx: 0, dy: 64, expanded: false, atTop: true))
precondition(!DashboardMetrics.shouldSwitch(dx: 0, dy: 200, expanded: false, atTop: false))
precondition(!DashboardMetrics.shouldSwitch(dx: 100, dy: 120, expanded: false, atTop: true))
precondition(!DashboardMetrics.shouldSwitch(dx: 0, dy: -200, expanded: false, atTop: true))
precondition(DashboardMetrics.shouldSwitch(dx: 0, dy: -130, expanded: true, atTop: false))
precondition(!DashboardMetrics.shouldSwitch(dx: 0, dy: -129, expanded: true, atTop: true))
precondition(!DashboardMetrics.shouldSwitch(dx: 0, dy: 200, expanded: true, atTop: true))
print("Scoped dashboard gesture policy checks passed")

let historyStart = Date(timeIntervalSince1970: 20000)
let history = (0...6).map { BatteryObservation(at: historyStart.addingTimeInterval(Double($0) * 300), percent: 80 - $0) }
let historyEnd = history.last!.at
precondition(BatteryHistoryPolicy.trendHours(history, now: historyEnd) != nil)
precondition(BatteryHistoryPolicy.trendHours(Array(history.suffix(2)), now: historyEnd) == nil)
precondition(BatteryHistoryPolicy.trendHours(history, now: historyEnd.addingTimeInterval(901)) == nil)
precondition(!BatteryHistoryPolicy.linked(history[0], history[4]))
precondition(BatteryHistoryPolicy.append(BatteryObservation(at: historyEnd.addingTimeInterval(10), percent: 74), to: history).count == history.count)
precondition(BatteryHistoryPolicy.retained(history, now: historyEnd.addingTimeInterval(86401), horizon: 86400).isEmpty)
precondition(!BatteryHistoryPolicy.retained(history, now: historyEnd.addingTimeInterval(86401)).isEmpty)
precondition(BatteryHistoryPolicy.retained(history, now: historyEnd.addingTimeInterval(7*86400+1)).isEmpty)
precondition(BatteryHistoryPolicy.trendHours([BatteryObservation(at: historyEnd, percent: 100)], now: historyEnd) == nil)
print("Battery history and conservative SOC trend checks passed")

precondition(IPAUpdatePolicy.newer("0.3.10", than: "0.3.9"))
precondition(!IPAUpdatePolicy.newer("0.3.9", than: "0.3.10"))
precondition(IPAUpdatePolicy.version("0.3.6-lab") == nil)
precondition(IPAUpdatePolicy.latest(["refs/tags/ios-v0.3.9", "refs/tags/ios-v0.3.10", "refs/tags/lab-ios-v99.0.0", "refs/tags/ios-v0.4.0-lab"]) == "0.3.10")
let ipaName = IPAUpdatePolicy.fileName("0.3.6")
let sha = String(repeating: "a", count: 64)
precondition(IPAUpdatePolicy.checksum(sha + "  " + ipaName, name: ipaName) == sha)
precondition(IPAUpdatePolicy.checksum(sha + "  " + ipaName + "\n" + sha + "  " + ipaName, name: ipaName) == nil)
precondition(IPAUpdatePolicy.assetURL(version: "0.3.6", name: ipaName, url: IPAUpdatePolicy.repository + "ios-v0.3.6/" + ipaName) != nil)
precondition(IPAUpdatePolicy.assetURL(version: "0.3.6", name: ipaName, url: "https://evil.example/" + ipaName) == nil)
precondition(!IPAUpdatePolicy.allowedHost(URL(string: "http://github.com/")))
print("IPA update version, URL and checksum checks passed")

precondition(PowerIntent.ueAudioRoute(["NTS UE BOOM"]) == "NTS UE BOOM")
precondition(PowerIntent.ueAudioRoute(["AirPods"]) == nil)
precondition(PowerIntent.ueAudioRoute(["BOOM 3", "NTS UE BOOM"]) == nil)
precondition(!PowerIntent.matchesRoute(name: "BOOM 3", outputs: ["NTS UE BOOM"]))
print("Audio route and BLE identity separation checks passed")

precondition(PowerIntent.hasObservedBoomAdvertisement(["FE61"]))
precondition(PowerIntent.hasObservedBoomAdvertisement(["000061fe-0000-1000-8000-00805f9b34fb"]))
precondition(!PowerIntent.hasObservedBoomAdvertisement(["180F", "FCF1"]))
print("Observed BOOM advertisement hint checks passed")

let demoPoints = [99,98,99,98,99,90,97].enumerated().map {
    BatteryObservation(at: historyStart.addingTimeInterval(Double($0.offset)*300), percent:$0.element)
}
let demoCurve = BatteryTrendCurve.segments(demoPoints)
precondition(demoCurve.count < demoPoints.count-1)
precondition(demoCurve.first?.start == demoPoints.first && demoCurve.last?.end == demoPoints.last)
for s in demoCurve {
    for i in 0...100 {
        let v = s.value(Double(i)/100)
        precondition(v >= Double(min(s.start.percent,s.end.percent))-1e-8 && v <= Double(max(s.start.percent,s.end.percent))+1e-8)
    }
}
let fullWindow = BatteryChartWindow(start:historyStart,end:historyStart.addingTimeInterval(86400))
let zoomedWindow = fullWindow.zoom(4,within:fullWindow)
precondition(abs(zoomedWindow.span-21600)<0.01)
precondition(zoomedWindow.pan(100,within:fullWindow).end == fullWindow.end)
print("Smoothed battery chart and time viewport checks passed")
