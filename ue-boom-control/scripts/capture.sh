#!/bin/bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
APP="$ROOT/dist/UE Boom Control.app"
BIN="$APP/Contents/MacOS/UEBoomControl"
DEST="${1:-$ROOT/screenshots}"
mkdir -p "$DEST"
ARTWORK="$ROOT/assets/approved/v1/full"
[[ -s "$ARTWORK/tropical.png" ]] || { echo 'Full-resolution tropical artwork is required for CI screenshots' >&2; exit 1; }
# Do not capture an existing user's desktop or actual Bluetooth/media metadata.
for lang in en vi fr es de ja zh-Hans; do
  pages="main settings"
  if [[ "$lang" == en || "$lang" == vi ]]; then pages="main main-disconnected speaker device paired actions media schedule settings settings-advanced appearance settings-full speaker-eq eq-custom-name speaker-language speaker-language-picker speaker-language-unknown speaker-info"; fi
  for page in $pages; do
    out="$DEST/$page-$lang.png"
    rm -f "$out"
    "$BIN" --capture-ui --language "$lang" --page "$page" --finish tropical --speaker-size 100 --artwork-dir "$ARTWORK" --output "$out" > "$DEST/capture-$page-$lang.log" 2>&1 &
    pid=$!
    for n in {1..60}; do
      if ! kill -0 "$pid" 2>/dev/null; then break; fi
      sleep 1
    done
    if kill -0 "$pid" 2>/dev/null; then kill "$pid"; wait "$pid" || true; echo "Screenshot timed out: $page-$lang"; cat "$DEST/capture-$page-$lang.log"; exit 1; fi
    wait "$pid" || { cat "$DEST/capture-$page-$lang.log"; exit 1; }
    [[ -s "$out" ]]; sips -g pixelWidth -g pixelHeight "$out"
    if [[ "$page" == main || "$page" == main-disconnected ]]; then
      width=$(sips -g pixelWidth "$out" | awk '/pixelWidth:/ {print $2}')
      [[ "$width" -ge 1476 ]] || { echo "Main screenshot is not Retina: $width" >&2; exit 1; }
    fi
    rm -f "$DEST/capture-$page-$lang.log"
  done
done

# Attach provenance to the screenshot-only artifact; fixture data is not speaker telemetry.
printf 'Commit: %s\nSource: actual compiled macOS SwiftUI application, isolated CI capture.\nBluetooth: no physical speaker; all sample device and EQ values are fixtures.\n' "$(git -C "$ROOT" rev-parse HEAD)" > "$DEST/BUILD.txt"
(cd "$DEST"; shasum -a 256 ./*.png > SHA256SUMS.txt)
