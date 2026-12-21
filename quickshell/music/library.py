"""Detect changes below MPD's watch depth and import completed downloads."""
import json
import os
import stat
import subprocess
import sys
import tempfile
from pathlib import Path

from settings import load

SCAN_SECONDS = 3
AUDIO = {".mp3", ".flac", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".wav",
         ".aiff", ".aif", ".alac", ".ape", ".wv", ".wma", ".mpc"}


def fingerprint(path):
    info = path.lstat()
    if stat.S_ISREG(info.st_mode) and info.st_size:
        return info.st_dev, info.st_ino, info.st_size, info.st_ctime_ns
    return None


def probe(path):
    result = subprocess.run([
        "ffprobe", "-v", "error", "-protocol_whitelist", "file",
        "-select_streams", "a", "-show_entries", "stream=codec_type",
        "-of", "csv=p=0", path
    ], capture_output=True, timeout=3)
    return result.returncode == 0 and b"audio" in result.stdout.splitlines()


def move_download(source, stamp, target):
    target.mkdir(mode=0o700, exist_ok=True)
    if target.is_symlink() or not target.is_dir() or target.samefile(source.parent):
        raise ValueError("Expected a separate Downloads directory under the music root")
    for number in range(1, 1001):
        name = source.name if number == 1 else f"{source.stem} ({number}){source.suffix}"
        dest = target / name
        if os.path.lexists(dest):
            continue
        if fingerprint(source) != stamp:
            return False
        # GNU mv also handles separate filesystems, removing the source only
        # after a successful copy. A concurrent arrival must never be replaced.
        subprocess.run(["mv", "--update=none-fail", "-T", "--", source, dest],
                       check=True, timeout=120)
        return True
    raise ValueError("Too many files with this name")


class Downloads:
    def __init__(self, root, settings=None):
        self.root = root
        config = Path(os.getenv("XDG_CONFIG_HOME") or Path.home() / ".config")
        self.marker = config / "quickshell-music/move-downloads"
        settings = settings or load()
        self.enabled = settings.downloads_enabled if settings is not None else None
        self.source = Path(settings.downloads_directory) if settings is not None else Path.home() / "Downloads"
        self.target = root / "Downloads"
        self.seen = {}
        self.rejected = {}

    def enable(self, replace=False):
        # Remember pre-existing files even if their timestamps or tags change.
        existing = {}
        if self.source.is_dir() and not self.source.is_symlink():
            for path in self.source.iterdir():
                if path.suffix.lower() in AUDIO:
                    info = path.lstat()
                    existing[path.name] = [info.st_dev, info.st_ino]
        self.marker.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        baseline = dict(version=2, source_directory=str(self.source.resolve()), files=existing)
        if not replace:
            with self.marker.open("x") as stream:
                json.dump(baseline, stream)
        else:
            fd, name = tempfile.mkstemp(dir=self.marker.parent)
            try:
                with os.fdopen(fd, "w") as stream:
                    json.dump(baseline, stream)
                    stream.flush()
                    os.fsync(stream.fileno())
                os.replace(name, self.marker)
            finally:
                Path(name).unlink(missing_ok=True)

    def poll(self):
        current = load()
        if current is not None:
            if not current.downloads_enabled or Path(current.music_directory) != self.root:
                self.seen.clear()
                return False
            self.enabled = True
            self.source = Path(current.downloads_directory)
        elif self.enabled is not None:
            # A configured app must stop importing when its setup file disappears.
            self.seen.clear()
            return False
        if self.enabled is False or not self.marker.is_file() or not self.source.is_dir() or self.source.is_symlink():
            self.seen.clear()
            return False
        existing = json.loads(self.marker.read_text())
        if not isinstance(existing, dict):
            raise ValueError("Invalid move-downloads baseline")
        if existing.get("version") == 2:
            if existing.get("source_directory") != str(self.source.resolve()):
                raise ValueError("Download folder changed; reopen setup to capture a new baseline")
            existing = existing["files"]
        baseline = {tuple(identity) for identity in existing.values()}
        previous, self.seen = self.seen, {}
        for path in self.source.iterdir():
            if (path.name.startswith(".") or path.suffix.lower() not in AUDIO
                    or "\n" in path.name or "\r" in path.name):
                continue
            try:
                stamp = fingerprint(path)
            except FileNotFoundError:
                continue
            if stamp and stamp[:2] not in baseline:
                self.seen[path] = stamp
        self.rejected = {p: s for p, s in self.rejected.items() if self.seen.get(p) == s}
        for path, stamp in self.seen.items():
            if previous.get(path) != stamp or path in self.rejected:
                continue
            if any(Path(str(path) + suffix).exists() for suffix in (".part", ".crdownload", ".aria2")):
                continue
            in_use = subprocess.run(["fuser", "-s", path], capture_output=True, timeout=2)
            if in_use.returncode != 1 or in_use.stderr:
                continue
            if not probe(path):
                self.rejected[path] = stamp
                continue
            return move_download(path, stamp, self.target)
        return False


class Library:
    def __init__(self, root):
        self.root = root
        self.downloads = Downloads(root)
        self.folders = None

    def scan(self):
        try:
            moved = self.downloads.poll()
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            print(f"Download import failed: {exc}", file=sys.stderr)
            moved = False
        folders = {}
        visited = set()
        for path, dirs, _ in os.walk(self.root, followlinks=True):
            try:
                info = os.stat(path)
            except OSError:
                dirs.clear()
                continue
            key = info.st_dev, info.st_ino
            if key in visited:
                dirs.clear()
                continue
            visited.add(key)
            folders[path] = (key, info.st_mtime_ns)
        changed = self.folders != folders
        self.folders = folders
        return moved or changed
