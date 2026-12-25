# Standalone Android player

Status: reviewed plan, not started. Written 2026-12-25.

## Problem and intended result

Quickshell Music only runs on a Linux desktop. The goal is an Android app that plays music stored on the phone, with sound from the phone and no PC, MPD or network involved. It should feel like the desktop player: the same five views, the same dark look and the same rules for queue, playlists, favorites and play counts.

Each GitHub release then contains a signed `.apk` next to the AppImage. The desktop app itself does not change. Only the release files are shared.

## What the first version does

| Area | Behavior |
| --- | --- |
| Music | You choose one music folder, as in desktop setup. The app reads audio files in it and its subfolders, including folders that start with a dot. |
| Library | Search by title, artist, album or folder. Sort by newest file, most played, last played, title or folder. |
| Playback | Play, pause, next, previous, seek, shuffle, repeat off/all/one. Continues with the screen off. Notification, lock screen and headset controls work while the app is running. |
| Queue | Shows the current song and what follows. Play now, play next, add, remove, save as playlist. |
| Playlists | Create from the queue, expand, play from any song, shuffle, add and remove songs. |
| Desktop playlists | **Import playlists** copies the `.m3u8` files found in the chosen folder and its subfolders into the app. |
| Favorites and Last played | A song counts as played after ten seconds of listening. Last played keeps 100 entries and merges direct repeats. |
| Restart | Queue, order, current song and position survive closing the app and rebooting. Playback never starts by itself. |

Left out on purpose:

- Volume slider and stop button. The phone's volume keys and pause cover them.
- Separate move and copy actions for playlist songs. **Add to playlist** also works on a song inside a playlist, so a move is add, then remove.
- Starting playback from a headset while the app is closed.
- Downloads import, Waybar, Pyprland and MPD connections, which are desktop features.
- Desktop sync, playlist export, importing desktop play counts, album art, lyrics, equalizer, Android Auto, tablet layouts and Play Store publishing.

## Design

### Technology

A native app in `android/`, written in Kotlin with Jetpack Compose for the interface, Media3 for playback and Room (SQLite) for stored data.

Reusing `Player.qml` through Qt was rejected. Background playback, notification and headset buttons need Android's own media interfaces anyway. Qt would add a bridge between two languages and only save interface code that needs a new phone layout in any case.

- Versions checked on 2026-12-25: Media3 1.11.2, Room 2.8.5, Compose BOM 2026.12.00, Android Gradle plugin 9.5.3, Kotlin 2.5.0. They are pinned in a version catalog, with a Gradle lockfile and a checksummed Gradle wrapper.
- `compileSdk` 37 with minor version 2 and build tools 37.0.0. These are the installed ones. A plain `37` or the plugin's default build tools would try to download into the root-owned SDK and fail.
- `minSdk` 29 (Android 10) and `targetSdk` 36. Targeting 37 adds a stricter background audio rule that Waydroid (Android 13) cannot test. Android 17's basic rule applies either way and is met by a media playback service.
- Tests on the PC run against Android 13 (`sdk=33`), because newer levels need a newer Java than the default here.
- One APK for all processors.
- Application ID `io.github.firstp1ck.quickshellmusic`, shown as "Quickshell Music". The ID can never change after the first release. Development builds use the suffix `.debug`, so they never touch the real app or its data.

### Reading the music folder

The app uses Android's folder picker and keeps read access to that one folder. Android's shared media index (MediaStore) would be faster, but it skips folders whose name starts with a dot, which the desktop player shows and playlists refer to. It also needs permission to read all audio on the phone. With a folder, every song has the same relative path as on the desktop, so playlists match exactly.

The app has to read tags itself, using Android's `MediaMetadataRetriever`:

