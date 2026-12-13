"""Build mobile catalogs from the verified artwork before patterned button retouch."""
import io, json, pathlib, re, subprocess, sys, hashlib, shutil
from PIL import Image, ImageFilter, ImageOps, ImageEnhance
root = pathlib.Path(__file__).resolve().parent.parent
source = (root / "ue-boom-control/Sources/Main.swift").read_text()
ids = re.findall(r'"([^"]+)"', re.search(r'static let ids = \[(.*?)\]', source).group(1))
mac_revision = re.search(r'static let revision = "([0-9a-f]+)"', source).group(1)
# Roll back the ten retouched patterns; the ten solid PNGs are byte-identical.
revision = "bdb0d43bb5a13a55db7a6c001ce9b9c00b023b2d"
assert len(ids) == len(set(ids)) == 20
entries = {}
for m in re.finditer(r'\.init\(id: "([^"]+)", name: "([^"]+)", localName: "([^"]+)", fabric: 0x([0-9a-f]+), cap: 0x([0-9a-f]+), button: 0x([0-9a-f]+), group:', source):
    ident, name, local, fabric, cap, button = m.groups()
    entries[ident] = dict(id=ident,name=name,fabric=fabric,cap=cap)
catalog = [entries[i] for i in ids]
# Use the immutable pre-retouch tag, not newly synthesized or patched artwork.
# Verify that this really is the predecessor of the currently approved Mac artwork.
current_grade = json.loads((root / "ue-boom-control/assets/approved/v1/full/manifest.json").read_text())["referenceGrade"]
assert current_grade["revision"] == mac_revision
assert current_grade["previousRevision"] == revision
subprocess.run(["git","fetch","--depth=1","origin","refs/tags/artwork-"+revision],cwd=root,check=True)
manifest_data = subprocess.check_output(["git","show","FETCH_HEAD:ue-boom-control/assets/approved/v1/full/manifest.json"],cwd=root)
grade = json.loads(manifest_data)["referenceGrade"]
assert grade["revision"] == revision
assert all(grade["fullSha256"][i] == current_grade["fullSha256"][i] for i in grade["solidIds"])
assert set(ids) - set(grade["solidIds"]) == set(current_grade["buttonCalibration"]["patternEdited"])
assert hashlib.sha1("".join(i+" "+grade["fullSha256"][i]+"\n" for i in ids).encode()).hexdigest() == revision
ios = root/"mobile/ios/Sources/Assets.xcassets"
android = root/"mobile/android/app/src/main/assets/speakers"
android.mkdir(parents=True,exist_ok=True)
shutil.rmtree(android / "original", ignore_errors=True)  # Never bundle originals in Android APK.
for item in catalog:
    ident = item["id"]
    data = subprocess.check_output(["git","show","FETCH_HEAD:ue-boom-control/assets/approved/v1/full/"+ident+".png"],cwd=root)
    with Image.open(io.BytesIO(data)) as original:
        assert original.format == "PNG"
        item["originalWidth"], item["originalHeight"] = original.size
        item["originalSha256"] = hashlib.sha256(data).hexdigest()
        assert item["originalSha256"] == grade["fullSha256"][ident]
        item["originalBytes"] = len(data)
        # iOS retains its current bundled artwork; Android downloads only selected original.
        rawset = ios / ("original-speaker-"+ident+".dataset")
        rawset.mkdir(parents=True, exist_ok=True)
        (rawset / "original.png").write_bytes(data)
        (rawset / "Contents.json").write_text(json.dumps({"data":[{"filename":"original.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}))
        ios_image = original.convert("RGBA")
        ios_image.thumbnail((1080,1080), Image.Resampling.LANCZOS)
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
    # Derive gallery thumbnails from the same verified original, not the newer retouched set.
    with Image.open(io.BytesIO(data)) as original:
        assert original.format == "PNG"
        thumb = original.convert("RGBA")
        thumb.thumbnail((256,256), Image.Resampling.LANCZOS)
        thumb.save(android/(ident+"-thumb.png"), optimize=True)
    for suffix in ("","-thumb","-backdrop"):
        key = "speaker-"+ident+suffix
        dest = ios/(key+".imageset")
        dest.mkdir(parents=True, exist_ok=True)
        if suffix == "":
            ios_image.save(dest/"image.png", optimize=True)
        else:
            (dest/"image.png").write_bytes((android/(ident+suffix+".png")).read_bytes())
        (dest/"Contents.json").write_text(json.dumps({"images":[{"filename":"image.png","idiom":"universal"}],"info":{"author":"xcode","version":1}}))
(android/"catalog.json").write_text(json.dumps(catalog,ensure_ascii=False))
(android/"artwork-revision.txt").write_text(revision)
swift = 'import SwiftUI\nstruct SpeakerFinish: Identifiable {\n    let id: String\n    let name: String\n    let fabric: UInt32\n    let cap: UInt32\n    var tint: Color { Color(red: Double((fabric >> 16) & 255)/255, green: Double((fabric >> 8) & 255)/255, blue: Double(fabric & 255)/255) }\n    static let all: [Self] = [\n'
for item in catalog:
    swift += '        .init(id: '+json.dumps(item["id"])+', name: '+json.dumps(item["name"])+', fabric: 0x'+item["fabric"]+', cap: 0x'+item["cap"]+'),\n'
swift += '    ]\n    static func resolve(_ id: String) -> Self { all.first { $0.id == id } ?? all[0] }\n}\n'
(root/"mobile/ios/Sources/SpeakerCatalog.swift").write_text(swift)
print("Verified",len(catalog),"original PNGs; Android lightweight previews only, iOS originals bundled, revision",revision)
