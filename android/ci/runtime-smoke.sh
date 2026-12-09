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
if [[ "$variant" == minified ]]; then
    apk="android/app/build/outputs/apk/minified/app-minified-smoke.apk"
    tests="android/runtime-smoke/build/outputs/apk/debug/runtime-smoke-debug.apk"
    runner="io.github.dustweb.yourownlive.smoke/.PlatformSmokeRunner"
else
    apk="android/app/build/outputs/apk/release/app-release.apk"
    tests="android/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk"
    runner="io.github.dustweb.yourownlive.test/androidx.test.runner.AndroidJUnitRunner"
fi
test -f "$apk"
test -f "$tests"
adb install "$apk"
adb install "$tests"
adb shell svc wifi disable
adb shell svc data disable
adb shell input keyevent 82
adb shell wm dismiss-keyguard || true
adb logcat -c
adb shell am instrument -w -r "$runner" | tee smoke-results/instrumentation.txt
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|shortMsg=|PLATFORM_SMOKE_FAILED' smoke-results/instrumentation.txt; then exit 1; fi
if [[ "$variant" == minified ]]; then
    grep -Fq 'PASS rhinoAndMedia3ReflectionOnDevice' smoke-results/instrumentation.txt
    grep -Fq 'PASS navigationThemeAndLifecycle' smoke-results/instrumentation.txt
    grep -Fq 'PLATFORM_SMOKE_OK' smoke-results/instrumentation.txt
    grep -Fq 'INSTRUMENTATION_CODE: -1' smoke-results/instrumentation.txt
else
    grep -Eq 'OK \(2 tests\)' smoke-results/instrumentation.txt
fi
