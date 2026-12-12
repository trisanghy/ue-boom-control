import Foundation

enum DashboardMetrics {
    static func canvasWidth(available: CGFloat, percent: Int, expanded: Bool) -> CGFloat {
        let size = [100, 125, 135, 150, 170].contains(percent) ? percent : 125
        let preferred = expanded ? 220 * CGFloat(size) / 125 : 180 * CGFloat(size) / 100
        return max(0, min(preferred.rounded(), available))
    }
    static func legacyHeight(width: CGFloat) -> CGFloat { width * 248.4 / 180 }
}
