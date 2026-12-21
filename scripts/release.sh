#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
tag=${1:?Pass vX.Y.Z}
version=$(PYTHONPATH=quickshell/music python3 -c 'from version import __version__; print(__version__)')
[[ $tag == "v$version" ]]
test -f "releases/$tag.md"
[[ -z $(git status --porcelain) ]] || { echo 'Commit changes before releasing' >&2; exit 1; }
git fetch origin main --tags
[[ $(git rev-parse HEAD) == "$(git rev-parse origin/main)" ]] || { echo 'Release the current origin/main commit' >&2; exit 1; }
if git show-ref --verify --quiet "refs/tags/$tag"; then
    echo 'Tag already exists; inspect its workflow instead of moving it' >&2
    exit 1
fi
test "$(gh api "repos/{owner}/{repo}/releases" --jq "map(select(.tag_name == \"$tag\")) | length")" -eq 0
git tag -a "$tag" -m "Quickshell Music $version"
git push origin "refs/tags/$tag"
gh workflow run appimage.yml --ref main -f "release_tag=$tag"
