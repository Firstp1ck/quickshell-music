# GitHub releases

Releases use the version in `quickshell/music/version.py` and a matching `vX.Y.Z` tag. Publication does not change repository visibility.

1. Update the version, user documentation and `releases/vX.Y.Z.md`. Review generated dependency notices and source provenance. Record any remaining desktop compatibility limits in the notes, and that the Android app is tested only on Android 13 and one phone.
2. Pass local affected checks and the [phone checklist](#phone-checklist). Merge the verified candidate to `main`; pull requests do not start AppImage builds.
3. From a clean checkout of that exact main commit, run `bash scripts/release.sh vX.Y.Z`. The script checks the version, notes, branch and remote tag before pushing an annotated tag and manually dispatching `appimage.yml` on `main`. Never replace a published tag.
4. Follow the manually dispatched AppImage workflow through publication. Approve the `android-release` environment when the signing job asks for it. On a failure, read the failing job logs and fix the cause before retrying. Published versions require a new version; an unpublished failed build may be retried without moving its tag.
5. Verify the release contains the versioned `.AppImage` and `.tar` bundle, each with a `.sha256` file. The bundle includes the same AppImage, matching dependency sources and checksums for both. `Quickshell_Music-X.Y.Z.apk` and its `.sha256` file are next to them and not in the bundle. Verify the downloaded checksum before use.

The workflow builds on two CPUs with 5 GiB of container memory, runs source tests and packaged smoke checks, then creates the release. `packaging/publish-release.sh` refuses to replace a published release and can resume an unpublished draft. The only trigger is `workflow_dispatch` on `main`, with the existing `release_tag` input. The workflow checks that this tag points to the dispatched main commit; PRs, pushes and tag creation never start builds. To retry an unpublished failed release, dispatch the workflow on `main` with the same tag, provided main still points at that release commit.

The same run builds the Android app in two jobs. `android-build` runs its tests and creates an unsigned APK without access to secrets. `android-sign` starts after the AppImage and the Android build have passed. It signs the APK and checks the certificate, application ID and version. Publication needs both the AppImage and the signed APK, so a failed Android build also delays the desktop release. If a file is missing or its checksum is wrong, nothing is uploaded.

The first release is `v0.1.0`. Source checks and headless smoke checks passed locally; manual desktop/audio limitations remain documented in its release notes.

If a failed release requires a new main commit, use `bash scripts/release.sh vX.Y.Z --replace-unpublished-tag`. It refuses published releases and replaces the unpublished tag with an exact remote lease before manually dispatching main. An existing draft and its notes stay in place until publication. Never use this for a published version.

## Android version code

Android refuses to install an APK with a lower version code than the installed app. The code comes from `quickshell/music/version.py` as `major * 10000 + minor * 100 + patch`, so 0.2.0 becomes 200 and 1.4.12 becomes 10412. The version must be `X.Y.Z` without leading zeros or a suffix, and minor and patch cannot be above 99. The signing script refuses anything else.

## Android signing key

The maintainer creates this key once, before the first release with an APK. Agents never create it or see its password. Android accepts an update only when it is signed with the same key. If the key or its password is lost, no update can be installed over the existing app. Users then have to uninstall it first, which deletes their playlists, favorites and play counts. Anyone who gets both can sign an app that Android accepts as an update.

1. Create the key outside the repository. `keytool` asks for a password. Use a long one with only ASCII characters.

   ```sh
   mkdir -p ~/keys
   chmod 700 ~/keys
   (umask 077
    keytool -genkeypair -keystore ~/keys/quickshell-music.p12 -storetype PKCS12 \
      -alias quickshell-music -keyalg RSA -keysize 4096 -validity 10000 \
      -dname "CN=Quickshell Music")
   ```

2. Back up the `.p12` file in a second place that is not this computer or GitHub. Keep the password in a password manager. GitHub does not show stored secrets again, so it is not a backup.
3. Print the certificate fingerprint and copy the value after `SHA256:`. It is not secret.

   ```sh
   keytool -list -v -keystore ~/keys/quickshell-music.p12 -alias quickshell-music
   ```

4. On GitHub, open **Settings > Environments** and create `android-release`. Add yourself under **Required reviewers** and leave **Prevent self-review** off if nobody else can approve. Under **Deployment branches and tags**, allow only `main`.
5. Store the three secrets and the variable in that environment, not in the repository settings. The last two `gh secret` commands ask for the value, so it does not end up in the shell history.

   ```sh
   base64 -w0 ~/keys/quickshell-music.p12 | gh secret set ANDROID_KEYSTORE_BASE64 --env android-release
   gh secret set ANDROID_KEYSTORE_PASSWORD --env android-release
   gh secret set ANDROID_KEY_ALIAS --env android-release
   gh variable set ANDROID_CERT_SHA256 --env android-release --body "<fingerprint>"
   ```

   The alias is `quickshell-music`. The fingerprint works with or without colons.

A missing or wrong value stops the signing job before anything is published. Fix the value, then rerun the failed jobs.

## Phone checklist

Do this on a real phone before every release with an APK. Sign the release candidate locally with the release key. This needs Java 17 and build tools 37.0.0 in `PATH`. Run it in Bash:

```bash
android/gradlew -p android :app:assembleRelease
IFS= read -rsp 'Keystore password: ' keystore_password
ANDROID_KEYSTORE_BASE64=$(base64 -w0 ~/keys/quickshell-music.p12) \
ANDROID_KEYSTORE_PASSWORD=$keystore_password \
ANDROID_KEY_ALIAS=quickshell-music ANDROID_CERT_SHA256="<fingerprint>" \
  bash packaging/sign-apk.sh android/app/build/outputs/apk/release/app-release-unsigned.apk dist
```

For the update test you need a second APK with a version code one lower. Copy the candidate to a separate checkout, set the version there to the one just before it and build and sign it the same way. For 0.2.1 that is 0.2.0, and for 0.2.0 it is 0.1.99. Never commit that version. Do not install an APK with a higher code than the release, because the phone would then refuse the release. An equal code is accepted, so the published release installs over the tested candidate.

Do the update test first, on a phone where the app is not installed yet. Repeating it on a phone that already has the candidate is a downgrade, which Android refuses. Use another phone without the app then. A second user profile does not help, because all profiles share the installed version. Never uninstall an app that holds real data to get around this.

- Install the lower version, create a playlist and a favorite, then install the candidate over it. Both are still there.
- Bluetooth and headset buttons play, pause and skip.
- An incoming call pauses the music.
- Music plays for one hour with the screen off.
- The lock screen shows "Private track" for a song in a `.NSFW` folder, without its title, artist or cover.

The password is only in the unexported shell variable `keystore_password`, so you can sign both APKs with it. Run `unset keystore_password` or close the shell afterwards.
