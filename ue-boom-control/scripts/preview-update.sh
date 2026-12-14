#!/bin/bash
# Bundled helper: never execute an installer downloaded from the network.
set -euo pipefail
umask 077
newer(){
  awk -v nv="$1" -v nb="$2" -v ov="$3" -v ob="$4" 'BEGIN {
    if(nv !~ /^[0-9]+[.][0-9]+[.][0-9]+$/ || ov !~ /^[0-9]+[.][0-9]+[.][0-9]+$/ || nb !~ /^[0-9]+$/ || ob !~ /^[0-9]+$/) exit 2
    split(nv,n,".");split(ov,o,".")
    for(i=1;i<=3;i++){if(n[i]+0>o[i]+0)exit 0;if(n[i]+0<o[i]+0)exit 1}
    exit !(nb+0>ob+0)
  }'
}
if [[ "${1:-}" == --compare ]]; then shift; newer "$@"; exit $?; fi
[[ $# == 3 && "$(uname -s)" == Darwin && "$(uname -m)" == arm64 ]]
dest="$1"; work="$2"; app_pid="$3"
case "$dest" in "$HOME/Applications/UE Boom Control.app"|"/Applications/UE Boom Control.app") ;; *) exit 1;; esac
[[ "$app_pid" =~ ^[0-9]+$ && "$app_pid" -gt 1 ]]
[[ "$(basename "$work")" =~ ^UEBoomUpdate-[a-fA-F0-9-]{36}$ && -d "$work" && -O "$work" && ! -L "$work" && -d "$dest" && ! -L "$dest" && -f "$work/install.sh" ]]
trap 'rm -rf "$work"' EXIT
plist(){ /usr/libexec/PlistBuddy -c "Print $2" "$1/Contents/Info.plist"; }
[[ "$(plist "$dest" CFBundleIdentifier)" == local.ueboom.control ]]
oldversion="$(plist "$dest" CFBundleShortVersionString)"
oldbuild="$(plist "$dest" CFBundleVersion)"
status(){ printf '%s\n' "$1" > "$work/status.tmp"; mv "$work/status.tmp" "$work/status"; }
root=https://github.com/trisanghy/ue-boom-control/releases/download
/usr/bin/curl -fsSL --retry 3 --connect-timeout 15 --max-time 60 --max-filesize 4096 "$root/macos-preview-channel/UPDATE.txt" -o "$work/UPDATE.txt"
IFS=' ' read -r version build hash extra < "$work/UPDATE.txt"
[[ "$version" =~ ^[0-9]+[.][0-9]+[.][0-9]+$ && "$build" =~ ^[0-9]+$ && "$hash" =~ ^[a-f0-9]{64}$ && -z "${extra:-}" ]]
if newer "$version" "$build" "$oldversion" "$oldbuild"; then :; else rc=$?; [[ "$rc" == 1 ]] && exit 10; exit 1; fi
status download
tag="macos-preview-v$version-build$build"
dmg=UE-Boom-Control-arm64.dmg
/usr/bin/curl -fL --retry 3 --connect-timeout 15 --max-time 180 --max-filesize 15000000 "$root/$tag/$dmg" -o "$work/$dmg"
printf '%s  %s\n' "$hash" "$dmg" > "$work/SHA256SUMS.txt"
(cd "$work"; shasum -a 256 -c SHA256SUMS.txt)
status install
UE_BOOM_INSTALL_DEST="$dest" UE_BOOM_EXPECT_VERSION="$version" UE_BOOM_EXPECT_BUILD="$build" UE_BOOM_UPDATE_QUIT_PID="$app_pid" UE_BOOM_UPDATE_STATUS="$work/status" /bin/bash "$work/install.sh" --local-dist "$work"
