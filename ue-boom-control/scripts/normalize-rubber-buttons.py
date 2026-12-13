"""Use the approved solid artwork as the rubber-button donor. Edit only the
old/new button footprints on patterned PNGs, preserve all ten solid PNGs.
Run in the exact approved source checkout, then regenerate manifest/thumbs."""
from pathlib import Path
import hashlib, json, re
import cv2
import numpy as np
from PIL import Image, ImageDraw

ROOT=Path(__file__).resolve().parents[2]
FULL=ROOT/"ue-boom-control/assets/approved/v1/full"
THUMB=FULL.parent/"thumbnails"
MANIFEST=FULL/"manifest.json"
manifest=json.loads(MANIFEST.read_text())
grade=manifest["referenceGrade"]
IDS=manifest["ids"]
SOLID=grade["solidIds"]
assert len(IDS)==20 and len(SOLID)==10 and IDS[:10]==SOLID
assert grade["revision"]=="bdb0d43bb5a13a55db7a6c001ce9b9c00b023b2d", "Expected the approved ten-color source"
def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
before={i:digest(FULL/(i+".png")) for i in IDS}
assert before==grade["fullSha256"], "Approved full-resolution inputs changed"
def read(i):
    with Image.open(FULL/(i+".png")) as im:
        return np.array(im.convert("RGBA"))
def mask(w,h,old,minus):
    # Coordinates measured on the actual 128x256 catalog thumbnails.
    def pt(x,y): return (round(x*w/128),round(y*h/256))
    out=np.zeros((h,w),np.uint8)
    thick=max(3,round(w*6.2/128))
    if minus:
        cv2.line(out,pt(64,91 if old else 100),pt(64,131 if old else 151),255,thick,cv2.LINE_8)
    else:
        cv2.line(out,pt(64,38 if old else 37),pt(64,83 if old else 90),255,thick,cv2.LINE_8)
        cv2.line(out,pt(40,61 if old else 64),pt(88,61 if old else 64),255,thick,cv2.LINE_8)
    return out
def fill(rgb,m):
    # Local repair under removed rubber only; all pixels outside m stay exact.
    return cv2.inpaint(rgb,m,max(3,round(rgb.shape[1]/180)),cv2.INPAINT_TELEA)
def donor_glyph(minus):
    rgb=read("azure-blue")[:,:,:3].copy()
    h,w=rgb.shape[:2]
    roi=mask(w,h,False,minus)
    bg=fill(rgb,roi)
    delta=rgb[:,:,0].astype(np.float32)-bg[:,:,0]
    strong=np.uint8((delta>38)&(roi>0))
    n,labels,stats,_=cv2.connectedComponentsWithStats(strong,8)
    assert n>1, "No approved rubber glyph found"
    component=labels==(1+int(np.argmax(stats[1:,cv2.CC_STAT_AREA])))
    assert component.sum()>w*h*.0008, "Donor glyph too small"
    support=cv2.dilate(np.uint8(component),np.ones((5,5),np.uint8))>0
    core=component & (delta>np.percentile(delta[component],40))
    assert core.any()
    alpha=np.clip((delta-5)/max(35,float(np.median(delta[core]))-5),0,1)*support*(roi>0)
    center=np.median(rgb[core],axis=0)
    ys,xs=np.where(alpha>.5)
    assert len(xs)>0
    print("Donor", "minus" if minus else "plus","bounds", [round(xs.min()/w,4),round(ys.min()/h,4),round(xs.max()/w,4),round(ys.max()/h,4)])
    return rgb.astype(np.float32)-center, alpha.astype(np.float32)
