import Foundation

enum DashboardMetrics {
    static func canvasWidth(available: CGFloat, percent: Int, expanded: Bool) -> CGFloat {
        let size = [100, 125, 135, 150, 170].contains(percent) ? percent : 125
        let preferred = expanded ? 220 * CGFloat(size) / 125 : 180 * CGFloat(size) / 100
        return max(0, min(preferred.rounded(), available))
    }
    static func canStartSwipe(dx: CGFloat, dy: CGFloat, expanded: Bool, atTop: Bool) -> Bool {
        abs(dy) > abs(dx) * 1.5 && (expanded ? dy < 0 : atTop && dy > 0)
    }
    static func shouldSwitch(dx: CGFloat, dy: CGFloat, expanded: Bool, atTop: Bool) -> Bool {
        canStartSwipe(dx: dx, dy: dy, expanded: expanded, atTop: atTop) && abs(dy) >= (expanded ? 130 : 65)
    }
    static func legacyHeight(width: CGFloat) -> CGFloat { width * 248.4 / 180 }
}
