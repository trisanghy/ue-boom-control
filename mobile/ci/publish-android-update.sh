#!/usr/bin/env bash
# Publish the exact same signed APK on both Android channel names. Never touch main or LAB.
set -euo pipefail
version="$1"; commit="$2"; tools="$3"
repo=trisanghy/ue-boom-control
apk="BOOM-Control-$version.apk"
cert=99a1c5761361183489f60ad953f987de3144a00187da1f3a64df967bd4e7a53f
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
(cd dist/android && sha256sum -c SHA256SUMS.txt)
"$tools/aapt" dump badging "dist/android/$apk" > "$tmp/package"
python3 - "$tmp/package" "$version" <<'PY'
import re,sys,pathlib
s=pathlib.Path(sys.argv[1]).read_text()
assert "name='com.trisanghy.ueboomcontrol'" in s
assert "versionName='"+sys.argv[2]+"'" in s
assert re.search(r"versionCode='[1-9][0-9]*'",s)
PY
# Use authenticated release metadata in CI to avoid shared anonymous API quotas.
# Public APK and checksum downloads below still must succeed without credentials.
public_get() {
  curl --fail --silent --show-error --location --retry 5 --retry-all-errors --retry-delay 3 \
    --connect-timeout 15 --max-time 180 -H 'Cache-Control: no-cache' \
    -H 'User-Agent: BOOM-Control-Android-CI' "$1" -o "$2"
}
scan() {
  local prefix="$1"
  local raw="$tmp/$prefix-pages.json"
  # All pages must be retrieved successfully; never treat HTTP failures as empty.
  gh api --paginate --slurp "repos/$repo/releases?per_page=100" > "$raw" || return 1
  python3 - "$raw" "$tmp/$prefix-1.json" <<'PYSCAN'
import json,sys
with open(sys.argv[1]) as f:
    pages=json.load(f)
assert isinstance(pages,list) and all(isinstance(p,list) for p in pages)
with open(sys.argv[2],'w') as f:
    json.dump([r for p in pages for r in p],f)
PYSCAN
}
scan before
# Enforce increasing versionCode against the newest previously visible compatible APK.
python3 - "$tmp" "$version" <<'PY' > "$tmp/previous"
import glob,json,re,sys
d,version=sys.argv[1:]
key=lambda s: tuple(map(int,s.split('.')))
candidates=[]
for path in glob.glob(d+'/before-[0-9]*.json'):
    for r in json.load(open(path)):
        m=re.fullmatch(r'(?:android-v|mobile-preview-android-v)(\d+\.\d+\.\d+)',r.get('tag_name',''))
        if not m or r.get('draft'): continue
        v=m[1]
        assert key(v)<=key(version), f"Refusing to publish older Android version {version} than {v}"
        if key(v)<key(version):
            name=f'BOOM-Control-{v}.apk'
            url=f"https://github.com/trisanghy/ue-boom-control/releases/download/{r['tag_name']}/{name}"
            if any(a.get('state')=='uploaded' and a.get('name')==name and a.get('browser_download_url')==url for a in r.get('assets',[])):
                candidates.append((key(v),url))
if candidates: print(max(candidates)[1])
PY
if [ -s "$tmp/previous" ]; then
  public_get "$(cat "$tmp/previous")" "$tmp/previous.apk"
  "$tools/aapt" dump badging "$tmp/previous.apk" > "$tmp/previous-package"
  "$tools/apksigner" verify --print-certs "$tmp/previous.apk" > "$tmp/previous-signing"
  python3 - "$tmp/package" "$tmp/previous-package" "$tmp/previous-signing" "$cert" <<'PY'
import pathlib,re,sys
new,old,signing,cert=sys.argv[1:]
get=lambda p:int(re.search(r"versionCode='(\d+)'",pathlib.Path(p).read_text())[1])
assert "name='com.trisanghy.ueboomcontrol'" in pathlib.Path(old).read_text()
assert get(new)>get(old), "Android versionCode must increase"
assert f"certificate SHA-256 digest: {cert}" in pathlib.Path(signing).read_text()
PY
fi
# Only an explicit promotion may publish stable. Verify every Android build
# input against main while using the mobile runner's original signing identity.
stable_source=""
if git log -1 --format=%s "$commit" | grep -Fq '[stable-from-main]'; then
  stable_source=$(gh api "repos/$repo/git/ref/heads/main" --jq .object.sha)
  [[ "$stable_source" =~ ^[a-f0-9]{40}$ ]]
  git fetch --no-tags --depth=1 origin "$stable_source"
  git diff --exit-code "$stable_source" "$commit" -- mobile/android mobile/prepare-artwork.py ue-boom-control/assets/approved
  "$tools/apksigner" verify --print-certs "dist/android/$apk" > "$tmp/current-signing"
  grep -Fx "Signer #1 certificate SHA-256 digest: $cert" "$tmp/current-signing"
