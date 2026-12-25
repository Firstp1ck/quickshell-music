#!/usr/bin/env bash
# Signs an unsigned release APK and writes it with its checksum, but only after
# the signed file matches version.py and the expected certificate.
set -euo pipefail
# No tool started below may inherit the secrets, except apksigner sign, which
# gets the password. So this runs before the first external command.
export -n ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS
repo=$(cd -- "$(dirname -- "$0")/.." && pwd)
unsigned=${1:?Pass the unsigned APK}
output=${2:?Pass the output directory}
application_id=io.github.firstp1ck.quickshellmusic
min_sdk=29

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

for name in ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_CERT_SHA256; do
    [[ -n ${!name:-} ]] || fail "Missing environment variable: $name"
done
expected_certificate=${ANDROID_CERT_SHA256//:/}
expected_certificate=${expected_certificate,,}
[[ $expected_certificate =~ ^[0-9a-f]{64}$ ]] || fail 'ANDROID_CERT_SHA256 is not a SHA-256 fingerprint'

version=$(PYTHONPATH="$repo/quickshell/music" python3 -c 'from version import __version__; print(__version__)')
number='(0|[1-9][0-9]*)'
[[ $version =~ ^$number\.$number\.$number$ ]] || fail "Version is not X.Y.Z: $version"
major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
# Android accepts version codes up to 2100000000. The length checks keep huge
# numbers from overflowing the comparison.
[[ ${#minor} -le 2 && ${#patch} -le 2 && ${#major} -le 6 && $major -le 209999 ]] ||
    fail "Version is too large for an Android version code: $version"
version_code=$((major * 10000 + minor * 100 + patch))

[[ -s $unsigned ]] || fail "Unsigned APK not found: $unsigned"
for tool in aapt2 apksigner zipalign; do
    command -v "$tool" >/dev/null || fail "$tool is missing; add the Android build tools to PATH"
done

apk="Quickshell_Music-$version.apk"
mkdir -p -- "$output"
output=$(realpath -- "$output")
for file in "$apk" "$apk.sha256"; do
    [[ ! -e $output/$file ]] || fail "Refusing to replace $output/$file"
done

umask 077
work=$(mktemp -d)
finished=0
cleanup() {
    rm -rf -- "${work:?}"
    [[ $finished == 1 ]] || rm -f -- "${output:?}/${apk:?}" "${output:?}/${apk:?}.sha256"
}
trap cleanup EXIT

base64 --decode <<< "$ANDROID_KEYSTORE_BASE64" > "$work/keystore" 2>/dev/null ||
    fail 'ANDROID_KEYSTORE_BASE64 is not valid base64'
zipalign -P 16 4 "$unsigned" "$work/aligned.apk"
ANDROID_KEYSTORE_PASSWORD=$ANDROID_KEYSTORE_PASSWORD apksigner sign \
    --ks "$work/keystore" --ks-key-alias "$ANDROID_KEY_ALIAS" \
    --ks-pass env:ANDROID_KEYSTORE_PASSWORD --key-pass env:ANDROID_KEYSTORE_PASSWORD \
    --min-sdk-version "$min_sdk" --v4-signing-enabled false \
    --out "$work/$apk" "$work/aligned.apk" < /dev/null

zipalign -c -P 16 4 "$work/$apk" > /dev/null || fail 'The signed APK is not aligned'
signature=$(apksigner verify --min-sdk-version "$min_sdk" --print-certs "$work/$apk") ||
    fail 'The APK signature is not valid'
certificates=$(sed -n 's/^.*certificate SHA-256 digest: //p' <<< "$signature")
[[ $certificates =~ ^[0-9a-f]{64}$ ]] || fail 'Expected exactly one signing certificate'
[[ $certificates == "$expected_certificate" ]] ||
    fail "Signing certificate $certificates does not match ANDROID_CERT_SHA256"

badging=$(aapt2 dump badging "$work/$apk")
[[ $badging =~ ^package:\ name=\'([^\']*)\'\ versionCode=\'([^\']*)\'\ versionName=\'([^\']*)\' ]] ||
    fail 'Cannot read the application ID and version from the APK'
actual_id=${BASH_REMATCH[1]} actual_code=${BASH_REMATCH[2]} actual_name=${BASH_REMATCH[3]}
[[ $actual_id == "$application_id" ]] || fail "Application ID is $actual_id, expected $application_id"
[[ $actual_code == "$version_code" ]] || fail "Version code is $actual_code, expected $version_code"
[[ $actual_name == "$version" ]] || fail "Version name is $actual_name, expected $version"
[[ $badging != *$'\napplication-debuggable'* ]] || fail 'The APK is debuggable'

(cd "$work" && sha256sum "$apk" > "$apk.sha256")
install -m 644 -- "$work/$apk" "$work/$apk.sha256" "$output/"
printf 'Signed %s\n' "$output/$apk"
finished=1
