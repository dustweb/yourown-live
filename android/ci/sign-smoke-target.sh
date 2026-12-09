#!/usr/bin/env bash
set -euo pipefail
# The standalone test APK uses the runner's ordinary local debug keystore.
# Sign the exact unsigned R8 candidate with that same temporary key.
tools="$ANDROID_HOME/build-tools/35.0.0"
key="$HOME/.android/debug.keystore"
src="android/app/build/outputs/apk/minified/app-minified-unsigned.apk"
testapk="android/runtime-smoke/build/outputs/apk/debug/runtime-smoke-debug.apk"
out="android/app/build/outputs/apk/minified/app-minified-smoke.apk"
test -f "$key"
test -f "$src"
test -f "$testapk"
"$tools/apksigner" sign --ks "$key" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --key-pass pass:android --out "$out" "$src"
fingerprint() {
    "$tools/apksigner" verify --print-certs "$1" |
        sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}
actual="$(fingerprint "$out")"
expected="$(fingerprint "$testapk")"
test -n "$actual"
test "$actual" = "$expected"
echo "Independent test APK and actual R8 candidate have the same local test certificate."
