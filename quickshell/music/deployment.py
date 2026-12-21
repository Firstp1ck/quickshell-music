"""Per-user app installation and optional private MPD service."""
import os
import json
import hashlib
from pathlib import Path
import shlex
import shutil
import socket
import subprocess
import sys
import tempfile
import time

from mpd import Connection
from settings import ConfigError, config_path, data_path, state_path
from hostenv import host_environment

MARKER = "# Managed by Quickshell Music\n"
UNIT = "quickshell-music-mpd.service"


def atomic_copy(source, target, mode):
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=target.parent)
    try:
        with os.fdopen(fd, "wb") as stream:
            with Path(source).open("rb") as incoming:
                shutil.copyfileobj(incoming, stream)
        os.chmod(name, mode)
        os.replace(name, target)
    finally:
        Path(name).unlink(missing_ok=True)


def atomic_text(target, text, mode=0o644):
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=target.parent)
    try:
        with os.fdopen(fd, "w") as stream:
            stream.write(text)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(name, mode)
        os.replace(name, target)
    finally:
        Path(name).unlink(missing_ok=True)


def owned(path, marker=MARKER):
    return path.is_file() and not path.is_symlink() and path.read_text().startswith(marker)


def unit_quote(value):
    if any(c in value for c in "\r\n\0"):
        raise ConfigError("Installation paths cannot contain line breaks")
    return '"' + value.replace('\\', '\\\\').replace('"', '\\"').replace('%', '%%') + '"'


def desktop_quote(value):
    return unit_quote(value).replace('$', '\\$').replace('`', '\\`')


def install_app():
    root = data_path()
    entry = root.parent / "applications/quickshell-music.desktop"
    launcher = Path.home() / ".local/bin/quickshell-music"
    icon = root.parent / "icons/hicolor/scalable/apps/quickshell-music.svg"
    resources = Path(__file__).resolve().parent
    # Validate destinations before copying anything; never follow a stowed symlink.
    for path, marker in [(entry, MARKER), (launcher, "#!/bin/sh\n" + MARKER)]:
        if path.is_symlink() or (path.exists() and not owned(path, marker)):
            raise ConfigError(f"Refusing to replace unrelated installation file: {path}")
    previous_icon = ""
    if owned(root/".installed"):
        previous_icon = json.loads((root/".installed").read_text().removeprefix(MARKER)).get("icon_sha256", "")
    if icon.is_symlink() or (icon.exists() and icon.read_bytes() != (resources/"icon.svg").read_bytes()
                            and hashlib.sha256(icon.read_bytes()).hexdigest() != previous_icon):
        raise ConfigError(f"Refusing to replace unrelated icon: {icon}")
    appimage = os.getenv("APPIMAGE")
    if appimage:
        image = Path(appimage).resolve()
        target = root / "Quickshell_Music.AppImage"
        if image != target:
            atomic_copy(image, target, 0o755)
        command = [str(target), "--appimage-extract-and-run"]
        installed_files = ["Quickshell_Music.AppImage"]
    else:
        if os.getenv("APPDIR"):
            raise ConfigError("Install from the original AppImage, rather than an extracted AppDir.")
        target = root / "app"
        installed_files = []
        for source in resources.iterdir():
            if source.is_file() and source.suffix in (".py", ".qml", ".svg", ".sh", ".ttf"):
                atomic_copy(source, target / source.name, source.stat().st_mode & 0o777)
                installed_files.append("app/" + source.name)
        command = [sys.executable, str(target / "launcher.py")]
    atomic_copy(resources / "icon.svg", icon, 0o644)
    atomic_text(entry, MARKER + "[Desktop Entry]\nType=Application\nName=Quickshell Music\n"
                     "Comment=Search and play your MPD music library\n"
                     "Exec=" + " ".join(desktop_quote(c) for c in command) + "\n"
                     "Icon=quickshell-music\nTerminal=false\nCategories=AudioVideo;Audio;Player;\n"
                     "StartupWMClass=quickshell.music.window\n")
    atomic_text(launcher, "#!/bin/sh\n" + MARKER + "exec " + shlex.join(command) + ' "$@"\n', 0o755)
    manifest = dict(files=installed_files, icon_sha256=hashlib.sha256(icon.read_bytes()).hexdigest())
    atomic_text(root / ".installed", MARKER + json.dumps(manifest) + "\n")
    return command


