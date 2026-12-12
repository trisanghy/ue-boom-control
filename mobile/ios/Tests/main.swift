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
