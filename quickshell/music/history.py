"""Local listening history shared by the player and all Waybar outputs."""
import fcntl
import os
import sqlite3
import time
from pathlib import Path

LISTEN_SECONDS = 10


class History:
    def __init__(self):
        state = Path(os.getenv("XDG_STATE_HOME") or Path.home() / ".local/state")
        directory = state / "quickshell-music"
        directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.lock = (directory / "monitor.lock").open("a")
        self.owner = False
        self.db = sqlite3.connect(directory / "library.sqlite3", timeout=2)
        self.db.executescript("""
            CREATE TABLE IF NOT EXISTS tracks(
                file TEXT PRIMARY KEY NOT NULL,
                plays INTEGER NOT NULL DEFAULT 0 CHECK(plays >= 0),
                last_played INTEGER NOT NULL DEFAULT 0,
                favorite INTEGER NOT NULL DEFAULT 0 CHECK(favorite IN (0,1))
            );
            CREATE TABLE IF NOT EXISTS seek(
                slot INTEGER PRIMARY KEY CHECK(slot = 1),
                requested REAL NOT NULL
            );
            CREATE TABLE IF NOT EXISTS session(
                slot INTEGER PRIMARY KEY CHECK(slot = 1),
                file TEXT NOT NULL, song_id TEXT NOT NULL, seconds REAL NOT NULL,
                position REAL NOT NULL, duration REAL NOT NULL,
                playing INTEGER NOT NULL, sampled REAL NOT NULL
            );
        """)
        self.version = None
        self.previous = None
        self.resuming = False

    def claim(self):
        # Waybar starts one process per monitor. Only one clock follows MPD.
        if self.owner:
            return True
        try:
            fcntl.flock(self.lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return False
        self.owner = True
        self.resuming = True
        self.previous = self.db.execute(
            "SELECT file, song_id, seconds, position, duration, playing, sampled FROM session"
        ).fetchone()
        return True

    def snapshot(self):
        version = self.db.execute("PRAGMA data_version").fetchone()[0]
        if self.version == version:
            return None
        self.version = version
        return {file: dict(plays=plays, last=last, favorite=bool(favorite))
                for file, plays, last, favorite in self.db.execute(
                    "SELECT file, plays, last_played, favorite FROM tracks")}

    def toggle(self, file):
        with self.db:
            self.db.execute("""
                INSERT INTO tracks(file, favorite) VALUES(?, 1)
                ON CONFLICT(file) DO UPDATE SET favorite = 1 - favorite
            """, (file,))
        self.version = None

    def note_seek(self):
        # The panel issuing the seek and the Waybar process timing playback
        # can be different processes.
        with self.db:
            self.db.execute("INSERT OR REPLACE INTO seek VALUES(1, ?)", (time.monotonic(),))

    def is_loop(self, before, wall, length, position, now):
        # MPD can report the next iteration before buffered audio ends.
        # The silent output switches about 0.24 s early on a 20 s WAV.
        if position > 1 or abs(before + wall - length - position) > 0.5:
            return False
        # If we just sampled the final second and the expected end hasn't
        # arrived, favor an external seek over counting the same play twice.
        if before + wall < length and length - before <= 1:
            return False
        seek = self.db.execute("SELECT requested FROM seek").fetchone()
        return not seek or not 0 <= now - seek[0] < 1

    def observe(self, status, song):
        """Return seconds until the next count check, or None when idle."""
        resuming, self.resuming = self.resuming, False
        now = time.monotonic()
        file = song.get("file", "")
        song_id = song.get("id")
        if not file or not song_id or status["state"] == "stop":
            if self.previous:
                with self.db:
                    self.db.execute("DELETE FROM session")
                self.previous = None
            return None

        position = float(status.get("elapsed", 0))
        duration = float(status.get("duration", 0))
        playing = status["state"] == "play"
        seconds = 0
        counted = False
        if self.previous and self.previous[:2] == (file, song_id):
            _, _, seconds, before, length, was_playing, sampled = self.previous
            wall = now - sampled
            # A single-track loop keeps its queue ID. Seeking within a track
            # must neither add the skipped audio nor start another listen.
            loop = (was_playing and length and status.get("repeat") == "1"
                    and status.get("nextsongid", song_id) == song_id
                    and self.is_loop(before, wall, length, position, now))
            if wall < 0 or loop:
                seconds = 0
            elif was_playing and seconds < LISTEN_SECONDS:
                # MPD signals seeks immediately. Credit time leading up to
                # a seek, never the distance jumped or an unobserved gap.
                progress = position - before
                seek = abs(progress - wall) > 0.5
                if not resuming:
                    seconds += wall if seek else max(0, min(wall, progress))
                counted = seconds >= LISTEN_SECONDS

        sample = (file, song_id, min(seconds, LISTEN_SECONDS), position, duration, playing, now)
        with self.db:
            if counted:
                self.db.execute("""
                    INSERT INTO tracks(file, plays, last_played) VALUES(?, 1, ?)
                    ON CONFLICT(file) DO UPDATE SET plays = plays + 1,
                        last_played = excluded.last_played
                """, (file, int(time.time())))
                self.version = None
            self.db.execute("INSERT OR REPLACE INTO session VALUES(1, ?, ?, ?, ?, ?, ?, ?)", sample)
        self.previous = sample
        if playing and seconds < LISTEN_SECONDS:
            return max(0.1, LISTEN_SECONDS - seconds)
        return None
