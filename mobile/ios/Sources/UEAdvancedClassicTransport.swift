import Foundation
import ExternalAccessory

// Serialized Classic transport. Open only a protocol advertised by the selected accessory;
// the BOOM 3 protocol names are candidates, not a claim of hardware support.
final class UEAdvancedClassicTransport: NSObject, StreamDelegate {
    static let protocols = [
        "com.logitech.ue.ueboom", "com.logitech.ue.uemegaboom",
        "com.logitech.ue.ueroll", "com.logitech.ue.ueboom2",
        "com.logitech.ue.ueboom3", "com.logitech.ue.uemegaboom3"
    ]
    private var session: EASession?
    private var incoming = Data()
    private var outgoing = Data()
    private var offset = 0
    private var completion: ((String?, String) -> Void)?
    private var token = UUID()
    private var advancedCompletion: (([Data]?, String) -> Void)?
    private var steps: [MobileLabProtocol.Step] = []
    private var results: [Data] = []
    var active: Bool { completion != nil || advancedCompletion != nil }
    var advancedActive: Bool { advancedCompletion != nil }

    func request(route: String, speakerName: String, completion: @escaping (String?, String) -> Void) {
        start(route: route, speakerName: speakerName, advanced: nil, host: completion)
    }
    func execute(route: String, speakerName: String, steps: [MobileLabProtocol.Step], completion: @escaping ([Data]?, String) -> Void) {
        guard !steps.isEmpty else { completion(nil, "EA: empty command plan"); return }
        start(route: route, speakerName: speakerName, advanced: (steps, completion), host: nil)
    }
    private func start(route: String, speakerName: String, advanced: ([MobileLabProtocol.Step], ([Data]?, String) -> Void)?, host: ((String?, String) -> Void)?) {
        guard !active else { host?(nil, "EA: busy"); advanced?.1(nil, "EA: busy"); return }
        func failure(_ detail: String) { host?(nil, detail); advanced?.1(nil, detail) }
        let manager = EAAccessoryManager.shared()
        manager.registerForLocalNotifications()
        let accessories = manager.connectedAccessories
        let candidates = accessories.filter { accessory in
            PowerIntent.matchesRoute(name: accessory.name, outputs: [route]) ||
            PowerIntent.matchesRoute(name: accessory.name, outputs: [speakerName])
        }
        // Do not guess when there are multiple accessories or no exact name match.
        guard candidates.count == 1, let accessory = candidates.first else {
            let declared = (Bundle.main.object(forInfoDictionaryKey: "UISupportedExternalAccessoryProtocols") as? [String]) ?? []
            failure("EA: matched accessories=\(candidates.count), total=\(accessories.count), declared protocols=\(declared.count)")
            return
        }
        let supported = Self.protocols.filter { accessory.protocolStrings.contains($0) }
        guard let proto = supported.first else {
            failure("EA: no supported protocol; offered=" + accessory.protocolStrings.joined(separator: ","))
            return
        }
        guard let opened = EASession(accessory: accessory, forProtocol: proto),
              let input = opened.inputStream, let output = opened.outputStream else {
            failure("EA: session unavailable for " + proto)
            return
        }
        session = opened
        self.completion = host; advancedCompletion = advanced?.1
        steps = advanced?.0 ?? []; results = []
        incoming.removeAll(); outgoing = steps.first?.packet ?? PowerIntent.sourceAddressQuery; offset = 0
        let current = UUID(); token = current
        for stream: Stream in [input, output] {
            stream.delegate = self
            stream.schedule(in: .main, forMode: .common)
            stream.open()
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + (advanced == nil ? 8 : 25)) { [weak self] in
            guard let self = self, self.token == current, self.active else { return }
            self.finish(nil, "EA: response timeout; no automatic write replay")
        }
    }
    func cancel() {
        let callback = advancedCompletion
        completion = nil; advancedCompletion = nil
        close(); callback?(nil, "EA: canceled; no automatic write replay")
    }
    private func close() {
        token = UUID()
        if let input = session?.inputStream {
            input.delegate = nil; input.close(); input.remove(from: .main, forMode: .common)
        }
        if let output = session?.outputStream {
            output.delegate = nil; output.close(); output.remove(from: .main, forMode: .common)
        }
        session = nil; incoming.removeAll(); outgoing.removeAll(); offset = 0; steps = []; results = []
    }
    private func finish(_ address: String?, _ detail: String) {
        let callback = completion, advanced = advancedCompletion
        completion = nil; advancedCompletion = nil; close()
        callback?(address, detail); advanced?(nil, detail)
    }
    private func flush() {
        guard let output = session?.outputStream, output.hasSpaceAvailable, offset < outgoing.count else { return }
        let bytes = Array(outgoing)
        let sent = bytes.withUnsafeBufferPointer { ptr -> Int in
            guard let base = ptr.baseAddress else { return -1 }
            return output.write(base.advanced(by: offset), maxLength: bytes.count - offset)
        }
        if sent < 0 { finish(nil, "EA: write failed") }
        else { offset += sent }
    }
    func stream(_ aStream: Stream, handle eventCode: Stream.Event) {
        guard active, aStream === session?.inputStream || aStream === session?.outputStream else { return }
        if eventCode.contains(.errorOccurred) || eventCode.contains(.endEncountered) {
            finish(nil, "EA: stream closed or failed"); return
        }
        if eventCode.contains(.openCompleted) || eventCode.contains(.hasSpaceAvailable) { flush() }
        guard active, eventCode.contains(.hasBytesAvailable), let input = aStream as? InputStream else { return }
        var bytes = [UInt8](repeating: 0, count: 256)
        while input.hasBytesAvailable {
            let count = bytes.withUnsafeMutableBufferPointer { ptr -> Int in
                guard let base = ptr.baseAddress else { return -1 }
                return input.read(base, maxLength: ptr.count)
            }
            if count < 0 { finish(nil, "EA: read failed"); return }
            if count == 0 { break }
            incoming.append(contentsOf: bytes.prefix(count))
            guard incoming.count <= 4096 else { finish(nil, "EA: receive buffer exceeded"); return }
            while let length = incoming.first {
                guard length >= 2 else { finish(nil, "EA: invalid frame length"); return }
                let frameSize = Int(length) + 1
                guard incoming.count >= frameSize else { break }
                let frame = Data(incoming.prefix(frameSize))
                incoming.removeFirst(frameSize)
                if let step = steps.first {
                    guard offset == outgoing.count, let body = step.body(frame) else { continue }
                    guard step.accepts(body) else { finish(nil, "EA: rejected response or model/firmware/readback mismatch"); return }
                    results.append(body); steps.removeFirst()
                    if let next = steps.first { outgoing = next.packet; offset = 0; flush() }
                    else {
                        let callback = advancedCompletion, data = results
                        completion = nil; advancedCompletion = nil; close()
                        callback?(data, "EA: verified response sequence"); return
                    }
                } else if let address = PowerIntent.sourceAddress(from: frame) {
                    finish(address, "EA: source address received"); return
                }
            }
        }
    }
}
