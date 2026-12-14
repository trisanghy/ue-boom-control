#!/usr/bin/env bash
set -euo pipefail
version=$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' mobile/android/app/build.gradle.kts)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+-lab\.[0-9]+$ ]]
tag="lab-android-v$version"
apk="BOOM-Control-$version.apk"
index=android-update-index-lab
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
base="https://github.com/$GITHUB_REPOSITORY/releases/download"
for file in "$apk" SHA256SUMS.txt; do
  curl -fLsS --retry 8 --retry-all-errors --retry-delay 3 "$base/$tag/$file" -o "$tmp/$file"
  cmp "$tmp/$file" "dist/lab/$file"
done
(cd "$tmp" && sha256sum -c SHA256SUMS.txt)
python3 - "$tmp" "$tag" "$apk" <<'PY'
import hashlib,json,pathlib,sys
root=pathlib.Path(sys.argv[1])
apk=root/sys.argv[3]
(root/"latest.json").write_text(json.dumps({"schema":1,"channel":"lab","tag":sys.argv[2],"sha256":hashlib.sha256(apk.read_bytes()).hexdigest(),"bytes":apk.stat().st_size},separators=(",",":"))+"\n")
PY
if gh release view "$index" >/dev/null 2>&1; then
  gh release upload "$index" "$tmp/latest.json" --clobber
else
  gh release create "$index" "$tmp/latest.json" --target "$GITHUB_SHA" --title "LAB Android update index" --notes "Public metadata for verified LAB APKs." --prerelease --latest=false
fi
curl -fLsS --retry 8 --retry-all-errors --retry-delay 3 "$base/$index/latest.json?check=$GITHUB_RUN_ID" -o "$tmp/public.json"
cmp "$tmp/latest.json" "$tmp/public.json"
echo "Public LAB update index verified."
