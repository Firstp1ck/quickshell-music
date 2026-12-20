# Quickshell Music development

[README](README.md) · [User reference](TECHNICAL.md)

## Working on the player

The application runs directly from its QML and Python files. The repository has
no package manifest, lockfile, build step or installer. Launching against a real
MPD can change playback, queues, playlists and local history. Use an isolated
MPD and temporary home for automated checks.

## Components

| Path | Responsibility |
| --- | --- |
| `quickshell/music/Player.qml` | Shared player interface and view models |
| `quickshell/music/shell.qml` | Pyprland window and Python backend lifecycle |
| `quickshell/music/window.qml` | Standalone window and Python backend lifecycle |
| `quickshell/music/volume.qml`, `VolumeOverlay.qml` | MPD volume monitor and Hyprland overlay |
| `quickshell/music/music.py` | Local MPD connection, controls, playlist operations and streamed state |
| `quickshell/music/history.py` | Shared SQLite history, favorites and listening-time accounting |
| `quickshell/music/library.py` | Music-tree discovery and opt-in completed-download import |
| `waybar/`, `pypr/`, `hypr/`, `desktop/` | User integration samples |
| `tests/` | Isolated Python integration tests and Qt Quick component tests |

The two player windows share `Player.qml`. Each starts a Python `panel` process,
sends one JSON array per input line and receives JSON updates on stdout.
For example, `["volume", 65]` sets MPD volume. Keep volume values as integers
from 0 through 100. The `bar` mode emits Waybar JSON, while `watch-volume`
emits integer volume lines for the overlay.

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

The tests need Python 3.11 or newer for `tomllib`, MPD, mpc, ffprobe, fuser
and GNU mv with `--update=none-fail`. They use temporary homes, generated WAV
tracks and private MPD instances with silent output, so they do not use the
normal playback queue or music library.

For the Qt Quick checks, the Qt 6 runner path on Arch is:

```sh
QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software /usr/lib/qt6/bin/qmltestrunner -input tests
```

Locate the equivalent `qmltestrunner` path on other distributions. The checks
exercise scrolling, page shortcuts, volume controls, queue ordering, recent
history and overlay animation. They do not verify compositor positioning,
click-through behavior or Pyprland integration. Run those checks separately
with permission to interact with the desktop.

For desktop-entry syntax:

```sh
desktop-file-validate desktop/quickshell-music.desktop
```

The [README images](docs/images) render the real `Player.qml` component with
fictional demo records under Qt's offscreen platform. They show interface
states, not a connection to a live music collection or compositor behavior.

## Work needed for wider use

These are proposed changes, not existing features:

1. Add one install/update/uninstall entry point with an explicit file list.
   Install app resources independently of the Git checkout, preserve user data,
   and generate integration snippets without replacing users' desktop configs.
2. Centralize user settings. Make the music, playlists and downloads directories
   configurable, honor XDG installation paths, and use one MPD connection
   configuration across Python and mpc commands. Preserve current settings
   during adoption rather than silently redirecting an existing library.
3. Keep standalone playback as the basic install and offer Waybar, Pyprland,
   Hyprland window rules, overlay and download import as separate opt-ins.
   A shared window/backend component could remove duplicated lifecycle code
   from the two window entry points if that code changes further.
4. Add dependency diagnostics, a tested runtime-version matrix and CI for the
   existing isolated checks. Test installation from an arbitrary checkout path
   and with a clean home, including upgrades that preserve history and playlists.
5. Decide how other users receive the app, including repository access, a
   distribution license and a release/version scheme. No `LICENSE`, packaged
   release workflow or repository CI configuration is present today.

Keep app resources together. The current Python modules already separate MPD,
history and file discovery; a new framework or service split is not required
for these adoption changes.
