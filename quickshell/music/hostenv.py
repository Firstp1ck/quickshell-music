"""Keep bundled runtime settings out of programs supplied by the desktop."""
import os


def host_environment():
    env = dict(os.environ)
    if not env.get("APPDIR"):
        return env
    for name in ("APPDIR", "APPIMAGE", "APPIMAGE_EXTRACT_AND_RUN", "PYTHONHOME", "PYTHONPATH", "PYTHONNOUSERSITE", "QT_PLUGIN_PATH", "QT_QPA_PLATFORM_PLUGIN_PATH",
                 "QML_IMPORT_PATH", "QML2_IMPORT_PATH", "FONTCONFIG_FILE", "PIPEWIRE_MODULE_DIR",
                 "SPA_PLUGIN_DIR", "PIPEWIRE_CONFIG_DIR", "LD_LIBRARY_PATH"):
        env.pop(name, None)
    env["PATH"] = env.get("QUICKSHELL_MUSIC_HOST_PATH", os.defpath)
    original_ld = env.get("QUICKSHELL_MUSIC_HOST_LD_LIBRARY_PATH")
    if original_ld:
        env["LD_LIBRARY_PATH"] = original_ld
    return env
