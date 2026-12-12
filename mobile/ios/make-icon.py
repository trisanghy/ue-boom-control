"""Copy the common BOOM master icon into the iOS asset catalog."""
import json, pathlib, shutil
here = pathlib.Path(__file__).resolve().parent
out = here / "Sources/Assets.xcassets/AppIcon.appiconset"
out.mkdir(parents=True, exist_ok=True)
(out.parent / "Contents.json").write_text(json.dumps({"info":{"author":"xcode","version":1}}))
(out / "Contents.json").write_text(json.dumps({"images":[{"filename":"Icon.png","idiom":"universal","platform":"ios","size":"1024x1024"}],"info":{"author":"xcode","version":1}}))
shutil.copyfile(here.parents[1]/"ue-boom-control/Resources/AppIcon.png",out/"Icon.png")
