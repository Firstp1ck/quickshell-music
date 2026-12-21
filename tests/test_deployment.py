"""Per-user installation and managed MPD recovery in an isolated home."""
from dataclasses import replace
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import wave
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT/"quickshell/music"))
from deployment import ManagedMPD, UNIT, install_app, uninstall_app, mpd_config, verify_mpd
from settings import ConfigError, Settings, config_path, data_path, state_path
from mpd import Connection


class DeploymentTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        env = dict(HOME=str(self.home), XDG_CONFIG_HOME=str(self.home/"config"),
                   XDG_STATE_HOME=str(self.home/"state"), XDG_DATA_HOME=str(self.home/"data"))
        environ = patch.dict(os.environ, env)
        environ.start()
        self.addCleanup(environ.stop)
        self.music = self.home / 'Music 雪'
        self.music.mkdir()
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = sock.getsockname()[1]
        self.settings = Settings(str(self.music), str(self.home/'Playlists'), str(self.home/'Downloads'),
                                 mpd_mode='managed', mpd_port=port)
        self.process = None
        self.active = False
        self.enabled = False
        self.fail_start = False
        self.addCleanup(self.stop)

    def stop(self):
        if self.process and self.process.poll() is None:
            self.process.terminate()
            self.process.wait(timeout=5)
        if self.process and self.process.stderr:
            self.process.stderr.close()
        self.process = None
        self.active = False

    def systemd(self, *args, check=True):
        """Replace only the user service manager; MPD and its config are real."""
        op = args[0]
        if op == 'is-active':
            return subprocess.CompletedProcess(args, 0 if self.active else 3, '', '')
        if op == 'is-enabled':
            return subprocess.CompletedProcess(args, 0 if self.enabled else 1, '', '')
        if op == 'enable':
            self.enabled = True
        if op == 'disable':
            self.enabled = False
        if op == 'stop' or '--now' in args:
            self.stop()
        if op in ('start', 'restart'):
            self.stop()
            if self.fail_start:
                self.fail_start = False
                raise ConfigError('Simulated service start failure')
            config = state_path()/'mpd/mpd.conf'
            self.process = subprocess.Popen(['mpd', '--no-daemon', str(config)], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
            deadline = time.monotonic()+4
            while True:
                try:
                    verify_mpd(self.settings)
                    break
                except (OSError, ValueError):
                    if time.monotonic() >= deadline:
                        self.fail('Generated MPD config failed: ' + self.process.stderr.read().decode() if self.process.poll() is not None else 'MPD timeout')
                    time.sleep(.05)
            self.active = True
        return subprocess.CompletedProcess(args, 0, '', '')

    def test_managed_service_runs_real_mpd_and_rolls_back_fresh_install(self):
        with patch('deployment.service_command', self.systemd):
            service = ManagedMPD(self.settings, [sys.executable, str(ROOT/'quickshell/music/launcher.py')])
            service.start()
            self.assertTrue(self.enabled and self.active)
            self.assertIn('Connected to MPD', verify_mpd(self.settings))
            self.assertIn('type "pipewire"', service.config.read_text())
            service.rollback()
            self.assertFalse(self.active or self.enabled)
            self.assertFalse(service.unit.exists() or service.config.exists())
            self.assertTrue(self.music.is_dir())

    def test_failed_reconfiguration_restores_existing_service_and_config(self):
        with patch('deployment.service_command', self.systemd):
            command = [sys.executable, str(ROOT/'quickshell/music/launcher.py')]
            first = ManagedMPD(self.settings, command)
            first.start()
            first.commit()
            previous = first.config.read_bytes()
            changed = replace(self.settings, playlist_directory=str(self.home/'Other playlists'))
            second = ManagedMPD(changed, command)
            self.fail_start = True
            with self.assertRaisesRegex(ConfigError, 'Simulated'):
                second.start()
            second.rollback()
            self.assertEqual(first.config.read_bytes(), previous)
            self.assertTrue(self.enabled and self.active)
            self.assertIn('Connected', verify_mpd(self.settings))

    def test_occupied_non_mpd_port_is_not_replaced(self):
        with socket.socket() as listener, patch('deployment.service_command', self.systemd):
            listener.bind(('127.0.0.1', self.settings.mpd_port))
            listener.listen()
            service = ManagedMPD(self.settings, ['quickshell-music'])
            with self.assertRaisesRegex(ConfigError, 'already in use'):
                service.start()
            self.assertFalse(service.unit.exists() or service.config.exists())

    def test_failed_library_change_preserves_original_mpd_queue(self):
        with wave.open(str(self.music/'original.wav'), 'wb') as track:
            track.setparams((1, 2, 8000, 0, 'NONE', ''))
            track.writeframes(bytes(16000))
        def wait_update(client):
            deadline = time.monotonic()+4
            while 'updating_db' in dict(client.call('status')):
                self.assertLess(time.monotonic(), deadline)
                time.sleep(.02)
        with patch('deployment.service_command', self.systemd):
            first = ManagedMPD(self.settings, ['quickshell-music'])
            first.start()
            first.commit()
            with Connection(self.settings) as client:
                wait_update(client)
                client.call('add', 'original.wav')
            other = self.home/'Empty music'
            other.mkdir()
            second = ManagedMPD(replace(self.settings, music_directory=str(other)), ['quickshell-music'])
            second.start()
            with Connection(self.settings) as client:
                wait_update(client)
            # Configuration persistence fails after the new service became ready.
            second.rollback()
            with Connection(self.settings) as client:
                files = [value for key, value in client.call('playlistinfo') if key == 'file']
            self.assertEqual(files, ['original.wav'])

    def test_install_update_uninstall_preserves_data_and_extra_files(self):
        command = install_app()
        self.assertTrue(Path(command[-1]).exists())
        state_path().mkdir(parents=True)
        history = state_path()/'library.sqlite3'
        history.write_bytes(b'keep history')
        config_path().parent.mkdir(parents=True, exist_ok=True)
        config_path().write_text('keep settings')
        extra = data_path()/'app/user-note.txt'
        extra.write_text('keep extra')
        install_app()
        uninstall_app()
        self.assertFalse(Path(command[-1]).exists())
        self.assertEqual(history.read_bytes(), b'keep history')
        self.assertEqual(config_path().read_text(), 'keep settings')
        self.assertEqual(extra.read_text(), 'keep extra')

    def test_installer_refuses_unrelated_symlink_before_copy(self):
        launcher = self.home/'.local/bin/quickshell-music'
        launcher.parent.mkdir(parents=True)
        original = self.home/'my-launcher'
        original.write_text('unchanged')
        launcher.symlink_to(original)
        with self.assertRaisesRegex(ConfigError, 'unrelated'):
            install_app()
        self.assertEqual(original.read_text(), 'unchanged')
        self.assertFalse((data_path()/'app').exists())

    def test_installer_preserves_unrelated_icon(self):
        icon = data_path().parent/'icons/hicolor/scalable/apps/quickshell-music.svg'
        icon.parent.mkdir(parents=True)
        icon.write_text('unrelated icon')
        with self.assertRaisesRegex(ConfigError, 'unrelated'):
            install_app()
        self.assertEqual(icon.read_text(), 'unrelated icon')
        self.assertFalse((data_path()/'app').exists())
