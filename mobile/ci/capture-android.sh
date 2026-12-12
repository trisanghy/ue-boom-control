#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
out=dist/screenshots/android
mkdir -p "$out"
trap 'rc=$?; if [ "$rc" -ne 0 ]; then echo "Capture failed (line $LINENO, status $rc)" >&2; adb exec-out screencap -p > "$out/failure-screen.png" || true; adb logcat -b crash -d > "$out/failure-crash.txt" || true; adb logcat -b main -b system -d -t 4000 > "$out/failure-logcat.txt" || true; fi' EXIT
pkg=com.trisanghy.ueboomcontrol
adb wait-for-device
adb install -r mobile/android/app/build/outputs/apk/debug/app-debug.apk
adb shell input keyevent 82
# The background Pixel Launcher may ANR on cold emulator boot. Do not
# suppress or accept an ANR/crash from the app under test.
adb shell settings put global anr_show_background 0
dump_app_ui() {
  local dest="$1"
  local attempt result
  for attempt in {1..12}; do
    if adb shell uiautomator dump /sdcard/boom-current.xml >/dev/null 2>&1 && adb pull /sdcard/boom-current.xml "$dest" >/dev/null 2>&1; then
      result=$(python3 - "$dest" "$pkg" <<'PY'
import re, sys, xml.etree.ElementTree as ET
nodes=list(ET.parse(sys.argv[1]).iter("node"))
texts=[n.get("text","") for n in nodes]
if any("Pixel Launcher isn't responding" in t for t in texts):
    for n in nodes:
        if n.get("resource-id")=="android:id/aerr_close":
            a,b,c,d=map(int,re.findall(r"\d+",n.get("bounds")))
            print("launcher", (a+c)//2, (b+d)//2)
            break
    else: print("retry")
elif any("isn't responding" in t or "keeps stopping" in t for t in texts):
    print("app_error")
elif any(n.get("resource-id")=="android:id/immersive_cling_title" for n in nodes):
    for n in nodes:
        if n.get("package")=="android" and n.get("resource-id")=="android:id/ok":
            a,b,c,d=map(int,re.findall(r"\d+",n.get("bounds")))
            print("immersive", (a+c)//2, (b+d)//2)
            break
    else: print("retry")
elif any(n.get("package")==sys.argv[2] for n in nodes):
    print("ok")
else:
    print("retry")
PY
)
      case "$result" in
        ok) return 0 ;;
        app_error) echo "Unexpected ANR/crash dialog; refusing screenshot" >&2; return 1 ;;
        immersive\ *) read -r _ x y <<< "$result"; echo "Dismiss Android first-use full-screen hint"; adb shell input tap "$x" "$y" ;;
        launcher\ *) read -r _ x y <<< "$result"; adb shell input tap "$x" "$y"; adb shell am start -W -n "$pkg/.MainActivity" >/dev/null ;;
        *) adb shell am start -W -n "$pkg/.MainActivity" >/dev/null ;;
      esac
    fi
    sleep 2
  done
  adb exec-out screencap -p > "$out/failure-screen.png" || true
  adb logcat -b crash -d > "$out/failure-crash.txt" || true; adb logcat -b main -b system -d -t 4000 > "$out/failure-logcat.txt" || true
  echo "App UI not visible after retries" >&2
  return 1
}
adb logcat -b crash -c || true
adb shell am start -W -n "$pkg/.MainActivity"
sleep 3
capture() {
  dump_app_ui "$out/foreground.xml"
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
grep -F 'Hẹn giờ' "$out/foreground.xml" >/dev/null
if grep -F 'Mở giao diện mở rộng' "$out/foreground.xml"; then exit 1; fi
# Use actual artwork bounds instead of fixed screen coordinates.
swipe_art() {
  local direction="$1"
  read -r x y1 y2 < <(python3 - "$out/foreground.xml" "$direction" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).iter("node"):
    if n.get("content-desc")=="Loa: chạm để bật, giữ 1 giây để tắt":
        a,b,c,d=map(int,re.findall(r"\d+",n.get("bounds")))
        h=d-b
        x=a+(c-a)//5
        if sys.argv[2]=="down": print(x,b+h//6,b+h*5//6)
        else: print(x,b+h*5//6,b+h//6)
        break
else: raise SystemExit("Speaker artwork missing")
PY
)
  adb shell input swipe "$x" "$y1" "$x" "$y2" 450
}
swipe_art down
sleep 1
capture 02-expanded
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/.MainActivity"
sleep 2
capture 02b-restored-expanded
if grep -F 'Về giao diện gốc' "$out/foreground.xml"; then exit 1; fi
grep -F 'Tua bài hát' "$out/foreground.xml" >/dev/null
grep -F 'Bật micro' "$out/foreground.xml" >/dev/null
# Return using a gesture outside the artwork: the whole dashboard accepts it.
read -r sx sy1 sy2 < <(python3 - "$out/foreground.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
root=ET.parse(sys.argv[1])
for n in root.iter("node"):
    if n.get("content-desc")=="Loa: chạm để bật, giữ 1 giây để tắt":
        a,b,c,d=map(int,re.findall(r"\d+",n.get("bounds")))
        print(max(8,a//2), b+(d-b)*5//6,b+(d-b)//6)
        break
else: raise SystemExit("Speaker bounds missing")
PY
)
adb shell input swipe "$sx" "$sy1" "$sx" "$sy2" 450
sleep 1
capture 03-return
grep -F 'Hẹn giờ' "$out/foreground.xml" >/dev/null
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/.MainActivity"
sleep 3
dump_app_ui "$out/ui.xml"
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
dump_app_ui "$out/settings.xml"
grep -F 'Cài đặt' "$out/settings.xml" >/dev/null
python3 - "$out/settings.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
nodes=list(ET.parse(sys.argv[1]).iter("node"))
assert any(n.get("text","").strip().casefold()=="giao diện loa" for n in nodes), "Missing appearance settings section"
assert any(n.get("content-desc")=="Đổi giao diện loa" for n in nodes), "Missing appearance selector"
assert any(n.get("content-desc")=="Kích thước hình loa" for n in nodes), "Missing size selector"
PY
capture 04-settings
dump_app_ui "$out/ui.xml"
read -r x y < <(python3 - "$out/ui.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get("content-desc")=="Đổi giao diện loa":
        a,b,c,d=map(int,re.findall(r"\d+",node.get("bounds")))
        print((a+c)//2,(b+d)//2)
        break
else: raise SystemExit("Appearance control missing")
PY
)
adb shell input tap "$x" "$y"
sleep 2
capture 05-appearance
grep -F '20 giao diện loa' "$out/foreground.xml" >/dev/null
adb shell input keyevent 4
sleep 1
dump_app_ui "$out/size-settings.xml"
read -r x y < <(python3 - "$out/size-settings.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get("content-desc")=="Kích thước hình loa":
        a,b,c,d=map(int,re.findall(r"\d+",node.get("bounds")))
        print((a+c)//2,(b+d)//2)
        break
else: raise SystemExit("Size selector missing")
PY
)
adb shell input tap "$x" "$y"
sleep 2
capture 06-size-popup
python3 - "$out/foreground.xml" <<'PY'
import sys,xml.etree.ElementTree as ET
texts=[n.get("text","") for n in ET.parse(sys.argv[1]).iter("node")]
assert "Kích thước hình loa" in texts, "Size popup missing"
assert any("125%" in t for t in texts), "Size option missing"
PY
rm "$out/ui.xml" "$out/settings.xml" "$out/foreground.xml" "$out/size-settings.xml"
printf 'Source: %s\nActual Android emulator; no physical speaker connected.\n' "$(git rev-parse HEAD)" > "$out/BUILD.txt"
