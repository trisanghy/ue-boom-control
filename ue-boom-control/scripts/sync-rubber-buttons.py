"""Apply only approved artwork, geometry and version changes to a target checkout.
No merging or replacing unrelated app code."""
from pathlib import Path
import json,re,sys,subprocess,plistlib
root=Path(sys.argv[1])
source=Path(sys.argv[2])
kind=sys.argv[3]
base=root/"ue-boom-control"
rev=(source/"ue-boom-control/assets/approved/v1/thumbnails/REVISION").read_text().strip()
assert re.fullmatch("[a-f0-9]{40}",rev)
def edit(p,fn):
    old=p.read_text();new=fn(old)
    if new!=old:p.write_text(new)
def require_replace(s,a,b):
    assert a in s,a
    return s.replace(a,b)
def bump(v):
    return re.sub(r"\d+$",lambda m:str(int(m[0])+1),v)
swift=base/"Sources/Main.swift"
def swift_update(s):
    s,n=re.subn(r'static let revision = "[a-f0-9]{40}"','static let revision = "'+rev+'"',s)
    assert n==1
    s=s.replace("        // The vertical minus is centered at ~43.5%, not 50% of the image.\n","        // Calibrated against the ten approved solid-color PNGs.\n")
    s=s.replace("up ? 0.43 : 0.28","up ? 0.46 : 0.24").replace("up ? 0.195 : 0.185","up ? 0.22 : 0.22").replace("up ? 0.235 : 0.435","up ? 0.25 : 0.49")
    s=s.replace("accent.opacity(hold.pressed ? 0.28 : 0)","accent.opacity(hold.pressed && visible ? 0.28 : 0)")
    return s
edit(swift,swift_update)
test=base/"scripts/test-policies.py"
edit(test,lambda s:s.replace("58.374","62.1").replace("108.054","121.716").replace("180 * 0.435","180 * 0.49"))
if kind in ("mac","source"):
    plist=base/"Resources/Info.plist"
    info=plistlib.loads(plist.read_bytes())
    for key in ("CFBundleShortVersionString","CFBundleVersion"):
        old=info[key]
        edit(plist,lambda s,key=key,old=old:re.sub(r"(<key>"+key+r"</key>\s*<string>)"+re.escape(old)+r"(</string>)",lambda m:m[1]+bump(old)+m[2],s))
if kind in ("mobile","lab"):
    android=root/"mobile/android/app"
    main=android/"src/main/java/com/trisanghy/ueboomcontrol/MainActivity.kt"
    def android_update(s):
        s=s.replace("if(up)0.43f else 0.28f","if(up)0.46f else 0.24f").replace("if(up)0.195f else 0.185f","0.22f").replace("if(up)0.235f else 0.435f","if(up)0.25f else 0.49f")
        s=s.replace("if(hotspot)view.background=if(pressed)bg((accent and 0x00ffffff) or 0x47000000,5)else null","if(hotspot){view.background=null;if(pressed)pulseSpeaker()}")
        return s
    edit(main,android_update)
    gradle=android/"build.gradle.kts"
    old=re.search(r'versionName = "([^"]+)"',gradle.read_text())[1]
    new=bump(old)
    edit(gradle,lambda s:re.sub(r"versionCode = (\d+)",lambda m:"versionCode = "+str(int(m[1])+1),s).replace('versionName = "'+old+'"','versionName = "'+new+'"'))
    edit(main,lambda s:s.replace(old,new))
    project=root/"mobile/ios/project.yml"
    ios_old=re.search(r'MARKETING_VERSION: "([^"]+)"',project.read_text())[1]
    edit(project,lambda s:re.sub(r'CURRENT_PROJECT_VERSION: "(\d+)"',lambda m:'CURRENT_PROJECT_VERSION: "'+str(int(m[1])+1)+'"',s).replace('MARKETING_VERSION: "'+ios_old+'"','MARKETING_VERSION: "'+bump(ios_old)+'"'))
    # Both platforms, including LAB, consume the same verified immutable tag.
    prep=root/"mobile/prepare-artwork.py"
    if kind=="lab":
        edit(prep,lambda _: (source/"mobile/prepare-artwork.py").read_text())
        store=root/"mobile/ios/Sources/OriginalArtworkStore.swift"
        edit(store,lambda s:s.replace('https://raw.githubusercontent.com/trisanghy/ue-boom-control/" + revision','https://raw.githubusercontent.com/trisanghy/ue-boom-control/artwork-" + revision'))
    # Android LAB imports of manufacturer-provided images stay untouched.
    print(kind,old,"->",new,"iOS",ios_old,"->",bump(ios_old))
print(kind,"artwork revision",rev)