- It lists folders with direct `DocumentsContract` queries. The `DocumentFile` helper is slower and hides errors.
- It reads a file again only when size or modification time changed or is unknown. Each result is saved as it is read, so an interrupted first scan continues where it stopped.
- Files without readable tags use the file name as title and the folder as album, as on the desktop.
- It scans once per app start, after choosing a folder and on refresh. The saved list is shown immediately. The first scan shows its progress.
- **A failed scan never empties the library.** Android reports a missing folder as an empty one. A query error, a missing root folder, or zero songs where there were some before keeps the old list and shows an error with **Choose folder**.

Only folders on the phone or its SD card can be chosen. From Android 11 on, the storage root and `Download` itself are blocked by the system. Setup suggests `Music`.

### Song identity and stored data

A song is identified by its path relative to the music folder, as on the desktop. Renaming a file starts a new record.

Choosing a different folder asks one question: is this the same collection in a new place? If yes, everything is kept and matched by path. If no, a second confirmation stops playback and clears library, favorites, counts, Last played, playlists, queue and playback state in one transaction. Cancelling, or a folder that cannot be read, changes nothing. Without this question, another collection's `Album/01.mp3` would inherit the old song's history.

| Table | Content |
| --- | --- |
| `library` | Path, Android document ID, cached tags, size, modification time. Can be rebuilt at any time. |
| `track_stats` | Path, plays, last played, favorite. Never changed by a scan. |
| `plays` | The latest 100 entries for Last played. |
| `playlists`, `playlist_entries` | Name (unique) and ordered paths. Edits happen in one transaction. |
| `queue_entries` | Row ID, path, position and position in the shuffle order. |
| `playback_state` | Current row, song position, shuffle, repeat, seconds listened and whether this listen was already counted. |

Android can end the app without warning, so queue edits, shuffle and repeat are saved immediately. `playback_state` is also saved on pause, seek and song change, when a listen is counted, and every 15 seconds while playing. A sudden end can therefore lose up to 15 seconds of position or listening time, but never a counted play.

The database stays on the phone. It is excluded from both cloud backup and phone-to-phone transfer, because it holds song paths and listening history. Switching off backup alone would not stop the transfer. Later versions must migrate the database and never recreate it. Its schema is exported from version 1 so that migrations can be tested.

### Playback

One background service owns the Media3 player and the queue. The interface sends commands to it and displays its state, so there is only one queue. The service is declared for media playback, keeps the processor awake while playing, pauses for calls and pauses when headphones are unplugged.

- **Queue rows** have their own ID, because the same song can be queued twice.
- **Play next** puts the song directly after the current one, also with shuffle on. Media3 inserts songs at a random point in the shuffle order, so the service sets the order explicitly. The latest request plays first, as on the desktop.
- **Add to queue** puts the song last, also in the shuffle order, so it never overtakes Play next. Several songs added with shuffle on therefore play in the order they were added. With repeat all, the song that ends a round gets a random place in the next one when that round starts, so it can still come after an added song.
- **Play counting** adds up time while sound is playing. Pauses, buffering and seeking add nothing. Each listen counts once. Repeat-one starts a new listen on each loop. The count, the Last played entry and the "already counted" mark are saved together, so a restart neither repeats nor loses a play.
- **Starting a playlist** replaces the queue and turns off repeat-one, as on the desktop. Missing songs are skipped and their number is shown. They stay visible in the playlist and can be removed. The start song is chosen by its position in the playlist, so duplicates work. If nothing can be played, the current queue stays. The desktop refuses to load such playlists, but phone copies are more often incomplete.
- **Unplayable files**, such as WMA, stay visible in the library. Playing one shows a message and moves on to the next song. Playback stops when repeat-one is on, or after every queue row has failed once in a row.
- **Private songs**: the desktop bar hides titles under a `.NSFW` folder. The phone does the same everywhere outside the app: notification, lock screen and Bluetooth displays. They get only "Private track" and a row ID, with no artist, album, cover or path. Media3 fills empty fields from the tags inside the file, so the service must filter what it publishes and not just leave fields empty. The app looks up the real details in its own database.
- **Other apps** get play, pause, seek, next and previous. They see the current song, but cannot read or change the queue or use the app's own commands. This includes the queue that Media3 publishes to the system by default.

