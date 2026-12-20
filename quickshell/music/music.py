"""Local MPD controls for Waybar and the Quickshell music scratchpad."""
import json
import os
import random
import select
import socket
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from history import History
from library import Downloads, Library, SCAN_SECONDS

MUSIC = Path(os.environ.get("MPD_MUSIC_DIR", Path.home() / "Musik")).expanduser()
PLAYLISTS = MUSIC / "Playlists"
MODES = {"off": (0, 0), "repeat": (1, 0), "one": (1, 1)}


def quote(value):
    text = str(value)
    if any(c in text for c in "\r\n\0"):
        raise ValueError("Invalid character in MPD argument")
    return '"' + text.replace('\\', '\\\\').replace('"', '\\"') + '"'


class Connection:
    def __init__(self):
        self.sock = socket.create_connection(("127.0.0.1", int(os.getenv("MPD_PORT", 6600))), 4)
        self.reader = self.sock.makefile("r", encoding="utf-8", errors="replace")
        if not self.reader.readline().startswith("OK MPD "):
            raise ConnectionError("No MPD greeting")

    def send(self, command, *args):
        line = " ".join([command, *map(quote, args)])
        self.sock.sendall((line + "\n").encode())

    def response(self):
        result = []
        for line in self.reader:
            if line == "OK\n":
                return result
            if line.startswith("ACK "):
                raise ValueError(line.split("}", 1)[-1].strip())
            key, _, value = line.rstrip("\n").partition(": ")
            result.append((key.lower(), value))
        raise ConnectionError("MPD disconnected")

    def call(self, command, *args):
        self.send(command, *args)
        return self.response()


def tracks(fields):
    items = []
    for key, value in fields:
        if key == "file":
            items.append({"file": value})
        elif key in ("directory", "playlist"):
            continue
        elif items and key in ("title", "artist", "album", "duration", "id", "added", "last-modified"):
            items[-1].setdefault(key, value)
    for item in items:
        path = Path(item["file"])
        if "://" in item["file"]:
            item["file"] = ""
            item.setdefault("title", "Stream")
        else:
            item.setdefault("title", path.stem)
            item.setdefault("album", path.parent.name)
    return items


def playlist_path(name):
    if not name.strip() or name.startswith(".") or "/" in name or len(name.encode()) > 200:
        raise ValueError("Choose a short playlist name without slashes")
    quote(name)
    return PLAYLISTS / (name + ".m3u8")


def save(name, queue):
    target = playlist_path(name)
    if not queue or any(not t["file"] for t in queue):
        raise ValueError("Queue local tracks before saving. Remove any streams first.")
    PLAYLISTS.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=PLAYLISTS) as temp:
        staged = Path(temp) / "playlist"
        staged.write_text("#EXTM3U\n" + "".join("../" + t["file"] + "\n" for t in queue),
                          encoding="utf-8")
        try:
            os.link(staged, target)
        except FileExistsError:
            raise ValueError("That playlist already exists. Choose a new name.") from None


def playlist_files(name):
    entries = playlist_path(name).read_text(encoding="utf-8-sig").splitlines()
    return [os.path.normpath("Playlists/" + line) for line in entries
            if line and not line.startswith("#")]


def playlist_catalog():
    lists = []
    for path in sorted(PLAYLISTS.glob("*.m3u8")):
        try:
            files = playlist_files(path.stem)
        except (OSError, ValueError):
            lists.append(dict(name=path.stem, files=[], error="Cannot read playlist"))
        else:
            lists.append(dict(name=path.stem, files=files))
    return lists


