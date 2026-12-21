import os
from pathlib import Path
import sys
import tempfile
import unittest
from dataclasses import replace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "quickshell/music"))
import settings
from library import Downloads


class SettingsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name)
        env = patch.dict(os.environ, HOME=str(self.home), XDG_CONFIG_HOME=str(self.home / "config"),
                         XDG_STATE_HOME=str(self.home / "state"), XDG_DATA_HOME=str(self.home / "data"))
        env.start()
        self.addCleanup(env.stop)
        self.value = settings.Settings(str(self.home / "Music 雪 𝄞"), str(self.home / "Lists"), str(self.home / "Inbox"), setup_complete=True)

    def test_missing_saved_and_deleted_config(self):
        self.assertIsNone(settings.load())
        settings.save(self.value, None)
        self.assertEqual(settings.load(), self.value)
        self.assertEqual(settings.config_path().stat().st_mode & 0o777, 0o600)
        history = settings.state_path() / "library.sqlite3"
        history.parent.mkdir(parents=True)
        history.write_bytes(b"untouched user history")
        settings.config_path().unlink()
        self.assertIsNone(settings.load())
        self.assertEqual(history.read_bytes(), b"untouched user history")

    def test_concurrent_edit_is_preserved(self):
        settings.save(self.value, None)
        before = settings.config_path().read_bytes()
        settings.config_path().write_bytes(before + b"\n# user edit\n")
        with self.assertRaisesRegex(settings.ConfigError, "changed"):
            settings.save(replace(self.value, mpd_port=6601), before)
        self.assertTrue(settings.config_path().read_bytes().endswith(b"# user edit\n"))

    def test_invalid_config_is_not_replaced(self):
        settings.config_path().parent.mkdir(parents=True)
        settings.config_path().write_text('this is not TOML')
        with self.assertRaises(settings.ConfigError):
            settings.load()
        self.assertEqual(settings.config_path().read_text(), 'this is not TOML')

    def test_validate_boundaries(self):
        for field, value in (("mpd_port", True), ("mpd_port", 0), ("mpd_port", 65536),
                             ("mpd_host", "localhost\n"), ("mpd_mode", "other"),
                             ("downloads_enabled", "false"), ("music_directory", "relative")):
            with self.subTest(field=field, value=value), self.assertRaises(settings.ConfigError):
                replace(self.value, **{field: value}).validated()

    def test_config_is_shared_and_authoritative(self):
        settings.save(self.value, None)
        with patch.dict(os.environ, MPD_MUSIC_DIR="/some/old/directory", MPD_PORT="7777"):
            self.assertEqual(settings.runtime(), self.value)

    def test_legacy_environment_without_config(self):
        with patch.dict(os.environ, MPD_MUSIC_DIR=str(self.home / "Musik"), MPD_PORT="7777"):
            result = settings.runtime()
        self.assertEqual(result.music_directory, str(self.home / "Musik"))
        self.assertEqual(result.mpd_port, 7777)

    def test_import_disabled_in_config_even_with_old_marker(self):
        settings.save(self.value, None)
        inbox = Path(self.value.downloads_directory)
        inbox.mkdir()
        downloads = Downloads(Path(self.value.music_directory))
        self.assertEqual(downloads.source, inbox)
        downloads.enable()
        (inbox / 'new.wav').write_bytes(b'audio')
        self.assertFalse(downloads.poll())
        self.assertFalse(downloads.poll())
        self.assertTrue((inbox / 'new.wav').exists())

    def test_running_importer_observes_disable_and_deleted_config(self):
        from dataclasses import replace
        enabled = replace(self.value, downloads_enabled=True)
        settings.save(enabled, None)
        inbox = Path(enabled.downloads_directory)
        inbox.mkdir()
        downloads = Downloads(Path(enabled.music_directory))
        downloads.enable()
        track = inbox/'new.wav'
        track.write_bytes(b'audio')
        self.assertFalse(downloads.poll())
        expected = settings.config_path().read_bytes()
        settings.save(self.value, expected)
        self.assertFalse(downloads.poll())
        settings.config_path().unlink()
        self.assertFalse(downloads.poll())
        self.assertTrue(track.exists())
