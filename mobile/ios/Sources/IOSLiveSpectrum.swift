import SwiftUI
import AVFoundation

// Foreground microphone spectrum. No recording, upload or capture of other apps' audio.
final class IOSMicSpectrum: ObservableObject {
    @Published private(set) var levels = Array(repeating: 0.0, count: 48)
    @Published private(set) var active = false
    @Published private(set) var opening = false
    @Published private(set) var status = "Đã dừng"
    private var engine: AVAudioEngine?
    private var token = UUID()
    private var previousCategory: AVAudioSession.Category?
    private var previousMode: AVAudioSession.Mode = .default
    private var previousOptions: AVAudioSession.CategoryOptions = []
    func start() {
        guard !active, !opening else { return }
        opening = true
        let generation = UUID(); token = generation; status = "Đang xin quyền micro"
        AVAudioSession.sharedInstance().requestRecordPermission { [weak self] granted in
            DispatchQueue.main.async {
                guard let self = self, self.token == generation else { return }
                guard granted else { self.opening = false; self.status = "Chưa cấp quyền micro"; return }
                self.open(generation)
            }
        }
    }
    private func open(_ generation: UUID) {
        let session = AVAudioSession.sharedInstance(), audio = AVAudioEngine()
        previousCategory = session.category; previousMode = session.mode; previousOptions = session.categoryOptions
        do {
            try session.setCategory(.playAndRecord, mode: .default, options: [.allowBluetoothA2DP, .defaultToSpeaker, .mixWithOthers])
            try session.setActive(true)
            let input = audio.inputNode, format = input.outputFormat(forBus: 0)
            guard format.sampleRate > 0, format.channelCount > 0 else { stop(); status = "Không có đầu vào micro"; return }
            input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
                guard let channel = buffer.floatChannelData?[0] else { return }
                let n = min(Int(buffer.frameLength),1024)
                guard n >= 32 else { return }
                let values = Self.bands(Array(UnsafeBufferPointer(start: channel, count: n)), rate: format.sampleRate)
                DispatchQueue.main.async {
                    guard let self = self, self.active, self.token == generation else { return }
                    self.levels = zip(self.levels, values).map { old,new in old + (new-old)*(new > old ? 0.45 : 0.18) }
                }
            }
            engine = audio; audio.prepare(); try audio.start()
            active = true; opening = false; status = "Micro trực tiếp · có thể thu âm môi trường"
        } catch { stop(); status = "Không mở được micro: " + error.localizedDescription }
    }
    func stop() {
        token = UUID()
        if let audio = engine { audio.inputNode.removeTap(onBus: 0); audio.stop() }
        engine = nil; active = false; opening = false; levels = Array(repeating: 0, count: 48); status = "Đã dừng"
        if let category = previousCategory {
            try? AVAudioSession.sharedInstance().setCategory(category, mode: previousMode, options: previousOptions)
            try? AVAudioSession.sharedInstance().setActive(true)
        }
        previousCategory = nil
    }
    static func bands(_ samples: [Float], rate: Double) -> [Double] {
        var n = 1
        while n*2 <= min(samples.count,1024) { n *= 2 }
        guard n >= 32, rate > 0 else { return Array(repeating: 0, count: 48) }
        var re = [Double](repeating: 0, count: n)
        var im = [Double](repeating: 0, count: n)
        let windowStep: Double = (2.0 * Double.pi) / Double(n - 1)
        for i in 0..<n {
            let angle: Double = windowStep * Double(i)
            let window: Double = 0.5 - 0.5 * cos(angle)
            re[i] = Double(samples[i]) * window
        }
        var j = 0
        for i in 1..<n {
            var bit = n/2
            while j & bit != 0 { j ^= bit; bit /= 2 }
            j ^= bit
            if i < j { re.swapAt(i,j) }
        }
        var len = 2
        while len <= n {
            for base in stride(from:0,to:n,by:len) {
                for k in 0..<len/2 {
                    let a = base+k, b = a+len/2, angle = -2*Double.pi*Double(k)/Double(len)
                    let wr = cos(angle), wi = sin(angle)
                    let r = re[b]*wr-im[b]*wi, q = re[b]*wi+im[b]*wr
                    re[b] = re[a]-r; im[b] = im[a]-q; re[a] += r; im[a] += q
                }
            }
            len *= 2
        }
        let high: Double = min(16000.0, rate / 2.0)
        guard high > 60.0 else { return [Double](repeating: 0, count: 48) }
        let ratio: Double = high / 60.0
        let hzToBin: Double = Double(n) / rate
        let maxBin: Int = n / 2 - 1
        let amplitudeScale: Double = 4.0 / Double(n)
        var result = [Double](repeating: 0, count: 48)
        for band in 0..<48 {
            let lowFraction: Double = Double(band) / 48.0
            let highFraction: Double = Double(band + 1) / 48.0
            let lo: Double = 60.0 * pow(ratio, lowFraction)
            let hi: Double = 60.0 * pow(ratio, highFraction)
            let lowBin: Int = Int(lo * hzToBin)
            let highBin: Int = Int(ceil(hi * hzToBin))
            let first: Int = max(1, min(maxBin, lowBin))
            let last: Int = max(first, min(maxBin, highBin))
            var peak: Double = 0
            for bin in first...last {
                let magnitude: Double = hypot(re[bin], im[bin])
                peak = max(peak, magnitude * amplitudeScale)
            }
            let decibels: Double = 20.0 * log10(max(1e-8, peak))
            let normalized: Double = (decibels + 65.0) / 65.0
            result[band] = min(1.0, max(0.0, normalized))
        }
        return result
    }
}
struct IOSLiveSpectrum: View {
    let tint: Color
    @StateObject private var mic = IOSMicSpectrum()
    @AppStorage("ios.spectrum.style") private var style = 0
    @Environment(\.scenePhase) private var phase
    private let names = ["Cột bo tròn","LED phân đoạn","Chấm nhảy","Cột giữ đỉnh","Sóng cong","Cột đầu chấm","Kim phổ","Cột xen kẽ","Bậc thang","Dải ngang","Cột RGB","Chấm RGB"]
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Picker("Hiệu ứng", selection: $style) { ForEach(names.indices,id: \.self) { Text(names[$0]).tag($0) } }.pickerStyle(.menu)
            Canvas { ctx,size in
                let step = size.width/48
                let h = size.height
                if style == 4 || style == 8 {
                    var path = Path()
                    for i in 0..<48 {
                        let x = CGFloat(i)*step+step/2, y = h*(1-CGFloat(mic.levels[i]))
                        if i == 0 { path.move(to: CGPoint(x:x,y:y)) }
                        else if style == 8 { path.addLine(to: CGPoint(x:x,y:h*(1-CGFloat(mic.levels[i-1])))); path.addLine(to: CGPoint(x:x,y:y)) }
                        else { path.addLine(to:CGPoint(x:x,y:y)) }
                    }
                    ctx.stroke(path,with:.color(tint),lineWidth:2)
                } else {
                    for i in 0..<48 {
                        let x = CGFloat(i)*step, level = CGFloat(mic.levels[i]), height = level*h
                        let color = style >= 10 ? Color(hue: Double(i)/48,saturation:0.85,brightness:1) : tint
                        let width = max(1,step*0.62)
                        if style == 1 {
                            for j in 0..<Int(level*9) { ctx.fill(Path(CGRect(x:x,y:h-CGFloat(j+1)*h/9,width:width,height:max(1,h/9-2))),with:.color(color)) }
                        } else if style == 2 || style == 11 {
                            if level > 0.01 { ctx.fill(Path(ellipseIn:CGRect(x:x,y:max(0,h-height),width:width,height:width)),with:.color(color)) }
                        } else if style == 9 {
                            if i % 6 == 0 { ctx.fill(Path(CGRect(x:size.width*(1-level)/2,y:CGFloat(i/6)*h/8,width:size.width*level,height:h/10)),with:.color(color)) }
                        } else {
                            let y = style == 7 ? (i%2 == 0 ? h/2-height/2 : h/2) : h-height
                            let bh = style == 7 ? height/2 : height
                            ctx.fill(Path(roundedRect:CGRect(x:x,y:y,width:style == 6 ? 1 : width,height:bh),cornerRadius:width/3),with:.color(color))
                            if (style == 3 || style == 5) && level > 0.01 { ctx.fill(Path(ellipseIn:CGRect(x:x,y:max(0,y-2),width:width,height:3)),with:.color(color)) }
                        }
                    }
                }
            }.frame(height:100)
            Button(mic.active || mic.opening ? "Dừng spectrum" : "Bật spectrum micro") { if mic.active || mic.opening { mic.stop() } else { mic.start() } }.buttonStyle(.bordered)
            Text(mic.status).font(.caption).foregroundStyle(.secondary)
            Text("iOS không cung cấp phổ âm thanh của ứng dụng phát nhạc khác. Micro chỉ hoạt động khi mở màn hình này; có thể làm thay đổi đầu ra Bluetooth.").font(.caption2).foregroundStyle(.secondary)
        }.onDisappear { mic.stop() }.onChange(of: phase) { if $0 != .active { mic.stop() } }
    }
}
