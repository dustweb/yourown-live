#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p smoke-results
collect() {
    adb logcat -d -s AndroidRuntime:E > smoke-results/runtime.log 2>&1 || true
    adb exec-out screencap -p > smoke-results/screen.png || true
    adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" || true
    cat smoke-results/runtime.log || true
}
trap collect EXIT
python3 android/ci/upgrade-smoke.py | tee smoke-results/upgrade.txt
grep -Fxq "UPGRADE_SMOKE_OK $PREVIOUS" smoke-results/upgrade.txt
