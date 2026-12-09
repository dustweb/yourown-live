#!/usr/bin/env bash
set -Eeuo pipefail
variant=release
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
(cd smoke-apks && sha256sum -c SHA256SUMS.txt)
apk="smoke-apks/$variant.apk"
tests="smoke-apks/runtime-smoke.apk"
echo "Installing $variant and independent runtime test"
adb install "$apk"
adb install "$tests"
adb shell pm list instrumentation | tee smoke-results/runner.txt
grep -Fq 'io.github.dustweb.yourownlive.smoke' smoke-results/runner.txt
adb shell svc wifi disable
adb shell svc data disable
adb shell input keyevent 82
adb shell wm dismiss-keyguard || true
adb logcat -c
adb shell am instrument -w -r io.github.dustweb.yourownlive.smoke/.PlatformSmokeRunner | tee smoke-results/instrumentation.txt
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|shortMsg=|PLATFORM_SMOKE_FAILED' smoke-results/instrumentation.txt; then exit 1; fi
grep -Fq 'PASS rhinoAndMedia3ReflectionOnDevice' smoke-results/instrumentation.txt
grep -Fq 'PLATFORM_REFLECTION_OK' smoke-results/instrumentation.txt
grep -Fq 'INSTRUMENTATION_CODE: -1' smoke-results/instrumentation.txt
# The independent test runner is now finished. UI must be exercised as a
# real launcher process; do not start the Activity from inside Instrumentation.
python3 android/ci/ui-smoke.py | tee smoke-results/ui.txt
grep -Fxq 'PASS discoveryDirectRoomAndHistory' smoke-results/ui.txt
grep -Fxq 'PASS navigationThemeAndLifecycle' smoke-results/ui.txt
grep -Fxq 'PLATFORM_UI_OK' smoke-results/ui.txt
python3 android/ci/local-settings-smoke.py | tee smoke-results/local-settings.txt
grep -Fxq 'PASS localPlaybackSettingsAndTimer' smoke-results/local-settings.txt
grep -Fxq 'PASS webdavKeystorePersistenceAndClear' smoke-results/local-settings.txt
grep -Fxq 'PASS reminderAndGeekPreferencesAndRedactedDiagnostics' smoke-results/local-settings.txt
grep -Fxq 'LOCAL_SETTINGS_SMOKE_OK' smoke-results/local-settings.txt
echo "$variant: all independent runtime smoke checks passed"
