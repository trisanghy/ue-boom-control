import SwiftUI

struct MobileBatteryChart: View {
    let samples: [BatteryObservation]
    let percent: Int?
    let tint: Color
    @State private var range = 24
    @State private var window: BatteryChartWindow?
    @GestureState private var magnification: CGFloat = 1
    @GestureState private var drag: CGFloat = 0

    var body: some View {
        let now = Date()
        let history = BatteryHistoryPolicy.retained(samples, now: now)
        let selected = history.filter { now.timeIntervalSince($0.at) <= Double(range)*3600 }
        let forecast = BatteryHistoryPolicy.trendHours(history, now: now)
        let first = selected.first?.at ?? now
        let last = selected.last
        let beginning = max(now.addingTimeInterval(-Double(range)*3600),min(first,now.addingTimeInterval(-3600)))
        let projected = last.flatMap { sample in forecast.map { sample.at.addingTimeInterval($0*3600) } } ?? now
        let full = BatteryChartWindow(start:beginning,end:max(now,projected))
        let curves = BatteryTrendCurve.segments(selected)
        return VStack(alignment:.leading,spacing:8) {
            HStack {
                Text("Lịch sử pin").font(.headline)
                Spacer()
                Text(percent.map { "\($0)%" } ?? "—").font(.headline.monospacedDigit())
            }
            HStack(spacing:6) {
                ForEach([6,24,168],id:\.self) { hours in
                    Button {
                        range = hours; window = nil
                    } label: {
                        Text(hours == 168 ? "7 ngày" : "\(hours) giờ")
                            .font(.subheadline).frame(maxWidth:.infinity).padding(.vertical,10)
                            .foregroundStyle(range == hours ? Color.black : Color.white)
                            .background(range == hours ? tint : Color.white.opacity(0.08),in:RoundedRectangle(cornerRadius:10))
                    }.buttonStyle(.plain)
                }
            }
            if selected.isEmpty {
                Text("Chưa có dữ liệu pin trong khoảng này").font(.caption).foregroundStyle(.secondary).frame(maxWidth:.infinity,minHeight:120)
            } else {
                GeometryReader { geometry in
                    let width = max(1,geometry.size.width-32)
                    let base = (window ?? full).bounded(to:full)
                    let axis = base.zoom(Double(magnification),within:full).pan(-Double(drag/width),within:full)
                    VStack(spacing:4) {
                        HStack(spacing:5) {
                            VStack {
                                ForEach([100,75,50,25,0],id:\.self) { level in
                                    Text("\(level)%").font(.system(size:9)).foregroundStyle(.secondary)
                                    if level != 0 { Spacer(minLength:0) }
                                }
                            }.frame(width:27)
                            Canvas { context,size in
                                func x(_ date:Date)->CGFloat { size.width*CGFloat(date.timeIntervalSince(axis.start)/axis.span) }
                                func y(_ value:Double)->CGFloat { size.height*(1-CGFloat(value/100)) }
                                for level in [0,25,50,75,100] {
                                    var grid = Path()
                                    grid.move(to:CGPoint(x:0,y:y(Double(level))))
                                    grid.addLine(to:CGPoint(x:size.width,y:y(Double(level))))
                                    context.stroke(grid,with:.color(.white.opacity(0.15)),lineWidth:1)
                                }
                                var line = Path()
                                var previous:Date? = nil
                                for s in curves where s.end.at >= axis.start && s.start.at <= axis.end {
                                    let x0=x(s.start.at),x1=x(s.end.at),dx=(x1-x0)/3
                                    if previous != s.start.at { line.move(to:CGPoint(x:x0,y:y(Double(s.start.percent)))) }
                                    line.addCurve(to:CGPoint(x:x1,y:y(Double(s.end.percent))),
                                        control1:CGPoint(x:x0+dx,y:y(s.c1)),control2:CGPoint(x:x1-dx,y:y(s.c2)))
                                    previous=s.end.at
                                }
                                context.stroke(line,with:.color(tint),style:StrokeStyle(lineWidth:2,lineCap:.round,lineJoin:.round))
                                if selected.count == 1, let point=last {
                                    context.fill(Path(ellipseIn:CGRect(x:x(point.at)-2,y:y(Double(point.percent))-2,width:4,height:4)),with:.color(tint))
                                }
                                if let point=last, projected > now, forecast != nil {
                                    var predicted=Path()
                                    predicted.move(to:CGPoint(x:x(point.at),y:y(Double(point.percent))))
                                    predicted.addLine(to:CGPoint(x:x(projected),y:y(0)))
                                    context.stroke(predicted,with:.color(tint.opacity(0.55)),style:StrokeStyle(lineWidth:1.8,dash:[4,3]))
                                }
                            }.clipped()
                        }.padding(.vertical,5)
                        HStack {
                            Text(axis.start.formatted(date:.numeric,time:.shortened))
                            Spacer()
                            Text(axis.end.formatted(date:.numeric,time:.shortened))
                        }.font(.system(size:9)).foregroundStyle(.secondary).padding(.leading,32)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture(count:2) { window=nil }
                    .simultaneousGesture(MagnificationGesture().updating($magnification) { value,state,_ in state=value }
                        .onEnded { value in window=base.zoom(Double(value),within:full) })
                    .simultaneousGesture(DragGesture(minimumDistance:12).updating($drag) { value,state,_ in
                        if base.span < full.span && abs(value.translation.width)>abs(value.translation.height) { state=value.translation.width }
                    }.onEnded { value in
                        if base.span < full.span && abs(value.translation.width)>abs(value.translation.height) {
                            window=base.pan(-Double(value.translation.width/width),within:full)
                        }
                    })
                }.frame(height:180)
                Text("Chụm để zoom · Kéo ngang · Chạm đúp để đặt lại").font(.caption2).foregroundStyle(.secondary)
            }
            if let hours=forecast { Text("Ước tính theo xu hướng % pin: \(hours,specifier:"%.1f") giờ").font(.caption.weight(.medium)) }
            else { Text("Chưa đủ dữ liệu dự báo theo % pin").font(.caption).foregroundStyle(.secondary) }
            if let hours = MobileBatteryAnalytics.chargeHours(history, now: now) { Text("Ước tính còn \(hours,specifier:"%.1f") giờ đến 100% theo xu hướng tăng").font(.caption) }
            if let rate = MobileBatteryAnalytics.trend(history, now: now, rising: false) { Text("Tốc độ giảm: \(rate,specifier:"%.1f") %/giờ").font(.caption) }
            Text("Điện áp / dòng loa: chưa hỗ trợ qua BLE").font(.caption2).foregroundStyle(.secondary)
        }.padding(12).background(.white.opacity(0.06),in:RoundedRectangle(cornerRadius:12))
    }
}
