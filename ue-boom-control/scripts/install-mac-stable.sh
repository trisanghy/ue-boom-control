#!/bin/bash
# Install only published Stable assets from this repository.
set -Eeuo pipefail
REPO="trisanghy/ue-boom-control"
NAME="UE Boom Control.app"
ID="local.ueboom.control"
die(){ echo "$*" >&2; exit 1; }
[[ "$(uname -s)" == Darwin ]] || die "macOS required."
[[ "$(sysctl -n hw.optional.arm64 2>/dev/null || echo 0)" == 1 ]] || die "Apple Silicon is required by the current Stable release."
[[ "$(sw_vers -productVersion | cut -d. -f1)" -ge 13 ]] || die "macOS 13 or later required."
TMP="$(mktemp -d "${TMPDIR:-/tmp}/stable-install.XXXXXX")"
STAGE=""; TARGET=""; MOUNT=""; OK=0
cleanup(){
 if [[ -n "$MOUNT" ]]; then hdiutil detach "$MOUNT" -quiet || true; fi
 if [[ -n "$STAGE" && -d "$STAGE" ]]; then
   if [[ "$OK" == 0 && -e "$STAGE/previous.app" ]]; then
     if [[ ! -e "$TARGET" && ! -L "$TARGET" ]]; then mv "$STAGE/previous.app" "$TARGET" || { echo "Backup retained: $STAGE" >&2; STAGE=""; }; else echo "Backup retained: $STAGE" >&2; STAGE=""; fi
   fi
   [[ -z "$STAGE" ]] || rm -rf -- "$STAGE"
 fi
 rm -rf -- "$TMP"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
curl -fsSL --retry 3 "https://api.github.com/repos/$REPO/releases?per_page=100" -o "$TMP/release.json"
INFO="$(/usr/bin/osascript -l JavaScript -e '
function run(argv){
 ObjC.import("Foundation");
 var r=JSON.parse(ObjC.unwrap($.NSString.stringWithContentsOfFileEncodingError($(argv[0]),4,null)));
 var releases=Array.isArray(r)?r:[r];
 var re=/^macos-v\d+\.\d+\.\d+$/;
 var assetRe=/^UE-Boom-Control-arm64\.dmg$/;
 for(var i=0;i<releases.length;i++){
  var x=releases[i]; if(x.draft||x.prerelease||!re.test(x.tag_name))continue;
  var a=x.assets.filter(function(a){return assetRe.test(a.name)&&a.size>0;});
  var s=x.assets.filter(function(a){return a.name==="SHA256SUMS.txt"&&a.size>0;});
  if(a.length!==1||s.length!==1)throw Error("Latest Stable missing required assets");
  return [x.tag_name,a[0].name,a[0].browser_download_url,s[0].browser_download_url].join("|");
 }return "NO_STABLE";
}' "$TMP/release.json")"
if [[ "$INFO" == NO_STABLE ]]; then
  echo "No macOS Stable release; using verified branch DMG."
  curl -fsSL --retry 3 "https://raw.githubusercontent.com/$REPO/main/ue-boom-control/scripts/install.sh" -o "$TMP/branch-install.sh"
  /bin/bash "$TMP/branch-install.sh"
  exit $?
fi
IFS='|' read -r TAG ASSET URL SUMS <<< "$INFO"
BASE="https://github.com/$REPO/releases/download/$TAG"
[[ "$URL" == "$BASE/$ASSET" && "$SUMS" == "$BASE/SHA256SUMS.txt" && "$ASSET" != */* ]] || die "Unexpected asset URL"
curl -fsSL --retry 3 "$URL" -o "$TMP/app.dmg"
curl -fsSL --retry 3 "$SUMS" -o "$TMP/sums"
EXPECTED="$(awk -v f="$ASSET" '$2==f || $2=="*"f {print tolower($1)}' "$TMP/sums")"
[[ "$EXPECTED" =~ ^[a-f0-9]{64}$ ]] || die "Missing or ambiguous SHA256"
[[ "$(shasum -a 256 "$TMP/app.dmg" | awk '{print $1}')" == "$EXPECTED" ]] || die "SHA256 mismatch"
mkdir "$TMP/mount"
hdiutil attach "$TMP/app.dmg" -readonly -nobrowse -mountpoint "$TMP/mount" -quiet
MOUNT="$TMP/mount"
APP="$MOUNT/$NAME"
[[ -d "$APP" && ! -L "$APP" ]] || die "Unexpected DMG layout"
[[ "$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Contents/Info.plist")" == "$ID" ]] || die "Unexpected bundle ID"
codesign --verify --deep --strict "$APP"
RUNNING="$(/usr/bin/osascript -l JavaScript -e 'ObjC.import("AppKit"); $.NSRunningApplication.runningApplicationsWithBundleIdentifier($("local.ueboom.control")).count')"
[[ "$RUNNING" == 0 ]] || die "Quit the application and retry."
DEST="$HOME/Applications"
if [[ -e "/Applications/$NAME" || -L "/Applications/$NAME" ]]; then DEST="/Applications"; fi
mkdir -p "$DEST"
TARGET="$DEST/$NAME"
[[ ! -L "$TARGET" && -w "$DEST" ]] || die "Destination is not writable or is a symlink"
if [[ -e "$TARGET" ]]; then
 [[ "$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$TARGET/Contents/Info.plist")" == "$ID" ]] || die "Refusing to replace unrelated app"
fi
STAGE="$(mktemp -d "$DEST/.stable-install.XXXXXX")"
ditto "$APP" "$STAGE/new.app"
codesign --verify --deep --strict "$STAGE/new.app"
if [[ -e "$TARGET" ]]; then mv "$TARGET" "$STAGE/previous.app"; fi
mv "$STAGE/new.app" "$TARGET"
OK=1
echo "Installed $TAG: $TARGET"
open -a "$TARGET" || true
