# Quickshell Music

<img src="quickshell/music/icon.svg" alt="Quickshell Music icon" width="72" />

Search your local MPD library, control music volume, organize playlists and
return to recently played tracks from a floating player. Open it on its own or add it
to a Hyprland desktop through Waybar and Pyprland.

The AppImage includes Quickshell, Qt, Python, MPD and the interface font. First-run
setup can create a separate MPD user service or connect to an existing MPD.
The desktop integration samples target Hyprland with Lua configuration.

**[Quick start](#quick-start)** · [Controls](#controls) · [Android app](#android-app) · [Advanced setup](TECHNICAL.md) · [Development](DEVELOPMENT.md)

## Quick start

### Open the AppImage

You need x86-64 Linux with glibc 2.39 or newer, a graphical Wayland session and
the desktop's OpenGL/EGL graphics libraries and drivers.
The managed MPD option needs PipeWire and a systemd user session. Waybar and
Pyprland are optional. Other desktops and audio setups have not been verified.

1. Download `Quickshell_Music-0.1.0-x86_64.AppImage` and its `.sha256` file from
   [GitHub Releases](https://github.com/Firstp1ck/quickshell-music/releases).
   The `.tar` bundle on the same page includes the AppImage and matching
   dependency sources.
2. Verify the checksum, then make the AppImage executable and open it.

   ```sh
   sha256sum -c Quickshell_Music-0.1.0-x86_64.AppImage.sha256
   chmod +x Quickshell_Music-0.1.0-x86_64.AppImage
   ./Quickshell_Music-0.1.0-x86_64.AppImage --appimage-extract-and-run
   ```

3. Choose your music folder. Select **Set up MPD for me** to install a separate
   MPD user service without sudo, or **Use an existing MPD** and enter its host
   and port. An existing MPD must already index the selected local music folder.
4. Choose **Install and start MPD** or **Finish setup**. Setup checks the
   connection, saves your choices and opens the player. A managed MPD starts at
   login and keeps playing when the window closes. It leaves other MPD services
   alone.

Setup normally installs a stable per-user copy and an application menu entry.
You can then open **Quickshell Music** from your launcher or run
`~/.local/bin/quickshell-music`. Existing-MPD users can uncheck installation and
run the downloaded AppImage directly.

Settings live in `~/.config/quickshell-music/config.toml`, honoring
`XDG_CONFIG_HOME`. Run `quickshell-music --setup` to reopen setup. Removing
that config requests setup again; it does not remove music, playlists or history.
Downloads import stays off unless you explicitly enable it. Enabling it moves
new completed audio files out of your selected Downloads folder.

![First-run setup with a music folder and bundled MPD user service selected](docs/images/setup.png)

For a source installation, see [advanced setup](TECHNICAL.md#source-installation).

### Open from Waybar instead

Follow the [Waybar and scratchpad setup](TECHNICAL.md#waybar-and-the-scratchpad)
to merge the supplied samples into your desktop configuration. This path needs
Waybar and Pyprland. Left-click the Waybar music title to show or hide the player.
The optional [volume overlay](TECHNICAL.md#volume-overlay) shows MPD's volume on
the focused screen for three seconds, even while the player is hidden.

### Play your first track

1. Press Ctrl+F and search for a title, artist, album or folder.
2. Click a track to add it to the queue and play immediately. Use **+** instead
   to add it without interrupting playback.
3. Open **Queue** to see the current song followed by upcoming tracks.
4. Click a song's star, then open **Favorites** to find it again.

The tabs are icons, from left to right: Library, Queue, Playlists, Favorites and
Last played. Hover over one to see its name and how many entries it has.

Clear the search to see the full library. Escape closes the standalone player
or hides the Pyprland scratchpad. MPD keeps playing. Favorites and history stay
saved for the next session.

## Main Window

![Music library with icon tabs, search, playback controls and MPD volume](docs/images/main-window.png)

The screenshots render the real player with fictional demo records. They show
no personal music collection.

## Controls

- Drag the volume slider, scroll over it or use its arrow keys. Click the
  speaker to mute and restore the last audible level. Starting muted uses 25%
  as the initial restore level. An unavailable MPD mixer shows **N/A**.
- Click the shuffle icon at the right of the playback controls to turn shuffle on
  or off. The repeat icon next to it switches from off to repeat all, then to
  repeat one. Active icons are highlighted.
- Press Ctrl+D or Ctrl+U to move down or up a page, including while typing in
  search. Ctrl+F focuses search and returns to Library unless Favorites is open.
- Sort the library and favorites by **Newest**, **Most played**,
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

Click a playlist name to expand its tracks without changing playback. Opening
one playlist closes the other. Click a track to start there, **Play** to start
at the beginning, or the playlist's shuffle button for a random first song and
shuffled playback afterward.

**Starting a playlist replaces the queue and turns off repeat-one.** Save any
queue you want to keep first. Saved playlists stay intact; a missing track
prevents a playlist from loading until you remove it from the playlist.

### Right-click a song

Right-click a song, or select it and press the Menu key or Shift+F10, to:

- Play it now, play it next or add it to the queue. **Play next** needs MPD 0.23
  or newer.
- Add it to an existing playlist or to your favorites. Use **Save queue** to
  create a playlist first.
- Remove it from the queue, when you open the menu in Queue.

Songs inside a playlist also offer **Move song to…**, **Copy song to…** and
**Remove from playlist**. Moving takes the song out of the current playlist and
adds it to the end of the one you pick. Playlists that already contain the song
are greyed out. These edits change only the playlist, never the music file or
the current queue, and there is no undo. A playlist song missing from the library
can still be moved or removed. See [how playlist files are edited](TECHNICAL.md#configuration-and-storage).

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
of your selected Downloads folder** into the music root's `Downloads` folder.
There is no copy left in the inbox. Existing files at activation are excluded, including after
renaming. Imported titles are visible to MPD clients.

Read the [requirements, exclusions and disable instructions](TECHNICAL.md#optional-downloads-import)
before opting in. Normal playback does not require this feature.

The Waybar label hides titles under a `.NSFW` path component. This only changes
the bar label and tooltip; the player and other MPD clients can still see them.

## Android app

From the next release on, each release also contains an app for Android 10 or
newer. It plays the music stored on your phone, with sound from the phone and
without a PC or MPD. You get the same five views as on the desktop: Library,
Queue, Playlists, Favorites and Last played.

The app is separate from the desktop player and does not sync with it. Your
queue, favorites and play counts stay on each device. **Import playlists** copies
the `.m3u8` files from your music folder into the app once. Later changes on one
side do not reach the other.

1. On the phone, download `Quickshell_Music-<version>.apk` from
   [GitHub Releases](https://github.com/Firstp1ck/quickshell-music/releases).
   To check the download first, get the `.sha256` file as well and run
   `sha256sum -c` on it on a PC with both files in one folder.
2. Open the APK. Android asks you to allow installs from your browser or file
   manager the first time.
3. Open **Quickshell Music** and choose your music folder. From Android 11 on, the
   top level of the storage and `Download` itself cannot be chosen, so use a
   folder such as `Music`.

To update, install the newer APK over the old one. Your playlists, favorites and
play counts are kept. Uninstalling the app deletes them, but not your music.

So far the app is tested only on Android 13 in the Waydroid emulator, not on a
real phone. Other versions and devices may behave differently.

## Setup and help

See the [user reference](TECHNICAL.md) for full desktop setup, volume mixers,
storage, updates, removal and troubleshooting. The [development guide](DEVELOPMENT.md)
contains contributor and packaging instructions.

[Report a bug](https://github.com/Firstp1ck/quickshell-music/issues) with your
launch method, relevant versions and the steps that reproduce it.

## License

Quickshell Music is [MIT licensed](LICENSE). Bundled runtime components retain
their own licenses; see the [runtime notices](packaging/THIRD_PARTY.md).
