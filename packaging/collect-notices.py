"""Save runtime package notices and matching source archives alongside the binary."""
import json
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import urllib.request

app, output, quickshell, qt_version, qt_root = map(Path, sys.argv[1:])
qt_version = str(qt_version)
qt_libraries = {path.name for path in qt_root.rglob("*.so*")}
sources = output / "../cache/corresponding-sources"
sources.mkdir(parents=True, exist_ok=True)
notices = app / "usr/share/licenses/quickshell-music"
repo = Path(__file__).resolve().parents[1]
shutil.copy(repo / "LICENSE", notices / "LICENSE")
shutil.copy(repo / "packaging/THIRD_PARTY.md", notices / "THIRD_PARTY.md")
shutil.copytree(quickshell, sources / "quickshell", ignore=shutil.ignore_patterns(".git"), dirs_exist_ok=True)
shutil.copytree(repo / "packaging", sources / "packaging", dirs_exist_ok=True)
shutil.copy(quickshell / "LICENSE", notices / "Quickshell-LICENSE")
packages = set()
for path in (app / "usr").rglob("*"):
    if not path.is_file() or path.is_symlink():
        continue
    # Resolve bundled ELF names to the exact Ubuntu package used by this build.
    with path.open("rb") as stream:
        magic = stream.read(4)
    if magic != b"\x7fELF":
        continue
    if path.name == "mv":
        continue  # Built from the pinned source archive below, not Ubuntu's older mv.
    candidates = [Path(prefix) / path.name for prefix in ("/usr/bin", "/usr/lib/x86_64-linux-gnu", "/lib/x86_64-linux-gnu")]
    if path.is_relative_to(app/"usr/lib") and ("python3.12" in str(path) or "spa-0.2" in str(path) or "pipewire-0.3" in str(path)):
        relative = path.relative_to(app / "usr/lib")
        candidates += [Path("/usr/lib") / relative, Path("/usr/lib/x86_64-linux-gnu") / relative]
    found = False
    for original in candidates:
        if original.exists():
            owner = subprocess.run(["dpkg-query", "-S", str(original)], capture_output=True, text=True)
            if owner.returncode == 0:
                packages.add(owner.stdout.split(": ", 1)[0])
                found = True
                break
    if not found:
        owner = subprocess.run(["dpkg-query", "-S", "*/" + path.name], capture_output=True, text=True)
        if owner.returncode == 0:
            packages.add(owner.stdout.splitlines()[0].split(": ", 1)[0])
            found = True
    if not found and path.name not in qt_libraries and path.name != "qs":
        raise RuntimeError(f"No source package identified for bundled ELF: {path}")
packages.update(["python3.12-minimal", "libpython3.12-stdlib", "libpython3.12-minimal", "libspa-0.2-modules",
                 "libpipewire-0.3-modules", "pipewire-bin", "libcli11-dev", "wayland-protocols"])
inventory = []
source_packages = set()
for package in sorted(packages):
    result = subprocess.check_output(["dpkg-query", "-W", "-f=${binary:Package}\t${Version}\t${source:Package}\t${source:Version}", package], text=True)
    name, version, source, source_version = result.split("\t")
    inventory.append(dict(package=name, version=version, source=source, source_version=source_version))
    source_packages.add((source, source_version))
    copyright = Path("/usr/share/doc") / name.split(":")[0] / "copyright"
    if copyright.exists():
        shutil.copy(copyright, notices / (name.replace(":", "_") + "-copyright"))
for source, version in sorted(source_packages):
    subprocess.run(["apt-get", "source", "--download-only", f"{source}={version}"], cwd=sources, check=True)
(notices / "ubuntu-packages.json").write_text(json.dumps(inventory, indent=2) + "\n")
shutil.copy(notices / "ubuntu-packages.json", sources / "ubuntu-packages.json")
coreutils = output / "../cache/coreutils-9.6.tar.xz"
shutil.copy(coreutils, sources / coreutils.name)
with tarfile.open(coreutils, "r:xz") as tar:
    with tar.extractfile("coreutils-9.6/COPYING") as stream:
        (notices / "coreutils-COPYING").write_bytes(stream.read())
# Qt's complete source release includes third-party notices and all SDK modules.
qt_url = f"https://download.qt.io/archive/qt/6.8/{qt_version}/single/qt-everywhere-src-{qt_version}.tar.xz"
qt_archive = sources / f"qt-everywhere-src-{qt_version}.tar.xz"
if not qt_archive.exists():
    urllib.request.urlretrieve(qt_url, qt_archive)
with urllib.request.urlopen(qt_url + ".sha256", timeout=30) as response:
    expected = response.read().decode().split()[0]
with qt_archive.open("rb") as stream:
    if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
        raise RuntimeError("Qt source checksum mismatch")
with tarfile.open(qt_archive, "r|xz") as tar:
    for info in tar:
        if info.isfile() and "/LICENSES/" in info.name:
            destination = notices / "Qt" / Path(info.name).relative_to(f"qt-everywhere-src-{qt_version}")
            destination.parent.mkdir(parents=True, exist_ok=True)
            with tar.extractfile(info) as incoming, destination.open("wb") as target:
                shutil.copyfileobj(incoming, target)
font_license = "https://raw.githubusercontent.com/ryanoasis/nerd-fonts/v3.3.0/patched-fonts/JetBrainsMono/Ligatures/Regular/OFL.txt"
urllib.request.urlretrieve(font_license, notices / "JetBrainsMono-LICENSE")
# The AppImage runtime and packaging tools are independently licensed.
for project, revision in (("linuxdeploy/linuxdeploy", "07333c6e942c7d71782b66be924c5d867f9dfdfc"),
                          ("AppImage/type2-runtime", "fedfad51acc2860b2916a1eef32ba4a500ff31ef")):
    name = project.rsplit("/", 1)[-1]
    if not (sources/name/".git").exists():
        subprocess.run(["git", "clone", "--filter=blob:none", f"https://github.com/{project}.git", str(sources/name)], check=True)
    subprocess.run(["git", "-C", str(sources/name), "checkout", "--detach", revision], check=True)
    subprocess.run(["git", "-C", str(sources/name), "submodule", "update", "--init", "--recursive"], check=True)
    revision = subprocess.check_output(["git", "-C", str(sources/name), "rev-parse", "HEAD"], text=True).strip()
    (sources / f"{name}-revision.txt").write_text(revision + "\n")
shutil.copytree(notices, sources / "notices", dirs_exist_ok=True)
archive = output / "Quickshell_Music-corresponding-sources.tar"
with tarfile.open(archive, "w") as tar:
    tar.add(sources, arcname="corresponding-sources", filter=lambda info: None if "/.git" in info.name else info)
