import Foundation
var p = MobileLegacyPlan([.read(0x0163,0x0164)])
assert(p.ingest([3,1]) == .waiting); assert(p.ingest([0x64,0]) == .complete); assert(p.values[0x0164] == [0])
var s = MobileLegacyPlan([.write(0x0165,[1]), .read(0x0163,0x0164,expected:[1])]); assert(s.ingest([5,0,0,1,0x65,0]) == .next([2,1,0x63])); assert(s.ingest([3,1,0x64,1]) == .complete)
var wrong = MobileLegacyPlan([.write(0x0165,[1]),.read(0x0163,0x0164,expected:[1])]); assert(wrong.ingest([5,0,0,1,0x65,9]) == .rejected("Opcode 165: ACK 9"))
var mismatch = MobileLegacyPlan([.read(0x0163,0x0164,expected:[1])]); assert(mismatch.ingest([3,1,0x64,0]) == .rejected("Invalid or mismatched readback 164"))
var v = MobileLegacyPlan([.read(0x018e,0x018f)]); assert(v.ingest([5,0,0,1,0x8e,1]) == .next([2,1,0x91])); assert(v.ingest([3,1,0x92,15]) == .complete)
assert(MobileLegacyPlan.production("1838TEST") == "9/2018"); assert(MobileLegacyPlan.production("1320TEST") == "5/2013"); assert(MobileLegacyPlan.production("2153TEST") == nil); assert(MobileLegacyPlan.production("foo") == nil)
let mac:[UInt8] = [0xc0,0x28,0x8d,0,0x11,0x22]
let adv:[UInt8] = [3,0,1,0x10,100,0,0x40,2,0,0,0,0,0,0] + mac + [0x28]
assert(MobileLegacyPlan.beacon(adv,classic:mac,fe61:false)); assert(!MobileLegacyPlan.beacon(adv,classic:Array(mac.reversed()),fe61:true)); assert(!MobileLegacyPlan.beacon(Array(adv.dropLast()),classic:mac,fe61:true))
assert(MobileLegacyPlan.model(0x113) == "BOOM 3"); assert(MobileLegacyPlan.model(0x116) == "MEGABOOM 3"); assert(MobileLegacyPlan.valid(0x0189,[1,2,3,4,5,6])); assert(!MobileLegacyPlan.valid(0x0189,[1,2,3,4])); print("20 checks passed")

assert(MobileLegacyPlan.supportedLanguages([0,15]) == [0,1,2,3])
assert(MobileLegacyPlan.supportedLanguages([0,5]) == [0,2])
var lang = MobileLegacyPlan([.read(0x0160,0x0161,expected:[2]),.write(0x016b,[])])
assert(lang.ingest([3,1,0x61,2]) == .next([2,1,0x6b]))
assert(lang.responseACK == [5,0,0,1,0x61,0])
assert(lang.ingest([5,0,0,1,0x6b,0]) == .complete)
var bands = MobileLegacyPlan([.read(0x0188,0x0189,expected:[1,2,3,4,5])])
assert(bands.ingest([8,1,0x89,1,2,3,4,5,6]) == .complete)
print("Language, response ACK and EQ readback tests passed")

// ChargingInfo: preserve exact SOC and reject truncated / invalid values.
var voiceBattery = MobileLegacyPlan([.read(0x0175,0x0176)])
let voicePayload: [UInt8] = [0,0,0,0,83,0,0,0,0,0,0,0]
assert(voiceBattery.ingest([14,1,0x76]+voicePayload) == .complete)
assert(voiceBattery.values[0x0176]?[4] == 83)
assert(!MobileLegacyPlan.valid(0x0176,[0,0,0,0,83]))
assert(!MobileLegacyPlan.valid(0x0176,[0,0,0,0,101,0,0,0,0,0,0,0]))

// LED hold is part of the verified transaction, not shortened by UI changes.
var ledPlan = MobileLegacyPlan([.write(0x0441,[2],delayAfter:3),.write(0x0441,[0])])
assert(ledPlan.firstPacket == [3,4,0x41,2])
assert(ledPlan.ingest([5,0,0,4,0x41,0]) == .next([3,4,0x41,0]))
assert(ledPlan.nextDelay == 3)
assert(ledPlan.ingest([5,0,0,4,0x41,0]) == .complete)

var oneShotLED = MobileLegacyPlan([.write(0x0441,[2],delayAfter:MobileLegacyPlan.ledHold(slow:false)),.write(0x0441,[0])])
assert(oneShotLED.ingest([5,0,0,4,0x41,0]) == .next([3,4,0x41,0]))
assert(oneShotLED.nextDelay == 1.2)
assert(MobileLegacyPlan.ledHold(slow:true) == 3)
assert(MobileLegacyPlan.ledQuietAfterOff == 0.2)
assert(oneShotLED.ingest([5,0,0,4,0x41,0]) == .complete)

