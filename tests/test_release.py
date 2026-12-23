"""Exercise release retries and asset publication without touching GitHub."""
import hashlib
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.checkout = self.root / "checkout"
        self.checkout.mkdir()
        self.remote = self.root / "remote.git"
        self.env = dict(os.environ, GIT_CONFIG_COUNT="4", GIT_CONFIG_KEY_0="user.name",
                        GIT_CONFIG_VALUE_0="Release Test", GIT_CONFIG_KEY_1="user.email",
                        GIT_CONFIG_VALUE_1="release@example.invalid", GIT_CONFIG_KEY_2="commit.gpgsign",
                        GIT_CONFIG_VALUE_2="false", GIT_CONFIG_KEY_3="tag.gpgsign",
                        GIT_CONFIG_VALUE_3="false")
        self.git("init", "--bare", str(self.remote))
        self.git("init", "-b", "main")
        for directory in ("scripts", "quickshell/music", "releases", "bin", "packaging"):
            (self.checkout / directory).mkdir(parents=True)
        shutil.copyfile(REPO / "scripts/release.sh", self.checkout / "scripts/release.sh")
        shutil.copyfile(REPO / "packaging/publish-release.sh",
                        self.checkout / "packaging/publish-release.sh")
        (self.checkout / "quickshell/music/version.py").write_text('__version__ = "0.1.0"\n')
        (self.checkout / "releases/v0.1.0.md").write_text("Release notes\n")
        fake = self.checkout / "bin/gh"
        fake.write_text('''#!/bin/sh
set -eu
case "$1" in
    api)
        test "${RELEASE_API_FAIL:-0}" = 0
        case "$*" in
            *'map('*) test -z "${RELEASE_STATE:-}" && echo 0 || echo 1 ;;
            *) printf '%s\\n' "${RELEASE_STATE:-}" ;;
        esac ;;
    workflow) printf '%s\\n' "$*" > "$RELEASE_DISPATCH" ;;
    release)
        case "$2" in
            create|upload)
                shift 3
                for asset do
                    case "$asset" in --*) break ;; esac
                    if [ -f "$asset" ] && [ "$asset" != "${OMIT_ASSET:-}" ]; then
                        printf '%s\\n' "$asset"
                    fi
                done > "$UPLOADED_ASSETS" ;;
            view) cat "$UPLOADED_ASSETS" ;;
            edit) touch "$PUBLISHED" ;;
            *) exit 2 ;;
        esac ;;
    *) exit 2 ;;
esac
''')
        fake.chmod(0o755)
        self.env.update(PATH=str(fake.parent) + os.pathsep + self.env["PATH"],
                        PYTHONDONTWRITEBYTECODE="1", RELEASE_DISPATCH=str(self.root / "dispatch"))
        self.git("add", ".")
        self.git("commit", "-m", "Initial release")
        self.git("remote", "add", "origin", str(self.remote))
        self.git("push", "origin", "main")
        self.git("tag", "-a", "v0.1.0", "-m", "Initial tag")
        self.git("push", "origin", "v0.1.0")
        self.original_tag = self.git("rev-parse", "refs/tags/v0.1.0").stdout.strip()
        (self.checkout / "releases/v0.1.0.md").write_text("Updated release notes\n")
        self.git("commit", "-am", "Update notes")
        self.git("push", "origin", "main")

    def git(self, *arguments):
        return subprocess.run(["git", *arguments], cwd=self.checkout, env=self.env,
                              check=True, capture_output=True, text=True, timeout=10)

    def release(self, state, *arguments, **environment):
        return subprocess.run(["bash", "scripts/release.sh", "v0.1.0", *arguments],
                              cwd=self.checkout,
                              env=dict(self.env, RELEASE_STATE=state, **environment),
                              capture_output=True, text=True, timeout=10)

    def remote_tag(self):
        return self.git("ls-remote", "origin", "refs/tags/v0.1.0").stdout.split()[0]

    def test_explicit_draft_retry_dispatches_main(self):
        result = self.release("true", "--replace-unpublished-tag")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotEqual(self.remote_tag(), self.original_tag)
        self.assertEqual(self.git("rev-parse", "v0.1.0^{commit}").stdout,
                         self.git("rev-parse", "HEAD").stdout)
        self.assertEqual((self.root / "dispatch").read_text(),
                         "workflow run appimage.yml --ref main -f release_tag=v0.1.0\n")

    def test_published_release_cannot_move_tag(self):
        result = self.release("false", "--replace-unpublished-tag")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.remote_tag(), self.original_tag)
        self.assertFalse((self.root / "dispatch").exists())

    def test_retry_before_draft_exists(self):
        result = self.release("", "--replace-unpublished-tag")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotEqual(self.remote_tag(), self.original_tag)
        self.assertTrue((self.root / "dispatch").exists())

    def test_draft_requires_explicit_retry(self):
        result = self.release("true")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.remote_tag(), self.original_tag)
        self.assertFalse((self.root / "dispatch").exists())

    def test_api_failure_cannot_move_tag(self):
        result = self.release("", "--replace-unpublished-tag", RELEASE_API_FAIL="1")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(self.remote_tag(), self.original_tag)
        self.assertFalse((self.root / "dispatch").exists())

    def publish(self, state, dist, **environment):
        dist.mkdir()
        for name in ("Quickshell_Music-0.1.0-x86_64.AppImage",
                     "Quickshell_Music-corresponding-sources.tar"):
            payload = name.encode()
            (dist / name).write_bytes(payload)
            (dist / (name + ".sha256")).write_text(
                f"{hashlib.sha256(payload).hexdigest()}  {name}\n")
        return subprocess.run(
            ["bash", "packaging/publish-release.sh", "v0.1.0", str(dist)],
            cwd=self.checkout, capture_output=True, text=True, timeout=10,
            env=dict(self.env, RELEASE_STATE=state, UPLOADED_ASSETS=str(dist / "uploaded"),
                     PUBLISHED=str(dist / "published"), **environment),
        )

    def test_new_release_and_draft_retry_attach_standalone_image(self):
        for state in ("", "true"):
            with self.subTest(draft=state):
                dist = self.root / ("retry" if state else "new")
                result = self.publish(state, dist)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertCountEqual((dist / "uploaded").read_text().splitlines(), [
                    "Quickshell_Music-0.1.0-x86_64.AppImage",
                    "Quickshell_Music-0.1.0-x86_64.AppImage.sha256",
                    "Quickshell_Music-0.1.0-x86_64.tar",
                    "Quickshell_Music-0.1.0-x86_64.tar.sha256",
                ])
                self.assertTrue((dist / "published").exists())

    def test_missing_standalone_asset_prevents_publication(self):
        dist = self.root / "incomplete"
        image = "Quickshell_Music-0.1.0-x86_64.AppImage"
        result = self.publish("true", dist, OMIT_ASSET=image)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f"Missing release asset: {image}\n", result.stderr)
        self.assertFalse((dist / "published").exists())
