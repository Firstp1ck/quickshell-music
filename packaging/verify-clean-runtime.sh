#!/usr/bin/env bash
# Run in an otherwise unmodified Ubuntu 24.04 container.
set -euo pipefail
image=$(realpath "${1:?Pass the AppImage path}")
tests=$(cd -- "$(dirname -- "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y --no-install-recommends libgl1 libegl1 libopengl0 libdrm2 libgbm1 > "$scratch/apt.log"
for program in python3 qs mpd; do
    if command -v "$program"; then
        echo "Expected a clean container without $program" >&2
        exit 1
    fi
done
cd "$scratch"
"$image" --appimage-extract > /dev/null
PYTHONHOME="$scratch/squashfs-root/usr" LD_LIBRARY_PATH="$scratch/squashfs-root/usr/lib" \
    "$scratch/squashfs-root/usr/bin/python3" "$tests/smoke.py" "$image"
