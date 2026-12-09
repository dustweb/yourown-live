#!/usr/bin/env bash
set -euo pipefail
variant="${VARIANT:?missing variant}"
case "$variant" in release|minified) ;; *) exit 2 ;; esac
mkdir -p smoke-results
collect() {
    adb logcat -d -s AndroidRuntime:E TestRunner:I TestRunner:W > smoke-results/runtime.log 2>&1 || true
    adb exec-out screencap -p > smoke-results/screen.png || true
    adb shell uiautomator dump /sdcard/smoke-window.xml >/dev/null 2>&1 || true
    adb pull /sdcard/smoke-window.xml smoke-results/window.xml >/dev/null 2>&1 || true
    echo "Application crash diagnostics:"
    cat smoke-results/runtime.log || true
    adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" || true
}
trap collect EXIT
apk="android/app/build/outputs/apk/$variant/app-$variant.apk"
tests="android/app/build/outputs/apk/androidTest/$variant/app-$variant-androidTest.apk"
test -f "$apk"
test -f "$tests"
adb install "$apk"
adb install "$tests"
adb shell svc wifi disable
adb shell svc data disable
adb shell input keyevent 82
adb shell wm dismiss-keyguard || true
adb logcat -c
adb shell am instrument -w -r io.github.dustweb.yourownlive.test/androidx.test.runner.AndroidJUnitRunner | tee smoke-results/instrumentation.txt
grep -Eq 'OK \([0-9]+ tests?\)' smoke-results/instrumentation.txt
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|shortMsg=' smoke-results/instrumentation.txt; then exit 1; fi
