"""One-time, non-destructive-to-patterns reference colour calibration.
Run from a clean checkout. Publish the generated commit and immutable artwork tag together.
Reference: user screenshots of official purple and current BOOM app, 2026-12-12.
"""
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
assert "referenceGrade" not in manifest, "Refusing to grade the same originals twice"

def smooth(a, b, x):
    t = np.clip((x-a)/(b-a), 0, 1)
    return t*t*(3-2*t)

def grade(im, ident):
    original = im.convert("RGBA")
    alpha = original.getchannel("A")
    bbox = alpha.point(lambda x: 255 if x >= 128 else 0).getbbox()
    assert bbox and bbox[2]-bbox[0] > 40 and bbox[3]-bbox[1] > 100
    l,t,r,b = bbox
    yy,xx = np.ogrid[:original.height,:original.width]
    x = (xx-(l+r-1)/2)/((r-l)/2)
    y = (yy-t)/(b-t)
    hsv = np.asarray(original.convert("RGB").convert("HSV"), dtype=np.float32)/255
    h,s,v = hsv[:,:,0],hsv[:,:,1],hsv[:,:,2]
    # Two smooth material boundaries, with no alpha/geometry or weave changes.
    body = smooth(.025,.065,y)*(1-smooth(.935,.975,y))
    edge = np.clip(np.abs(x),0,1)**1.65
    neutral = ident in ("night","heather-gray","cotton-white","graphite")
    strength = .20 if ident == "cotton-white" else (.32 if neutral else .40)
    shading = 1-strength*edge
    # Only the middle, less-chromatic button material is eligible for button correction.
    zone = (1-smooth(.035,.085,np.abs(x)))*smooth(.10,.13,y)*(1-smooth(.52,.55,y))
    bar = (1-smooth(.43,.56,np.abs(x)))*(1-smooth(.011,.035,np.abs(y-.22)))
    button = np.maximum(zone,bar)*(1-smooth(.36,.51,s)) if ident == "ultraviolet" else np.zeros_like(s)
    button *= body
    mesh = body*(1-button)
    cap = 1-body
    if ident == "ultraviolet":
        a = np.asarray(alpha)
        center = (np.abs(x)<.045)&(y>.62)&(y<.78)&(a>245)
        assert np.count_nonzero(center)>20
        hs = h[center]*2*np.pi
        current_h = np.arctan2(np.sin(hs).mean(),np.cos(hs).mean())/(2*np.pi)%1
        delta = ((297.5/360-current_h+.5)%1)-.5
        value_gain = np.clip((95/255)/max(.05,float(np.median(v[center]))),.75,1.45)
        sat_gain = np.clip(.505/max(.08,float(np.median(s[center]))),.60,1.15)
        # Fabric hue and material brightness measured separately from rubber.
        cap_center = (np.abs(x)<.08)&(y>.012)&(y<.035)&(a>245)
        if np.count_nonzero(cap_center)>10:
            hc = h[cap_center]*2*np.pi
            cap_h = np.arctan2(np.sin(hc).mean(),np.cos(hc).mean())/(2*np.pi)%1
            cap_delta = ((260/360-cap_h+.5)%1)-.5
            cap_gain = np.clip((142/255)/max(.05,float(np.median(v[cap_center]))),.8,1.65)
            cap_sat = np.clip(.338/max(.08,float(np.median(s[cap_center]))),.65,1.1)
        else:
            cap_delta,cap_gain,cap_sat = -7/360,1.35,.72
        h = (h+mesh*delta+cap*cap_delta-button*10/360)%1
        s = s*(1+mesh*(sat_gain-1)+cap*(cap_sat-1)+button*.06)
        v = v*(1+mesh*(value_gain*shading-1)+cap*(cap_gain-1)-button*.14)
    else:
        # Preserve each finish's hue; purple-specific hue/brightness is NOT applied to others.
        gain = 1.015 if neutral else 1.055
        sat = 1.0 if neutral else .82
        s = s*(1+body*(sat-1))
        v = v*(1+body*(gain*shading-1))
    rgb = Image.fromarray(np.uint8(np.round(np.clip(np.stack((h,s,v),axis=-1),0,1)*255)), "HSV").convert("RGB")
    result = rgb.convert("RGBA")
    result.putalpha(alpha)
    assert result.size == original.size and result.getchannel("A").tobytes() == alpha.tobytes()
    return result

def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def replace(path, old, new):
    text = path.read_text()
    assert old in text, (path, old)
    path.write_text(text.replace(old,new))

before = {i:digest(FULL/(i+".png")) for i in IDS}
for ident in SOLID:
    p = FULL/(ident+".png")
    with Image.open(p) as image:
        corrected = grade(image,ident)
    corrected.save(p, optimize=True)
    assert digest(p) != before[ident]
assert all(digest(FULL/(i+".png")) == before[i] for i in IDS[10:])
# Fingerprint all 20 full PNGs; the tag is immutable and shared by all platforms.
hashes = {i:digest(FULL/(i+".png")) for i in IDS}
revision = hashlib.sha1("".join(i+" "+hashes[i]+"\n" for i in IDS).encode()).hexdigest()
manifest["referenceGrade"] = {"revision":revision,"solidIds":list(SOLID),"fullSha256":hashes,
    "reference":"User-supplied official-purple screenshot, not official photography",
    "bodyHue":297.5,"bodySaturation":.505,"centerRGB":[93,47,95],
    "leftLumaRatio":.48,"rightLumaRatio":.56,"capRGB":[110,94,142]}
MANIFEST.write_text(json.dumps(manifest,indent=2)+"\n")
for i in SOLID:
    with Image.open(FULL/(i+".png")) as image:
        thumb = image.convert("RGBA")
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
replace(swift,'fabric: 0x652ba1, cap: 0x642797, button: 0xc555ad','fabric: 0x5d2f5f, cap: 0x6e5e8e, button: 0x635481')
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
workflow=ROOT/".github/workflows/mobile.yml"
replace(workflow,"BOOM-Control-"+old_android,"BOOM-Control-"+new_android)
replace(workflow,"BOOM-Control-Android-"+old_android,"BOOM-Control-Android-"+new_android)
replace(workflow,"BOOM-Control-"+old_ios+"-unsigned","BOOM-Control-"+new_ios+"-unsigned")
replace(workflow,"BOOM-Control-iOS-"+old_ios+"-unsigned","BOOM-Control-iOS-"+new_ios+"-unsigned")
plist=res/"Info.plist"
with plist.open("rb") as f: info=plistlib.load(f)
replace(plist,"<string>"+info["CFBundleShortVersionString"]+"</string>","<string>"+bump(info["CFBundleShortVersionString"])+"</string>")
replace(plist,"<string>"+info["CFBundleVersion"]+"</string>","<string>"+str(int(info["CFBundleVersion"])+1)+"</string>")
for name in ("README.md","README.en.md"):
    path=ROOT/name
    txt=path.read_text()
    first,rest=txt.split("\n",1)
    path.write_text(first+"\n\n<img src=\"ue-boom-control/Resources/AppIcon.png\" alt=\"BOOM Control icon\" width=\"96\" />\n"+rest)
print("Artwork revision:",revision)
print("Corrected originals:",", ".join(SOLID))
print("Pattern originals unchanged:",", ".join(IDS[10:]))
