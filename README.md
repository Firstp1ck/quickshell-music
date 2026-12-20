# Quickshell Music

A searchable MPD player for Hyprland. Open it from Waybar or with `pypr toggle music`.
Playback continues when Pyprland hides the window.

## Controls

- Left-click the Waybar title to show or hide the Pyprland scratchpad.
  Middle-click toggles playback. Right-click opens the controls.
  Scroll up or down over the title to raise or lower MPD volume by
  five percentage points per step.
- When MPD volume changes, the percentage appears in the center of the
  focused screen and fades away three seconds after the last change. It works
  with the player hidden and lets clicks pass through.
- Drag the music volume slider from 0 to 100%, scroll over it, or use its
  arrow keys. Click the speaker to mute and restore the last audible level.
  If the panel starts muted, unmuting defaults to 25%.
- Press Ctrl+D to scroll down one page or Ctrl+U to scroll up one page
  in Library, Queue or Playlists. Both work while typing a search.
- Search the library with Ctrl+F. Click a track to queue it and play it
  immediately, or use + to queue it without interrupting playback.
- Click the star beside a song to favorite it. **Favorites** filters the
  library and works together with search. Sort by **Newest** (date added
  to MPD), **Most played**, **Last played**, **Title A–Z**, or **Folder**.
  Sorting leaves the queue and saved playlists in their original order.
- In Queue, the currently playing track sits at the top followed by upcoming
  tracks (hiding already-played songs). Click a track to play it or use − to
  remove it. To create a playlist, enter a new name and select **Save queue**.
- In Playlists, click a name to expand or collapse its numbered tracks.
  Browsing leaves playback alone. Click a song to start there, or **Play**
  to start at the beginning. The shuffle icon to the left of each playlist
  starts with a random song and shuffles the remaining tracks.
- In **Last played**, browse the last 100 played tracks in reverse
  chronological order. Consecutive plays of the same song collapse into
  one entry, while earlier repeats separated by other songs stay listed.
  Click a track to play it or use + to queue it.
- Starting a playlist replaces the queue and turns off repeat-one. Choosing
  a track or **Play** restores saved order. The saved playlist stays intact.
  Save any queue you want to keep first. Escape hides the window.

Playlists are UTF-8 M3U8 files in `~/Musik/Playlists`, with paths relative
to that directory. Saving never overwrites an existing name. Only local
library entries can be saved. The refresh button asks MPD to rescan the
music directory. A missing track prevents a playlist from loading.

The bar hides titles under a `.NSFW` path component. This only changes
the label and tooltip. MPD clients still have access to the indexed metadata.

## Listening history and discovery

A song earns one play after ten seconds of playback. Pauses preserve the
time already heard. Skipping ahead adds no listening time. A repeat can
earn another play. When another MPD client seeks to zero right as the
same song loops, the playback events can look identical. The player uses
timing to infer a repeat in that case.

One monitor tracks playback even with several bars
and the panel open. Leave at least one instance running. History starts
when tracking starts and is keyed by the song's MPD path, so renaming
a track gives it a fresh record. Counts and stars live in
`$XDG_STATE_HOME/quickshell-music/library.sqlite3` (normally under
`~/.local/state`). The player leaves audio tags untouched.

The monitor checks the music tree every few seconds, including linked
folders. Enable external symlinks in MPD to include linked collections.
MPD still decides which formats and folders to index.

### Optional Downloads import

To **move** new audio files from the top level of `~/Downloads` into
the music root's `Downloads` folder, run this once from the repository.

```sh
python3 quickshell/music/music.py enable-downloads
```

The importer needs GNU mv with `--update=none-fail`, fuser and ffprobe.
It records existing audio files at activation and waits for newly arrived
files to stay unchanged across two scans, close and pass the audio probe.
It skips hidden files, symlinks, subfolders and common partial downloads.
Name collisions get numbered suffixes. Successful imports leave no copy
or link in the inbox. As with any file in the music root, MPD clients can
read imported titles. To disable future moves, remove
`${XDG_CONFIG_HOME:-~/.config}/quickshell-music/move-downloads`.

## Setup

Use Quickshell, Qt Quick Controls, Python 3, MPD, mpc, Waybar, Pyprland,
Hyprland with Lua configuration, and JetBrainsMono Nerd Font.

For responsive, independent music volume on PipeWire, use MPD's native
`pipewire` output (`type "pipewire"`), which adjusts MPD's own stream
volume without waiting for an ALSA buffer to drain. On ALSA-only setups,
set `mixer_type "software"` inside the active `audio_output` block.
The slider controls MPD's mixer across all clients. A hardware mixer may
also affect other apps. When no mixer is available, the slider is disabled.
Enable MPD's state file to retain the volume across restarts.

1. Start MPD locally and check the indexed library with `mpc stats`.
   The player connects to 127.0.0.1 on port 6600. If your music directory
   differs from `~/Musik`, set `MPD_MUSIC_DIR` to the absolute directory
   used by MPD in the environment that starts Pyprland. For another local
   port, set `MPD_PORT` for both Waybar and Pyprland.
2. From the repository root, install the player and its menu. The commands
   below leave existing files in place.

   ```sh
   mkdir -p ~/.config/quickshell ~/.config/waybar
   cp -Rn quickshell/music ~/.config/quickshell/
   cp -n waybar/music_menu.xml waybar/music.css ~/.config/waybar/
   ```

3. Add [the window rules and volume overlay startup](hypr/music.lua) to your Hyprland Lua
   configuration. Enable the scratchpads plugin in Pyprland and add the
   music section from [the sample config](pypr/config.toml).
   To also open the player as a normal floating window from your app
   launcher, copy [the desktop entry](desktop/quickshell-music.desktop)
   to `~/.local/share/applications/` and `quickshell/music/icon.svg` to
   `~/.local/share/icons/hicolor/scalable/apps/quickshell-music.svg`.
4. Add the [Waybar module](waybar/config.jsonc) to your config, preserving
   any existing center modules. Import `music.css` at the top of your
   Waybar stylesheet with `@import "music.css";`. The context menu uses
   your existing GTK menu styles.
5. Reload Hyprland, Pyprland and Waybar. For the current session, run
   `qs -d -n -p "$HOME/.config/quickshell/music/volume.qml"` once. Hyprland
   starts the overlay at subsequent logins. Click the music module to open
   the window. The player runs independently of your default Quickshell
   configuration.

## Tests

Run `python3 -m unittest discover -s tests -v` from the repository root.
The tests start a temporary MPD with silent output and generated tracks.

To check scrolling and volume controls with Qt 6 on Arch,
run `QT_QPA_PLATFORM=offscreen QT_QUICK_BACKEND=software /usr/lib/qt6/bin/qmltestrunner -input tests`.
