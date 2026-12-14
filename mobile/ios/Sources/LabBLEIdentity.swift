import Foundation
// APK classes4.dex: LegacyBLEDevice.getColorADK3/4 interprets the first byte as high byte.
enum LabBLEIdentity {
    struct Finish {
        let model: String
        let color: String
        let artwork: String?
    }
    static let catalog: [Int: Finish] = [
        0x3: Finish(model: "BOOM", color: "White", artwork: nil),
        0x4: Finish(model: "BOOM", color: "Pink", artwork: nil),
        0x5: Finish(model: "BOOM", color: "Red", artwork: nil),
        0x6: Finish(model: "BOOM", color: "Blue", artwork: nil),
        0x7: Finish(model: "BOOM", color: "Black", artwork: nil),
        0x8: Finish(model: "BOOM", color: "Moss", artwork: nil),
        0x1b: Finish(model: "BOOM", color: "Blue Steel", artwork: nil),
        0x1d: Finish(model: "BOOM", color: "Aqua", artwork: nil),
        0x1e: Finish(model: "BOOM", color: "Citrus", artwork: nil),
        0x1f: Finish(model: "BOOM", color: "Orchid", artwork: nil),
        0x30: Finish(model: "MEGABOOM", color: "Black Black Blue", artwork: nil),
        0x31: Finish(model: "MEGABOOM", color: "Blue Blue Red", artwork: nil),
        0x32: Finish(model: "MEGABOOM", color: "Red Red White", artwork: nil),
        0x33: Finish(model: "MEGABOOM", color: "Purple Purple Blue", artwork: nil),
        0x3f: Finish(model: "MEGABOOM", color: "Peat Monster", artwork: nil),
        0x60: Finish(model: "BOOM 2", color: "Black Black White", artwork: nil),
        0x61: Finish(model: "BOOM 2", color: "White White Black", artwork: nil),
        0x62: Finish(model: "BOOM 2", color: "Teal Green Yellow", artwork: nil),
        0x63: Finish(model: "BOOM 2", color: "Violet Orange Yellow", artwork: nil),
        0x64: Finish(model: "BOOM 2", color: "Red Pink Blue", artwork: nil),
        0x65: Finish(model: "BOOM 2", color: "Blue Teal Red", artwork: nil),
        0x66: Finish(model: "BOOM 2", color: "Purple Black White", artwork: nil),
        0x82: Finish(model: "BOOM 2", color: "Peat Monster", artwork: nil),
        0x110: Finish(model: "BOOM 3", color: "Night", artwork: "night"),
        0x111: Finish(model: "BOOM 3", color: "Forest", artwork: "forest"),
        0x112: Finish(model: "BOOM 3", color: "Lagoon", artwork: "lagoon"),
        0x113: Finish(model: "BOOM 3", color: "Ultraviolet", artwork: "ultraviolet"),
        0x114: Finish(model: "BOOM 3", color: "Sunset", artwork: "sunset"),
        0x115: Finish(model: "BOOM 3", color: "Seashell", artwork: "peach"),
        0x116: Finish(model: "MEGABOOM 3", color: "Night", artwork: nil),
        0x117: Finish(model: "MEGABOOM 3", color: "Forest", artwork: nil),
        0x118: Finish(model: "MEGABOOM 3", color: "Lagoon", artwork: nil),
        0x119: Finish(model: "MEGABOOM 3", color: "Ultraviolet", artwork: nil),
        0x11a: Finish(model: "MEGABOOM 3", color: "Sunset", artwork: nil),
        0x11b: Finish(model: "MEGABOOM 3", color: "Seashell", artwork: nil),
        0x11c: Finish(model: "BOOM 3", color: "Denim", artwork: nil),
        0x11d: Finish(model: "BOOM 3", color: "Cloud", artwork: nil),
        0x11e: Finish(model: "MEGABOOM 3", color: "Denim", artwork: nil),
        0x11f: Finish(model: "MEGABOOM 3", color: "Cloud", artwork: nil),
        0x100: Finish(model: "MEGABLAST", color: "Pale Grey", artwork: nil),
        0x101: Finish(model: "MEGABLAST", color: "Super Lemon", artwork: nil),
        0x102: Finish(model: "MEGABLAST", color: "Deep Sea", artwork: nil),
        0x103: Finish(model: "MEGABLAST", color: "Tibetan Red", artwork: nil),
        0x104: Finish(model: "MEGABLAST", color: "True Blue", artwork: nil),
        0x105: Finish(model: "MEGABLAST", color: "Graphite", artwork: nil),
        0x106: Finish(model: "BLAST", color: "Pale Grey", artwork: nil),
        0x107: Finish(model: "BLAST", color: "Super Lemon", artwork: nil),
        0x108: Finish(model: "BLAST", color: "Deep Sea", artwork: nil),
        0x109: Finish(model: "BLAST", color: "Tibetan Red", artwork: nil),
        0x10a: Finish(model: "BLAST", color: "True Blue", artwork: nil),
        0x10b: Finish(model: "BLAST", color: "Graphite", artwork: nil),
        0x425: Finish(model: "HYPERBOOM", color: "Black", artwork: nil),
        0x43c: Finish(model: "HYPERBOOM", color: "White", artwork: nil),
        0x43d: Finish(model: "EPICBOOM", color: "Charcoal Black", artwork: nil),
        0x43e: Finish(model: "EPICBOOM", color: "Cotton White", artwork: nil),
        0x43f: Finish(model: "EPICBOOM", color: "Deep Green", artwork: nil),
        0x440: Finish(model: "EVERBOOM", color: "Charcoal Black", artwork: nil),
        0x441: Finish(model: "EVERBOOM", color: "Cobalt Blue", artwork: nil),
        0x442: Finish(model: "EVERBOOM", color: "Raspberry", artwork: nil),
        0x443: Finish(model: "EVERBOOM", color: "Lilac", artwork: nil),
        0x444: Finish(model: "EVERBOOM", color: "White SKU", artwork: nil),
        0x455: Finish(model: "MEGABOOM 4", color: "Charcoal Black White", artwork: nil),
        0x456: Finish(model: "MEGABOOM 4", color: "Cotton White Lipstick Red", artwork: nil),
        0x457: Finish(model: "MEGABOOM 4", color: "Midnight Blue Turquoise", artwork: nil),
        0x458: Finish(model: "MEGABOOM 4", color: "Raspberry Hot Red", artwork: nil),
        0x459: Finish(model: "MEGABOOM 4", color: "Lilac Lime", artwork: nil),
        0x46a: Finish(model: "BOOM 4", color: "Charcoal Black White", artwork: nil),
        0x46b: Finish(model: "BOOM 4", color: "Cotton White Lipstick Red", artwork: nil),
        0x46c: Finish(model: "BOOM 4", color: "Midnight Blue Turquoise", artwork: nil),
        0x46d: Finish(model: "BOOM 4", color: "Raspberry Hot Red", artwork: nil),
        0x46e: Finish(model: "BOOM 4", color: "Lilac Lime", artwork: nil)
    ]
    static func code(_ data: Data) -> Int? {
        let b = Array(data)
        guard let first = b.first else { return nil }
        guard b.count <= 2 else { return nil }
        let n = b.count == 2 ? (Int(first) << 8) | Int(b[1]) : Int(first)
        return catalog[n] == nil ? nil : n
    }
    static func name(_ data: Data) -> String? {
        let bytes = Data(data.prefix(while: { $0 != 0 }))
        guard let value = String(data: bytes, encoding: .utf8), !value.isEmpty,
              value.unicodeScalars.allSatisfy({ !CharacterSet.controlCharacters.contains($0) }) else { return nil }
        return value
    }
}
