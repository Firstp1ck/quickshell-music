# Quickshell Music user reference

[First use](README.md#quick-start) · [Contributor guide](DEVELOPMENT.md)

## Requirements and compatibility

The desktop integrations target Linux with Hyprland. The supplied Hyprland rules
use Lua configuration. The standalone player does not need Waybar or Pyprland,
but other desktop environments have not been verified.

All player modes need Quickshell, Qt Quick Controls, Python 3 and a local MPD.
The interface uses JetBrainsMono Nerd Font for text and control icons.
Waybar integration also needs mpc and Pyprland. The volume overlay needs
Hyprland and Quickshell's Hyprland and Wayland modules.

There is no pinned minimum-version matrix. Keep Quickshell compatible with the
installed Qt libraries. The test suite is described in [DEVELOPMENT.md](DEVELOPMENT.md#validation).

## MPD and volume

The player connects to 127.0.0.1, using port 6600 unless `MPD_PORT` is set.
Remote hosts, Unix sockets and MPD password authentication are not configurable
in the player. mpc has its own connection settings, so keep Waybar's mpc commands
pointing at the same local MPD as the player.

Set `MPD_MUSIC_DIR` to MPD's actual music directory if it is not `~/Musik`.
Export it in the environment that starts each player or Waybar instance.
`MPD_PORT` must likewise reach Waybar, Pyprland, the standalone launcher and
the volume overlay. Changing an interactive terminal's environment does not
reconfigure already-running desktop processes.

For independent music volume on PipeWire, use MPD's native `pipewire` output.
On ALSA-only setups, use `mixer_type "software"` in the active `audio_output`
block. The slider controls MPD's mixer across clients. A hardware mixer may also
affect other apps. Without a mixer, volume controls show N/A and are disabled.
Enable MPD's state file if volume should survive MPD restarts.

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
qs -d -n -p "$HOME/.config/quickshell/music/volume.qml"
```

A change in MPD volume displays the percentage on the focused screen for three
seconds. The overlay accepts neither clicks nor keyboard focus. It is separate
from the player window, so closing the standalone player leaves it running.

## Configuration and storage

| Setting or location | Default and effect |
| --- | --- |
| `MPD_MUSIC_DIR` | `~/Musik`, matching MPD's local music directory |
| `MPD_PORT` | `6600`, the local MPD port |
| Player installation | The supplied launcher and integration samples use `~/.config/quickshell/music` |
| Playlists | `Playlists` inside the music root, as UTF-8 M3U8 files with relative paths |
| History and stars | `$XDG_STATE_HOME/quickshell-music/library.sqlite3`, falling back to `~/.local/state/quickshell-music/library.sqlite3` |
| Download import opt-in | `$XDG_CONFIG_HOME/quickshell-music/move-downloads`, falling back to `~/.config/quickshell-music/move-downloads` |

The installation paths in the desktop samples are fixed to `~/.config` even
when `XDG_CONFIG_HOME` differs. History and importer settings do honor their
respective XDG variables.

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

## Optional Downloads import

Enabling this feature **moves files out of `~/Downloads`** into the music root's
`Downloads` folder. Imported titles become visible to MPD clients. It needs
GNU mv supporting `--update=none-fail`, fuser and ffprobe.

With the same music-directory environment used by the player, run once:

```sh
python3 "$HOME/.config/quickshell/music/music.py" enable-downloads
```

Existing audio files are excluded at activation, including after renaming.
New files must stay unchanged across two scans, be closed and pass an audio
probe. Hidden files, symlinks, subfolders and common partial downloads are
skipped. Name collisions receive numbered suffixes. Successful moves leave no
copy or link in the original inbox.

To stop future imports, remove the opt-in file listed above. This does not move
previously imported files back. Re-enabling takes a new baseline of existing
files; remove the old opt-in file first if intentionally resetting it.

## Updates and removal

The quick-start copy commands preserve existing files and therefore do not
upgrade an older installation. Back up the installed player directory before
updating if it contains local changes. Stop its windows and overlay, and pause
Waybar's music processes using your desktop's normal controls. From the updated
repository, replace the installed app files:

```sh
cp -R quickshell/music/. "$HOME/.config/quickshell/music/"
```

Reinstall the icon and desktop entry if they changed, and compare integration
samples with your merged settings. Restart the player, overlay and Waybar.
User history and playlists are stored separately from the installed app files.
Do not replace those with repository content.

To remove the app, stop its instances and remove its installed directory,
desktop entry, icon and music-specific desktop integration. Remove the download
opt-in to disable imports. Keep history and playlists unless intentionally
removing that data too. No uninstaller is supplied.

## Troubleshooting

- **Connecting to MPD:** check that MPD is running locally and `mpc stats`
  reaches the intended instance. Check `MPD_PORT` in every launch environment.
- **Empty library:** check MPD's indexed library and music directory, then use
  the player's refresh button. The player does not import arbitrary folders
  into MPD automatically.
- **Missing icons:** install JetBrainsMono Nerd Font and restart the player.
- **N/A volume:** configure a usable MPD mixer before retrying.
- **Downloads stay in place:** check opt-in, dependencies, completion and file
  exclusions above. Files present at activation are intentionally left alone.
- **Quickshell reports a Qt build mismatch:** resolve the Quickshell/Qt package
  mismatch before relying on the app's behavior.

The Waybar `.NSFW` path-component filter hides only the bar label and tooltip.
It does not hide songs in the player or restrict other MPD clients.
