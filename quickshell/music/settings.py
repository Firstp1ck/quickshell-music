"""User configuration shared by every launcher and MPD client."""
from dataclasses import dataclass
import fcntl
import json
import os
from pathlib import Path
import subprocess
import tempfile
import tomllib
from hostenv import host_environment


class ConfigError(ValueError):
    pass


def config_path():
    return Path(os.getenv("XDG_CONFIG_HOME") or Path.home() / ".config") / "quickshell-music/config.toml"


def state_path():
    return Path(os.getenv("XDG_STATE_HOME") or Path.home() / ".local/state") / "quickshell-music"


def data_path():
    return Path(os.getenv("XDG_DATA_HOME") or Path.home() / ".local/share") / "quickshell-music"


def directory(value, name):
    if not isinstance(value, str) or not value or any(c in value for c in "\n\r\0"):
        raise ConfigError(f"{name} must be an absolute directory path")
    path = Path(value).expanduser()
    if not path.is_absolute():
        raise ConfigError(f"{name} must be an absolute directory path")
    return str(path)


@dataclass(frozen=True)
class Settings:
    music_directory: str
    playlist_directory: str
    downloads_directory: str
    mpd_mode: str = "existing"
    mpd_host: str = "127.0.0.1"
    mpd_port: int = 6600
    downloads_enabled: bool = False
    setup_complete: bool = False

    def validated(self):
        for field in ("music_directory", "playlist_directory", "downloads_directory"):
            if directory(getattr(self, field), field) != getattr(self, field):
                raise ConfigError(f"{field} must use an expanded absolute path")
        if self.mpd_mode not in ("existing", "managed"):
            raise ConfigError("MPD mode must be existing or managed")
        if not isinstance(self.mpd_host, str) or not self.mpd_host or any(c.isspace() or c == "\0" for c in self.mpd_host):
            raise ConfigError("MPD host must be a hostname or IP address")
        if type(self.mpd_port) is not int or not 1 <= self.mpd_port <= 65535:
            raise ConfigError("MPD port must be between 1 and 65535")
        if self.mpd_mode == "managed" and self.mpd_host != "127.0.0.1":
            raise ConfigError("Managed MPD must bind to 127.0.0.1")
        if type(self.downloads_enabled) is not bool or type(self.setup_complete) is not bool:
            raise ConfigError("Setup and download import flags must be true or false")
        return self

    def as_dict(self):
        return dict(vars(self))

    def toml(self):
        self.validated()
        text = lambda value: json.dumps(value, ensure_ascii=False)
        return (f"schema_version = 1\nsetup_complete = {str(self.setup_complete).lower()}\n\n"
                f"[mpd]\nmode = {text(self.mpd_mode)}\nhost = {text(self.mpd_host)}\nport = {self.mpd_port}\n\n"
                f"[library]\nmusic_directory = {text(self.music_directory)}\nplaylist_directory = {text(self.playlist_directory)}\n\n"
                f"[downloads]\nenabled = {str(self.downloads_enabled).lower()}\ndirectory = {text(self.downloads_directory)}\n")


def default_directory(kind):
    try:
        result = subprocess.run(["xdg-user-dir", kind], capture_output=True, text=True, timeout=2, env=host_environment())
        path = Path(result.stdout.strip())
        if result.returncode == 0 and path.is_absolute() and path != Path.home():
            return path
    except (OSError, subprocess.SubprocessError):
        pass
    if kind == "MUSIC" and (Path.home() / "Musik").is_dir():
        return Path.home() / "Musik"
    return Path.home() / ("Music" if kind == "MUSIC" else "Downloads")


def defaults():
    music = Path(os.environ["MPD_MUSIC_DIR"]).expanduser() if os.getenv("MPD_MUSIC_DIR") else default_directory("MUSIC")
    try:
        port = int(os.getenv("MPD_PORT", "6600"))
    except ValueError as exc:
        raise ConfigError("MPD_PORT must be a number") from exc
    return Settings(str(music), str(music / "Playlists"), str(default_directory("DOWNLOAD")), mpd_port=port).validated()


def load():
    try:
        raw = config_path().read_bytes()
    except FileNotFoundError:
        return None
    try:
        data = tomllib.loads(raw.decode("utf-8"))
        if type(data.get("schema_version")) is not int or data["schema_version"] != 1:
            raise ConfigError("Unsupported config schema_version; expected 1")
        mpd, library, downloads = data["mpd"], data["library"], data["downloads"]
        return Settings(directory(library["music_directory"], "Music directory"),
                        directory(library["playlist_directory"], "Playlist directory"),
                        directory(downloads["directory"], "Downloads directory"),
                        mpd["mode"], mpd["host"], mpd["port"], downloads["enabled"], data["setup_complete"]).validated()
    except (tomllib.TOMLDecodeError, UnicodeError, KeyError, TypeError, AttributeError) as exc:
        raise ConfigError(f"Cannot read {config_path()}: {exc}") from exc


def runtime():
    settings = load()
    if settings is not None:
        return settings
    # Old direct QML/Python integrations keep their original defaults until setup.
    music = Path(os.getenv("MPD_MUSIC_DIR", Path.home() / "Musik")).expanduser()
    marker = config_path().with_name("move-downloads")
    try:
        port = int(os.getenv("MPD_PORT", "6600"))
    except ValueError as exc:
        raise ConfigError("MPD_PORT must be a number") from exc
    return Settings(str(music), str(music / "Playlists"), str(Path.home() / "Downloads"),
                    mpd_port=port, downloads_enabled=marker.is_file()).validated()


def save(settings, expected):
    """Replace exactly the configuration the caller read, or fail on concurrent edits."""
    settings.validated()
    target = config_path()
    target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with (target.parent / ".config.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        actual = target.read_bytes() if target.exists() else None
        if actual != expected:
            raise ConfigError("Configuration changed during setup. Reopen setup to use the current settings.")
        staged = None
        try:
            with tempfile.NamedTemporaryFile(dir=target.parent, delete=False) as stream:
                staged = Path(stream.name)
                stream.write(settings.toml().encode())
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(staged, target)
            staged = None
        finally:
            if staged is not None:
                staged.unlink(missing_ok=True)
