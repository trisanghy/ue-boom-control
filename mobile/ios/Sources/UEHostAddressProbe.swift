import Foundation
import ExternalAccessory

// Read-only probe. Open only a protocol advertised by the selected accessory;
// the BOOM 3 protocol names are candidates, not a claim of hardware support.
final class UEHostAddressProbe: NSObject, StreamDelegate {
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
    var active: Bool { completion != nil }

    func request(route: String, speakerName: String, completion: @escaping (String?, String) -> Void) {
        guard !active else { return }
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
            completion(nil, "EA: matched accessories=\(candidates.count), total=\(accessories.count), declared protocols=\(declared.count)")
            return
        }
        let supported = Self.protocols.filter { accessory.protocolStrings.contains($0) }
        guard let proto = supported.first else {
            completion(nil, "EA: no supported protocol; offered=" + accessory.protocolStrings.joined(separator: ","))
            return
        }
        guard let opened = EASession(accessory: accessory, forProtocol: proto),
              let input = opened.inputStream, let output = opened.outputStream else {
            completion(nil, "EA: session unavailable for " + proto)
            return
        }
        session = opened
        self.completion = completion
        incoming.removeAll(); outgoing = PowerIntent.sourceAddressQuery; offset = 0
        let current = UUID(); token = current
        for stream: Stream in [input, output] {
            stream.delegate = self
            stream.schedule(in: .main, forMode: .common)
            stream.open()
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 8) { [weak self] in
            guard let self = self, self.token == current, self.active else { return }
            self.finish(nil, "EA: source address response timeout")
        }
    }
    func cancel() {
        completion = nil
        close()
    }
    private func close() {
        token = UUID()
        if let input = session?.inputStream {
            input.delegate = nil; input.close(); input.remove(from: .main, forMode: .common)
        }
        if let output = session?.outputStream {
            output.delegate = nil; output.close(); output.remove(from: .main, forMode: .common)
        }
        session = nil; incoming.removeAll(); outgoing.removeAll(); offset = 0
    }
    private func finish(_ address: String?, _ detail: String) {
        let callback = completion
        completion = nil; close()
        callback?(address, detail)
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
                if let address = PowerIntent.sourceAddress(from: frame) {
                    finish(address, "EA: source address received"); return
                }
            }
        }
    }
}
