"""Exercise the Waybar commands and the panel against a private, silent MPD."""
import json
import os
import select
import shutil
import socket
import subprocess
import tempfile
import time
import tomllib
import unittest
import wave
import xml.etree.ElementTree as ET
from pathlib import Path

CONFIG = Path(__file__).resolve().parents[1]
SCRIPT = CONFIG / "quickshell/music/music.py"


class MusicTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.home = Path(directory.name)
        self.root = self.home / "Musik"
        self.root.mkdir()
        (self.home / ".config").symlink_to(CONFIG)
        self.files = ['A "quoted" & 雪.wav', 'Track two.wav']
        for name in self.files:
            with wave.open(str(self.root / name), "wb") as f:
                f.setparams((1, 2, 8000, 0, "NONE", ""))
                f.writeframes(bytes(20 * 8000 * 2))
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        config = self.home / "mpd.conf"
        config.write_text(f'''music_directory "{self.root}"
db_file "{self.home}/db"
bind_to_address "127.0.0.1"
port "{port}"
audio_output {{
    type "null"
    name "Silent"
    mixer_type "software"
}}
''')
        self.env = dict(os.environ, HOME=str(self.home), MPD_MUSIC_DIR=str(self.root),
                        XDG_DATA_HOME=str(self.home / "data"),
                        XDG_STATE_HOME=str(self.home / "state"), XDG_CONFIG_HOME=str(self.home / "settings"),
                        MPD_HOST="127.0.0.1", MPD_PORT=str(port))
        self.daemon = subprocess.Popen(["mpd", "--no-daemon", config], env=self.env,
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(self.stop, self.daemon)
        for _ in range(100):
            self.assertIsNone(self.daemon.poll())
            if subprocess.run(["mpc", "stats"], env=self.env, capture_output=True, timeout=2).returncode == 0:
                break
            time.sleep(0.05)
        self.mpc("-w", "update")
        self.module = json.loads((CONFIG / "waybar/config.jsonc").read_text())["custom/music"]

    @staticmethod
    def stop(process):
        process.terminate()
        process.wait(timeout=4)

    def mpc(self, *args):
        return subprocess.check_output(["mpc", *args], text=True, timeout=5, env=self.env)

    def install(self):
        subprocess.run(["python3", SCRIPT.with_name("launcher.py"), "--install"], env=self.env,
                       check=True, capture_output=True, timeout=4)

    def test_waybar_menu(self):
        self.install()
        menu = ET.parse(CONFIG / "waybar/music_menu.xml")
        actions = self.module["menu-actions"]
        self.assertEqual({node.get("id") for node in menu.findall(".//object[@class='GtkMenuItem']")}, set(actions))
        pads = tomllib.loads((CONFIG / "pypr/config.toml").read_text())["scratchpads"]
        self.assertEqual("fromTop", pads["music"]["animation"])
        self.assertEqual(self.module["on-click"], "pypr toggle music")
        self.assertIn("pragma AppId " + pads["music"]["class"], SCRIPT.with_name("shell.qml").read_text())
        self.assertIn("pragma AppId quickshell.music.window", SCRIPT.with_name("window.qml").read_text())
        desktop = (CONFIG / "desktop/quickshell-music.desktop").read_text()
        self.assertIn("StartupWMClass=quickshell.music.window", desktop)
        self.assertIn("Icon=quickshell-music", desktop)
        self.assertIn("launch-window.sh", desktop)
        self.assertTrue(SCRIPT.with_name("icon.svg").is_file())
        self.assertIn("music-window-float", (CONFIG / "hypr/music.lua").read_text())
        for key, flags in [("one", ("on", "on")), ("repeat", ("on", "off")), ("off", ("off", "off"))]:
            subprocess.run(["sh", "-c", actions[key]], env=self.env, check=True, timeout=4)
            status = self.mpc("status")
            self.assertIn("repeat: " + flags[0], status)
            self.assertIn("single: " + flags[1], status)

    def test_waybar_scroll_volume(self):
        self.install()
        for start, direction, expected in [(40, "up", 45), (40, "down", 35),
                                           (98, "up", 100), (2, "down", 0)]:
            with self.subTest(start=start, direction=direction):
                self.mpc("volume", str(start))
                command = self.module[f"on-scroll-{direction}"]
                subprocess.run(["sh", "-c", command], env=self.env, check=True, timeout=4)
                self.assertEqual(self.mpc("status", "%volume%").strip(), f"{expected}%")

    def test_volume_monitor(self):
        self.install()
        monitor = subprocess.Popen(["python3", SCRIPT, "watch-volume"], env=self.env,
                                   stdout=subprocess.PIPE, text=True)
        self.addCleanup(monitor.stdout.close)
        self.addCleanup(self.stop, monitor)

        def expect(level):
            self.assertTrue(select.select([monitor.stdout], [], [], 2)[0])
            self.assertEqual(monitor.stdout.readline().strip(), str(level))

        expect(100)
        subprocess.run(["sh", "-c", self.module["on-scroll-down"]], env=self.env, check=True, timeout=4)
        expect(95)
        _, send, until = self.panel()
        send("volume", 0)
        expect(0)
        until(lambda d: d["volume"] == 0)

    def panel(self, state="stop", trace=False):
        script = CONFIG / "tests/trace_panel.py" if trace else SCRIPT
        panel = subprocess.Popen(["python3", script, "panel"], env=self.env, stdin=subprocess.PIPE,
                                 stdout=subprocess.PIPE)
        self.addCleanup(panel.stdin.close)
        self.addCleanup(panel.stdout.close)
        self.addCleanup(self.stop, panel)
        buffer = b""
        data = {}

        def until(condition, timeout=4):
            nonlocal buffer
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                if b"\n" not in buffer:
                    if not select.select([panel.stdout], [], [], 0.25)[0]:
                        continue
                    chunk = os.read(panel.stdout.fileno(), 65536)
                    self.assertTrue(chunk, "Player disconnected")
                    buffer += chunk
                    continue
                line, buffer = buffer.split(b"\n", 1)
                data.update(json.loads(line))
                if condition(data):
                    return
            self.fail(f"No matching player event: {data}")

        def send(action, arg=""):
            panel.stdin.write((json.dumps([action, arg]) + "\n").encode())
            panel.stdin.flush()

        until(lambda d: d.get("state") == state)
        return data, send, until

    def test_panel(self):
        data, send, until = self.panel()
        self.assertCountEqual([t["file"] for t in data["library"]], self.files)
        for file in self.files:
            send("add", file)
        until(lambda d: len(d["queue"]) == 2)
        send("save", "Night 01")
        until(lambda d: d.get("lists") == [{"name": "Night 01", "files": self.files}])
        playlist = self.root / "Playlists/Night 01.m3u8"
        original = playlist.read_bytes()
        send("deleteid", data["queue"][0]["id"])
        until(lambda d: len(d["queue"]) == 1)
        send("save", "Night 01")
        until(lambda d: "already exists" in d.get("message", ""))
        self.assertEqual(original, playlist.read_bytes())
        send("save", "../bad")
        until(lambda d: "slashes" in d.get("message", ""))
        playlist.write_text("../missing.wav\n")
        send("load", "Night 01")
        until(lambda d: "missing track" in d.get("message", ""))
        self.assertEqual(self.mpc("-f", "%file%", "playlist").splitlines(), self.files[1:])
        playlist.write_bytes(original)
        send("load", "Night 01")
        until(lambda d: d["state"] == "play" and len(d["queue"]) == 2)
        self.assertEqual(data["next_id"], data["queue"][1]["id"])
        self.assertEqual(self.mpc("-f", "%file%", "playlist").splitlines(), self.files)
        send("next")
        until(lambda d: d["current"].get("file") == self.files[1])
        send("previous")
        until(lambda d: d["current"].get("file") == self.files[0])
        send("seek", "5")
        until(lambda d: 4 <= d["elapsed"] <= 7)
        send("toggle")
        until(lambda d: d["state"] == "pause")
        send("random")
        until(lambda d: d["shuffle"])
        self.mpc("stop")
        until(lambda d: d["state"] == "stop")

    def make_playlist(self, files):
        path = self.root / 'Playlists/Night "雪".m3u8'
        path.parent.mkdir()
        path.write_text("#EXTM3U\n" + "".join("../" + name + "\n" for name in files), encoding="utf-8-sig")
        return path

    def test_playlist_selection(self):
        files = self.files * 2
        path = self.make_playlist(files)
        self.mpc("add", self.files[1])
        self.mpc("random", "on")
        data, send, until = self.panel()
        self.assertEqual(data["lists"], [{"name": path.stem, "files": files}])
        self.assertEqual(self.mpc("-f", "%file%", "playlist").splitlines(), self.files[1:])
        send("load_at", dict(name=path.stem, index=2, file=files[2]))
        until(lambda d: d["state"] == "play" and len(d["queue"]) == len(files))
        self.assertEqual(data["current"]["id"], data["queue"][2]["id"])
        self.assertFalse(data["shuffle"])
        send("next")
        until(lambda d: d["current"]["id"] == d["queue"][3]["id"])
        send("previous")
        until(lambda d: d["current"]["id"] == d["queue"][2]["id"])
        original = data["queue"]
        for idx in (-1, len(files)):
            send("load_at", dict(name=path.stem, index=idx, file=files[0]))
            until(lambda d: "Playlist changed" in d.get("message", ""))
        path.write_text("../" + files[1] + "\n")
        send("load_at", dict(name=path.stem, index=0, file=files[0]))
        until(lambda d: d["lists"][0]["files"] == files[1:2])
        self.assertEqual(data["queue"], original)
        self.assertEqual(data["current"]["id"], original[2]["id"])

    def test_move_between_playlists(self):
        quoted, second = self.files
        source = self.make_playlist([])
        name = source.stem
        source.write_bytes("\ufeff#EXTM3U\r\n#EXTINF:20,Quoted\r\n../{0}\r\n# keep me\r\n../{1}\r\n../{0}"
                           .format(quoted, second).encode())
        real = self.home / "elsewhere.m3u8"
        real.write_text("../" + second)
        real.chmod(0o640)
        target = source.with_name("Target.m3u8")
        # A linked playlist resolves entries from the playlist folder.
        target.symlink_to(real)
        data, send, until = self.panel()
        lists = lambda d: {entry["name"]: entry["files"] for entry in d["lists"]}
        self.assertEqual(lists(data), {name: [quoted, second, quoted], "Target": [second]})

        send("playlist_move", dict(name=name, index=0, file=quoted, files=[quoted, second, quoted], target="Target"))
        until(lambda d: lists(d) == {name: [second, quoted], "Target": [second, quoted]})
        self.assertTrue(data["done"])
        self.assertIn("to Target", data["message"])
        self.assertEqual(source.read_bytes().decode(), "\ufeff#EXTM3U\r\n# keep me\r\n../{1}\r\n../{0}".format(quoted, second))
        self.assertTrue(target.is_symlink())
        self.assertEqual(real.stat().st_mode & 0o777, 0o640)
        self.assertEqual(real.read_bytes().decode(), f"../{second}\n#EXTINF:20,Quoted\r\n../{quoted}\r\n")

        # Nothing changes when the target has the song or the selection is stale.
        saved = source.read_bytes(), real.read_bytes()
        for arg, error in [(dict(index=1, file=quoted, target="Target"), "already in Target"),
                           (dict(index=0, file=quoted, target="Target"), "Playlist changed"),
                           (dict(index=5, file=quoted, target="Target"), "Playlist changed"),
                           # The same song at the same place, but the list grew.
                           (dict(index=0, file=second, files=[second], target="Target"), "Playlist changed"),
                           (dict(index=0, file=second, target=name), "different playlist"),
                           (dict(index=0, file=second, target="Gone"), "no longer exists"),
                           (dict(index=0, file=second, target="../bad"), "slashes"),
                           (dict(index=0, file=second), "Invalid playlist")]:
            with self.subTest(error=error, arg=arg):
                data["message"] = ""
                send("playlist_move", dict(files=[second, quoted], name=name) | arg)
                until(lambda d: error in d["message"])
                self.assertFalse(data["done"])
                self.assertEqual((source.read_bytes(), real.read_bytes()), saved)
        self.assertEqual(self.mpc("playlist"), "")

    def test_add_and_remove_playlist_tracks(self):
        path = self.make_playlist([self.files[0], "gone.wav"])
        data, send, until = self.panel()
        files = lambda d: d["lists"][0]["files"]
        send("playlist_add", dict(file=self.files[1], target=path.stem))
        until(lambda d: files(d) == [self.files[0], "gone.wav", self.files[1]])
        send("playlist_add", dict(file="gone.wav", target=path.stem))
        until(lambda d: "no longer in the library" in d["message"])
        # A track missing from the library can still be cleaned up.
        send("playlist_remove", dict(name=path.stem, index=1, file="gone.wav", files=files(data)))
        until(lambda d: files(d) == self.files)
        for index, file in enumerate(self.files):
            send("playlist_remove", dict(name=path.stem, index=0, file=file, files=self.files[index:]))
        until(lambda d: files(d) == [])
        self.assertTrue(path.is_file())

    def edit(self, code):
        """Run code against the playlist functions, outside the panel process."""
        code = "import os, music\nfrom music import *\n" + code
        subprocess.run(["python3", "-c", code], env=dict(self.env, PYTHONPATH=str(SCRIPT.parent)), check=True, timeout=4)

    def test_edit_keeps_changes_of_another_program(self):
        path = self.make_playlist(self.files[:1])
        self.edit(f"""
edit = PlaylistEdit({path.stem!r})
with edit.path.open("a") as stream: stream.write("../late.wav\\n")
edit.take(0, {self.files[0]!r}, [{self.files[0]!r}])
try: edit.write()
except ValueError as exc: assert "another program" in str(exc)
else: raise AssertionError("overwrote a newer playlist")
assert playlist_files(edit.name) == [{self.files[0]!r}, "late.wav"]
""")

    def test_hash_file_is_not_saved_as_comment(self):
        self.edit("""
music.PLAYLISTS = MUSIC
save("Queue", [{"file": "#1 hit.wav"}])
assert playlist_files("Queue") == ["#1 hit.wav"]
save("Other", [{"file": "x.wav"}])
edit_playlists("playlist_add", {"file": "#1 hit.wav", "target": "Other"}, [{"file": "#1 hit.wav", "title": "Hit"}])
assert playlist_files("Other") == ["x.wav", "#1 hit.wav"]
""")

    def test_move_keeps_song_when_source_is_read_only(self):
        source = self.make_playlist(self.files)
        folder = self.home / "locked"
        folder.mkdir()
        real = folder / "real.m3u8"
        source.rename(real)
        source.symlink_to(real)
        source.with_name("Target.m3u8").write_text("#EXTM3U\n")
        folder.chmod(0o500)
        self.addCleanup(folder.chmod, 0o700)
        data, send, until = self.panel()
        send("playlist_move", dict(name=source.stem, index=0, file=self.files[0], files=self.files, target="Target"))
        until(lambda d: [entry["files"] for entry in d["lists"]] == [self.files, self.files[:1]])
        self.assertIn("now in both playlists", data["message"])

    def test_play_next(self):
        first, second = self.files
        order = lambda d: [t["file"] for t in d["queue"]]
        data, send, until = self.panel()
        send("add_next", first)
        until(lambda d: order(d) == [first])
        send("add_next", second)
        until(lambda d: order(d) == [second, first])
        send("add", second)
        until(lambda d: len(d["queue"]) == 3)
        send("playid", data["queue"][0]["id"])
        until(lambda d: d["state"] == "play")
        last = data["queue"][2]["id"]
        send("move_next", last)
        until(lambda d: d["queue"][1]["id"] == last and d["next_id"] == last)
        send("move_next", data["current"]["id"])
        until(lambda d: "already playing" in d.get("message", ""))

        # Shuffle has its own order, so the requested song must still be next.
        for _ in range(12):
            send("add", second)
        until(lambda d: len(d["queue"]) == 15)
        send("random")
        until(lambda d: d["shuffle"])
        for song in (data["queue"][9]["id"], data["queue"][5]["id"]):
            send("move_next", song)
            until(lambda d: d["next_id"] == song)
            send("next")
            until(lambda d: d["current"]["id"] == song)
        known = {t["id"] for t in data["queue"]}
        send("add_next", first)
        until(lambda d: len(d["queue"]) == 16 and d["next_id"] not in known)
        added = data["next_id"]
        # The latest request plays first and earlier ones follow in turn.
        waiting = [t["id"] for t in data["queue"] if t["id"] in known and t["id"] != data["current"]["id"]][:2]
        for song in waiting:
            send("move_next", song)
            until(lambda d: d["next_id"] == song)
        for song in (*reversed(waiting), added):
            send("next")
            until(lambda d: d["current"]["id"] == song)

    def test_playlist_shuffle(self):
        files = self.files * 3
        path = self.make_playlist(files)
        saved = path.read_bytes()
        self.mpc("add", files[0])
        data, send, until = self.panel()
        send("one")
        until(lambda d: d.get("mode") == "one")
        send("shuffle_list", path.stem)
        until(lambda d: d["state"] == "play" and d["shuffle"] and len(d["queue"]) == len(files))
        self.assertEqual(data["mode"], "off")
        self.assertEqual([t["file"] for t in data["queue"]], files)
        seen = []
        for _ in files:
            current = data["current"]["id"]
            seen.append(current)
            send("next")
            until(lambda d: d["state"] == "stop" or d["current"]["id"] != current)
        self.assertEqual(data["state"], "stop")
        self.assertCountEqual(seen, [t["id"] for t in data["queue"]])
        self.assertEqual(path.read_bytes(), saved)

    def test_music_volume(self):
        data, send, until = self.panel()
        self.assertEqual(data["volume"], 100)
        self.mpc("add", self.files[0])
        self.mpc("play")
        until(lambda d: d["state"] == "play")
        song = data["current"]["id"]
        for level in (43, 0, 100):
            send("volume", level)
            until(lambda d: d["volume"] == level)
            self.assertIn(str(level) + "%", self.mpc("status", "%volume%"))
        self.mpc("volume", "29")
        until(lambda d: d["volume"] == 29)
        self.assertEqual(data["current"]["id"], song)
        self.assertEqual(data["state"], "play")
        send("volume", 101)
        until(lambda d: "between 0 and 100" in d.get("message", ""))
        self.assertIn("29%", self.mpc("status", "%volume%"))
        # Rapid volume bursts should settle quickly on the final value and clear the prior error.
        start = time.monotonic()
        for level in range(30, 81, 5):
            send("volume", level)
        until(lambda d: d["volume"] == 80 and d.get("message", "") == "")
        self.assertLess(time.monotonic() - start, 1.5)
        self.assertIn("80%", self.mpc("status", "%volume%"))

    def test_favorites(self):
        data, send, until = self.panel()
        file = self.files[0]
        send("favorite", file)
        until(lambda d: d.get("history", {}).get(file, {}).get("favorite"))
        self.assertEqual(data["history"][file]["plays"], 0)
        _, second, updated = self.panel()
        updated(lambda d: d.get("history", {}).get(file, {}).get("favorite"))
        second("favorite", file)
        until(lambda d: not d["history"][file]["favorite"])
        send("favorite", "missing.wav")
        until(lambda d: "no longer" in d.get("message", ""))

    def test_background_listening(self):
        bars = []
        for _ in range(2):
            bar = subprocess.Popen(["python3", SCRIPT, "bar"], env=self.env, stdout=subprocess.DEVNULL)
            self.addCleanup(self.stop, bar)
            bars.append(bar)
        file = self.files[0]
        self.mpc("add", file)
        time.sleep(0.25)
        start = time.monotonic()
        self.mpc("play")
        time.sleep(1)
        self.mpc("pause")
        data, _, until = self.panel("pause")
        time.sleep(1)
        self.mpc("play")
        until(lambda d: d.get("history", {}).get(file, {}).get("plays"), 13)
        self.assertGreaterEqual(time.monotonic() - start, 11)
        time.sleep(1)
        self.mpc("stop")
        until(lambda d: d["state"] == "stop")
        self.assertEqual(data["history"][file]["plays"], 1)
        self.assertTrue(all(bar.poll() is None for bar in bars))

    def test_repeat_one(self):
        data, send, until = self.panel(trace=True)
        file = self.files[0]
        send("one")
        send("start", file)
        until(lambda d: d.get("history", {}).get(file, {}).get("plays") == 1, 13)
        send("seek", "18")
        until(lambda d: d["elapsed"] >= 17, 10)
        until(lambda d: d["elapsed"] < 2)
        until(lambda d: d["history"][file]["plays"] == 2, 13)
        self.assertEqual([e["file"] for e in data.get("recent", [])], [file])
        self.assertEqual(len(data["queue"]), 1)

    def test_discovery(self):
        marker = Path(self.env["XDG_CONFIG_HOME"]) / "quickshell-music/move-downloads"
        subprocess.run(["python3", SCRIPT, "enable-downloads"], env=self.env, check=True, timeout=3)
        self.assertTrue(marker.is_file())
        inbox = self.home / "Downloads"
        inbox.mkdir()
        deep = self.home / "album/disk/tracks"
        deep.mkdir(parents=True)
        (self.root / "linked").symlink_to(self.home / "album")
        data, _, until = self.panel()
        self.assertTrue(all(t.get("added") or t.get("last-modified") for t in data["library"]))
        incoming = inbox / "new.wav"
        shutil.copyfile(self.root / self.files[0], incoming)
        shutil.copyfile(incoming, deep / "song.wav")
        until(lambda d: {"linked/disk/tracks/song.wav", "Downloads/new.wav"} <=
              {t["file"] for t in d["library"]}, 12)
        self.assertFalse(os.path.lexists(incoming))
        self.assertFalse((self.root / "Downloads/new.wav").is_symlink())
        self.assertEqual((self.root / "Downloads/new.wav").read_bytes(), (self.root / self.files[0]).read_bytes())
        self.assertTrue((deep / "song.wav").is_file())


if __name__ == "__main__":
    unittest.main()
