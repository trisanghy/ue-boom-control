"""Emit iOS-only Swift metadata from the verified shared build catalog."""
import json
from pathlib import Path

root = Path(__file__).resolve().parent.parent
assets = root / "android/app/src/main/assets/speakers"
entries = json.loads((assets / "catalog.json").read_text())
revision = (assets / "artwork-revision.txt").read_text().strip()
assert len(revision) == 40 and all(c in "0123456789abcdef" for c in revision)
assert len(entries) == len({e["id"] for e in entries}) == 20
lines = ["import Foundation", "enum OriginalArtworkCatalog {", '    static let revision = "' + revision + '"', "    static let entries: [OriginalArtworkEntry] = ["]
for e in entries:
    assert all(c.isascii() and (c.isalnum() or c == "-") for c in e["id"])
    assert len(e["originalSha256"]) == 64
    lines.append('        .init(id: "' + e["id"] + '", originalWidth: ' + str(e["originalWidth"]) + ', originalHeight: ' + str(e["originalHeight"]) + ', originalBytes: ' + str(e["originalBytes"]) + ', originalSha256: "' + e["originalSha256"] + '"),')
lines.extend(["    ]", "}"])
(root / "ios/Sources/OriginalArtworkCatalog.swift").write_text("\n".join(lines) + "\n")
