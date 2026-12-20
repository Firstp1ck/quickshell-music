# Quickshell Music

A searchable MPD player for Hyprland. Open it from Waybar or with `pypr toggle music`.
Playback continues when Pyprland hides the window.

## Controls

- Left-click the Waybar title to show or hide the Pyprland scratchpad.
  Middle-click toggles playback. Right-click opens the controls.
- Search the library with Ctrl+F. Click a track to queue it and play it
  immediately, or use + to queue it without interrupting playback.
- In Queue, click a track to play it or use − to remove it. To create a
  playlist, enter a new name and select **Save queue**.
- In Playlists, **Play** replaces the queue. Save any queue you want to keep
  before loading a playlist. Escape hides the window.

Playlists are UTF-8 M3U8 files in `~/Musik/Playlists`, with paths relative
to that directory. Saving never overwrites an existing name. Only local
library entries can be saved. The refresh button asks MPD to rescan the
music directory. A missing track prevents a playlist from loading.

The bar hides titles under a `.NSFW` path component. This only changes
the label and tooltip. MPD clients still have access to the indexed metadata.

## Setup

Use Quickshell, Qt Quick Controls, Python 3, MPD, mpc, Waybar, Pyprland,
Hyprland with Lua configuration, and JetBrainsMono Nerd Font.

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

3. Add [the floating window rule](hypr/music.lua) to your Hyprland Lua
   configuration. Enable the scratchpads plugin in Pyprland and add the
   music section from [the sample config](pypr/config.toml).
4. Add the [Waybar module](waybar/config.jsonc) to your config, preserving
   any existing center modules. Import `music.css` at the top of your
   Waybar stylesheet with `@import "music.css";`. The context menu uses
   your existing GTK menu styles.
5. Reload Hyprland, Pyprland and Waybar. Click the music module to open
   the window. The player runs independently of your default Quickshell
   configuration.

## Tests

Run `python3 -m unittest discover -s tests -v` from the repository root.
The tests start a temporary MPD with silent output and generated tracks.
