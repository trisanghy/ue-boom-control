#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
out=dist/screenshots/android
mkdir -p "$out"
pkg=com.trisanghy.ueboomcontrol
adb wait-for-device
adb install -r mobile/android/app/build/outputs/apk/debug/app-debug.apk
adb shell input keyevent 82
adb shell am start -W -n "$pkg/.MainActivity"
sleep 3
capture() {
  adb shell dumpsys activity activities | grep -F "$pkg" >/dev/null
  adb exec-out screencap -p > "$out/$1.png"
  python3 - "$out/$1.png" <<'PY'
import sys,struct
with open(sys.argv[1],'rb') as f:
    b=f.read(24)
assert b[:8]==b'\x89PNG\r\n\x1a\n'
w,h=struct.unpack('>II',b[16:24])
assert w>=320 and h>=640
PY
}
capture 01-home
# Scroll to the rest of the dashboard; use actual display size for the gesture.
read -r width height < <(adb shell wm size | tail -1 | tr -d '\r' | sed -E 's/.* ([0-9]+)x([0-9]+).*/\1 \2/')
adb shell input swipe "$((width/2))" "$((height*4/5))" "$((width/2))" "$((height/4))" 450
sleep 1
capture 02-volume
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/.MainActivity"
sleep 3
adb shell uiautomator dump /sdcard/boom-ui.xml >/dev/null
adb pull /sdcard/boom-ui.xml "$out/ui.xml" >/dev/null
read -r x y < <(python3 - "$out/ui.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter('node'):
    if node.get('content-desc')=='Cài đặt' or node.get('text')=='⚙':
        a,b,c,d=map(int,re.findall(r'\d+',node.get('bounds')))
        print((a+c)//2,(b+d)//2)
        break
else: raise SystemExit('Settings control missing')
PY
)
adb shell input tap "$x" "$y"
sleep 2
adb shell uiautomator dump /sdcard/boom-settings.xml >/dev/null
adb pull /sdcard/boom-settings.xml "$out/settings.xml" >/dev/null
grep -F 'Cài đặt' "$out/settings.xml" >/dev/null
grep -F 'Giao diện loa' "$out/settings.xml" >/dev/null
capture 03-settings
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/.MainActivity"
sleep 3
adb shell uiautomator dump /sdcard/boom-ui.xml >/dev/null
adb pull /sdcard/boom-ui.xml "$out/ui.xml" >/dev/null
read -r x y < <(python3 - "$out/ui.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get("content-desc")=="Đổi hình loa":
        a,b,c,d=map(int,re.findall(r"\d+",node.get("bounds")))
        print((a+c)//2,(b+d)//2)
        break
else: raise SystemExit("Appearance control missing")
PY
)
adb shell input tap "$x" "$y"
sleep 2
capture 04-appearance
rm "$out/ui.xml" "$out/settings.xml"
printf 'Source: %s\nActual Android emulator; no physical speaker connected.\n' "$(git rev-parse HEAD)" > "$out/BUILD.txt"