def load(mpd, name, library, *, selection=None, shuffle=False):
    files = playlist_files(name)
    start = 0
    if selection is not None:
        start = selection.get("index")
        if (type(start) is not int or not 0 <= start < len(files)
                or files[start] != selection.get("file")):
            raise ValueError("Playlist changed. Select the track again.")
    available = {t["file"] for t in library}
    if not files or any(f not in available for f in files):
        raise ValueError("Empty playlist or missing track. Refresh the library.")
    # Stage the new queue before removing old entries, using stable MPD IDs.
    old = tracks(mpd.call("playlistinfo"))
    added = []
    try:
        for file in files:
            added.append(dict(mpd.call("addid", file))["id"])
    except ValueError:
        for song in added:
            mpd.call("deleteid", song)
        raise
    # Enable random mode after selecting the first song so the remaining
    # tracks are shuffled around it, including those earlier in the list.
    mpd.call("random", 0)
    status = dict(mpd.call("status"))
    if status["single"] != "0":
        mpd.call("single", 0)
        mpd.call("repeat", 0)
    mpd.call("playid", added[random.randrange(len(added)) if shuffle else start])
    for song in old:
        mpd.call("deleteid", song["id"])
    if shuffle:
        mpd.call("random", 1)


def control(mpd, action, arg=None, library=()):
    if action in MODES:
        repeat, single = MODES[action]
        mpd.call("single", single)
        mpd.call("repeat", repeat)
    elif action in ("next", "previous", "stop", "update"):
        mpd.call(action)
    elif action in ("toggle", "random"):
        status = dict(mpd.call("status"))
        if action == "random":
            mpd.call("random", int(status["random"] == "0"))
        elif status["state"] == "play":
            mpd.call("pause", 1)
        else:
            mpd.call("play")
    elif action in ("playid", "deleteid"):
        mpd.call(action, int(arg))
    elif action in ("add", "start"):
        song = dict(mpd.call("addid", arg))
        if action == "start":
            mpd.call("playid", song["id"])
    elif action == "volume":
        if type(arg) is not int or not 0 <= arg <= 100:
            raise ValueError("Music volume must be between 0 and 100")
        mpd.call("setvol", arg)
    elif action == "seek":
        mpd.call("seekcur", float(arg))
    elif action == "save":
        save(arg, tracks(mpd.call("playlistinfo")))
    elif action in ("load", "shuffle_list"):
        load(mpd, arg, library, shuffle=action == "shuffle_list")
    elif action == "load_at":
        if not isinstance(arg, dict) or not isinstance(arg.get("name"), str):
            raise ValueError("Invalid playlist selection")
        load(mpd, arg["name"], library, selection=arg)
    else:
        raise ValueError("Unknown control")


def emit(**data):
    print(json.dumps(data), flush=True)


def emit_panel_state(status, song):
    mode = "off" if status["repeat"] == "0" else "one" if status["single"] == "1" else "repeat"
    emit(state=status["state"], current=song, next_id=status.get("nextsongid", ""),
         mode=mode, shuffle=status["random"] == "1",
         volume=int(status.get("volume", -1)),
         elapsed=float(status.get("elapsed", 0)), duration=float(status.get("duration", 0)),
         updating="updating_db" in status, error=status.get("error", ""))


def display(mpd, bar):
    status = dict(mpd.call("status"))
    song = next(iter(tracks(mpd.call("currentsong"))), {})
    state = status["state"]
    if bar:
        label = "Music"
        if state != "stop" and song:
            label = " · ".join(filter(None, [song.get("artist"), song["title"]]))
            if ".NSFW" in Path(song["file"]).parts:
                label = "Private track"
        icon = {"play": "", "pause": "", "stop": ""}[state]
        emit(text=f"{icon} {label}",
             tooltip=f"{label}\nLeft: library · Middle: play/pause · Right: controls · Scroll: volume")
    else:
        emit_panel_state(status, song)
    return status, song


def watch_volume(mpd):
    while True:
        status = dict(mpd.call("status"))
        print(status.get("volume", "-1"), flush=True)
        mpd.send("idle", "mixer")
        # MPD can stay idle indefinitely. Keep the socket timeout for replies.
        select.select([mpd.sock], [], [])
        mpd.response()


