#!/usr/bin/env bash
# Run inside Ubuntu 24.04 as root; output is the only required writable mount.
set -euo pipefail
repo=$(cd -- "$(dirname -- "$0")/.." && pwd)
output=${1:?Pass an output directory}
mkdir -p "$output"
work="$output/../work"
mkdir -p "$work"
export DEBIAN_FRONTEND=noninteractive
export LANG=C.UTF-8
build_jobs=${BUILD_JOBS:-4}
[[ $build_jobs =~ ^[1-4]$ ]] || { echo 'BUILD_JOBS must be between 1 and 4' >&2; exit 1; }
sed -i 's/Types: deb$/Types: deb deb-src/' /etc/apt/sources.list.d/ubuntu.sources
apt-get update
apt-get install -y --no-install-recommends build-essential cmake ninja-build git curl ca-certificates \
    python3 python3-venv python3-dev patchelf file desktop-file-utils zsync squashfs-tools \
    mpd mpc ffmpeg psmisc coreutils pipewire-bin libpipewire-0.3-modules libspa-0.2-modules \
    libwayland-dev wayland-protocols libgl1-mesa-dev libegl1-mesa-dev libxkbcommon-dev \
    libcli11-dev libdrm-dev libfontconfig1-dev libdbus-1-3 libxcb-cursor0 libxcb-icccm4 libxcb-keysyms1 \
    libxcb-shape0 libxcb-xinerama0 libxcb-xkb1 libxkbcommon-x11-0 libxcb-image0 \
    libxcb-render-util0 libxcb-randr0 libxcb-util1 libxcb-sync1 libxcb-xfixes0
python3 -m venv "$work/venv"
"$work/venv/bin/pip" install 'aqtinstall==3.3.0'
qt_version=6.8.3
qs_commit=4f508be500dea6e5732cc3d50382a0048b17e7b1
cache="$output/../cache"
mkdir -p "$cache"
qt="$cache/Qt/$qt_version/gcc_64"
if [[ ! -f "$qt/bin/qmake" ]]; then
    "$work/venv/bin/aqt" install-qt linux desktop "$qt_version" linux_gcc_64 -O "$cache/Qt" -m qtshadertools
fi
coreutils="$cache/coreutils-9.6"
if [[ ! -x "$coreutils/src/mv" ]]; then
    curl --fail --location --retry 3 --max-time 300 https://ftp.gnu.org/gnu/coreutils/coreutils-9.6.tar.xz -o "$cache/coreutils-9.6.tar.xz"
    printf '%s  %s\n' 7a0124327b398fd9eb1a6abde583389821422c744ffa10734b24f557610d3283 "$cache/coreutils-9.6.tar.xz" | sha256sum --check
    tar -xJf "$cache/coreutils-9.6.tar.xz" -C "$cache"
    (cd "$coreutils"; FORCE_UNSAFE_CONFIGURE=1 ./configure --disable-nls
        make --jobs="$build_jobs" -f Makefile -f "$repo/packaging/coreutils-prep.mk" generated
        make --jobs="$build_jobs" src/mv)
fi
export PATH="$coreutils/src:$PATH"
if [[ ${RUN_TESTS:-0} == 1 ]]; then
    # Root ignores write protection, so tests with read-only folders would fail without this.
    setpriv --bounding-set=-dac_override python3 -m unittest discover -s "$repo/tests" -v
fi
export PATH="$qt/bin:$PATH" LD_LIBRARY_PATH="$qt/lib"
if [[ ! -d "$work/quickshell/.git" ]]; then
    git clone --filter=blob:none https://github.com/quickshell-mirror/quickshell.git "$work/quickshell"
fi
git -C "$work/quickshell" checkout --detach "$qs_commit"
git -C "$work/quickshell" submodule update --init --recursive
flags=()
for feature in USE_JEMALLOC CRASH_HANDLER X11 I3 SERVICE_STATUS_NOTIFIER SERVICE_PIPEWIRE \
    SERVICE_MPRIS SERVICE_PAM SERVICE_POLKIT SERVICE_GREETD SERVICE_UPOWER \
    SERVICE_NOTIFICATIONS BLUETOOTH NETWORK WAYLAND_SESSION_LOCK \
    HYPRLAND_GLOBAL_SHORTCUTS HYPRLAND_FOCUS_GRAB HYPRLAND_SURFACE_EXTENSIONS SCREENCOPY; do
    flags+=("-D$feature=OFF")
done
cmake -S "$work/quickshell" -B "$work/qs-build" -GNinja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_PREFIX_PATH="$qt" -DCMAKE_INSTALL_PREFIX=/usr -DDISTRIBUTOR=QuickshellMusic \
    -DINSTALL_QML_PREFIX=lib/qt6/qml "${flags[@]}"
cmake --build "$work/qs-build" --parallel "$build_jobs"
if [[ ${RUN_TESTS:-0} == 1 ]]; then
    QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software "$qt/bin/qmltestrunner" -input "$repo/tests"
fi
app="$work/Quickshell_Music.AppDir"
rm -rf "$app"
mkdir -p "$app/usr/bin" "$app/usr/lib" "$app/usr/share/quickshell-music" "$app/usr/share/licenses/quickshell-music"
install -m755 "$work/qs-build/src/quickshell" "$app/usr/bin/qs"
for binary in python3.12 mpd ffprobe fuser mv; do
    cp -L "$(command -v "$binary")" "$app/usr/bin/$binary"