### Playlist import

Each `.m3u8` file becomes one playlist, in one transaction. Entries are resolved from the folder the file is in, as `music.py` does, including `../`, a leading `./#`, comments and a byte order mark. Order and duplicates are kept, and songs missing on the phone are kept as missing. A file with entries outside the music folder is not imported. A playlist name that already exists is skipped, never overwritten. A summary lists what was imported and skipped, with the reason.

### Interface

One screen, dark, with the colors from `Player.qml`, JetBrains Mono for text and vector icons instead of the desktop's icon font:

```text
┌──────────────────────────┐
│ ♪ Lib  Queue  Lists ★  ↺ │  five tabs
│ [ Search…        ] [Sort]│
│ Song title            ★ ⋮│
│ Artist / Album      3:41 │
│ …                        │
├──────────────────────────┤
│ Current song          ★  │
│ 1:12 ━━━━●────────  3:41 │
│  🔀    ⏮    ⏯    ⏭    🔁  │
└──────────────────────────┘
```

- Playback controls sit at the bottom within thumb reach. The list gets the rest.
- The ⋮ button and a long press open the same song menu, so nothing depends on a hidden gesture.
- Touch targets are at least 48 dp. Every icon has a spoken label. The layout works with large text, in landscape and with the keyboard open.
- Tapping a library song adds it to the queue and plays it, as on the desktop.
- A Licenses screen shows one bundled text file for the libraries and the font.

### Release

`quickshell/music/version.py` stays the only version. `versionCode` is `major * 10000 + minor * 100 + patch`, so 0.2.0 becomes 200. The build fails if minor or patch is above 99 or the version is not `X.Y.Z`.

The existing manually started workflow `appimage.yml` gets two more jobs:

1. **Build**: runs the Android checks and builds an unsigned APK. It has no access to secrets.
2. **Sign**: starts only after the AppImage job, which already checks the tag, and the Android build have passed. It reads the key from a protected GitHub environment, signs with `apksigner`, checks application ID, version and certificate fingerprint, and then writes the checksum.

The publish job downloads both artifacts. `publish-release.sh` also requires `Quickshell_Music-<version>.apk` and its `.sha256`, next to the Linux files and not inside their `.tar`. If a file is missing or its checksum is wrong, nothing is published. This means a failed Android build also delays a desktop release, which is acceptable for one shared version.

Firstpick creates the signing key once and stores it outside the repository with a backup. Losing it means existing users have to uninstall before they can update. Agents never see the password.

## Steps

Work happens on branch `feat/android-player`, one step at a time, with a commit per step.

0. **Prove the risky parts** with a throwaway app. The project, including Room's code generator, builds with the installed SDK. Waydroid runs invisibly and silently, and `adb` can tap and take screenshots. The folder picker returns songs in dot folders. A song from that folder keeps playing in the background. If hidden Waydroid or dot folders fail, stop and revisit the plan.
1. **Project and data.** Gradle project, database, folder choice, scan and tag cache.
2. **Playback service.** Queue, shuffle, play next, repeat, notification, private songs, restart, error handling. Firstpick can then install the development build and try an hour with the screen off, because Waydroid cannot show that problem.
3. **History and playlists.** Play counting, favorites, Last played, playlist edits and import.
4. **Interface.** Five views, song menu, setup, Licenses screen. Screenshots go to Firstpick before step 5.
5. **Release files.** Needs the signing key stored in the protected GitHub environment and its certificate fingerprint from Firstpick. Two workflow jobs, `publish-release.sh`, `tests/test_release.py`, README, DEVELOPMENT and RELEASING.
6. **Final check.** Full suite, a build with release optimization but the `.debug` ID and debug key on Waydroid, independent review, then the phone checklist with locally signed APKs. Only after that is a release started.

