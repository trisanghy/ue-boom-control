"""Use committed original Tropical icon."""
import json, pathlib, shutil, struct
here = pathlib.Path(__file__).resolve().parent
master = here.parents[1]/"ue-boom-control/Resources/AppIcon.png"
data = master.read_bytes()
assert data[:8] == b"\x89PNG\r\n\x1a\n" and struct.unpack(">II",data[16:24]) == (1024,1024)
assert data[24:26] == bytes([8,2])
out = here/"Sources/Assets.xcassets/AppIcon.appiconset"
out.mkdir(parents=True,exist_ok=True)
(out.parent/"Contents.json").write_text(json.dumps({"info":{"author":"xcode","version":1}}))
(out/"Contents.json").write_text(json.dumps({"images":[{"filename":"Icon.png","idiom":"universal","platform":"ios","size":"1024x1024"}],"info":{"author":"xcode","version":1}}))
shutil.copyfile(master,out/"Icon.png")
