"""First-run backend against a private MPD; no GUI or system service is opened."""
import json
import os
from pathlib import Path
import select
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import wave

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "quickshell/music"))
from settings import Settings
from deployment import mpd_config, unit_quote, desktop_quote


class SetupTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.music = self.home / 'My music 雪'
        self.music.mkdir()
        self.playlists = self.home / 'Separate playlists'
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            self.port = sock.getsockname()[1]
        config = self.home / 'mpd.conf'
        config.write_text(f'music_directory "{self.music}"\ndb_file "{self.home}/db"\nbind_to_address "127.0.0.1"\nport "{self.port}"\naudio_output {{\n type "null"\n name "Silent"\n mixer_type "software"\n}}\n')
        self.env = dict(os.environ, HOME=str(self.home), XDG_CONFIG_HOME=str(self.home/'config'),
                        XDG_STATE_HOME=str(self.home/'state'), XDG_DATA_HOME=str(self.home/'data'),
                        MPD_MUSIC_DIR=str(self.music), MPD_PORT=str(self.port), MPD_HOST='127.0.0.1')
        self.daemon = subprocess.Popen(['mpd', '--no-daemon', config], env=self.env, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        self.addCleanup(self.stop, self.daemon)
        deadline = time.monotonic() + 4
        while time.monotonic() < deadline:
            try:
                with socket.create_connection(('127.0.0.1', self.port), .1):
                    break
            except OSError:
                time.sleep(.05)
        else:
            self.fail('private MPD did not start')
        self.config_path = self.home / 'config/quickshell-music/config.toml'
        self.form = dict(music_directory=str(self.music), playlist_directory=str(self.playlists),
                         downloads_directory=str(self.home/'Downloads'), mpd_host='127.0.0.1', mpd_port=self.port,
                         mpd_mode='existing', downloads_enabled=False, install_app=False)

    @staticmethod
    def stop(proc):
        if proc.poll() is None:
            proc.terminate()
            proc.wait(timeout=5)
        if proc.stderr:
            proc.stderr.close()

    def backend(self, commands):
        data=''.join(json.dumps(command)+'\n' for command in commands)
        result=subprocess.run([sys.executable, ROOT/'quickshell/music/launcher.py', '--setup-backend'],
                              input=data, capture_output=True, text=True, env=self.env, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)
        return [json.loads(line) for line in result.stdout.splitlines()]

    def test_save_and_resume(self):
        output = self.backend([['check', self.form], ['save', self.form]])
        self.assertTrue(output[-1]['done'])
        self.assertIn('setup_complete = true', self.config_path.read_text())
        result = subprocess.run([sys.executable, ROOT/'quickshell/music/launcher.py', '--diagnose'],
                                capture_output=True, text=True, env=self.env, timeout=4)
        self.assertFalse(json.loads(result.stdout)['setup_required'])
        self.config_path.unlink()
        result = subprocess.run([sys.executable, ROOT/'quickshell/music/launcher.py', '--diagnose'],
                                capture_output=True, text=True, env=self.env, timeout=4)
        self.assertTrue(json.loads(result.stdout)['setup_required'])

    def test_cancel_does_not_write_config(self):
        self.backend([])
        self.assertFalse(self.config_path.exists())

    def test_unreachable_mpd_does_not_mark_complete(self):
        form=dict(self.form, mpd_port=1)
        output=self.backend([['save', form]])
        self.assertIn('error', output[-1])
        self.assertFalse(self.config_path.exists())

    def test_invalid_config_is_reported_and_preserved(self):
        self.config_path.parent.mkdir(parents=True)
        self.config_path.write_text('broken = [')
        output=self.backend([['save', self.form]])
        self.assertTrue(output[0]['invalid'])
        self.assertIn('error', output[-1])
        self.assertEqual(self.config_path.read_text(), 'broken = [')

    def test_custom_playlist_folder_roundtrip(self):
        self.backend([['save', self.form]])
        track=self.music/'A song.wav'
        with wave.open(str(track), 'wb') as stream:
            stream.setparams((1,2,8000,0,'NONE',''))
            stream.writeframes(bytes(32000))
        code='''from music import save, playlist_files\nsave("Test", [{"file":"A song.wav"}])\nassert playlist_files("Test")==["A song.wav"]\n'''
        result=subprocess.run([sys.executable,'-c',code],cwd=ROOT/'quickshell/music',env=self.env,capture_output=True,text=True,timeout=4)
        self.assertEqual(result.returncode,0,result.stderr)
        playlist=self.playlists/'Test.m3u8'
        self.assertTrue(playlist.exists())
        self.assertIn('../My music 雪/A song.wav',playlist.read_text())

    def test_service_paths_are_escaped(self):
        value='/a path/100%/"file"'
        self.assertIn('100%%',unit_quote(value))
        self.assertIn('\\"file\\"',unit_quote(value))
        self.assertIn('\\$',desktop_quote('/a/$HOME'))

    def test_changing_downloads_folder_excludes_existing_files(self):
        first = self.home/'Inbox A'
        second = self.home/'Inbox B'
        first.mkdir()
        second.mkdir()
        (second/'Already here.wav').write_bytes(b'existing audio')
        form = dict(self.form, downloads_enabled=True, downloads_directory=str(first))
        self.assertTrue(self.backend([['save', form]])[-1]['done'])
        form['downloads_directory'] = str(second)
        self.assertTrue(self.backend([['save', form]])[-1]['done'])
        code = '''from library import Downloads
from settings import runtime
from pathlib import Path
from unittest.mock import patch
d=Downloads(Path(runtime().music_directory))
with patch('library.probe', return_value=True), patch('library.subprocess.run') as check, patch('library.move_download') as move:
 check.return_value.returncode=1
 check.return_value.stderr=b''
 d.poll()
 d.poll()
 assert not move.called, 'Existing audio in the new inbox must not move'
'''
        result = subprocess.run([sys.executable, '-c', code], cwd=ROOT/'quickshell/music', env=self.env,
                                text=True, capture_output=True, timeout=4)
        self.assertEqual(result.returncode, 0, result.stderr)