def mpd_binary():
    return os.getenv("QUICKSHELL_MUSIC_MPD") or shutil.which("mpd")


def mpd_config(settings):
    root = state_path() / "mpd"
    def q(value):
        return '"' + str(value).replace('\\', '\\\\').replace('"', '\\"') + '"'
    return (MARKER + f"music_directory {q(settings.music_directory)}\n"
            f"playlist_directory {q(settings.playlist_directory)}\n"
            f"db_file {q(root / 'database')}\nstate_file {q(root / 'state')}\n"
            f"sticker_file {q(root / 'stickers.sqlite3')}\n"
            f'bind_to_address "127.0.0.1"\nport "{settings.mpd_port}"\n'
            'auto_update "yes"\nfollow_outside_symlinks "yes"\n'
            'audio_output {\n type "pipewire"\n name "Quickshell Music"\n}\n')


def service_command(*args, check=True):
    try:
        return subprocess.run(["systemctl", "--user", *args], check=check,
                              capture_output=True, text=True, timeout=15, env=host_environment())
    except FileNotFoundError as exc:
        raise ConfigError("Managed MPD needs a systemd user session. Choose an existing MPD instead.") from exc
    except subprocess.CalledProcessError as exc:
        raise ConfigError(f"MPD service {' '.join(args)} failed: {exc.stderr.strip()}") from exc


def verify_mpd(settings):
    with Connection(settings, timeout=2) as client:
        status = dict(client.call("status"))
    return "Connected to MPD" + ("; volume mixer unavailable" if status.get("volume", "-1") == "-1" else "")


