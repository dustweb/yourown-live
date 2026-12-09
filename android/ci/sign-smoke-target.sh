#!/usr/bin/env bash
set -Eeuo pipefail
trap 'echo "::error::Smoke APK preparation failed at line $LINENO (exit $?)"' ERR
sdk="${ANDROID_HOME:?Android SDK missing}/build-tools/35.0.0"
signer="$sdk/apksigner"
aapt="$sdk/aapt"
for binary in "$signer" "$aapt"; do
    [[ -x "$binary" ]] || { echo "::error::Missing SDK executable $binary"; exit 1; }
done
# AGP may use a module name or a different output filename. Resolve the
# actual single APK from its output metadata, not an assumed debug path.
apk_path() {
    python3 - "$1" <<'PY'
import json, pathlib, sys
directory = pathlib.Path(sys.argv[1])
metadata = directory / "output-metadata.json"
if not metadata.is_file():
    raise SystemExit("Missing AGP output metadata: " + str(metadata))
data = json.loads(metadata.read_text())
elements = data.get("elements", [])
if len(elements) != 1:
    raise SystemExit("Expected exactly one APK in " + str(metadata))
apk = directory / elements[0]["outputFile"]
if not apk.is_file():
    raise SystemExit("Missing APK: " + str(apk))
print(apk)
PY
}
normal="$(apk_path android/app/build/outputs/apk/release)"
minified="$(apk_path android/app/build/outputs/apk/minified)"
harness="$(apk_path android/runtime-smoke/build/outputs/apk/release)"
printf 'Located build outputs:\n  release=%s\n  minified=%s\n  test=%s\n' "$normal" "$minified" "$harness"
mkdir -p smoke-apks
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# These test signatures never use the fixed distribution signing secret.
# Generate the key explicitly instead of assuming AGP's debug keystore path.
keytool -genkeypair -keystore "$work/test.p12" -storetype PKCS12 \
    -storepass android -keypass android -alias runtime-smoke \
    -dname 'CN=Ephemeral CI Runtime Smoke' -keyalg RSA -keysize 2048 \
    -validity 2 -noprompt
sign() {
    local input="$1" output="$2"
    echo "Signing $input as $output"
    "$signer" sign --ks "$work/test.p12" --ks-type PKCS12 \
        --ks-key-alias runtime-smoke --ks-pass pass:android --key-pass pass:android \
        --out "$output" "$input"
}
sign "$normal" smoke-apks/release.apk
sign "$minified" smoke-apks/minified.apk
sign "$harness" smoke-apks/runtime-smoke.apk
fingerprint() {
    local apk="$1" cert
    "$signer" verify --print-certs "$apk" > "$work/cert.txt"
    cert="$(awk '/certificate SHA-256 digest:/ {print $NF; exit}' "$work/cert.txt")"
    if [[ ! "$cert" =~ ^[0-9a-fA-F]{64}$ ]]; then
        echo "::error::Cannot read certificate digest for $apk" >&2
        cat "$work/cert.txt" >&2
        return 1
    fi
    printf '%s\n' "$cert"
}
expected="$(fingerprint smoke-apks/runtime-smoke.apk)"
for variant in release minified; do
    actual="$(fingerprint "smoke-apks/$variant.apk")"
    [[ "$actual" == "$expected" ]] || { echo "::error::Test certificate mismatch: $variant"; exit 1; }
    "$aapt" dump badging "smoke-apks/$variant.apk" > "$work/$variant.badging"
    grep -q "^package: name='io.github.dustweb.yourownlive' " "$work/$variant.badging"
done
"$aapt" dump badging smoke-apks/runtime-smoke.apk > "$work/harness.badging"
grep -q "^package: name='io.github.dustweb.yourownlive.smoke' " "$work/harness.badging"
"$aapt" dump xmltree smoke-apks/runtime-smoke.apk AndroidManifest.xml > "$work/harness.manifest"
grep -q 'io.github.dustweb.yourownlive.smoke.PlatformSmokeRunner' "$work/harness.manifest"
grep -q 'targetPackage.*io.github.dustweb.yourownlive' "$work/harness.manifest"
(cd smoke-apks && sha256sum release.apk minified.apk runtime-smoke.apk > SHA256SUMS.txt)
echo "All three APKs verified with the same temporary certificate."
ls -lh smoke-apks/