def watch(mpd, bar, worker):
    history = History()
    folders = Library(MUSIC)
    scan = None
    next_scan = 0
    refresh = False
    inputs = [mpd.sock] if bar else [mpd.sock, sys.stdin]
    events = ["player", "options", "playlist", "database", "update"]
    if not bar:
        events.append("mixer")
    library = []
    catalog = None
    pending = b""
    changes = {"database", "playlist"}
    song = {}
    status = {}
    owner = False
    deadline = float("inf")
    last_message = ""
    volume_only = False
    while True:
        if not bar and volume_only and time.monotonic() < deadline:
            status = dict(mpd.call("status"))
            emit_panel_state(status, song)
        else:
            if not bar:
                if "database" in changes:
                    library = tracks(mpd.call("listallinfo"))
                    library.sort(key=lambda t: (".NSFW" in Path(t["file"]).parts, t["file"].casefold()))
                    emit(library=library)
                if "playlist" in changes:
                    emit(queue=tracks(mpd.call("playlistinfo")))
                current = playlist_catalog()
                if current != catalog:
                    catalog = current
                    emit(lists=catalog)
            status, song = display(mpd, bar)
            owner = history.claim()
            delay = history.observe(status, song) if owner else None
            deadline = time.monotonic() + delay if delay is not None else float("inf")
        volume_only = False
        mpd.send("idle", *events)
        while True:
            if not bar:
                snapshot = history.snapshot()
                if snapshot is not None:
                    emit(history=snapshot, recent=history.recent())
            now = time.monotonic()
            if owner and now >= next_scan:
                # Probing and moving a large download must not block MPD events.
                if scan is None:
                    scan = worker.submit(folders.scan)
                if scan.done():
                    refresh = scan.result() or refresh
                    scan = None
                    next_scan = now + SCAN_SECONDS
                else:
                    next_scan = now + 0.25
            update = refresh and "updating_db" not in status
            if update or time.monotonic() >= deadline or (not owner and history.claim()):
                ready = []
                break
            wake = min(deadline, next_scan if owner else now + 1)
            if not bar:
                wake = min(wake, now + 1)
            ready = select.select(inputs, [], [], max(0, wake - time.monotonic()))[0]
            if ready:
                break
        if mpd.sock not in ready:
            mpd.send("noidle")
        changes = {value for _, value in mpd.response()}
        if update:
            try:
                mpd.call("update")
                refresh = False
            except ValueError as exc:
                print(f"MPD update failed: {exc}", file=sys.stderr)
                refresh = False
        had_non_volume = bool(changes - {"mixer"}) or update or not ready
        if not bar and sys.stdin in ready:
            chunk = os.read(sys.stdin.fileno(), 65536)
            if not chunk:
                return
            pending += chunk
            commands = []
            while b"\n" in pending:
                line, pending = pending.split(b"\n", 1)
                action, arg = json.loads(line)
                if action == "volume" and commands and commands[-1][0] == "volume":
                    commands[-1] = (action, arg)
                else:
                    commands.append((action, arg))
            for action, arg in commands:
                if action != "volume":
                    had_non_volume = True
                try:
                    if action == "favorite":
                        if not arg or not any(t["file"] == arg for t in library):
                            raise ValueError("Track is no longer in the library")
                        history.toggle(arg)
                    else:
                        if action == "seek" and float(arg) <= 1:
                            history.note_seek()
                        control(mpd, action, arg, library)
                    msg = ("Saved " + arg) if action == "save" else ""
                    if msg or last_message:
                        emit(message=msg)
                        last_message = msg
                except (ValueError, FileNotFoundError, PermissionError) as exc:
                    msg = str(exc)
                    emit(message=msg)
                    last_message = msg
                    had_non_volume = True
        volume_only = not bar and not had_non_volume


if __name__ == "__main__":
    mode = sys.argv[1]
    if mode == "enable-downloads":
        Downloads(MUSIC).enable()
        sys.exit(0)
    try:
        client = Connection()
        if mode in MODES:
            control(client, mode)
        elif mode == "watch-volume":
            watch_volume(client)
        else:
            with ThreadPoolExecutor(max_workers=1) as worker:
                watch(client, mode == "bar", worker)
    except BrokenPipeError:
        pass
    except OSError as exc:
        if mode == "bar":
            emit(text=" Offline", tooltip="MPD unavailable")
        else:
            print(exc, file=sys.stderr)
        sys.exit(1)