class ManagedMPD:
    def __init__(self, settings, command):
        self.settings = settings
        self.started = False
        self.previous = []
        self.was_active = False
        self.was_enabled = False
        self.snapshot = None
        self.state_previous = []
        self.config = state_path() / "mpd/mpd.conf"
        self.unit = config_path().parents[1] / "systemd/user" / UNIT
        executable = " ".join(unit_quote(c) for c in [*command, "--mpd-service", str(self.config)])
        self.unit_text = (MARKER + "[Unit]\nDescription=Quickshell Music private MPD\n"
                          "After=pipewire.service\n\n[Service]\nType=simple\nExecStart=" + executable +
                          "\nRestart=on-failure\nRestartSec=3\nTimeoutStopSec=10\n\n[Install]\nWantedBy=default.target\n")

    def start(self):
        if not mpd_binary():
            raise ConfigError("MPD is missing from this installation. Use the AppImage or install MPD first.")
        available = service_command("show-environment", check=False)
        if available.returncode:
            raise ConfigError("No systemd user session is available. Choose an existing MPD instead.")
        desired = [(self.config, mpd_config(self.settings)), (self.unit, self.unit_text)]
        for path, text in desired:
            if path.is_symlink() or (path.exists() and not owned(path)):
                raise ConfigError(f"Refusing to replace unmanaged MPD settings at {path}")
        self.was_active = service_command("is-active", UNIT, check=False).returncode == 0
        self.was_enabled = service_command("is-enabled", UNIT, check=False).returncode == 0
        if any(self.config.parent.glob(".setup-backup-*")):
            raise ConfigError(f"An interrupted MPD setup has recovery files under {self.config.parent}. Restore them before retrying; see TECHNICAL.md.")
        changed = any(not path.exists() or path.read_text() != text for path, text in desired)
        if self.was_active and not changed:
            verify_mpd(self.settings)
            return
        # A previous owned service may already hold this port during reconfiguration.
        old_config = self.config.read_text() if self.config.exists() else ""
        same_port = f'port "{self.settings.mpd_port}"\n' in old_config
        if not (self.was_active and same_port):
            try:
                with socket.socket() as probe:
                    probe.bind(("127.0.0.1", self.settings.mpd_port))
            except OSError as exc:
                raise ConfigError("That port is already in use. Choose existing MPD or another port.") from exc
        (state_path() / "mpd").mkdir(mode=0o700, parents=True, exist_ok=True)
        Path(self.settings.playlist_directory).mkdir(parents=True, exist_ok=True)
        try:
            self.started = True
            if self.was_active:
                service_command("stop", UNIT)
            # A new library scan can discard queued paths. Snapshot stopped MPD data
            # so a later config-save failure restores the previous queue/database too.
            self.snapshot = Path(tempfile.mkdtemp(prefix=".setup-backup-", dir=self.config.parent))
            for name in ("database", "state", "stickers.sqlite3", "stickers.sqlite3-wal", "stickers.sqlite3-shm"):
                original = self.config.parent/name
                backup = self.snapshot/name if original.exists() else None
                if backup is not None:
                    atomic_copy(original, backup, 0o600)
                self.state_previous.append((original, backup))
            recovery = dict(was_active=self.was_active, was_enabled=self.was_enabled,
                            absent=[p.name for p, backup in self.state_previous if backup is None])
            for path, _ in desired:
                recovery[path.name] = path.read_text() if path.exists() else None
            atomic_text(self.snapshot/"recovery.json", json.dumps(recovery), 0o600)
            for path, text in desired:
                previous = path.read_text() if path.exists() else None
                if previous != text:
                    self.previous.append((path, previous))
                    atomic_text(path, text, 0o600 if path == self.config else 0o644)
            service_command("daemon-reload")
            service_command("enable", UNIT)
            service_command("start", UNIT)
            deadline = time.monotonic() + 8
            while True:
                try:
                    verify_mpd(self.settings)
                    with Connection(self.settings, timeout=2) as client:
                        client.call("update")
                    return
                except (OSError, ValueError):
                    if time.monotonic() >= deadline:
                        raise ConfigError("Managed MPD did not become ready. Check journalctl --user -u " + UNIT) from None
                    time.sleep(0.2)
        except Exception:
            # Keep the transaction available for rollback after config persistence too.
            raise

    def rollback(self):
        errors = []
        def run(*args):
            try:
                result = service_command(*args, check=False)
                if result.returncode:
                    errors.append(result.stderr.strip() or " ".join(args))
            except (OSError, ValueError, subprocess.SubprocessError) as exc:
                errors.append(str(exc))
        if self.started:
            run("stop", UNIT)
            if errors:
                raise ConfigError(f"Could not stop MPD for rollback; recovery files: {self.snapshot}: " + "; ".join(errors))
            if not self.was_enabled:
                run("disable", UNIT)
        for original, backup in self.state_previous:
            if backup is None:
                original.unlink(missing_ok=True)
            else:
                atomic_copy(backup, original, 0o600)
        for path, previous in reversed(self.previous):
            if previous is None:
                path.unlink(missing_ok=True)
            else:
                atomic_text(path, previous, 0o600 if path == self.config else 0o644)
        if self.previous:
            run("daemon-reload")
        if self.started and self.was_active:
            run("start", UNIT)
        self.previous.clear()
        self.started = False
        if errors:
            raise ConfigError(f"MPD rollback needs attention; recovery files: {self.snapshot}: " + "; ".join(errors))
        self.commit()

    def commit(self):
        if self.snapshot is not None:
            shutil.rmtree(self.snapshot)
            self.snapshot = None
        self.state_previous.clear()
        self.previous.clear()
        self.started = False


def uninstall_app():
    root = data_path()
    if not owned(root / ".installed"):
        raise ConfigError(f"No managed app installation at {root}")
    unit = config_path().parents[1] / "systemd/user" / UNIT
    if unit.exists() or unit.is_symlink():
        if not owned(unit):
            raise ConfigError(f"Refusing to remove unmanaged service: {unit}")
        service_command("disable", "--now", UNIT)
        unit.unlink()
        service_command("daemon-reload")
    for path, marker in [(root.parent / "applications/quickshell-music.desktop", MARKER),
                         (Path.home()/".local/bin/quickshell-music", "#!/bin/sh\n" + MARKER)]:
        if owned(path, marker):
            path.unlink()
    # Only app resources are disposable. Configuration, MPD state and user music remain.
    manifest = json.loads((root/".installed").read_text().removeprefix(MARKER))
    for name in manifest["files"]:
        relative = Path(name)
        if relative.is_absolute() or ".." in relative.parts:
            raise ConfigError("Invalid installation manifest")
        (root/relative).unlink(missing_ok=True)
    (root/".installed").unlink()
    icon = root.parent/"icons/hicolor/scalable/apps/quickshell-music.svg"
    if icon.is_file() and not icon.is_symlink() and hashlib.sha256(icon.read_bytes()).hexdigest() == manifest["icon_sha256"]:
        icon.unlink()