done
ln -s python3.12 "$app/usr/bin/python3"
cp -a /usr/lib/python3.12 "$app/usr/lib/"
find "$app/usr/lib/python3.12" -type d -name __pycache__ -prune -exec rm -rf {} +
cp -a "$qt/qml" "$app/usr/qml"
cp -a "$qt/plugins" "$app/usr/plugins"
find "$app/usr/qml" "$app/usr/plugins" -type f \( -name '*.o' -o -name '*.a' -o -name '*.prl' -o -name '*.cmake' \) -delete
for plugin in designer help qmllint qmlls qmltooling sqldrivers networkinformation platformthemes printsupport; do
    rm -rf "$app/usr/plugins/$plugin"
done
# Keep runtime libraries only; Qt development archives are not runtime dependencies.
cp -a "$qt"/lib/libQt6*.so* "$app/usr/lib/"
# linuxdeploy excludes these as desktop libraries. Keep the audio clients and
# font stack with their bundled plugins; graphics drivers/glibc stay on the host.
for library in asound com_err expat fontconfig freetype fribidi gmp gpg-error harfbuzz \
    jack pipewire-0.3 usb-1.0 wayland-client X11 X11-xcb xcb xcb-dri3 z; do
    original=$(ldconfig -p | awk -v name="lib$library.so" '!found && $1 ~ "^"name"\\." {print $NF; found=1}')
    if [[ -n "$original" ]]; then cp -L "$original" "$app/usr/lib/$(basename "$original")"; fi
done
cp -a /usr/lib/x86_64-linux-gnu/pipewire-0.3 /usr/lib/x86_64-linux-gnu/spa-0.2 "$app/usr/lib/"
cp -a /usr/share/pipewire "$app/usr/share/"
cp "$repo"/quickshell/music/*.{py,qml,svg,sh} "$app/usr/share/quickshell-music/"
cp "$repo/packaging/AppRun" "$app/AppRun"
mkdir -p "$app/usr/etc/fonts"
cp "$repo/packaging/fonts.conf" "$app/usr/etc/fonts/fonts.conf"
chmod +x "$app/AppRun"
cp "$repo/packaging/quickshell-music.desktop" "$app/quickshell-music.desktop"
cp "$repo/quickshell/music/icon.svg" "$app/quickshell-music.svg"
printf '[Paths]\nPrefix=..\nLibraries=lib\nPlugins=plugins\nQmlImports=qml\n' > "$app/usr/bin/qt.conf"
fetch() {
    curl --fail --location --retry 3 --max-time 300 "$1" -o "$2"
    printf '%s  %s\n' "$3" "$2" | sha256sum --check
}
fetch https://raw.githubusercontent.com/ryanoasis/nerd-fonts/v3.3.0/patched-fonts/JetBrainsMono/Ligatures/Regular/JetBrainsMonoNerdFont-Regular.ttf \
    "$app/usr/share/quickshell-music/font.ttf" c8af9dfd91f01293a7e0fa6f3481c2827042c853d2d5a71dbf5f012fdee6925f
fetch https://github.com/linuxdeploy/linuxdeploy/releases/download/continuous/linuxdeploy-x86_64.AppImage \
    "$work/linuxdeploy.AppImage" 36afdc02a991409fc418c110ecc23b1d0e89b792b437551d64a165c585efb0a1
fetch https://github.com/AppImage/type2-runtime/releases/download/continuous/runtime-x86_64 \
    "$work/runtime-x86_64" 617aa77314d57c8b8e4fae9c3f0b35af7b30d5529cb69e98f64f92510ed98a46
# Keep the embedded runtime matched to the source revision in collect-notices.py.
export LDAI_RUNTIME_FILE="$work/runtime-x86_64"
chmod +x "$work/linuxdeploy.AppImage"
cd "$work"
"$work/linuxdeploy.AppImage" --appimage-extract >/dev/null
deploy="$work/squashfs-root/usr/bin/linuxdeploy"
# Deploy every ELF plugin and Python extension too, including dynamically loaded clients.
args=()
while IFS= read -r -d '' elf; do
    info=$(file -b "$elf")
    if [[ $info == ELF* && $info != *relocatable* ]]; then args+=(--library "$elf"); fi
done < <(find "$app/usr/lib" "$app/usr/qml" "$app/usr/plugins" -type f -print0)
"$deploy" --appdir "$app" --executable "$app/usr/bin/qs" --executable "$app/usr/bin/python3.12" \
    --executable "$app/usr/bin/mpd" --executable "$app/usr/bin/ffprobe" \
    --executable "$app/usr/bin/fuser" --executable "$app/usr/bin/mv" "${args[@]}" \
    --desktop-file "$app/quickshell-music.desktop" --icon-file "$app/quickshell-music.svg" \
    --custom-apprun "$repo/packaging/AppRun"
python3 "$repo/packaging/collect-notices.py" "$app" "$output" "$work/quickshell" "$qt_version" "$qt"
version=$(PYTHONPATH="$repo/quickshell/music" python3 -c 'from version import __version__; print(__version__)')
export OUTPUT="$output/Quickshell_Music-$version-x86_64.AppImage" ARCH=x86_64
export APPIMAGE_EXTRACT_AND_RUN=1
"$deploy" --appdir "$app" --output appimage
(cd "$output"
    sha256sum "$(basename "$OUTPUT")" > "$(basename "$OUTPUT").sha256"
    sha256sum Quickshell_Music-corresponding-sources.tar > Quickshell_Music-corresponding-sources.tar.sha256)
"$OUTPUT" --appimage-extract-and-run --diagnose
python3 "$repo/packaging/smoke.py" "$OUTPUT"
