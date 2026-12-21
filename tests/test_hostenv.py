import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT/"quickshell/music"))
from hostenv import host_environment
from deployment import service_command


class HostEnvironmentTest(unittest.TestCase):
    def test_native_python_helper_runs_outside_bundled_python(self):
        dirty = dict(APPDIR='/absent/bundle', PYTHONHOME='/absent/bundle/usr', PATH='/absent/bundle/usr/bin',
                     QUICKSHELL_MUSIC_HOST_PATH=os.defpath, QUICKSHELL_MUSIC_HOST_LD_LIBRARY_PATH='',
                     LD_LIBRARY_PATH='/absent/bundle/usr/lib', QT_PLUGIN_PATH='/absent/bundle/usr/plugins')
        with patch.dict(os.environ, dirty):
            clean = host_environment()
            result = subprocess.run([sys.executable, '-c', 'import json,sys; print(json.dumps(sys.prefix))'],
                                    env=clean, capture_output=True, text=True, timeout=4)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn('/absent/bundle', json.loads(result.stdout))
        self.assertNotIn('PYTHONHOME', clean)
        self.assertNotIn('QT_PLUGIN_PATH', clean)
        self.assertNotIn('LD_LIBRARY_PATH', clean)

    def test_systemctl_uses_native_helper_path_and_environment(self):
        with tempfile.TemporaryDirectory() as directory:
            binary = Path(directory)/'systemctl'
            binary.write_text(f'#!{sys.executable}\nimport os\nassert "PYTHONHOME" not in os.environ\nprint("user manager ready")\n')
            binary.chmod(0o755)
            with patch.dict(os.environ, APPDIR='/bundle', PYTHONHOME='/absent/python',
                            PATH='/absent/bundle/bin', QUICKSHELL_MUSIC_HOST_PATH=directory,
                            QUICKSHELL_MUSIC_HOST_LD_LIBRARY_PATH=''):
                result = service_command('show-environment')
            self.assertEqual(result.stdout.strip(), 'user manager ready')
