"""Normalize the exact ten user-approved source PNGs; no generative or color adjustment."""
from pathlib import Path
import hashlib, json, re, plistlib
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
MAC = ROOT / "ue-boom-control"
FULL = MAC / "assets/approved/v1/full"
THUMB = FULL.parent / "thumbnails"
MANIFEST = FULL / "manifest.json"
IDS = json.loads(MANIFEST.read_text())["ids"]
SOLID = ("night", "lagoon", "ultraviolet", "heather-gray", "forest",
         "sunset", "azure-blue", "berry-pink", "cotton-white", "graphite")
assert tuple(IDS[:10]) == SOLID and len(IDS) == 20
manifest = json.loads(MANIFEST.read_text())
assert "referenceGrade" not in manifest, "Use a fresh unmodified catalog checkout"

def grade(im, ident):
    # Geometry/alpha only; never change the selected RGB palette or synthesize texture.
    from scipy.ndimage import label, binary_fill_holes
    original = im.convert("RGBA")
    alpha = original.getchannel("A")
    if alpha.getextrema() == (255,255):
        rgb = np.asarray(original)[:,:,:3]
        components, count = label(rgb.max(axis=2)>8)
        sizes=np.bincount(components.ravel());sizes[0]=0
        silhouette=binary_fill_holes(components==sizes.argmax())
        assert silhouette.sum()>original.width*original.height*.65
        original.putalpha(Image.fromarray(np.uint8(silhouette)*255))
    bounds=original.getchannel("A").point(lambda a:255 if a>=128 else 0).getbbox()
    assert bounds is not None
    cut=original.crop(bounds)
    # Existing catalog envelope: 651 x 1653, at (119,64) on 887 x 1774 canvas.
    cut.thumbnail((651,1653),Image.Resampling.LANCZOS)
    canvas=Image.new("RGBA",(887,1774))
    canvas.paste(cut,(119+(651-cut.width)//2,64+(1653-cut.height)//2))
    assert canvas.getchannel("A").getextrema()==(0,255)
    return canvas

def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def replace(path, old, new):
    text = path.read_text()
    assert old in text, (path, old)
    path.write_text(text.replace(old,new))

before = {i:digest(FULL/(i+".png")) for i in IDS}
proof=ROOT/"artwork-proof"
proof.mkdir(exist_ok=True)
selected=FULL.parent/"selected-originals"
expected=json.loads((selected/"approved-sha256.json").read_text())
assert set(expected)==set(SOLID)
for i in SOLID:
    p=selected/(i+".png")
    parts=sorted(selected.glob(i+".part-*"))
    if parts:
        p.write_bytes(b"".join(part.read_bytes() for part in parts))
    assert digest(p)==expected[i], (i,"approved source SHA mismatch")
    for part in parts: part.unlink()
    with Image.open(p) as image:
        preview=image.convert("RGBA")
        preview.thumbnail((300,660),Image.Resampling.LANCZOS)
        preview.save(proof/(i+"-before.png"))
        corrected=grade(image,i)
    corrected.save(FULL/(i+".png"),optimize=True)
assert all(digest(FULL/(i+".png"))==before[i] for i in IDS[10:])
hashes={i:digest(FULL/(i+".png")) for i in IDS}
revision=hashlib.sha1("".join(i+" "+hashes[i]+"\n" for i in IDS).encode()).hexdigest()
manifest["source"]="User-approved edited artwork; not manufacturer photography"
manifest["referenceGrade"]={"revision":revision,"solidIds":list(SOLID),"fullSha256":hashes,
    "approvedSourceSha256":expected,"method":"exact approved files; background removal on five opaque images and aspect-preserving resize only"}
MANIFEST.write_text(json.dumps(manifest,indent=2)+"\n")
for i in SOLID:
    with Image.open(FULL/(i+".png")) as image:
        thumb=image.convert("RGBA")
        thumb.thumbnail((256,256),Image.Resampling.LANCZOS)
        thumb.save(THUMB/(i+".png"),optimize=True)
(THUMB/"REVISION").write_text(revision+"\n")
(THUMB/"SHA256SUMS.txt").write_text("".join(digest(p)+"  "+p.name+"\n" for p in sorted(THUMB.glob("*.png"))))
# One photographic-style master icon; iOS/Android opaque, macOS rounded transparent canvas.
res = MAC/"Resources"
with Image.open(FULL/"ultraviolet.png") as im:
    art = im.convert("RGBA")
art = art.crop(art.getchannel("A").point(lambda x:255 if x>=12 else 0).getbbox())
art.thumbnail((460,780),Image.Resampling.LANCZOS)
size=1024
yy,xx=np.ogrid[:size,:size]
d=np.clip(np.hypot((xx-500)/850,(yy-410)/850),0,1)
bg=np.empty((size,size,3),np.uint8)
for j,(light,dark) in enumerate(zip((70,46,82),(22,17,31))):
    bg[:,:,j]=np.round(dark+(light-dark)*(1-d))
icon=Image.fromarray(bg,"RGB").convert("RGBA")
pos=((size-art.width)//2,(size-art.height)//2)
shadow=Image.new("RGBA",icon.size)
mask=Image.new("L",icon.size)
mask.paste(art.getchannel("A"),(pos[0]+10,pos[1]+18))
shadow.putalpha(mask.filter(ImageFilter.GaussianBlur(22)).point(lambda x:int(x*.38)))
icon=Image.alpha_composite(icon,shadow)
icon.alpha_composite(art,pos)
icon.convert("RGB").save(res/"AppIcon.png",optimize=True)
mac=icon.resize((824,824),Image.Resampling.LANCZOS)
mask=Image.new("L",mac.size); ImageDraw.Draw(mask).rounded_rectangle((0,0,823,823),radius=174,fill=255)
mac.putalpha(mask)
canvas=Image.new("RGBA",(1024,1024))
canvas.alpha_composite(mac,(100,100))
canvas.save(res/"AppIcon.icns",sizes=[(16,16),(32,32),(64,64),(128,128),(256,256),(512,512),(1024,1024)])
with Image.open(res/"AppIcon.icns") as check:
    assert check.size == (1024,1024)
# Android launcher only; leave the notification and widget monochrome vector alone.
android=ROOT/"mobile/android/app/src/main"
dest=android/"res/drawable-nodpi/app_icon.png"
dest.parent.mkdir(parents=True,exist_ok=True)
icon.convert("RGB").resize((512,512),Image.Resampling.LANCZOS).save(dest,optimize=True)
replace(android/"AndroidManifest.xml",'android:icon="@drawable/ic_boom"','android:icon="@drawable/app_icon"')
# All consumers use one immutable catalog tag and one master icon.
swift=MAC/"Sources/Main.swift"
oldrev=re.search(r'static let revision = "([0-9a-f]{40})"',swift.read_text()).group(1)
replace(swift,'static let revision = "'+oldrev+'"','static let revision = "'+revision+'"')
replace(swift,'fabric: 0x652ba1, cap: 0x642797, button: 0xc555ad','fabric: 0x5b2d5c, cap: 0x6c5d8f, button: 0x625383')
prep=ROOT/"mobile/prepare-artwork.py"
replace(prep,'''# The approved artwork revision lives in the original macOS repository.
artwork_origin = "https://github.com/trisanghy/trisanghy.github.io.git"
subprocess.run(["git","fetch","--depth=1",artwork_origin,revision],cwd=root,check=True)
fetched_revision = subprocess.check_output(["git","rev-parse","FETCH_HEAD"],cwd=root,text=True).strip()
if fetched_revision != revision:
    raise RuntimeError(f"Artwork revision mismatch: {fetched_revision} != {revision}")''','''# All platforms use the same immutable tag in the migrated repository.
subprocess.run(["git","fetch","--depth=1","origin","refs/tags/artwork-"+revision],cwd=root,check=True)
manifest_data = subprocess.check_output(["git","show","FETCH_HEAD:ue-boom-control/assets/approved/v1/full/manifest.json"],cwd=root)
grade = json.loads(manifest_data)["referenceGrade"]
assert grade["revision"] == revision
assert hashlib.sha1("".join(i+" "+grade["fullSha256"][i]+"\\n" for i in ids).encode()).hexdigest() == revision''')
replace(prep,'item["originalSha256"] = hashlib.sha256(data).hexdigest()','item["originalSha256"] = hashlib.sha256(data).hexdigest()\n        assert item["originalSha256"] == grade["fullSha256"][ident]')
replace(ROOT/"mobile/ios/Sources/OriginalArtworkStore.swift",
    'https://raw.githubusercontent.com/trisanghy/trisanghy.github.io/" + revision',
    'https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-" + revision')
(ROOT/"mobile/ios/make-icon.py").write_text('''"""Copy the common BOOM master icon into the iOS asset catalog."""
import json, pathlib, shutil
here = pathlib.Path(__file__).resolve().parent
out = here / "Sources/Assets.xcassets/AppIcon.appiconset"
out.mkdir(parents=True, exist_ok=True)
(out.parent / "Contents.json").write_text(json.dumps({"info":{"author":"xcode","version":1}}))
(out / "Contents.json").write_text(json.dumps({"images":[{"filename":"Icon.png","idiom":"universal","platform":"ios","size":"1024x1024"}],"info":{"author":"xcode","version":1}}))
shutil.copyfile(here.parents[1]/"ue-boom-control/Resources/AppIcon.png",out/"Icon.png")
''')
# Increase versions in lockstep with the actual generated assets.
gradle=ROOT/"mobile/android/app/build.gradle.kts"
old_android=re.search(r'versionName = "([^"]+)"',gradle.read_text()).group(1)
code=int(re.search(r'versionCode = (\d+)',gradle.read_text()).group(1))
def bump(v):
    a=v.split("."); a[-1]=str(int(a[-1])+1); return ".".join(a)
new_android=bump(old_android)
replace(gradle,'versionName = "'+old_android+'"','versionName = "'+new_android+'"')
replace(gradle,'versionCode = '+str(code),'versionCode = '+str(code+1))
project=ROOT/"mobile/ios/project.yml"
old_ios=re.search(r'MARKETING_VERSION: "([^"]+)"',project.read_text()).group(1)
ios_build=int(re.search(r'CURRENT_PROJECT_VERSION: "(\d+)"',project.read_text()).group(1))
new_ios=bump(old_ios)
replace(project,'MARKETING_VERSION: "'+old_ios+'"','MARKETING_VERSION: "'+new_ios+'"')
replace(project,'CURRENT_PROJECT_VERSION: "'+str(ios_build)+'"','CURRENT_PROJECT_VERSION: "'+str(ios_build+1)+'"')
# Workflow artifact versions are changed in the source commit, not by the CI token.
plist=res/"Info.plist"
with plist.open("rb") as f: info=plistlib.load(f)
replace(plist,"<string>"+info["CFBundleShortVersionString"]+"</string>","<string>"+bump(info["CFBundleShortVersionString"])+"</string>")
replace(plist,"<string>"+info["CFBundleVersion"]+"</string>","<string>"+str(int(info["CFBundleVersion"])+1)+"</string>")
for name in ("README.md","README.en.md"):
    path=ROOT/name
    txt=path.read_text()
    first,rest=txt.split("\n",1)
    path.write_text(first+"\n\n<img src=\"ue-boom-control/Resources/AppIcon.png\" alt=\"BOOM Control icon\" width=\"96\" />\n"+rest)
for i in SOLID:
    with Image.open(FULL/(i+".png")) as p:
        preview=p.convert("RGBA")
        preview.thumbnail((300,660),Image.Resampling.LANCZOS)
        preview.save(proof/(i+"-after.png"))
    print(i, Image.open(FULL/(i+".png")).size, hashes[i])
# Real before/after contact sheet, both thumbnails from repo PNGs.
sheet=Image.new("RGB",(1800,1450),(245,245,245))
draw=ImageDraw.Draw(sheet)
for idx,i in enumerate(SOLID):
    col,row=idx%5,idx//5
    ox,oy=col*360,row*720
    draw.text((ox+12,oy+8),i+" : before / after",fill=(25,25,25))
    for side,label in enumerate(("before","after")):
        with Image.open(proof/(i+"-"+label+".png")) as p:
            p.thumbnail((166,650),Image.Resampling.LANCZOS)
            sheet.paste(p,(ox+side*180+(180-p.width)//2,oy+35),p)
sheet.save(proof/"comparison.png")
print("Artwork revision:",revision)
print("Corrected originals:",", ".join(SOLID))
print("Pattern originals unchanged:",", ".join(IDS[10:]))
