#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)/mobile/ios"
out=../../dist/screenshots/ios
mkdir -p "$out"
udid=$(xcrun simctl list devices available -j | python3 -c 'import json,sys
devices=json.load(sys.stdin)["devices"]
for runtime, entries in sorted(devices.items(), reverse=True):
    if ".iOS-" not in runtime: continue
    phones=[d for d in entries if d.get("isAvailable") and d["name"].startswith("iPhone")]
    phones.sort(key=lambda d: ("Pro Max" not in d["name"], "Pro" not in d["name"], d["name"]))
    if phones:
        print(phones[0]["udid"]); break
else: sys.exit("No available iPhone simulator")')
trap 'xcrun simctl shutdown "$udid" || true' EXIT
xcrun simctl boot "$udid" || true
xcrun simctl bootstatus "$udid" -b
xcodebuild -project UEBoom.xcodeproj -scheme UEBoom -configuration Debug -sdk iphonesimulator -destination "id=$udid" -derivedDataPath simulator-build CODE_SIGNING_ALLOWED=NO build
app=simulator-build/Build/Products/Debug-iphonesimulator/UEBoom.app
test -d "$app"
pkg=com.trisanghy.ueboomcontrol
xcrun simctl status_bar "$udid" override --time "9:41" --dataNetwork wifi --wifiMode active --wifiBars 3 --batteryState discharging --batteryLevel 100
xcrun simctl install "$udid" "$app"
xcrun simctl launch "$udid" "$pkg"
sleep 4
xcrun simctl io "$udid" screenshot "$out/01-home.png"
xcrun simctl terminate "$udid" "$pkg"
xcrun simctl launch "$udid" "$pkg" --capture-settings
sleep 3
xcrun simctl io "$udid" screenshot "$out/02-settings.png"
xcrun simctl terminate "$udid" "$pkg"
xcrun simctl launch "$udid" "$pkg" --capture-appearance
sleep 3
xcrun simctl io "$udid" screenshot "$out/03-appearance.png"
xcrun simctl terminate "$udid" "$pkg"
xcrun simctl launch "$udid" "$pkg" --capture-expanded
sleep 3
xcrun simctl io "$udid" screenshot "$out/04-expanded.png"
xcrun simctl terminate "$udid" "$pkg"
xcrun simctl launch "$udid" "$pkg" --capture-size
sleep 3
xcrun simctl io "$udid" screenshot "$out/05-size.png"
for f in "$out"/*.png; do
  test -s "$f"
  sips -g pixelWidth -g pixelHeight "$f"
done
printf 'Source: %s\nActual iOS simulator; no physical speaker connected.\n' "$(git rev-parse HEAD)" > "$out/BUILD.txt"
