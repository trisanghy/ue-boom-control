"""Build Android and iOS previews from the same versioned 20 PNGs as macOS."""
import io, json, pathlib, re, subprocess, hashlib, shutil
from PIL import Image, ImageFilter, ImageOps, ImageEnhance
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
# Fetch the reference used by the installed apps. iOS CI also reads its fixture from FETCH_HEAD.
art = root / "ue-boom-control/assets/approved/v1"
subprocess.run(["git", "fetch", "--depth=1", "origin", "artwork-" + revision], cwd=root, check=True)
subprocess.run(["git", "diff", "--exit-code", "--quiet", "FETCH_HEAD", "--",
                art / "full", art / "thumbnails"], cwd=root, check=True)
manifest = json.loads((art / "full/manifest.json").read_text())
grade = manifest["referenceGrade"]
assert manifest["ids"] == ids and set(grade["fullSha256"]) == set(ids)
assert (art / "thumbnails/REVISION").read_text().strip() == grade["revision"] == revision
assert hashlib.sha1("".join(i+" "+grade["fullSha256"][i]+"\n" for i in ids).encode()).hexdigest() == revision
ios = root/"mobile/ios/Sources/Assets.xcassets"
android = root/"mobile/android/app/src/main/assets/speakers"
android.mkdir(parents=True,exist_ok=True)
shutil.rmtree(android / "original", ignore_errors=True)  # Never bundle originals in Android APK.
for rawset in ios.glob("original-speaker-*.dataset"):
    shutil.rmtree(rawset)  # Remove stale full-resolution iOS assets on incremental builds.
for item in catalog:
    ident = item["id"]
    data = (art / "full" / (ident + ".png")).read_bytes()
    with Image.open(io.BytesIO(data)) as original:
        assert original.format == "PNG"
        item["originalWidth"], item["originalHeight"] = original.size
        item["originalSha256"] = hashlib.sha256(data).hexdigest()
        assert item["originalSha256"] == grade["fullSha256"][ident]
        item["originalBytes"] = len(data)
        # Both platforms bundle the same lightweight preview and fetch one original on demand.
        image = original.convert("RGBA")
        image.thumbnail((768,768), Image.Resampling.LANCZOS)
        assert image.getchannel("A").getextrema()[0] < 255
        image.save(android/(ident+".png"), optimize=True)
        # macOS pre-migration themedBackground: aspect-fill artwork, 114%
        # zoom, 42pt blur, 35% opacity. Bake blur once at 1x mobile size;
        # Android stretches/crops this tiny layer behind the fixed viewport.
        width, height = 360, 780
        zoom = ImageOps.fit(image, (round(width*1.14), round(height*1.14)), method=Image.Resampling.LANCZOS)
        x, y = (zoom.width-width)//2, (zoom.height-height)//2
        zoom = zoom.crop((x,y,x+width,y+height))
        if ident in {"love","sunset","berry-pink","ultraviolet"}:
            zoom = ImageEnhance.Color(zoom).enhance(0.75)
        zoom = zoom.filter(ImageFilter.GaussianBlur(42))
        zoom.save(android/(ident+"-backdrop.png"), optimize=True)
        assert zoom.size == (width,height)
    # Reuse the exact macOS gallery PNG on both mobile platforms.
    shutil.copyfile(art / "thumbnails" / (ident + ".png"), android / (ident + "-thumb.png"))
    for suffix in ("","-thumb","-backdrop"):
        key = "speaker-"+ident+suffix
        dest = ios/(key+".imageset")
        dest.mkdir(parents=True, exist_ok=True)
        preview = (android/(ident+suffix+".png")).read_bytes()
        (dest/"image.png").write_bytes(preview)
        assert (dest/"image.png").read_bytes() == preview
        (dest/"Contents.json").write_text(json.dumps({"images":[{"filename":"image.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}))
(android/"catalog.json").write_text(json.dumps(catalog,ensure_ascii=False))
(android/"artwork-revision.txt").write_text(revision)
swift = 'import SwiftUI\nstruct SpeakerFinish: Identifiable {\n    let id: String\n    let name: String\n    let fabric: UInt32\n    let cap: UInt32\n    var tint: Color { Color(red: Double((fabric >> 16) & 255)/255, green: Double((fabric >> 8) & 255)/255, blue: Double(fabric & 255)/255) }\n    static let all: [Self] = [\n'
for item in catalog:
    swift += '        .init(id: '+json.dumps(item["id"])+', name: '+json.dumps(item["name"])+', fabric: 0x'+item["fabric"]+', cap: 0x'+item["cap"]+'),\n'
swift += '    ]\n    static func resolve(_ id: String) -> Self { all.first { $0.id == id } ?? all[0] }\n}\n'
(root/"mobile/ios/Sources/SpeakerCatalog.swift").write_text(swift)
assert not list(ios.glob("original-speaker-*.dataset"))
for item in catalog:
    for suffix in ("", "-thumb", "-backdrop"):
        name = item["id"] + suffix
        assert (ios/("speaker-"+name+".imageset")/"image.png").read_bytes() == (android/(name+".png")).read_bytes()
print("Verified",len(catalog),"original PNGs; both platforms use byte-identical lightweight previews, revision",revision)
