# Bundled runtime

Quickshell Music's own code is MIT licensed. The AppImage also contains independently
licensed software: Quickshell (LGPL-3.0), Qt and its plugins (see the license files in
the matching Qt source release), MPD and codec libraries, Python, PipeWire, GNU
coreutils and JetBrains Mono Nerd Font. These components retain their own licenses.

The build saves Ubuntu package versions and copyright notices in
`usr/share/licenses/quickshell-music` inside the AppImage. The accompanying
`Quickshell_Music-corresponding-sources.tar` contains the matching Ubuntu source
packages, Qt source release, Quickshell checkout and packaging recipe. Distribute
this source artifact alongside the AppImage. Review the generated inventory and
notices before a public release, including any new runtime dependency.

The AppImage can be extracted with `--appimage-extract`. Its Qt libraries remain
shared libraries and may be replaced in the extracted AppDir. Use the same Qt
version when rebuilding Quickshell because it uses Qt private interfaces.

Build tools and their source checkouts are recorded separately in the source
artifact. No project license grants rights to music files supplied by users.