fi
# Keep the legacy tag for old clients. Stage both releases before promotion.
for tag in "android-v$version" "mobile-preview-android-v$version"; do
  target="$commit"
  if [[ -n "$stable_source" && "$tag" == "android-v$version" ]]; then target="$stable_source"; fi
  if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
    mkdir "$tmp/$tag"
    gh release download "$tag" --repo "$repo" --pattern "$apk" --pattern SHA256SUMS.txt --dir "$tmp/$tag"
    cmp "$tmp/$tag/$apk" "dist/android/$apk"
    cmp "$tmp/$tag/SHA256SUMS.txt" dist/android/SHA256SUMS.txt
    # Recover a complete draft left by a prior interrupted attempt.
    if [ "$(gh release view "$tag" --repo "$repo" --json isDraft --jq .isDraft)" = true ]; then
      gh release edit "$tag" --repo "$repo" --draft=false --prerelease --latest=false
    fi
  else
    gh release create "$tag" "dist/android/$apk" dist/android/SHA256SUMS.txt dist/android/SIGNING.txt \
      --repo "$repo" --target "$target" --title "BOOM Control Android $version" \
      --notes "Verified compatible Android update from $commit. Same signed APK on both Android update channels." \
      --draft --prerelease --latest=false
    gh release edit "$tag" --repo "$repo" --draft=false --prerelease --latest=false
  fi
done
# Gate CI success on complete, non-draft release metadata AND unauthenticated
# downloads of the exact published bytes, not just the release-create response.
for attempt in 1 2 3 4 5; do
  rm -f "$tmp"/after-*.json
  if scan after && python3 - "$tmp" "$version" <<'PY'
import glob,json,sys
d,v=sys.argv[1:]
rs=[r for p in glob.glob(d+'/after-[0-9]*.json') for r in json.load(open(p))]
for prefix in ('android-v','mobile-preview-android-v'):
    tag=prefix+v
    release=next((r for r in rs if r.get('tag_name')==tag and not r.get('draft')),None)
    if not release: sys.exit(1)
    for n in (f'BOOM-Control-{v}.apk','SHA256SUMS.txt'):
        url=f'https://github.com/trisanghy/ue-boom-control/releases/download/{tag}/{n}'
        if not any(a.get('state')=='uploaded' and a.get('name')==n and a.get('browser_download_url')==url for a in release.get('assets',[])): sys.exit(1)
PY
  then
    for tag in "android-v$version" "mobile-preview-android-v$version"; do
      mkdir -p "$tmp/public-$tag"
      for name in "$apk" SHA256SUMS.txt; do
        public_get "https://github.com/$repo/releases/download/$tag/$name" "$tmp/public-$tag/$name"
        cmp "$tmp/public-$tag/$name" "dist/android/$name"
      done
      (cd "$tmp/public-$tag" && sha256sum -c SHA256SUMS.txt)
    done
    if [[ -n "$stable_source" ]]; then
      tag="android-v$version"
      test "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" = "$stable_source"
      latest_main=$(gh api "repos/$repo/git/ref/heads/main" --jq .object.sha)
      git fetch --no-tags --depth=1 origin "$latest_main"
      git diff --exit-code "$stable_source" "$latest_main" -- mobile/android mobile/prepare-artwork.py ue-boom-control/assets/approved
      gh release edit "$tag" --repo "$repo" --prerelease=false --latest
      test "$(gh release view "$tag" --repo "$repo" --json isDraft,isPrerelease --jq '.isDraft or .isPrerelease')" = false
      bash mobile/ci/publish-update-index.sh stable "$version" "$stable_source"
    fi
    echo "Both public APK channels verified; authenticated metadata and anonymous asset downloads."
    exit 0
  fi
  sleep 10
done
echo "::error::Published Android metadata or public assets could not be verified"; exit 1