## Verification

**Automatic tests on the PC** use Media3's test tools with a simulated clock and a real SQLite database:

- play counting: pause, seek, loop, 9.9 against 10 seconds, restart just before and just after 10 seconds, both paused and ended abruptly
- two Play next requests with shuffle on, then a restart
- playlist `[missing, A, B, A]` started at the last `A`, and a playlist with only missing songs
- import: `../` paths, comments, byte order mark, leading `#`, duplicates, entry outside the folder, existing name
- scan: interrupted, query error, zero songs after a full library
- a private file with embedded title, artist, album and cover: the system's media session shows none of them, and no queue
- a controller from another app gets only the five allowed commands
- folder change: the same collection keeps everything, a different one keeps nothing, cancelling changes nothing
- release: missing or damaged APK stops publishing, version code order

**Waydroid** (Android 13, x86_64) runs the installed app with generated test songs:

- choose a folder, scan, search, play, control it from the notification with the app in the background
- kill the app and confirm the queue comes back paused
- rename the music folder, then refresh: the library stays and an error appears
- unplayable and deleted files
- 1,000 songs: saved list usable within 2 seconds of opening, search without visible delay, first scan time recorded
- screenshots of every view in portrait, plus one list view in landscape, with large text and with the keyboard open

How Waydroid is used:

- It runs inside `cage` with `WLR_BACKENDS=headless` and its own display name. By default `cage` opens a normal window, so the test script checks for the headless display and stops if it is missing.
- It is an existing setup with personal data. Tests only use the `.debug` app and one own test folder, and touch nothing else.
- This setup freezes Android when no app is visible, which would look like a playback bug. The display is kept awake during tests.
- Its memory use is checked before heavy tests, because it runs as a system service outside the build limits.
- Afterwards the test app, its launcher entry and the test songs are removed. Volume, rotation, text size and display timeout go back to their old values, and the session is stopped.

**On Firstpick's phone**, as a short checklist: Bluetooth and headset buttons, an incoming call, one hour with the screen off, the lock screen with a private song, and an update. For the update, Firstpick signs two APKs locally with the release key: the release candidate, and the same build with a version code one lower to update from. A higher code than the real release would block installing it later.

Only Android 13 and the phone's own version are tested. The release notes say so.

## Decisions for Firstpick

| Question | Default if not changed |
| --- | --- |
| App name and permanent application ID | "Quickshell Music", `io.github.firstp1ck.quickshellmusic` |
| Tapping a library song | Add to the queue and play, as on the desktop |
| Backup and transfer to a new phone | Off. Favorites, playlists and counts start empty there. |
| Create the signing key and the protected GitHub environment | Needed before step 5 |
| Install `cage` for hidden Waydroid tests | Needed before step 0 |
| Which Android version the phone runs | Needed before step 0, must be 10 or newer |

Google is introducing developer verification for apps installed outside the Play Store, worldwide in 2027. A limited account covers up to 50 devices without an identity check. This does not block the plan, but it affects how easily other people can install the APK later.

## Problems

- Gradle 9.9.3 cannot open its configuration cache when `~/.gradle/caches` is a
  symlink. Setting `GRADLE_ENCRYPTION_KEY` for the build avoids it. CI is not
  affected.
- Installing `cage` with pacman would have broken other packages on the test
  host. The device tests use a private unpacked copy instead.
- The Waydroid container has no memory limit of its own, so free memory is
  checked by hand before each device test.
- `actionlint` is not installed and the release workflow has not run on GitHub.
  Only its scripts are tested.
- Bluetooth, headset buttons, phone calls and long playback with the screen off
  need a real phone and are still open.
- `test_repeat_one` in the desktop tests waits at most 4 seconds and timed out once
  while the Android build ran at the same time. It passes when the suite runs alone.
