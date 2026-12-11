"""Generate the original, opaque 1024px BOOM icon without third-party assets."""
import json, math, pathlib, struct, zlib
out = pathlib.Path(__file__).parent / "Sources/Assets.xcassets/AppIcon.appiconset"
out.mkdir(parents=True, exist_ok=True)
(out.parent / "Contents.json").write_text(json.dumps({"info":{"author":"xcode","version":1}}))
(out / "Contents.json").write_text(json.dumps({"images":[{"filename":"Icon.png","idiom":"universal","platform":"ios","size":"1024x1024"}],"info":{"author":"xcode","version":1}}))
size=1024
raw=bytearray()
for y in range(size):
    raw.append(0)
    for x in range(size):
        d=math.hypot(x-512,y-480)/730
        rgb=(int(19+17*max(0,1-d)),int(34+48*max(0,1-d)),int(40+43*max(0,1-d)))
        # Rounded speaker silhouette (original vector-style illustration)
        if math.hypot(max(abs(x-512)-100,0),max(abs(y-512)-230,0))<150:
            light=max(0,1-abs(x-480)/350)
            rgb=(int(20+50*light),int(109+111*light),int(109+90*light))
            if x%15<3 and y%15<3: rgb=tuple(int(v*.73) for v in rgb)
            if (abs(x-512)<25 and abs(y-402)<89) or (abs(x-512)<89 and abs(y-402)<25) or (abs(x-512)<89 and abs(y-648)<25):
                rgb=(237,250,248)
        raw.extend(rgb)
def chunk(k,data):
    return struct.pack(">I",len(data))+k+data+struct.pack(">I",zlib.crc32(k+data)&0xffffffff)
(out/"Icon.png").write_bytes(b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",size,size,8,2,0,0,0))+chunk(b"IDAT",zlib.compress(raw,9))+chunk(b"IEND",b""))
