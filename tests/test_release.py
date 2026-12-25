"""Exercise release retries and asset publication without touching GitHub."""
import base64
import hashlib
import os
import shutil
import subprocess
import tarfile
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
                done > "$UPLOADED_ASSETS"
                test -z "${MOVE_TAG_TO:-}" ||
                    git -C "$MOVE_TAG_IN" push -q -f origin "$MOVE_TAG_TO:refs/tags/v0.1.0" ;;
            view) cat "$UPLOADED_ASSETS" ;;
            edit) touch "$PUBLISHED" ;;
            *) exit 2 ;;
        esac ;;
    *) exit 2 ;;
esac
''')
        fake.chmod(0o755)
        # publish-release.sh checks the remote tag only when this is set.
        self.env.pop("GITHUB_SHA", None)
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

    def publish(self, state, dist, prepare=lambda dist: None, **environment):
        dist.mkdir()
        for name in ("Quickshell_Music-0.1.0-x86_64.AppImage",
                     "Quickshell_Music-corresponding-sources.tar",
                     "Quickshell_Music-0.1.0.apk"):
            payload = name.encode()
            (dist / name).write_bytes(payload)
            (dist / (name + ".sha256")).write_text(
                f"{hashlib.sha256(payload).hexdigest()}  {name}\n")
        prepare(dist)
        return subprocess.run(
            ["bash", "packaging/publish-release.sh", "v0.1.0", str(dist)],
            cwd=self.checkout, capture_output=True, text=True, timeout=10,
            env=dict(self.env, RELEASE_STATE=state, UPLOADED_ASSETS=str(dist / "uploaded"),
                     PUBLISHED=str(dist / "published"), **environment),
        )

    def test_new_release_and_draft_retry_attach_standalone_files(self):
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
                    "Quickshell_Music-0.1.0.apk",
                    "Quickshell_Music-0.1.0.apk.sha256",
                ])
                with tarfile.open(dist / "Quickshell_Music-0.1.0-x86_64.tar") as bundle:
                    self.assertCountEqual(bundle.getnames(), [
                        "Quickshell_Music-0.1.0-x86_64.AppImage",
                        "Quickshell_Music-0.1.0-x86_64.AppImage.sha256",
                        "Quickshell_Music-corresponding-sources.tar",
                        "Quickshell_Music-corresponding-sources.tar.sha256",
                    ])
                self.assertTrue((dist / "published").exists())

    def test_missing_standalone_asset_prevents_publication(self):
        for name in ("Quickshell_Music-0.1.0-x86_64.AppImage", "Quickshell_Music-0.1.0.apk",
                     "Quickshell_Music-0.1.0.apk.sha256"):
            with self.subTest(asset=name):
                dist = self.root / f"without-{name}"
                result = self.publish("true", dist, OMIT_ASSET=name)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"Missing release asset: {name}\n", result.stderr)
                self.assertFalse((dist / "published").exists())

    def test_missing_or_damaged_apk_stops_before_upload(self):
        apk = "Quickshell_Music-0.1.0.apk"
        other = "Quickshell_Music-0.1.0-x86_64.AppImage.sha256"
        cases = {
            "missing-apk": lambda dist: (dist / apk).unlink(),
            "missing-checksum": lambda dist: (dist / f"{apk}.sha256").unlink(),
            "damaged-apk": lambda dist: (dist / apk).write_bytes(b"damaged"),
            "checksum-of-another-file": lambda dist: shutil.copyfile(
                dist / other, dist / f"{apk}.sha256"),
        }
        for name, prepare in cases.items():
            for state in ("", "true"):
                with self.subTest(name, draft=state):
                    dist = self.root / f"{name}-{state}"
                    result = self.publish(state, dist, prepare)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertFalse((dist / "uploaded").exists())
                    self.assertFalse((dist / "published").exists())

    def test_checksum_file_of_another_file_stops_before_upload(self):
        apk_checksum = "Quickshell_Music-0.1.0.apk.sha256"
        for name in ("Quickshell_Music-0.1.0-x86_64.AppImage",
                     "Quickshell_Music-corresponding-sources.tar"):
            with self.subTest(name):
                dist = self.root / name
                result = self.publish("true", dist, lambda dist: shutil.copyfile(
                    dist / apk_checksum, dist / f"{name}.sha256"))
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"Wrong checksum file for {name}\n", result.stderr)
                self.assertFalse((dist / "uploaded").exists())

    def tag_commit(self):
        return self.git("rev-parse", "v0.1.0^{commit}").stdout.strip()

    def assert_tag_refused(self, name, message, built):
        dist = self.root / name
        result = self.publish("true", dist, GITHUB_SHA=built)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(message, result.stderr)
        self.assertFalse((dist / "uploaded").exists())
        self.assertFalse((dist / "published").exists())

    def test_unmoved_remote_tag_is_published(self):
        built = self.tag_commit()
        for kind in ("annotated", "lightweight"):
            with self.subTest(kind):
                if kind == "lightweight":
                    self.git("push", "-f", "origin", f"{built}:refs/tags/v0.1.0")
                    self.assertEqual(self.remote_tag(), built)
                dist = self.root / kind
                result = self.publish("true", dist, GITHUB_SHA=built)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertTrue((dist / "published").exists())

    def test_moved_remote_tag_is_not_published(self):
        built = self.tag_commit()
        head = self.git("rev-parse", "HEAD").stdout.strip()
        for kind, options in (("annotated", ("-a", "-m", "Moved tag")), ("lightweight", ())):
            with self.subTest(kind):
                self.git("tag", "-f", *options, "v0.1.0", head)
                self.git("push", "-f", "origin", "v0.1.0")
                self.assert_tag_refused(kind, f"Tag v0.1.0 now points to {head}", built)

    def test_tag_moved_during_the_upload_leaves_a_draft(self):
        built = self.tag_commit()
        (self.checkout / "releases/v0.1.0.md").write_text("New notes\n")
        self.git("commit", "-am", "Fix the release")
        fixed = self.git("rev-parse", "HEAD").stdout.strip()
        dist = self.root / "during"
        result = self.publish("true", dist, GITHUB_SHA=built, MOVE_TAG_IN=str(self.checkout), MOVE_TAG_TO=fixed)
        self.assertTrue((dist / "uploaded").exists())
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(f"Tag v0.1.0 now points to {fixed}", result.stderr)
        self.assertFalse((dist / "published").exists())

    def test_missing_or_unreadable_remote_tag_is_not_published(self):
        built = self.tag_commit()
        self.git("push", "origin", ":refs/tags/v0.1.0")
        self.assert_tag_refused("missing", "Tag v0.1.0 is missing on origin", built)
        self.git("remote", "set-url", "origin", str(self.root / "gone.git"))
        self.assert_tag_refused("unreadable", "Cannot read tag v0.1.0 from origin", built)


SDK = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/opt/android-sdk")
ANDROID_JAR = next(iter(sorted(SDK.glob("platforms/*/android.jar"))), None)
MISSING_TOOLS = [tool for tool in ("aapt2", "apksigner", "zipalign", "keytool") if not shutil.which(tool)]
if not ANDROID_JAR:
    MISSING_TOOLS.append("an Android SDK platform")
PASSWORD = "throwaway-test-password"


class SigningCase(unittest.TestCase):
    """Runs sign-apk.sh from a checkout with version 1.23.4, whose version code is 12304."""

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.output = self.root / "output"
        self.work = self.root / "work"
        for directory in ("packaging", "quickshell/music", "bin", "work"):
            (self.root / directory).mkdir(parents=True)
        shutil.copyfile(REPO / "packaging/sign-apk.sh", self.root / "packaging/sign-apk.sh")
        self.set_version("1.23.4")
        self.unsigned = self.root / "unsigned.apk"
        self.unsigned.write_bytes(b"not an APK")
        self.env = dict(os.environ, TMPDIR=str(self.work), PYTHONDONTWRITEBYTECODE="1",
                        ANDROID_KEYSTORE_BASE64="bm90IGEga2V5c3RvcmU=",
                        ANDROID_KEYSTORE_PASSWORD=PASSWORD, ANDROID_KEY_ALIAS="test",
                        ANDROID_CERT_SHA256="0" * 64)

    def set_version(self, version):
        (self.root / "quickshell/music/version.py").write_text(f'__version__ = "{version}"\n')

    def sign(self, **environment):
        return subprocess.run(
            ["bash", str(self.root / "packaging/sign-apk.sh"), str(self.unsigned), str(self.output)],
            env=dict(self.env, **environment), capture_output=True, text=True, timeout=60)

    def assert_rejected(self, result, message):
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(message, result.stderr)
        self.assertNotIn(PASSWORD, result.stdout + result.stderr)
        self.assertEqual(list(self.output.glob("*")), [])
        self.assertEqual(list(self.work.iterdir()), [])


class SigningSettingsTest(SigningCase):
    def test_missing_settings_are_named(self):
        for name in ("ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD",
                     "ANDROID_KEY_ALIAS", "ANDROID_CERT_SHA256"):
            with self.subTest(name):
                self.assert_rejected(self.sign(**{name: ""}), f"Missing environment variable: {name}\n")
        self.assert_rejected(self.sign(ANDROID_CERT_SHA256="12:34"), "not a SHA-256 fingerprint")

    def test_version_without_a_valid_code_is_refused(self):
        for version in ("1.2", "1.2.3.4", "01.2.3", "1.02.3", "1.2.3-beta", "v1.2.3", "1.2.3 "):
            with self.subTest(version):
                self.set_version(version)
                self.assert_rejected(self.sign(), "Version is not X.Y.Z")
        for version in ("1.100.0", "1.0.100", "210000.0.0", "18446744073709551616.0.0"):
            with self.subTest(version):
                self.set_version(version)
                self.assert_rejected(self.sign(), "Version is too large")


@unittest.skipIf(MISSING_TOOLS, f"signing checks need {', '.join(MISSING_TOOLS)}")
class SigningTest(SigningCase):
    @classmethod
    def setUpClass(cls):
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        keystore = Path(temporary.name) / "throwaway.p12"
        options = ["-keystore", str(keystore), "-storepass", PASSWORD, "-alias", "test"]
        subprocess.run(["keytool", "-genkeypair", *options, "-storetype", "PKCS12", "-keyalg", "RSA",
                        "-keysize", "2048", "-dname", "CN=Release Test"],
                       check=True, capture_output=True, timeout=60)
        certificate = subprocess.run(["keytool", "-exportcert", *options], check=True,
                                     capture_output=True, timeout=60).stdout
        cls.fingerprint = hashlib.sha256(certificate).hexdigest()
        cls.keystore = base64.b64encode(keystore.read_bytes()).decode()

    def setUp(self):
        super().setUp()
        self.env.update(ANDROID_KEYSTORE_BASE64=self.keystore, ANDROID_CERT_SHA256=self.fingerprint)
        self.build_apk()

    def build_apk(self, application_id="io.github.firstp1ck.quickshellmusic", version_code=12304,
                  version_name="1.23.4", debuggable="false"):
        manifest = self.root / "AndroidManifest.xml"
        manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{application_id}" android:versionCode="{version_code}" android:versionName="{version_name}">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36" />
    <application android:debuggable="{debuggable}" android:hasCode="false" />
</manifest>
''')
        subprocess.run(["aapt2", "link", "--manifest", str(manifest), "-I", str(ANDROID_JAR),
                        "-o", str(self.unsigned)], check=True, capture_output=True, timeout=60)

    def wrap_apksigner(self, script):
        """Puts a wrapper around the real tool first in PATH and returns that PATH."""
        wrapper = self.root / "bin/apksigner"
        wrapper.write_text(f"#!/bin/sh\nreal='{shutil.which('apksigner')}'\n{script}")
        wrapper.chmod(0o755)
        return str(wrapper.parent) + os.pathsep + self.env["PATH"]

    def test_signed_apk_and_checksum_are_written(self):
        colons = ":".join(self.fingerprint[i:i + 2] for i in range(0, 64, 2)).upper()
        for name, fingerprint in (("plain", self.fingerprint), ("colons", colons)):
            with self.subTest(name):
                self.output = self.root / name
                result = self.sign(ANDROID_CERT_SHA256=fingerprint)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertCountEqual([path.name for path in self.output.iterdir()],
                                      ["Quickshell_Music-1.23.4.apk", "Quickshell_Music-1.23.4.apk.sha256"])
                apk = self.output / "Quickshell_Music-1.23.4.apk"
                self.assertEqual((self.output / "Quickshell_Music-1.23.4.apk.sha256").read_text(),
                                 f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  Quickshell_Music-1.23.4.apk\n")
                for check in (["apksigner", "verify", "--min-sdk-version", "29"],
                              ["zipalign", "-c", "-P", "16", "4"]):
                    subprocess.run([*check, str(apk)], check=True, capture_output=True, timeout=60)
                self.assertEqual(list(self.work.iterdir()), [])

    def test_wrong_certificate_or_app_leaves_no_output(self):
        self.assert_rejected(self.sign(ANDROID_CERT_SHA256="0" * 64), "does not match ANDROID_CERT_SHA256")
        cases = (
            ({"application_id": "io.github.firstp1ck.quickshellmusic.debug"}, "Application ID is"),
            ({"version_code": 12303}, "Version code is 12303, expected 12304"),
            ({"version_name": "1.23.3"}, "Version name is 1.23.3, expected 1.23.4"),
            ({"debuggable": "true"}, "The APK is debuggable"),
        )
        for changes, message in cases:
            with self.subTest(**changes):
                self.build_apk(**changes)
                self.assert_rejected(self.sign(), message)

    def test_wrong_password_and_damaged_keystore_leave_no_output(self):
        self.assert_rejected(self.sign(ANDROID_KEYSTORE_PASSWORD="wrong"), "password")
        self.assert_rejected(self.sign(ANDROID_KEYSTORE_BASE64="%%%"), "not valid base64")

    def test_second_signer_is_refused(self):
        path = self.wrap_apksigner('''"$real" "$@" || exit
test "$1" != verify || echo "Signer #2 certificate SHA-256 digest: $(printf %064d 0)"
''')
        self.assert_rejected(self.sign(PATH=path), "Expected exactly one signing certificate")

    def test_password_is_not_passed_as_an_argument(self):
        log = self.root / "arguments"
        path = self.wrap_apksigner(f"printf '%s\\n' \"$@\" >> '{log}'\nexec \"$real\" \"$@\"\n")
        result = self.sign(PATH=path)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("env:ANDROID_KEYSTORE_PASSWORD\n", log.read_text())
        self.assertNotIn(PASSWORD, log.read_text())

    def test_only_apksigner_sign_inherits_a_secret(self):
        log = self.root / "environments"
        for tool in ("dirname", "python3", "mkdir", "realpath", "mktemp", "base64", "zipalign",
                     "apksigner", "sed", "aapt2", "sha256sum", "install", "rm"):
            wrapper = self.root / "bin" / tool
            # The original PATH keeps the helpers that apksigner itself starts out of the log.
            wrapper.write_text(f"""#!/bin/sh
seen=$(env | grep -Eo '^ANDROID_(KEYSTORE_BASE64|KEYSTORE_PASSWORD|KEY_ALIAS)=' | sort | tr -d '\\n')
echo "{tool} ${{1-}} $seen" >> '{log}'
PATH='{self.env["PATH"]}' exec '{shutil.which(tool)}' "$@"
""")
            wrapper.chmod(0o755)
        result = self.sign(PATH=str(self.root / "bin") + os.pathsep + self.env["PATH"])
        self.assertEqual(result.returncode, 0, result.stderr)
        calls = [line.split(" ") for line in log.read_text().splitlines()]
        self.assertLessEqual({"dirname", "python3", "base64", "zipalign", "aapt2"},
                             {call[0] for call in calls})
        self.assertEqual([(call[0], call[1], call[-1]) for call in calls if call[-1]],
                         [("apksigner", "sign", "ANDROID_KEYSTORE_PASSWORD=")])

    def test_failed_last_message_leaves_no_output(self):
        with open("/dev/full", "w") as full:
            result = subprocess.run(
                ["bash", str(self.root / "packaging/sign-apk.sh"), str(self.unsigned), str(self.output)],
                env=self.env, stdout=full, stderr=subprocess.PIPE, text=True, timeout=60)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(list(self.output.glob("*")), [])
        self.assertEqual(list(self.work.iterdir()), [])

    def test_existing_signed_apk_is_kept(self):
        self.output.mkdir()
        existing = self.output / "Quickshell_Music-1.23.4.apk"
        existing.write_text("earlier build")
        result = self.sign()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Refusing to replace", result.stderr)
        self.assertEqual(existing.read_text(), "earlier build")
