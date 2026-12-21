"""Exercise packaged Python, MPD and setup against disposable state, without a GUI."""
import json
import os
from pathlib import Path
import socket
import signal
import subprocess
import sys
import tempfile
import time
import wave

image = str(Path(sys.argv[1]).resolve())


def stop(process):
    if process is None:
        return
    try:
        os.killpg(process.pid, signal.SIGTERM)
    except ProcessLookupError:
        pass
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        process.wait(timeout=5)
    if process.stderr:
        process.stderr.close()
    if process.stdout:
        process.stdout.close()


with tempfile.TemporaryDirectory() as temporary:
    home = Path(temporary)
    env = dict(os.environ, HOME=temporary, XDG_CONFIG_HOME=str(home/"config"),
               XDG_STATE_HOME=str(home/"state"), XDG_DATA_HOME=str(home/"data"),
               APPIMAGE_EXTRACT_AND_RUN="1")
    music = home / "Music 雪"
    music.mkdir()
    inbox = home/"Downloads"
    inbox.mkdir()
    def track(path):
        with wave.open(str(path), "wb") as stream:
            stream.setparams((1, 2, 8000, 0, "NONE", ""))
            stream.writeframes(bytes(16000))
    track(inbox/"before.wav")
    extract_env = dict(env)
    extract_env.pop("APPIMAGE_EXTRACT_AND_RUN", None)
    subprocess.run([image, "--appimage-extract"], cwd=home, env=extract_env,
                   stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=60, check=True)
    app = home/"squashfs-root"
    runtime_env = dict(env, LD_LIBRARY_PATH=str(app/"usr/lib"), QT_PLUGIN_PATH=str(app/"usr/plugins"),
                       QT_QPA_PLATFORM_PLUGIN_PATH=str(app/"usr/plugins/platforms"),
                       QML_IMPORT_PATH=str(app/"usr/qml"), QML2_IMPORT_PATH=str(app/"usr/qml"),
                       FONTCONFIG_FILE=str(app/"usr/etc/fonts/fonts.conf"),
                       QT_QPA_PLATFORM="offscreen", QT_QUICK_BACKEND="software")
    probe = home/"probe.qml"
    probe.write_text('import QtQuick\nimport "' + (app/"usr/share/quickshell-music").as_uri() + '''"
Item {
 width: 700; height: 680
 SetupView { anchors.fill: parent }
 Timer { interval: 200; running: true; onTriggered: Qt.exit(23) }
}
''')
    result = subprocess.run([str(app/"usr/bin/qs"), "-n", "-p", str(probe)], env=runtime_env,
                            capture_output=True, text=True, timeout=15)
    assert result.returncode == 23, result.stdout + result.stderr
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    config = home / "mpd.conf"
    config.write_text(f'music_directory "{music}"\ndb_file "{home}/db"\nbind_to_address "127.0.0.1"\nport "{port}"\naudio_output {{\n type "null"\n name "Smoke"\n}}\n')
    daemon = subprocess.Popen([image, "--mpd-service", str(config)], env=env, stdout=subprocess.DEVNULL,
                              stderr=subprocess.PIPE, start_new_session=True)
    bar = None
    try:
        deadline = time.monotonic() + 15
        while True:
            try:
                with socket.create_connection(("127.0.0.1", port), .2):
                    break
            except OSError:
                if daemon.poll() is not None or time.monotonic() >= deadline:
                    raise RuntimeError("Bundled MPD did not start")
                time.sleep(.1)
        form = dict(music_directory=str(music), playlist_directory=str(music/"Playlists"),
                    downloads_directory=str(inbox), mpd_host="127.0.0.1", mpd_port=port,
                    mpd_mode="existing", downloads_enabled=True, install_app=False)
        result = subprocess.run([image, "--setup-backend"], input=json.dumps(["save", form])+"\n",
                                env=env, text=True, capture_output=True, timeout=30, check=True)
        assert json.loads(result.stdout.splitlines()[-1]).get("done"), result.stdout + result.stderr
        result = subprocess.run([image, "--diagnose"], env=env, text=True, capture_output=True, timeout=30, check=True)
        status = json.loads(result.stdout)
        assert status["quickshell"] and status["mpd"] and not status["setup_required"], status
        track(inbox/"after.wav")
        bar = subprocess.Popen([image, "--bar"], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                               start_new_session=True)
        deadline = time.monotonic()+20
        while not (music/"Downloads/after.wav").exists():
            if bar.poll() is not None or time.monotonic() >= deadline:
                raise RuntimeError("Bundled download import failed")
            time.sleep(.1)
        assert (inbox/"before.wav").exists() and not (inbox/"after.wav").exists()
        print("AppImage smoke: packaged QML, MPD, Python, setup, config reload and opt-in import passed")
    finally:
        stop(bar)
        stop(daemon)
