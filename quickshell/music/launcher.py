#!/usr/bin/env python3
"""Public launcher and line-oriented first-run setup backend."""
import argparse
import fcntl
from dataclasses import replace
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

from deployment import ManagedMPD, atomic_text, install_app, uninstall_app, mpd_binary, verify_mpd
from library import Downloads
from settings import ConfigError, Settings, config_path, defaults, load, save
from version import __version__
from hostenv import host_environment

RESOURCES = Path(__file__).resolve().parent


def emit(**data):
    print(json.dumps(data), flush=True)


def form_settings(data):
    if not isinstance(data, dict):
        raise ConfigError("Setup settings must be an object")
    fields = {k: data[k] for k in Settings.__dataclass_fields__ if k in data}
    for name in ("music_directory", "playlist_directory", "downloads_directory"):
        if name in fields and isinstance(fields[name], str):
            fields[name] = str(Path(fields[name]).expanduser())
    try:
        settings = Settings(**fields).validated()
    except TypeError as exc:
        raise ConfigError("Setup is missing required settings") from exc
    if not Path(settings.music_directory).is_dir():
        raise ConfigError("Choose an existing music directory")
    return settings


def setup_backend():
    expected = config_path().read_bytes() if config_path().exists() else None
    invalid = ""
    try:
        current = load()
        initial = current or defaults()
    except (ConfigError, OSError) as exc:
        invalid = str(exc)
        current = None
        initial = defaults()
    found = ""
    if not invalid and current is None:
        try:
            found = verify_mpd(initial)
        except (OSError, ValueError):
            if mpd_binary():
                initial = replace(initial, mpd_mode="managed", mpd_port=6601)
    emit(defaults=initial.as_dict(), config_path=str(config_path()), version=__version__,
         message=invalid or found, invalid=bool(invalid), managed_available=bool(mpd_binary()))
    for line in sys.stdin:
        service = None
        marker = None
        previous_marker = None
        transaction_lock = None
        persisted = False
        try:
            action, data = json.loads(line)
            if invalid:
                raise ConfigError("Repair or remove the invalid config before restarting setup: " + invalid)
            settings = form_settings(data)
            if action == "check":
                if settings.mpd_mode == "managed":
                    if not mpd_binary():
                        raise ConfigError("This installation has no bundled MPD. Use the AppImage or an existing MPD.")
                    emit(message="MPD is available. Finish setup to install the private user service.")
                else:
                    emit(message=verify_mpd(settings))
            elif action == "save":
                config_path().parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                transaction_lock = (config_path().parent/".setup.lock").open("a")
                try:
                    fcntl.flock(transaction_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError as exc:
                    raise ConfigError("Another setup is saving. Wait for it to finish and reopen setup.") from exc
                if settings.mpd_mode == "managed" and not data.get("install_app", True):
                    raise ConfigError("Managed MPD needs the installed app so its service has a stable executable.")
                if settings.mpd_mode == "existing":
                    verify_mpd(settings)
                if data.get("install_app", True):
                    command = install_app()
                else:
                    command = [sys.executable, str(RESOURCES / "launcher.py")]
                if settings.mpd_mode == "managed":
                    service = ManagedMPD(settings, command)
                    service.start()
                if settings.downloads_enabled:
                    downloads = Downloads(Path(settings.music_directory), settings)
                    reset = current is None or not current.downloads_enabled or current.downloads_directory != settings.downloads_directory
                    if reset or not downloads.marker.exists():
                        previous_marker = downloads.marker.read_text() if downloads.marker.exists() else None
                        marker = downloads.marker
                        downloads.enable(replace=True)
                save(replace(settings, setup_complete=True), expected)
                persisted = True
                if service is not None:
                    service.commit()
                emit(done=True, message="Setup complete")
                return
            else:
                raise ConfigError("Unknown setup operation")
        except (OSError, ValueError, TypeError, subprocess.SubprocessError) as exc:
            if persisted:
                emit(done=True, message=f"Setup saved; recovery-file cleanup needs attention: {exc}")
                return
            cleanup_error = ""
            if service is not None:
                try:
                    service.rollback()
                except (OSError, ValueError, subprocess.SubprocessError) as rollback:
                    cleanup_error = f"; MPD cleanup failed: {rollback}"
            if marker is not None:
                if previous_marker is None:
                    marker.unlink(missing_ok=True)
                else:
                    atomic_text(marker, previous_marker, 0o600)
            emit(error=str(exc) + cleanup_error)
        finally:
            if transaction_lock is not None:
                transaction_lock.close()


def main():
    parser = argparse.ArgumentParser(description="Quickshell Music player and first-run setup")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--setup", action="store_true", help="open setup again")
    mode.add_argument("--scratchpad", action="store_true", help="open the Pyprland scratchpad")
    mode.add_argument("--control", choices=["toggle", "next", "previous", "stop", "random", "repeat", "one", "off", "update"], help="send a playback control using shared settings")
    mode.add_argument("--volume-step", type=int, help="change MPD volume by a signed percentage step")
    mode.add_argument("--bar", action="store_true", help="stream Waybar status using shared settings")
    mode.add_argument("--overlay", action="store_true", help="start the Hyprland volume overlay")
    mode.add_argument("--setup-backend", action="store_true", help=argparse.SUPPRESS)
    mode.add_argument("--mpd-service", metavar="CONFIG", help=argparse.SUPPRESS)
    mode.add_argument("--install", action="store_true", help="install or update the per-user app and menu entry")
    mode.add_argument("--uninstall", action="store_true", help="remove the installed app and stop its MPD; preserve configuration and user data")
    mode.add_argument("--hide-scratchpad", action="store_true", help=argparse.SUPPRESS)
    parser.add_argument("--diagnose", action="store_true", help="check settings and dependencies without opening a window")
    parser.add_argument("--version", action="version", version=__version__)
    args = parser.parse_args()
    if args.hide_scratchpad:
        subprocess.run(["pypr", "hide", "music"], env=host_environment(), timeout=10, check=True)
        return 0
    if args.setup_backend:
        setup_backend()
        return 0
    if args.mpd_service:
        binary = mpd_binary()
        if not binary:
            raise ConfigError("MPD is unavailable")
        os.execv(binary, [binary, "--no-daemon", args.mpd_service])
    if args.control or args.volume_step is not None:
        from music import control
        from settings import runtime
        from mpd import Connection
        with Connection(runtime()) as client:
            if args.volume_step is not None:
                if not -100 <= args.volume_step <= 100:
                    raise ConfigError("Volume step must be between -100 and 100")
                level = int(dict(client.call("status")).get("volume", -1))
                if level < 0:
                    raise ConfigError("MPD has no volume mixer")
                control(client, "volume", max(0, min(100, level + args.volume_step)))
            else:
                control(client, args.control)
        return 0
    if args.install:
        install_app()
        print("Installed Quickshell Music and its application menu entry")
        return 0
    if args.uninstall:
        uninstall_app()
        print("Removed the app and managed service; configuration, music and state were preserved")
        return 0
    error = ""
    try:
        settings = load()
    except (ConfigError, OSError) as exc:
        settings, error = None, str(exc)
    if args.diagnose:
        emit(version=__version__, config_path=str(config_path()), setup_required=not settings or not settings.setup_complete,
             error=error, quickshell=bool(shutil.which("qs")), mpd=bool(mpd_binary()),
             systemd_user=bool(shutil.which("systemctl")))
        return 1 if error else 0
    needs_setup = args.setup or not settings or not settings.setup_complete
    if args.bar:
        if needs_setup:
            emit(text="Music setup required", tooltip=error or "Open Quickshell Music to finish setup")
            return 2
        os.execv(sys.executable, [sys.executable, str(RESOURCES / "music.py"), "bar"])
    if args.overlay and needs_setup:
        raise ConfigError(error or "Open Quickshell Music to finish setup first")
    qs = shutil.which("qs")
    if not qs:
        raise ConfigError("Quickshell is missing. Use the AppImage or install Quickshell first.")
    if needs_setup:
        result = subprocess.run([qs, "-n", "-p", str(RESOURCES / "setup.qml")])
        if result.returncode != 10:
            return result.returncode
        settings = load()
        if not settings or not settings.setup_complete:
            raise ConfigError("Setup did not save a completed configuration")
    config = "shell.qml" if args.scratchpad else "volume.qml" if args.overlay else "window.qml"
    os.execv(qs, [qs, "-n", "-p", str(RESOURCES / config)])


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ConfigError, OSError, subprocess.SubprocessError) as exc:
        print(f"Quickshell Music: {exc}", file=sys.stderr)
        sys.exit(1)
