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
# --check takes the name from inside the file, so make sure it names that file.
for file in "$image" "$sources" "$apk"; do
    [[ $(sha256sum "$file") == "$(<"$file.sha256")" ]] || { echo "Wrong checksum file for $file" >&2; exit 1; }
done
tar -cf "$bundle" "$image" "$image.sha256" "$sources" "$sources.sha256"
sha256sum "$bundle" > "$bundle.sha256"
assets=("$image" "$image.sha256" "$bundle" "$bundle.sha256" "$apk" "$apk.sha256")
# Fail before uploading rather than exceed GitHub's per-asset limit.
[[ $(stat -c %s "$bundle") -lt 2147483648 ]]
# release.sh can move an unpublished tag while a run waits for approval, before its
# failed jobs are rerun or during the upload. That run must not publish its files
# under the new tag. Local runs have no GITHUB_SHA.
check_tag() {
    [[ -n ${GITHUB_SHA:-} ]] || return 0
    local refs commit
    refs=$(timeout 60 git -C "$repo" ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}") ||
        { echo "Cannot read tag $tag from origin" >&2; exit 1; }
    # An annotated tag names its commit in the peeled ^{} entry.
    commit=$(awk -v ref="refs/tags/$tag" '
        $2 == ref { direct = $1 }
        $2 == ref "^{}" { peeled = $1 }
        END { print peeled != "" ? peeled : direct }' <<< "$refs")
    [[ -n $commit ]] || { echo "Tag $tag is missing on origin" >&2; exit 1; }
    [[ $commit == "$GITHUB_SHA" ]] ||
        { echo "Tag $tag now points to $commit, but this run built $GITHUB_SHA. Nothing was published." >&2; exit 1; }
}
check_tag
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
check_tag
gh release edit "$tag" --draft=false --notes-file "$notes"
gh release view "$tag" --json url,isDraft,assets
