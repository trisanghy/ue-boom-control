import SwiftUI
import UIKit
import ImageIO

// A local native touch surface owns speaker gestures. It does not cover the
// system volume slider, popup controls, or the rest of the scroll view.
struct SpeakerInteraction: View {
    let image: UIImage?
    let asset: String
    let width: CGFloat
    let height: CGFloat
    let dimmed: Bool
    let expanded: Bool
    let enabled: Bool
    let onTap: () -> Void
    let onHold: () -> Void
    let onSwipe: () -> Void
    @State private var pressed = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var body: some View {
        Group {
            if let image = image { Image(uiImage: image).resizable().scaledToFit() }
            else { Image(asset).resizable().scaledToFit() }
        }
        .frame(width: width, height: height)
        .saturation(dimmed ? 0 : 1)
        .brightness(dimmed ? -0.10 : 0)
        .scaleEffect(pressed && !reduceMotion ? 0.975 : 1)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.11), value: pressed)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: dimmed)
        .overlay {
            SpeakerTouchSurface(expanded: expanded, enabled: enabled, onPress: { pressed = $0 },
                                onTap: onTap, onHold: onHold, onSwipe: onSwipe)
                .accessibilityHidden(true)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Loa, chạm bật, giữ một giây tắt")
        .accessibilityIdentifier("speaker-artwork")
        .accessibilityAction(named: Text("Bật loa"), onTap)
        .accessibilityAction(named: Text("Tắt loa"), onHold)
        .accessibilityAction(named: Text(expanded ? "Về giao diện chính" : "Mở giao diện mở rộng"), onSwipe)
        .frame(maxWidth: .infinity)
        .onDisappear { pressed = false }
    }
}

private struct SpeakerTouchSurface: UIViewRepresentable {
    let expanded: Bool
    let enabled: Bool
    let onPress: (Bool) -> Void
    let onTap: () -> Void
    let onHold: () -> Void
    let onSwipe: () -> Void

    final class TouchView: UIView {
        var onPress: ((Bool) -> Void)?
        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) { onPress?(true); super.touchesBegan(touches, with: event) }
        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { onPress?(false); super.touchesEnded(touches, with: event) }
        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { onPress?(false); super.touchesCancelled(touches, with: event) }
        override func didMoveToWindow() { super.didMoveToWindow(); if window == nil { onPress?(false) } }
    }
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: SpeakerTouchSurface
        var panStartedAtTop = false
        init(_ parent: SpeakerTouchSurface) { self.parent = parent }
        @objc func tapped(_ recognizer: UITapGestureRecognizer) {
            parent.onPress(false)
            if parent.enabled && recognizer.state == .ended { parent.onTap() }
        }
        @objc func held(_ recognizer: UILongPressGestureRecognizer) {
            if recognizer.state == .began && parent.enabled { parent.onPress(false); parent.onHold() }
            else if recognizer.state == .cancelled || recognizer.state == .ended || recognizer.state == .failed { parent.onPress(false) }
        }
        @objc func panned(_ recognizer: UIPanGestureRecognizer) {
            parent.onPress(false)
            if recognizer.state == .ended && parent.enabled {
                let delta = recognizer.translation(in: recognizer.view)
                if DashboardMetrics.shouldSwitch(dx: delta.x, dy: delta.y, expanded: parent.expanded, atTop: panStartedAtTop) { parent.onSwipe() }
            }
        }
        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard parent.enabled else { return false }
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return true }
            let v = pan.velocity(in: pan.view)
            var ancestor = pan.view?.superview
            var atTop = true
            while let view = ancestor {
                if let scroll = view as? UIScrollView { atTop = scroll.contentOffset.y <= -scroll.adjustedContentInset.top + 8; break }
                ancestor = view.superview
            }
            panStartedAtTop = atTop
            return DashboardMetrics.canStartSwipe(dx: v.x, dy: v.y, expanded: parent.expanded, atTop: atTop)
        }
        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
            gestureRecognizer is UIPanGestureRecognizer && other is UIPanGestureRecognizer && other.view is UIScrollView
        }
    }
    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIView(context: Context) -> TouchView {
        let view = TouchView()
        view.backgroundColor = .clear
        view.isAccessibilityElement = false
        view.isMultipleTouchEnabled = false
        view.onPress = onPress
        let c = context.coordinator
        let tap = UITapGestureRecognizer(target: c, action: #selector(Coordinator.tapped(_:)))
        let hold = UILongPressGestureRecognizer(target: c, action: #selector(Coordinator.held(_:)))
        hold.minimumPressDuration = 1; hold.allowableMovement = 12
        let pan = UIPanGestureRecognizer(target: c, action: #selector(Coordinator.panned(_:)))
        pan.maximumNumberOfTouches = 1
        tap.require(toFail: hold); tap.require(toFail: pan)
        for recognizer in [tap as UIGestureRecognizer, hold, pan] {
            recognizer.delegate = c
            recognizer.delaysTouchesBegan = false
            view.addGestureRecognizer(recognizer)
        }
        return view
    }
    func updateUIView(_ view: TouchView, context: Context) {
        context.coordinator.parent = self
        view.onPress = onPress
        view.isUserInteractionEnabled = enabled
    }
}

enum SpeakerImageDecoder {
    // Decode the verified original on a worker. The actual PNG dimensions
    // are retained; no lazy main-thread image decompression on first draw.
    static func decode(_ data: Data) -> UIImage? {
        autoreleasepool {
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let cg = CGImageSourceCreateImageAtIndex(source, 0,
                      [kCGImageSourceShouldCache: true, kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
            else { return nil }
            return UIImage(cgImage: cg)
        }
    }
}
