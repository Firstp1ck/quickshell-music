# Quickshell Music user reference

[First use](README.md#quick-start) · [Contributor guide](DEVELOPMENT.md)

## Requirements and compatibility

The desktop integrations target Linux with Hyprland. The supplied Hyprland rules
use Lua configuration. The standalone player does not need Waybar or Pyprland,
but other desktop environments have not been verified.

The x86-64 AppImage bundles Quickshell 0.3.2 with Qt 6.8.3, Python 3.12,
MPD, the interface font and import helpers. It targets glibc 2.39 or newer.
The host supplies OpenGL/EGL, DRM/GBM and graphics drivers. On Ubuntu these
runtime libraries are `libgl1`, `libegl1`, `libopengl0`, `libdrm2` and `libgbm1`.
Managed MPD requires the host's systemd user session and PipeWire server. The
Waybar and Pyprland samples are optional. The volume overlay needs Hyprland.

### Source installation

Install Quickshell with matching Qt libraries, Qt Quick Controls, Python 3.11+
with `tomllib`, MPD and JetBrainsMono Nerd Font through your distribution.
From the repository root, run:

```sh
python3 quickshell/music/launcher.py
```

First-run setup can use an existing MPD or provision the installed `mpd` binary
as a separate user service. Installation copies app resources into the per-user
data directory, independently of the checkout. Run `python3
quickshell/music/launcher.py --install` from an updated checkout to update them.
Direct `qs -p quickshell/music` and `music.py` invocations retain their legacy
`~/Musik`, port 6600 and environment defaults until a config file is present.

## MPD and volume

Setup offers two modes:

- **Set up MPD for me** installs `quickshell-music-mpd.service` in your systemd
  user configuration. It uses the bundled MPD, binds to 127.0.0.1 on port 6601
  by default, and keeps its database, queue state and stickers under the app's
  state directory. It starts at login and keeps playing when a window closes.
  It does not enable system-wide services or change other MPD configurations.
- **Use an existing MPD** verifies the selected host and port. The selected
  music directory must map to the same local files and relative paths as that
  MPD's library. Remote audio streaming, Unix sockets and MPD password
  authentication are not supported. An unreachable server blocks completion.

Managed MPD uses native PipeWire output for independent music volume. For an
existing ALSA-only MPD, use `mixer_type "software"` in its `audio_output` block.
The slider controls MPD's mixer across clients. Without a mixer it shows N/A.
A hardware mixer may also change other apps' volume.

Check the managed service without opening the player:

```sh
systemctl --user status quickshell-music-mpd.service
journalctl --user -u quickshell-music-mpd.service -n 50
```

## First-run settings

Open `~/.local/bin/quickshell-music --setup` to review setup. A missing config
opens it automatically. Closing it leaves setup incomplete; invalid config is
reported and preserved. Back up an invalid config before repairing or removing
it. Deleting the config does not delete listening history, playlists or MPD state.

The single settings file is
`${XDG_CONFIG_HOME:-~/.config}/quickshell-music/config.toml`. It stores completion,
MPD mode/host/port, music and playlist directories, and the download-import choice
and source folder. Setup starts with the XDG Music folder, falling back to an
existing `~/Musik` or `~/Music`. `MPD_MUSIC_DIR` and `MPD_PORT` are read only before
setup; a saved config takes precedence for every launcher mode and control.

Reopen windows, Waybar's music process and the overlay after changing settings.
For managed MPD, apply connection/library changes through setup so the service
configuration changes with them. Editing only the TOML cannot reconfigure MPD.
Changing managed settings restarts its MPD. If setup fails before saving, it
restores the previous service configuration, activation state and stopped MPD
database/queue files.

## Desktop integration

Install the player first using the [quick start](README.md#quick-start).
Merge the samples into existing configurations; copying a complete sample over
an existing desktop configuration would replace unrelated settings.

### Waybar and the scratchpad

1. Copy the menu and style from the repository root:

   ```sh
   mkdir -p "$HOME/.config/waybar"
   cp -n waybar/music_menu.xml waybar/music.css "$HOME/.config/waybar/"
   ```

2. Enable Pyprland's `scratchpads` plugin and add the music section from
   [pypr/config.toml](pypr/config.toml).
3. Add the two window rules from [hypr/music.lua](hypr/music.lua) to Hyprland's
   Lua configuration. The scratchpad rule removes the compositor border;
   the standalone rule also centers the floating window.
4. Merge `custom/music` from [waybar/config.jsonc](waybar/config.jsonc) and add it
   to the chosen module list without removing existing modules. Import
   `music.css` in the Waybar stylesheet with `@import "music.css";`.
5. Reload Hyprland, Pyprland and Waybar using your existing desktop setup.

Left-click the title to toggle the scratchpad, middle-click to toggle playback,
right-click for the menu, and scroll to change MPD volume by five percentage
points per step. Hiding the scratchpad leaves playback running.

### Volume overlay

Add the startup handler from [hypr/music.lua](hypr/music.lua). For the current
session, start the overlay once:

```sh
"$HOME/.local/bin/quickshell-music" --overlay
```

A change in MPD volume displays the percentage on the focused screen for three
seconds. The overlay accepts neither clicks nor keyboard focus. It is separate
from the player window, so closing the standalone player leaves it running.

## Configuration and storage

| Location | Contents |
| --- | --- |
| `$XDG_CONFIG_HOME/quickshell-music/config.toml` | Shared settings; config home defaults to `~/.config` |
| `$XDG_DATA_HOME/quickshell-music` | Installed AppImage or source app; data home defaults to `~/.local/share` |
| `~/.local/bin/quickshell-music` | Installed launcher |
| `$XDG_DATA_HOME/applications/quickshell-music.desktop` | Application menu entry |
| Selected playlist folder | UTF-8 M3U8 playlists with paths relative to that folder |
| `$XDG_STATE_HOME/quickshell-music/library.sqlite3` | History and favorites; state home defaults to `~/.local/state` |
| `$XDG_STATE_HOME/quickshell-music/mpd` | Managed MPD config, database, queue state and stickers |
| `$XDG_CONFIG_HOME/systemd/user/quickshell-music-mpd.service` | Managed MPD user unit |
| `$XDG_CONFIG_HOME/quickshell-music/move-downloads` | Import activation baseline |

A song earns a play after ten seconds of listening. Pauses preserve listened
time; seeks do not credit skipped audio. Same-song repeats and external seeks
near the loop boundary can be indistinguishable, so counts are approximate in
that case. Keep at least one player or Waybar music instance running to track
listening. The overlay alone does not track it.

History starts when tracking starts. Renaming a song's MPD path gives it a fresh
history record. The player keeps the last 100 recent entries, collapsing
consecutive repeats. Audio tags remain untouched. Preserve both the history file
and playlists when backing up user data. Stop the player and Waybar music
processes before copying or restoring the history file, leaving MPD itself
running if playback should continue.

The music tree is checked every few seconds, including linked folders. MPD still
decides which files to index. Enable external symlinks in MPD when needed for
linked collections. A missing playlist track prevents that playlist loading;
streams cannot be saved by the player.

Right-click edits rewrite the M3U8 file atomically and keep its comments and the
other entries unchanged. A moved song takes its `#EXTINF` line along. If the
destination was saved but the source playlist cannot be changed, the song stays
in both and the player says so. **Play next** needs MPD 0.23 or newer.

## Optional Downloads import

Enabling import **moves new completed audio files out of the selected Downloads
folder** into the music root's `Downloads` folder. Imported titles become
visible to MPD clients. Enable or disable it through setup. Source installs need
GNU mv supporting `--update=none-fail`, fuser and ffprobe; the AppImage includes
these helpers.

Existing audio files are excluded at activation, including after renaming. A new
baseline is taken when re-enabling import or changing its source folder. New
files must stay unchanged across two scans, be closed and pass an audio probe.
Hidden files, symlinks, subfolders and common partial downloads are skipped.
Name collisions receive numbered suffixes. Successful moves leave no copy or
link in the inbox. Disabling import does not move imported files back.

The saved `downloads.enabled` choice takes precedence over the old marker-only
opt-in. For legacy installations without TOML settings, the existing
`music.py enable-downloads` command and removing its marker still work.

## Updates and removal

Close the windows and overlay and pause Waybar's music process before updating.
Run the newer AppImage with `--install` to replace the stable installed copy:

```sh
./Quickshell_Music-0.2.0-x86_64.AppImage --appimage-extract-and-run --install
```

Configuration, history, playlists and MPD state remain separate. A running MPD
continues using its previous runtime until restarted. To use the updated runtime:

```sh
systemctl --user restart quickshell-music-mpd.service
```

Restart the player, overlay and Waybar afterward. Keep a previous AppImage if
you want to roll back the runtime. Reinstall that version with `--install` and
restart the service; avoid downgrading across a future incompatible config
schema without following that release's migration notes.

Remove the installed app and managed service with:

```sh
"$HOME/.local/bin/quickshell-music" --uninstall
```

This stops and disables only the app's managed MPD, removes installed app files,
its command and menu entry, and preserves config, history, music, playlists and
MPD state. Remove any desktop snippets you merged separately. Retained config
still points at the old MPD; reinstall the app or rerun setup before playing.

For backups, close player and bar processes before copying history. Stop managed
MPD before copying its state directory. Back up the settings file, history,
playlists and music separately from the replaceable AppImage. Restore each to
its configured location before restarting the corresponding processes.

### Interrupted managed setup

An interrupted process can leave a `.setup-backup-*` directory under the managed
MPD state directory. Setup refuses another managed change while it is present.
Keep a copy of the entire MPD directory before manual recovery, then stop
`quickshell-music-mpd.service`.

The backup contains the previous database, state and stickers files when they
existed. `recovery.json` records the prior `mpd.conf`, user-unit text, enabled and
running flags, and files that were absent. Restore those recorded versions and
the corresponding saved data before reloading systemd and restoring the prior
activation state. Do not restore an old database over a running MPD. Retain the
backup until the previous library and queue work again, then move it out of the
MPD directory before retrying setup.

If the TOML save completed and only backup cleanup failed, the new configuration
and service are already active. Check them before deciding to restore anything;
the recovery directory can be retained elsewhere instead.

## Troubleshooting

- **Setup fails:** run `quickshell-music --diagnose`. Check the selected folder,
  host and port. A busy managed port requires another port or existing-MPD mode.
- **No systemd user session or PipeWire:** choose an existing MPD configured for
  the available audio system. Setup does not install system packages.
- **Empty library:** check MPD's music directory, permissions and indexed files,
  then request a refresh. Managed MPD scans the selected folder during setup.
- **N/A volume:** configure a usable MPD mixer.
- **Downloads stay in place:** check opt-in, dependencies and exclusions above.
  Files present at activation are intentionally left alone.
- **Invalid config:** preserve a copy before editing it. Unknown schema versions
  are refused; setup never silently replaces invalid settings.
- **AppImage cannot mount:** use `--appimage-extract-and-run`, as the installed
  launcher and service do. This does not require FUSE.
- **Source Quickshell reports a Qt build mismatch:** rebuild Quickshell against
  the installed Qt or use the bundled runtime.
- **Unrelated installation file:** setup refuses to replace an existing command,
  menu entry or icon it cannot identify. Move that file aside yourself after
  reviewing it, then retry. Do not overwrite desktop configurations wholesale.

The Waybar `.NSFW` path-component filter hides only the bar label and tooltip.
It does not hide songs in the player or restrict other MPD clients.
