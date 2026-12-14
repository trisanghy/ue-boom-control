#!/usr/bin/env bash
# Publish a quota-independent channel pointer only after the signed APK is public.
set -euo pipefail
channel="$1"; version="$2"; source="$3"
repo=trisanghy/ue-boom-control
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
case "$channel" in
  stable) tag="android-v$version";;
  mobile) tag="mobile-preview-android-v$version";;
  *) exit 1;;
esac
index="android-update-index-$channel"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for name in "BOOM-Control-$version.apk" SHA256SUMS.txt; do
  curl -fLsS --retry 5 --retry-all-errors --retry-delay 3 "https://github.com/$repo/releases/download/$tag/$name" -o "$tmp/$name"
  cmp "$tmp/$name" "dist/android/$name"
done
(cd "$tmp"; sha256sum -c SHA256SUMS.txt)
printf '{"schema":1,"channel":"%s","tag":"%s","source":"%s"}\n' "$channel" "$tag" "$source" > "$tmp/latest.json"
if gh release view "$index" --repo "$repo" >/dev/null 2>&1; then
  gh release upload "$index" "$tmp/latest.json" --clobber --repo "$repo"
else
  gh release create "$index" "$tmp/latest.json" --repo "$repo" --target "$source" --prerelease --latest=false --title "Android $channel update index" --notes "Machine-readable pointer to the verified channel APK."
fi
curl -fLsS --retry 8 --retry-all-errors --retry-delay 3 "https://github.com/$repo/releases/download/$index/latest.json" -o "$tmp/public.json"
cmp "$tmp/public.json" "$tmp/latest.json"
