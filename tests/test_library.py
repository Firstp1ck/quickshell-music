import os
import sys
import tempfile
import unittest
import wave
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "quickshell/music"))
from history import History
from library import Downloads, Library


class IsolatedHome(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        env = patch.dict(os.environ, HOME=temp.name, XDG_CONFIG_HOME=temp.name, XDG_STATE_HOME=temp.name)
        env.start()
        self.addCleanup(env.stop)


class DownloadsTest(IsolatedHome):
    def setUp(self):
        super().setUp()
        self.root = self.home / "Musik"
        self.root.mkdir()
        self.d = Downloads(self.root)
        self.d.source.mkdir()
        self.d.marker.parent.mkdir()

    def track(self, name):
        path = self.d.source / name
        with wave.open(str(path), "wb") as f:
            f.setparams((1, 2, 8000, 0, "NONE", ""))
            f.writeframes(bytes(16000))
        return path

    def test_opt_in_and_exclusions(self):
        old = self.track("old.wav")
        self.assertFalse(self.d.poll())
        self.assertFalse(self.d.poll())
        self.d.enable()
        old.chmod(0o600)
        self.d = Downloads(self.root)
        (self.d.source / "link.wav").symlink_to(old)
        (self.d.source / "nested").mkdir()
        self.track("nested/private.wav")
        self.track(".hidden.wav")
        self.track("audio.wav.part")
        self.track("file.mp4")
        (self.d.source / "bad.mp3").write_bytes(b"not audio")
        self.assertFalse(self.d.poll())
        self.assertFalse(self.d.poll())
        self.assertFalse(self.d.target.exists())

    def test_wait_for_completion_and_preserve_both(self):
        self.d.enable()
        self.d.target.mkdir()
        src = self.track("Test 雪.WAV")
        existing = self.d.target / src.name
        existing.write_bytes(b"existing")
        self.assertFalse(self.d.poll())
        with src.open("ab") as f:
            f.write(b"more")
            f.flush()
            self.assertFalse(self.d.poll())
            self.assertFalse(self.d.poll())
        partial = self.d.source / (src.name + ".part")
        partial.touch()
        self.assertFalse(self.d.poll())
        partial.unlink()
        before = src.read_bytes()
        self.assertTrue(self.d.poll())
        self.assertFalse(os.path.lexists(src))
        self.assertEqual(existing.read_bytes(), b"existing")
        dest = self.d.target / "Test 雪 (2).WAV"
        self.assertFalse(dest.is_symlink())
        self.assertEqual(dest.read_bytes(), before)

    def test_refuse_symlink_destination(self):
        self.d.enable()
        self.d.target.symlink_to(self.home)
        src = self.track("music.wav")
        self.assertFalse(self.d.poll())
        with self.assertRaises(ValueError):
            self.d.poll()
        self.assertTrue(src.exists())

    def test_link_cycle(self):
        (self.root / "cycle").symlink_to(self.root)
        library = Library(self.root)
        self.assertTrue(library.scan())
        self.assertFalse(library.scan())


class HistoryTest(IsolatedHome):
    def monitor(self):
        h = History()
        self.addCleanup(h.db.close)
        self.addCleanup(h.lock.close)
        return h

    def tick(self, now, pos, state="play", song="1"):
        with patch("history.time.monotonic", return_value=now):
            return self.h.observe(dict(elapsed=pos, duration=30, state=state, repeat="1"),
                                  dict(id=song, file="music.wav"))

    def setUp(self):
        super().setUp()
        self.h = self.monitor()
        self.assertTrue(self.h.claim())

    def test_pause_seek_repeat(self):
        self.tick(0, 0)
        self.tick(4, 18)
        self.tick(6, 20, "pause")
        self.tick(100, 20)
        self.tick(103, 2)
        self.assertEqual(self.h.snapshot(), {})
        self.tick(104, 3)
        self.assertEqual(self.h.snapshot()["music.wav"]["plays"], 1)
        self.tick(131, 0)
        self.tick(141, 10)
        self.assertEqual(self.h.snapshot()["music.wav"]["plays"], 2)

    def test_seek_just_before_repeat(self):
        self.tick(0, 0)
        self.tick(10, 10)
        self.tick(29.8, 29.8)
        self.tick(29.9, 0)
        self.tick(40, 10.1)
        self.assertEqual(self.h.snapshot()["music.wav"]["plays"], 1)

    def test_external_seek_during_final_second(self):
        self.tick(0, 0)
        self.tick(10, 10)
        self.tick(29.4, 29.4)
        self.tick(29.9, 0)
        self.tick(40, 10.1)
        self.assertEqual(self.h.snapshot()["music.wav"]["plays"], 1)

    def test_panel_seek_across_monitors(self):
        self.tick(0, 0)
        self.tick(10, 10)
        panel = self.monitor()
        with patch("history.time.monotonic", return_value=29.75):
            panel.note_seek()
        self.tick(29.76, 0)
        self.tick(40, 10.24)
        self.assertEqual(self.h.snapshot()["music.wav"]["plays"], 1)

    def test_stop_skip_and_handoff(self):
        other = self.monitor()
        self.assertFalse(other.claim())
        self.tick(0, 0)
        self.tick(9, 9, "stop")
        self.tick(11, 0)
        self.tick(19, 0, song="2")
        self.tick(28, 9, song="2")
        self.assertEqual(self.h.snapshot(), {})
        self.tick(29, 10, song="2")
        self.h.lock.close()
        self.h = other
        self.assertTrue(other.claim())
        self.tick(30, 11, song="2")
        self.tick(41, 22, song="2")
        self.assertEqual(other.snapshot()["music.wav"]["plays"], 1)
