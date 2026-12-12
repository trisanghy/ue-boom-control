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
