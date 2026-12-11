"""Build both mobile catalogs from the exact approved macOS artwork revision."""
import io, json, pathlib, re, subprocess, sys
from PIL import Image
root = pathlib.Path(__file__).resolve().parent.parent
source = (root / "ue-boom-control/Sources/Main.swift").read_text()
ids = re.findall(r'"([^"]+)"', re.search(r'static let ids = \[(.*?)\]', source).group(1))
revision = re.search(r'static let revision = "([0-9a-f]+)"', source).group(1)
assert len(ids) == len(set(ids)) == 20
entries = {}
for m in re.finditer(r'\.init\(id: "([^"]+)", name: "([^"]+)", localName: "([^"]+)", fabric: 0x([0-9a-f]+), cap: 0x([0-9a-f]+), button: 0x([0-9a-f]+), group:', source):
    ident, name, local, fabric, cap, button = m.groups()
    entries[ident] = dict(id=ident,name=name,fabric=fabric,cap=cap)
catalog = [entries[i] for i in ids]
# The approved artwork revision lives in the original macOS repository.
artwork_origin = "https://github.com/trisanghy/trisanghy.github.io.git"
subprocess.run(["git","fetch","--depth=1",artwork_origin,revision],cwd=root,check=True)
fetched_revision = subprocess.check_output(["git","rev-parse","FETCH_HEAD"],cwd=root,text=True).strip()
if fetched_revision != revision:
    raise RuntimeError(f"Artwork revision mismatch: {fetched_revision} != {revision}")
ios = root/"mobile/ios/Sources/Assets.xcassets"
android = root/"mobile/android/app/src/main/assets/speakers"
android.mkdir(parents=True,exist_ok=True)
for item in catalog:
    ident = item["id"]
    data = subprocess.check_output(["git","show","FETCH_HEAD:ue-boom-control/assets/approved/v1/full/"+ident+".png"],cwd=root)
    with Image.open(io.BytesIO(data)) as original:
        assert original.format == "PNG"
        image = original.convert("RGBA")
        image.thumbnail((768,768), Image.Resampling.LANCZOS)
        assert image.getchannel("A").getextrema()[0] < 255
        image.save(android/(ident+".png"), optimize=True)
    # Use checked-in macOS thumbnail for gallery instead of decoding large images.
    thumb = root/"ue-boom-control/assets/approved/v1/thumbnails"/(ident+".png")
    with Image.open(thumb) as original:
        assert original.format == "PNG"
        original.convert("RGBA").save(android/(ident+"-thumb.png"), optimize=True)
    for suffix in ("","-thumb"):
        key = "speaker-"+ident+suffix
        dest = ios/(key+".imageset")
        dest.mkdir(parents=True, exist_ok=True)
        (dest/"image.png").write_bytes((android/(ident+suffix+".png")).read_bytes())
        (dest/"Contents.json").write_text(json.dumps({"images":[{"filename":"image.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}))
(android/"catalog.json").write_text(json.dumps(catalog,ensure_ascii=False))
swift = 'import SwiftUI\nstruct SpeakerFinish: Identifiable {\n    let id: String\n    let name: String\n    let fabric: UInt32\n    let cap: UInt32\n    var tint: Color { Color(red: Double((fabric >> 16) & 255)/255, green: Double((fabric >> 8) & 255)/255, blue: Double(fabric & 255)/255) }\n    static let all: [Self] = [\n'
for item in catalog:
    swift += '        .init(id: '+json.dumps(item["id"])+', name: '+json.dumps(item["name"])+', fabric: 0x'+item["fabric"]+', cap: 0x'+item["cap"]+'),\n'
swift += '    ]\n    static func resolve(_ id: String) -> Self { all.first { $0.id == id } ?? all[0] }\n}\n'
(root/"mobile/ios/Sources/SpeakerCatalog.swift").write_text(swift)
print("Verified and generated",len(catalog),"approved macOS artwork variants, revision",revision)