let chargeStart = Date(timeIntervalSince1970: 100000)
let chargePoints = (0...6).map { i in
    MacChargeSample(at:chargeStart.addingTimeInterval(Double(i*300)),percent:70+i*2,millivolts:4000,plugged:true)
}
let chargeResult = MacChargeSample.estimate(chargePoints,now:chargePoints.last!.at)!
assert(abs(chargeResult.milliamps-768)<0.001)
assert(abs(chargeResult.watts!-3.072)<0.001)
assert(abs(chargeResult.hours-0.75)<0.001)
assert(MacChargeSample.estimate(chargePoints,now:chargePoints.last!.at.addingTimeInterval(121)) == nil)
assert(MacChargeSample.estimate([chargePoints.last!],now:chargePoints.last!.at) == nil)
assert(MacChargeSample.decode([0,0,15,176,77,7,0,0,0,0,0,0],at:chargeStart)?.plugged == true)
assert(MacChargeSample.decode([0,0,15,176,77,8,0,0,0,0,0,0],at:chargeStart)?.plugged == false)
assert(MacChargeSample.decode([0,0,15,176,77,1,0,0,0,0,0,0],at:chargeStart)?.plugged == nil)
print("Charge current and watts tests passed")


let drainPoints = (0...6).map { i in
    MacChargeSample(at:chargeStart.addingTimeInterval(Double(i*300)),percent:80-i,millivolts:3800,plugged:false)
}
let drainNow = drainPoints.last!.at
assert(abs(MacBatteryHistory.remaining(drainPoints,now:drainNow)! - 74.0/12.0)<0.001)
assert(MacBatteryHistory.remaining(drainPoints,now:drainNow.addingTimeInterval(121)) == nil)
assert(MacBatteryHistory.remaining(chargePoints,now:chargePoints.last!.at) == nil)
assert(MacBatteryHistory.remaining([drainPoints.first!,drainPoints.last!],now:drainNow) == nil)
assert(MacBatteryHistory.chargeHours(drainPoints,now:drainNow) == nil)
assert(abs(MacBatteryHistory.chargeHours(chargePoints,now:chargePoints.last!.at)!-0.75)<0.001)
assert(MacBatteryHistory.sessions(chargePoints,now:chargePoints.last!.at).first?.active == true)
assert(MacBatteryHistory.sessions(chargePoints,now:chargePoints.last!.at.addingTimeInterval(121)).first?.active == false)
assert(MacBatteryHistory.retained(drainPoints+drainPoints,now:drainNow).count==drainPoints.count)
assert(MacBatteryHistory.retained(drainPoints,now:drainNow.addingTimeInterval(8*86400)).isEmpty)
print("Mobile-style Mac battery history, discharge, stale data and gap tests passed")


let launchDate = Date(timeIntervalSince1970: 200000)
var disabledWake = MacLaunchWakePolicy(enabled:false,target:"speaker",now:launchDate)
assert(disabledWake.decide(enabled:true,selected:"speaker",connected:false,ready:true,now:launchDate) == .skip)
var launchWake = MacLaunchWakePolicy(enabled:true,target:"speaker",now:launchDate)
assert(launchWake.decide(enabled:true,selected:"speaker",connected:false,ready:false,now:launchDate) == .wait)
assert(launchWake.decide(enabled:true,selected:"speaker",connected:false,ready:true,now:launchDate) == .wake)
assert(launchWake.decide(enabled:true,selected:"speaker",connected:false,ready:true,now:launchDate) == .skip)
var connectedWake = MacLaunchWakePolicy(enabled:true,target:"speaker",now:launchDate)
assert(connectedWake.decide(enabled:true,selected:"speaker",connected:true,ready:true,now:launchDate) == .skip)
var changedWake = MacLaunchWakePolicy(enabled:true,target:"speaker",now:launchDate)
assert(changedWake.decide(enabled:true,selected:"other",connected:false,ready:true,now:launchDate) == .skip)
var expiredWake = MacLaunchWakePolicy(enabled:true,target:"speaker",now:launchDate)
assert(expiredWake.decide(enabled:true,selected:"speaker",connected:false,ready:true,now:launchDate.addingTimeInterval(61)) == .skip)
var cancelledWake = MacLaunchWakePolicy(enabled:true,target:"speaker",now:launchDate)
cancelledWake.cancel()
assert(cancelledWake.decide(enabled:true,selected:"speaker",connected:false,ready:true,now:launchDate) == .skip)
var noTarget = MacLaunchWakePolicy(enabled:true,target:"",now:launchDate)
assert(noTarget.decide(enabled:true,selected:"",connected:false,ready:true,now:launchDate) == .skip)
print("Launch wake: default off, target lock, timeout and one-shot tests passed")
