# Quickshell Music

<img src="quickshell/music/icon.svg" alt="Quickshell Music icon" width="72" />

Search your local MPD library, control music volume, browse playlists and return
to recently played tracks from a floating player. Open it on its own or add it
to a Hyprland desktop through Waybar and Pyprland.

Installation is manual. The supplied desktop integrations target Hyprland with
Lua configuration; other desktops have not been verified.

**[Quick start](#quick-start)** · [Controls](#controls) · [Advanced setup](TECHNICAL.md) · [Development](DEVELOPMENT.md)

## Quick start

### Install and open the standalone player

You need Quickshell, Qt Quick Controls, Python 3, a running local MPD and
JetBrainsMono Nerd Font. Waybar and Pyprland are optional for this launch path.
Install those prerequisites through your normal system setup first.

1. Check that MPD has indexed your music. If mpc is available, run `mpc stats`.
   The player expects MPD at 127.0.0.1 on port 6600 and a music directory of
   `~/Musik`. If yours differs, set `MPD_MUSIC_DIR` to the same absolute path
   used by MPD, and `MPD_PORT` for a different local port, before launching.
   See [MPD configuration](TECHNICAL.md#mpd-and-volume) for launch environments
   and connection limits.
2. From this repository's root, copy the player into place:

   ```sh
   mkdir -p "$HOME/.config/quickshell"
   cp -Rn quickshell/music "$HOME/.config/quickshell/"
   ```

   This leaves existing files untouched. If the player is already installed,
   use the [update instructions](TECHNICAL.md#updates-and-removal) instead.
3. Open the player:

   ```sh
   "$HOME/.config/quickshell/music/launch-window.sh"
   ```

   You should see the **Library**, **Queue**, **Playlists** and **Last played**
   tabs. The library lists the tracks indexed by MPD.

To open **Music** from your application launcher too, install its menu entry
and icon. These commands also preserve existing files:

```sh
mkdir -p "$HOME/.local/share/applications" "$HOME/.local/share/icons/hicolor/scalable/apps"
cp -n desktop/quickshell-music.desktop "$HOME/.local/share/applications/"
cp -n quickshell/music/icon.svg "$HOME/.local/share/icons/hicolor/scalable/apps/quickshell-music.svg"
```

### Open from Waybar instead

Follow the [Waybar and scratchpad setup](TECHNICAL.md#waybar-and-the-scratchpad)
to merge the supplied samples into your desktop configuration. Left-click the
Waybar music title to show or hide the player. This path needs Waybar, mpc and
Pyprland in addition to the player prerequisites.

The optional [volume overlay](TECHNICAL.md#volume-overlay) shows the percentage
on the focused screen for three seconds after an MPD volume change, even while
the player is hidden.

### Play your first track

1. Press Ctrl+F and search for a title, artist, album or folder.
2. Click a track to add it to the queue and play immediately. Use **+** instead
   to add it without interrupting playback.
3. Open **Queue** to see the current song followed by upcoming tracks.
4. Click a song's star, then use **Favorites** in Library to find it again.

Clear the search to see the full library. Escape closes the standalone player
or hides the Pyprland scratchpad. MPD keeps playing. Favorites and history stay
saved for the next session.

## Main Window

![Music library with search, favorites, playback controls and MPD volume](docs/images/main-window.png)

The screenshots render the real player with fictional demo records. They show
no personal music collection.

## Controls

- Drag the volume slider, scroll over it or use its arrow keys. Click the
  speaker to mute and restore the last audible level. Starting muted uses 25%
  as the initial restore level. An unavailable MPD mixer shows **N/A**.
- Press Ctrl+D or Ctrl+U to move down or up a page, including while typing in
  search. Ctrl+F returns to Library and focuses search.
- Filter by **Favorites** and sort the library by **Newest**, **Most played**,
  **Last played**, **Title A–Z** or **Folder**. Queue and saved playlist order
  stay unchanged.
- In Waybar, middle-click to toggle playback, right-click for controls, and
  scroll over the title to change volume by five percentage points per step.

## Queue, playlists and history

### See what plays next

![Queue starting with the current song and listing upcoming tracks](docs/images/queue.png)

Queue normally hides already-played tracks. Repeat-all wraps them back into the
upcoming list. In shuffle mode, MPD's next track follows the current song;
the remaining rows are not a complete prediction of shuffle order.
Use **−** to remove a track. Enter a new name and choose **Save queue** to save
local tracks as a playlist. Existing playlist names are never overwritten.

### Browse before playing

![Expanded Daybreak playlist with numbered songs and a separate shuffle button](docs/images/playlists.png)

Click a playlist name to expand its tracks without changing playback. Click a
track to start there, **Play** to start at the beginning, or the playlist's
shuffle button for a random first song and shuffled playback afterward.

**Starting a playlist replaces the queue and turns off repeat-one.** Save any
queue you want to keep first. Saved playlists stay intact; a missing track
prevents a playlist from loading.

### Return to recent music

![Last played showing recent tracks with favorites and repeated songs](docs/images/history.png)

**Last played** keeps the latest 100 entries. Consecutive repeats collapse into
one entry, while repeats separated by other songs remain. Click a track to play
it or **+** to queue it.

A song earns a play after ten seconds of listening. Pauses preserve listening
time and seeks do not credit skipped audio. Keep a player or Waybar music
instance running to track listening; the overlay alone does not count plays.
Renaming a song's MPD path starts a fresh record. Audio tags are left untouched.
See [storage and history limits](TECHNICAL.md#configuration-and-storage).

## Listening history and discovery

The player checks the music tree every few seconds and asks MPD to refresh when
folders change. MPD decides which files are indexed. Use the refresh button to
request a scan; see [linked-folder setup](TECHNICAL.md#configuration-and-storage)
if your collection uses symlinks.

### Optional Downloads import

The importer is off until enabled. It **moves newly completed audio files out
of `~/Downloads`** into the music root's `Downloads` folder. There is no copy
left in the inbox. Existing files at activation are excluded, including after
renaming. Imported titles are visible to MPD clients.

Read the [requirements, exclusions and disable instructions](TECHNICAL.md#optional-downloads-import)
before opting in. Normal playback does not require this feature.

The Waybar label hides titles under a `.NSFW` path component. This only changes
the bar label and tooltip; the player and other MPD clients can still see them.

## Setup and help

See the [user reference](TECHNICAL.md) for full desktop setup, volume mixers,
storage, updates, removal and troubleshooting. The [development guide](DEVELOPMENT.md)
contains contributor instructions and the work proposed for wider distribution.

[Report a bug](https://github.com/Firstp1ck/quickshell-music/issues) with your
launch method, relevant versions and the steps that reproduce it.
