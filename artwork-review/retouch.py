from pathlib import Path
from PIL import Image
import numpy as np
import cv2, json
src=Path("ue-boom-control/assets/approved/v1/full")
out=Path("artwork-review")
out.mkdir(exist_ok=True)
love=np.array(Image.open(src/"love.png").convert("RGBA"))
purple=np.array(Image.open(src/"ultraviolet.png").convert("RGBA"))
h,w=love.shape[:2]
assert love.shape==purple.shape==(1774,887,4)
Y,X=np.mgrid[:h,:w]
X=X*128/w;Y=Y*256/h
def rect(cx,cy,rx,ry):
    return (abs(X-cx)<=rx)&(abs(Y-cy)<=ry)
def seeded(mask,x,y):
    _,labels,_,_=cv2.connectedComponentsWithStats(mask.astype(np.uint8),8)
    k=labels[round(y*h/256),round(x*w/128)]
    assert k>0
    return labels==k
l=love[:,:,:3]
p=purple[:,:,:3].astype(np.float32)
old_roi=rect(64,61,27,4.8)|rect(64,62.5,4.8,28)|rect(64,112,4.8,23)
old_candidate=old_roi&(l[:,:,0]<210)
old=seeded(old_candidate,64,61)|seeded(old_candidate,64,110)
old=cv2.dilate(old.astype(np.uint8),np.ones((3,3),np.uint8))>0
donor_roi=rect(64,64,28,3.8)|rect(64,63.5,3.9,28.5)|rect(64,126,3.9,27)
candidate=donor_roi&(p[:,:,1]>68)&(p[:,:,2]>128)&(p[:,:,2]-p[:,:,0]>13)&(p[:,:,1]>.66*p[:,:,0])
plus=seeded(candidate,64,64);minus=seeded(candidate,64,126)
donor=plus|minus
# A local non-generative repair. Use NS for structural continuity and sample
# actual weave residuals only from nearby unmasked pixels of similar colour.
mask=old.astype(np.uint8)*255
base=cv2.inpaint(l,mask,4,cv2.INPAINT_NS)
f=l.astype(np.float32)
smooth=cv2.GaussianBlur(f,(0,0),2.0)
residual=f-smooth
good=~(cv2.dilate(mask,np.ones((13,13),np.uint8))>0)
filled=base.astype(np.float32)
ys,xs=np.where(old&~donor)
# Preserve real local weave: select unmasked, similar-colour sample pixels,
# rather than painting a smooth rectangle. Fixed offsets, deterministic.
offsets=[(dy,dx) for dy in (-48,-36,-24,-12,12,24,36,48) for dx in (-48,-36,-24,-12,0,12,24,36,48)]
best=np.full(len(ys),np.inf); chosen=np.zeros((len(ys),3),np.float32)
target=filled[ys,xs]
for dy,dx in offsets:
    yy=ys+dy;xx=xs+dx
    color=smooth[yy,xx]
    score=np.sum((color-target)**2,axis=1)+.12*(dx*dx+dy*dy)
    accept=good[yy,xx]&(score<best)
    best[accept]=score[accept]
    chosen[accept]=residual[yy[accept],xx[accept]]
filled[ys,xs]+=chosen*.95
result=love.copy()
result[old,:3]=np.clip(np.rint(filled[old]),0,255).astype(np.uint8)
# Actual purple glyph silhouette and local shading, neutralised to the
# Love's existing charcoal colour. Keep the original body untouched.
lum=.299*p[:,:,0]+.587*p[:,:,1]+.114*p[:,:,2]
for glyph,core in [(plus,(64,45)),(minus,(64,110))]:
    cy=round(core[1]*h/256);cx=round(core[0]*w/128)
    color=np.median(f[cy-4:cy+5,cx-4:cx+5],axis=(0,1))
    shade=(lum-np.median(lum[glyph]))*.85
    rubber=np.clip(np.rint(color+shade[:,:,None]),0,255).astype(np.uint8)
    result[glyph,:3]=rubber[glyph]
assert np.array_equal(result[:,:,3],love[:,:,3])
changed=np.any(result!=love,axis=2)
assert not np.any(changed&~(old|donor))
assert changed.mean()<.035
dest=out/"love-retouch.png"
Image.fromarray(result).save(dest,optimize=True)
assert np.array_equal(np.array(Image.open(dest)),result)
preview=Image.fromarray(result);preview.thumbnail((320,640),Image.Resampling.LANCZOS);preview.save(out/"love-preview.png")
Image.fromarray(result).crop((210,215,680,1100)).save(out/"love-buttons-detail.png")
(out/"checks.json").write_text(json.dumps({"width":w,"height":h,"alpha_identical":True,"outside_mask_identical":True,"png_roundtrip":True,"changed_pixels":int(changed.sum()),"changed_percent":float(changed.mean()*100),"method":"local deterministic retouch; purple glyph shape, Love charcoal; not a verified manufacturer photograph","status":"candidate for visual approval only"},indent=2))
