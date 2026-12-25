#!/usr/bin/env bash
set -euo pipefail
repo=$(cd -- "$(dirname -- "$0")/.." && pwd)
tag=${1:?Pass vX.Y.Z}
dist=$(realpath "${2:?Pass the build artifact directory}")
version=$(PYTHONPATH="$repo/quickshell/music" python3 -c 'from version import __version__; print(__version__)')
[[ $tag == "v$version" ]]
notes="$repo/releases/$tag.md"
test -s "$notes"
image="Quickshell_Music-$version-x86_64.AppImage"
sources=Quickshell_Music-corresponding-sources.tar
bundle="Quickshell_Music-$version-x86_64.tar"
apk="Quickshell_Music-$version.apk"
cd "$dist"
sha256sum --check "$image.sha256" "$sources.sha256" "$apk.sha256"
# --check takes the name from inside the file, so make sure it names this APK.
[[ $(sha256sum "$apk") == "$(<"$apk.sha256")" ]] || { echo "Wrong checksum file for $apk" >&2; exit 1; }
tar -cf "$bundle" "$image" "$image.sha256" "$sources" "$sources.sha256"
sha256sum "$bundle" > "$bundle.sha256"
assets=("$image" "$image.sha256" "$bundle" "$bundle.sha256" "$apk" "$apk.sha256")
# Fail before uploading rather than exceed GitHub's per-asset limit.
[[ $(stat -c %s "$bundle") -lt 2147483648 ]]
existing=$(gh api 'repos/{owner}/{repo}/releases' --jq ".[] | select(.tag_name == \"$tag\") | .draft")
if [[ -n $existing ]]; then
    [[ $existing == true ]] || { echo 'Refusing to replace a published release' >&2; exit 1; }
    gh release upload "$tag" "${assets[@]}" --clobber
else
    gh release create "$tag" "${assets[@]}" --verify-tag --draft \
        --title "Quickshell Music $version" --notes-file "$notes"
fi
uploaded_assets=$(gh release view "$tag" --json assets --jq '.assets[].name')
for expected in "${assets[@]}"; do
    grep -Fxq -- "$expected" <<< "$uploaded_assets" || {
        printf 'Missing release asset: %s\n' "$expected" >&2
        exit 1
    }
done
gh release edit "$tag" --draft=false --notes-file "$notes"
gh release view "$tag" --json url,isDraft,assets