donors=[donor_glyph(False),donor_glyph(True)]
proof=ROOT/"artwork-proof"
proof.mkdir(exist_ok=True)
for ident in IDS[10:]:
    original=read(ident)
    h,w=original.shape[:2]
    assert abs(w/h-.5)<.025, (ident,"unexpected aspect ratio")
    rgb=original[:,:,:3].copy()
    old_masks=[mask(w,h,True,False),mask(w,h,True,True)]
    old=cv2.bitwise_or(*old_masks)
    repaired=fill(rgb,old)
    result=repaired.astype(np.float32)
    allowed=old>0
    for minus,(rel,alpha) in zip((False,True),donors):
        # Original button color sampled from its vertical rubber core, not from another model.
        cx=round(w*.5);cy=round(h*((108 if minus else 48)/256))
        dx=max(1,round(w*.006));dy=max(2,round(h*.012))
        color=np.median(rgb[cy-dy:cy+dy+1,cx-dx:cx+dx+1].reshape(-1,3),axis=0)
        rel=cv2.resize(rel,(w,h),interpolation=cv2.INTER_LINEAR)
        alpha=cv2.resize(alpha,(w,h),interpolation=cv2.INTER_LINEAR)
        alpha=np.clip(alpha,0,1)
        a=alpha[:,:,None]
        rubber=np.clip(rel+color,0,255)
        result=result*(1-a)+rubber*a
        allowed |= alpha>0
    out=original.copy()
    out[:,:,:3]=np.round(np.clip(result,0,255)).astype(np.uint8)
    # Explicitly restore every pixel outside the edited glyph footprints.
    out[~allowed]=original[~allowed]
    assert np.array_equal(out[:,:,3],original[:,:,3])
    assert np.array_equal(out[~allowed],original[~allowed])
    assert (np.any(out!=original,axis=2)).sum()<w*h*.045,(ident,"edit footprint too large")
    assert np.any(out!=original),ident
    Image.fromarray(out).save(FULL/(ident+".png"),optimize=True)
    for tag,arr in (("before",original),("after",out)):
        im=Image.fromarray(arr);im.thumbnail((256,512),Image.Resampling.LANCZOS)
        im.save(proof/(ident+"-"+tag+".png"))
assert all(digest(FULL/(i+".png"))==before[i] for i in SOLID)
hashes={i:digest(FULL/(i+".png")) for i in IDS}
revision=hashlib.sha1("".join(i+" "+hashes[i]+"\n" for i in IDS).encode()).hexdigest()
grade["previousRevision"]=grade["revision"]
grade["revision"]=revision
grade["fullSha256"]=hashes
grade["buttonCalibration"]={"reference":"azure-blue","solidUnchanged":SOLID,"patternEdited":IDS[10:],
 "hotspots":{"plus":{"centerY":.25,"width":.46,"height":.22},"minus":{"centerY":.49,"width":.24,"height":.22}},
 "method":"Actual approved rubber donor, original button color sample, narrow local repair; alpha, dimensions and all pixels outside edit mask preserved"}
MANIFEST.write_text(json.dumps(manifest,indent=2)+"\n")
for i in IDS[10:]:
    with Image.open(FULL/(i+".png")) as im:
        im=im.convert("RGBA");im.thumbnail((256,256),Image.Resampling.LANCZOS)
        im.save(THUMB/(i+".png"),optimize=True)
(THUMB/"REVISION").write_text(revision+"\n")
(THUMB/"SHA256SUMS.txt").write_text("".join(digest(p)+"  "+p.name+"\n" for p in sorted(THUMB.glob("*.png"))))
# Review sheet from actual generated source PNGs, no generated mockups.
sheet=Image.new("RGB",(1600,1000),(32,36,40))
draw=ImageDraw.Draw(sheet)
for idx,i in enumerate(IDS):
    row,col=divmod(idx,10)
    with Image.open(FULL/(i+".png")) as im:
        im=im.convert("RGBA");im.thumbnail((145,440),Image.Resampling.LANCZOS)
        x=col*160+(160-im.width)//2;y=row*500+15
        sheet.paste(im,(x,y),im)
        draw.text((col*160+6,row*500+462),i,fill="white")
sheet.save(proof/"20-speakers.png")
print("NEW_ARTWORK_REVISION",revision)
