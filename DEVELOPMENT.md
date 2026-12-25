# Quickshell Music development

[README](README.md) · [User reference](TECHNICAL.md)

## Working on the player

Source development runs directly from QML and Python. The AppImage recipe builds
Quickshell against a matching Qt SDK and bundles the runtime. Launching against
a real MPD can change queues, playlists and local history. Use isolated MPD and
XDG directories for automated checks.

## Components

| Path | Responsibility |
| --- | --- |
| `quickshell/music/Player.qml` | Shared player interface and view models |
| `quickshell/music/shell.qml` | Pyprland window and Python backend lifecycle |
| `quickshell/music/window.qml` | Standalone window and Python backend lifecycle |
| `quickshell/music/volume.qml`, `VolumeOverlay.qml` | MPD volume monitor and Hyprland overlay |
| `quickshell/music/music.py`, `mpd.py` | MPD protocol, controls, playlists and streamed state |
| `quickshell/music/settings.py` | Validated shared TOML configuration and atomic compare-and-save |
| `quickshell/music/launcher.py`, `setup.qml`, `SetupView.qml` | Launch modes and first-run setup |
| `quickshell/music/deployment.py` | Per-user app installation and managed MPD service lifecycle |
| `packaging/`, `.github/workflows/appimage.yml` | AppDir recipe, notices, smoke checks, APK signing and the release workflow |
| `android/` | Standalone Android app, see [Android app](#android-app) |
| `quickshell/music/history.py` | Shared SQLite history, favorites and listening-time accounting |
| `quickshell/music/library.py` | Music-tree discovery and opt-in completed-download import |
| `waybar/`, `pypr/`, `hypr/`, `desktop/` | User integration samples |
| `tests/` | Isolated Python integration tests and Qt Quick component tests |

The two player windows share `Player.qml`. Each starts a Python `panel` process,
sends one JSON array per input line and receives JSON updates on stdout.
For example, `["volume", 65]` sets MPD volume. Keep volume values as integers
from 0 through 100. Playlist edits (`playlist_add`, `playlist_move` and
`playlist_remove`) take an object. Moves and removals name the track by index and
file and send the playlist's `files` as last received, so an edit of a playlist
that changed meanwhile is rejected. The `bar` mode emits Waybar
JSON, while `watch-volume` emits integer volume lines for the overlay.

One history owner is chosen through a nonblocking file lock across player and
bar processes. SQLite stores favorites, aggregate counts, the recent play list
and resumable listening state. The download importer runs in a single worker
thread so probing and moving files does not block MPD input. Do not make the
volume-only fast path bypass a due listening-time check.

The MPD connection has a four-second socket timeout, while idle waits allow
MPD to remain quiet. Player windows and the overlay reconnect after three
seconds. File import subprocesses have separate timeouts. Preserve the existing
no-overwrite move behavior and opt-in baseline when changing import logic.

## Validation

From the repository root:

```sh
python3 -m unittest discover -s tests -v
```

The tests need Python 3.11 or newer for `tomllib`, Git, MPD, mpc, ffprobe, fuser
and GNU mv with `--update=none-fail`. They use temporary homes, generated WAV
tracks and private MPD instances with silent output, so they do not use the
normal playback queue or music library.

For the Qt Quick checks, the Qt 6 runner path on Arch is:

```sh
QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software /usr/lib/qt6/bin/qmltestrunner -input tests
```

Locate the equivalent `qmltestrunner` path on other distributions. The checks
exercise tabs, scrolling, page shortcuts, the song menu, volume controls, queue
ordering, recent history, overlay animation and the setup form. One check fails
when setup's colors, font or shared sizes differ from the player's. They do not
verify compositor positioning, click-through behavior or Pyprland integration.
Run those checks separately with permission to interact with the desktop.

For desktop-entry syntax:

```sh
desktop-file-validate desktop/quickshell-music.desktop
```

The [README images](docs/images) render the real `Player.qml` and
`SetupView.qml` components with fictional demo records under Qt's offscreen
platform. They show interface states, not a connection to a live music
collection or compositor behavior.

## Android app

`android/` is a separate Gradle project with one module, `:app`. It is written in
Kotlin with Jetpack Compose, Media3 and Room, and shares no code with the desktop
player. It takes only its version from `quickshell/music/version.py`.

| Package below `io.github.firstp1ck.quickshellmusic` | Responsibility |
| --- | --- |
| `data` | Room database and its migrations |
| `library` | Music folder, scan, tags and the private-song rule |
| `playlists` | Playlist edits and `.m3u8` import |
| `playback` | Media service, queue and play counting |
| `ui` | Compose interface |

The build needs Java 17 and an Android SDK with platform 37.2 and build tools
37.0.0. With Google's command-line tools:

```sh
sdkmanager --install 'platforms;android-37.2' 'build-tools;37.0.0'
```

Set `ANDROID_HOME` to the SDK folder. Platform 37.0 or other build tools do not
replace these versions: Gradle would try to download the missing ones into the
SDK, which fails when that folder is read-only.

From the repository root:

```sh
android/gradlew -p android :app:testDebugUnitTest :app:lintDebug
android/gradlew -p android :app:assembleDebug
android/gradlew -p android :app:assembleRelease
```

The tests run on the PC and need no phone or emulator. The debug build has the ID
suffix `.debug`, so it installs next to the real app and never touches its data.
`assembleRelease` writes an unsigned APK to
`android/app/build/outputs/apk/release/app-release-unsigned.apk`. Android cannot
install it until `packaging/sign-apk.sh` has signed it. See
[the release procedure](RELEASING.md#android-signing-key).

`tests/test_release.py` checks the signing script with a throwaway key. Those
checks need `aapt2`, `apksigner` and `zipalign` from the build tools in `PATH`,
`keytool` and an SDK platform. They are skipped when something is missing.

## Setup and persistence contract

The launcher opens setup when `config.toml` is missing or incomplete. Setup's
Python process owns config writes and service operations; QML only sends the
form and renders progress or errors. The launcher waits for setup exit code 10
before opening the chosen player mode. This keeps the original AppImage mount
alive until the wizard's backend exits.

The first save validates the music directory and verifies MPD. Managed mode
requires an installed stable executable. MPD runs as a separate systemd user
service with its own config/state, independent of player windows. Existing
services are not adopted or overwritten. A failed managed reconfiguration
restores previous service files and activation state. Config writes compare the
original bytes under a lock so a concurrent edit is preserved.

TOML settings take precedence once present. Without TOML, direct Python/QML
source invocations keep legacy defaults and environment support. Playlists use
paths relative to their configured directory. History keeps its original XDG
state path and schema. Download baselines record the source directory and
exclude files present at activation; legacy baselines remain readable.

## Build an AppImage

The supported recipe runs in Ubuntu 24.04 and produces x86-64 output targeting
glibc 2.39+. It pins Quickshell 0.3.2 by commit, Qt 6.8.3, aqtinstall 3.3.0, the
font checksum, GNU coreutils 9.6 source checksum and linuxdeploy checksum.
Ubuntu package revisions are recorded in the artifact inventory, including
compiled header dependencies. Apt repositories track security updates,
so rebuilds are not guaranteed byte-identical. Treat checksum mismatches as a
runtime update requiring review, never silently remove verification.

From the repository root, with Docker available:

```sh
mkdir -p dist
docker run --rm --memory=5g --memory-swap=5g --cpus=2 --pids-limit=512 -e RUN_TESTS=1 -e BUILD_JOBS=2 \
  -v "$PWD:/repo:ro" -v "$PWD/dist:/output" ubuntu:24.04 \
  bash /repo/packaging/build-appimage.sh /output
```

The container installs build dependencies internally; it does not install host
packages. The recipe builds Quickshell with the Qt SDK it later bundles. Keep
those versions together because Quickshell uses private Qt interfaces.
AppRun sets the packaged Python, Qt, QML, font and PipeWire client paths.
Host helpers run with their native environment so Pyprland's interpreter and
systemd commands do not inherit bundled Python or library paths.

Output includes a versioned AppImage and corresponding-source tar, each with a
SHA-256 checksum. The smoke check loads the setup component offscreen, starts
bundled MPD with silent output under a temporary home, saves setup, reloads
settings and verifies opt-in download import. It does not change host services. Use
`python3 packaging/smoke.py /absolute/path/to.AppImage`
to repeat that check.

The workflow also runs `packaging/verify-clean-runtime.sh` in a fresh Ubuntu
24.04 container. It installs only graphics runtime libraries, verifies that
Python, Quickshell and MPD are absent, then runs the same smoke check with the
image's own Python. This check passed locally for the built artifact.

`RUN_TESTS=1` also runs Python and offscreen QML checks against that runtime.
The GitHub workflow enables it and runs only when manually dispatched on `main`.
It verifies the supplied release tag matches that main commit, then builds,
checks and publishes the standalone AppImage, the source-inclusive bundle and the
signed Android APK, each with its checksum. PRs, pushes and tags do not trigger builds.
See [the release procedure](RELEASING.md).
Before publication, inspect the generated package inventory,
license notices and source artifact. Bundle dependencies retain their own
licenses; see [THIRD_PARTY.md](packaging/THIRD_PARTY.md). An MIT license for this
repository does not relicense MPD, Qt or Quickshell.

## Remaining compatibility checks

Automated checks do not prove a working systemd user session, physical audio
output, compositor placement or scratchpad behavior on a fresh desktop. Verify
those manually on the intended release environments. Broader desktop support,
other architectures and in-app update discovery are not implemented. Updates
use explicit `--install` operations that preserve configuration and data.
